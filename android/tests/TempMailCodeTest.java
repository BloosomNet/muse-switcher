package id.my.bloosomnet.museswitcher;

/**
 * Tes JVM murni parser kode temp-mail:
 *   cd android
 *   mkdir -p /tmp/tempmail-test
 *   javac -d /tmp/tempmail-test \
 *     app/src/main/java/id/my/bloosomnet/museswitcher/TempMailCode.java \
 *     tests/TempMailCodeTest.java
 *   java -cp /tmp/tempmail-test id.my.bloosomnet.museswitcher.TempMailCodeTest
 */
public final class TempMailCodeTest {
    private static int passed;
    private static int failed;

    private static void eq(String nama, Object dapat, Object harap) {
        if (harap == null ? dapat == null : harap.equals(dapat)) {
            passed++;
        } else {
            failed++;
            System.out.println("GAGAL " + nama + ": dapat=" + dapat + " harap=" + harap);
        }
    }

    public static void main(String[] args) {
        eq("alamat temp-mail", TempMailCode.isTempMailAddress("Budi123@BloosomNet.my.id"), true);
        eq("alamat gmail ditolak", TempMailCode.isTempMailAddress("budi@gmail.com"), false);
        eq("subdomain ditolak", TempMailCode.isTempMailAddress("budi@mail.bloosomnet.my.id"), false);
        eq("normalisasi", TempMailCode.normalizeAddress("  Budi123@BLOOSOMNET.my.id "),
                "budi123@bloosomnet.my.id");
        eq("cari di nama akun", TempMailCode.findTempMailAddress("Akun budi123@bloosomnet.my.id"),
                "budi123@bloosomnet.my.id");

        eq("kode meta inggris", TempMailCode.extractCode(
                "Your Muse confirmation code is 482913. It expires in 10 minutes."), "482913");
        eq("kode indonesia", TempMailCode.extractCode(
                "Kode verifikasi kamu: 731205. Jangan bagikan kode ini."), "731205");
        eq("kode di subjek", TempMailCode.extractCode("482913 is your Meta login code"), "482913");
        eq("kode html", TempMailCode.extractCode(
                "<html><style>.a{color:#123456}</style><body><p>Your code</p>"
                        + "<h1>905174</h1></body></html>"), "905174");
        eq("tanpa kode", TempMailCode.extractCode("Selamat datang di Muse tahun 2026"), null);
        eq("angka panjang bukan kode", TempMailCode.extractCode(
                "Nomor pesanan 1234567890 sudah dikirim"), null);

        eq("email meta", TempMailCode.looksLikeCodeMail(
                "Meta <noreply@meta.com>", "Your code"), true);
        eq("email lain", TempMailCode.looksLikeCodeMail(
                "promo@toko.example", "Diskon besar"), false);
        eq("subjek kode", TempMailCode.looksLikeCodeMail(
                "noreply@contoh.example", "Kode masuk kamu"), true);

        System.out.println("TempMailCodeTest: " + passed + " lolos, " + failed + " gagal");
        System.exit(failed == 0 ? 0 : 1);
    }
}
