# Muse Switcher Sync Worker

Cloudflare Worker untuk sinkronisasi Muse Switcher antar perangkat (PC dan HP)
di `https://sync.bloosomnet.my.id`. Satu Worker, satu KV namespace
(`SYNC_KV`), tanpa database dan tanpa dependensi.

## Prinsip keamanan

Server ini sengaja dibuat "buta":

- Server **tidak pernah menerima kata sandi polos**. Klien menurunkan
  `authKey` dari kata sandi di perangkat sendiri (rumus persis di bawah),
  lalu mengirim `authKey` itu untuk daftar dan masuk. Server hanya
  menyimpan `SHA-256(authKey)`.
- Server **tidak pernah menerima cookie polos**. Isi sinkronisasi adalah
  envelope cadangan terenkripsi format `muse-switcher-backup-v1` yang sama
  dengan file `.musebackup` aplikasi. Bagi server envelope itu data
  **opaque**: hanya field `format` yang diperiksa, sisanya tidak didekripsi,
  tidak diurai, dan tidak ditulis ke log.
- Token sesi adalah 32 byte acak (hex 64 karakter). Server hanya menyimpan
  hash SHA-256 token beserta waktu kedaluwarsanya (30 hari sejak diterbitkan).
- `authKey` tetap harus diperlakukan seperti kata sandi: siapa pun yang
  memegangnya bisa masuk, mengunduh envelope, dan menghapus akun. Ia hanya
  boleh dikirim lewat HTTPS ke domain ini. Bedanya dengan kata sandi asli:
  `authKey` tidak bisa dipakai mendekripsi envelope, karena kunci envelope
  diturunkan dengan salt dan iterasi lain yang tersimpan di dalam envelope
  itu sendiri.

## Turunan authKey di klien (WAJIB sama persis di PC dan HP)

```
authKey = PBKDF2-HMAC-SHA256(
            password  = kata sandi pengguna, UTF-8, persis seperti diketik
                        (tanpa trim, tanpa normalisasi Unicode),
            salt      = "muse-switcher-sync-auth:" + usernameLower,
                        UTF-8, usernameLower = username huruf kecil semua,
            iterasi   = 210000,
            panjang   = 32 byte
          ) ditulis sebagai hex huruf kecil (64 karakter)
```

Catatan supaya tidak meleset antar platform:

- Username hanya boleh `^[a-zA-Z0-9._-]{3,64}$`, jadi `usernameLower`
  selalu ASCII dan aman diturunkan di platform mana pun.
- Unik username tidak peka huruf besar/kecil: `Net.Test` dan `net.test`
  adalah akun yang sama, dan keduanya menghasilkan `authKey` yang sama
  untuk kata sandi yang sama.
- Server menormalisasi `authKey` ke huruf kecil, lalu menyimpan
  `SHA-256` dari string hex itu (UTF-8) sebagai hex huruf kecil.
- Kata sandi yang sama boleh dipakai klien untuk enkripsi envelope, tetapi
  turunannya berbeda (envelope memakai salt acak dan iterasinya sendiri),
  jadi `authKey` tidak membuka isi envelope.

Vektor uji untuk memeriksa implementasi klien:

| username   | kata sandi         | authKey                                                            |
| ---------- | ------------------ | ------------------------------------------------------------------ |
| `Net.Test` | `contoh-kata-sandi` | `77bb8e3dff0f35aba53ed4a17891117e12a4bc41173673c0671955e52a033638` |

## API

Semua respons JSON. Error berbentuk `{ "error": "pesan Bahasa Indonesia" }`
(ditambah field lain bila disebut di bawah). CORS terbuka
(`Access-Control-Allow-Origin: *`, metode `GET, POST, PUT, DELETE, OPTIONS`,
header `Authorization, Content-Type`) karena token dikirim lewat header
`Authorization: Bearer <token>`, bukan cookie, sehingga aplikasi PC/HP dan
WebView bisa memanggilnya langsung.

### `GET /api/health`

Balas `200 { "ok": true }`. Tidak butuh token dan tidak menyentuh KV,
cocok untuk cek Worker sudah hidup sesudah deploy.

### `POST /api/register`

Body: `{ "username": "...", "authKey": "<hex 64>" }`

- `201 { "token": "<hex 64>", "username": "..." }` bila berhasil. Token
  langsung bisa dipakai, tidak perlu login lagi.
- `400` bila username tidak cocok regex `^[a-zA-Z0-9._-]{3,64}$` atau
  `authKey` bukan hex 64 karakter.
- `409 { "error": "Nama pengguna sudah dipakai." }` bila username sudah ada
  (tidak peka huruf besar/kecil).
- `429` bila kena rate limit (lihat bawah).

### `POST /api/login`

Body: `{ "username": "...", "authKey": "<hex 64>" }`

- `200 { "token": "<hex 64>", "username": "...", "version": <versi blob> }`.
  Setiap login menerbitkan token baru; token perangkat lain tetap berlaku
  sampai kedaluwarsa atau akun dihapus.
- `401 { "error": "Nama pengguna atau kata sandi salah." }` untuk username
  tidak ada, format salah, maupun `authKey` salah. Pesannya sengaja sama
  persis supaya tidak membocorkan username mana yang terdaftar.
- `429` bila kena rate limit.

### `GET /api/blob`

Header: `Authorization: Bearer <token>`

- `200 { "version": <angka>, "envelope": <envelope|null>, "updatedAtMs": <angka> }`.
  Akun baru: `version` 0, `envelope` null, `updatedAtMs` 0.
- `401` bila token tidak ada, tidak dikenal, atau sudah kedaluwarsa.
  Klien harus meminta pengguna masuk lagi dengan kata sandi.

### `PUT /api/blob`

Header: `Authorization: Bearer <token>`
Body: `{ "baseVersion": <versi yang terakhir diketahui klien>, "envelope": {...} }`

- Batas seluruh body JSON **2 MB** (2.097.152 byte). Lebih dari itu: `413`.
- `envelope` wajib objek dengan `format: "muse-switcher-backup-v1"`,
  selain itu `400`. Field lain tidak diperiksa server.
- `baseVersion` harus sama dengan versi sekarang di server. Bila tidak:
  `409 { "error": "...", "version": <versi sekarang> }`. Klien harus
  mengambil blob terbaru (`GET /api/blob`), menggabungkan atau meminta
  keputusan pengguna, lalu mencoba lagi dengan `baseVersion` baru.
- Sukses: `200 { "version": <versi lama + 1>, "updatedAtMs": <angka> }`.

### `DELETE /api/account`

Header: `Authorization: Bearer <token>`

Menghapus record user, blob, dan **semua** token akun itu di semua
perangkat. Balas `200 { "ok": true }`. Sesudahnya username bebas didaftarkan
lagi. Tindakan ini tidak bisa dibatalkan; klien wajib minta konfirmasi
pengguna dulu.

### Rate limit

`POST /api/register` dan `POST /api/login` berbagi satu counter per
kombinasi IP (`CF-Connecting-IP`) dan username huruf kecil: maksimal
**20 percobaan per jendela 10 menit**. Lewat dari itu balas `429` dengan
`{ "error": "...", "retryAfterSeconds": <angka> }` dan header
`Retry-After`. Counter disimpan di KV, jadi sifatnya best-effort (KV tidak
atomik), cukup untuk menahan tebakan kata sandi massal.

## Skema KV

Binding: `SYNC_KV`. Kunci yang dipakai:

| Kunci                  | Isi                                                                 |
| ---------------------- | ------------------------------------------------------------------- |
| `user:<usernameLower>` | `{ username, authKeyHash, createdAtMs, tokenHashes[] }`             |
| `blob:<usernameLower>` | `{ version, envelope, updatedAtMs }`                                |
| `token:<sha256(token)>`| `{ usernameLower, createdAtMs, expiresAtMs }`, TTL KV 30 hari       |
| `rl:<sha256(ip+user)>` | `{ count, windowStartMs }`, TTL KV mengikuti sisa jendela           |

## Tes lokal

Butuh Node.js 18 atau lebih baru. Tanpa dependensi dan tanpa jaringan:
tes memakai mock KV dan memanggil fetch handler Worker langsung.

```sh
cd sync-worker
npm test
```

Setara dengan `node --test test/worker.test.mjs`. Yang dicakup: vektor
turunan `authKey`, health dan CORS preflight, daftar akun (termasuk 409
duplikat dan beda huruf besar/kecil), bukti server hanya menyimpan hash
`authKey` dan token, login salah dan username tidak ada sama-sama 401
generik, login dua kali menghasilkan dua token yang sama-sama jalan,
put/get blob dengan envelope AES-256-GCM sungguhan dan bukti teks polos
contoh tidak muncul di KV maupun respons, konflik `baseVersion` basi 409,
envelope salah format 400, body di atas 2 MB 413, rate limit percobaan
ke-21 kena 429, dan hapus akun mencabut semua token serta membebaskan
username.

## Deploy lewat dashboard Cloudflare

Prasyarat: akun Cloudflare yang sama memegang zone `bloosomnet.my.id`
(custom domain hanya bisa dipasang dari akun pemilik zone).

1. **Buat KV namespace.** Di dashboard Cloudflare buka **Workers & Pages**,
   lalu **KV** (di dashboard baru letaknya di **Storage & Databases > KV**).
   Klik **Create a namespace**, isi nama persis `muse-switcher-sync`, lalu
   **Add**. Catat namespace ID-nya bila nanti mau deploy lewat Wrangler.
2. **Buat Worker.** Buka **Workers & Pages > Create application >
   Create Worker**. Isi nama persis `muse-switcher-sync`, klik **Deploy**
   untuk membuat Worker awal.
3. **Pasang kode.** Buka Worker `muse-switcher-sync`, klik **Edit code**,
   hapus seluruh isi editor, tempel seluruh isi file `src/worker.js` dari
   folder ini, lalu klik **Deploy**.
4. **Pasang binding KV.** Masih di Worker yang sama, buka **Settings >
   Bindings > Add binding > KV namespace**. Isi **Variable name** persis
   `SYNC_KV`, pilih **KV namespace** `muse-switcher-sync` yang dibuat di
   langkah 1, lalu simpan/deploy. Tanpa binding ini semua endpoint selain
   `/api/health` membalas 500.
5. **Pasang custom domain.** Buka **Settings > Domains & Routes > Add >
   Custom domain**, isi persis `sync.bloosomnet.my.id`, lalu **Add custom
   domain**. Cloudflare membuat record DNS dan sertifikatnya otomatis;
   jangan membuat record DNS manual dengan nama yang sama karena akan
   bentrok. Tunggu status domain aktif.
6. **Verifikasi.**

   ```sh
   curl https://sync.bloosomnet.my.id/api/health
   # {"ok":true}
   ```

   Lalu uji daftar akun percobaan dari aplikasi atau curl dengan `authKey`
   hasil turunan di atas, dan hapus lagi akun percobaannya lewat
   `DELETE /api/account`.

### Alternatif deploy lewat Wrangler CLI

`wrangler.toml` di folder ini sudah berisi nama Worker, route custom domain
`sync.bloosomnet.my.id`, dan binding `SYNC_KV`. Sebelum deploy, ganti
`REPLACE_WITH_KV_NAMESPACE_ID` dengan namespace ID asli dari langkah 1 di
atas, lalu:

```sh
cd sync-worker
npx wrangler login
npx wrangler deploy
```

## Catatan untuk klien

- Simpan token di penyimpanan aman perangkat (keychain/credential store),
  jangan di file polos. Token berlaku 30 hari sejak diterbitkan dan tidak
  diperpanjang otomatis; respons 401 artinya minta kata sandi lagi.
- Alur sinkron yang disarankan: login atau pakai token tersimpan, `GET
  /api/blob`, bandingkan `version` dengan versi terakhir yang diketahui
  perangkat, lalu `PUT /api/blob` dengan `baseVersion` versi server.
  Tangani 409 dengan mengambil ulang blob terbaru, jangan menimpa membabi
  buta.
- Lupa kata sandi berarti tidak ada pemulihan: server tidak tahu kata sandi
  dan tidak bisa mendekripsi envelope. Selama masih ada token valid di satu
  perangkat, akun bisa dihapus dan didaftarkan ulang dengan kata sandi baru,
  tetapi isi envelope lama tetap tidak bisa dibuka tanpa kata sandi lama.
- Ganti kata sandi dan ganti username belum didukung versi ini.
- KV Cloudflare konsisten akhirnya: sesudah `PUT` sukses, `GET` dari
  perangkat lain bisa saja sesaat membaca versi lama. Klien yang menerima
  409 atau versi lebih tua sebaiknya menunggu sebentar lalu mengambil ulang,
  bukan langsung menyimpulkan data hilang.
