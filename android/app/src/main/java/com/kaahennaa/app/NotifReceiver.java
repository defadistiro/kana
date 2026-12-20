package com.kaahennaa.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Menerima alarm pengingat (dijadwalkan dari WebView lewat bridge
 * KaaHennaaApp.jadwalkanNotif) lalu menampilkan notifikasi Android.
 * Tetap berjalan meskipun aplikasi sedang ditutup.
 */
public class NotifReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            int id = intent.getIntExtra("id", 1);
            String title = intent.getStringExtra("title");
            String body = intent.getStringExtra("body");
            MainActivity.tampilkanNotif(context, id, title, body);
        } catch (Exception ignored) {
        }
    }
}
