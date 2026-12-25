<p align="center"><img src="docs/images/security-genzxid-logo.webp" width="320" alt="Security GenZxID"></p>

# Security GenZxID

[English](README.md)

Aplikasi Android untuk mengurus server Linux Anda sendiri: terminal SSH, SFTP, Docker, monitoring, dan chat AI. Aplikasi hanya terhubung ke server dan layanan yang Anda atur.

**[Unduh APK bertanda tangan](https://github.com/genzxidproject/Security-GenZxID/releases)** · Android 7.0+ · masih beta

Sudah terpasang? Buka **Pengaturan → Pembaruan aplikasi → Cek pembaruan**. Profil dan pengaturan tetap tersimpan.

## Kegunaan

- **Dasbor.** CPU, RAM, dan disk lewat SSH dengan histori lokal sampai 7 hari untuk semua server yang tersambung, ringkasan masalah aktif, container Docker, serta pemilih server dengan favorit dan grup Produksi/Staging.
- **Terminal.** Sampai lima sesi SSH atau terminal HP, tmux, perintah tersimpan, dan pencarian.
- **Berkas.** Jelajah, unggah, dan unduh lewat SFTP, edit file teks kecil, dan ubah izin.
- **Hermes.** Chat dengan provider AI pilihan Anda atau agen di server sendiri. Perintah selalu menunggu konfirmasi.
- **Audit keamanan dan layanan.** Pemeriksaan SSH, firewall, port, dan pembaruan yang hanya membaca, serta status dan log [layanan systemd](docs/server-inspection.md).
- **Security Guard.** Login SSH gagal berulang, riwayat login, status Fail2Ban dan firewall, dengan peringatan di ponsel. [Layanan VPS](docs/security-guard.md) opsional mengirimnya ke Telegram saat aplikasi ditutup.
- **Pemantauan Nginx dan Docker.** Status layanan, galat server, dan container yang berhenti atau tidak sehat, dibaca lewat SSH, dengan peringatan.
- **Peringatan dan monitoring.** Koneksi terputus, ambang CPU/RAM/disk, layanan berhenti, URL, sertifikat, dan status backup. [Agen server](docs/server-agent.md) opsional memantau saat aplikasi ditutup.

## Keamanan

- Kata sandi, SSH key, dan API key dienkripsi dengan Android Keystore; aplikasi dibuka dengan biometrik atau PIN perangkat.
- Masuk dengan kata sandi atau SSH key. Kunci host disimpan, dan kunci yang berubah ditolak.
- Semua rilis ditandatangani dengan kunci yang sama. SHA-256 sertifikat: `36858fde64db97416e6c4f73cc9d88ed36f82b0aafa70fd2efb0b6bf945f8475`

Menemukan celah keamanan? Lihat [SECURITY.md](SECURITY.md). Pengelolaan data: [PRIVACY.md](PRIVACY.md).

## Dokumentasi

[Panduan pengguna](docs/user-guide.md) · [Monitoring](docs/monitoring.md) · [Agen server](docs/server-agent.md) · [Build dan rilis](docs/release-build.md) · [Laporkan bug](https://github.com/genzxidproject/Security-GenZxID/issues)

## Kredit dan lisensi

Berbasis [Hermes Home](https://github.com/knxxy205/Hermes-Home) karya knxxy205 dan kontributor ([README asli](docs/hermes-home-readme.id.md)). Lisensi [GPL-3.0-only](LICENSE); lihat juga [lisensi pihak ketiga](THIRD_PARTY_NOTICES.md).
