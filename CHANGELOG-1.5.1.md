# TikLink Controller 1.5.1

## Perbaikan utama
- Auto One-Tap kini menggunakan event Accessibility TikTok terbaru sebagai fallback apabila `getRootInActiveWindow()` kosong atau mengembalikan package overlay, dengan validasi bahwa tidak ada perpindahan jendela ke aplikasi lain setelah event TikTok.
- Jeda Auto One-Tap adalah sekitar 6 detik setelah TikTok terdeteksi foreground agar ada waktu tambahan untuk membuka halaman LIVE. Ini tetap bukan deteksi universal bahwa stream LIVE telah selesai dimuat.
- Jika Accessibility menolak atau membatalkan gesture, TikLink mencoba sekali lagi lalu mengirim laporan `FAILED` agar Admin menampilkan status kegagalan, bukan membiarkan antrean diam tanpa informasi.
- Client mencoba beberapa kali menyambungkan callback ke Accessibility Service setelah membuka TikTok.
- Tombol Client **OFFLINEKAN PERANGKAT & EXIT** menyimpan `forceOffline=true`, menghentikan polling, dan menyembunyikan titik. Membuka Client lagi mengaktifkan kembali perangkat dan menghapus flag offline.
- Admin Android membaca dan menampilkan daftar Client secara terpisah dari proses pemantauan batch. Kegagalan izin pada `/currentBatch` atau `/oneTapReports` tidak lagi menyembunyikan daftar Client yang berhasil dibaca.
- Kartu perangkat Admin menampilkan status One-Tap dan menyediakan tombol **OFFLINEKAN PERANGKAT** untuk Client yang online.

## Catatan pengaturan
- Pastikan Admin dan Client memakai Firebase project yang sama.
- Aktifkan Anonymous Auth untuk Client dan Email/Password untuk Admin.
- Tambahkan `/admins/{ADMIN_UID} = true` pada Realtime Database.
- Publish `firebase/database.rules.json` versi 1.5.1 sebelum menguji daftar perangkat dan perintah offline.
- One-Tap memerlukan izin Floating Window, Accessibility TikLink aktif, dan posisi titik dikunci. Uji dahulu pada satu perangkat.
- Tap hanya melaporkan bahwa Android menyelesaikan gesture pada koordinat yang dipilih; itu tidak menjamin elemen TikTok yang dimaksud menerima aksi. Pengiriman komentar tetap manual.
