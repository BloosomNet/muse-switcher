package id.my.bloosomnet.museswitcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class WebActivity extends Activity {
    static final String EXTRA_NAME = "nama";
    static final String EXTRA_PROFILE = "profil";
    private static final int REQ_FILE = 1001;
    private static final long PROBE_MS = 2000;
    private static final long POLL_MS = 3000;
    private static final long CODE_FRESH_MS = 15 * 60 * 1000L;

    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private TextView statusKode;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private String alamatTempMail;
    private boolean memantau;
    private boolean sedangAmbil;
    private String kodeTerakhirDiisi;

    // Probe halaman: ada kolom kode? email temp-mail apa yang terketik?
    private static final String JS_PROBE =
            "(function(){"
            + "var inputs=[].slice.call(document.querySelectorAll('input'));"
            + "var email='';"
            + "inputs.forEach(function(i){var v=(i.value||'').trim();"
            + "if(v.indexOf('@bloosomnet.my.id')>-1)email=v;});"
            + "var code=inputs.some(function(i){"
            + "var a=(i.getAttribute('autocomplete')||'').toLowerCase();"
            + "var n=((i.name||'')+' '+(i.id||'')+' '+(i.placeholder||'')+' '"
            + "+(i.getAttribute('aria-label')||'')).toLowerCase();"
            + "return a==='one-time-code'||/code|kode|otp|verif/.test(n)"
            + "||(i.maxLength===6&&(i.inputMode==='numeric'||i.type==='tel'||i.type==='number'));});"
            + "var seg=inputs.filter(function(i){return i.maxLength===1;}).length>=4;"
            + "return JSON.stringify({email:email,code:code||seg});"
            + "})()";

    private static String jsIsiKode(String kode) {
        return "(function(){var kode='" + kode + "';"
                + "var inputs=[].slice.call(document.querySelectorAll('input'));"
                + "function setVal(i,v){var d=Object.getOwnPropertyDescriptor("
                + "window.HTMLInputElement.prototype,'value');"
                + "if(d&&d.set)d.set.call(i,v);else i.value=v;"
                + "i.dispatchEvent(new Event('input',{bubbles:true}));"
                + "i.dispatchEvent(new Event('change',{bubbles:true}));}"
                + "var seg=inputs.filter(function(i){return i.maxLength===1"
                + "&&i.offsetParent!==null;});"
                + "if(seg.length>=kode.length){"
                + "seg.slice(0,kode.length).forEach(function(i,idx){"
                + "i.focus();setVal(i,kode[idx]);});"
                + "return 'seg';}"
                + "var target=null;"
                + "inputs.forEach(function(i){if(target)return;"
                + "var a=(i.getAttribute('autocomplete')||'').toLowerCase();"
                + "var n=((i.name||'')+' '+(i.id||'')+' '+(i.placeholder||'')+' '"
                + "+(i.getAttribute('aria-label')||'')).toLowerCase();"
                + "if(a==='one-time-code'||/code|kode|otp|verif/.test(n)"
                + "||(i.maxLength>=4&&i.maxLength<=8"
                + "&&(i.inputMode==='numeric'||i.type==='tel'||i.type==='number')))"
                + "target=i;});"
                + "if(!target)return 'none';"
                + "target.focus();setVal(target,kode);return 'ok';"
                + "})()";
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String profile = getIntent().getStringExtra(EXTRA_PROFILE);
        if (profile == null) profile = "default";
        String nama = getIntent().getStringExtra(EXTRA_NAME);
        alamatTempMail = TempMailCode.findTempMailAddress(nama);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(16, 8, 16, 8);
        Button btnKode = new Button(this);
        btnKode.setText("Ambil kode dari temp-mail");
        btnKode.setOnClickListener(v -> ambilKodeManual());
        bar.addView(btnKode);
        statusKode = new TextView(this);
        statusKode.setPadding(16, 0, 0, 0);
        statusKode.setText(alamatTempMail != null
                ? "Kode temp-mail otomatis untuk " + alamatTempMail
                : "Pakai email @bloosomnet.my.id, kodenya terisi otomatis");
        bar.addView(statusKode, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(bar);

        web = new WebView(this);
        root.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            WebViewCompat.setProfile(web, profile);
        } else {
            Toast.makeText(this,
                    "WebView HP ini tidak mendukung multi-profil, cookie akan berbagi.",
                    Toast.LENGTH_LONG).show();
        }

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(false);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri url = req.getUrl();
                String scheme = url.getScheme();
                if ("http".equals(scheme) || "https".equals(scheme)) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, url));
                } catch (Exception ignored) { }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                CookieManager.getInstance().flush();
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                try {
                    startActivityForResult(params.createIntent(), REQ_FILE);
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });

        web.setDownloadListener((url, userAgent, contentDisposition, mimeType, length) -> {
            try {
                DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
                r.setMimeType(mimeType);
                r.addRequestHeader("User-Agent", userAgent);
                String cookies = CookieManager.getInstance().getCookie(url);
                if (cookies != null) r.addRequestHeader("Cookie", cookies);
                r.setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                        URLUtil.guessFileName(url, contentDisposition, mimeType));
                ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(r);
                Toast.makeText(this, "Unduhan dimulai", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "Unduhan gagal: " + e.getMessage(),
                        Toast.LENGTH_SHORT).show();
            }
        });

        web.loadUrl("https://muse.ai");
        handler.postDelayed(this::probeHalaman, PROBE_MS);
    }

    private void setStatus(String teks) {
        if (statusKode != null) statusKode.setText(teks);
    }

    /** Cek berkala: email temp-mail terketik dan kolom kode muncul. */
    private void probeHalaman() {
        if (web == null) return;
        web.evaluateJavascript(JS_PROBE, hasil -> {
            try {
                if (hasil != null && !"null".equals(hasil)) {
                    JSONObject o = new JSONObject(
                            new org.json.JSONTokener(hasil).nextValue().toString());
                    String email = TempMailCode.normalizeAddress(o.optString("email"));
                    if (email != null && TempMailCode.isTempMailAddress(email)) {
                        alamatTempMail = email;
                    }
                    boolean adaKolomKode = o.optBoolean("code");
                    if (adaKolomKode && alamatTempMail != null && !memantau) {
                        mulaiPantau();
                    }
                }
            } catch (Exception ignored) { }
            handler.postDelayed(this::probeHalaman, PROBE_MS);
        });
    }

    private void mulaiPantau() {
        memantau = true;
        setStatus("Menunggu kode di inbox " + alamatTempMail + " ...");
        handler.post(this::pollInbox);
    }

    private void pollInbox() {
        if (!memantau || web == null) return;
        ambilKode(false);
        handler.postDelayed(this::pollInbox, POLL_MS);
    }

    private void ambilKodeManual() {
        if (alamatTempMail == null) {
            EditText input = new EditText(this);
            input.setHint("alamat@bloosomnet.my.id");
            input.setInputType(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
            new AlertDialog.Builder(this)
                    .setTitle("Ambil kode dari temp-mail")
                    .setMessage("Ketik alamat temp-mail kamu. Inbox temp-mail "
                            + "tanpa login, jadi pakai alamat yang tidak mudah ditebak.")
                    .setView(input)
                    .setPositiveButton("Ambil kode", (d, w) -> {
                        String addr = TempMailCode.normalizeAddress(
                                input.getText().toString());
                        if (addr == null || !TempMailCode.isTempMailAddress(addr)) {
                            Toast.makeText(this,
                                    "Alamat harus @bloosomnet.my.id",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        alamatTempMail = addr;
                        if (!memantau) mulaiPantau();
                        ambilKode(true);
                    })
                    .setNegativeButton("Batal", null)
                    .show();
            return;
        }
        if (!memantau) mulaiPantau();
        ambilKode(true);
    }

    private void ambilKode(boolean manual) {
        if (sedangAmbil || alamatTempMail == null) return;
        sedangAmbil = true;
        final String addr = alamatTempMail;
        io.execute(() -> {
            String kode = null;
            String error = null;
            try {
                kode = cariKodeDiInbox(addr);
            } catch (Exception e) {
                error = e.getMessage();
            }
            final String kodeFinal = kode;
            final String errorFinal = error;
            handler.post(() -> {
                sedangAmbil = false;
                if (web == null) return;
                if (kodeFinal != null) {
                    if (kodeFinal.equals(kodeTerakhirDiisi) && !manual) return;
                    isiKode(kodeFinal);
                } else if (manual) {
                    setStatus(errorFinal != null
                            ? "Gagal mengambil kode: " + errorFinal
                            : "Belum ada kode baru di inbox " + addr);
                }
            });
        });
    }

    /** Inbox terbaru dulu; hanya email Muse/Meta yang masih segar. */
    private String cariKodeDiInbox(String addr) throws Exception {
        JSONObject inbox = getJson(TempMailCode.API_BASE + "/api/inbox?address="
                + URLEncoder.encode(addr, "UTF-8"));
        JSONArray messages = inbox.optJSONArray("messages");
        if (messages == null) return null;
        long sekarang = System.currentTimeMillis();
        for (int i = 0; i < messages.length() && i < 10; i++) {
            JSONObject m = messages.optJSONObject(i);
            if (m == null) continue;
            long diterima = m.optLong("receivedAt", 0);
            if (diterima > 0 && sekarang - diterima > CODE_FRESH_MS) continue;
            if (!TempMailCode.looksLikeCodeMail(
                    m.optString("from"), m.optString("subject"))) continue;
            String kode = TempMailCode.extractCode(
                    m.optString("subject") + " " + m.optString("snippet"));
            if (kode != null) return kode;
            String id = m.optString("id");
            if (!id.isEmpty()) {
                JSONObject isi = getJson(TempMailCode.API_BASE
                        + "/api/message?id=" + URLEncoder.encode(id, "UTF-8"));
                kode = TempMailCode.extractCode(isi.optString("subject")
                        + " " + isi.optString("text")
                        + " " + isi.optString("html"));
                if (kode != null) return kode;
            }
        }
        return null;
    }

    private JSONObject getJson(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", "MuseSwitcherHP/1.7.24");
        try {
            int code = conn.getResponseCode();
            BufferedReader r = new BufferedReader(new InputStreamReader(
                    code >= 400 ? conn.getErrorStream() : conn.getInputStream(),
                    StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            if (code >= 400) throw new Exception("HTTP " + code);
            return new JSONObject(sb.toString());
        } finally {
            conn.disconnect();
        }
    }

    private void isiKode(String kode) {
        web.evaluateJavascript(jsIsiKode(kode), hasil -> {
            if (hasil != null && (hasil.contains("ok") || hasil.contains("seg"))) {
                kodeTerakhirDiisi = kode;
                memantau = false;
                setStatus("Kode dari temp-mail sudah terisi, tinggal lanjut");
                Toast.makeText(this, "Kode verifikasi terisi otomatis",
                        Toast.LENGTH_SHORT).show();
            } else {
                setStatus("Kode ketemu, tapi kolom kode belum muncul di halaman");
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE && fileCallback != null) {
            fileCallback.onReceiveValue(
                    WebChromeClient.FileChooserParams.parseResult(resultCode, data));
            fileCallback = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
        if (web != null) web.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        io.shutdownNow();
        if (web != null) {
            ViewGroup parent = (ViewGroup) web.getParent();
            if (parent != null) parent.removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
