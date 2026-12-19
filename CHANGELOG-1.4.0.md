# TikLink Controller 1.4.0 — Group One-Tap Confirmation

## Perubahan utama
- Floating Click sekarang adalah tombol One-Tap manual: geser di Mode Edit, lalu ketuk satu kali saat Mode One-Tap aktif.
- Tidak ada tap otomatis hanya karena TikTok terbuka.
- Client mengirim laporan `CLICKED`/`FAILED` ke `oneTapReports/{batchId}/{uid}`.
- Admin hanya mengirim satu notifikasi keberhasilan ketika seluruh Client target sudah `CLICKED` atau dikeluarkan karena offline.
- Batch hanya menargetkan Client online saat SEND (heartbeat < 30 detik).
- Client yang kemudian tidak mengirim heartbeat selama 30 detik dikeluarkan dari batch dan tidak otomatis bergabung kembali.
- Antrean dibuka untuk batch berikutnya setelah batch kelompok selesai; tidak ada tombol SELESAI atau AMBIL ANTREAN BERIKUTNYA pada Client.
- Kirim batch baru diblokir selama batch sebelumnya masih `RUNNING`.
- Pengiriman komentar TikTok tetap manual oleh pengguna.

## Catatan
Build perlu diverifikasi kembali melalui GitHub Actions. Pengujian runtime tetap perlu dilakukan pada perangkat Android nyata dan Admin Windows.
