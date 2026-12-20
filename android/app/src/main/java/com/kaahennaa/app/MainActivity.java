package com.kaahennaa.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Message;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.provider.MediaStore;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;
import androidx.webkit.ServiceWorkerClientCompat;
import androidx.webkit.ServiceWorkerControllerCompat;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewFeature;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * KaaHennaa — Android WebView wrapper.
 *
 * Memuat file PWA (index.html, manifest.json, sw.js, icons) dari assets/www
 * melalui WebViewAssetLoader di origin https://appassets.androidplatform.net
 * sehingga localStorage, service worker, dan fetch ke Google Apps Script
 * berjalan seperti di browser biasa.
 *
 * Bridge JavaScript (window.KaaHennaaApp):
 *   - saveFile(filename, content, mimeType)  -> simpan ke folder Downloads
 *   - shareFile(filename, content, mimeType) -> bagikan via menu Share Android
 *   - applyUpdate(html)                     -> simpan index.html baru & muat ulang
 *
 * Pembaruan konten tanpa install ulang APK:
 * index.html terbaru disimpan di penyimpanan internal (files/web/index.html)
 * dan disajikan menggantikan aset bawaan selama file itu ada. Origin tetap
 * sama sehingga seluruh data localStorage tidak hilang.
 */
public class MainActivity extends Activity {

    private static final int REQ_FILE_CHOOSER = 1001;
    private static final String APP_HOST = "appassets.androidplatform.net";
    private static final String START_URL = "https://appassets.androidplatform.net/assets/www/index.html";
    private static final String PREFS = "kh_prefs";
    private static final String KEY_SW_CLEARED = "sw_cleared_v";

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private FrameLayout contentRoot;
    private WebView printView;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        final int bg = Color.parseColor("#f5efe6");

        FrameLayout root = new FrameLayout(this);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setBackgroundColor(bg);

        webView = new WebView(this);
        webView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        webView.setBackgroundColor(bg);
        root.addView(webView);
        setContentView(root);
        contentRoot = root;

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setLoadsImagesAutomatically(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUserAgentString(s.getUserAgentString() + " KaaHennaaAndroid/1.0");

        final WebViewAssetLoader.AssetsPathHandler assetsHandler =
                new WebViewAssetLoader.AssetsPathHandler(this);
        final WebViewAssetLoader assetLoader = new WebViewAssetLoader.Builder()
                .setDomain(APP_HOST)
                .addPathHandler("/assets/", new WebViewAssetLoader.PathHandler() {
                    @Override
                    public WebResourceResponse handle(@NonNull String path) {
                        // index.html yang sudah diperbarui (in-app update) menggantikan aset bawaan
                        if ("www/index.html".equals(path)) {
                            File upd = new File(getFilesDir(), "web/index.html");
                            if (upd.isFile()) {
                                try {
                                    return new WebResourceResponse("text/html", "utf-8",
                                            new FileInputStream(upd));
                                } catch (Exception ignored) {
                                    // gagal baca → pakai aset bawaan
                                }
                            }
                        }
                        return assetsHandler.handle(path);
                    }
                })
                .build();

        // Service worker juga diarahkan ke asset loader agar cache offline bekerja.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) {
            try {
                ServiceWorkerControllerCompat sw = ServiceWorkerControllerCompat.getInstance();
                sw.setServiceWorkerClient(new ServiceWorkerClientCompat() {
                    @Nullable
                    @Override
                    public WebResourceResponse shouldInterceptRequest(@NonNull WebResourceRequest request) {
                        return assetLoader.shouldInterceptRequest(request.getUrl());
                    }
                });
            } catch (Throwable ignored) {
                // Service worker opsional — aset sudah lokal di APK.
            }
        }

        webView.addJavascriptInterface(new Bridge(), "KaaHennaaApp");

        webView.setWebViewClient(new WebViewClient() {
            private boolean swCleared = false;

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                // Migrasi sekali per versi APK: bersihkan service worker & cache lama
                // agar konten terbaru dari penyimpanan internal langsung terpakai.
                if (swCleared || url == null || !url.contains("www/index.html")) return;
                int vc = currentVersionCode();
                int done = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY_SW_CLEARED, 0);
                if (done >= vc) return;
                swCleared = true;
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_SW_CLEARED, vc).apply();
                view.evaluateJavascript(
                        "(async()=>{try{const rs=await navigator.serviceWorker.getRegistrations();" +
                        "for(const r of rs){await r.unregister();}}catch(e){}" +
                        "try{if(window.caches){const ks=await caches.keys();" +
                        "for(const k of ks){await caches.delete(k);}}}catch(e){}})();", null);
                view.postDelayed(() -> view.loadUrl(START_URL + "?fresh=" + System.currentTimeMillis()), 1500);
            }

            @Nullable
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                WebResourceResponse r = assetLoader.shouldInterceptRequest(request.getUrl());
                if (r != null) return r;
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if ("https".equals(uri.getScheme()) && APP_HOST.equals(uri.getHost())) {
                    return false; // biarkan dimuat di dalam WebView
                }
                openExternal(uri);
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                try {
                    Intent intent = params.createIntent();
                    startActivityForResult(intent, REQ_FILE_CHOOSER);
                    return true;
                } catch (Exception e) {
                    filePathCallback = null;
                    Toast.makeText(MainActivity.this,
                            "Tidak bisa membuka pemilih file", Toast.LENGTH_SHORT).show();
                    return false;
                }
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture,
                                          Message resultMsg) {
                // window.open(...) / target="_blank" → buka di browser eksternal (WA, Maps, dll).
                final WebView temp = new WebView(MainActivity.this);
                temp.getSettings().setJavaScriptEnabled(true);
                temp.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                        openExternal(request.getUrl());
                        temp.destroy();
                        return true;
                    }
                });
                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(temp);
                resultMsg.sendToTarget();
                return true;
            }
        });

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl(START_URL);
        }
    }

    private void openExternal(Uri uri) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Aplikasi untuk membuka tautan tidak tersedia",
                    Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }

    private int currentVersionCode() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * Render HTML di WebView tersembunyi lalu tulis PDF langsung ke Downloads
     * (tanpa dialog cetak, tanpa file HTML perantara).
     */
    private void simpanPdf(String name, String html) {
        if (contentRoot == null || html == null || html.isEmpty()) return;
        if (printView != null) {
            try { contentRoot.removeView(printView); printView.destroy(); } catch (Exception ignored) {}
            printView = null;
        }
        final String pdfName = name.toLowerCase().endsWith(".pdf") ? name : name + ".pdf";
        final WebView pv = new WebView(this);
        printView = pv;
        WebSettings ps = pv.getSettings();
        ps.setJavaScriptEnabled(false);
        ps.setAllowFileAccess(false);
        int width = getResources().getDisplayMetrics().widthPixels;
        pv.setLayoutParams(new FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT));
        pv.setAlpha(0f);
        contentRoot.addView(pv);
        pv.setWebViewClient(new WebViewClient() {
            private boolean started = false;

            @Override
            public void onPageFinished(WebView view, String url) {
                if (started) return;
                started = true;
                try {
                    final PrintDocumentAdapter adapter = view.createPrintDocumentAdapter(pdfName);
                    PrintAttributes attrs = new PrintAttributes.Builder()
                            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                            .setResolution(new PrintAttributes.Resolution("pdf", "pdf", 600, 600))
                            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                            .build();
                    adapter.onStart();
                    adapter.onLayout(null, attrs, null, new PrintDocumentAdapter.LayoutResultCallback() {
                        @Override
                        public void onLayoutFinished(PrintDocumentInfo info, boolean changed) {
                            try {
                                final ParcelFileDescriptor pfd = openPdfDestination(pdfName);
                                if (pfd == null) {
                                    Toast.makeText(MainActivity.this, "❌ Gagal membuat file PDF", Toast.LENGTH_LONG).show();
                                    selesaiPdf(pv);
                                    return;
                                }
                                adapter.onWrite(new PageRange[]{PageRange.ALL_PAGES}, pfd, null,
                                        new PrintDocumentAdapter.WriteResultCallback() {
                                    @Override
                                    public void onWriteFinished(PageRange[] pages) {
                                        try { pfd.close(); } catch (Exception ignored) {}
                                        finalisasiPdfDestination();
                                        Toast.makeText(MainActivity.this,
                                                "✅ PDF tersimpan di Downloads/" + pdfName, Toast.LENGTH_LONG).show();
                                        selesaiPdf(pv);
                                        try { adapter.onFinish(); } catch (Exception ignored) {}
                                    }

                                    @Override
                                    public void onWriteFailed(CharSequence error) {
                                        try { pfd.close(); } catch (Exception ignored) {}
                                        Toast.makeText(MainActivity.this,
                                                "❌ Gagal membuat PDF: " + error, Toast.LENGTH_LONG).show();
                                        selesaiPdf(pv);
                                    }
                                });
                            } catch (Exception e) {
                                Toast.makeText(MainActivity.this,
                                        "❌ Gagal membuat PDF: " + e.getMessage(), Toast.LENGTH_LONG).show();
                                selesaiPdf(pv);
                            }
                        }

                        @Override
                        public void onLayoutFailed(CharSequence error) {
                            Toast.makeText(MainActivity.this,
                                    "❌ Gagal menyiapkan halaman: " + error, Toast.LENGTH_LONG).show();
                            selesaiPdf(pv);
                        }
                    }, null);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this,
                            "❌ Gagal membuat PDF: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    selesaiPdf(pv);
                }
            }
        });
        pv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
    }

    private void selesaiPdf(WebView pv) {
        if (contentRoot != null) {
            try { contentRoot.removeView(pv); } catch (Exception ignored) {}
        }
        try { pv.destroy(); } catch (Exception ignored) {}
        if (printView == pv) printView = null;
    }

    private Uri pendingPdfUri;

    private ParcelFileDescriptor openPdfDestination(String name) throws Exception {
        pendingPdfUri = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.MIME_TYPE, "application/pdf");
            cv.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return null;
            pendingPdfUri = uri;
            return getContentResolver().openFileDescriptor(uri, "w");
        }
        File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null) dir = getFilesDir();
        if (!dir.exists() && !dir.mkdirs()) return null;
        File f = new File(dir, name);
        return ParcelFileDescriptor.open(f,
                ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE);
    }

    private void finalisasiPdfDestination() {
        if (pendingPdfUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.IS_PENDING, 0);
            try { getContentResolver().update(pendingPdfUri, cv, null, null); } catch (Exception ignored) {}
        }
        pendingPdfUri = null;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE_CHOOSER) {
            if (filePathCallback == null) return;
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    results = new Uri[n];
                    for (int i = 0; i < n; i++) {
                        results[i] = data.getClipData().getItemAt(i).getUri();
                    }
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) webView.saveState(outState);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.removeJavascriptInterface("KaaHennaaApp");
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    // ============================================================
    // JS BRIDGE
    // ============================================================
    private class Bridge {

        @JavascriptInterface
        public void saveFile(String filename, String content, String mimeType) {
            final String msg = writeToDownloads(filename, content, mimeType);
            runOnUiThread(() -> Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show());
        }

        /**
         * Terapkan pembaruan konten (index.html terbaru dari GitHub).
         * Disimpan di files/web/index.html lalu WebView dimuat ulang.
         * Origin tetap sama → localStorage (booking, dll.) aman.
         */
        @JavascriptInterface
        public void applyUpdate(String html) {
            try {
                if (html == null || html.length() < 1000 || !html.contains("KaaHennaa")) {
                    throw new IllegalArgumentException("file pembaruan tidak valid");
                }
                File dir = new File(getFilesDir(), "web");
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new IllegalStateException("folder pembaruan tidak bisa dibuat");
                }
                File tmp = new File(dir, "index.html.tmp");
                try (FileOutputStream fos = new FileOutputStream(tmp)) {
                    fos.write(html.getBytes(StandardCharsets.UTF_8));
                }
                File dst = new File(dir, "index.html");
                if (dst.exists() && !dst.delete()) {
                    throw new IllegalStateException("file lama tidak bisa diganti");
                }
                if (!tmp.renameTo(dst)) {
                    throw new IllegalStateException("gagal menyimpan file pembaruan");
                }
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, "✅ Pembaruan diterapkan", Toast.LENGTH_SHORT).show();
                    webView.loadUrl(START_URL + "?u=" + System.currentTimeMillis());
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "❌ Gagal menerapkan pembaruan: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }

        @JavascriptInterface
        public void cetakPdf(String filename, String html) {
            final String name = safeName(filename);
            final String content = html == null ? "" : html;
            runOnUiThread(() -> simpanPdf(name, content));
        }

        @JavascriptInterface
        public void shareFile(String filename, String content, String mimeType) {
            try {
                String name = safeName(filename);
                File dir = new File(getCacheDir(), "shared");
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new IllegalStateException("folder cache tidak bisa dibuat");
                }
                File file = new File(dir, name);
                try (FileOutputStream fos = new FileOutputStream(file)) {
                    fos.write(bytesOf(content));
                }
                Uri uri = FileProvider.getUriForFile(
                        MainActivity.this, getPackageName() + ".fileprovider", file);
                String type = (mimeType == null || mimeType.isEmpty())
                        ? "application/octet-stream" : mimeType;
                final Intent send = new Intent(Intent.ACTION_SEND);
                send.setType(type);
                send.putExtra(Intent.EXTRA_STREAM, uri);
                send.putExtra(Intent.EXTRA_SUBJECT, name);
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                final Intent chooser = Intent.createChooser(send, "Bagikan " + name);
                runOnUiThread(() -> {
                    try {
                        startActivity(chooser);
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this,
                                "Tidak ada aplikasi untuk membagikan file", Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "❌ Gagal membagikan: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }
    }

    private static byte[] bytesOf(String content) {
        return content == null ? new byte[0] : content.getBytes(StandardCharsets.UTF_8);
    }

    private static String safeName(String filename) {
        String name = (filename == null ? "" : filename).trim();
        name = name.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_");
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            name = "kaahennaa-file.txt";
        }
        return name;
    }

    private String writeToDownloads(String filename, String content, String mimeType) {
        String name = safeName(filename);
        String type = (mimeType == null || mimeType.isEmpty())
                ? "application/octet-stream" : mimeType;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                cv.put(MediaStore.Downloads.MIME_TYPE, type);
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri uri = getContentResolver()
                        .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) return "❌ Gagal menyimpan file";
                try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                    if (os == null) return "❌ Gagal menyimpan file";
                    os.write(bytesOf(content));
                }
                cv.clear();
                cv.put(MediaStore.Downloads.IS_PENDING, 0);
                getContentResolver().update(uri, cv, null, null);
                return "✅ Tersimpan di Downloads/" + name;
            } else {
                File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                if (dir == null) dir = getFilesDir();
                if (!dir.exists() && !dir.mkdirs()) {
                    return "❌ Gagal membuat folder penyimpanan";
                }
                File file = new File(dir, name);
                try (FileOutputStream fos = new FileOutputStream(file)) {
                    fos.write(bytesOf(content));
                }
                return "✅ Tersimpan di " + file.getAbsolutePath();
            }
        } catch (Exception e) {
            return "❌ Gagal menyimpan: " + e.getMessage();
        }
    }
}
