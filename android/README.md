# Muse Switcher HP (Android)

Sumber aplikasi HP ada di folder `android/` repo desktop ini dan dibangun
oleh workflow rilis yang sama dengan installer desktop; versi APK disamakan
dengan versi desktop dan asetnya diterbitkan sebagai
`Muse-Switcher-HP-<versi>.apk` + `.apk.sha256` di GitHub Release yang sama.

APK Android yang membuka https://muse.ai di WebView dengan **profil cookie
terpisah per akun** (androidx.webkit `WebViewCompat.setProfile` /
`MULTI_PROFILE`). PC tidak perlu nyala; login nyangkut lewat cookie di
profil masing-masing akun.

- Package: `id.my.bloosomnet.museswitcher`
- minSdk 26, targetSdk 34, Java murni, tanpa telemetri/iklan
- Izin: hanya `INTERNET`
- APK ditandatangani keystore rilis tetap di `keystore/` (chmod 600, masuk
  `.gitignore`, jangan commit ke repo publik), siap pasang langsung (sideload).
  CI wajib memakai keystore yang sama lewat secret supaya update menimpa bisa.
- Versi APK disamakan dengan desktop mulai 1.7.21.

## Cara pakai

1. Pasang `Muse-Switcher-HP.apk` di HP (izinkan pasang dari sumber ini bila diminta).
2. Buka aplikasi, ketuk **+ Tambah akun**, isi nama (contoh: Robin).
3. Ketuk akun itu, muse.ai terbuka, login seperti biasa.
4. Tutup aplikasi, buka lagi, ketuk akun yang sama: harusnya tetap login
   (cookie nyangkut di profil akun itu).
5. Tambah akun kedua (contoh: Aggy), login dengan akun lain, lalu bolak-balik:
   login keduanya tidak boleh kecampur.
6. Hapus akun: tekan lama nama akun di daftar (profil cookie-nya ikut dihapus).

## Impor semua akun dari desktop (v0.2)

1. Di Muse Switcher desktop, ekspor semua akun ke file cadangan terenkripsi
   (format `muse-switcher-backup-v1`) dan catat kata sandinya.
2. Pindahkan file itu ke HP (kabel/USB, Drive pribadi, dsb.).
3. Di aplikasi HP ketuk **Impor Semua Akun dari Desktop**, pilih file-nya,
   masukkan kata sandi ekspor.
4. Aplikasi menampilkan ringkasan jumlah akun + cookie. Bila ada nama akun
   yang sama dengan akun HP yang sudah ada, pilih **Timpa akun yang sama**
   (sesi HP diganti sesi dari file) atau **Lewati akun yang sama** (akun HP
   tidak diubah). Akun baru dibuat semua sekaligus.
5. Cookie tiap akun dipasang ke profil WebView akun itu sebelum muse.ai
   dibuka, jadi ketuk akun harusnya langsung masuk tanpa login ulang.

Cookie hanya diterima untuk muse.ai / meta.com / facebook.com dan
subdomainnya; yang lain disaring dan dilaporkan jumlahnya. Kata sandi salah
atau file rusak ditolak dengan pesan jelas, tidak ada akun yang berubah.

**Peringatan:** file cadangan itu sama sensitifnya dengan kunci semua akun.
Siapa pun yang punya file + kata sandinya bisa masuk ke akun-akun itu tanpa
login. Jangan bagikan, dan hapus salinannya dari HP sesudah impor berhasil.

Tombol back menavigasi riwayat WebView dulu. Upload gambar (file chooser)
dan unduhan (ke folder Download lewat DownloadManager) didukung.

## Ekspor akun ke PC (1.7.21)

1. Ketuk **Ekspor Akun ke PC**, centang akun yang mau dipindah (bisa beberapa,
   ada tombol **Pilih semua**), ketuk **Lanjut**.
2. Buat kata sandi ekspor (minimal 8 karakter) dan ulangi.
3. Pilih tempat menyimpan file `muse-switcher-dari-hp.musebackup`.
4. Pindahkan file ke PC lewat kabel/USB atau penyimpanan pribadi, jangan
   lewat chat, lalu impor di Muse Switcher desktop dengan kata sandi tadi.
5. Hapus salinan file sesudah impor berhasil.

Format file sama persis dengan cadangan desktop (`muse-switcher-backup-v1`),
semua akun tercentang masuk satu file. Akun tanpa cookie tetap diekspor dan
dilaporkan namanya (di PC perlu login manual). Batasan: Android
`CookieManager.getCookie` hanya memberi nama=nilai tanpa atribut, jadi domain
cookie diisi host URL asalnya (muse.ai, meta.com, www.meta.com,
auth.meta.com, facebook.com, www.facebook.com), path "/", secure true,
atribut lain kosong. Sesi bisa saja meminta login ulang di PC bila server
mengikat cookie ke atribut aslinya.

## Login Sinkron HP ⇄ PC

Di kartu **Login Sinkron (HP ⇄ PC)** di layar utama: isi server (bawaan
`https://sync.bloosomnet.my.id`, bisa diganti), username, dan kata sandi,
lalu **Daftar** sekali atau **Masuk** bila sudah punya akun sinkron. Masuk
dengan username + kata sandi yang sama di Muse Switcher PC supaya akun,
sesi login (cookie), dan VPN Config per akun sama di kedua perangkat.

Cara kerjanya: kata sandi tidak pernah dikirim ke server. Yang dikirim
authKey turunannya (PBKDF2-HMAC-SHA256, salt
`muse-switcher-sync-auth:<username>`, 210.000 iterasi). Data akun di server
adalah envelope terenkripsi format cadangan lama
(`muse-switcher-backup-v1`) dengan kata sandi yang sama, jadi server tidak
bisa membaca isinya. Gabungan per akun memakai waktu ubah terakhir
(`syncMeta.accountUpdatedAt`); penghapusan menyebar lewat tombstone.
Akun PC yang namanya sama persis dengan akun HP yang belum terpetakan
dianggap akun yang sama, jadi tidak dobel saat pertama sinkron.

Sinkron jalan otomatis saat aplikasi dibuka, sesudah tambah/ubah/hapus
akun (termasuk VPN Config dan impor), dan sesudah kembali dari membuka
akun (sesi mungkin berubah). **Sinkron Sekarang** memaksa satu putaran,
**Keluar** membuang token + kata sandi dari HP (akun lokal tetap ada),
**Hapus Akun Sinkron** menghapus data terenkripsi di server. Status
terakhir tampil di kartu; server belum jalan/deploy hanya membuat status
gagal, akun lokal tidak terganggu.

**Peringatan:** kata sandi sinkron adalah kunci semua akun. Lupa kata
sandi berarti data sinkron tidak bisa dibuka lagi (tidak ada reset).
Jangan bagikan username + kata sandi ke siapa pun. Kata sandi tersimpan
di penyimpanan privat aplikasi supaya sinkron otomatis jalan, jadi kunci
layar HP juga penting.

Tes logika sinkron murni (authKey, gabung, payload, envelope) ada di
`tests/SyncLogicTest.java` dan jalan di JVM biasa tanpa Android; perintah
persisnya ada di komentar atas file itu.

## Update otomatis (1.7.21)

Saat aplikasi dibuka dan lewat tombol **Cek Update**, aplikasi memeriksa
rilis terbaru `BloosomNet/muse-switcher` di GitHub (API publik, tanpa token),
mencari aset `Muse-Switcher-HP-<versi>.apk` beserta `.sha256`-nya. Bila lebih
baru, aplikasi menawarkan unduh, memverifikasi SHA256 (tidak cocok atau
checksum tidak ada: file dibuang, tidak dipasang), lalu membuka installer
Android. Pemasangan tetap konfirmasi user, dan Android bisa meminta izin
"Pasang aplikasi yang tidak dikenal" untuk aplikasi ini.

**Migrasi dari 0.1-prototipe:** sertifikat APK 0.1 beda dengan keystore tetap
sekarang, jadi update menimpa dari 0.1 tidak bisa. Aplikasi lama belum punya
fitur ekspor, jadi datanya tidak bisa diselamatkan: hapus aplikasi lama,
pasang yang baru, lalu login ulang sekali, atau impor lagi file cadangan dari
desktop bila akunnya hasil impor. Sesudah 1.7.21 terpasang, update berikutnya
menimpa normal selama keystore-nya sama.

## VPN Config per akun (1.7.21, belum bisa nyala)

Tekan lama akun, pilih **VPN Config akun ini**, tempel link
vless://, vmess://, trojan://, atau ss:// khusus akun itu. Parser sama
seperti desktop (termasuk allowInsecure yang tidak diteruskan), config
tersimpan bersama akun di penyimpanan privat aplikasi.

Status jujur: **belum bisa nyala di versi ini.** Core Xray Android resmi
(libXray/AndroidLibXrayLite) belum terpasang terverifikasi, jadi config baru
divalidasi dan disimpan, akun tetap dibuka lewat koneksi biasa. Android hanya
mengizinkan satu tunnel aktif, dan proxy override WebView
(`ProxyController`) bersifat global bukan per profil, jadi nanti tunnel/proxy
mengikuti akun yang sedang dibuka, bukan semua akun sekaligus.

## Catatan risiko (penting)

- **Login bisa ditolak.** Google dan Meta kadang menolak login dari WebView
  aplikasi tertanam. User-agent sengaja dibiarkan default (tidak menyamar),
  jadi kalau login ditolak, itu hasil tes yang jujur dari prototipe ini.
- **Multi-profil tergantung WebView HP.** Bila Android System WebView / Chrome
  di HP tidak mendukung `MULTI_PROFILE`, aplikasi menampilkan peringatan di
  layar daftar akun dan semua akun berbagi cookie (login kecampur). Perbarui
  WebView/Chrome dari Play Store bila itu terjadi.
- Belum dites di HP sungguhan; baru terverifikasi build + isi APK (aapt2).

## Build ulang

Build rilis resmi jalan di CI (`.github/workflows/build-windows.yml`, job
`build-android`) bersamaan dengan installer desktop. Keystore tetap TIDAK ada
di repo; CI memulihkannya dari secret GitHub `ANDROID_KEYSTORE_BASE64`,
`ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, dan `ANDROID_KEY_PASSWORD`.
Bila secret belum diatur, job APK gagal tertutup (tidak menerbitkan APK
bertanda tangan beda yang tidak bisa menimpa aplikasi terpasang).

Build lokal (JDK 17+, Android SDK platform 34):

```bash
cd android
./gradlew :app:assembleDebug
# hasil: app/build/outputs/apk/debug/app-debug.apk
```

Tanpa folder `keystore/` lokal, build lokal memakai tanda tangan debug
bawaan (bisa dipasang segar, tidak bisa menimpa APK rilis). Dependensi
androidx.webkit 1.11.0 (+ annotation 1.2.0, core 1.1.0) disimpan lokal di
`app/libs/` supaya build tidak tergantung unduhan Maven.
