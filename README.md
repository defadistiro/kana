# KaaHennaa — Aplikasi Booking Henna Wedding (PWA + Android)

Versi rilis **1.6.1**. Semua fitur asli `index.html` dipertahankan, ditambah perbaikan bug, keamanan, dan kemasan aplikasi yang bisa di-install di Android, iOS, dan desktop. Backend tetap **Google Apps Script (gratis)**.

---

## 1. Isi Folder

```
app/
├─ index.html            ← aplikasi utama (sudah dipatch, PWA-ready)
├─ manifest.json         ← manifest PWA
├─ sw.js                 ← service worker (offline shell + cache CDN)
├─ icons/                ← ikon PNG 180/192/512 + maskable
├─ gas/
│  └─ Code.gs            ← backend Google Apps Script v4 (aman)
├─ android/              ← project Android WebView (Java + Gradle)
├─ .github/workflows/
│  └─ build-apk.yml      ← GitHub Actions: build APK otomatis
└─ .gitignore
```

File asli di folder induk (`index.html`, `gas.txt`, dll.) **tidak diubah**.

---

## 2. PWA — Online / Install di HP & Desktop

### a. Deploy ke GitHub Pages (gratis, HTTPS)

1. Buat repository GitHub baru (mis. `kaahennaa-app`).
2. Jadikan isi folder `app/` sebagai root repository (file `index.html` harus berada di root repo).
3. Push ke branch `main`.
4. Buka **Settings → Pages** → Source: `Deploy from a branch` → Branch `main` / folder `/ (root)` → Save.
5. Tunggu 1–2 menit, buka URL `https://<username>.github.io/<repo>/`.

> HTTPS wajib agar service worker & fitur install berjalan. GitHub Pages sudah HTTPS otomatis.

### b. Pembaruan aplikasi (update)

- Aplikasi mengecek `version.json` (dari repo GitHub) setiap kali dibuka dan tiap 15 menit.
- Jika ada versi lebih baru, muncul banner **"?? Pembaruan tersedia"**:
  - **PWA/browser** ? tombol **Muat ulang**: service worker mengambil `index.html` terbaru, aplikasi langsung ter-update.
  - **APK** ? tombol **Perbarui**: mengunduh `index.html` terbaru dari GitHub, menyimpannya di dalam aplikasi, lalu memuat ulang seluruh tampilan otomatis (tanpa install ulang, data tetap aman). Bridge `KaaHennaaApp.applyUpdate()` menyimpan file di penyimpanan internal dan menyajikannya menggantikan aset bawaan.
- Saat merilis versi baru: naikkan `version` di `version.json` **dan** `APP_VERSION` di `index.html`, lalu upload keduanya ke repo.

### c. Install

- **Android (Chrome/Edge):** buka URL → menu ⋮ → **Install app / Tambahkan ke layar utama**.
- **iOS (Safari):** buka URL → tombol **Share** → **Add to Home Screen**.
- **Desktop (Chrome/Edge):** ikon install di address bar → **Install KaaHennaa**.
- Tanpa internet setelah kunjungan pertama: aplikasi tetap terbuka (data tersimpan di `localStorage` perangkat; sinkron cloud berjalan saat online kembali).

---

## 3. Setup Backend Google Apps Script v4 (Cloud Sync)

Kode ada di `app/gas/Code.gs` (kode yang sama juga disematkan di panduan dalam aplikasi: menu **Cloud Storage → Panduan**).

1. Buat folder baru di Google Drive → salin **ID folder** dari URL:
   `https://drive.google.com/drive/folders/<FOLDER_ID>`.
2. Buka [script.google.com](https://script.google.com) → **New project** → hapus isi `Code.gs` → tempel seluruh isi `app/gas/Code.gs`.
3. Buka **Project Settings** (ikon gerigi) → **Script Properties** → **Add script property** dua kali:
   - `FOLDER_ID` = ID folder Google Drive Anda.
   - `SHARED_SECRET` = token acak panjang (min. 24 karakter, mis. hasil dari password generator).
4. **Deploy → New deployment → Web app**:
   - Execute as: **Me**
   - Who has access: **Anyone**
   - Deploy → izinkan akses Drive.
5. Salin **Web app URL** (berakhiran `/exec`).
6. Di aplikasi KaaHennaa: **Pengaturan → Cloud Storage** → tempel URL `/exec` dan `SHARED_SECRET` di kolom token → **Test Koneksi** → aktifkan **Auto Sync**.

**Penting (keamanan):**
- Jangan pernah menulis `FOLDER_ID` atau `SHARED_SECRET` di dalam kode `Code.gs` — keduanya hanya di Script Properties.
- `gas.txt` di folder induk proyek berisi `FOLDER_ID` asli dan token lama. **Jangan di-commit ke GitHub publik / jangan dibagikan.** Jika folder/token itu pernah tersebar, buat folder Drive baru dan ganti `SHARED_SECRET`.
- Setiap request `push`/`pull`/`delete` diverifikasi token; push/delete memakai `LockService` sehingga aman saat 2+ HP sinkron bersamaan.
- Data yang dihapus memakai tombstone (`_deleted`) + `updatedAt` (LWW), tidak hilang saat sinkron.

---

## 4. Build APK Android (tanpa Android Studio)

Project Android ada di `app/android/` — WebView wrapper native (Java) yang memuat `index.html`, `manifest.json`, `sw.js`, dan `icons/` langsung dari dalam APK. Bridge JavaScript `window.KaaHennaaApp` menyediakan:
- `saveFile(filename, content, mimeType)` → menyimpan invoice/backup/laporan ke folder **Downloads**.
- `shareFile(filename, content, mimeType)` → membagikan file lewat menu **Share** Android (WhatsApp, email, dll).
- `cetakPdf(filename, html)` → membuka **dialog cetak Android** (pilih *Save as PDF*) untuk invoice/kwitansi/laporan.

### Cara A — GitHub Actions (disarankan, tanpa install apa pun)

1. Jadikan isi folder `app/` sebagai root repository GitHub (pastikan `.github/workflows/build-apk.yml` dan folder `android/` ikut ter-commit; `.gitignore` sudah mengecualikan hasil build).
2. Push ke branch `main` (atau jalankan manual: tab **Actions → Build APK KaaHennaa → Run workflow**).
3. Tunggu workflow selesai (± 3–6 menit).
4. Unduh artifact **KaaHennaa-debug-apk** di halaman workflow → ekstrak `app-debug.apk`.
5. Salin APK ke HP → izinkan **Install unknown apps** untuk File Manager → install.

Workflow memakai JDK 17 + Gradle 8.7 + Android SDK yang disediakan runner GitHub (gratis untuk repo publik).

### Cara B — Build lokal (VS Code terminal, butuh JDK 17 + Android SDK)

Prasyarat: JDK 17, Android SDK Command-line Tools (`ANDROID_HOME` diatur, `platforms;android-34` dan `build-tools;34.0.0` terpasang), Gradle 8.7.

```powershell
cd "E:\data AI\kaahennaa\app\android"
gradle assembleDebug --no-daemon
# Hasil: app\build\outputs\apk\debug\app-debug.apk
```

Task Gradle `syncWebAssets` otomatis menyalin `index.html`, `manifest.json`, `sw.js`, dan `icons/` ke `android/app/src/main/assets/www/` sebelum build.

### iOS

IPA native membutuhkan macOS + Xcode (tidak tersedia di Windows). Untuk iOS gunakan PWA: Safari → **Add to Home Screen** (lihat bagian 2).

---

## 5. Ringkasan Perbaikan pada Versi Ini

**Bug fungsional**
- Ekspor Rekap Keuangan: `DP Diterima`/`Pelunasan`/`Cicilan` kini murni dari riwayat pembayaran bulan itu (bisa direkonsiliasi dengan blok `PEMBAYARAN (RIWAYAT)`), nilai booking tanpa riwayat dipisah ke baris `Belum Tercatat`, dan status booking menghitung riwayat pembayaran sehingga booking yang sudah dibayar tidak lagi tampil `Belum Bayar`.
- Tanggal "hari ini" konsisten memakai waktu lokal (`khToday()`), bukan UTC — memperbaiki jadwal/booking yang meleset sehari di pagi hari WIB.
- Duplikasi `PG_KEY_V`, duplikasi fungsi `kirimPengingatKeVendor` dan `pgGetSettings` dibersihkan; `pgGetSettings` dipastikan tersedia global.
- Sinkron cloud: hash hanya disimpan setelah push sukses, pull melewati key `_`-prefixed, merge item tanpa `id` deterministik di kedua sisi (client & GAS).
- Data terhapus (`_deleted`) tidak lagi ikut tampil di laporan bulanan, rekap AI, ranking vendor, kalender, jadwal, laporan PDF, trafik tahunan, pengingat vendor, laba proyek, dan cashflow.
- `csDbSet` memperbarui variabel global `stokData`/`pengeluaran` setelah pull/restore.
- Reset data menghapus semua variabel in-memory utama.

**Keamanan**
- Backend GAS v4: token `SHARED_SECRET` diverifikasi timing-safe di setiap request, `FOLDER_ID` & `SHARED_SECRET` di Script Properties, `LockService` untuk push/delete, tombstone + LWW dipertahankan.
- Escaping HTML (`khEsc`) dan argumen `onclick` (`khJsStr`) diterapkan menyeluruh pada data pengguna (nama vendor/pengantin, jenis henna, alamat, catatan, rekening, dll.) untuk mencegah XSS.

**Fitur baru**
- **Cek Payment** (sub-menu di tab Daftar Booking): daftar booking DP yang belum lunas, ringkasan terbayar/sisa, catat cicilan & pelunasan dengan tanggal, ubah tanggal pembayaran, batalkan pembayaran yang salah, kirim tagihan via WhatsApp, kwitansi PDF per booking, dan rekap pembayaran PDF. Riwayat disimpan di `riwayatPembayaran` dan ikut sinkron cloud (`all.json`).
- **Bersihkan Data Ganda** (Cloud Storage): menggabungkan vendor/henna/kuku/kategori yang dobel — yang terbaru disimpan, sisanya ditandai terhapus dan ikut sinkron ke cloud.
- **Ekspor Rekap Keuangan** (sub-menu Daftar Booking → Ekspor): pilih bulan/tahun (default bulan berjalan), lalu unduh `kaahennaa-keuangan-YYYY-MM.json` (data lengkap) atau `kaahennaa-keuangan-YYYY-MM.csv` (ringkasan siap dibuka spreadsheet) berisi ringkasan, daftar booking, riwayat pembayaran, dan pengeluaran per kategori. File tidak diunduh bila periode kosong.

**Kemasan**
- PWA: manifest, service worker offline, ikon PNG + maskable, meta iOS/Android/desktop.
- Android native WebView project + workflow build APK.
