package id.my.bloosomnet.museswitcher;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Sesi dan catatan sinkron tersimpan lokal (SharedPreferences privat).
 *
 * Isinya: alamat server, username, token, kata sandi, versi blob terakhir,
 * waktu sinkron terakhir, status terakhir, accountUpdatedAt + tombstones
 * (kunci id sinkron akun; pemetaan profil<->id sinkron di bawah yang
 * mengikatnya ke profil lokal), dan pemetaan profil lokal ke id sinkron.
 *
 * Kata sandi memang disimpan di sini, di penyimpanan privat aplikasi,
 * supaya sinkron otomatis bisa jalan tanpa user mengetik ulang tiap kali.
 * Itu berarti HP yang sudah terbuka kuncinya sama sensitifnya dengan kata
 * sandi sinkron itu sendiri; UI memperingatkan hal ini. Kata sandi tidak
 * pernah dikirim ke server (yang dikirim authKey turunannya) dan tidak
 * pernah ditulis ke log.
 */
final class SyncStore {
    private SyncStore() { }

    private static final String PREF = "sinkron";

    private static final String KEY_SERVER = "server";
    private static final String KEY_USERNAME = "username";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_PASSWORD = "password";
    private static final String KEY_LAST_VERSION = "lastVersion";
    private static final String KEY_LAST_SYNC = "lastSyncMs";
    private static final String KEY_LAST_STATUS = "lastStatus";
    private static final String KEY_UPDATED_AT = "accountUpdatedAt";
    private static final String KEY_TOMBSTONES = "tombstones";
    private static final String KEY_MAPPING = "profileToSyncId";

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    // ---- Sesi ----

    static String server(Context ctx) {
        String s = prefs(ctx).getString(KEY_SERVER, null);
        return s == null || s.trim().isEmpty() ? SyncClient.DEFAULT_SERVER : s;
    }

    static String username(Context ctx) {
        String s = prefs(ctx).getString(KEY_USERNAME, "");
        return s == null ? "" : s;
    }

    static String token(Context ctx) {
        return prefs(ctx).getString(KEY_TOKEN, null);
    }

    static String password(Context ctx) {
        return prefs(ctx).getString(KEY_PASSWORD, null);
    }

    static boolean isLoggedIn(Context ctx) {
        String token = token(ctx);
        String password = password(ctx);
        return token != null && !token.isEmpty()
                && password != null && !password.isEmpty();
    }

    static void saveSession(Context ctx, String server, String username,
                            String token, String password) {
        prefs(ctx).edit()
                .putString(KEY_SERVER, server)
                .putString(KEY_USERNAME, username)
                .putString(KEY_TOKEN, token)
                .putString(KEY_PASSWORD, password)
                .apply();
    }

    /**
     * Keluar: token dan kata sandi dibuang. Server, username, catatan
     * updatedAt/tombstone, dan pemetaan profil dipertahankan supaya masuk
     * lagi tidak membuat akun dobel atau menghidupkan akun terhapus.
     */
    static void clearSession(Context ctx) {
        prefs(ctx).edit()
                .remove(KEY_TOKEN)
                .remove(KEY_PASSWORD)
                .putLong(KEY_LAST_VERSION, 0)
                .apply();
    }

    static long lastVersion(Context ctx) {
        return prefs(ctx).getLong(KEY_LAST_VERSION, 0);
    }

    static long lastSyncMs(Context ctx) {
        return prefs(ctx).getLong(KEY_LAST_SYNC, 0);
    }

    static String lastStatus(Context ctx) {
        String s = prefs(ctx).getString(KEY_LAST_STATUS, "");
        return s == null ? "" : s;
    }

    static void saveSyncResult(Context ctx, long version, long syncMs,
                               String status) {
        prefs(ctx).edit()
                .putLong(KEY_LAST_VERSION, version)
                .putLong(KEY_LAST_SYNC, syncMs)
                .putString(KEY_LAST_STATUS, status)
                .apply();
    }

    static void saveStatus(Context ctx, String status) {
        prefs(ctx).edit().putString(KEY_LAST_STATUS, status).apply();
    }

    // ---- Meta gabung (updatedAt + tombstone, kunci id sinkron) ----

    static SyncMerge.Meta loadMeta(Context ctx) {
        SyncMerge.Meta meta = new SyncMerge.Meta();
        readTimes(prefs(ctx).getString(KEY_UPDATED_AT, ""), meta.accountUpdatedAt);
        readTimes(prefs(ctx).getString(KEY_TOMBSTONES, ""), meta.tombstones);
        return meta;
    }

    static void saveMeta(Context ctx, SyncMerge.Meta meta) {
        prefs(ctx).edit()
                .putString(KEY_UPDATED_AT, writeTimes(meta.accountUpdatedAt))
                .putString(KEY_TOMBSTONES, writeTimes(meta.tombstones))
                .apply();
    }

    /** Catat akun diubah sekarang (tambah/ubah/VPN/sesi berubah). */
    static void stampUpdated(Context ctx, String syncId, long nowMs) {
        SyncMerge.Meta meta = loadMeta(ctx);
        meta.accountUpdatedAt.put(syncId, nowMs);
        // Ubahan sesudah penghapusan menghidupkan akun lagi.
        Long tombstone = meta.tombstones.get(syncId);
        if (tombstone != null && tombstone < nowMs) {
            meta.tombstones.remove(syncId);
        }
        saveMeta(ctx, meta);
    }

    /** Catat akun dihapus sekarang; tombstone ini yang menyebar ke PC. */
    static void stampDeleted(Context ctx, String syncId, long nowMs) {
        SyncMerge.Meta meta = loadMeta(ctx);
        meta.tombstones.put(syncId, nowMs);
        meta.accountUpdatedAt.remove(syncId);
        saveMeta(ctx, meta);
    }

    // Format baris: id<tab>waktuMs. Id tidak mengandung tab/baris baru
    // (id PC uuid, id HP "hp-<profil>"), jadi aman.
    private static void readTimes(String raw, Map<String, Long> out) {
        if (raw == null || raw.isEmpty()) return;
        for (String line : raw.split("\n")) {
            String[] p = line.split("\t", 2);
            if (p.length != 2 || p[0].isEmpty()) continue;
            try {
                long t = Long.parseLong(p[1].trim());
                if (t > 0) out.put(p[0], t);
            } catch (NumberFormatException ignored) { }
        }
    }

    private static String writeTimes(Map<String, Long> times) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Long> e : times.entrySet()) {
            if (e.getValue() == null || e.getValue() <= 0) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(e.getKey()).append('\t').append(e.getValue());
        }
        return sb.toString();
    }

    // ---- Pemetaan profil lokal <-> id sinkron ----

    /**
     * Id sinkron stabil untuk profil ini. Akun asal PC memakai id dari
     * payload PC; akun asli HP memakai "hp-<profil>" seperti ekspor ke PC.
     */
    static String syncIdFor(Context ctx, String profile) {
        String mapped = loadMapping(ctx).get(profile);
        return mapped == null || mapped.isEmpty() ? "hp-" + profile : mapped;
    }

    static Map<String, String> loadMapping(Context ctx) {
        Map<String, String> out = new LinkedHashMap<>();
        String raw = prefs(ctx).getString(KEY_MAPPING, "");
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            String[] p = line.split("\t", 2);
            if (p.length == 2 && !p[0].isEmpty() && !p[1].isEmpty()) {
                out.put(p[0], p[1]);
            }
        }
        return out;
    }

    static void saveMapping(Context ctx, Map<String, String> mapping) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : mapping.entrySet()) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(e.getKey()).append('\t').append(e.getValue());
        }
        prefs(ctx).edit().putString(KEY_MAPPING, sb.toString()).apply();
    }

    static void setMapping(Context ctx, String profile, String syncId) {
        Map<String, String> mapping = loadMapping(ctx);
        mapping.put(profile, syncId);
        saveMapping(ctx, mapping);
    }

    static void removeMapping(Context ctx, String profile) {
        Map<String, String> mapping = loadMapping(ctx);
        if (mapping.remove(profile) != null) saveMapping(ctx, mapping);
    }
}
