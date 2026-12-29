package com.kaahennaa.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Environment;
import android.os.Message;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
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
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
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
 *   - cetakPdf(filename, html)               -> dialog cetak Android (Save as PDF)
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
    private static final String CHANNEL_ID = "kaahennaa_reminder";
    private static final int REQ_NOTIF_PERM = 1002;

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

        buatChannelNotif();
        mintaIzinNotif();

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
     * Cetak HTML lewat dialog cetak Android ("Save as PDF" tersedia).
     * WebView tersembunyi dipasang agar tata letak halaman terhitung benar.
     */
    private void printHtml(String name, String html) {
        if (contentRoot == null || html == null || html.isEmpty()) return;
        if (printView != null) {
            try { contentRoot.removeView(printView); printView.destroy(); } catch (Exception ignored) {}
            printView = null;
        }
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
            private boolean printed = false;

            @Override
            public void onPageFinished(WebView view, String url) {
                if (printed) return;
                printed = true;
                try {
                    PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
                    final PrintDocumentAdapter inner = view.createPrintDocumentAdapter(name);
                    PrintDocumentAdapter wrapper = new PrintDocumentAdapter() {
                        @Override
                        public void onStart() {
                            try { inner.onStart(); } catch (Exception ignored) {}
                        }

                        @Override
                        public void onLayout(PrintAttributes oldAttributes, PrintAttributes newAttributes,
                                             CancellationSignal cancellationSignal,
                                             LayoutResultCallback callback, Bundle extras) {
                            inner.onLayout(oldAttributes, newAttributes, cancellationSignal, callback, extras);
                        }

                        @Override
                        public void onWrite(PageRange[] pages, ParcelFileDescriptor destination,
                                            CancellationSignal cancellationSignal,
                                            WriteResultCallback callback) {
                            inner.onWrite(pages, destination, cancellationSignal, callback);
                        }

                        @Override
                        public void onFinish() {
                            try { inner.onFinish(); } catch (Exception ignored) {}
                            contentRoot.postDelayed(() -> {
                                try { contentRoot.removeView(pv); pv.destroy(); } catch (Exception ignored) {}
                                if (printView == pv) printView = null;
                            }, 500);
                        }
                    };
                    pm.print(name, wrapper, null);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this,
                            "❌ Gagal mencetak: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            }
        });
        pv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
    }

    // ============================================================
    // NOTIFIKASI & PENGINGAT
    // ============================================================
    private void buatChannelNotif() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Pengingat KaaHennaa", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Pengingat jadwal pemasangan henna dan booking");
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private void mintaIzinNotif() {
        try {
            if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF_PERM);
            }
        } catch (Exception ignored) {}
    }

    /** Tampilkan notifikasi (dipakai juga oleh NotifReceiver saat alarm berbunyi). */
    public static void tampilkanNotif(Context ctx, int id, String title, String body) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "Pengingat KaaHennaa", NotificationManager.IMPORTANCE_HIGH);
                NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.createNotificationChannel(ch);
            }
            if (Build.VERSION.SDK_INT >= 33 &&
                    ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            Intent buka = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
            PendingIntent pi = PendingIntent.getActivity(ctx, id, buka,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            String isi = body == null ? "" : body;
            NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle(title == null ? "KaaHennaa" : title)
                    .setContentText(isi)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(isi))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            NotificationManagerCompat.from(ctx).notify(id, b.build());
        } catch (Exception ignored) {}
    }

    private static int notifIdOf(String id) {
        return Math.abs(String.valueOf(id).hashCode()) % 1000000;
    }

    private void jadwalkanAlarm(String id, String title, String body, long waktu) {
        try {
            int notifId = notifIdOf(id);
            Intent i = new Intent(this, NotifReceiver.class);
            i.putExtra("id", notifId);
            i.putExtra("title", title);
            i.putExtra("body", body);
            PendingIntent pi = PendingIntent.getBroadcast(this, notifId, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, waktu, pi);
            } else if (Build.VERSION.SDK_INT >= 23) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, waktu, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, waktu, pi);
            }
        } catch (Exception ignored) {}
    }

    private void batalkanAlarm(String id) {
        try {
            int notifId = notifIdOf(id);
            Intent i = new Intent(this, NotifReceiver.class);
            PendingIntent pi = PendingIntent.getBroadcast(this, notifId, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(pi);
            pi.cancel();
            NotificationManagerCompat.from(this).cancel(notifId);
        } catch (Exception ignored) {}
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
            runOnUiThread(() -> printHtml(name, content));
        }

        @JavascriptInterface
        public void notifikasi(String title, String body) {
            final int id = (int) (System.currentTimeMillis() % 100000);
            runOnUiThread(() -> tampilkanNotif(MainActivity.this, id, title, body));
        }

        @JavascriptInterface
        public void jadwalkanNotif(String id, String title, String body, long waktuMillis) {
            final String key = id == null ? "" : id;
            runOnUiThread(() -> jadwalkanAlarm(key, title, body, waktuMillis));
        }

        @JavascriptInterface
        public void batalkanNotif(String id) {
            final String key = id == null ? "" : id;
            runOnUiThread(() -> batalkanAlarm(key));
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
