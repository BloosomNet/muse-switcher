package id.my.bloosomnet.museswitcher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gabung akun lokal HP dengan payload sinkron dari server.
 *
 * Payload sama persis dengan payload cadangan desktop
 * (muse-switcher-backup-v1): {version, exportedAtMs, accounts,
 * accountCookies, groupChats, externalAgents, skills, plugins,
 * siteAdapterOverrides}, ditambah syncMeta {accountUpdatedAt, tombstones}
 * yang mencatat kapan tiap akun terakhir diubah dan kapan akun dihapus.
 *
 * Aturan gabung per akun (kunci = id akun yang stabil):
 * - Ubahan lebih baru menang (accountUpdatedAt lebih besar). Seri: lokal
 *   menang, supaya cookie tidak dipasang ulang tanpa perlu.
 * - Tombstone (catatan hapus) yang lebih baru atau sama dengan ubahan
 *   terakhir menghapus akun di semua perangkat. Akun yang diubah lagi
 *   sesudah tombstone hidup lagi.
 * - Akun yang hanya ada di satu sisi tetap dipertahankan.
 * - Pemenang tanpa cookie tidak menghapus cookie pihak kalah: akun yang
 *   belum login di HP (cookie kosong) tapi diubah (mis. VPN-nya) tidak
 *   boleh membuang sesi login dari PC, begitu juga sebaliknya.
 * - Field akun lain dari desktop (proxyUrl, timezone, pinned, tags, ...)
 *   dan field payload lain (groupChats, skills, plugins, ...) dipertahankan
 *   apa adanya saat HP mengunggah hasil gabungan, supaya sinkron dari HP
 *   tidak menghapus data yang hanya dikenal desktop.
 *
 * Kelas ini murni Java standar (tanpa Android, tanpa org.json) supaya logika
 * gabungnya bisa diuji di JVM desktop. Nilai cookie tidak pernah di-log.
 */
final class SyncMerge {
    private SyncMerge() { }

    /** Tombstone lebih tua dari ini dibuang saat gabung (semua perangkat
     *  yang aktif pasti sudah menerima penghapusannya). */
    static final long TOMBSTONE_KEEP_MS = 180L * 24 * 60 * 60 * 1000;

    static final class Cookie {
        String name, value, domain, path, sameSite;
        boolean secure, httpOnly, hostOnly, session;
        double expirationDate; // detik epoch, 0 = tidak ada
    }

    static final class Account {
        String id;
        String alias;
        String vpnConfigLink; // null bila tidak ada
        final List<Cookie> cookies = new ArrayList<>();
        /** Field akun asli dari payload desktop, dipertahankan saat unggah. */
        Map<String, Object> raw;
        Account(String id, String alias) {
            this.id = id;
            this.alias = alias;
        }
    }

    static final class Meta {
        final Map<String, Long> accountUpdatedAt = new LinkedHashMap<>();
        final Map<String, Long> tombstones = new LinkedHashMap<>();

        Meta copy() {
            Meta m = new Meta();
            m.accountUpdatedAt.putAll(accountUpdatedAt);
            m.tombstones.putAll(tombstones);
            return m;
        }

        long updatedAt(String id) {
            Long v = accountUpdatedAt.get(id);
            return v == null ? 0 : v;
        }

        long tombstoneAt(String id) {
            Long v = tombstones.get(id);
            return v == null ? 0 : v;
        }
    }

    static final class Payload {
        final List<Account> accounts = new ArrayList<>();
        final Meta meta = new Meta();
        /** Field payload selain accounts/accountCookies/syncMeta, apa adanya. */
        final Map<String, Object> extras = new LinkedHashMap<>();
    }

    static final class Result {
        /** Semua akun hasil gabungan, siap diunggah dan diterapkan lokal. */
        final List<Account> accounts = new ArrayList<>();
        final Meta meta = new Meta();
        /** Id akun yang versi servernya menang: cookie + VPN + nama dari
         *  server harus dipasang ke profil lokalnya. */
        final Set<String> installFromRemote = new LinkedHashSet<>();
        /** Id akun yang harus dihapus dari daftar lokal (tombstone menang). */
        final Set<String> deleteLocal = new LinkedHashSet<>();
    }

    // ---- Parse payload dari server ----

    static Payload parsePayload(String payloadJson)
            throws SyncClient.SyncException {
        Map<String, Object> root = SyncClient.Json.asMap(
                SyncClient.Json.parse(payloadJson));
        if (root == null) {
            throw new SyncClient.SyncException(
                    "Isi data sinkron di server tidak bisa dibaca.");
        }
        Payload payload = new Payload();
        for (Map.Entry<String, Object> e : root.entrySet()) {
            String key = e.getKey();
            if (!key.equals("accounts") && !key.equals("accountCookies")
                    && !key.equals("syncMeta") && !key.equals("version")
                    && !key.equals("exportedAtMs")) {
                payload.extras.put(key, e.getValue());
            }
        }
        Map<String, Object> cookiesByAccount =
                SyncClient.Json.asMap(root.get("accountCookies"));
        List<Object> accounts = SyncClient.Json.asList(root.get("accounts"));
        if (accounts != null) {
            Set<String> seen = new LinkedHashSet<>();
            for (Object item : accounts) {
                Map<String, Object> a = SyncClient.Json.asMap(item);
                if (a == null) continue;
                String id = SyncClient.Json.asString(a.get("id"));
                if (id == null || id.trim().isEmpty() || !seen.add(id)) continue;
                String alias = cleanName(SyncClient.Json.asString(a.get("alias")));
                if (alias.isEmpty()) {
                    alias = cleanName(SyncClient.Json.asString(a.get("email")));
                }
                if (alias.isEmpty()) alias = "Akun";
                Account account = new Account(id, alias);
                String vpn = SyncClient.Json.asString(a.get("vpnConfigLink"));
                account.vpnConfigLink =
                        vpn == null || vpn.trim().isEmpty() ? null : vpn.trim();
                account.raw = new LinkedHashMap<>(a);
                List<Object> cookies = cookiesByAccount == null ? null
                        : SyncClient.Json.asList(cookiesByAccount.get(id));
                if (cookies != null) {
                    for (Object cItem : cookies) {
                        Map<String, Object> c = SyncClient.Json.asMap(cItem);
                        if (c == null) continue;
                        Cookie cookie = parseCookie(c);
                        if (cookie != null) account.cookies.add(cookie);
                    }
                }
                payload.accounts.add(account);
            }
        }
        Map<String, Object> syncMeta = SyncClient.Json.asMap(root.get("syncMeta"));
        if (syncMeta != null) {
            readTimes(syncMeta.get("accountUpdatedAt"),
                    payload.meta.accountUpdatedAt);
            readTimes(syncMeta.get("tombstones"), payload.meta.tombstones);
        }
        return payload;
    }

    private static void readTimes(Object value, Map<String, Long> out) {
        Map<String, Object> map = SyncClient.Json.asMap(value);
        if (map == null) return;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            long t = SyncClient.Json.asLong(e.getValue(), 0);
            if (t > 0 && e.getKey() != null && !e.getKey().isEmpty()) {
                out.put(e.getKey(), t);
            }
        }
    }

    private static Cookie parseCookie(Map<String, Object> c) {
        Cookie cookie = new Cookie();
        cookie.name = trim(SyncClient.Json.asString(c.get("name")));
        cookie.value = SyncClient.Json.asString(c.get("value"));
        if (cookie.value == null) cookie.value = "";
        cookie.domain = trim(SyncClient.Json.asString(c.get("domain")));
        cookie.path = trim(SyncClient.Json.asString(c.get("path")));
        if (cookie.path.isEmpty() || !cookie.path.startsWith("/")) {
            cookie.path = "/";
        }
        cookie.secure = SyncClient.Json.asBool(c.get("secure"), false);
        cookie.httpOnly = SyncClient.Json.asBool(c.get("httpOnly"), false);
        cookie.hostOnly = SyncClient.Json.asBool(c.get("hostOnly"), false);
        cookie.session = SyncClient.Json.asBool(c.get("session"), false);
        cookie.sameSite = SyncClient.Json.asString(c.get("sameSite"));
        cookie.expirationDate =
                SyncClient.Json.asDouble(c.get("expirationDate"), 0);
        if (cookie.name.isEmpty() || cookie.domain.isEmpty()
                || hasBadChars(cookie.name, true)
                || hasBadChars(cookie.value, false)) {
            return null;
        }
        return cookie;
    }

    // ---- Bangun payload untuk diunggah ----

    static String buildPayloadJson(List<Account> accounts, Meta meta,
                                   Map<String, Object> extras, long nowMs) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", 1L);
        root.put("exportedAtMs", nowMs);
        List<Object> accountList = new ArrayList<>();
        Map<String, Object> cookiesByAccount = new LinkedHashMap<>();
        for (Account a : accounts) {
            accountList.add(accountToJson(a, meta.updatedAt(a.id), nowMs));
            List<Object> cookies = new ArrayList<>();
            for (Cookie c : a.cookies) cookies.add(cookieToJson(c));
            cookiesByAccount.put(a.id, cookies);
        }
        root.put("accounts", accountList);
        root.put("accountCookies", cookiesByAccount);
        // Field desktop lain dipertahankan; yang belum ada diisi kosong
        // seperti payload ekspor HP, supaya desktop tetap bisa membacanya.
        String[] knownExtras = {"groupChats", "externalAgents", "skills",
                "plugins", "siteAdapterOverrides"};
        for (String key : knownExtras) {
            Object v = extras == null ? null : extras.get(key);
            root.put(key, v == null ? new ArrayList<>() : v);
        }
        if (extras != null) {
            for (Map.Entry<String, Object> e : extras.entrySet()) {
                if (!root.containsKey(e.getKey())) root.put(e.getKey(), e.getValue());
            }
        }
        Map<String, Object> syncMeta = new LinkedHashMap<>();
        syncMeta.put("accountUpdatedAt", timesToJson(meta.accountUpdatedAt));
        syncMeta.put("tombstones", timesToJson(meta.tombstones));
        root.put("syncMeta", syncMeta);
        return SyncClient.Json.write(root);
    }

    private static Map<String, Object> timesToJson(Map<String, Long> times) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Long> e : times.entrySet()) {
            if (e.getValue() != null && e.getValue() > 0) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    private static Map<String, Object> accountToJson(Account a, long updatedAtMs,
                                                     long nowMs) {
        // Mulai dari field asli desktop bila ada, lalu timpa yang dikelola HP.
        Map<String, Object> out = a.raw == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(a.raw);
        out.put("id", a.id);
        out.put("alias", a.alias);
        if (!out.containsKey("email")) out.put("email", null);
        if (!out.containsKey("displayName")) out.put("displayName", null);
        if (!out.containsKey("note")) out.put("note", "");
        if (SyncClient.Json.asLong(out.get("createdAtMs"), 0) <= 0) {
            out.put("createdAtMs", updatedAtMs > 0 ? updatedAtMs : nowMs);
        }
        if (!out.containsKey("autoAlias")) out.put("autoAlias", false);
        if (!out.containsKey("proxyUrl")) out.put("proxyUrl", null);
        out.put("vpnConfigLink", a.vpnConfigLink);
        if (!out.containsKey("vpnConfigPort")) out.put("vpnConfigPort", null);
        if (!out.containsKey("timezone")) out.put("timezone", null);
        if (!out.containsKey("avatarUrl")) out.put("avatarUrl", null);
        if (!out.containsKey("quotaText")) out.put("quotaText", null);
        if (!out.containsKey("quotaPercent")) out.put("quotaPercent", null);
        if (!out.containsKey("quotaDetail")) out.put("quotaDetail", null);
        if (!out.containsKey("authState")) {
            out.put("authState",
                    a.cookies.isEmpty() ? "unknown" : "authenticated");
        }
        if (!out.containsKey("cookieExpiresAtMs")) {
            out.put("cookieExpiresAtMs", null);
        }
        if (!out.containsKey("cookieSessionOnly")) {
            out.put("cookieSessionOnly", false);
        }
        out.put("lastSyncedAtMs", nowMs);
        if (!out.containsKey("pinned")) out.put("pinned", false);
        if (!out.containsKey("tags")) out.put("tags", new ArrayList<>());
        if (!out.containsKey("emailLocked")) out.put("emailLocked", false);
        return out;
    }

    private static Map<String, Object> cookieToJson(Cookie c) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", c.name);
        out.put("value", c.value);
        out.put("domain", c.domain);
        out.put("path", c.path);
        out.put("secure", c.secure);
        out.put("httpOnly", c.httpOnly);
        out.put("sameSite", c.sameSite);
        out.put("expirationDate",
                c.expirationDate > 0 ? c.expirationDate : null);
        out.put("hostOnly", c.hostOnly);
        out.put("session", c.session);
        return out;
    }

    // ---- Gabung ----

    /**
     * Gabungkan akun lokal dengan payload server. localMeta adalah catatan
     * updatedAt/tombstone lokal; remote boleh null (server belum ada data).
     */
    static Result merge(List<Account> localAccounts, Meta localMeta,
                        Payload remote, long nowMs) {
        Result result = new Result();
        Map<String, Account> localById = byId(localAccounts);
        Map<String, Account> remoteById = remote == null
                ? new LinkedHashMap<>() : byId(remote.accounts);
        Meta remoteMeta = remote == null ? new Meta() : remote.meta;

        Set<String> ids = new LinkedHashSet<>();
        ids.addAll(localById.keySet());
        ids.addAll(remoteById.keySet());
        ids.addAll(localMeta.tombstones.keySet());
        ids.addAll(remoteMeta.tombstones.keySet());

        for (String id : ids) {
            Account local = localById.get(id);
            Account remoteAccount = remoteById.get(id);
            long localAt = local == null ? 0 : localMeta.updatedAt(id);
            long remoteAt = remoteAccount == null ? 0 : remoteMeta.updatedAt(id);
            long tombstoneAt = Math.max(localMeta.tombstoneAt(id),
                    remoteMeta.tombstoneAt(id));
            long aliveAt = Math.max(localAt, remoteAt);

            boolean exists = local != null || remoteAccount != null;
            if (!exists || (tombstoneAt > 0 && tombstoneAt >= aliveAt)) {
                // Terhapus (atau hanya catatan hapus): tombstone diteruskan
                // supaya perangkat lain ikut menghapus, kecuali sudah tua.
                if (tombstoneAt > 0 && nowMs - tombstoneAt <= TOMBSTONE_KEEP_MS) {
                    result.meta.tombstones.put(id, tombstoneAt);
                }
                if (local != null) result.deleteLocal.add(id);
                continue;
            }

            Account winner;
            Account loser;
            boolean remoteWins;
            if (remoteAccount != null && (local == null || remoteAt > localAt)) {
                winner = remoteAccount;
                loser = local;
                remoteWins = true;
            } else {
                winner = local;
                loser = remoteAccount;
                remoteWins = false;
            }

            Account merged = new Account(id, winner.alias);
            merged.vpnConfigLink = winner.vpnConfigLink;
            merged.raw = winner.raw != null ? winner.raw
                    : (loser == null ? null : loser.raw);
            // Pemenang tanpa cookie tidak membuang sesi pihak kalah.
            List<Cookie> cookies = !winner.cookies.isEmpty() ? winner.cookies
                    : (loser == null ? winner.cookies : loser.cookies);
            merged.cookies.addAll(cookies);
            if (merged.alias == null || merged.alias.trim().isEmpty()) {
                merged.alias = loser == null ? "Akun" : loser.alias;
            }
            result.accounts.add(merged);

            long mergedAt = aliveAt > 0 ? aliveAt : nowMs;
            result.meta.accountUpdatedAt.put(id, mergedAt);
            // Tombstone lama yang kalah dari ubahan terakhir tidak diteruskan.
            if (remoteWins) result.installFromRemote.add(id);
        }
        return result;
    }

    private static Map<String, Account> byId(List<Account> accounts) {
        Map<String, Account> out = new LinkedHashMap<>();
        if (accounts != null) {
            for (Account a : accounts) {
                if (a != null && a.id != null && !a.id.isEmpty()) {
                    out.put(a.id, a);
                }
            }
        }
        return out;
    }

    private static String cleanName(String s) {
        if (s == null) return "";
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private static boolean hasBadChars(String s, boolean isName) {
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch <= 0x20 || ch == 0x7f || ch == ';') return true;
            if (isName && ch == '=') return true;
        }
        return false;
    }
}
