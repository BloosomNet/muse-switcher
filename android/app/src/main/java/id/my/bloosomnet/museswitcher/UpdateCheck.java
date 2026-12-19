package id.my.bloosomnet.museswitcher;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Logika update otomatis dari GitHub Releases repo BloosomNet/muse-switcher.
 *
 * Aset APK di rilis desktop berpola Muse-Switcher-HP-<versi>.apk dengan
 * pendamping Muse-Switcher-HP-<versi>.apk.sha256 (atau ...-<versi>.sha256).
 * Versi APK disamakan dengan versi desktop, contoh 1.7.21.
 *
 * Kelas ini murni Java standar (tanpa Android) supaya perbandingan versi,
 * pemilihan aset, dan verifikasi checksum bisa diuji di JVM desktop.
 * API GitHub publik, tanpa token.
 */
final class UpdateCheck {
    private UpdateCheck() { }

    static final String LATEST_RELEASE_URL =
            "https://api.github.com/repos/BloosomNet/muse-switcher/releases/latest";

    static final class UpdateInfo {
        final String version;      // contoh "1.7.22"
        final String apkName;      // contoh "Muse-Switcher-HP-1.7.22.apk"
        final String apkUrl;
        final String sha256Name;   // null bila aset .sha256 tidak ada di rilis
        final String sha256Url;
        UpdateInfo(String version, String apkName, String apkUrl,
                   String sha256Name, String sha256Url) {
            this.version = version;
            this.apkName = apkName;
            this.apkUrl = apkUrl;
            this.sha256Name = sha256Name;
            this.sha256Url = sha256Url;
        }
    }

    private static final Pattern APK_ASSET =
            Pattern.compile("^Muse-Switcher-HP-(\\d+(?:\\.\\d+)*)\\.apk$");
    private static final Pattern NAME_FIELD =
            Pattern.compile("\"name\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern DOWNLOAD_FIELD =
            Pattern.compile("\"browser_download_url\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern SHA256_HEX =
            Pattern.compile("\\b[0-9a-fA-F]{64}\\b");

    /**
     * Cari aset APK HP di JSON rilis terbaru GitHub.
     * @return info update, atau null bila rilis tidak membawa aset APK HP.
     */
    static UpdateInfo findApkAsset(String releaseJson) {
        if (releaseJson == null) return null;
        String apkName = null, apkVersion = null, apkUrl = null;
        String shaName = null, shaUrl = null;
        // Di JSON GitHub, field "name" aset muncul sebelum
        // "browser_download_url" milik aset yang sama. Pindai berurutan:
        // nama terakhir yang terlihat dipasangkan dengan URL unduh berikutnya.
        Matcher names = NAME_FIELD.matcher(releaseJson);
        Matcher urls = DOWNLOAD_FIELD.matcher(releaseJson);
        int searchFrom = 0;
        String pendingName = null;
        while (true) {
            boolean hasName = names.find(searchFrom);
            boolean hasUrl = urls.find(searchFrom);
            if (!hasName && !hasUrl) break;
            if (hasName && (!hasUrl || names.start() < urls.start())) {
                pendingName = names.group(1);
                searchFrom = names.end();
            } else {
                String url = urls.group(1);
                searchFrom = urls.end();
                if (pendingName == null) continue;
                Matcher apk = APK_ASSET.matcher(pendingName);
                if (apk.matches()) {
                    apkName = pendingName;
                    apkVersion = apk.group(1);
                    apkUrl = url;
                } else if (pendingName.endsWith(".sha256")) {
                    // Simpan dulu; dicocokkan dengan nama APK sesudah pindai
                    // selesai karena urutan aset tidak dijamin.
                    if (shaName == null || isShaForApk(pendingName, apkName)) {
                        shaName = pendingName;
                        shaUrl = url;
                    }
                }
                pendingName = null;
            }
        }
        if (apkName == null || apkUrl == null) return null;
        if (shaName != null && !isShaForApk(shaName, apkName)) {
            // Aset .sha256 yang ketemu bukan pendamping APK ini: anggap tidak
            // ada, pemanggil wajib gagal tertutup (tidak memasang tanpa cek).
            shaName = null;
            shaUrl = null;
        }
        return new UpdateInfo(apkVersion, apkName, apkUrl, shaName, shaUrl);
    }

    private static boolean isShaForApk(String shaName, String apkName) {
        if (apkName == null) return false;
        if (shaName.equals(apkName + ".sha256")) return true;
        // Bentuk alternatif: Muse-Switcher-HP-<versi>.sha256
        String base = apkName.substring(0, apkName.length() - ".apk".length());
        return shaName.equals(base + ".sha256");
    }

    /**
     * Bandingkan versi titik-angka, contoh "1.7.21" lawan "1.7.22".
     * Awalan "v" dan akhiran "-..." diabaikan. Bagian yang hilang dianggap 0.
     * @return negatif bila a lebih lama, 0 bila sama, positif bila a lebih baru.
     */
    static int compareVersions(String a, String b) {
        int[] pa = parseVersion(a);
        int[] pb = parseVersion(b);
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int va = i < pa.length ? pa[i] : 0;
            int vb = i < pb.length ? pb[i] : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private static int[] parseVersion(String v) {
        if (v == null) return new int[0];
        String s = v.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        int dash = s.indexOf('-');
        if (dash >= 0) s = s.substring(0, dash);
        if (s.isEmpty()) return new int[0];
        String[] parts = s.split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].trim());
            } catch (NumberFormatException e) {
                out[i] = 0;
            }
        }
        return out;
    }

    /** SHA256 heksadesimal huruf kecil dari seluruh isi stream. */
    static String sha256Hex(InputStream in) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 tidak didukung di perangkat ini");
        }
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) digest.update(buf, 0, n);
        StringBuilder sb = new StringBuilder(64);
        for (byte b : digest.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /**
     * Ambil checksum yang diharapkan dari isi file .sha256.
     * Format umum: "<hex>  <nama file>" atau hanya hex-nya.
     * @return hex 64 karakter huruf kecil, atau null bila tidak ketemu.
     */
    static String parseExpectedSha256(String sha256FileContent) {
        if (sha256FileContent == null) return null;
        Matcher m = SHA256_HEX.matcher(sha256FileContent);
        return m.find() ? m.group().toLowerCase(java.util.Locale.ROOT) : null;
    }

    /** Cocok hanya bila keduanya hex 64 karakter dan sama (abaikan besar kecil). */
    static boolean checksumMatches(String actualHex, String expectedHex) {
        if (actualHex == null || expectedHex == null) return false;
        return actualHex.trim().equalsIgnoreCase(expectedHex.trim())
                && actualHex.trim().length() == 64;
    }
}
