> Archived README of **Hermes Home 1.5**, the project Security GenZxID is based on. Its download links lead to that project, not to Security GenZxID: see the [current README](../README.md).

<p align="center">
  <a href="https://knxxy205.github.io/hermes-home-website/"><img src="../image/v1.5/cover.png" width="100%" alt="Hermes Home untuk Android bersama Kedip, Terminal, Folder, dan Hermes" /></a>
</p>

<p align="center"><a href="hermes-home-readme.md">English</a> · <strong>Bahasa Indonesia</strong></p>

<p align="center">
  <strong>Halo, aku Kedip!</strong><br />
  Cek kondisi server dari HP, pindahkan berkas lewat SFTP, lalu buka terminal SSH saat ada yang perlu dibereskan.
</p>

<p align="center">
  <a href="https://github.com/knxxy205/Hermes-Home/releases/download/v1.5.0-beta.4/Hermes-Home-v1.5.0-beta.4.apk"><img src="../image/v1.4/download.png" width="188" alt="Unduh APK beta" /></a><br />
  <sub><a href="https://github.com/knxxy205/Hermes-Home/releases/tag/v1.5.0-beta.4">v1.5.0-beta.4 · Catatan rilis dan SHA-256</a>　·　Android 7.0+　·　<a href="../LICENSE">GPL-3.0-only</a></sub>
</p>

<p align="center">
  <a href="https://knxxy205.github.io/hermes-home-website/#demo"><strong>Coba demo</strong></a>　·　<a href="#mulai-pakai">Mulai pakai</a>　·　<a href="#pembaruan-aplikasi">Cara update</a>　·　<a href="user-guide.md">Panduan lengkap</a>　·　<a href="../CHANGELOG.md">Changelog</a>　·　<a href="https://github.com/knxxy205/Hermes-Home/issues">Laporkan bug</a>
</p>

<p align="center"><sub>Sudah pakai beta GitHub sebelumnya? Buka <strong>Setelan → Pembaruan aplikasi → Cek pembaruan</strong>.</sub></p>

## Yang baru di 1.5

Pilih satu dari **sembilan maskot** untuk tiap profil server. Di Berkas, kamu bisa membedakan **17 jenis file dan folder** lewat ilustrasinya. Di Hermes Chat, ganti provider langsung dari pemilih model. Saat kamu membuka riwayat, ketuk **Obrolan baru** untuk kembali ke draf yang belum terkirim selama aplikasi masih terbuka.

<p align="center">
  <img src="../image/v1.5/home.png" width="30%" alt="Beranda dengan statistik server dan jumlah container Docker" />
  &nbsp;
  <img src="../image/v1.5/terminal.png" width="30%" alt="Terminal dengan daftar perintah tersimpan" />
  &nbsp;
  <img src="../image/v1.5/files.png" width="28.7%" alt="Daftar folder dan file server lewat SFTP" />
</p>

| Menu | Yang bisa kamu lakukan |
| :--- | :--- |
| <img src="../image/v1.5/server.svg" width="32" alt="" /> **Beranda** | Cek CPU, RAM, disk, uptime, dan container Docker yang berhenti. Buka layanan web favorit tanpa memasang agen pemantauan di server. |
| <img src="../image/v1.5/shell.svg" width="32" alt="" /> **Terminal** | Buka hingga lima sesi SSH dan terminal HP sekaligus. Cari teks, salin bagian tertentu, simpan perintah, dan tinjau tempelan beberapa baris sebelum dikirim. |
| <img src="../image/v1.5/folder.svg" width="32" alt="" /> **Berkas** | Cari file di subfolder, unduh file, unggah beberapa file di latar belakang, dan ulangi transfer yang gagal. |
| <img src="../image/v1.5/hermes.svg" width="32" alt="" /> **Hermes** | Kirim foto atau Markdown, balas pesan lama, dan salin kode. Pindah mode tanpa kehilangan draf. |
| <img src="../image/v1.5/gift.svg" width="32" alt="" /> **Setelan** | Ganti profil server, buat cadangan terenkripsi, pilih bahasa dan tema, lalu aktifkan notifikasi pembaruan. |

<details>
<summary><strong>Lihat koneksi baru, percakapan, dan setelan</strong></summary>

<p align="center">
  <img src="../image/v1.4/connect.png" width="30%" alt="Pilihan koneksi SSH dan Terminal HP" />
  &nbsp;
  <img src="../image/v1.5/chat.png" width="28.7%" alt="Halaman awal Hermes Chat dengan saran pertanyaan" />
  &nbsp;
  <img src="../image/v1.5/settings.png" width="30%" alt="Profil server dan pengaturan pembaruan aplikasi" />
</p>

</details>

<sub>Tampilan aplikasi memakai data contoh. Gambar dialog koneksi berasal dari versi 1.4.</sub>

## Mulai pakai

Pasang APK resmi dari [rilis terbaru](https://github.com/knxxy205/Hermes-Home/releases/tag/v1.5.0-beta.4), lalu buka kunci aplikasi. Kamu bisa mulai dari salah satu cara ini.

### Coba tanpa server

Buka **Terminal** dan pilih **Terminal HP**. Kalau sudah ada sesi yang terbuka, ketuk **+** dulu. Ketik `pwd` untuk melihat direktori kerja. Terminal ini menjalankan `/system/bin/sh` milik Android, tanpa root dan tanpa paket Termux. Shell punya izin yang sama dengan aplikasi, jadi jalankan hanya perintah yang kamu pahami.

### Hubungkan homeserver

1. Pastikan HP bisa menjangkau server lewat LAN atau VPN yang sudah dikonfigurasi, misalnya Tailscale.
2. Buka **Setelan → Profil server → Koneksi SSH**. Masukkan host, port, nama pengguna, dan kata sandi, lalu simpan.
3. Hubungkan dari **Terminal**. Cocokkan sidik jari kunci host dengan sumber tepercaya sebelum menyetujuinya.
4. Buka **Beranda** untuk melihat statistik Linux atau **Berkas** untuk mengakses file. SFTP harus aktif di server. Daftar Docker mengikuti izin akun SSH kamu.

### Pilih AI dan mode chat

Di **Setelan → Profil server → Provider & model**, pilih ChatGPT (masuk dengan akun), Gemini, Claude, OpenRouter, 9router, atau endpoint lain yang kompatibel dengan OpenAI. Gunakan akun atau server milikmu sendiri. Chat tidak memerlukan koneksi SSH.

- **⋮ → Server & Web** untuk administrasi server, Docker, jaringan, dan pembuatan website. Ini mode bawaan.
- **⋮ → Bebas** untuk topik umum. Pilihan ini mengubah instruksi model, bukan menghapus riwayat. Kepatuhan pada batas topik bergantung pada model.

Contoh: buka `compose.yaml` di **Berkas**, pilih **Tanya Hermes**, lalu periksa draf dan tujuan pengiriman. Hapus informasi sensitif sebelum bertanya, *“Container mana yang memakai volume ini?”* File baru dikirim saat kamu menekan **Kirim**.

Tombol **+** di chat menerima foto hingga **25 MB** per gambar atau file teks UTF-8 hingga **512 KB**, termasuk `.md` dan `.txt`. Gunakan model yang mendukung gambar untuk foto. Perintah dari chat perlu konfirmasi sebelum dijalankan di server. Untuk Terminal HP, perintah masuk ke editor agar bisa diperiksa dulu.

## Yang baru di v1.5.0-beta.4

- **Masuk dengan akun ChatGPT.** Login lewat browser tanpa menempel API key. App menangkap redirect di HP, atau kamu bisa menempel URL callback. Model Codex seperti gpt-6-luna dan gpt-6-sol bisa dipakai untuk chat.
- **Tes model.** Kirim satu pesan pendek ke model, bandingkan waktu respons antar provider, tes semua model yang tampil setelah satu konfirmasi, lalu ketuk **Pakai model ini** pada yang lolos. Setiap tes memakai kuota provider.
- **Kontrol Docker.** Buka container dari Beranda untuk melihat detail dan lognya, lalu mulai, hentikan, atau ulang setelah mengonfirmasi perintah persisnya.
- **Beberapa server kustom dan 9Router.** Simpan server kompatibel OpenAI dengan nama sendiri, dan pakai 9Router sebagai provider tersendiri.
- Logo provider asli di pilihan, ikon yang lebih konsisten, dan APK yang lebih kecil.

<p align="center">
  <img src="../image/v1.5/preview-chatgpt-sign-in.png" width="30%" alt="Setelan provider dan model dengan kartu akun ChatGPT · Codex dan tombol Login dengan ChatGPT" />
  &nbsp;
  <img src="../image/v1.5/preview-docker.png" width="30%" alt="Panel Docker di Beranda dengan pencarian, filter status, dan container contoh" />
</p>

<sub>Diambil dari tampilan aplikasi Android dengan data contoh.</sub>

## Yang baru di v1.5.0-beta.3

- **Question Tool di Hermes Agent** memakai kartu interaktif seperti mode Provider, dengan tombol pilihan dan kolom jawaban sendiri.
- Aktifkan putus SSH sekali ketuk di Setelan untuk menutup sesi remote Terminal dan menghentikan reconnect langsung dari notifikasi saat HP tidak terkunci.
- Balasan Agent di latar belakang membersihkan notifikasi menunggu. Setelan → Pembaruan menampilkan catatan versi terpasang meski belum ada APK baru.

## Yang baru di v1.5.0-beta.2

APK di atas bisa dipasang di atas beta GitHub sebelumnya tanpa menghapus data. Aplikasi **Preview** tetap terpasang terpisah.

- **Chat di latar belakang.** Pindah aplikasi saat koneksi masih aktif dan dapatkan notifikasi saat balasan siap. Untuk agent lewat SSH, aktifkan **Tetap terhubung** di setelan Terminal.
- **Kontrol AI langsung dari chat.** Ganti provider dan model, atur penalaran, antrekan pesan lanjutan, dan cek token serta biaya yang dilaporkan di **Setelan → Pemakaian AI**.
- **Hermes Agent dan OpenClaw.** Hubungkan agent yang berjalan di server sendiri. Di Hermes Agent, pilih folder kerja untuk tiap obrolan.
- **Cek server dan analisis hasil perintah.** Di mode Supervised, tinjau cek sistem atau Docker sebelum mengizinkan. Minta provider menganalisis hasil perintah langsung dari chat.
- **Terminal dan SFTP.** Buka sesi tmux tersimpan, pantau transfer, dan pilih **Timpa**, **Simpan keduanya**, atau **Batal** saat nama file unggahan sudah ada.
- **Catatan pembaruan.** Popup update muncul sekali per versi. Buka **Setelan → Pembaruan aplikasi** untuk melihat daftar lengkap perubahan saat rilis menyertakan catatan.

<details>
<summary><strong>Screenshot baru · Pembaruan, pemakaian AI, dan tmux</strong></summary>

<p align="center">
  <img src="../image/v1.5/preview-update-popup.png" width="23%" alt="Popup pembaruan dengan satu poin utama dan tombol Nanti serta Lihat pembaruan" />
  &nbsp;
  <img src="../image/v1.5/preview-update-details.png" width="23%" alt="Halaman Pembaruan aplikasi dengan catatan lengkap untuk beta contoh" />
  &nbsp;
  <img src="../image/v1.5/preview-ai-usage.png" width="23%" alt="Pemakaian AI dalam tema gelap dengan data token contoh dari Hermes Agent dan OpenClaw" />
  &nbsp;
  <img src="../image/v1.5/preview-tmux.png" width="23%" alt="Pilihan koneksi terminal untuk SSH biasa, sesi tmux baru, dan sesi tersimpan" />
</p>

<sub>Diambil dari tampilan aplikasi Android dengan data contoh.</sub>

</details>

1. Di chat kosong, ketuk **Sambungkan Hermes Agent**. Dari obrolan yang sudah berjalan, buka **nama koneksi di header → Kelola agent SSH**. Pilih **Atur profil SSH** jika belum ada server atau **Ganti** untuk memilih profil lain. Saat kembali ke Hermes, panel koneksi terbuka lagi.
2. Ketuk **Cek koneksi** dan verifikasi sidik jari SSH saat pertama terhubung. Hermes memakai port API 8642 secara bawaan. Jika berbeda, ketuk **Port API** dan isi port yang dipakai layanan di server. Dashboard web punya port sendiri. Jika diminta, masukkan `API_SERVER_KEY` milik Hermes. Buka **Cara menghubungkan agent** jika API belum aktif. Untuk memakai OpenClaw, pilih kartunya dan pastikan Chat Completions aktif di gateway (port bawaan 18789).
3. Ketuk **Hubungkan**. Hermes menampilkan teks begitu server mulai mengirimkannya. Selama tab Hermes terbuka, pesan lanjutan bisa memakai koneksi SSH yang sama hingga 60 detik setelah balasan terakhir. Jawaban mengisi gelembung yang sama dari awal hingga selesai. Ketuk ringkasan proses untuk membuka detail. Di bawah balasan, pilih **Salin**, **Bagikan**, atau **Balas**. Waktu tampil jika diaktifkan di Setelan. Agent dapat menjalankan alat sesuai izin di server. Untuk kembali, ketuk nama koneksi di atas chat lalu pilih **Provider**. Buka **Port API** lalu pilih **Lupakan akses** untuk menghapus kredensial agent di HP.
4. Ketik `/` untuk melihat saran. Skill Hermes disertakan sebagai permintaan teks dan bergantung pada kemampuan agent. Kartu pertanyaan muncul untuk balasan terstruktur yang kompatibel. Jawaban dikirim sebagai teks.
5. Pilih beberapa foto atau dokumen sekaligus, maksimal empat lampiran. Ketuk × di gambar untuk melepas satu foto. File teks UTF-8 dibatasi 512 KB per file dan 1 MB total. Foto dibatasi 25 MB per sumber dan 8 MB total setelah enkode.
6. Di Hermes Agent, ketuk nama model di kotak pesan atau ketik `/model`. Pilih model dari provider yang tersedia di server. Pilihan berlaku untuk pesan berikutnya, tidak mengubah konfigurasi server dan tidak mengirim draf. Versi lama mungkin hanya menawarkan alias. Pilih **Ikuti server** untuk kembali ke bawaan.
7. Untuk PDF, ZIP, audio, video, atau file lain dengan agent server, pilih **+ → File apa saja** (total 50 MB). Setelah dikonfirmasi, file asli termasuk metadata disimpan di direktori awal SFTP dalam folder `Hermes-Chat-…`. Agent mendapat lokasi file. Kemampuan membaca tergantung izin, alat, dan akses ke sistem file yang sama. Hapus salinan lewat Berkas jika sudah selesai. Untuk gambar tanpa metadata lokasi gunakan **Foto**.

**Progres Hermes Agent.** Saat kamu mengirim teks, aplikasi memeriksa kemampuan API lewat SSH. Jika server mendukung Runs, aplikasi mengirim tugas sekali dan menyimpan ID tugas di chat terenkripsi. Buka detail aktivitas untuk melihat hingga 32 langkah terakhir yang dilaporkan selama tersambung. Setelah gangguan, aplikasi mencoba membaca hasil tugas yang sama. Pilih **Ambil hasil** untuk memeriksa lagi selama server masih menyimpannya. Foto dan server lama memakai jalur Chat Completions yang tidak menyediakan pemulihan ini.

**Penalaran dan izin.** Ketuk nama model untuk mengubah penalaran. Hermes Agent dan Provider menyimpan pilihan masing-masing. Di Hermes Agent, **Default** mengikuti server. Model tertentu bisa menolak atau mengabaikan **Extra High** dan **Max**. Di **Izin tindakan**, **Tinjau** membuka permintaan izin untuk diperiksa. **Tolak otomatis** menolak permintaan izin terstruktur untuk tugas Hermes baru yang kompatibel. Izin yang sudah diberikan di server tetap berlaku.

**Pemeriksaan Provider (Preview).** Verifikasi kunci SSH di Terminal, lalu minta model yang mendukung alat untuk mengecek kondisi server atau menghitung kontainer Docker. Buka **nama model → Izin tindakan**. **Supervised** adalah pilihan awal: periksa tujuan dan angka yang akan dibagikan, lalu pilih **Izinkan sekali** atau **Tolak**. **Auto Read** hanya berlaku sementara di chat dan tujuan yang sama. **Chat Only** menonaktifkan alat dan tombol jalankan. Model tidak bisa memilih perintah shell sendiri.

**Analisis hasil perintah (Preview).** Di chat Provider, pilih **Jalankan di server** lalu periksa perintah dan tujuannya. Centang **Langsung analisis dengan AI** dan pilih **Jalankan & analisis** supaya AI langsung menanggapi hasilnya. Biarkan tidak dicentang untuk hasil lokal. Jangan bagikan keluaran yang sensitif. Jika koneksi bermasalah sebelum pesan terkirim, aplikasi mencoba menyambung otomatis. Jika hasil sudah tersedia tetapi balasan terputus, **Analisis hasil** memakai hasil yang tersimpan tanpa menjalankan ulang SSH. Permintaan AI baru bisa dikenai biaya.

**Kendali tugas.** Gunakan **Berhenti menunggu** untuk melepas pemantauan di HP. Untuk meminta server berhenti, gunakan **Hentikan tugas** atau `/stop` lalu konfirmasi. Jika ada permintaan izin yang didukung, tinjau perintah lalu pilih **Izinkan sekali** atau **Tolak**. `/approve` juga membuka tinjauan. `/deny` menolak permintaan aktif. Progres dan teks balasan tidak pernah memberikan izin. Kalau detail tidak lengkap, periksa di server.

**Konteks dan tujuan chat.** `/compress` (alias `/compres`) menyiapkan cuplikan lokal dari konteks teks yang akan dikirim ke Hermes Agent. Periksa jumlah karakter dan isi ringkasan sebelum memakainya. Riwayat asli tetap tersimpan. Perintah ini tidak mengubah sesi Telegram atau konfigurasi server. Gunakan `/skills` untuk melihat skill, `/resume` untuk membuka riwayat lokal, `/new` untuk chat baru, dan `/usage` untuk laporan pemakaian. Ketuk nama koneksi di atas chat untuk memilih **Hermes Agent** atau **Provider**. Masing-masing membuka obrolan terakhir dan riwayatnya sendiri. Draf, lampiran, dan folder kerja tidak ikut berpindah. Semua provider langsung berbagi satu riwayat. Gunakan `/model` untuk mengganti model.

**Lampiran Provider.** Ketuk **+ → File** untuk memilih Markdown, CSV, JSON, kode atau teks UTF-8. Untuk OpenAI, Claude, OpenRouter dan endpoint kustom yang kompatibel, kamu juga bisa melampirkan PDF asli hingga 2 MB per file. Pilih model yang mendukung PDF. Foto dan PDF dibatasi 8 MB total setelah pengodean. PDF beserta metadata dikirim hanya untuk permintaan itu, bukan ke SFTP.

**Sesi tmux.** Aktifkan **Pakai tmux** di setelan Terminal lalu pilih host. Pilih **SSH biasa**, **Sesi tmux baru**, atau sesi tersimpan meski sudah ada tab aktif. Tarik layar ke bawah atau buka **Riwayat tmux** untuk melihat isi panel aktif dan hingga 1.000 baris sebelumnya. Ketuk **Ke terminal** untuk kembali ke tampilan langsung. Jika tmux belum tersedia, ikuti petunjuk pemasangan manual di server atau pilih **SSH biasa**. Menutup tab hanya melepas koneksi. Mematikan mode tmux berlaku untuk koneksi baru.

Di menu host **⋯ → Kelola tmux**, ketuk ikon tempat sampah lalu konfirmasi **Akhiri sesi** untuk menutup seluruh jendela sesi tersebut di server. Pekerjaan yang belum disimpan bisa hilang. Kalau hasilnya belum pasti, catatan tetap muncul. **Hapus catatan di HP** hanya menghapus pintasan lokal.

**Pilih model.** Ketuk nama model di chat. Gunakan ikon di kiri untuk memilih provider, lalu cari model dan ketuk namanya untuk memakai model itu. Bintang menyimpan favorit di HP tanpa mengganti model. Di Hermes Agent, pilih **Ikuti server** untuk kembali ke model bawaan.

**Antrean chat.** Saat agent bekerja, ketik lalu ketuk panah untuk mengantrekan hingga lima pesan. Kamu bisa mengedit atau mengeluarkan masing-masing pesan. Pesan dikirim satu per satu setelah jawaban sebelumnya selesai. Antrean dijeda kalau tugas gagal, dihentikan, atau perlu jawaban. Pesan yang belum dikirim hanya ada di memori aplikasi. Tombol kotak menghentikan penantian di HP. Untuk tugas Hermes yang mendukungnya, kamu juga bisa memilih **Hentikan di server**. OpenClaw bisa tetap bekerja setelah kamu berhenti menunggu.

**Transfer berkas.** Periksa tujuan dan file sebelum mengunggah. Jika unggahan ke agent gagal, coba lagi di dialog yang sama untuk melanjutkan dari file yang belum selesai. Ketuk file untuk meninjau unduhan tanpa memuat isinya. Setelah tersimpan, **Buka folder** menawarkan pengelola berkas yang bisa membuka folder di HP dan **Buka dengan** menampilkan pilihan aplikasi. Buka otomatis hanya tersedia untuk satu file yang didukung selama Berkas tetap aktif dan HP terbuka. Notifikasi progres unduhan punya tombol batal. Unduhan tidak dilanjutkan jika Android menghentikan proses aplikasi.

**Folder kerja per obrolan.** Di Hermes Agent ketuk **Pilih folder kerja** di atas kotak pesan, atau buka **Berkas → ⋮ → Jadikan folder kerja**. Telusuri folder lewat SSH atau ketik lokasi lengkap dan tekan panah. Periksa lokasinya lalu ketuk **Pakai folder ini**. Ketuk lokasi di chat untuk mengganti atau melepasnya. Saat pesan dikirim, agent menerima lokasi sebagai acuan untuk alatnya. Memilih folder tidak mengunggah proyek, mengubah direktori awal terminal, atau membatasi akses agent. Folder harus bisa diakses dari lingkungan agent.

**Balasan di latar belakang.** Untuk agent lewat SSH, pilih **Setelan → Terminal → SSH dan notifikasi → Tetap terhubung**. Sesudah mengirim pesan, kamu bisa pindah aplikasi. Ketuk notifikasi untuk kembali ke Hermes dan buka kunci jika diminta. **Putus otomatis** menghentikan penantian balasan agent saat aplikasi masuk latar belakang. Chat provider langsung tidak memerlukan SSH. Jika koneksi putus, waktu habis, atau Android menghentikan proses, aplikasi tidak mengirim ulang pesan. Satu notifikasi privat menunjukkan progres antrean dan berubah saat balasan terakhir siap atau perlu diperiksa, termasuk saat kamu membuka tab lain. Membaca percakapan itu menghapus notifikasi hasilnya.

**Setelan → Pemakaian AI** mencatat balasan di HP ini dari semua profil. Pilih Biaya atau Token, lalu pilih 24 jam, 7, 30, atau 90 hari. Ketuk grafik untuk melihat rincian atau buka tabel dan filter layanan. Biaya USD hanya dijumlahkan saat dilaporkan, misalnya oleh OpenRouter. Angka ini tidak mencakup saldo langganan dan aktivitas di perangkat lain.

Di **Berkas → ⋮ → Tanya AI**, periksa pratinjau lalu buka draf Hermes. Folder menyertakan hingga 50 nama di tingkat pertama. File teks hingga 512 KB bisa menyertakan cuplikan 8.000 karakter. Untuk file biner, berukuran besar, atau yang terdeteksi sensitif, hanya lokasi dan metadata yang disertakan. Periksa kembali informasi pribadi dan tujuan chat sebelum mengirim.

Buka **Terminal → panel keyboard → Atur pintasan** (ikon penggeser di sebelah palet) untuk menyusun tombol. Pilih **Setelan → Terminal → SSH dan notifikasi** untuk mengatur sesi SSH saat pindah aplikasi. Pilih **Tetap terhubung**, izinkan notifikasi, lalu cek pembatasan baterai jika koneksi sering putus. Aktifkan **Tetap aktif setelah disapu** jika sesi SSH juga perlu berjalan saat Hermes Home disapu dari daftar aplikasi terbaru. Opsi ini mati secara bawaan. Saat jaringan hilang, Terminal menunggu jaringan kembali sebelum mencoba lagi. Untuk SSH biasa, koneksi ulang membuka shell baru tanpa mengulang perintah. Putuskan lewat Terminal atau notifikasi jika sudah selesai. Android, mode hemat baterai, dan server tetap bisa memutus sesi. Di Berkas, ketuk notifikasi unggahan untuk melihat hasil per file dan mengulang file yang gagal.

## Pembaruan aplikasi

**Masih pakai 1.3.x?** Unduh dan pasang APK resmi terbaru satu kali di atas versi lama. Jangan hapus aplikasi atau datanya. Versi **Preview** terpasang terpisah dan tidak berbagi profil maupun chat dengan versi resmi.

1. Buka **Setelan → Pembaruan aplikasi → Cek pembaruan**.
2. Aktifkan **Cek otomatis** dan izinkan notifikasi jika ingin diberi tahu. Saat online, Android menjadwalkan pengecekan versi sekitar 12 jam sekali. APK tidak diunduh otomatis.
3. Simpan pekerjaan di terminal. Ketuk **Unduh pembaruan**, izinkan instalasi dari aplikasi ini jika diminta, lalu pilih **Pasang** dan konfirmasi di Android.

Aplikasi memeriksa ukuran file, SHA-256, nama paket, versi, kompatibilitas Android, dan tanda tangan APK. Jika tanda tangan berbeda, jangan hapus aplikasi lama untuk melewati peringatan.

## Privasi dan batasan beta

Kredensial SSH, kunci API, dan riwayat chat disimpan secara lokal dengan enkripsi AES-GCM dan Android Keystore. Pesan dan lampiran yang dikirim akan diterima oleh penyedia AI pilihanmu. Jangan unggah kredensial atau log pribadi ke issue publik.

Login SSH saat ini memakai kata sandi. Unduhan folder belum didukung, dan unduhan file tidak otomatis berlanjut jika proses aplikasi berhenti. Peralihan versi dengan data lama masih perlu diuji di HP fisik.

[Privasi](../PRIVACY.md) · [Keamanan](../SECURITY.md) · [Panduan build](user-guide.md#build-and-test) · [Changelog](../CHANGELOG.md) · [Lisensi GPL-3.0-only](../LICENSE) · [Komponen pihak ketiga](../THIRD_PARTY_NOTICES.md)

<p align="center"><img src="../image/v1.5/guard.svg" width="116" alt="" /><br /><sub>Server aman? Waktunya istirahat.　·　<a href="https://knxxy205.github.io/hermes-home-website/">Website</a></sub></p>
