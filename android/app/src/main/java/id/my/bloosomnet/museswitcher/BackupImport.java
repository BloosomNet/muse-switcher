package id.my.bloosomnet.museswitcher;

import android.webkit.CookieManager;

import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Impor semua akun dari file cadangan terenkripsi Muse Switcher desktop.
 *
 * Envelope: {format:"muse-switcher-backup-v1", version:1, kdf:"pbkdf2-sha256",
 * iterations, cipher:"AES-256-GCM", salt, iv, tag, ciphertext, ...} (base64).
 * Payload: {accounts:[{id,alias,email,...}],
 *           accountCookies:{<accountId>:[{name,value,domain,path,secure,
 *           httpOnly,sameSite,expirationDate,hostOnly,session}]}}.
 *
 * Cookie hanya diterima untuk muse.ai / meta.com / facebook.com dan
 * subdomainnya. Nilai cookie tidak pernah ditampilkan di UI atau log.
 */
final class BackupImport {
    private BackupImport() { }

    static final class CookieData {
        String name, value, domain, path, sameSite;
        boolean secure, httpOnly, hostOnly, session;
        double expirationDate; // detik epoch, 0 = tidak ada
    }

    static final class ImportedAccount {
        String name;
        final List<CookieData> cookies = new ArrayList<>();
        int skippedCookies; // domain lain / kedaluwarsa / tidak valid
    }

    static final class Parsed {
        final List<ImportedAccount> accounts = new ArrayList<>();
        int totalCookies;
        int skippedCookies;
    }

    /** Kesalahan yang pesannya aman ditampilkan ke user (Bahasa Indonesia). */
    static final class ImportException extends Exception {
        ImportException(String msg) { super(msg); }
    }

    private static final String[] ALLOWED_DOMAINS = {"muse.ai", "meta.com", "facebook.com"};

    /**
     * Dekripsi + parse envelope. Jalan di background thread (PBKDF2 berat).
     * Kata sandi dan plaintext dikosongkan sebisa mungkin sesudah dipakai.
     */
    static Parsed decryptAndParse(String envelopeJson, String password) throws ImportException {
        JSONObject env;
        try {
            env = new JSONObject(envelopeJson);
        } catch (Exception e) {
            throw new ImportException("File ini bukan file cadangan Muse Switcher "
                    + "(isinya bukan JSON). Pilih file hasil ekspor dari aplikasi desktop.");
        }
        if (!"muse-switcher-backup-v1".equals(env.optString("format"))) {
            throw new ImportException("Format file tidak dikenal. File harus hasil ekspor "
                    + "\"Impor/Ekspor Semua Akun\" dari Muse Switcher desktop.");
        }
        if (env.optInt("version", -1) != 1
                || !"pbkdf2-sha256".equals(env.optString("kdf"))
                || !"AES-256-GCM".equals(env.optString("cipher"))) {
            throw new ImportException("Versi format file ini belum didukung aplikasi HP. "
                    + "Perbarui aplikasi HP atau ekspor ulang dari desktop.");
        }
        int iterations = env.optInt("iterations", 0);
        byte[] plain;
        try {
            plain = BackupCrypto.decrypt(password, iterations,
                    env.optString("salt", null), env.optString("iv", null),
                    env.optString("tag", null), env.optString("ciphertext", null));
        } catch (BackupCrypto.WrongPasswordException e) {
            throw new ImportException("Kata sandi salah, atau file rusak/diubah. "
                    + "Coba lagi dengan kata sandi yang dipakai saat ekspor di desktop.");
        } catch (BackupCrypto.BadFormatException e) {
            throw new ImportException("File cadangan rusak: " + e.getMessage() + ".");
        }
        try {
            JSONObject payload = new JSONObject(new String(plain, StandardCharsets.UTF_8));
            return parsePayload(payload);
        } catch (ImportException e) {
            throw e;
        } catch (Exception e) {
            throw new ImportException("Isi file cadangan tidak bisa dibaca (format payload "
                    + "tidak dikenal). Ekspor ulang dari desktop lalu coba lagi.");
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    private static Parsed parsePayload(JSONObject payload) throws ImportException {
        JSONArray accounts = payload.optJSONArray("accounts");
        if (accounts == null || accounts.length() == 0) {
            throw new ImportException("Di dalam file tidak ada akun. "
                    + "Ekspor ulang dari desktop sesudah ada akun yang login.");
        }
        JSONObject accountCookies = payload.optJSONObject("accountCookies");
        // Nama sama di dalam file: yang terakhir menang, tidak dibuat dobel.
        Map<String, ImportedAccount> byName = new LinkedHashMap<>();
        long nowSec = System.currentTimeMillis() / 1000;
        for (int i = 0; i < accounts.length(); i++) {
            JSONObject a = accounts.optJSONObject(i);
            if (a == null) continue;
            String name = cleanName(a.optString("alias"));
            if (name.isEmpty()) name = cleanName(a.optString("email"));
            if (name.isEmpty()) name = "Akun " + (i + 1);
            ImportedAccount ia = new ImportedAccount();
            ia.name = name;
            JSONArray cookies = accountCookies == null
                    ? null : accountCookies.optJSONArray(a.optString("id"));
            if (cookies != null) {
                for (int j = 0; j < cookies.length(); j++) {
                    JSONObject c = cookies.optJSONObject(j);
                    CookieData cd = c == null ? null : parseCookie(c, nowSec);
                    if (cd == null) ia.skippedCookies++;
                    else ia.cookies.add(cd);
                }
            }
            byName.put(name.toLowerCase(Locale.ROOT), ia);
        }
        if (byName.isEmpty()) {
            throw new ImportException("Di dalam file tidak ada akun yang bisa dibaca.");
        }
        Parsed out = new Parsed();
        out.accounts.addAll(byName.values());
        for (ImportedAccount ia : out.accounts) {
            out.totalCookies += ia.cookies.size();
            out.skippedCookies += ia.skippedCookies;
        }
        return out;
    }

    private static String cleanName(String s) {
        if (s == null) return "";
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }

    /** @return null bila cookie harus disaring (domain lain, kedaluwarsa, tidak valid). */
    private static CookieData parseCookie(JSONObject c, long nowSec) {
        CookieData cd = new CookieData();
        cd.name = c.optString("name").trim();
        cd.value = c.optString("value");
        cd.domain = c.optString("domain").trim().toLowerCase(Locale.ROOT);
        cd.path = c.optString("path").trim();
        if (cd.path.isEmpty() || !cd.path.startsWith("/")) cd.path = "/";
        cd.secure = c.optBoolean("secure");
        cd.httpOnly = c.optBoolean("httpOnly");
        cd.hostOnly = c.optBoolean("hostOnly");
        cd.session = c.optBoolean("session");
        cd.sameSite = c.optString("sameSite").trim();
        cd.expirationDate = c.optDouble("expirationDate", 0);

        if (cd.name.isEmpty() || hasBadChars(cd.name, true) || hasBadChars(cd.value, false)) {
            return null;
        }
        String host = cd.domain.startsWith(".") ? cd.domain.substring(1) : cd.domain;
        if (!isAllowedHost(host)) return null;
        if (!cd.session && cd.expirationDate > 0 && cd.expirationDate <= nowSec) return null;
        return cd;
    }

    private static boolean hasBadChars(String s, boolean isName) {
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch <= 0x20 || ch == 0x7f || ch == ';') return true;
            if (isName && ch == '=') return true;
        }
        return false;
    }

    static boolean isAllowedHost(String host) {
        for (String allowed : ALLOWED_DOMAINS) {
            if (host.equals(allowed) || host.endsWith("." + allowed)) return true;
        }
        return false;
    }

    /** String cookie lengkap untuk CookieManager.setCookie. */
    static String cookieString(CookieData cd) {
        StringBuilder sb = new StringBuilder();
        sb.append(cd.name).append('=').append(cd.value);
        if (!cd.hostOnly) sb.append("; Domain=").append(cd.domain);
        sb.append("; Path=").append(cd.path);
        String sameSite = normalizeSameSite(cd.sameSite);
        // SameSite=None wajib Secure, kalau tidak ditolak Chromium.
        if (cd.secure || "None".equals(sameSite)) sb.append("; Secure");
        if (cd.httpOnly) sb.append("; HttpOnly");
        if (sameSite != null) sb.append("; SameSite=").append(sameSite);
        if (!cd.session && cd.expirationDate > 0) {
            sb.append("; Expires=").append(httpDate((long) cd.expirationDate * 1000L));
        }
        return sb.toString();
    }

    static String cookieUrl(CookieData cd) {
        String host = cd.domain.startsWith(".") ? cd.domain.substring(1) : cd.domain;
        return "https://" + host + "/";
    }

    private static String normalizeSameSite(String s) {
        if (s == null) return null;
        switch (s.toLowerCase(Locale.ROOT)) {
            case "no_restriction":
            case "none":
                return "None";
            case "lax":
                return "Lax";
            case "strict":
                return "Strict";
            default: // "unspecified" dan lain-lain: jangan pasang atributnya
                return null;
        }
    }

    private static String httpDate(long epochMs) {
        SimpleDateFormat f = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("GMT"));
        return f.format(new Date(epochMs));
    }

    interface DoneCallback {
        /** @param installed jumlah cookie yang diterima CookieManager. */
        void onDone(int installed, int total);
    }

    /**
     * Pasang cookie ke profil WebView akun ini, sebelum muse.ai dibuka.
     * Harus dipanggil dari UI thread. Bila multi-profil tidak didukung HP,
     * cookie masuk ke jar default (berbagi antar akun) dan pemanggil wajib
     * sudah memperingatkan user.
     *
     * @param clearFirst true untuk akun yang ditimpa: cookie lama profil ini
     *                   dihapus dulu supaya sesi lama tidak nyangkut.
     */
    static void installCookies(String profile, List<CookieData> cookies,
                               boolean clearFirst, DoneCallback done) {
        CookieManager cm;
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            cm = ProfileStore.getInstance().getOrCreateProfile(profile).getCookieManager();
        } else {
            cm = CookieManager.getInstance();
        }
        cm.setAcceptCookie(true);
        Runnable setAll = () -> {
            if (cookies.isEmpty()) {
                cm.flush();
                done.onDone(0, 0);
                return;
            }
            AtomicInteger remaining = new AtomicInteger(cookies.size());
            AtomicInteger installed = new AtomicInteger(0);
            for (CookieData cd : cookies) {
                cm.setCookie(cookieUrl(cd), cookieString(cd), ok -> {
                    if (Boolean.TRUE.equals(ok)) installed.incrementAndGet();
                    if (remaining.decrementAndGet() == 0) {
                        cm.flush();
                        done.onDone(installed.get(), cookies.size());
                    }
                });
            }
        };
        if (clearFirst) {
            cm.removeAllCookies(removed -> setAll.run());
        } else {
            setAll.run();
        }
    }
}
