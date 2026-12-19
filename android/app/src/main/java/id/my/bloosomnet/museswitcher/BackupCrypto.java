package id.my.bloosomnet.museswitcher;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Dekripsi file cadangan Muse Switcher desktop (format muse-switcher-backup-v1).
 *
 * Kunci = PBKDF2-HMAC-SHA256(kata sandi UTF-8, salt, iterations, 32 byte),
 * isi = AES-256-GCM, tag 16 byte terpisah dari ciphertext di envelope.
 *
 * PBKDF2 diimplementasikan manual di atas Mac HmacSHA256 supaya byte kata
 * sandi persis UTF-8 seperti sisi desktop. PBEKeySpec/SecretKeyFactory tidak
 * menjamin pengkodean itu sama di semua platform (Java desktop mengambil
 * 8 bit bawah tiap char), jadi tidak dipakai di sini.
 *
 * Kelas ini murni Java standar (tanpa Android) supaya logika yang sama persis
 * bisa diuji bolak-balik di JVM desktop.
 */
final class BackupCrypto {
    private BackupCrypto() { }

    /** Kata sandi salah / isi file diubah: tag GCM tidak cocok. */
    static final class WrongPasswordException extends Exception {
        WrongPasswordException() { super("kata sandi salah atau file rusak"); }
    }

    /** Envelope tidak sesuai format yang diharapkan. */
    static final class BadFormatException extends Exception {
        BadFormatException(String msg) { super(msg); }
    }

    static final int MAX_ITERATIONS = 2_000_000;

    /** Iterasi PBKDF2 untuk file yang dibuat aplikasi HP (ekspor ke desktop). */
    static final int EXPORT_ITERATIONS = 150_000;

    /** Hasil encrypt(): field envelope siap ditulis, semua base64 standar. */
    static final class Encrypted {
        final int iterations;
        final String saltB64, ivB64, tagB64, ciphertextB64;
        Encrypted(int iterations, String saltB64, String ivB64,
                  String tagB64, String ciphertextB64) {
            this.iterations = iterations;
            this.saltB64 = saltB64;
            this.ivB64 = ivB64;
            this.tagB64 = tagB64;
            this.ciphertextB64 = ciphertextB64;
        }
    }

    /**
     * Pasangan decrypt(): enkripsi payload dengan kata sandi.
     * Salt 16 byte dan iv 12 byte acak dari SecureRandom, kunci
     * PBKDF2-HMAC-SHA256 150000 iterasi, AES-256-GCM tag 16 byte terpisah.
     *
     * Array plaintext yang diberikan dikosongkan sesudah dipakai (pemanggil
     * tidak boleh memakainya lagi), begitu juga kunci turunannya.
     */
    static Encrypted encrypt(String password, byte[] plaintext)
            throws BadFormatException {
        if (password == null || password.isEmpty()) {
            throw new BadFormatException("kata sandi ekspor kosong");
        }
        if (plaintext == null || plaintext.length == 0) {
            throw new BadFormatException("isi ekspor kosong");
        }
        SecureRandom random = new SecureRandom();
        byte[] salt = new byte[16];
        byte[] iv = new byte[12];
        random.nextBytes(salt);
        random.nextBytes(iv);
        byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);
        byte[] key = null;
        byte[] ctAndTag = null;
        try {
            key = pbkdf2HmacSha256(passwordBytes, salt, EXPORT_ITERATIONS, 32);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, iv));
            ctAndTag = cipher.doFinal(plaintext);
            // Java GCM menempelkan tag 16 byte di akhir; envelope menyimpannya terpisah.
            int ctLen = ctAndTag.length - 16;
            byte[] ciphertext = Arrays.copyOfRange(ctAndTag, 0, ctLen);
            byte[] tag = Arrays.copyOfRange(ctAndTag, ctLen, ctAndTag.length);
            Base64.Encoder b64 = Base64.getEncoder();
            Encrypted out = new Encrypted(EXPORT_ITERATIONS,
                    b64.encodeToString(salt), b64.encodeToString(iv),
                    b64.encodeToString(tag), b64.encodeToString(ciphertext));
            Arrays.fill(ciphertext, (byte) 0);
            Arrays.fill(tag, (byte) 0);
            return out;
        } catch (GeneralSecurityException e) {
            throw new BadFormatException("enkripsi tidak didukung di perangkat ini");
        } finally {
            if (key != null) Arrays.fill(key, (byte) 0);
            if (ctAndTag != null) Arrays.fill(ctAndTag, (byte) 0);
            Arrays.fill(passwordBytes, (byte) 0);
            Arrays.fill(plaintext, (byte) 0);
            Arrays.fill(salt, (byte) 0);
            Arrays.fill(iv, (byte) 0);
        }
    }

    /**
     * @return plaintext payload (JSON), pemanggil wajib mengosongkannya sesudah dipakai.
     */
    static byte[] decrypt(String password, int iterations,
                          String saltB64, String ivB64, String tagB64, String ciphertextB64)
            throws WrongPasswordException, BadFormatException {
        if (iterations < 1 || iterations > MAX_ITERATIONS) {
            throw new BadFormatException("jumlah iterasi di file tidak wajar");
        }
        byte[] salt = decode(saltB64, "salt");
        byte[] iv = decode(ivB64, "iv");
        byte[] tag = decode(tagB64, "tag");
        byte[] ciphertext = decode(ciphertextB64, "ciphertext");
        if (salt.length < 8) throw new BadFormatException("salt di file terlalu pendek");
        if (iv.length != 12) throw new BadFormatException("iv di file bukan 12 byte");
        if (tag.length != 16) throw new BadFormatException("tag di file bukan 16 byte");
        if (ciphertext.length == 0) throw new BadFormatException("isi file kosong");

        byte[] key = null;
        try {
            key = pbkdf2HmacSha256(password.getBytes(StandardCharsets.UTF_8),
                    salt, iterations, 32);
            // Java GCM mengharapkan tag menempel di akhir ciphertext.
            byte[] ctAndTag = new byte[ciphertext.length + tag.length];
            System.arraycopy(ciphertext, 0, ctAndTag, 0, ciphertext.length);
            System.arraycopy(tag, 0, ctAndTag, ciphertext.length, tag.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, iv));
            try {
                return cipher.doFinal(ctAndTag);
            } catch (GeneralSecurityException e) {
                // AEADBadTagException dan kawan-kawannya: kata sandi salah
                // atau file rusak/diubah. Tidak dibedakan ke user.
                throw new WrongPasswordException();
            } finally {
                Arrays.fill(ctAndTag, (byte) 0);
            }
        } catch (GeneralSecurityException e) {
            throw new BadFormatException("dekripsi tidak didukung di perangkat ini");
        } finally {
            if (key != null) Arrays.fill(key, (byte) 0);
            Arrays.fill(salt, (byte) 0);
            Arrays.fill(ciphertext, (byte) 0);
        }
    }

    private static byte[] decode(String b64, String field) throws BadFormatException {
        if (b64 == null || b64.isEmpty()) {
            throw new BadFormatException("field " + field + " tidak ada di file");
        }
        try {
            return Base64.getDecoder().decode(b64.trim());
        } catch (IllegalArgumentException e) {
            throw new BadFormatException("field " + field + " bukan base64 yang valid");
        }
    }

    /** PBKDF2 (RFC 2898) dengan PRF HMAC-SHA256. */
    static byte[] pbkdf2HmacSha256(byte[] password, byte[] salt, int iterations, int dkLen)
            throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(password, "HmacSHA256"));
        int hLen = mac.getMacLength();
        byte[] dk = new byte[dkLen];
        byte[] block = new byte[salt.length + 4];
        System.arraycopy(salt, 0, block, 0, salt.length);
        int offset = 0;
        for (int i = 1; offset < dkLen; i++) {
            block[salt.length] = (byte) (i >>> 24);
            block[salt.length + 1] = (byte) (i >>> 16);
            block[salt.length + 2] = (byte) (i >>> 8);
            block[salt.length + 3] = (byte) i;
            byte[] u = mac.doFinal(block);
            byte[] t = u.clone();
            for (int c = 1; c < iterations; c++) {
                u = mac.doFinal(u);
                for (int j = 0; j < hLen; j++) t[j] ^= u[j];
            }
            int n = Math.min(hLen, dkLen - offset);
            System.arraycopy(t, 0, dk, offset, n);
            offset += n;
            Arrays.fill(t, (byte) 0);
            Arrays.fill(u, (byte) 0);
        }
        Arrays.fill(block, (byte) 0);
        return dk;
    }
}
