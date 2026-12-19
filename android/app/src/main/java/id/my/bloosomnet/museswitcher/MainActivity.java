package id.my.bloosomnet.museswitcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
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
import java.util.ArrayList;
import java.util.List;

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
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView hint = new TextView(this);
        hint.setText("Ketuk akun untuk membuka. Tekan lama untuk VPN Config "
                + "atau menghapus akun.");
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(10), 0, dp(10));
        root.addView(hint);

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

        setContentView(root);
        refresh();
        // Cek update diam-diam saat aplikasi dibuka; hanya menawarkan bila
        // ada versi lebih baru, gagal cek tidak mengganggu.
        checkForUpdate(false);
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
                    accounts.add(new Accounts.Account(name, Accounts.profileId(name, accounts)));
                    Accounts.save(this, accounts);
                    refresh();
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
                refresh();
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
            refresh();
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
                    accounts.remove(a);
                    Accounts.save(this, accounts);
                    Accounts.clearVpnConfig(this, a.profile);
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                        try {
                            ProfileStore.getInstance().deleteProfile(a.profile);
                        } catch (Exception ignored) { }
                    }
                    refresh();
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
