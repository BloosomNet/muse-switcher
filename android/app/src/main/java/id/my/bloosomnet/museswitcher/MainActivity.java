package id.my.bloosomnet.museswitcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewFeature;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    private static final int REQ_IMPORT_FILE = 2001;
    private static final int REQ_EXPORT_FILE = 2002;
    private static final int MAX_IMPORT_BYTES = 32 * 1024 * 1024;

    // URL asal cookie yang diekspor. getCookie hanya memberi nama=nilai tanpa
    // atribut, jadi domain cookie diisi host URL ini.
    private static final String[][] EXPORT_COOKIE_URLS = {
            {"https://muse.ai/", "muse.ai"},
            {"https://meta.com/", "meta.com"},
            {"https://www.meta.com/", "www.meta.com"},
            {"https://auth.meta.com/", "auth.meta.com"},
            {"https://facebook.com/", "facebook.com"},
            {"https://www.facebook.com/", "www.facebook.com"},
    };

    private List<Accounts.Account> accounts = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private final List<String> labels = new ArrayList<>();

    // File ekspor yang sudah terenkripsi, menunggu user memilih tempat simpan.
    private byte[] pendingExportBytes;
    private String pendingExportReport;
    // APK update yang sudah terverifikasi, menunggu izin pasang aplikasi.
    private File pendingInstallFile;

    // Kartu Login Sinkron.
    private EditText syncServerInput;
    private EditText syncUsernameInput;
    private EditText syncPasswordInput;
    private EditText syncPasswordConfirmInput;
    private CheckBox syncShowPasswordCheck;
    private TextView syncStatusText;
    private Button syncRegisterButton;
    private Button syncLoginButton;
    private Button syncNowButton;
    private Button syncLogoutButton;
    private Button syncDeleteButton;

    // Sinkron satu per satu; permintaan saat sinkron jalan diantrekan sekali.
    private boolean syncRunning;
    private boolean syncPending;
    private boolean syncPendingManual;
    // Akun yang sedang dibuka di WebActivity, untuk sinkron saat kembali.
    private String openedProfile;
    private String openedCookieHash;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Muse Switcher");
        title.setTextSize(26);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Pilih akun untuk membuka muse.ai. Tiap akun punya profil cookie sendiri, "
                + "jadi loginnya tidak kecampur dan tetap nyangkut.");
        sub.setPadding(0, dp(6), 0, dp(16));
        root.addView(sub);

        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            TextView warn = new TextView(this);
            warn.setText("PERINGATAN: WebView di HP ini tidak mendukung multi-profil. "
                    + "Semua akun akan berbagi cookie yang sama, jadi login akan kecampur. "
                    + "Coba perbarui Android System WebView / Chrome di Play Store.");
            warn.setPadding(0, 0, 0, dp(16));
            root.addView(warn);
        }

        ListView list = new ListView(this);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, pos, id) -> {
            if (!accounts.isEmpty()) open(accounts.get(pos));
        });
        list.setOnItemLongClickListener((parent, view, pos, id) -> {
            if (!accounts.isEmpty()) promptAccountMenu(accounts.get(pos));
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(240)));

        TextView hint = new TextView(this);
        hint.setText("Ketuk akun untuk membuka. Tekan lama untuk VPN Config "
                + "atau menghapus akun.");
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(10), 0, dp(10));
        root.addView(hint);

        root.addView(buildSyncCard());

        Button add = new Button(this);
        add.setText("+ Tambah akun");
        add.setOnClickListener(v -> promptAdd());
        root.addView(add);

        Button importAll = new Button(this);
        importAll.setText("Impor Semua Akun dari Desktop");
        importAll.setOnClickListener(v -> pickImportFile());
        root.addView(importAll);

        Button exportAll = new Button(this);
        exportAll.setText("Ekspor Akun ke PC");
        exportAll.setOnClickListener(v -> promptExportSelect());
        root.addView(exportAll);

        Button checkUpdate = new Button(this);
        checkUpdate.setText("Cek Update");
        checkUpdate.setOnClickListener(v -> checkForUpdate(true));
        root.addView(checkUpdate);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
        refresh();
        refreshSyncCard();
        // Cek update diam-diam saat aplikasi dibuka; hanya menawarkan bila
        // ada versi lebih baru, gagal cek tidak mengganggu.
        checkForUpdate(false);
        // Sinkron otomatis saat aplikasi dibuka bila sudah login. Gagal
        // (mis. server belum deploy) hanya tampil di status kartu sinkron.
        if (SyncStore.isLoggedIn(this)) syncNow(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Kembali dari Pengaturan izin pasang aplikasi: lanjutkan pemasangan
        // APK update yang sudah terverifikasi checksum-nya.
        if (pendingInstallFile != null && getPackageManager().canRequestPackageInstalls()) {
            File apk = pendingInstallFile;
            pendingInstallFile = null;
            launchInstaller(apk);
        }
        // Kembali dari WebActivity: sesi akun itu mungkin berubah (login
        // baru, logout, cookie berganti). Bila cookie berubah, catat
        // ubahannya supaya versi HP menang saat gabung, lalu sinkron.
        if (openedProfile != null) {
            String profile = openedProfile;
            String hashBefore = openedCookieHash;
            openedProfile = null;
            openedCookieHash = null;
            Accounts.Account account = findByProfile(profile);
            if (account != null) {
                String hashAfter = cookieHash(account);
                if (hashAfter != null && !hashAfter.equals(hashBefore)) {
                    SyncStore.stampUpdated(this,
                            SyncStore.syncIdFor(this, profile),
                            System.currentTimeMillis());
                }
            }
            if (SyncStore.isLoggedIn(this)) syncNow(false);
        }
    }

    private Accounts.Account findByProfile(String profile) {
        for (Accounts.Account a : Accounts.load(this)) {
            if (a.profile.equals(profile)) return a;
        }
        return null;
    }

    private void refresh() {
        accounts = Accounts.load(this);
        labels.clear();
        for (Accounts.Account a : accounts) {
            String label = a.name;
            if (Accounts.loadVpnConfig(this, a.profile) != null) label += "  [VPN]";
            labels.add(label);
        }
        if (labels.isEmpty()) labels.add("(belum ada akun, ketuk Tambah akun)");
        adapter.notifyDataSetChanged();
    }

    private void open(Accounts.Account a) {
        // Ingat sidik cookie sebelum dibuka; dibandingkan saat kembali
        // untuk tahu sesi berubah atau tidak (lihat onResume).
        openedProfile = a.profile;
        openedCookieHash = cookieHash(a);
        Intent i = new Intent(this, WebActivity.class);
        i.putExtra(WebActivity.EXTRA_NAME, a.name);
        i.putExtra(WebActivity.EXTRA_PROFILE, a.profile);
        startActivity(i);
    }

    private void promptAdd() {
        EditText input = new EditText(this);
        input.setHint("Nama akun, contoh: Robin");
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("Tambah akun")
                .setView(input)
                .setPositiveButton("Tambah", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, "Nama akun kosong", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Accounts.Account added = new Accounts.Account(name,
                            Accounts.profileId(name, accounts));
                    accounts.add(added);
                    Accounts.save(this, accounts);
                    SyncStore.stampUpdated(this,
                            SyncStore.syncIdFor(this, added.profile),
                            System.currentTimeMillis());
                    refresh();
                    if (SyncStore.isLoggedIn(this)) syncNow(false);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void promptAccountMenu(Accounts.Account a) {
        String vpnLabel = null;
        String existing = Accounts.loadVpnConfig(this, a.profile);
        if (existing != null) vpnLabel = VpnConfig.describe(existing);
        String[] items = {
                vpnLabel == null ? "VPN Config akun ini"
                        : "VPN Config akun ini (" + vpnLabel + ")",
                "Hapus akun"};
        new AlertDialog.Builder(this)
                .setTitle(a.name)
                .setItems(items, (d, which) -> {
                    if (which == 0) promptVpnConfig(a);
                    else confirmDelete(a);
                })
                .show();
    }

    /**
     * VPN Config per akun: tempel link vless/vmess/trojan/ss khusus akun ini.
     * Android hanya mengizinkan satu tunnel aktif, jadi nanti tunnel mengikuti
     * akun yang sedang dibuka (proxy WebView juga global, bukan per profil).
     * Core Xray Android resmi belum terpasang terverifikasi di versi ini,
     * jadi statusnya jujur: config divalidasi dan tersimpan, belum bisa nyala.
     */
    private void promptVpnConfig(Accounts.Account a) {
        String existing = Accounts.loadVpnConfig(this, a.profile);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(8), pad, 0);

        TextView info = new TextView(this);
        StringBuilder text = new StringBuilder();
        text.append("Tempel link config vless://, vmess://, trojan://, atau ss:// "
                + "khusus untuk akun ").append(a.name)
                .append(" (mis. dari vpnlk.online). Config tersimpan bersama akun "
                        + "ini di penyimpanan privat aplikasi.\n\n"
                        + "Android hanya mengizinkan satu tunnel VPN aktif, jadi "
                        + "tunnel akan mengikuti akun yang sedang dibuka, bukan "
                        + "semua akun sekaligus.\n\n"
                        + "Status versi ini: belum bisa nyala. Core Xray Android "
                        + "resmi belum terpasang terverifikasi, jadi config baru "
                        + "divalidasi dan disimpan. Akun tetap dibuka lewat "
                        + "koneksi biasa sampai core-nya masuk.\n\n"
                        + "Server config gratis adalah milik orang asing. Jangan "
                        + "pakai untuk perbankan atau hal sensitif.");
        if (existing != null) {
            String label = VpnConfig.describe(existing);
            text.append("\n\nConfig tersimpan saat ini: ")
                    .append(label == null ? "(tidak terbaca)" : label)
                    .append(". Kolom di bawah berisi config itu; ganti isinya "
                            + "untuk mengganti, atau ketuk Hapus Config.");
        }
        info.setText(text.toString());
        box.addView(info);

        EditText input = new EditText(this);
        input.setHint("Tempel link config di sini");
        input.setSingleLine(false);
        input.setMinLines(3);
        if (existing != null) input.setText(existing);
        box.addView(input);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("VPN Config: " + a.name)
                .setView(scroll)
                .setPositiveButton("Simpan", null)
                .setNegativeButton("Batal", null);
        if (existing != null) {
            builder.setNeutralButton("Hapus Config", (d, w) -> {
                Accounts.clearVpnConfig(this, a.profile);
                SyncStore.stampUpdated(this, SyncStore.syncIdFor(this, a.profile),
                        System.currentTimeMillis());
                refresh();
                if (SyncStore.isLoggedIn(this)) syncNow(false);
                Toast.makeText(this, "Config VPN akun " + a.name + " dihapus",
                        Toast.LENGTH_SHORT).show();
            });
        }
        AlertDialog dialog = builder.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String link = input.getText().toString().trim();
            if (link.isEmpty()) {
                Toast.makeText(this, "Kolom config kosong", Toast.LENGTH_SHORT).show();
                return;
            }
            VpnConfig.Parsed parsed;
            try {
                parsed = VpnConfig.parse(link);
            } catch (VpnConfig.VpnException e) {
                // Pesan parser aman: tidak memuat isi config.
                showMessage("Config tidak valid", e.getMessage());
                return;
            }
            Accounts.saveVpnConfig(this, a.profile, link);
            SyncStore.stampUpdated(this, SyncStore.syncIdFor(this, a.profile),
                    System.currentTimeMillis());
            refresh();
            if (SyncStore.isLoggedIn(this)) syncNow(false);
            dialog.dismiss();
            StringBuilder msg = new StringBuilder();
            msg.append("Config ").append(parsed.label)
                    .append(" tersimpan untuk akun ").append(a.name).append(".");
            for (String note : parsed.notes) msg.append("\n\nCatatan: ").append(note);
            msg.append("\n\nIngat: di versi ini VPN belum bisa nyala (core Xray "
                    + "Android resmi belum terpasang), jadi akun masih dibuka "
                    + "lewat koneksi biasa.");
            showMessage("VPN Config tersimpan", msg.toString());
        });
    }

    private void confirmDelete(Accounts.Account a) {
        new AlertDialog.Builder(this)
                .setTitle("Hapus akun " + a.name + "?")
                .setMessage("Profil cookie akun ini juga dihapus, loginnya hilang. "
                        + "Config VPN akun ini ikut dihapus.")
                .setPositiveButton("Hapus", (d, w) -> {
                    // Tombstone dicatat sebelum pemetaan dibuang, supaya
                    // penghapusan ini menyebar ke PC saat sinkron.
                    String syncId = SyncStore.syncIdFor(this, a.profile);
                    accounts.remove(a);
                    Accounts.save(this, accounts);
                    Accounts.clearVpnConfig(this, a.profile);
                    SyncStore.stampDeleted(this, syncId,
                            System.currentTimeMillis());
                    SyncStore.removeMapping(this, a.profile);
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                        try {
                            ProfileStore.getInstance().deleteProfile(a.profile);
                        } catch (Exception ignored) { }
                    }
                    refresh();
                    if (SyncStore.isLoggedIn(this)) syncNow(false);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    // ---- Impor semua akun dari file cadangan desktop ----

    private void pickImportFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            startActivityForResult(i, REQ_IMPORT_FILE);
        } catch (Exception e) {
            showError("Tidak ada aplikasi file untuk memilih file cadangan di HP ini.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_EXPORT_FILE) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) {
                // User batal memilih tempat simpan: buang file terenkripsinya.
                pendingExportBytes = null;
                pendingExportReport = null;
                return;
            }
            writeExportFile(data.getData());
            return;
        }
        if (requestCode != REQ_IMPORT_FILE || resultCode != RESULT_OK
                || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        promptImportPassword(uri);
    }

    private void promptImportPassword(Uri uri) {
        EditText input = new EditText(this);
        input.setHint("Kata sandi file cadangan");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this)
                .setTitle("Impor Semua Akun dari Desktop")
                .setMessage("Peringatan: file cadangan ini sama sensitifnya dengan kunci "
                        + "semua akunmu. Siapa pun yang punya file ini dan kata sandinya "
                        + "bisa masuk ke akun-akun itu tanpa login. Jangan bagikan file "
                        + "atau kata sandinya ke siapa pun.\n\n"
                        + "Masukkan kata sandi yang dipakai saat ekspor di desktop:")
                .setView(input)
                .setPositiveButton("Impor", (d, w) -> {
                    String password = input.getText().toString();
                    if (password.isEmpty()) {
                        showError("Kata sandi kosong. Impor dibatalkan.");
                        return;
                    }
                    runImport(uri, password);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void runImport(Uri uri, String password) {
        AlertDialog progress = new AlertDialog.Builder(this)
                .setTitle("Mengimpor akun")
                .setMessage("Membuka file cadangan... (kata sandi sedang diperiksa, "
                        + "bisa beberapa detik)")
                .setCancelable(false)
                .show();
        new Thread(() -> {
            try {
                String envelopeJson = readImportFile(uri);
                BackupImport.Parsed parsed =
                        BackupImport.decryptAndParse(envelopeJson, password);
                runOnUiThread(() -> {
                    progress.dismiss();
                    confirmImport(parsed);
                });
            } catch (BackupImport.ImportException e) {
                runOnUiThread(() -> {
                    progress.dismiss();
                    showError(e.getMessage());
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.dismiss();
                    showError("Impor gagal: file tidak bisa dibaca. Pastikan file-nya "
                            + "file cadangan hasil ekspor Muse Switcher desktop.");
                });
            }
        }).start();
    }

    private String readImportFile(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("stream kosong");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_IMPORT_BYTES) {
                    throw new BackupImport.ImportException(
                            "File terlalu besar untuk file cadangan Muse Switcher.");
                }
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private void confirmImport(BackupImport.Parsed parsed) {
        accounts = Accounts.load(this);
        List<String> conflicts = new ArrayList<>();
        for (BackupImport.ImportedAccount ia : parsed.accounts) {
            if (findByName(ia.name) != null) conflicts.add(ia.name);
        }
        StringBuilder msg = new StringBuilder();
        msg.append("Ditemukan ").append(parsed.accounts.size()).append(" akun (")
                .append(parsed.totalCookies).append(" cookie sesi):\n");
        for (BackupImport.ImportedAccount ia : parsed.accounts) {
            msg.append("\n- ").append(ia.name)
                    .append(" (").append(ia.cookies.size()).append(" cookie");
            if (ia.cookies.isEmpty()) msg.append(", perlu login manual");
            msg.append(")");
            if (findByName(ia.name) != null) msg.append("  [nama sama dengan akun HP]");
        }
        if (parsed.skippedCookies > 0) {
            msg.append("\n\n").append(parsed.skippedCookies)
                    .append(" cookie disaring (domain di luar muse.ai/meta.com/"
                            + "facebook.com, kedaluwarsa, atau tidak valid).");
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            msg.append("\n\nPERINGATAN: WebView HP ini tidak mendukung multi-profil, "
                    + "cookie semua akun akan berbagi dan login bisa kecampur.");
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("Impor " + parsed.accounts.size() + " akun?")
                .setNegativeButton("Batal", null);
        if (conflicts.isEmpty()) {
            msg.append("\n\nSemua akun ini baru di HP. Lanjut impor?");
            b.setMessage(msg.toString())
                    .setPositiveButton("Impor semua", (d, w) -> applyImport(parsed, false));
        } else {
            msg.append("\n\nAda ").append(conflicts.size())
                    .append(" nama akun yang sama dengan akun yang sudah ada di HP. "
                            + "Pilih untuk semua yang sama: ditimpa (sesi HP diganti sesi "
                            + "dari file) atau dilewati (akun HP tidak diubah). "
                            + "Akun baru tetap diimpor semua.");
            b.setMessage(msg.toString())
                    .setPositiveButton("Timpa akun yang sama",
                            (d, w) -> applyImport(parsed, true))
                    .setNeutralButton("Lewati akun yang sama",
                            (d, w) -> applyImport(parsed, false));
        }
        b.show();
    }

    private Accounts.Account findByName(String name) {
        for (Accounts.Account a : accounts) {
            if (a.name.equalsIgnoreCase(name)) return a;
        }
        return null;
    }

    private void applyImport(BackupImport.Parsed parsed, boolean overwriteSame) {
        accounts = Accounts.load(this);
        // Rencana: (profil tujuan, akun impor, timpa?) untuk yang benar-benar dipasang.
        List<String[]> plan = new ArrayList<>(); // profil, nama, "1"=timpa
        List<BackupImport.ImportedAccount> planAccounts = new ArrayList<>();
        int created = 0, overwritten = 0, skipped = 0;
        for (BackupImport.ImportedAccount ia : parsed.accounts) {
            Accounts.Account existing = findByName(ia.name);
            if (existing != null && !overwriteSame) {
                skipped++;
                continue;
            }
            if (existing != null) {
                plan.add(new String[]{existing.profile, existing.name, "1"});
                overwritten++;
            } else {
                String profile = Accounts.profileId(ia.name, accounts);
                accounts.add(new Accounts.Account(ia.name, profile));
                plan.add(new String[]{profile, ia.name, "0"});
                created++;
            }
            planAccounts.add(ia);
        }
        Accounts.save(this, accounts);
        refresh();
        final int createdF = created, overwrittenF = overwritten, skippedF = skipped;

        AlertDialog progress = new AlertDialog.Builder(this)
                .setTitle("Memasang sesi akun")
                .setMessage("Memasang cookie ke profil tiap akun...")
                .setCancelable(false)
                .show();
        int[] idx = {0};
        int[] installedTotal = {0};
        int[] cookieTotal = {0};
        Runnable[] next = new Runnable[1];
        boolean[] finished = {false};
        Runnable finish = () -> {
            if (finished[0]) return;
            finished[0] = true;
            progress.dismiss();
            refresh();
            StringBuilder msg = new StringBuilder();
            msg.append(createdF).append(" akun baru dibuat");
            if (overwrittenF > 0) msg.append(", ").append(overwrittenF).append(" akun ditimpa");
            if (skippedF > 0) msg.append(", ").append(skippedF).append(" akun dilewati");
            msg.append(".\nCookie terpasang: ").append(installedTotal[0])
                    .append(" dari ").append(cookieTotal[0]).append(".");
            if (installedTotal[0] < cookieTotal[0]) {
                msg.append("\nSebagian cookie ditolak WebView; akun itu mungkin "
                        + "meminta login ulang.");
            }
            msg.append("\n\nKetuk akun di daftar untuk membuka muse.ai. "
                    + "Harusnya langsung masuk tanpa login ulang.");
            new AlertDialog.Builder(this)
                    .setTitle("Impor selesai")
                    .setMessage(msg.toString())
                    .setPositiveButton("OK", null)
                    .show();
            // Akun hasil impor adalah ubahan lokal: catat dan sinkronkan.
            long now = System.currentTimeMillis();
            for (String[] step : plan) {
                SyncStore.stampUpdated(this,
                        SyncStore.syncIdFor(this, step[0]), now);
            }
            if (SyncStore.isLoggedIn(this)) syncNow(false);
        };
        next[0] = () -> {
            if (idx[0] >= plan.size()) {
                finish.run();
                return;
            }
            String[] step = plan.get(idx[0]);
            BackupImport.ImportedAccount ia = planAccounts.get(idx[0]);
            idx[0]++;
            cookieTotal[0] += ia.cookies.size();
            try {
                BackupImport.installCookies(step[0], ia.cookies, "1".equals(step[2]),
                        (installed, total) -> {
                            installedTotal[0] += installed;
                            next[0].run();
                        });
            } catch (Exception e) {
                // Profil gagal dibuat di WebView HP ini: lanjut akun berikutnya,
                // akunnya tetap ada dan bisa login manual.
                next[0].run();
            }
        };
        next[0].run();
        // Jaga-jaga bila callback cookie tidak pernah kembali.
        new Handler(Looper.getMainLooper()).postDelayed(finish, 30_000);
    }

    // ---- Ekspor akun ke PC (satu file .musebackup, bisa banyak akun) ----

    private void promptExportSelect() {
        accounts = Accounts.load(this);
        if (accounts.isEmpty()) {
            showMessage("Ekspor Akun ke PC",
                    "Belum ada akun di HP ini. Tambah akun dan login dulu, "
                            + "baru ekspor ke PC.");
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(8), pad, 0);

        TextView info = new TextView(this);
        StringBuilder infoText = new StringBuilder(
                "Centang akun yang mau dipindah ke PC. Semua yang dicentang "
                        + "masuk ke satu file terenkripsi yang nanti diimpor "
                        + "di Muse Switcher desktop.");
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            infoText.append("\n\nPERINGATAN: WebView HP ini tidak mendukung "
                    + "multi-profil, semua akun berbagi cookie yang sama, jadi "
                    + "isi ekspor tiap akun bisa sama.");
        }
        info.setText(infoText.toString());
        box.addView(info);

        List<CheckBox> checks = new ArrayList<>();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button selectAll = new Button(this);
        selectAll.setText("Pilih semua");
        selectAll.setOnClickListener(v -> {
            for (CheckBox c : checks) c.setChecked(true);
        });
        Button selectNone = new Button(this);
        selectNone.setText("Kosongkan");
        selectNone.setOnClickListener(v -> {
            for (CheckBox c : checks) c.setChecked(false);
        });
        row.addView(selectAll);
        row.addView(selectNone);
        box.addView(row);

        for (Accounts.Account a : accounts) {
            CheckBox check = new CheckBox(this);
            check.setText(a.name);
            check.setChecked(true);
            checks.add(check);
            box.addView(check);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Ekspor Akun ke PC")
                .setView(scroll)
                .setPositiveButton("Lanjut", null)
                .setNegativeButton("Batal", null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            List<Accounts.Account> selected = new ArrayList<>();
            for (int i = 0; i < accounts.size(); i++) {
                if (checks.get(i).isChecked()) selected.add(accounts.get(i));
            }
            if (selected.isEmpty()) {
                Toast.makeText(this, "Centang minimal satu akun",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            promptExportPassword(selected);
        });
    }

    private void promptExportPassword(List<Accounts.Account> selected) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(8), pad, 0);

        TextView warn = new TextView(this);
        warn.setText("Peringatan: file ekspor ini sama sensitifnya dengan kunci "
                + "semua akun yang dicentang. Siapa pun yang punya file ini dan "
                + "kata sandinya bisa masuk ke akun-akun itu tanpa login.\n\n"
                + "Jangan kirim file ini lewat chat. Pindahkan lewat kabel/USB "
                + "atau penyimpanan pribadi, dan hapus salinannya sesudah impor "
                + "di PC berhasil. Kata sandi jangan disimpan bersama file-nya.\n\n"
                + "Buat kata sandi ekspor (minimal 8 karakter). Kata sandi ini "
                + "yang dimasukkan saat impor di PC:");
        box.addView(warn);

        EditText password = new EditText(this);
        password.setHint("Kata sandi ekspor");
        password.setSingleLine(true);
        password.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(password);

        EditText repeat = new EditText(this);
        repeat.setHint("Ulangi kata sandi");
        repeat.setSingleLine(true);
        repeat.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(repeat);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Ekspor " + selected.size() + " akun ke PC")
                .setView(scroll)
                .setPositiveButton("Buat File Ekspor", null)
                .setNegativeButton("Batal", null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String pass = password.getText().toString();
            if (pass.length() < 8) {
                Toast.makeText(this, "Kata sandi minimal 8 karakter",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            if (!pass.equals(repeat.getText().toString())) {
                Toast.makeText(this, "Kata sandi ulangan tidak sama",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            runExport(selected, pass);
        });
    }

    /** Ambil cookie tiap akun dari profil WebView-nya. Jalan di UI thread. */
    private List<BackupExport.ExportAccount> collectExportAccounts(
            List<Accounts.Account> selected) {
        boolean multiProfile =
                WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        List<BackupExport.ExportAccount> out = new ArrayList<>();
        for (Accounts.Account a : selected) {
            BackupExport.ExportAccount ea =
                    new BackupExport.ExportAccount("hp-" + a.profile, a.name);
            CookieManager cm = multiProfile
                    ? ProfileStore.getInstance().getOrCreateProfile(a.profile)
                            .getCookieManager()
                    : CookieManager.getInstance();
            for (String[] urlAndHost : EXPORT_COOKIE_URLS) {
                String header = cm.getCookie(urlAndHost[0]);
                BackupExport.addCookiesFromHeader(ea, urlAndHost[1], header);
            }
            out.add(ea);
        }
        return out;
    }

    private void runExport(List<Accounts.Account> selected, String password) {
        List<BackupExport.ExportAccount> exportAccounts;
        try {
            exportAccounts = collectExportAccounts(selected);
        } catch (Exception e) {
            showMessage("Ekspor gagal",
                    "Cookie akun tidak bisa dibaca dari profil WebView HP ini. "
                            + "Coba buka akunnya sekali, lalu ekspor lagi.");
            return;
        }
        int totalCookies = 0;
        List<String> noCookieNames = new ArrayList<>();
        for (BackupExport.ExportAccount ea : exportAccounts) {
            totalCookies += ea.cookies.size();
            if (ea.cookies.isEmpty()) noCookieNames.add(ea.alias);
        }
        StringBuilder report = new StringBuilder();
        report.append(exportAccounts.size()).append(" akun diekspor (")
                .append(totalCookies).append(" cookie sesi).");
        if (!noCookieNames.isEmpty()) {
            report.append("\n\nAkun tanpa cookie (tetap diekspor, di PC perlu "
                    + "login manual): ");
            for (int i = 0; i < noCookieNames.size(); i++) {
                if (i > 0) report.append(", ");
                report.append(noCookieNames.get(i));
            }
            report.append(".");
        }
        pendingExportReport = report.toString();

        AlertDialog progress = new AlertDialog.Builder(this)
                .setTitle("Membuat file ekspor")
                .setMessage("Mengenkripsi akun terpilih... (bisa beberapa detik)")
                .setCancelable(false)
                .show();
        new Thread(() -> {
            try {
                String envelope = BackupExport.buildEnvelopeJson(
                        password, exportAccounts, System.currentTimeMillis());
                pendingExportBytes = envelope.getBytes(StandardCharsets.UTF_8);
                runOnUiThread(() -> {
                    progress.dismiss();
                    pickExportDestination();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.dismiss();
                    pendingExportReport = null;
                    showMessage("Ekspor gagal",
                            "File ekspor tidak bisa dibuat di perangkat ini.");
                });
            }
        }).start();
    }

    private void pickExportDestination() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, "muse-switcher-dari-hp.musebackup");
        try {
            startActivityForResult(i, REQ_EXPORT_FILE);
        } catch (Exception e) {
            pendingExportBytes = null;
            pendingExportReport = null;
            showMessage("Ekspor gagal",
                    "Tidak ada aplikasi file untuk menyimpan file ekspor di HP ini.");
        }
    }

    private void writeExportFile(Uri uri) {
        byte[] bytes = pendingExportBytes;
        String report = pendingExportReport;
        pendingExportBytes = null;
        pendingExportReport = null;
        if (bytes == null) return;
        new Thread(() -> {
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IllegalStateException("stream kosong");
                out.write(bytes);
                out.flush();
            } catch (Exception e) {
                runOnUiThread(() -> showMessage("Ekspor gagal",
                        "File ekspor tidak bisa ditulis ke tempat yang dipilih. "
                                + "Coba lagi dan pilih tempat lain."));
                return;
            }
            runOnUiThread(() -> showMessage("Ekspor selesai",
                    report + "\n\nFile tersimpan di tempat yang kamu pilih. "
                            + "Pindahkan ke PC lewat kabel/USB atau penyimpanan "
                            + "pribadi, jangan lewat chat, lalu impor di Muse "
                            + "Switcher desktop dengan kata sandi ekspor tadi. "
                            + "Hapus salinan file-nya sesudah impor berhasil."));
        }).start();
    }

    // ---- Login + sinkron akun HP ⇄ PC ----

    private View buildSyncCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(14);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), Color.GRAY);
        card.setBackground(bg);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.setMargins(0, dp(4), 0, dp(12));
        card.setLayoutParams(cardParams);

        TextView title = new TextView(this);
        title.setText("Login Sinkron (HP ⇄ PC)");
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        card.addView(title);

        TextView info = new TextView(this);
        info.setText("Daftar sekali, lalu masuk dengan username dan kata sandi "
                + "yang sama di Muse Switcher PC dan HP ini. Akun, sesi login, "
                + "dan VPN Config per akun akan sama di kedua perangkat. "
                + "Data di server terenkripsi kata sandimu; server tidak bisa "
                + "membacanya.");
        info.setPadding(0, dp(6), 0, dp(8));
        card.addView(info);

        syncServerInput = new EditText(this);
        syncServerInput.setHint("Server sinkron");
        syncServerInput.setSingleLine(true);
        syncServerInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        card.addView(syncServerInput);

        // Username jangan sampai diubah keyboard: tanpa saran, tanpa
        // autokoreksi, tanpa kapitalisasi otomatis. Username yang beda
        // satu huruf saja bikin login di perangkat lain gagal.
        syncUsernameInput = new EditText(this);
        syncUsernameInput.setHint("Username sinkron");
        syncUsernameInput.setSingleLine(true);
        syncUsernameInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        syncUsernameInput.setAutofillHints(View.AUTOFILL_HINT_USERNAME);
        card.addView(syncUsernameInput);

        syncPasswordInput = new EditText(this);
        syncPasswordInput.setHint("Kata sandi sinkron");
        syncPasswordInput.setSingleLine(true);
        syncPasswordInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        syncPasswordInput.setAutofillHints(View.AUTOFILL_HINT_PASSWORD);
        card.addView(syncPasswordInput);

        // Konfirmasi wajib sama persis saat Daftar, supaya salah ketik
        // ketahuan sekarang, bukan saat login di PC. Saat Masuk kolom ini
        // diabaikan.
        syncPasswordConfirmInput = new EditText(this);
        syncPasswordConfirmInput.setHint(
                "Ulangi kata sandi (wajib sama saat Daftar)");
        syncPasswordConfirmInput.setSingleLine(true);
        syncPasswordConfirmInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        card.addView(syncPasswordConfirmInput);

        syncShowPasswordCheck = new CheckBox(this);
        syncShowPasswordCheck.setText("Tampilkan kata sandi");
        syncShowPasswordCheck.setOnCheckedChangeListener((button, checked) -> {
            int variation = checked
                    ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    : InputType.TYPE_TEXT_VARIATION_PASSWORD;
            int type = InputType.TYPE_CLASS_TEXT | variation
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
            int passSel = syncPasswordInput.getSelectionEnd();
            syncPasswordInput.setInputType(type);
            if (passSel >= 0) syncPasswordInput.setSelection(passSel);
            int confirmSel = syncPasswordConfirmInput.getSelectionEnd();
            syncPasswordConfirmInput.setInputType(type);
            if (confirmSel >= 0) {
                syncPasswordConfirmInput.setSelection(confirmSel);
            }
        });
        card.addView(syncShowPasswordCheck);

        LinearLayout authRow = new LinearLayout(this);
        authRow.setOrientation(LinearLayout.HORIZONTAL);
        syncRegisterButton = new Button(this);
        syncRegisterButton.setText("Daftar");
        syncRegisterButton.setOnClickListener(v -> syncAuth(true));
        syncLoginButton = new Button(this);
        syncLoginButton.setText("Masuk");
        syncLoginButton.setOnClickListener(v -> syncAuth(false));
        authRow.addView(syncRegisterButton, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        authRow.addView(syncLoginButton, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(authRow);

        syncNowButton = new Button(this);
        syncNowButton.setText("Sinkron Sekarang");
        syncNowButton.setOnClickListener(v -> syncNow(true));
        card.addView(syncNowButton);

        LinearLayout sessionRow = new LinearLayout(this);
        sessionRow.setOrientation(LinearLayout.HORIZONTAL);
        syncLogoutButton = new Button(this);
        syncLogoutButton.setText("Keluar");
        syncLogoutButton.setOnClickListener(v -> syncLogout());
        syncDeleteButton = new Button(this);
        syncDeleteButton.setText("Hapus Akun Sinkron");
        syncDeleteButton.setOnClickListener(v -> confirmDeleteSyncAccount());
        sessionRow.addView(syncLogoutButton, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sessionRow.addView(syncDeleteButton, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(sessionRow);

        syncStatusText = new TextView(this);
        syncStatusText.setPadding(0, dp(8), 0, dp(8));
        card.addView(syncStatusText);

        TextView warn = new TextView(this);
        warn.setTextSize(12);
        warn.setText("PERINGATAN: kata sandi sinkron adalah kunci semua "
                + "akunmu. Lupa kata sandi berarti data sinkron tidak bisa "
                + "dibuka lagi, tidak ada reset dan server tidak bisa "
                + "membantu. Jangan bagikan username + kata sandi ini ke "
                + "siapa pun: siapa pun yang punya keduanya bisa mengambil "
                + "semua sesi akunmu tanpa login. Kata sandi tersimpan di "
                + "penyimpanan privat aplikasi ini supaya sinkron otomatis "
                + "jalan, jadi kunci layar HP-mu juga penting.");
        card.addView(warn);
        return card;
    }

    private void refreshSyncCard() {
        if (syncStatusText == null) return;
        boolean loggedIn = SyncStore.isLoggedIn(this);
        // Isian user yang belum tersimpan (mis. sesudah gagal masuk) jangan
        // ditimpa nilai tersimpan.
        if (loggedIn || syncServerInput.getText().toString().trim().isEmpty()) {
            syncServerInput.setText(SyncStore.server(this));
        }
        if (loggedIn || syncUsernameInput.getText().toString().trim().isEmpty()) {
            syncUsernameInput.setText(SyncStore.username(this));
        }
        syncPasswordInput.setText("");
        syncPasswordInput.setHint(loggedIn
                ? "Kata sandi tersimpan di HP ini" : "Kata sandi sinkron");
        syncPasswordConfirmInput.setText("");
        syncShowPasswordCheck.setChecked(false);
        syncServerInput.setEnabled(!loggedIn);
        syncUsernameInput.setEnabled(!loggedIn);
        syncPasswordInput.setEnabled(!loggedIn);
        syncPasswordConfirmInput.setVisibility(
                loggedIn ? View.GONE : View.VISIBLE);
        syncShowPasswordCheck.setVisibility(
                loggedIn ? View.GONE : View.VISIBLE);
        syncRegisterButton.setVisibility(loggedIn ? View.GONE : View.VISIBLE);
        syncLoginButton.setVisibility(loggedIn ? View.GONE : View.VISIBLE);
        syncNowButton.setVisibility(loggedIn ? View.VISIBLE : View.GONE);
        syncLogoutButton.setVisibility(loggedIn ? View.VISIBLE : View.GONE);
        syncDeleteButton.setVisibility(loggedIn ? View.VISIBLE : View.GONE);
        syncNowButton.setEnabled(!syncRunning);

        String lastStatus = SyncStore.lastStatus(this);
        if (loggedIn) {
            String head = "Login sebagai " + SyncStore.username(this)
                    + " di " + SyncStore.server(this) + ".";
            syncStatusText.setText(lastStatus.isEmpty()
                    ? head + "\nBelum pernah sinkron dari HP ini."
                    : head + "\n" + lastStatus);
        } else {
            syncStatusText.setText(lastStatus.isEmpty()
                    ? "Belum login sinkron."
                    : lastStatus);
        }
    }

    private void syncAuth(boolean register) {
        String username = SyncClient.normalizeUsername(
                syncUsernameInput.getText().toString());
        String password = syncPasswordInput.getText().toString();
        if (username.isEmpty() || username.contains(" ")) {
            Toast.makeText(this, "Username sinkron kosong atau mengandung spasi",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (register && password.length() < 8) {
            Toast.makeText(this, "Kata sandi sinkron minimal 8 karakter",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (register && !password.equals(
                syncPasswordConfirmInput.getText().toString())) {
            Toast.makeText(this, "Kata sandi ulangan tidak sama. Ketik ulang "
                    + "kata sandi yang sama persis di kedua kolom.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (!register && password.isEmpty()) {
            Toast.makeText(this, "Kata sandi sinkron kosong",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String server;
        try {
            server = SyncClient.normalizeServer(
                    syncServerInput.getText().toString());
        } catch (SyncClient.SyncException e) {
            showMessage("Login Sinkron", e.getMessage());
            return;
        }
        syncRegisterButton.setEnabled(false);
        syncLoginButton.setEnabled(false);
        syncStatusText.setText(register
                ? "Mendaftarkan akun sinkron..." : "Masuk ke sinkron...");
        new Thread(() -> {
            try {
                SyncClient.AuthResult result = register
                        ? SyncClient.register(server, username, password)
                        : SyncClient.login(server, username, password);
                runOnUiThread(() -> {
                    SyncStore.saveSession(this, server, result.username,
                            result.token, password);
                    SyncStore.saveStatus(this, register
                            ? "Akun sinkron dibuat. Sinkron pertama jalan..."
                            : "Berhasil masuk. Sinkron jalan...");
                    syncRegisterButton.setEnabled(true);
                    syncLoginButton.setEnabled(true);
                    refreshSyncCard();
                    Toast.makeText(this, "Login sinkron sebagai "
                            + result.username, Toast.LENGTH_SHORT).show();
                    syncNow(false);
                });
            } catch (SyncClient.SyncException e) {
                runOnUiThread(() -> {
                    SyncStore.saveStatus(this, (register
                            ? "Daftar gagal: " : "Masuk gagal: ")
                            + e.getMessage());
                    syncRegisterButton.setEnabled(true);
                    syncLoginButton.setEnabled(true);
                    refreshSyncCard();
                    showMessage(register ? "Daftar sinkron gagal"
                            : "Masuk sinkron gagal", e.getMessage());
                });
            }
        }).start();
    }

    private void syncLogout() {
        SyncStore.clearSession(this);
        SyncStore.saveStatus(this, "Sudah keluar dari sinkron. "
                + "Akun lokal tetap ada di HP ini dan tidak berubah.");
        refreshSyncCard();
        Toast.makeText(this, "Keluar dari sinkron", Toast.LENGTH_SHORT).show();
    }

    private void confirmDeleteSyncAccount() {
        new AlertDialog.Builder(this)
                .setTitle("Hapus akun sinkron dari server?")
                .setMessage("Data sinkron terenkripsi untuk username "
                        + SyncStore.username(this) + " di "
                        + SyncStore.server(this) + " akan dihapus dari server. "
                        + "Perangkat lain yang login username ini tidak akan "
                        + "bisa sinkron lagi. Akun lokal di HP ini tetap ada.\n\n"
                        + "Ini tidak bisa dibatalkan.")
                .setPositiveButton("Hapus dari Server", (d, w) -> {
                    String server = SyncStore.server(this);
                    String token = SyncStore.token(this);
                    syncStatusText.setText("Menghapus akun sinkron dari server...");
                    new Thread(() -> {
                        try {
                            SyncClient.deleteAccount(server, token);
                            runOnUiThread(() -> {
                                SyncStore.clearSession(this);
                                SyncStore.saveStatus(this,
                                        "Akun sinkron sudah dihapus dari server. "
                                                + "Akun lokal tetap ada di HP ini.");
                                refreshSyncCard();
                            });
                        } catch (SyncClient.SyncException e) {
                            runOnUiThread(() -> {
                                SyncStore.saveStatus(this,
                                        "Hapus akun sinkron gagal: "
                                                + e.getMessage());
                                refreshSyncCard();
                                showMessage("Hapus akun sinkron gagal",
                                        e.getMessage());
                            });
                        }
                    }).start();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    /** Potret akun lokal untuk satu putaran sinkron (dibuat di UI thread). */
    private static final class SyncSnapshot {
        final List<SyncMerge.Account> accounts = new ArrayList<>();
        final Map<String, String> profileBySyncId = new LinkedHashMap<>();
        SyncMerge.Meta meta;
    }

    private static final class SyncOutcome {
        SyncSnapshot snapshot;
        SyncMerge.Result result;
        long newVersion;
    }

    private SyncSnapshot collectSyncSnapshot() {
        List<Accounts.Account> local = Accounts.load(this);
        List<BackupExport.ExportAccount> exported = collectExportAccounts(local);
        SyncSnapshot snapshot = new SyncSnapshot();
        snapshot.meta = SyncStore.loadMeta(this);
        for (int i = 0; i < local.size(); i++) {
            Accounts.Account a = local.get(i);
            String syncId = SyncStore.syncIdFor(this, a.profile);
            SyncMerge.Account account = new SyncMerge.Account(syncId, a.name);
            account.vpnConfigLink = Accounts.loadVpnConfig(this, a.profile);
            // Cookie dari CookieManager hanya nama=nilai per host, sama
            // seperti ekspor ke PC: path "/", secure, atribut lain kosong.
            for (BackupExport.ExportCookie c : exported.get(i).cookies) {
                SyncMerge.Cookie cookie = new SyncMerge.Cookie();
                cookie.name = c.name;
                cookie.value = c.value;
                cookie.domain = c.domain;
                cookie.path = "/";
                cookie.secure = true;
                account.cookies.add(cookie);
            }
            snapshot.accounts.add(account);
            snapshot.profileBySyncId.put(syncId, a.profile);
        }
        return snapshot;
    }

    /** Sidik cookie akun ini, untuk mendeteksi sesi berubah di WebActivity. */
    private String cookieHash(Accounts.Account a) {
        try {
            List<Accounts.Account> one = new ArrayList<>();
            one.add(a);
            BackupExport.ExportAccount exported = collectExportAccounts(one).get(0);
            List<String> parts = new ArrayList<>();
            for (BackupExport.ExportCookie c : exported.cookies) {
                parts.add(c.domain + "\n" + c.name + "=" + c.value);
            }
            java.util.Collections.sort(parts);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String part : parts) {
                digest.update(part.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest()) {
                sb.append(String.format(Locale.ROOT, "%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Satu putaran sinkron: GET blob, dekripsi, gabung per akun, enkripsi,
     * PUT. Konflik 409 diulangi sekali dari GET. Kegagalan server (termasuk
     * server belum deploy) hanya mengubah status, tidak mengganggu akun.
     */
    private void syncNow(boolean manual) {
        if (!SyncStore.isLoggedIn(this)) {
            if (manual) {
                Toast.makeText(this, "Login sinkron dulu",
                        Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (syncRunning) {
            syncPending = true;
            syncPendingManual = syncPendingManual || manual;
            return;
        }
        SyncSnapshot snapshot;
        try {
            snapshot = collectSyncSnapshot();
        } catch (Exception e) {
            syncFailed(manual, "Cookie akun tidak bisa dibaca dari profil "
                    + "WebView HP ini, sinkron dibatalkan.");
            return;
        }
        syncRunning = true;
        if (syncNowButton != null) syncNowButton.setEnabled(false);
        if (syncStatusText != null) syncStatusText.setText("Sedang sinkron...");
        String server = SyncStore.server(this);
        String token = SyncStore.token(this);
        String password = SyncStore.password(this);
        new Thread(() -> {
            try {
                SyncOutcome outcome = runSyncRound(snapshot, server, token, password);
                runOnUiThread(() -> applySyncResult(outcome, manual));
            } catch (SyncClient.SyncException e) {
                runOnUiThread(() -> syncFailed(manual, e.getMessage()));
            } catch (Exception e) {
                runOnUiThread(() -> syncFailed(manual,
                        "Sinkron gagal karena gangguan tak terduga. "
                                + "Akun lokal tidak berubah."));
            }
        }).start();
    }

    /** Jalan di thread latar. */
    private SyncOutcome runSyncRound(SyncSnapshot snapshot, String server,
                                     String token, String password)
            throws SyncClient.SyncException {
        for (int attempt = 0; attempt < 2; attempt++) {
            SyncClient.BlobResult blob = SyncClient.getBlob(server, token);
            SyncMerge.Payload remote = null;
            if (blob.envelopeJson != null) {
                String payloadJson = SyncClient.decryptEnvelope(
                        password, blob.envelopeJson);
                remote = SyncMerge.parsePayload(payloadJson);
            }
            adoptRemoteAccountsByName(snapshot, remote);
            long now = System.currentTimeMillis();
            SyncMerge.Result merged = SyncMerge.merge(
                    snapshot.accounts, snapshot.meta, remote, now);
            String payloadJson = SyncMerge.buildPayloadJson(merged.accounts,
                    merged.meta, remote == null ? null : remote.extras, now);
            int cookieAccountCount = 0;
            for (SyncMerge.Account a : merged.accounts) {
                if (!a.cookies.isEmpty()) cookieAccountCount++;
            }
            String envelope = SyncClient.encryptEnvelope(password, payloadJson,
                    now, merged.accounts.size(), cookieAccountCount);
            try {
                long newVersion = SyncClient.putBlob(
                        server, token, blob.version, envelope);
                SyncOutcome outcome = new SyncOutcome();
                outcome.snapshot = snapshot;
                outcome.result = merged;
                outcome.newVersion = newVersion;
                return outcome;
            } catch (SyncClient.ConflictException e) {
                if (attempt == 1) {
                    throw new SyncClient.SyncException(
                            "Sinkron bentrok dua kali dengan perangkat lain. "
                                    + "Ketuk Sinkron Sekarang untuk mencoba lagi.");
                }
                // Perangkat lain baru saja mengunggah: GET + gabung ulang.
            }
        }
        throw new SyncClient.SyncException("Sinkron gagal. Coba lagi nanti.");
    }

    /**
     * Akun PC yang namanya sama persis dengan akun HP yang belum terpetakan
     * dianggap akun yang sama: profil HP diikat ke id PC, jadi tidak dobel
     * saat pertama kali sinkron. Jalan di thread latar; pemetaan disimpan
     * langsung supaya tidak hilang bila putaran ini gagal sesudahnya.
     */
    private void adoptRemoteAccountsByName(SyncSnapshot snapshot,
                                           SyncMerge.Payload remote) {
        if (remote == null) return;
        Map<String, String> mapping = SyncStore.loadMapping(this);
        boolean changed = false;
        for (SyncMerge.Account remoteAccount : remote.accounts) {
            if (snapshot.profileBySyncId.containsKey(remoteAccount.id)) continue;
            for (SyncMerge.Account local : snapshot.accounts) {
                String profile = snapshot.profileBySyncId.get(local.id);
                if (profile == null) continue;
                // Hanya akun asli HP yang belum terikat id PC.
                if (!local.id.equals("hp-" + profile)) continue;
                if (mapping.containsKey(profile)) continue;
                if (!local.alias.equalsIgnoreCase(remoteAccount.alias)) continue;
                mapping.put(profile, remoteAccount.id);
                snapshot.profileBySyncId.remove(local.id);
                snapshot.profileBySyncId.put(remoteAccount.id, profile);
                Long updatedAt = snapshot.meta.accountUpdatedAt.remove(local.id);
                if (updatedAt != null) {
                    snapshot.meta.accountUpdatedAt.put(remoteAccount.id, updatedAt);
                }
                local.id = remoteAccount.id;
                changed = true;
                break;
            }
        }
        if (changed) SyncStore.saveMapping(this, mapping);
    }

    /** Terapkan hasil gabungan ke daftar lokal. Jalan di UI thread. */
    private void applySyncResult(SyncOutcome outcome, boolean manual) {
        long now = System.currentTimeMillis();
        List<Accounts.Account> current = Accounts.load(this);
        Set<String> currentProfiles = new HashSet<>();
        for (Accounts.Account a : current) currentProfiles.add(a.profile);
        Set<String> snapshotProfiles =
                new HashSet<>(outcome.snapshot.profileBySyncId.values());

        Map<String, String> mapping = SyncStore.loadMapping(this);
        Map<String, String> profileBySyncId =
                new HashMap<>(outcome.snapshot.profileBySyncId);
        for (Map.Entry<String, String> e : mapping.entrySet()) {
            if (currentProfiles.contains(e.getKey())) {
                profileBySyncId.put(e.getValue(), e.getKey());
            }
        }

        // Akun yang dihapus user selagi sinkron jalan tidak dihidupkan lagi.
        Set<String> deletedDuringSync = new HashSet<>();
        for (Map.Entry<String, String> e
                : outcome.snapshot.profileBySyncId.entrySet()) {
            if (!currentProfiles.contains(e.getValue())
                    && !outcome.result.deleteLocal.contains(e.getKey())) {
                deletedDuringSync.add(e.getKey());
            }
        }

        // Catatan ubahan/hapus yang dicatat selagi sinkron jalan dipertahankan.
        SyncMerge.Meta meta = outcome.result.meta.copy();
        SyncMerge.Meta currentMeta = SyncStore.loadMeta(this);
        for (Map.Entry<String, Long> e : currentMeta.accountUpdatedAt.entrySet()) {
            if (e.getValue() > meta.updatedAt(e.getKey())) {
                meta.accountUpdatedAt.put(e.getKey(), e.getValue());
            }
        }
        for (Map.Entry<String, Long> e : currentMeta.tombstones.entrySet()) {
            if (e.getValue() > meta.tombstoneAt(e.getKey())) {
                meta.tombstones.put(e.getKey(), e.getValue());
            }
        }

        List<Accounts.Account> taken = new ArrayList<>(current);
        List<Accounts.Account> finalAccounts = new ArrayList<>();
        Set<String> handledProfiles = new HashSet<>();
        List<Object[]> installPlan = new ArrayList<>(); // profil, akun, timpa?
        int created = 0, updated = 0, deleted = 0;
        for (SyncMerge.Account merged : outcome.result.accounts) {
            if (deletedDuringSync.contains(merged.id)) {
                meta.tombstones.put(merged.id, now);
                meta.accountUpdatedAt.remove(merged.id);
                continue;
            }
            String profile = profileBySyncId.get(merged.id);
            boolean existed = profile != null && currentProfiles.contains(profile);
            if (!existed) {
                profile = Accounts.profileId(merged.alias, taken);
                created++;
            }
            Accounts.Account account = new Accounts.Account(merged.alias, profile);
            finalAccounts.add(account);
            taken.add(account);
            handledProfiles.add(profile);
            mapping.put(profile, merged.id);
            if (outcome.result.installFromRemote.contains(merged.id)) {
                if (existed) updated++;
                if (merged.vpnConfigLink != null) {
                    Accounts.saveVpnConfig(this, profile, merged.vpnConfigLink);
                } else {
                    Accounts.clearVpnConfig(this, profile);
                }
                // Sesi profil diganti persis sesi hasil gabungan, kecuali
                // hasil gabungan memang tidak punya cookie sama sekali.
                installPlan.add(new Object[]{profile, merged,
                        !merged.cookies.isEmpty()});
            }
        }
        for (String syncId : outcome.result.deleteLocal) {
            String profile = profileBySyncId.get(syncId);
            if (profile != null && currentProfiles.contains(profile)
                    && !handledProfiles.contains(profile)) {
                deleted++;
                Accounts.clearVpnConfig(this, profile);
                if (WebViewFeature.isFeatureSupported(
                        WebViewFeature.MULTI_PROFILE)) {
                    try {
                        ProfileStore.getInstance().deleteProfile(profile);
                    } catch (Exception ignored) { }
                }
            }
            mapping.values().removeIf(syncId::equals);
        }
        // Akun yang ditambah user selagi sinkron jalan tetap dipertahankan;
        // putaran berikutnya yang mengunggahnya.
        boolean guardChanged = !deletedDuringSync.isEmpty();
        for (Accounts.Account a : current) {
            if (!snapshotProfiles.contains(a.profile)
                    && !handledProfiles.contains(a.profile)) {
                finalAccounts.add(a);
                guardChanged = true;
            }
        }

        Accounts.save(this, finalAccounts);
        SyncStore.saveMapping(this, mapping);
        SyncStore.saveMeta(this, meta);
        StringBuilder status = new StringBuilder();
        status.append("Sinkron terakhir: ").append(formatSyncTime(now))
                .append(" • ").append(finalAccounts.size()).append(" akun")
                .append(" • versi ").append(outcome.newVersion).append(".");
        if (created > 0) status.append(" ").append(created).append(" akun baru dari PC.");
        if (updated > 0) status.append(" ").append(updated).append(" akun diperbarui dari PC.");
        if (deleted > 0) status.append(" ").append(deleted).append(" akun dihapus mengikuti PC.");
        SyncStore.saveSyncResult(this, outcome.newVersion, now, status.toString());
        refresh();
        refreshSyncCard();
        final boolean needAnotherRound = guardChanged;
        installRemoteCookies(installPlan, () -> finishSync(needAnotherRound));
    }

    /** Pasang cookie akun yang versi PC-nya menang, satu per satu. */
    private void installRemoteCookies(List<Object[]> plan, Runnable done) {
        if (plan.isEmpty()) {
            done.run();
            return;
        }
        int[] idx = {0};
        boolean[] finished = {false};
        Runnable finish = () -> {
            if (finished[0]) return;
            finished[0] = true;
            refresh();
            done.run();
        };
        Runnable[] next = new Runnable[1];
        next[0] = () -> {
            if (idx[0] >= plan.size()) {
                finish.run();
                return;
            }
            Object[] step = plan.get(idx[0]++);
            String profile = (String) step[0];
            SyncMerge.Account merged = (SyncMerge.Account) step[1];
            boolean overwrite = (Boolean) step[2];
            List<BackupImport.CookieData> cookies = new ArrayList<>();
            for (SyncMerge.Cookie c : merged.cookies) {
                BackupImport.CookieData cd = toCookieData(c);
                if (cd != null) cookies.add(cd);
            }
            try {
                BackupImport.installCookies(profile, cookies, overwrite,
                        (installed, total) -> next[0].run());
            } catch (Exception e) {
                next[0].run();
            }
        };
        next[0].run();
        // Jaga-jaga bila callback cookie tidak pernah kembali.
        new Handler(Looper.getMainLooper()).postDelayed(finish, 30_000);
    }

    /** Cookie hasil sinkron -> bentuk yang bisa dipasang CookieManager. */
    private BackupImport.CookieData toCookieData(SyncMerge.Cookie c) {
        String host = c.domain.startsWith(".")
                ? c.domain.substring(1) : c.domain;
        if (!BackupImport.isAllowedHost(host.toLowerCase(Locale.ROOT))) {
            return null;
        }
        long nowSec = System.currentTimeMillis() / 1000;
        if (!c.session && c.expirationDate > 0 && c.expirationDate <= nowSec) {
            return null;
        }
        BackupImport.CookieData cd = new BackupImport.CookieData();
        cd.name = c.name;
        cd.value = c.value;
        cd.domain = c.domain;
        cd.path = c.path;
        cd.secure = c.secure;
        cd.httpOnly = c.httpOnly;
        cd.hostOnly = c.hostOnly;
        cd.session = c.session;
        cd.sameSite = c.sameSite;
        cd.expirationDate = c.expirationDate;
        return cd;
    }

    private void syncFailed(boolean manual, String message) {
        SyncStore.saveStatus(this, "Sinkron gagal (" + formatSyncTime(
                System.currentTimeMillis()) + "): " + message);
        refreshSyncCard();
        if (manual) showMessage("Sinkron gagal", message);
        finishSync(false);
    }

    private void finishSync(boolean needAnotherRound) {
        syncRunning = false;
        if (syncNowButton != null) syncNowButton.setEnabled(true);
        if (syncPending) {
            boolean manual = syncPendingManual;
            syncPending = false;
            syncPendingManual = false;
            syncNow(manual);
        } else if (needAnotherRound && SyncStore.isLoggedIn(this)) {
            syncNow(false);
        }
    }

    private String formatSyncTime(long ms) {
        return new SimpleDateFormat("d MMM yyyy HH.mm",
                new Locale("id", "ID")).format(new Date(ms));
    }

    // ---- Update otomatis dari GitHub Releases ----

    private String currentVersionName() {
        try {
            String v = getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName;
            return v == null ? "0" : v;
        } catch (Exception e) {
            return "0";
        }
    }

    private void checkForUpdate(boolean manual) {
        AlertDialog progress = manual
                ? new AlertDialog.Builder(this)
                        .setTitle("Cek Update")
                        .setMessage("Memeriksa rilis terbaru di GitHub...")
                        .setCancelable(false)
                        .show()
                : null;
        new Thread(() -> {
            UpdateCheck.UpdateInfo info;
            try {
                String json = httpGetText(UpdateCheck.LATEST_RELEASE_URL, 2 * 1024 * 1024);
                info = UpdateCheck.findApkAsset(json);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (progress != null) progress.dismiss();
                    if (manual) {
                        showMessage("Cek Update",
                                "Gagal memeriksa update. Periksa koneksi internet, "
                                        + "lalu coba lagi.");
                    }
                });
                return;
            }
            runOnUiThread(() -> {
                if (progress != null) progress.dismiss();
                String current = currentVersionName();
                if (info == null) {
                    if (manual) {
                        showMessage("Cek Update",
                                "Rilis terbaru di GitHub tidak membawa file APK HP, "
                                        + "jadi tidak ada update yang bisa dipasang "
                                        + "dari sini. Versi sekarang: " + current + ".");
                    }
                    return;
                }
                if (UpdateCheck.compareVersions(info.version, current) <= 0) {
                    if (manual) {
                        showMessage("Cek Update",
                                "Sudah versi terbaru (" + current + ").");
                    }
                    return;
                }
                offerUpdate(info, current);
            });
        }).start();
    }

    private void offerUpdate(UpdateCheck.UpdateInfo info, String current) {
        new AlertDialog.Builder(this)
                .setTitle("Update tersedia")
                .setMessage("Muse Switcher HP versi " + info.version
                        + " tersedia (sekarang " + current + ").\n\n"
                        + "File akan diunduh dari GitHub Releases repo "
                        + "BloosomNet/muse-switcher dan checksum SHA256-nya "
                        + "diverifikasi sebelum pemasangan dibuka. Pemasangan "
                        + "tetap butuh konfirmasimu.")
                .setPositiveButton("Unduh dan Pasang", (d, w) -> downloadUpdate(info))
                .setNegativeButton("Nanti", null)
                .show();
    }

    private void downloadUpdate(UpdateCheck.UpdateInfo info) {
        if (info.sha256Url == null) {
            // Gagal tertutup: tanpa checksum resmi, APK tidak diunduh/dipasang.
            showMessage("Update dibatalkan",
                    "Rilis ini tidak membawa file checksum .sha256 untuk APK-nya, "
                            + "jadi update tidak diunduh demi keamanan.");
            return;
        }
        AlertDialog progress = new AlertDialog.Builder(this)
                .setTitle("Mengunduh update")
                .setMessage("Mengunduh " + info.apkName
                        + " dan memverifikasi checksum-nya...")
                .setCancelable(false)
                .show();
        new Thread(() -> {
            File partFile = null;
            try {
                String expected = UpdateCheck.parseExpectedSha256(
                        httpGetText(info.sha256Url, 64 * 1024));
                if (expected == null) {
                    throw new IllegalStateException("checksum tidak terbaca");
                }
                File dir = new File(getFilesDir(), "updates");
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new IllegalStateException("folder unduhan gagal dibuat");
                }
                partFile = new File(dir, info.apkName + ".part");
                httpDownloadToFile(info.apkUrl, partFile);
                String actual;
                try (InputStream in = new FileInputStream(partFile)) {
                    actual = UpdateCheck.sha256Hex(in);
                }
                if (!UpdateCheck.checksumMatches(actual, expected)) {
                    // Gagal tertutup: file dibuang, installer tidak dibuka.
                    partFile.delete();
                    runOnUiThread(() -> {
                        progress.dismiss();
                        showMessage("Update dibatalkan",
                                "Checksum file unduhan tidak cocok dengan checksum "
                                        + "resmi di GitHub, jadi file-nya dihapus dan "
                                        + "tidak dipasang. Coba cek update lagi nanti.");
                    });
                    return;
                }
                File apkFile = new File(dir, info.apkName);
                if (apkFile.exists()) apkFile.delete();
                if (!partFile.renameTo(apkFile)) {
                    throw new IllegalStateException("file unduhan gagal disiapkan");
                }
                runOnUiThread(() -> {
                    progress.dismiss();
                    installUpdate(apkFile);
                });
            } catch (Exception e) {
                if (partFile != null && partFile.exists()) partFile.delete();
                runOnUiThread(() -> {
                    progress.dismiss();
                    showMessage("Update gagal",
                            "Unduhan update gagal atau checksum-nya tidak bisa "
                                    + "diverifikasi, jadi tidak ada yang dipasang. "
                                    + "Periksa koneksi internet, lalu coba lagi.");
                });
            }
        }).start();
    }

    private void installUpdate(File apkFile) {
        if (!getPackageManager().canRequestPackageInstalls()) {
            pendingInstallFile = apkFile;
            new AlertDialog.Builder(this)
                    .setTitle("Izin pasang aplikasi")
                    .setMessage("Android butuh izin khusus supaya Muse Switcher "
                            + "bisa membuka pemasangan update. Beri izin \"Pasang "
                            + "aplikasi yang tidak dikenal\" untuk aplikasi ini di "
                            + "Pengaturan, lalu kembali ke sini: pemasangan akan "
                            + "dilanjutkan otomatis dan tetap butuh konfirmasimu.")
                    .setPositiveButton("Buka Pengaturan", (d, w) -> {
                        try {
                            Intent i = new Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + getPackageName()));
                            startActivity(i);
                        } catch (Exception e) {
                            pendingInstallFile = null;
                            showMessage("Update gagal",
                                    "Pengaturan izin pasang aplikasi tidak bisa "
                                            + "dibuka di HP ini.");
                        }
                    })
                    .setNegativeButton("Nanti", (d, w) -> pendingInstallFile = null)
                    .show();
            return;
        }
        launchInstaller(apkFile);
    }

    private void launchInstaller(File apkFile) {
        try {
            Uri uri = FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", apkFile);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (Exception e) {
            showMessage("Update gagal",
                    "Pemasang Android tidak bisa dibuka untuk file update ini.");
        }
    }

    private String httpGetText(String url, int maxBytes) throws Exception {
        HttpURLConnection conn = openHttp(url);
        try (InputStream in = conn.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > maxBytes) {
                    throw new IllegalStateException("respons terlalu besar");
                }
            }
            return out.toString(StandardCharsets.UTF_8.name());
        } finally {
            conn.disconnect();
        }
    }

    private void httpDownloadToFile(String url, File dest) throws Exception {
        HttpURLConnection conn = openHttp(url);
        try (InputStream in = conn.getInputStream();
             OutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
                if (total > 200L * 1024 * 1024) {
                    throw new IllegalStateException("file update terlalu besar");
                }
            }
            out.flush();
        } finally {
            conn.disconnect();
        }
    }

    private HttpURLConnection openHttp(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15_000);
        conn.setReadTimeout(60_000);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        conn.setRequestProperty("User-Agent",
                "MuseSwitcherHP/" + currentVersionName());
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            conn.disconnect();
            throw new IllegalStateException("HTTP " + code);
        }
        return conn;
    }

    private void showError(String message) {
        showMessage("Impor gagal", message);
    }

    private void showMessage(String title, String message) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("OK", null)
                .show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
