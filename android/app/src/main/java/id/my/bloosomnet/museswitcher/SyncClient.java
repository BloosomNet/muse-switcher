package id.my.bloosomnet.museswitcher;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.SSLException;

/**
 * Klien API login + sinkron akun Muse Switcher (HP ⇄ PC).
 *
 * Server hanya menyimpan blob terenkripsi; kata sandi tidak pernah dikirim.
 * Yang dikirim saat daftar/masuk adalah authKey turunan kata sandi:
 * PBKDF2-HMAC-SHA256(password, "muse-switcher-sync-auth:" + usernameLower,
 * 210000 iterasi, 32 byte) dalam hex. Isi blob adalah envelope format lama
 * muse-switcher-backup-v1 yang dienkripsi kata sandi yang sama, jadi server
 * (dan siapa pun yang membobol server) tidak bisa membaca akun/cookie di
 * dalamnya. Konsekuensinya kata sandi adalah kunci satu-satunya: lupa kata
 * sandi = data sinkron tidak bisa dibuka lagi.
 *
 * API:
 *   POST   /api/register {username, authKey} -> {token, username}
 *   POST   /api/login    {username, authKey} -> {token, username}
 *   GET    /api/blob     Bearer -> {version, envelope, updatedAtMs}
 *   PUT    /api/blob     Bearer {baseVersion, envelope} -> {version}
 *                        (409 bila baseVersion sudah kedaluwarsa/konflik)
 *   DELETE /api/account  Bearer
 *
 * Kelas ini murni Java standar (tanpa Android, tanpa org.json) supaya logika
 * yang sama persis bisa diuji di JVM desktop, sama seperti BackupCrypto dan
 * BackupExport. Semua metode jaringan harus dipanggil dari thread latar.
 * Token, authKey, kata sandi, dan isi blob tidak pernah ditulis ke log.
 */
final class SyncClient {
    private SyncClient() { }

    static final String DEFAULT_SERVER = "https://sync.bloosomnet.my.id";

    static final int AUTH_ITERATIONS = 210_000;
    private static final String AUTH_SALT_PREFIX = "muse-switcher-sync-auth:";

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int MAX_RESPONSE_BYTES = 32 * 1024 * 1024;

    /** Kesalahan yang pesannya aman ditampilkan ke user (Bahasa Indonesia). */
    static class SyncException extends Exception {
        /** Kode HTTP dari server, atau 0 bila bukan kesalahan HTTP. */
        final int httpCode;
        SyncException(String msg) { this(msg, 0); }
        SyncException(String msg, int httpCode) {
            super(msg);
            this.httpCode = httpCode;
        }
    }

    /** PUT ditolak 409: blob di server berubah sejak GET terakhir. */
    static final class ConflictException extends SyncException {
        ConflictException() {
            super("Data sinkron di server berubah dari perangkat lain.", 409);
        }
    }

    static final class AuthResult {
        final String token;
        final String username;
        AuthResult(String token, String username) {
            this.token = token;
            this.username = username;
        }
    }

    static final class BlobResult {
        final long version;
        /** Envelope JSON (format muse-switcher-backup-v1), null bila belum ada data. */
        final String envelopeJson;
        final long updatedAtMs;
        BlobResult(long version, String envelopeJson, long updatedAtMs) {
            this.version = version;
            this.envelopeJson = envelopeJson;
            this.updatedAtMs = updatedAtMs;
        }
    }

    // ---- Server & authKey ----

    /**
     * Rapikan alamat server dari kolom isian: buang spasi dan "/" di akhir.
     * Wajib https supaya token dan authKey tidak jalan telanjang, kecuali
     * localhost/127.0.0.1 untuk pengembangan (Android tetap memblokir
     * cleartext secara bawaan, jadi itu pun bisa gagal di HP).
     */
    static String normalizeServer(String raw) throws SyncException {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) s = DEFAULT_SERVER;
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        String lower = s.toLowerCase(Locale.ROOT);
        boolean https = lower.startsWith("https://");
        boolean localHttp = lower.startsWith("http://localhost")
                || lower.startsWith("http://127.0.0.1")
                || lower.startsWith("http://[::1]");
        if (!https && !localHttp) {
            throw new SyncException("Alamat server sinkron harus diawali https:// "
                    + "(contoh: " + DEFAULT_SERVER + ").");
        }
        String host = s.substring(s.indexOf("://") + 3);
        if (host.isEmpty() || host.contains(" ") || host.contains("@")) {
            throw new SyncException("Alamat server sinkron tidak valid.");
        }
        return s;
    }

    static String normalizeUsername(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * authKey yang dikirim ke server sebagai pengganti kata sandi.
     * Salt mengikat kunci ke username (huruf kecil), jadi authKey satu akun
     * tidak bisa dipakai menyerang akun lain, dan kata sandi aslinya tidak
     * pernah meninggalkan perangkat.
     */
    static String authKeyHex(String username, String password) throws SyncException {
        byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);
        byte[] salt = (AUTH_SALT_PREFIX + normalizeUsername(username))
                .getBytes(StandardCharsets.UTF_8);
        byte[] key = null;
        try {
            key = BackupCrypto.pbkdf2HmacSha256(
                    passwordBytes, salt, AUTH_ITERATIONS, 32);
            StringBuilder sb = new StringBuilder(key.length * 2);
            for (byte b : key) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (GeneralSecurityException e) {
            throw new SyncException("Perangkat ini tidak mendukung enkripsi "
                    + "yang dibutuhkan sinkron.");
        } finally {
            Arrays.fill(passwordBytes, (byte) 0);
            if (key != null) Arrays.fill(key, (byte) 0);
        }
    }

    // ---- API ----

    static AuthResult register(String server, String username, String password)
            throws SyncException {
        return auth(server, "/api/register", username, password, true);
    }

    static AuthResult login(String server, String username, String password)
            throws SyncException {
        return auth(server, "/api/login", username, password, false);
    }

    private static AuthResult auth(String server, String path, String username,
                                   String password, boolean isRegister)
            throws SyncException {
        String user = normalizeUsername(username);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", user);
        body.put("authKey", authKeyHex(user, password));
        Map<String, Object> resp = request(server, "POST", path, null, body);
        String token = Json.asString(resp.get("token"));
        if (token == null || token.isEmpty()) {
            throw new SyncException("Server sinkron tidak mengembalikan token "
                    + (isRegister ? "pendaftaran" : "masuk") + ". Coba lagi nanti.");
        }
        String returnedUser = Json.asString(resp.get("username"));
        return new AuthResult(token,
                returnedUser == null || returnedUser.isEmpty() ? user : returnedUser);
    }

    static BlobResult getBlob(String server, String token) throws SyncException {
        Map<String, Object> resp = request(server, "GET", "/api/blob", token, null);
        long version = Json.asLong(resp.get("version"), 0);
        long updatedAtMs = Json.asLong(resp.get("updatedAtMs"), 0);
        Object envelope = resp.get("envelope");
        String envelopeJson = null;
        if (envelope instanceof Map) {
            envelopeJson = Json.write(envelope);
        } else if (envelope instanceof String
                && !((String) envelope).trim().isEmpty()) {
            envelopeJson = (String) envelope;
        }
        return new BlobResult(version, envelopeJson, updatedAtMs);
    }

    /**
     * Unggah blob baru. baseVersion harus versi terakhir yang dibaca dari
     * server; bila server sudah lebih baru, server menjawab 409 dan
     * pemanggil wajib GET + gabung ulang lalu mencoba sekali lagi.
     *
     * @return versi baru blob di server.
     */
    static long putBlob(String server, String token, long baseVersion,
                        String envelopeJson) throws SyncException {
        Object envelope;
        try {
            envelope = Json.parse(envelopeJson);
        } catch (SyncException e) {
            throw new SyncException("Data sinkron gagal disiapkan di perangkat ini.");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("baseVersion", baseVersion);
        body.put("envelope", envelope);
        Map<String, Object> resp = request(server, "PUT", "/api/blob", token, body);
        long version = Json.asLong(resp.get("version"), -1);
        return version >= 0 ? version : baseVersion + 1;
    }

    static void deleteAccount(String server, String token) throws SyncException {
        request(server, "DELETE", "/api/account", token, null);
    }

    // ---- Envelope (format cadangan lama) ----

    /** Enkripsi payload sinkron jadi envelope muse-switcher-backup-v1. */
    static String encryptEnvelope(String password, String payloadJson,
                                  long exportedAtMs, int accountCount,
                                  int cookieAccountCount) throws SyncException {
        BackupCrypto.Encrypted enc;
        try {
            enc = BackupCrypto.encrypt(password,
                    payloadJson.getBytes(StandardCharsets.UTF_8));
        } catch (BackupCrypto.BadFormatException e) {
            throw new SyncException("Data sinkron gagal dienkripsi di perangkat ini.");
        }
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("format", "muse-switcher-backup-v1");
        env.put("version", 1L);
        env.put("kdf", "pbkdf2-sha256");
        env.put("iterations", (long) enc.iterations);
        env.put("cipher", "AES-256-GCM");
        env.put("salt", enc.saltB64);
        env.put("iv", enc.ivB64);
        env.put("tag", enc.tagB64);
        env.put("ciphertext", enc.ciphertextB64);
        env.put("exportedAtMs", exportedAtMs);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("accountCount", (long) accountCount);
        summary.put("cookieAccountCount", (long) cookieAccountCount);
        summary.put("groupCount", 0L);
        summary.put("skillCount", 0L);
        summary.put("pluginCount", 0L);
        env.put("summary", summary);
        return Json.write(env);
    }

    /** Dekripsi envelope dari server jadi payload JSON. */
    static String decryptEnvelope(String password, String envelopeJson)
            throws SyncException {
        Object parsed = Json.parse(envelopeJson);
        Map<String, Object> env = Json.asMap(parsed);
        if (env == null || !"muse-switcher-backup-v1".equals(env.get("format"))) {
            throw new SyncException("Data sinkron di server formatnya tidak dikenal. "
                    + "Perbarui aplikasi di semua perangkat lalu coba lagi.");
        }
        if (Json.asLong(env.get("version"), -1) != 1
                || !"pbkdf2-sha256".equals(env.get("kdf"))
                || !"AES-256-GCM".equals(env.get("cipher"))) {
            throw new SyncException("Versi data sinkron di server belum didukung "
                    + "aplikasi HP ini. Perbarui aplikasi HP lalu coba lagi.");
        }
        byte[] plain;
        try {
            plain = BackupCrypto.decrypt(password,
                    (int) Json.asLong(env.get("iterations"), 0),
                    Json.asString(env.get("salt")), Json.asString(env.get("iv")),
                    Json.asString(env.get("tag")),
                    Json.asString(env.get("ciphertext")));
        } catch (BackupCrypto.WrongPasswordException e) {
            throw new SyncException("Kata sandi sinkron tidak bisa membuka data "
                    + "di server. Kata sandi ini mungkin beda dengan kata sandi "
                    + "saat data itu pertama dibuat, dan data itu memang tidak "
                    + "bisa dibuka tanpa kata sandi aslinya.");
        } catch (BackupCrypto.BadFormatException e) {
            throw new SyncException("Data sinkron di server rusak: "
                    + e.getMessage() + ".");
        }
        try {
            return new String(plain, StandardCharsets.UTF_8);
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    // ---- HTTP ----

    private static Map<String, Object> request(String server, String method,
                                               String path, String token,
                                               Map<String, Object> body)
            throws SyncException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(server + path).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestMethod(method);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "MuseSwitcherHP-Sync");
            if (token != null) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (body != null) {
                byte[] bytes = Json.write(body).getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(bytes);
                } finally {
                    Arrays.fill(bytes, (byte) 0);
                }
            }
            int code = conn.getResponseCode();
            String text = readBody(code >= 400 ? conn.getErrorStream()
                    : conn.getInputStream());
            // 409 pada PUT blob = konflik versi; 409 pada register = username
            // sudah dipakai, pesannya beda (lihat httpError).
            if (code == 409 && "/api/blob".equals(path)) {
                throw new ConflictException();
            }
            if (code < 200 || code >= 300) {
                throw httpError(code, text, path);
            }
            if (text == null || text.trim().isEmpty()) {
                return new LinkedHashMap<>();
            }
            Map<String, Object> map = Json.asMap(Json.parse(text));
            if (map == null) {
                throw new SyncException("Jawaban server sinkron tidak bisa dibaca.");
            }
            return map;
        } catch (SyncException e) {
            throw e;
        } catch (UnknownHostException | ConnectException e) {
            throw new SyncException("Server sinkron tidak bisa dihubungi. "
                    + "Mungkin servernya belum jalan/deploy, alamatnya salah, "
                    + "atau HP sedang tidak ada internet. Akun lokal tidak "
                    + "berubah.");
        } catch (SocketTimeoutException e) {
            throw new SyncException("Server sinkron terlalu lama menjawab. "
                    + "Coba lagi nanti; akun lokal tidak berubah.");
        } catch (SSLException e) {
            throw new SyncException("Koneksi aman ke server sinkron gagal "
                    + "(sertifikat tidak valid). Periksa alamat servernya.");
        } catch (Exception e) {
            throw new SyncException("Sinkron gagal karena gangguan jaringan. "
                    + "Coba lagi nanti; akun lokal tidak berubah.");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static SyncException httpError(int code, String bodyText, String path) {
        String serverMsg = null;
        try {
            Map<String, Object> map = Json.asMap(Json.parse(bodyText));
            if (map != null) serverMsg = Json.asString(map.get("error"));
        } catch (Exception ignored) { }
        if (serverMsg != null) {
            serverMsg = serverMsg.replaceAll("[\\p{Cntrl}]", " ").trim();
            if (serverMsg.length() > 200) serverMsg = serverMsg.substring(0, 200);
            if (serverMsg.isEmpty()) serverMsg = null;
        }
        String msg;
        switch (code) {
            case 400:
                msg = "Server sinkron menolak permintaan ini (data tidak valid).";
                break;
            case 401:
            case 403:
                msg = path.contains("login") || path.contains("register")
                        ? "Username atau kata sandi sinkron salah."
                        : "Sesi sinkron sudah tidak berlaku. Keluar lalu masuk lagi.";
                break;
            case 404:
                msg = "Server sinkron tidak ditemukan di alamat itu "
                        + "(mungkin belum deploy atau alamatnya salah).";
                break;
            case 409:
                msg = "Username itu sudah terdaftar. Coba Masuk, atau pakai "
                        + "username lain.";
                break;
            case 413:
                msg = "Data sinkron terlalu besar untuk server.";
                break;
            case 429:
                msg = "Terlalu banyak percobaan ke server sinkron. "
                        + "Tunggu sebentar lalu coba lagi.";
                break;
            default:
                msg = code >= 500
                        ? "Server sinkron sedang bermasalah. Coba lagi nanti."
                        : "Server sinkron menolak permintaan ini (HTTP " + code + ").";
                break;
        }
        if (serverMsg != null) msg += " Pesan server: " + serverMsg;
        return new SyncException(msg, code);
    }

    private static String readBody(InputStream in) throws Exception {
        if (in == null) return "";
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = stream.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_RESPONSE_BYTES) {
                    throw new SyncException("Jawaban server sinkron terlalu besar.");
                }
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    /**
     * JSON minimal murni Java standar: parse ke Map/List/String/Long/Double/
     * Boolean/null dan tulis balik. Cukup untuk payload sinkron, dan menjaga
     * SyncClient/SyncMerge bisa diuji di JVM tanpa org.json Android.
     */
    static final class Json {
        private Json() { }

        static Object parse(String text) throws SyncException {
            if (text == null) throw new SyncException("JSON kosong");
            Parser p = new Parser(text);
            Object value = p.value();
            p.ws();
            if (!p.end()) throw new SyncException("JSON tidak valid");
            return value;
        }

        static String write(Object value) {
            StringBuilder sb = new StringBuilder();
            writeInto(sb, value);
            return sb.toString();
        }

        private static void writeInto(StringBuilder sb, Object value) {
            if (value == null) {
                sb.append("null");
            } else if (value instanceof String) {
                sb.append(BackupExport.quote((String) value));
            } else if (value instanceof Boolean) {
                sb.append(value);
            } else if (value instanceof Number) {
                Number n = (Number) value;
                if (value instanceof Double || value instanceof Float) {
                    double d = n.doubleValue();
                    if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                        sb.append((long) d);
                    } else {
                        sb.append(d);
                    }
                } else {
                    sb.append(n.longValue());
                }
            } else if (value instanceof Map) {
                sb.append('{');
                boolean first = true;
                for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                    if (!first) sb.append(',');
                    first = false;
                    sb.append(BackupExport.quote(String.valueOf(e.getKey())));
                    sb.append(':');
                    writeInto(sb, e.getValue());
                }
                sb.append('}');
            } else if (value instanceof List) {
                sb.append('[');
                boolean first = true;
                for (Object item : (List<?>) value) {
                    if (!first) sb.append(',');
                    first = false;
                    writeInto(sb, item);
                }
                sb.append(']');
            } else {
                sb.append(BackupExport.quote(String.valueOf(value)));
            }
        }

        @SuppressWarnings("unchecked")
        static Map<String, Object> asMap(Object value) {
            return value instanceof Map ? (Map<String, Object>) value : null;
        }

        @SuppressWarnings("unchecked")
        static List<Object> asList(Object value) {
            return value instanceof List ? (List<Object>) value : null;
        }

        static String asString(Object value) {
            return value instanceof String ? (String) value : null;
        }

        static long asLong(Object value, long fallback) {
            return value instanceof Number
                    ? ((Number) value).longValue() : fallback;
        }

        static double asDouble(Object value, double fallback) {
            return value instanceof Number
                    ? ((Number) value).doubleValue() : fallback;
        }

        static boolean asBool(Object value, boolean fallback) {
            return value instanceof Boolean ? (Boolean) value : fallback;
        }

        private static final class Parser {
            private final String s;
            private int i;

            Parser(String s) { this.s = s; }

            boolean end() { return i >= s.length(); }

            void ws() {
                while (i < s.length()) {
                    char c = s.charAt(i);
                    if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++;
                    else break;
                }
            }

            Object value() throws SyncException {
                ws();
                if (end()) throw new SyncException("JSON tidak valid");
                char c = s.charAt(i);
                switch (c) {
                    case '{': return object();
                    case '[': return array();
                    case '"': return string();
                    case 't': expect("true"); return Boolean.TRUE;
                    case 'f': expect("false"); return Boolean.FALSE;
                    case 'n': expect("null"); return null;
                    default: return number();
                }
            }

            private void expect(String literal) throws SyncException {
                if (!s.startsWith(literal, i)) {
                    throw new SyncException("JSON tidak valid");
                }
                i += literal.length();
            }

            private Map<String, Object> object() throws SyncException {
                Map<String, Object> map = new LinkedHashMap<>();
                i++; // {
                ws();
                if (!end() && s.charAt(i) == '}') { i++; return map; }
                while (true) {
                    ws();
                    if (end() || s.charAt(i) != '"') {
                        throw new SyncException("JSON tidak valid");
                    }
                    String key = string();
                    ws();
                    if (end() || s.charAt(i) != ':') {
                        throw new SyncException("JSON tidak valid");
                    }
                    i++;
                    map.put(key, value());
                    ws();
                    if (end()) throw new SyncException("JSON tidak valid");
                    char c = s.charAt(i++);
                    if (c == '}') return map;
                    if (c != ',') throw new SyncException("JSON tidak valid");
                }
            }

            private List<Object> array() throws SyncException {
                List<Object> list = new ArrayList<>();
                i++; // [
                ws();
                if (!end() && s.charAt(i) == ']') { i++; return list; }
                while (true) {
                    list.add(value());
                    ws();
                    if (end()) throw new SyncException("JSON tidak valid");
                    char c = s.charAt(i++);
                    if (c == ']') return list;
                    if (c != ',') throw new SyncException("JSON tidak valid");
                }
            }

            private String string() throws SyncException {
                StringBuilder sb = new StringBuilder();
                i++; // tanda kutip pembuka
                while (true) {
                    if (end()) throw new SyncException("JSON tidak valid");
                    char c = s.charAt(i++);
                    if (c == '"') return sb.toString();
                    if (c != '\\') {
                        sb.append(c);
                        continue;
                    }
                    if (end()) throw new SyncException("JSON tidak valid");
                    char e = s.charAt(i++);
                    switch (e) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u': {
                            if (i + 4 > s.length()) {
                                throw new SyncException("JSON tidak valid");
                            }
                            try {
                                sb.append((char) Integer.parseInt(
                                        s.substring(i, i + 4), 16));
                            } catch (NumberFormatException ex) {
                                throw new SyncException("JSON tidak valid");
                            }
                            i += 4;
                            break;
                        }
                        default:
                            throw new SyncException("JSON tidak valid");
                    }
                }
            }

            private Number number() throws SyncException {
                int start = i;
                while (i < s.length() && "-+0123456789.eE".indexOf(s.charAt(i)) >= 0) {
                    i++;
                }
                if (start == i) throw new SyncException("JSON tidak valid");
                String token = s.substring(start, i);
                try {
                    if (token.indexOf('.') < 0 && token.indexOf('e') < 0
                            && token.indexOf('E') < 0) {
                        return Long.parseLong(token);
                    }
                    return Double.parseDouble(token);
                } catch (NumberFormatException e) {
                    throw new SyncException("JSON tidak valid");
                }
            }
        }
    }
}
