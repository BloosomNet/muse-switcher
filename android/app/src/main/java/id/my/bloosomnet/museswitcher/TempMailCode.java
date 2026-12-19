package id.my.bloosomnet.museswitcher;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Logika murni kode verifikasi temp-mail bloosomnet.
 * Tanpa Android supaya bisa dites di JVM biasa (tests/TempMailCodeTest.java).
 *
 * Kode tidak pernah disimpan; kelas ini hanya mengenali alamat temp-mail
 * kita dan menarik kode angka dari isi email Muse/Meta.
 */
final class TempMailCode {
    static final String DOMAIN = "bloosomnet.my.id";
    static final String API_BASE = "https://mail.bloosomnet.my.id";

    private static final Pattern EMAIL = Pattern.compile(
            "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    // Kata kunci di dekat kode, Indonesia dan Inggris.
    private static final Pattern NEAR_KEYWORD = Pattern.compile(
            "(?i)(?:kode|code|verifikasi|verification|confirm|otp|pin)"
                    + "[^0-9]{0,40}([0-9]{4,8})(?![0-9])");
    private static final Pattern SIX_DIGITS = Pattern.compile("(?<![0-9])([0-9]{6})(?![0-9])");
    private static final Pattern ANY_CODE = Pattern.compile("(?<![0-9])([0-9]{4,8})(?![0-9])");

    private TempMailCode() { }

    /** Alamat temp-mail kita: domain persis bloosomnet.my.id. */
    static boolean isTempMailAddress(String value) {
        String addr = normalizeAddress(value);
        return addr != null && addr.endsWith("@" + DOMAIN);
    }

    /** Rapikan alamat: trim, huruf kecil, buang tanda baca pinggir. */
    static String normalizeAddress(String value) {
        if (value == null) return null;
        Matcher m = EMAIL.matcher(value.trim());
        if (!m.find()) return null;
        return m.group().toLowerCase(Locale.ROOT);
    }

    /** Cari alamat temp-mail kita di teks bebas, mis. nama akun. */
    static String findTempMailAddress(String text) {
        if (text == null) return null;
        Matcher m = EMAIL.matcher(text);
        while (m.find()) {
            String addr = m.group().toLowerCase(Locale.ROOT);
            if (addr.endsWith("@" + DOMAIN)) return addr;
        }
        return null;
    }

    /** Email ini dari Muse/Meta atau soal kode verifikasi? */
    static boolean looksLikeCodeMail(String from, String subject) {
        String f = from == null ? "" : from.toLowerCase(Locale.ROOT);
        String s = subject == null ? "" : subject.toLowerCase(Locale.ROOT);
        if (f.contains("meta") || f.contains("muse") || f.contains("facebook")
                || f.contains("instagram")) return true;
        return s.contains("kode") || s.contains("code")
                || s.contains("verifikasi") || s.contains("verification")
                || s.contains("confirm") || s.contains("masuk") || s.contains("login");
    }

    /**
     * Tarik kode verifikasi dari subjek/isi email.
     * Urutan: angka dekat kata kunci kode, lalu 6 angka berdiri sendiri
     * (format Meta), lalu 4-8 angka. Tahun dan angka panjang diabaikan
     * sebisa mungkin lewat batas kata angka di pola.
     */
    static String extractCode(String text) {
        if (text == null || text.isEmpty()) return null;
        String clean = stripHtml(text);
        Matcher near = NEAR_KEYWORD.matcher(clean);
        String best = null;
        while (near.find()) {
            String cand = near.group(1);
            if (cand.length() == 6) return cand;
            if (best == null) best = cand;
        }
        if (best != null) return best;
        Matcher six = SIX_DIGITS.matcher(clean);
        while (six.find()) {
            String cand = six.group(1);
            if (!looksLikeYearRun(clean, six.start())) return cand;
        }
        Matcher any = ANY_CODE.matcher(clean);
        while (any.find()) {
            String cand = any.group(1);
            if (cand.length() == 4 && isYear(cand)) continue;
            return cand;
        }
        return null;
    }

    private static boolean isYear(String cand) {
        try {
            int y = Integer.parseInt(cand);
            return y >= 2020 && y <= 2035;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean looksLikeYearRun(String text, int start) {
        return false;
    }

    /** Buang tag HTML dan entitas umum supaya angka di markup tidak ikut. */
    static String stripHtml(String text) {
        if (text == null) return "";
        String out = text.replaceAll("(?is)<style.*?</style>", " ")
                .replaceAll("(?is)<script.*?</script>", " ")
                .replaceAll("<[^>]+>", " ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replaceAll("\\s+", " ");
        return out.trim();
    }
}
