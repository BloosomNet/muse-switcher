package id.my.bloosomnet.museswitcher;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pembangun file ekspor akun HP ke desktop, format yang sama persis dengan
 * cadangan desktop (muse-switcher-backup-v1) supaya bisa diimpor di PC.
 *
 * Envelope: {format:"muse-switcher-backup-v1", version:1, kdf:"pbkdf2-sha256",
 * iterations:150000, cipher:"AES-256-GCM", salt, iv, tag, ciphertext,
 * exportedAtMs, summary:{accountCount, cookieAccountCount, groupCount:0,
 * skillCount:0, pluginCount:0}} dengan base64 standar.
 *
 * Payload: {version:1, exportedAtMs, accounts:[...], accountCookies:{...},
 * groupChats:[], externalAgents:[], skills:[], plugins:[],
 * siteAdapterOverrides:[]}.
 *
 * Kelas ini murni Java standar (tanpa Android, tanpa org.json) supaya logika
 * yang sama persis bisa diuji bolak-balik di JVM desktop. Nilai cookie tidak
 * pernah ditulis ke log.
 */
final class BackupExport {
    private BackupExport() { }

    static final class ExportCookie {
        final String name;
        final String value;
        final String domain;
        ExportCookie(String name, String value, String domain) {
            this.name = name;
            this.value = value;
            this.domain = domain;
        }
    }

    static final class ExportAccount {
        final String id;    // stabil dari profil, contoh "hp-robin"
        final String alias; // nama akun di HP
        final List<ExportCookie> cookies = new ArrayList<>();
        ExportAccount(String id, String alias) {
            this.id = id;
            this.alias = alias;
        }
    }

    /**
     * Tambahkan cookie dari header hasil CookieManager.getCookie(url).
     * getCookie hanya memberi "nama=nilai; nama2=nilai2" tanpa atribut, jadi
     * domain diisi host URL asal cookie itu. Dedupe per (domain, nama):
     * kemunculan pertama yang menang.
     */
    static void addCookiesFromHeader(ExportAccount account, String host, String header) {
        if (header == null || header.isEmpty()) return;
        Map<String, ExportCookie> seen = new LinkedHashMap<>();
        for (ExportCookie c : account.cookies) seen.put(c.domain + "\n" + c.name, c);
        for (String part : header.split(";")) {
            String pair = part.trim();
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String name = pair.substring(0, eq).trim();
            String value = pair.substring(eq + 1).trim();
            if (name.isEmpty() || hasBadChars(name, true) || hasBadChars(value, false)) {
                continue;
            }
            String key = host + "\n" + name;
            if (!seen.containsKey(key)) {
                ExportCookie cookie = new ExportCookie(name, value, host);
                seen.put(key, cookie);
                account.cookies.add(cookie);
            }
        }
    }

    private static boolean hasBadChars(String s, boolean isName) {
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch <= 0x20 || ch == 0x7f || ch == ';') return true;
            if (isName && ch == '=') return true;
        }
        return false;
    }

    /** Payload JSON persis struktur cadangan desktop. */
    static String buildPayloadJson(List<ExportAccount> accounts, long exportedAtMs) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"version\":1,\"exportedAtMs\":").append(exportedAtMs);
        sb.append(",\"accounts\":[");
        for (int i = 0; i < accounts.size(); i++) {
            ExportAccount a = accounts.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"id\":").append(quote(a.id));
            sb.append(",\"alias\":").append(quote(a.alias));
            sb.append(",\"email\":null,\"displayName\":null,\"note\":\"\"");
            sb.append(",\"createdAtMs\":").append(exportedAtMs);
            sb.append(",\"autoAlias\":false,\"proxyUrl\":null,\"vpnConfigLink\":null");
            sb.append(",\"vpnConfigPort\":null,\"timezone\":null,\"avatarUrl\":null");
            sb.append(",\"quotaText\":null,\"quotaPercent\":null,\"quotaDetail\":null");
            sb.append(",\"authState\":\"authenticated\",\"cookieExpiresAtMs\":null");
            sb.append(",\"cookieSessionOnly\":false,\"lastSyncedAtMs\":null");
            sb.append(",\"pinned\":false,\"tags\":[],\"emailLocked\":false}");
        }
        sb.append("],\"accountCookies\":{");
        for (int i = 0; i < accounts.size(); i++) {
            ExportAccount a = accounts.get(i);
            if (i > 0) sb.append(',');
            sb.append(quote(a.id)).append(":[");
            for (int j = 0; j < a.cookies.size(); j++) {
                ExportCookie c = a.cookies.get(j);
                if (j > 0) sb.append(',');
                // Atribut asli tidak diketahui dari getCookie: path "/", secure
                // true, httpOnly false, sisanya null (desktop menormalkan).
                sb.append("{\"name\":").append(quote(c.name));
                sb.append(",\"value\":").append(quote(c.value));
                sb.append(",\"domain\":").append(quote(c.domain));
                sb.append(",\"path\":\"/\",\"secure\":true,\"httpOnly\":false");
                sb.append(",\"sameSite\":null,\"expirationDate\":null");
                sb.append(",\"hostOnly\":null,\"session\":null}");
            }
            sb.append(']');
        }
        sb.append("},\"groupChats\":[],\"externalAgents\":[],\"skills\":[]");
        sb.append(",\"plugins\":[],\"siteAdapterOverrides\":[]}");
        return sb.toString();
    }

    /**
     * Envelope JSON terenkripsi siap ditulis ke file .musebackup.
     * Plaintext payload dikosongkan oleh BackupCrypto.encrypt sesudah dipakai.
     */
    static String buildEnvelopeJson(String password, List<ExportAccount> accounts,
                                    long exportedAtMs)
            throws BackupCrypto.BadFormatException {
        byte[] payload = buildPayloadJson(accounts, exportedAtMs)
                .getBytes(StandardCharsets.UTF_8);
        BackupCrypto.Encrypted enc = BackupCrypto.encrypt(password, payload);
        int cookieAccountCount = 0;
        for (ExportAccount a : accounts) {
            if (!a.cookies.isEmpty()) cookieAccountCount++;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("{\"format\":\"muse-switcher-backup-v1\",\"version\":1");
        sb.append(",\"kdf\":\"pbkdf2-sha256\",\"iterations\":").append(enc.iterations);
        sb.append(",\"cipher\":\"AES-256-GCM\"");
        sb.append(",\"salt\":").append(quote(enc.saltB64));
        sb.append(",\"iv\":").append(quote(enc.ivB64));
        sb.append(",\"tag\":").append(quote(enc.tagB64));
        sb.append(",\"ciphertext\":").append(quote(enc.ciphertextB64));
        sb.append(",\"exportedAtMs\":").append(exportedAtMs);
        sb.append(",\"summary\":{\"accountCount\":").append(accounts.size());
        sb.append(",\"cookieAccountCount\":").append(cookieAccountCount);
        sb.append(",\"groupCount\":0,\"skillCount\":0,\"pluginCount\":0}}");
        return sb.toString();
    }

    /** Kutip string JSON dengan escape yang benar. */
    static String quote(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (ch < 0x20) {
                        sb.append(String.format("\\u%04x", (int) ch));
                    } else {
                        sb.append(ch);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
