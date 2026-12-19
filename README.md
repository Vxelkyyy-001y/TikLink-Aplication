# TikLink Controller 1.5.1 — Auto One-Tap + Device Offline Controls

Paket ini berisi Admin Android, Admin Windows, dan Client Android yang memakai proyek Firebase TikLink yang sama.

## Perubahan 1.5.1
- Auto One-Tap: setelah perintah membuka TikTok, Accessibility Service menunggu sekitar 6 detik sejak TikTok terdeteksi di foreground, lalu menjalankan satu tap otomatis (maksimal dua percobaan jika Android membatalkan gesture). Fallback memakai event jendela TikTok terbaru ketika `getRootInActiveWindow()` kosong/tidak melaporkan package TikTok pada titik yang sudah dikunci.
- Titik oranye tetap dapat digeser dalam Mode Edit. Saat posisi dikunci, titik menjadi non-touchable agar tap diteruskan ke aplikasi di bawahnya.
- Client mempunyai tombol **OFFLINEKAN PERANGKAT & EXIT**. Tombol ini menyimpan status offline, menghentikan background service, dan menyembunyikan Floating Click. Membuka aplikasi lagi mengaktifkan perangkat dan menampilkan titik lagi.
- Admin Android menampilkan setiap Client yang terdaftar (online maupun offline) sebagai kartu, memisahkan kegagalan membaca daftar Client dari kegagalan membaca batch, menampilkan status One-Tap, dan mempunyai tombol **OFFLINEKAN PERANGKAT** pada setiap Client.
- Admin Windows mempunyai tombol **OFFLINEKAN DIPILIH** untuk perangkat yang dipilih pada tabel.
- Client memeriksa flag `forceOffline` dari Admin; ketika flag aktif, Client mengubah status menjadi offline, menghentikan layanan perintah, dan menyembunyikan titik.
- Pesan error daftar perangkat kini ditampilkan secara jelas jika Firebase menolak pembacaan data.

## Cara kerja batch
1. Admin memilih link TikTok LIVE dan menekan **SEND ALL**.
2. Semua Client yang online (heartbeat kurang dari 30 detik, `online=true`, dan bukan `forceOffline`) menerima perintah.
3. Client membuka link TikTok. Ketika TikTok tetap menjadi aplikasi foreground, Accessibility menunggu sekitar 6 detik lalu mencoba satu tap pada koordinat titik oranye.
4. Client mengirim laporan `CLICKED` atau `FAILED` ke `oneTapReports/{batchId}/{uid}`.
5. Admin menyelesaikan batch setelah setiap target berstatus `CLICKED` atau dikeluarkan karena offline. Admin mengirim satu notifikasi agregat jika minimal satu Client berhasil; jika semua target dikeluarkan, status menjadi `NO_ACTIVE_CLIENTS`.
6. Pengiriman komentar tetap manual oleh operator di TikTok. TikLink tidak mengirim komentar otomatis.

## Penting tentang Auto One-Tap
Android Accessibility dapat mendeteksi bahwa aplikasi TikTok berada di foreground, tetapi tidak menyediakan sinyal universal yang menjamin stream LIVE sudah selesai dimuat. Karena itu TikLink memakai jeda sekitar 6 detik setelah TikTok terdeteksi. Uji dulu dengan satu Client dan pastikan posisi titik oranye tepat pada kontrol yang dituju. Koneksi lambat, dialog login, halaman pembuka, atau prompt TikTok dapat menyebabkan tap jatuh pada elemen yang berbeda. Pengguna dapat mengubah posisi titik dan mengirim ulang perintah.

Auto One-Tap memerlukan:
- Izin **Display over other apps / Floating Window**.
- Accessibility **TikLink One-Tap Floating Click** aktif.
- Posisi titik sudah diatur dan dikunci.
- TikTok terpasang dan dapat membuka tautan LIVE.

## Status perangkat dan Offline
- Client mengirim heartbeat setiap 15 detik.
- Jika tidak ada heartbeat selama 30 detik, Admin menandai Client offline dan mengeluarkannya dari batch berjalan.
- Client: tekan **OFFLINEKAN PERANGKAT & EXIT** untuk berhenti menerima perintah dan menyembunyikan titik. Buka TikLink Client lagi untuk aktif kembali.
- Admin Android: tekan **OFFLINEKAN PERANGKAT** pada kartu Client.
- Admin Windows: pilih satu baris perangkat, lalu tekan **OFFLINEKAN DIPILIH**.
- Jika Admin mematikan Client dari jauh, foreground service Client memeriksa flag `forceOffline` maksimal pada polling berikutnya (interval sekitar 5 detik), lalu menyembunyikan titik dan berhenti.

## Persiapan Firebase — wajib
1. Pastikan Admin dan semua Client memakai isi `firebase.properties` dengan `apiKey` dan `databaseUrl` dari Firebase project yang sama.
2. Firebase Console → Authentication → Sign-in method: aktifkan **Email/Password** dan **Anonymous**.
3. Pastikan UID akun Admin memiliki nilai boolean `true` pada Realtime Database di `/admins/{ADMIN_UID}`.
4. Buka Realtime Database → Rules, salin isi `firebase/database.rules.json` versi 1.5.1, lalu klik **Publish**. Rules ini mengizinkan Admin membaca daftar Client dan mengirim permintaan offline ke Client tertentu; Client tetap hanya dapat mengubah profil miliknya sendiri.
5. Setelah Client berhasil mendaftar, cek Realtime Database → Data → `/clients/{CLIENT_UID}`. Jika data ada tetapi tidak muncul di Admin, periksa bahwa Admin login dengan UID yang ada di `/admins`, kedua aplikasi memakai `databaseUrl` yang sama, dan rules 1.5.1 sudah dipublikasikan.

## Build GitHub Actions
1. Upload isi ZIP ke root repository, termasuk `.github/workflows/build.yml`.
2. Jalankan workflow **Build TikLink Controller**.
3. Unduh artifact `TikLink-Android-APKs` (Admin APK + Client APK) dan `TikLink-Windows-Admin` (EXE + `config.ini`).

## Setup Client Android
1. Install `TikLink-Client-Android.apk` dan daftarkan perangkat.
2. Beri izin Floating Window dan aktifkan Accessibility **TikLink One-Tap Floating Click**.
3. Buka TikLink Client, geser titik oranye ke koordinat kontrol yang diinginkan, lalu tekan **KUNCI POSISI AUTO ONE-TAP**.
4. Saat perintah Admin membuka TikTok, tunggu Auto One-Tap berjalan. Tidak perlu mengetuk titik secara manual.
5. Tekan **BUKA MODE EDIT** untuk menggeser titik lagi.
6. Tekan **OFFLINEKAN PERANGKAT & EXIT** untuk menyembunyikan titik dan menghentikan layanan. Buka aplikasi Client lagi untuk mengaktifkan.

## Setup Admin
- Admin Android: install APK, login menggunakan akun Email/Password yang UID-nya bernilai `true` pada `/admins`.
- Admin Windows: ekstrak EXE dan `config.ini` ke folder yang sama, lalu login.
- Biarkan satu aplikasi Admin (Android atau Windows) tetap berjalan selama batch berlangsung. Hindari menjalankan dua Admin bersamaan agar notifikasi lokal tidak ganda.

## Batasan Android
- Android/OEM dapat menghentikan layanan ketika aplikasi di-force-stop, baterai dibatasi ekstrem, jaringan putus, atau perangkat masuk kondisi hemat daya.
- Android dapat membatasi peluncuran TikTok dari background. Izin overlay bukan jaminan bahwa semua versi/OEM akan mengizinkannya.
- Auto One-Tap bersifat eksperimental dan bergantung pada Accessibility. Karena deteksi hanya memastikan TikTok foreground, waktu loading LIVE perlu diuji pada perangkat target.
- Fitur ini ditujukan untuk interaksi UI yang dikonfigurasi pemilik perangkat. Pengiriman komentar tetap dilakukan manual.

## Struktur repository
```text
.github/workflows/build.yml
admin-android/
client-android/
core/
firebase/database.rules.json
windows-admin/
build.gradle
settings.gradle
```
