# TikLink Controller 1.5.0

## Perbaikan dan fitur
- Mengubah One-Tap dari ketuk manual pada titik menjadi satu gesture otomatis setelah TikTok terdeteksi foreground dan jeda sekitar 3,5 detik.
- Floating Click tetap satu titik; titik dapat digeser dalam Edit Mode. Setelah dikunci, overlay tidak mengambil sentuhan sehingga tap Accessibility diteruskan ke layar TikTok.
- Menambahkan status online eksplisit (`online`, `status`, `forceOffline`) ke profil Client.
- Menambahkan tombol Client **OFFLINEKAN PERANGKAT & EXIT** untuk menandai offline, menghentikan foreground service, menghapus perintah tap tertunda, dan menyembunyikan overlay.
- Ketika Client dibuka lagi, profil diaktifkan kembali dan overlay ditampilkan kembali.
- Menambahkan tombol Admin Android **OFFLINEKAN PERANGKAT** per Client.
- Menambahkan tombol Admin Windows **OFFLINEKAN DIPILIH**.
- CommandPollingService memantau `forceOffline`; bila Admin mengirim permintaan offline, Client berhenti polling dan menyembunyikan Floating Click.
- Admin Android sekarang menampilkan daftar Client sebagai kartu dan memperlihatkan error pembacaan Firebase secara eksplisit.
- Admin Android dan Client Android dinaikkan ke versionCode 7 / versionName 1.5.0.
- Firebase Rules mengizinkan Admin memperbarui flag offline pada profil Client, sementara Client hanya dapat memperbarui profil UID-nya sendiri.

## Catatan
- Auto One-Tap menunggu sekitar 3,5 detik setelah TikTok terdeteksi foreground. Accessibility tidak memiliki sinyal universal bahwa halaman LIVE sudah selesai memuat, jadi posisi dan waktu tap wajib diuji pada perangkat target.
- TikLink tidak mengirim komentar. Penulisan dan pengiriman komentar dilakukan manual oleh operator.
- Firebase Rules 1.5.0 harus dipublikasikan di Firebase Console sebelum memakai tombol offline dari Admin.


## Perbaikan setelah pengujian perangkat
- Auto One-Tap menunggu sekitar 6 detik setelah TikTok terdeteksi, lalu memakai sinyal jendela Accessibility terbaru sebagai fallback saat `getRootInActiveWindow()` tidak mengembalikan package TikTok.
- Penanganan tap gagal kini mengirim laporan `FAILED` ke Admin alih-alih diam-diam membatalkan antrean. Gesture hanya dicoba ulang sekali jika Android menolak/membatalkan gesture.
- Client mencoba menyambungkan ulang callback ke Accessibility Service setelah membuka TikTok.
- Tombol Exit menyimpan `forceOffline=true` agar heartbeat yang sedang berjalan tidak menghidupkan perangkat lagi; membuka aplikasi Client berikutnya menghapus flag tersebut.
- Admin memisahkan pembacaan daftar Client dari pemrosesan batch sehingga masalah akses `/currentBatch` tidak menyembunyikan daftar perangkat yang sudah bisa dibaca.
