<!-- hermes-version-code: 21 -->

### Fitur baru
- Audit keamanan yang hanya membaca: login SSH, firewall, port terbuka, pembaruan paket, dan akun berhak root.
- Daftar layanan systemd beserta status dan 100 baris log terakhir.
- Beri bintang pada layanan penting untuk mendapat satu peringatan saat berhenti dan satu saat pulih.

### Perbaikan
- Hal yang tidak bisa dibaca ditampilkan sebagai tidak diketahui, bukan dianggap aman.

### Perubahan UI
- Halaman Layanan systemd dan Audit keamanan di Pengaturan.
- Layanan yang berhenti ikut tampil di ringkasan masalah Dasbor.

### New features
- A read-only security audit: SSH login, firewall, open ports, package updates and accounts with root rights.
- A list of systemd services with their state and last 100 log lines.
- Star important services to get one alert when they stop and one when they recover.

### Fixes
- What cannot be read is shown as unknown instead of being treated as safe.

### UI changes
- Systemd services and Security audit pages in Settings.
- Stopped services also appear in the Dashboard problem summary.
