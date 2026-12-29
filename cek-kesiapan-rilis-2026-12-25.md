# Cek Kesiapan Rilis — 2026-12-25 (READ-ONLY)

- Agen: `app` (henna-app)
- Sifat audit: read-only. Tidak ada perubahan kode, `app/version.json`, atau `app/index.html` dalam tugas ini.
- Gate acuan: `AGENTS.md` §4 — build Gradle debug sukses; alur booking, payment, dan cloud sync lolos uji regresi; `version.json` dan `APP_VERSION` di `index.html` naik bersamaan; diff tidak memuat data rahasia. Eksekusi build dilakukan koordinator, bukan agen pekerja.

## 1. Versi saat ini & konsistensi

| Sumber | Nilai | Lokasi |
|---|---|---|
| `app/version.json` → `version` | `1.6.1` | `app/version.json:2` |
| `app/index.html` → `APP_VERSION` | `1.6.1` | `app/index.html:16268` (`var APP_VERSION = '1.6.1';`) |
| `app/README.md` → versi rilis | `1.6.1` | `app/README.md:3` |

**Status: KONSISTEN.** Ketiga sumber sama-sama `1.6.1`. Pemeriksaan `APP_VERSION` lain di `index.html` hanya pemakaian (`typeof APP_VERSION` baris 16022, perbandingan versi baris 16289, label `v` + APP_VERSION baris 16362), bukan definisi kedua.

Catatan rilis berikutnya (dari `app/README.md:45` dan AGENTS.md §4): saat merilis versi baru, naikkan `version` di `version.json` **dan** `APP_VERSION` di `index.html` bersamaan, lalu upload keduanya. Tugas ini tidak menaikkan versi apa pun.

Isi perubahan yang tercatat untuk `1.6.1` (konteks, bukan bukti uji lolos):

- `app/version.json:3` notes: DP/Pelunasan/Cicilan murni dari riwayat pembayaran; nilai booking tanpa riwayat dipisah ke `Belum Tercatat`; status booking kini menghitung riwayat pembayaran.
- `app/README.md:119`: klaim yang sama untuk Ekspor Rekap Keuangan.
- `app/hasil-kerja-app.log:5` (2026-12-23): telaah & perbaikan selisih angka RINGKASAN Ekspor Rekap Keuangan untuk kasus Astonia Wo, versi `1.6.1`.

## 2. Konteks kasus selisih Astonia Wo (untuk regresi, bukan diputuskan di sini)

Sumber konteks: `analitik-iterasi/rekap-keuangan-2026-12.md` (ekspor versi aplikasi `1.6.0`, baris 5; cut-off data 2026-12-22, baris 7) dan `app/hasil-kerja-app.log:5`.

Fakta dari rekap lama (`1.6.0`):

- A1 (`rekap-keuangan-2026-12.md:156`): `Total Penerimaan` RINGKASAN Rp12.153.636 vs jumlah `PEMBAYARAN (RIWAYAT)` Rp4.663.636, selisih Rp7.490.000.
- A2 (`rekap-keuangan-2026-12.md:158-161`): `DP Diterima` Rp1.690.000 vs kolom `DP/Terbayar` Rp7.940.000; `Pelunasan` Rp10.463.636 vs pelunasan riwayat Rp4.263.636; `Cicilan` 0 padahal 5 booking berstatus `DP / Cicilan`.
- A3 (`rekap-keuangan-2026-12.md:163`): Astonia Wo tercatat 3× pelunasan @Rp600.000 tgl 12-20 (= Rp1.800.000; juga baris 105-107), tetapi 2 booking Astonia Wo di tabel booking berstatus `Belum Bayar` dengan terbayar 0 dan sisa Rp600.000 masing-masing (baris 77-78) — total nilai booking Astonia hanya Rp1.200.000 `<` Rp1.800.000 yang tercatat dibayar.

Perbaikan yang diklaim masuk `1.6.1` (lihat §1 di atas) adalah hipotesis perbaikan dari `app/hasil-kerja-app.log:5`; **rekap `1.6.0` di atas tidak bisa dipakai sebagai bukti bahwa `1.6.1` sudah benar** — wajib ekspor ulang Desember 2026 pada `1.6.1` lalu rekonsiliasi A1/A2/A3 (lihat checklist §3B).

## 3. Checklist regresi wajib (booking — payment — cloud sync)

Belum ada bukti eksekusi regresi dalam audit read-only ini. Semua kotak di bawah **belum dicentang** sampai koordinator/pemilik menjalankan dan mencatat hasilnya.

### 3A. Booking

- [ ] Buat booking baru (termasuk nama pengantin/vendor, jenis henna, alamat, catatan) → tampil benar di daftar, kalender, dan jadwal; tanggal “hari ini” memakai waktu lokal, bukan UTC (klaim `app/README.md:120`).
- [ ] Ubah booking yang sudah ada → perubahan tersimpan, tidak menggandakan baris, tidak menimpa booking lain.
- [ ] Hapus booking → tidak tampil lagi di daftar, kalender, jadwal, laporan bulanan, rekap AI, ranking vendor, laporan PDF, trafik tahunan, pengingat vendor, laba proyek, dan cashflow (tombstone `_deleted`; klaim `app/README.md:123`).
- [ ] Nama/field dengan karakter khusus (kutip, `<`, `>`, `&`) tampil aman tanpa merusak tata letak/halaman (escaping `khEsc`/`khJsStr`; klaim `app/README.md:129`) — uji dengan data dummy, jangan pakai data rahasia asli.
- [ ] Status pembayaran booking yang sudah dibayar lewat riwayat **tidak** lagi tampil `Belum Bayar` secara keliru (klaim `app/README.md:119`).

### 3B. Payment / Cek Payment & Ekspor Rekap Keuangan

- [ ] Sub-menu **Cek Payment**: daftar booking DP yang belum lunas benar (terbayar/sisa cocok dengan riwayat `riwayatPembayaran`).
- [ ] Catat DP, cicilan, dan pelunasan dengan tanggal → total terbayar dan sisa berubah benar; ubah tanggal pembayaran; batalkan pembayaran yang salah → saldo kembali benar.
- [ ] Kirim tagihan via WhatsApp dan terbitkan kwitansi PDF per booking + rekap pembayaran PDF → nominal sama dengan riwayat.
- [ ] Ekspor Rekap Keuangan (JSON + CSV) bulan Desember 2026 pada versi `1.6.1`:
  - [ ] `DP Diterima`/`Pelunasan`/`Cicilan` pada RINGKASAN murni dari riwayat pembayaran bulan itu dan bisa direkonsiliasi dengan blok `PEMBAYARAN (RIWAYAT)` (klaim `app/README.md:119`, `app/version.json:3`).
  - [ ] Nilai booking tanpa riwayat pembayaran terpisah ke baris `Belum Tercatat`, tidak dicampur ke DP/Pelunasan.
  - [ ] **Kasus Astonia Wo (A3):** status dan sisa booking Astonia Wo konsisten dengan riwayat 3× Rp600.000 tgl 12-20 — tidak ada lagi kombinasi “sudah dibayar di riwayat” tetapi “`Belum Bayar`/terbayar 0” tanpa penjelasan, dan total terbayar tidak melebihi nilai booking tanpa flag eksplisit.
  - [ ] A1/A2 versi ekspor baru: selisih RINGKASAN vs detail dan vs kolom booking = 0, atau tercantum sebagai selisih eksplisit yang bisa dijelaskan.
  - [ ] File tidak terunduh bila periode kosong; JSON/CSV terbuka tanpa error di spreadsheet.
- [ ] Buka hasil ekspor pada kasus nyata terbayar penuh/DP/cicilan/belum bayar untuk memastikan status di daftar booking cocok dengan riwayat pembayaran.

### 3C. Cloud sync

- [ ] Pengaturan → Cloud Storage → **Test Koneksi** sukses, lalu aktifkan Auto Sync (langkah di `app/README.md:71`). Jangan menulis/mengutip token atau ID folder apa pun dalam laporan uji (§3 AGENTS.md).
- [ ] Push dari perangkat A → pull di perangkat B (atau sesi bersih) → data booking, `riwayatPembayaran`, stok, dan pengeluaran sama persis.
- [ ] Offline: buat/ubah data saat offline (data tersimpan lokal) → kembali online → Auto Sync mengirim perubahan tanpa duplikasi.
- [ ] Dua perangkat mengubah data berurutan/bersamaan → hasil akhir masuk akal, tidak ada data hilang (tombstone `_deleted` + `updatedAt`/LWW; `LockService` untuk push/delete — klaim `app/README.md:76-77,128`).
- [ ] Hash hanya tersimpan setelah push sukses; pull melewati key berawalan `_`; penggabungan item tanpa `id` deterministik di client & GAS (klaim `app/README.md:122`).
- [ ] Hapus item di perangkat A → setelah sync, item tetap tidak tampil di perangkat B dan tidak muncul lagi di laporan (tombstone ikut tersinkron).
- [ ] Setelah pull/restore, variabel in-memory utama terbarui (klaim `csDbSet` memperbarui `stokData`/`pengeluaran`, `app/README.md:124`); reset data menghapus variabel in-memory utama (baris 125).
- [ ] **Bersihkan Data Ganda** (vendor/henna/kuku/kategori dobel): yang terbaru disimpan, sisanya terhapus dan ikut tersinkron (klaim `app/README.md:133`).
- [ ] Invoice/backup/laporan tetap bisa disimpan/dibagikan/dicetak dari APK (`saveFile`/`shareFile`/`cetakPdf`; klaim `app/README.md:84-86`).

## 4. Perintah build yang harus dijalankan KOORDINATOR

Agen pekerja **dilarang** menjalankannya (AGENTS.md §4: eksekusi build dilakukan koordinator). Perintah lokal sesuai `app/README.md:98-106` (Cara B). Folder `app/android/` saat audit ini tidak memuat `gradlew` (pencarian `**/gradlew*` di `app/` kosong; isi folder hanya `app/`, `build.gradle`, `gradle.properties`, `settings.gradle` — folder keystore tidak dibaca/diubah), jadi perintah memakai Gradle terpasang di sistem, bukan wrapper:

```powershell
cd "E:\data AI\kaahennaa\app\android"
gradle assembleDebug --no-daemon
# Hasil yang diharapkan: app\build\outputs\apk\debug\app-debug.apk (relatif terhadap app/android)
```

Prasyarat tercatat di `app/README.md:100`: JDK 17, Android SDK Command-line Tools (`ANDROID_HOME` diatur, `platforms;android-34` dan `build-tools;34.0.0` terpasang), Gradle 8.7. Task `syncWebAssets` menyalin `index.html`, `manifest.json`, `sw.js`, `icons/` ke aset www sebelum build (`app/README.md:108`).

Alternatif tanpa install lokal: GitHub Actions Cara A di `app/README.md:88-96` (push ke `main` atau *Run workflow* manual → unduh artifact `KaaHennaa-debug-apk`).

Gate bukti yang harus dikembalikan koordinator: hasil build sukses/gagal, path APK debug, dan hasil checklist §3. Tanpa itu, status rilis tetap **BELUM SIAP** meskipun versi konsisten.

## 5. Temuan yang butuh keputusan pemilik

1. **Klaim perbaikan `1.6.1` belum terbukti uji.** Rekap keuangan yang tersedia dibuat versi `1.6.0` dengan anomali A1/A2/A3 (§2). Keputusan pemilik perlu: apakah rilis ditahan sampai ekspor ulang Desember 2026 pada `1.6.1` direkonsiliasi dan build debug koordinator lolos, atau `1.6.1` dianggap cukup berdasarkan catatan `app/hasil-kerja-app.log:5`. Rekomendasi agen: tahan klaim “siap rilis” sampai bukti §3B–§4 ada.
2. **Kasus Astonia Wo — pemilik harus memutuskan kebenaran datanya:** pembayaran ketiga Rp600.000 tgl 12-20 termasuk booking A/B yang mana, duplikat catat, atau pembayaran untuk booking di luar daftar Desember? Kode pada `1.6.1` hanya bisa menampilkan/memisahkan `Belum Tercatat` secara konsisten; ia tidak bisa memutuskan maksud pembayaran itu. Jawaban ini menentukan data dummy uji regresi §3B.
3. **Anomali data di rekap lama di luar perubahan `1.6.1`:** A5 nominal Rp48 (`rekap-keuangan-2026-12.md:167`), A6 baris pengeluaran identik ganda (`:169-171`), A7 tagihan bulanan tercatat dua kali (`:173`), A9 kolom Pengantin terisi tanggal/nama dobel (`:177-180`). Apakah ini dibiarkan sebagai data apa adanya, dikoreksi manual pemilik, atau ditambah validasi aplikasi? Di luar cakupan audit read-only ini — tidak diubah.
4. **Periode rekap masih parsial:** cut-off 2026-12-22 (`rekap-keuangan-2026-12.md:7,182`). Pemilik perlu memutuskan apakah angka rilis/keputusan Desember menunggu cut-off akhir bulan atau cukup rekap parsial berlabel jelas.
5. **Kata sandi build:** di `app/android/` tidak ada `gradlew`, sehingga koordinator bergantung pada Gradle sistem yang sesuai README. Konfirmasi pemilik/koordinator bahwa mesin build memang punya JDK 17 + Gradle 8.7 + SDK di atas, atau putuskan memakai GitHub Actions Cara A sebagai jalur resmi.

## 6. Ringkasan status

- Versi: **`1.6.1` — konsisten** di `version.json`, `APP_VERSION` (`index.html:16268`), dan `README.md:3`.
- Perubahan oleh tugas ini: hanya berkas cek ini (`app/cek-kesiapan-rilis-2026-12-25.md`) + 1 baris append di `app/hasil-kerja-app.log`. Kode, `version.json`, dan `index.html` tidak diubah; berkas rahasia tidak dibaca/dikutip.
- **Belum siap dinyatakan rilis** dari audit ini saja: build Gradle debug dan regresi booking/payment/cloud sync belum dieksekusi (§3–§4) dan kasus Astonia Wo masih butuh keputusan pemilik (§5.2).
