# TikLink Controller 1.3.0

## Perubahan
- Client Android menjalankan foreground service agar terus memeriksa antrean Firebase saat TikTok berada di depan.
- Perintah PENDING dibuka otomatis sebagai tautan TikTok setelah izin dan setup Floating Click siap.
- Satu marker oranye dapat digeser bebas dan posisi disimpan secara lokal per perangkat.
- Mode EDIT membuat marker dapat digeser; mode LOCK membuat overlay pass-through agar satu tap dapat diteruskan ke aplikasi di bawahnya.
- Accessibility Service mendeteksi TikTok dan mengirim satu gesture tap pada posisi tersimpan, dengan deduplikasi per command ID.
- Status klik disimpan pada `clickStatus` dan `clickedAt` di record command.
- Pengguna tetap melakukan tindakan komentar secara manual.
- Versi Client Android dinaikkan ke versionCode 4 / versionName 1.3.0.

## Catatan implementasi
- Penerimaan perintah memakai Firebase Realtime Database REST polling setiap 5 detik melalui foreground service; FCM belum dikonfigurasi dalam project ini.
- Perlu izin Display over other apps dan aktivasi eksplisit Accessibility Service.
- Android/OEM tetap dapat membatasi service, network, atau peluncuran aplikasi di background; tidak ada jaminan 100% pada semua perangkat.
- APK/EXE belum dikompilasi di lingkungan ini. Jalankan workflow GitHub Actions untuk validasi build.


## 1.4.0 — Auto-complete One-Tap Queue
- Menghapus panel Perintah Aktif dan tombol SIAP/SELESAI/AMBIL ANTREAN BERIKUTNYA dari Client Android.
- Setelah Accessibility melaporkan satu tap berhasil, Client otomatis mengubah perintah menjadi DONE; jika gesture gagal, status menjadi FAILED. Keduanya memajukan antrean secara otomatis.
- Admin Android menampilkan jumlah One-Tap berhasil/gagal/menunggu serta notifikasi saat hasil tiap Client diterima.
- Windows Admin menampilkan status One-Tap per Client menggantikan kesiapan manual.
- Pengiriman komentar tetap manual oleh pengguna di TikTok.
