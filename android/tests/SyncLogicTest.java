package id.my.bloosomnet.museswitcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tes JVM murni untuk logika sinkron (authKey, gabung per akun, payload,
 * envelope). Tanpa JUnit/Android supaya bisa jalan di mana saja:
 *
 *   cd android
 *   mkdir -p /tmp/sync-test
 *   javac -d /tmp/sync-test \
 *     app/src/main/java/id/my/bloosomnet/museswitcher/BackupCrypto.java \
 *     app/src/main/java/id/my/bloosomnet/museswitcher/BackupExport.java \
 *     app/src/main/java/id/my/bloosomnet/museswitcher/SyncClient.java \
 *     app/src/main/java/id/my/bloosomnet/museswitcher/SyncMerge.java \
 *     tests/SyncLogicTest.java
 *   java -cp /tmp/sync-test id.my.bloosomnet.museswitcher.SyncLogicTest
 *
 * Keluar dengan kode 0 bila semua lolos, 1 bila ada yang gagal.
 */
public final class SyncLogicTest {
    private static int passed;
    private static int failed;

    public static void main(String[] args) throws Exception {
        testAuthKey();
        testNormalizeServer();
        testJson();
        testEnvelopeRoundTrip();
        testPayloadRoundTrip();
        testMergeNewRemoteAccount();
        testMergeLocalNewerWins();
        testMergeRemoteNewerWins();
        testMergeTieLocalWins();
        testMergeTombstoneDeletes();
        testMergeTombstoneOlderThanUpdate();
        testMergeLocalTombstonePropagates();
        testMergeEmptyCookiesKeepLoserSession();
        testMergeFirstSyncStampsNow();
        testMergeOldTombstonePruned();

        System.out.println("SyncLogicTest: " + passed + " lolos, "
                + failed + " gagal");
        if (failed > 0) System.exit(1);
    }

    // ---- authKey & server ----

    private static void testAuthKey() throws Exception {
        // Vektor independen: hashlib.pbkdf2_hmac('sha256', password,
        // b'muse-switcher-sync-auth:net', 210000, 32).hex()
        checkEquals("authKey vektor",
                "7efe3f38b5326051a5495225bcc67f27b31c7fec259b3792c3725fd95d3e300c",
                SyncClient.authKeyHex("net", "kata-sandi-uji"));
        checkEquals("authKey username huruf besar sama",
                SyncClient.authKeyHex("net", "kata-sandi-uji"),
                SyncClient.authKeyHex("  NET ", "kata-sandi-uji"));
        // Kata sandi non-ASCII harus UTF-8 persis seperti desktop.
        checkEquals("authKey kata sandi UTF-8",
                "b6a4f9f3ba183fbfc54933b970fca19f029a40a0256e1a6f7167b96986529f20",
                SyncClient.authKeyHex("net", "sandi-ü"));
        check("authKey beda username beda hasil",
                !SyncClient.authKeyHex("net", "kata-sandi-uji")
                        .equals(SyncClient.authKeyHex("aggy", "kata-sandi-uji")));
    }

    private static void testNormalizeServer() throws Exception {
        checkEquals("server default", SyncClient.DEFAULT_SERVER,
                SyncClient.normalizeServer(""));
        checkEquals("server slash akhir dibuang",
                "https://sync.bloosomnet.my.id",
                SyncClient.normalizeServer(" https://sync.bloosomnet.my.id/// "));
        checkEquals("server localhost http boleh untuk dev",
                "http://localhost:8787",
                SyncClient.normalizeServer("http://localhost:8787/"));
        checkThrows("server http publik ditolak",
                () -> SyncClient.normalizeServer("http://sync.example.com"));
        checkThrows("server tanpa skema ditolak",
                () -> SyncClient.normalizeServer("sync.example.com"));
    }

    // ---- JSON & envelope & payload ----

    private static void testJson() throws Exception {
        Object parsed = SyncClient.Json.parse(
                "{\"a\":[1,2.5,\"x\\n\\u00fc\",true,null],\"b\":1734000000000}");
        Map<String, Object> map = SyncClient.Json.asMap(parsed);
        check("json parse objek", map != null);
        List<Object> a = SyncClient.Json.asList(map.get("a"));
        checkEquals("json string escape", "x\nü", a.get(2));
        checkEquals("json long besar utuh", 1734000000000L,
                SyncClient.Json.asLong(map.get("b"), 0));
        String written = SyncClient.Json.write(map);
        check("json tulis long tanpa eksponen",
                written.contains("1734000000000"));
        Object reparsed = SyncClient.Json.parse(written);
        checkEquals("json bolak-balik", written, SyncClient.Json.write(reparsed));
        checkThrows("json rusak ditolak",
                () -> SyncClient.Json.parse("{bukan json"));
    }

    private static void testEnvelopeRoundTrip() throws Exception {
        String payload = "{\"version\":1,\"accounts\":[]}";
        String envelope = SyncClient.encryptEnvelope(
                "kata-sandi-uji", payload, 1734000000000L, 0, 0);
        check("envelope format lama",
                envelope.contains("\"format\":\"muse-switcher-backup-v1\""));
        checkEquals("envelope bolak-balik", payload,
                SyncClient.decryptEnvelope("kata-sandi-uji", envelope));
        checkThrows("envelope kata sandi salah ditolak",
                () -> SyncClient.decryptEnvelope("salah-total", envelope));
    }

    private static void testPayloadRoundTrip() throws Exception {
        SyncMerge.Account account = account("uuid-pc-1", "Robin",
                "vless://contoh", cookie("sesi", "rahasia", "muse.ai"));
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("id", "uuid-pc-1");
        raw.put("alias", "Robin");
        raw.put("proxyUrl", "socks5://127.0.0.1:11082");
        raw.put("pinned", true);
        raw.put("tags", Arrays.asList("utama"));
        account.raw = raw;

        SyncMerge.Meta meta = new SyncMerge.Meta();
        meta.accountUpdatedAt.put("uuid-pc-1", 5000L);
        meta.tombstones.put("uuid-lama", 4000L);
        Map<String, Object> extras = new LinkedHashMap<>();
        extras.put("groupChats", Arrays.asList(
                new LinkedHashMap<>(Map.of("id", "grup-1"))));
        extras.put("skills", new ArrayList<>());

        String json = SyncMerge.buildPayloadJson(
                Arrays.asList(account), meta, extras, 9000L);
        SyncMerge.Payload parsed = SyncMerge.parsePayload(json);

        checkEquals("payload jumlah akun", 1, parsed.accounts.size());
        SyncMerge.Account back = parsed.accounts.get(0);
        checkEquals("payload id utuh", "uuid-pc-1", back.id);
        checkEquals("payload alias utuh", "Robin", back.alias);
        checkEquals("payload vpn utuh", "vless://contoh", back.vpnConfigLink);
        checkEquals("payload cookie utuh", 1, back.cookies.size());
        checkEquals("payload nilai cookie utuh", "rahasia",
                back.cookies.get(0).value);
        checkEquals("payload syncMeta updatedAt", 5000L,
                parsed.meta.updatedAt("uuid-pc-1"));
        checkEquals("payload syncMeta tombstone", 4000L,
                parsed.meta.tombstoneAt("uuid-lama"));
        check("payload extras desktop dipertahankan",
                parsed.extras.containsKey("groupChats"));
        check("payload field akun desktop dipertahankan",
                json.contains("\"proxyUrl\":\"socks5://127.0.0.1:11082\"")
                        && json.contains("\"pinned\":true"));
        check("payload field wajib desktop ada",
                json.contains("\"groupChats\"") && json.contains("\"skills\"")
                        && json.contains("\"siteAdapterOverrides\""));
    }

    // ---- Gabung ----

    private static void testMergeNewRemoteAccount() {
        SyncMerge.Payload remote = payload(
                account("uuid-pc-1", "Robin", null,
                        cookie("sesi", "pc", "muse.ai")),
                meta("uuid-pc-1", 5000L));
        SyncMerge.Result r = SyncMerge.merge(
                new ArrayList<>(), new SyncMerge.Meta(), remote, 9000L);
        checkEquals("akun baru PC masuk", 1, r.accounts.size());
        check("akun baru PC dipasang cookie-nya",
                r.installFromRemote.contains("uuid-pc-1"));
        checkEquals("akun baru PC updatedAt ikut", 5000L,
                r.meta.updatedAt("uuid-pc-1"));
    }

    private static void testMergeLocalNewerWins() {
        List<SyncMerge.Account> local = Arrays.asList(
                account("hp-robin", "Robin HP", "ss://hp",
                        cookie("sesi", "hp", "muse.ai")));
        SyncMerge.Payload remote = payload(
                account("hp-robin", "Robin Lama", null,
                        cookie("sesi", "lama", "muse.ai")),
                meta("hp-robin", 1000L));
        SyncMerge.Result r = SyncMerge.merge(
                local, meta("hp-robin", 2000L), remote, 9000L);
        checkEquals("lokal lebih baru menang nama", "Robin HP",
                r.accounts.get(0).alias);
        checkEquals("lokal lebih baru menang cookie", "hp",
                r.accounts.get(0).cookies.get(0).value);
        check("lokal menang tidak pasang cookie PC",
                r.installFromRemote.isEmpty());
    }

    private static void testMergeRemoteNewerWins() {
        List<SyncMerge.Account> local = Arrays.asList(
                account("uuid-1", "Robin", null,
                        cookie("sesi", "hp-lama", "muse.ai")));
        SyncMerge.Payload remote = payload(
                account("uuid-1", "Robin PC", "trojan://pc",
                        cookie("sesi", "pc-baru", "muse.ai")),
                meta("uuid-1", 3000L));
        SyncMerge.Result r = SyncMerge.merge(
                local, meta("uuid-1", 2000L), remote, 9000L);
        checkEquals("PC lebih baru menang nama", "Robin PC",
                r.accounts.get(0).alias);
        checkEquals("PC lebih baru menang vpn", "trojan://pc",
                r.accounts.get(0).vpnConfigLink);
        check("PC menang cookie dipasang",
                r.installFromRemote.contains("uuid-1"));
    }

    private static void testMergeTieLocalWins() {
        List<SyncMerge.Account> local = Arrays.asList(
                account("uuid-1", "Robin", null,
                        cookie("sesi", "hp", "muse.ai")));
        SyncMerge.Payload remote = payload(
                account("uuid-1", "Robin", null,
                        cookie("sesi", "pc", "muse.ai")),
                meta("uuid-1", 2000L));
        SyncMerge.Result r = SyncMerge.merge(
                local, meta("uuid-1", 2000L), remote, 9000L);
        checkEquals("seri lokal menang", "hp",
                r.accounts.get(0).cookies.get(0).value);
        check("seri tidak pasang ulang cookie", r.installFromRemote.isEmpty());
    }

    private static void testMergeTombstoneDeletes() {
        List<SyncMerge.Account> local = Arrays.asList(
                account("uuid-1", "Robin", null,
                        cookie("sesi", "hp", "muse.ai")));
        SyncMerge.Meta remoteMeta = new SyncMerge.Meta();
        remoteMeta.tombstones.put("uuid-1", 5000L);
        SyncMerge.Payload remote = new SyncMerge.Payload();
        // payload() tidak bisa membawa tombstone saja; susun manual.
        remote.meta.tombstones.putAll(remoteMeta.tombstones);
        SyncMerge.Result r = SyncMerge.merge(
                local, meta("uuid-1", 2000L), remote, 9000L);
        checkEquals("tombstone PC menghapus akun lokal", 0, r.accounts.size());
        check("tombstone masuk daftar hapus lokal",
                r.deleteLocal.contains("uuid-1"));
        checkEquals("tombstone diteruskan", 5000L,
                r.meta.tombstoneAt("uuid-1"));
    }

    private static void testMergeTombstoneOlderThanUpdate() {
        List<SyncMerge.Account> local = Arrays.asList(
                account("hp-robin", "Robin", null,
                        cookie("sesi", "hp", "muse.ai")));
        SyncMerge.Payload remote = new SyncMerge.Payload();
        remote.meta.tombstones.put("hp-robin", 1000L);
        SyncMerge.Result r = SyncMerge.merge(
                local, meta("hp-robin", 2000L), remote, 9000L);
        checkEquals("ubahan sesudah hapus menghidupkan akun", 1,
                r.accounts.size());
        checkEquals("tombstone kalah dibuang", 0L,
                r.meta.tombstoneAt("hp-robin"));
    }

    private static void testMergeLocalTombstonePropagates() {
        SyncMerge.Payload remote = payload(
                account("uuid-1", "Robin", null,
                        cookie("sesi", "pc", "muse.ai")),
                meta("uuid-1", 2000L));
        SyncMerge.Meta localMeta = new SyncMerge.Meta();
        localMeta.tombstones.put("uuid-1", 6000L);
        SyncMerge.Result r = SyncMerge.merge(
                new ArrayList<>(), localMeta, remote, 9000L);
        checkEquals("hapus di HP menghapus akun PC", 0, r.accounts.size());
        checkEquals("tombstone HP diteruskan ke payload", 6000L,
                r.meta.tombstoneAt("uuid-1"));
    }

    private static void testMergeEmptyCookiesKeepLoserSession() {
        // HP mengubah VPN (lebih baru) tapi belum login di HP: sesi PC
        // tidak boleh ikut terbuang.
        List<SyncMerge.Account> local = Arrays.asList(
                account("uuid-1", "Robin", "vless://hp"));
        SyncMerge.Payload remote = payload(
                account("uuid-1", "Robin", null,
                        cookie("sesi", "pc", "muse.ai")),
                meta("uuid-1", 1000L));
        SyncMerge.Result r = SyncMerge.merge(
                local, meta("uuid-1", 2000L), remote, 9000L);
        checkEquals("pemenang tanpa cookie mempertahankan sesi kalah", 1,
                r.accounts.get(0).cookies.size());
        checkEquals("sesi yang dipertahankan sesi PC", "pc",
                r.accounts.get(0).cookies.get(0).value);
        checkEquals("vpn pemenang tetap menang", "vless://hp",
                r.accounts.get(0).vpnConfigLink);
    }

    private static void testMergeFirstSyncStampsNow() {
        List<SyncMerge.Account> local = Arrays.asList(
                account("hp-robin", "Robin", null,
                        cookie("sesi", "hp", "muse.ai")));
        SyncMerge.Result r = SyncMerge.merge(
                local, new SyncMerge.Meta(), null, 9000L);
        checkEquals("sinkron pertama akun lokal naik", 1, r.accounts.size());
        checkEquals("sinkron pertama updatedAt dicatat sekarang", 9000L,
                r.meta.updatedAt("hp-robin"));
    }

    private static void testMergeOldTombstonePruned() {
        SyncMerge.Meta localMeta = new SyncMerge.Meta();
        long now = SyncMerge.TOMBSTONE_KEEP_MS + 100_000L;
        localMeta.tombstones.put("uuid-lama", 1000L);
        SyncMerge.Result r = SyncMerge.merge(
                new ArrayList<>(), localMeta, null, now);
        checkEquals("tombstone sangat tua dibuang", 0L,
                r.meta.tombstoneAt("uuid-lama"));
    }

    // ---- Pembantu ----

    private static SyncMerge.Account account(String id, String alias,
                                             String vpn,
                                             SyncMerge.Cookie... cookies) {
        SyncMerge.Account a = new SyncMerge.Account(id, alias);
        a.vpnConfigLink = vpn;
        a.cookies.addAll(Arrays.asList(cookies));
        return a;
    }

    private static SyncMerge.Cookie cookie(String name, String value,
                                           String domain) {
        SyncMerge.Cookie c = new SyncMerge.Cookie();
        c.name = name;
        c.value = value;
        c.domain = domain;
        c.path = "/";
        c.secure = true;
        return c;
    }

    private static SyncMerge.Meta meta(String id, long updatedAt) {
        SyncMerge.Meta m = new SyncMerge.Meta();
        m.accountUpdatedAt.put(id, updatedAt);
        return m;
    }

    private static SyncMerge.Payload payload(SyncMerge.Account account,
                                             SyncMerge.Meta meta) {
        SyncMerge.Payload p = new SyncMerge.Payload();
        p.accounts.add(account);
        p.meta.accountUpdatedAt.putAll(meta.accountUpdatedAt);
        p.meta.tombstones.putAll(meta.tombstones);
        return p;
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
            System.out.println("OK   " + name);
        } else {
            failed++;
            System.out.println("GAGAL " + name);
        }
    }

    private static void checkEquals(String name, Object expected, Object actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        if (!ok) {
            System.out.println("  diharapkan: " + expected
                    + "\n  didapat:    " + actual);
        }
        check(name, ok);
    }

    private static void checkThrows(String name, ThrowingRunnable r) {
        try {
            r.run();
            check(name, false);
        } catch (Exception e) {
            check(name, true);
        }
    }
}
