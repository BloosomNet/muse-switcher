/**
 * Comprehensive English UI localization pass for Muse Switcher.
 * Ensures switching Language -> English translates the entire desktop shell
 * (Settings, Sidebar, Subbar, Group Chat, Skills/Plugins, Sync, Modals, Tooltips)
 * while leaving user-authored names, emails, and chat contents untouched.
 */

const EXACT_PHRASES: Record<string, string> = {
  // Topbar & navigation tooltips
  "Cadangan terenkripsi & sinkron WebDAV": "Encrypted Backup & WebDAV Sync",
  "Pengaturan & periksa pembaruan": "Settings & Updates",
  "Ganti tema terang/gelap": "Toggle Light / Dark Theme",
  "Ciutkan atau lebarkan sidebar": "Toggle Sidebar",
  "Kembali": "Back",
  "Maju": "Forward",
  "Chat baru / kembali ke beranda Muse": "New Chat / Muse Home",
  "Salin tautan halaman saat ini": "Copy Current URL",
  "Muat ulang halaman saat ini": "Reload Current Page",
  "Buka Muse Spaces": "Open Muse Spaces",
  "Ekspor percakapan Muse saat ini sebagai Markdown": "Export Conversation as Markdown",
  "Sinkronkan kuota akun saat ini": "Sync Account Quota",
  "Beralih otomatis ke akun dengan sisa kuota terbanyak": "Switch to Account with Most Quota",
  "Ambil konteks percakapan saat ini, beralih ke akun kuota terbanyak untuk lanjut chat": "Continue Conversation on Best-Quota Account",
  "Kuota terbanyak": "Best Quota",
  "Kuota hampir habis · beralih": "Quota Low · Switch",
  "Lanjut chat": "Handoff",
  "Ekspor": "Export",
  "Kuota": "Quota",
  "Prompt cepat": "Quick Prompts",
  "Kelola": "Manage",
  "Kelola prompt cepat kustom": "Manage Quick Prompts",
  "Sisipkan Skill cepat…": "Inject Skill…",
  "Pakai VPN Kanada": "Use Canada VPN",
  "Isi proxy VPN Kanada; nyalakan tombol VPN Kanada di bar atas":
    "Fill Canada VPN proxy; turn on the Canada VPN button in the top bar",
  "Nyalakan VPN Kanada, akun berproxy socks5://127.0.0.1:11080 langsung jalan":
    "Turn on Canada VPN; accounts with socks5://127.0.0.1:11080 proxy work right away",
  "Proxy VPN Kanada terisi. Nyalakan tombol VPN Kanada di bar atas, lalu Tes Koneksi.":
    "Canada VPN proxy filled. Turn on the Canada VPN button in the top bar, then Test Connection.",
  "Pakai VPN Config": "Use Config VPN",
  "Isi proxy VPN Config; tempel config dan nyalakan di Pengaturan":
    "Fill Config VPN proxy; paste a config and turn it on in Settings",
  "Proxy VPN Config terisi. Tempel config dan nyalakan VPN Config di Pengaturan, lalu Tes Koneksi.":
    "Config VPN proxy filled. Paste a config and turn on Config VPN in Settings, then Test Connection.",
  "VPN Config (tempel config sendiri)": "Config VPN (paste your own config)",
  "Link config VPN": "VPN config link",
  "Simpan & Nyalakan VPN Config": "Save & Turn On Config VPN",
  "Menyalakan…": "Turning on…",
  "Matikan": "Turn Off",
  "Tempel link vless:// / vmess:// / trojan:// / ss:// di sini":
    "Paste a vless:// / vmess:// / trojan:// / ss:// link here",

  // Sidebar & account cards
  "Filter akun / email / tag…": "Filter accounts / email / tags…",
  "Semua": "All",
  "Atur": "Config",
  "Atur akun": "Configure Account",
  "Sematkan akun": "Pin Account",
  "Lepas sematan": "Unpin Account",
  "Salin Cookie (Netscape)": "Copy Cookies (Netscape)",
  "Buka Pusat Akun Meta untuk deteksi email": "Open Meta Account Center",
  "Bersihkan kontainer & masuk lagi": "Clear Session & Re-login",
  "Hapus akun": "Delete Account",
  "Proxy khusus": "Custom Proxy",
  "Bekerja": "Working",
  "Menunggu izin": "Needs Approval",
  "Siap": "Warm",
  "Menyinkronkan": "Syncing",
  "Menunggu konfirmasi / persetujuan · klik untuk menangani": "Awaiting approval · Click to open",
  "Buka →": "Open →",
  "Buat Issue": "Report Issue",
  "Jika suka, beri Star di GitHub": "Star on GitHub",
  "Perlu fitur lain? Buat Issue": "Feature request or bug? Open an Issue",
  "Tutup petunjuk": "Dismiss",
  "Muat ulang kuota semua akun": "Refresh All Account Quotas",
  "Muat ulang daftar": "Refresh",
  "Gratis": "Free",
  "Pro": "Pro",
  "Kuota penggunaan tambahan": "Extra Usage",
  "Kuota dasar penuh": "Base Full",
  "Belum masuk": "Signed Out",
  "Menunggu masuk": "Not Signed In",
  "Cookie sesi": "Session",
  "Masa berlaku tidak diketahui": "Unknown",
  "Cookie kedaluwarsa": "Expired",

  // Settings page
  "Pembaruan perangkat lunak & upgrade otomatis": "Software Updates",
  "Sudah terbaru": "Up to Date",
  "Periksa versi baru dari GitHub Releases, dengan unduh, ganti otomatis, dan mulai ulang sekali klik.":
    "Check GitHub Releases for new versions with one-click download and update.",
  "Memeriksa…": "Checking…",
  "Periksa pembaruan": "Check for Updates",
  "Perbarui otomatis sekarang": "Update Now",
  "Memperbarui…": "Updating…",
  "Periksa pembaruan otomatis saat mulai": "Check for Updates on Startup",
  "Periksa versi baru GitHub Releases secara senyap di latar; tampilkan petunjuk kecil di bilah atas jika ada pembaruan.":
    "Silently check GitHub Releases on launch and show a subtle badge when an update is ready.",
  "Umum & jaga aktif": "General & Memory",
  "Persetujuan izin tool otomatis (akun Muse aktif & siap di latar)": "Auto-Approve Tool Permissions (Active & Warm Accounts)",
  "Klik tombol izin sekali (\"Izinkan sekali\", \"Izinkan\", dll.) secara otomatis, dan blokir ketat tindakan berisiko tinggi seperti hapus, keluar, bayar, dan ganti kata sandi.":
    "Automatically click one-time allow buttons while blocking destructive, sign-out, payment, and password actions.",
  "Maks. akun siap di jaringan yang sama": "Max Warm Accounts on Same Network",
  "Akun tanpa Proxy khusus berbagi jalur keluar jaringan yang sama; default maks. 2 akun terakhir yang dipakai tetap siap, menyeimbangkan ganti instan dan keamanan akun. Akun dengan Proxy khusus tidak kena batas ini.":
    "Accounts without dedicated proxies share one network exit. Default keeps at most 2 recent accounts warm; accounts with custom proxies are unaffected.",
  "Hanya 1 akun aktif (paling aman)": "Active only (1 · Lowest RAM)",
  "Maks. 2 (direkomendasikan)": "Up to 2 (Recommended)",
  "Atur 0 untuk muat ulang manual saja.": "Set to 0 for manual refresh only.",
  "Override adapter selector situs Muse (lanjutan)": "Muse Site Selector Adapter Overrides (Advanced)",
  "Jika pembaruan DOM frontend muse.ai membuat grup tidak bisa menemukan kotak input atau area balasan, override konfigurasi selector di sini (array JSON).":
    "Override DOM selectors (JSON arrays) if muse.ai frontend updates break composer or reply detection in group chat.",
  "Simpan override adapter": "Save Overrides",
  "Jika suka, beri Star sebagai dukungan; kebutuhan atau masalah baru silakan buat Issue.":
    "Star on GitHub if you like Muse Switcher, or open an Issue for feedback & feature requests.",
  "Repo open source & masukan": "Open Source & Feedback",
  "Folder data:": "Data Dir:",
  "Folder Skills:": "Skills Dir:",
  "File cadangan terenkripsi lokal (.musebackup)": "Local Encrypted Backup (.musebackup)",
  "Impor & gabung inkremental": "Import & Merge",
  "Impor Akun dari HP (.musebackup)": "Import Accounts from Phone (.musebackup)",
  "Impor Akun dari HP": "Import Accounts from Phone",
  "Pilih file .musebackup hasil ekspor aplikasi HP, semua akun di dalamnya dimasukkan sekaligus dan sesi masuknya (cookie, termasuk HttpOnly) dipasang ke profil tiap akun di desktop ini, jadi langsung login tanpa masuk manual. Akun yang nama, id, atau emailnya sama dengan akun yang sudah ada mengikuti pilihan di bawah.":
    "Pick a .musebackup file exported from the phone app; every account in it is imported at once and its sign-in session (cookies, including HttpOnly) is installed into each account profile on this desktop, so you are signed in right away. Accounts whose name, id, or email matches an existing account follow the choice below.",
  "File ini sama sensitifnya dengan kunci semua akun di dalamnya: siapa pun yang punya file ini dan kata sandinya bisa masuk sebagai akun-akun itu. Jangan kirim lewat chat, dan jangan berikan kata sandinya ke siapa pun.":
    "This file is as sensitive as the keys to every account in it: anyone with this file and its passphrase can sign in as those accounts. Do not send it over chat, and do not give the passphrase to anyone.",
  "Kata sandi file dari HP": "Phone file passphrase",
  "Kata sandi saat ekspor di HP…": "Passphrase used when exporting on the phone…",
  "Kalau ada akun bernama sama": "If an account has the same name",
  "Timpa akun bernama sama": "Overwrite same-named account",
  "Akun lama tetap dipakai, sesi masuknya diganti sesi dari HP.":
    "The existing account is kept; its sign-in session is replaced with the phone session.",
  "Lewati akun bernama sama": "Skip same-named account",
  "Akun lama tidak disentuh; hanya akun baru yang dimasukkan.":
    "The existing account is untouched; only new accounts are imported.",
  "Masukkan kata sandi file dari HP dulu.": "Enter the phone file passphrase first.",
  "Impor dibatalkan, tidak ada akun yang dimasukkan.":
    "Import cancelled; no accounts were imported.",
  "Sinkron cloud WebDAV terenkripsi end-to-end": "WebDAV E2EE Cloud Sync",
  "Unggah terenkripsi": "Encrypt & Upload",
  "Tarik & gabung": "Pull & Merge",
  "Migrasi dari ekstensi Chrome lama": "Migrate from Legacy Chrome Extension",
  "Impor JSON ekstensi lama": "Import Legacy JSON",
  "Masuk atau impor akun Muse": "Sign In or Import Muse Account",
  "Migrasi cadangan ekstensi lama": "Migrate Legacy Backup",
  "Masukan": "Feedback",
  "Tersimpan": "Saved",
  "Sematkan konteks": "Pin Context",
  "Sematkan ronde ini": "Pin Round",
  "@Muse pilih akun otomatis": "@Muse Auto-Route",
  "Kirim ke Muse": "Send to Muse",
  "Pasang ke grup": "Attach to Group",
  "Skill": "Skills",
  "Pasang plugin kustom": "Install Custom Plugin",
  "● Relay publik terenkripsi terhubung": "● Public E2EE Relay Connected",
  "Relay HP · Muse Relay": "Mobile Relay · Muse Relay",
  "Periksa ulang": "Recheck",
  "Tambah anggota": "Add Member",
  "Memperbarui": "Updating",
  "Prompt cepat dihapus": "Quick prompt deleted",
  "Pusat Akun Meta dibuka (email masuk asli akan tersinkron otomatis)": "Opened Meta Account Center (email will sync automatically)",
  "Kunci pairing direset; perangkat lama harus memindai ulang untuk pairing": "Pairing secret reset — re-scan QR on previously paired devices",
  "Disematkan ke konteks bersama": "Pinned to shared context",
  "Hasil Webhook disalin": "Webhook result copied",
  "Hasil Webhook diisi ke kotak input Muse": "Webhook result inserted into composer",
  "Aturan adapter situs diperbarui": "Site adapter overrides updated",
  "Aturan adapter situs Muse default dipulihkan": "Restored default Muse site adapter rules",
  "Kuota, avatar & status akun saat ini tersinkron": "Synced current account quota, avatar & status",
  "Menyinkronkan kuota, email & status semua akun satu per satu…": "Syncing quota, email & status across all accounts…",
  "Tautan halaman Muse saat ini disalin": "Copied current Muse page URL",
  "Akun dan folder data terpisahnya dihapus": "Deleted account and its isolated data directory",
  "Menyiapkan…": "Preparing…",
  "Menyinkronkan kuota…": "Syncing quota…",
  "Sudah masuk · menyinkronkan email & kuota…": "Signed in · Syncing email & quota…",
  "Sudah masuk (klik ikon email untuk deteksi)": "Signed in (click mail icon to detect email)",
  "Status error": "Error",
  "Klik untuk ganti": "Click to switch",
  "Muse Bot sedang bekerja": "Muse Bot working",
  "Menunggu persetujuan izin": "Awaiting approval",
  "Tampilkan di File Explorer": "Reveal in Explorer",
  "Tampilkan di Finder": "Reveal in Finder",
  "Dalam antrean…": "Queued…",
  "Mengirim…": "Sending…",
  "Sedang dibuat…": "Generating…",
  "Gagal": "Failed",
  "Menunggu balasan…": "Waiting for reply…",
  "Tanpa deskripsi": "No description",
  "Manual saja (0)": "Manual only (0)",
  "Menghubungkan ke relay publik…": "Connecting to public relay…",
  "Alamat relay belum diisi": "Relay URL not configured",
  "Aktif · klik untuk matikan": "Running · Click to stop",
  "Aktifkan sekarang": "Enable Now",
  "Menguji…": "Testing…",
  "Uji relay": "Test Relay",
  "Error tidak dikenal": "Unknown error",
  "Dibatalkan": "Cancelled",
  "Memperbarui otomatis…": "Auto-updating…",
  "Koneksi jaringan terputus, unduhan belum selesai": "Network interrupted; download incomplete",
  "Coba lagi pembaruan otomatis": "Retry Auto-Update",
  "Perbarui otomatis & mulai ulang sekarang": "Update & Restart Now",
  "Pengaturan akun & impor Cookie": "Account Settings & Cookie Import",
  "Tambah akun Muse": "Add Muse Account",
  "Simpan perubahan": "Save Changes",
  "Buat & buka": "Create & Open",
  "Edit nama prompt": "Edit Prompt Name",
  "Nama prompt baru": "New Prompt Name",
  "Tambah prompt": "Add Prompt",
  "Edit grup": "Edit Group Chat",
  "Grup baru": "New Group Chat",
  "-p atau exec {prompt}": "-p or exec {prompt}",
  "Edit Skill": "Edit Skill",
  "Skill kustom baru": "New Custom Skill",
  "Gagal menyisipkan": "Injection failed",
  "Pilih dan buka akun Muse dulu": "Select and open a Muse account first",
  "Port harus antara 1024 dan 65535": "Port must be between 1024 and 65535",
  "Masukkan alamat relay dulu": "Enter a relay URL first",
  "Isi alamat Cloudflare Worker lalu klik uji, atau tempel log deploy di asisten diagnosis bawah.":
    "Enter your Cloudflare Worker URL first, or paste deploy logs below to diagnose.",
  "Pemeriksaan koneksi gagal": "Connectivity check failed",
  "Perintah perbaikan disalin ke clipboard": "Copied fix command to clipboard",
  "Tautan pairing LAN disalin": "Copied LAN pairing URL",
  "Tautan pairing publik terenkripsi disalin": "Copied public E2EE pairing URL",
  "Menguji kecepatan…": "Testing latency…",
  "Agent eksternal ditambahkan": "External agent added",
  "Pengetahuan & Skill grup tersimpan": "Group knowledge & skills saved",
  "Skill tersimpan": "Skill saved",
  "Perintah deploy standar satu baris:": "Standard one-line deploy command:",
  "Error terminal terdeteksi": "Terminal error detected",
  "Error spesifik atau alamat relay tidak terdeteksi": "No specific error or relay URL detected",
  "Folder atau perintah deploy salah (memicu deteksi situs statis)": "Wrong directory or command (triggered static Pages detection)",
  "Paket gratis Cloudflare perlu migrasi SQLite Durable Object": "Cloudflare Free plan requires SQLite Durable Object migration",
  "Subdomain workers.dev Cloudflare belum diaktifkan": "Cloudflare workers.dev subdomain not enabled yet",
  "Belum masuk Cloudflare atau sesi kedaluwarsa": "Not logged in to Cloudflare or session expired",
  "File konfigurasi relay (wrangler.toml) tidak ada di folder saat ini": "Missing relay config (wrangler.toml) in current directory",
  "Terminal tidak bisa menghubungi API Cloudflare": "Terminal cannot reach Cloudflare API",
  "Deploy berhasil! Menguji koneksi secara langsung…": "Deploy succeeded! Running live connectivity test…",
  "Alamat relay terdeteksi, menguji koneksi secara langsung…": "Relay URL detected — running live connectivity test…",

  // Empty states, onboarding & shortcuts
  "Gagal membuat kode QR": "Failed to generate QR code",
  "Menyinkronkan kuota & status…": "Syncing quota & status…",
  "Menunggu konfirmasi": "Pending",
  "Ganti instan": "Instant",
  "Belum ada akun Muse.": "No Muse accounts yet.",
  "Klik \"Tambah akun\" di kanan atas untuk mulai.": 'Click "Add Account" in the top-right to get started.',
  "Tidak ada akun yang cocok.": "No matching accounts found.",
  "Belum ada grup.": "No group chats yet.",
  "Gabungkan beberapa akun Muse atau agent eksternal dalam satu grup kolaborasi.":
    "Bring multiple Muse accounts and external agents into one collaborative group chat.",
  "Daftar grup": "Group Chats",
  "untuk memunculkan autocomplete Skill.": "to trigger quick Skill autocomplete.",
  "Dalam satu aplikasi desktop,": "In one desktop app,",
  "Kelola banyak akun Muse sekaligus": "Command Multiple Muse Accounts",
  "Tinggalkan login berulang di browser dan Cookie yang tercampur. Setiap akun Meta Muse mendapat kontainer WebKit terpisah, Proxy khusus, dan pemantauan kuota, plus grup multi-akun dan ekstensi SKILL.md.":
    "No more repeated logins or cookie mix-ups. Every Meta Muse account runs in its own isolated container with dedicated proxy, live quota tracking, multi-account group chat, and SKILL.md support.",
  "Isolasi kontainer native": "Native Container Isolation",
  "Setiap akun punya WKWebsiteDataStore, Cookie, Proxy, dan zona waktu sendiri; ganti instan tanpa muat ulang dan tanpa tercampur.":
    "Dedicated storage, cookies, proxy, and timezone per account for instant switching.",
  "Grup kolaborasi multi-akun": "Multi-Account Group Chat",
  "Gabungkan beberapa Muse dan agent API/CLI eksternal dalam satu grup: diskusi paralel, alur tinjauan, dan pemilihan akun cerdas berdasarkan kuota.":
    "Collaborate across Muse accounts and external API/CLI agents with parallel, review pipeline, and quota-aware routing.",
  "Alur kerja Skill & plugin": "Skills & Plugins Workflow",
  "Kompatibel dengan SKILL.md standar, autocomplete Skill /slash di halaman, persetujuan izin tool otomatis, dan ekspor percakapan sekali klik.":
    "SKILL.md library, in-page /slash completion, auto-approve permissions, and Markdown export.",
  "Pintasan:": "Shortcuts:",
  "⌘1–9 ganti akun": "⌘1–9 Switch",
  "⌘[ / ] akun sebelum/sesudah": "⌘[ / ] Prev/Next",
  "⌘\\ sidebar": "⌘\\ Sidebar",
  "⌘\\\\ sidebar": "⌘\\ Sidebar",
  "Ctrl+1–9 ganti akun": "Ctrl+1–9 Switch",
  "Ctrl+[ / ] akun sebelum/sesudah": "Ctrl+[ / ] Prev/Next",
  "Ctrl+\\ sidebar": "Ctrl+\\ Sidebar",
  "Ctrl+\\\\ sidebar": "Ctrl+\\ Sidebar",

  // Group chat & skills & plugins
  "Gabungkan akun Muse yang terisolasi dengan API kompatibel OpenAI / agent CLI lokal dalam grup: diskusi paralel, pipeline tinjauan, estafet A2A, dan pemilihan akun otomatis berdasarkan kuota.":
    "Combine isolated Muse accounts with OpenAI-compatible API or local CLI agents for parallel discussions, review pipelines, A2A relay, and quota-aware routing.",
  "Tulis pertanyaan di bawah; sebut anggota tertentu, pakai \"@Muse pilih akun otomatis\" agar diarahkan berdasarkan sisa kuota, atau kirim ke semua anggota.":
    "Ask below — mention specific members, use @Muse for quota-aware auto-routing, or send to everyone.",
  "Mode kolaborasi": "Workflow",
  "Paralel": "Parallel",
  "Alur tinjauan": "Review",
  "Estafet A2A": "A2A Relay",
  "Batas estafet": "Max Hops",
  "@Semua anggota": "@Everyone",
  "Dari plugin": "From Plugin",
  "Preset bawaan:": "Built-in Presets:",
  "Folder:": "Directory:",
  "Tidak ada Skill yang cocok.": "No matching skills.",
  "Bawaan": "Built-in",
  "Kustom": "Custom",

  // Sync & Backup
  "Cadangan terenkripsi & sinkron cloud": "Encrypted Backup & Cloud Sync",
  "Semua Cookie akun, konfigurasi Proxy, riwayat grup, dan Skill/plugin dienkripsi end-to-end secara lokal dengan AES-256-GCM.":
    "All account cookies, proxies, group chats, skills, and plugins are encrypted locally with AES-256-GCM.",
  "Kata sandi hanya dipakai lokal untuk derivasi kunci PBKDF2-SHA256 dan enkripsi/dekripsi, tidak pernah diunggah. Impor digabung secara inkremental dan tidak menimpa data lokal.":
    "Passphrase is used locally for PBKDF2-SHA256 key derivation and never uploaded. Imports merge incrementally.",
  "Kata sandi enkripsi / dekripsi (min. 4 karakter)": "Encryption / Decryption Passphrase (min 4 chars)",
  "Kompatibel dengan layanan WebDAV standar seperti Jianguoyun, Nextcloud, AList/OpenList, dan NAS (HTTPS wajib untuk publik, HTTP untuk LAN).":
    "Compatible with Nextcloud, Jianguoyun, AList/OpenList, and NAS WebDAV (HTTPS required for public endpoints).",
  "Alamat folder WebDAV": "WebDAV Directory URL",
  "Nama pengguna": "Username",
  "Kata sandi aplikasi": "App Password",
  "Nama file sinkron": "Sync Filename",
  "Uji koneksi": "Test Connection",
  "Pilih file ekspor ekstensi lama": "Select legacy extension export",
  ", lalu migrasi semua akun dan sesi masuk ke kontainer desktop terpisah sekali klik.": "to migrate all accounts and sessions in one click.",

  // Mobile Relay modal
  "Mati": "Off",
  "Memulai server LAN…": "Starting LAN relay server…",
  "Aktifkan koneksi jarak jauh HP": "Enable Mobile Remote Connection",
  "Selama komputer menyala, pindai kode QR dengan browser HP untuk mengontrol semua akun Muse dan grup seperti aplikasi":
    "Scan the QR code on your phone to control all desktop Muse accounts and group chats over E2EE.",
  "LAN / Tailscale langsung": "LAN / Tailscale Direct",
  "Relay publik terenkripsi (4G/5G)": "Public E2EE Relay (4G/5G)",
  "Pindai dengan kamera HP (bisa ditambah ke layar utama)": "Scan with phone camera (Add to Home Screen for PWA)",
  "Salin tautan pairing": "Copy Pairing URL",
  "Pratinjau di browser ini": "Preview in Browser",
  "Setelah klik \"Aktifkan sekarang\" di atas, kode QR pairing LAN / Tailscale dibuat otomatis.":
    'Enable the toggle above to generate a LAN / Tailscale pairing QR code.',
  "Port listen": "Listen Port",
  "Terapkan port": "Apply Port",
  "HP dan komputer harus di Wi-Fi atau jaringan Tailscale yang sama":
    "Phone and computer must be on the same Wi-Fi or Tailscale network",
  "Alamat relay Cloudflare Worker (enkripsi end-to-end AES-256-GCM, server tidak melihat teks asli)":
    "Cloudflare Worker Relay URL (AES-256-GCM E2EE; server never sees plaintext)",
  "Simpan & hubungkan": "Save & Connect",
  "Lihat panduan deploy 1 menit": "View 1-min Deploy Guide",
  "🔧 Error deploy / belum yakin berhasil? Tempel output terminal untuk diagnosis sekali klik":
    "🔧 Deploy issue? Paste terminal output for instant diagnosis",
  "Mendeteksi error deploy umum otomatis, atau mengambil URL dan menguji koneksi":
    "Automatically detects common deploy errors or extracts URL and tests connectivity",
  "Diagnosis sekarang": "Diagnose",
  "Penyebab:": "Cause:",
  "Solusi:": "Fix:",
  "Salin perintah": "Copy Command",
  "Kode pairing terenkripsi end-to-end 4G / 5G": "4G / 5G Public E2EE Pairing QR",
  "Kunci enkripsi hanya ada di kode QR dan perangkat lokal; server relay hanya meneruskan teks terenkripsi.":
    "Encryption keys stay only in the QR code and your devices; relay only forwards ciphertext.",
  "Salin tautan pairing publik": "Copy Public Pairing URL",
  "Isi alamat relay Cloudflare Worker dan aktifkan layanan; kode QR pairing publik terenkripsi akan muncul di sini.":
    "Enter your Cloudflare Worker URL and enable relay to generate the public E2EE QR code.",
  "Reset kunci pairing": "Reset Pairing Secret",
  "Selesai": "Done",

  // Downloads & Update modals
  "Belum ada unduhan": "No downloads yet",
  "Unduhan · disimpan ke folder \"Unduhan\"": "Downloads · Saved to Downloads folder",
  "Kosongkan yang selesai": "Clear Finished",
  "Buka folder Unduhan": "Open Downloads Folder",
  "Pembaruan perangkat lunak · Muse Switcher": "Software Update · Muse Switcher",
  "⚠️ Pembaruan otomatis gagal (belum mulai ulang)": "⚠️ Auto-update failed (not restarted)",
  "Klik \"Coba lagi pembaruan otomatis\" di bawah untuk mencoba lagi lewat jalur kompatibel; jika jaringan tetap terbatas, klik \"Buka GitHub\" untuk mengunduh dan memasang manual.":
    'Click "Retry Update" below, or open GitHub Releases to download and install manually.',
  "Buka GitHub": "Open GitHub",
  "Nanti saja": "Later",
  "Mengerti": "Got It",

  // Account, Quick Prompts, Group, Agent, Skill, Plugin modals
  "Nama akun / alias (kosongkan untuk deteksi email otomatis)": "Account Alias (leave blank to auto-detect email)",
  "Email masuk terkait (terkunci setelah diubah, tidak ditimpa email kirim/terima di Muse)":
    "Login Email (locked once edited; won't be overwritten by in-app mail)",
  "Catatan (opsional)": "Notes (optional)",
  "Tag (opsional, pisahkan dengan koma)": "Tags (optional, comma-separated)",
  "Proxy khusus (opsional, HTTP / SOCKS5, mis. http://127.0.0.1:7890)":
    "Dedicated Proxy (optional, HTTP / SOCKS5, e.g. http://127.0.0.1:7890)",
  "Zona waktu kustom (opsional, mis. America/Los_Angeles, Asia/Jakarta)":
    "Custom Timezone (optional, e.g. America/Los_Angeles)",
  "Impor Cookie (opsional, array JSON / Netscape cookies.txt / header Cookie HTTP)":
    "Import Cookies (optional: JSON array / Netscape cookies.txt / HTTP Cookie header)",
  "Tips: jika Cookie .muse.ai dan .meta.com sama-sama ada, email asli bisa terdeteksi otomatis.":
    "Tip: Include both .muse.ai and .meta.com cookies to auto-detect account email.",
  "Kelola prompt cepat": "Manage Quick Prompts",
  "Belum ada prompt cepat; tambah di bawah.": "No quick prompts yet. Add one below.",
  "Isi prompt (klik kapsul untuk mengisi kotak input Muse, Shift+klik untuk langsung kirim)":
    "Prompt Content (click pill to insert, Shift+Click to send immediately)",
  "Nama grup": "Group Chat Name",
  "Pilih anggota grup (bisa banyak akun Muse dan agent API/CLI eksternal)":
    "Select Members (Muse accounts and external API/CLI agents)",
  "Belum ada akun atau agent eksternal yang bisa dipilih; tambah dulu.": "No accounts or external agents available yet.",
  "Simpan grup": "Save Group Chat",
  "Belum ada agent API eksternal atau CLI yang ditambahkan.": "No external API or CLI agents added yet.",
  "Kelola agent API eksternal / CLI lokal": "External API / Local CLI Agents",
  "Isi cepat:": "Quick Fill:",
  "Ollama lokal": "Ollama Local",
  "Jenis": "Type",
  "API kompatibel OpenAI": "OpenAI-Compatible API",
  "Tool CLI lokal": "Local CLI Tool",
  "Nama anggota": "Member Name",
  "Perintah CLI": "CLI Command",
  "Folder kerja (opsional)": "Working Directory (optional)",
  "Konteks latar bersama (tersinkron otomatis ke semua anggota grup)": "Shared Background Context (synced to all members)",
  "Ambil dari pustaka Skill global sekali klik:": "Attach from Global Skill Library:",
  "Grup ini belum punya Skill terpasang; klik tombol di atas untuk mengambil dari pustaka Skill.":
    "No skills attached to this group yet. Pick one above.",
  "Pengetahuan, Skill & peran grup": "Group Knowledge, Skills & Roles",
  "Konteks bersama": "Shared Context",
  "Peran anggota": "Member Roles",
  "Nama Skill": "Skill Name",
  "Kata pemicu Slash (/slug)": "Slash Trigger (/slug)",
  "Kategori": "Category",
  "Cakupan berlaku": "Scope",
  "Global (chat Muse + grup)": "Global (Muse + Group Chat)",
  "Hanya chat Muse": "Muse Chat Only",
  "Hanya grup": "Group Chat Only",
  "Deskripsi singkat": "Short Description",
  "Simpan Skill": "Save Skill",
  "Pasang plugin Muse kustom (manifest JSON)": "Install Custom Muse Plugin (JSON Manifest)",
  "Mendukung deklarasi": "Supports declaring",
  "dan": "and",
  "Isi contoh plugin": "Fill Example Plugin",
  "Verifikasi & pasang": "Validate & Install",
  "Jeda klik (milidetik)": "Click Cooldown (ms)",
  "Kata kunci berisiko tinggi tambahan untuk diblokir (pisahkan koma; jika cocok, tidak pernah diklik otomatis)":
    "Extra Dangerous Keywords (comma-separated, never auto-clicked)",
  "Interval pemeriksaan latar (menit, 0 = manual saja)": "Background Check Interval (minutes, 0 = manual)",
  "CSS kustom yang disisipkan ke halaman Muse": "Custom CSS Injected into Muse Pages",

  // Placeholders & Tooltips
  "Tulis pertanyaan grup (⌘/Ctrl + Enter untuk kirim, dukung @nama-anggota atau @Muse)…":
    "Ask the group (⌘/Ctrl + Enter to send, @member or @Muse)…",
  "Cari nama Skill / slug / kategori…": "Search skills by name / slug / category…",
  "Masukkan kata sandi kustom…": "Enter custom passphrase…",
  "Mis. https://dav.example.com/dav/muse-switcher/":
    "e.g. https://dav.example.com/dav/muse-switcher/",
  "Kosongkan untuk memakai aturan adapter Muse bawaan…": "Leave blank to use built-in Muse selectors…",
  "Mis.: wss://muse-switcher-relay.your-name.workers.dev":
    "e.g. wss://muse-switcher-relay.your-name.workers.dev",
  "Tempel seluruh pesan error terminal (mis. ✘ [ERROR] ...) atau URL hasil deploy di sini…":
    "Paste terminal error output or deployed Worker URL here…",
  "Mis. Muse utama / work@gmail.com": "e.g. Primary Muse / work@gmail.com",
  "Kosongkan untuk deteksi ulang otomatis dari Pusat Akun Meta": "Leave blank to auto-detect from Meta Account Center",
  "Mis.: langganan Plus / akun cadangan": "e.g. Pro account / backup",
  "Mis.: utama, riset, cadangan gratis": "e.g. primary, research, backup",
  "Kosongkan untuk mengikuti Proxy sistem": "Leave blank to follow system proxy",
  "Kosongkan untuk mengikuti zona waktu sistem": "Leave blank to follow system timezone",
  "Tempel Cookie muse.ai (dan meta.com bila ada); domain lain difilter otomatis…":
    "Paste muse.ai (and optional meta.com) cookies; other domains are filtered out…",
  "Mis.: terjemahkan ke Inggris / buat laporan mingguan": "e.g. Translate to English / Weekly Summary",
  "Masukkan prompt lengkap…": "Enter full prompt text…",
  "Mis.: grup tinjauan arsitektur / grup diskusi Muse": "e.g. Architecture Review / Muse Squad",
  "Mis. DeepSeek / Claude-Code": "e.g. DeepSeek / Claude Code",
  "Masukkan latar proyek, batasan tujuan, atau kesimpulan diskusi yang sudah disematkan…":
    "Enter project context, constraints, or pinned conclusions…",
  "Mis.: arsitek senior / auditor keamanan / manajer produk":
    "e.g. Principal Architect / Security Auditor / PM",
  "Mis.: tinjauan keamanan kode": "e.g. Code Security Review",
  "Mis.: sec-review": "e.g. sec-review",
  "Teknik / riset / menulis": "Engineering / Research / Writing",
  "Jelaskan fungsi Skill ini dalam satu kalimat": "One-line summary of what this skill does",
  "Masukkan prompt atau instruksi alur kerja terperinci…": "Enter detailed prompt or workflow instructions…",
  "Tempel manifest plugin JSON…": "Paste plugin manifest JSON…",
  "Mis.: drop table, lingkungan produksi, format": "e.g. drop table, production, format",
  "Lihat progres & file unduhan": "View downloads & files",
  "Lihat file unduhan terbaru": "View recent downloads",
  "Sudah siap di latar; klik untuk ganti instan": "Warm in background — click for instant switch",
  "Tersemat": "Pinned",
  "Pengaturan akun / tag / Proxy / Cookie": "Account settings / tags / proxy / cookies",
  "Klik untuk langsung beralih ke akun itu dan menangani konfirmasi": "Click to open this account and review approval",
  "Hapus grup": "Delete group chat",
  "Isi ke kotak chat Muse saat ini": "Insert into active Muse composer",
  "Ekspor SKILL.md": "Export SKILL.md",
  "Ekspor JSON plugin": "Export Plugin JSON",
  "Copot plugin": "Uninstall Plugin",
  "Langsung batalkan kode QR lama dan HP yang sudah terhubung": "Immediately revoke old QR codes and paired phones",
  "Lepas": "Remove",
  "Maks. 3 (lebih lancar)": "Up to 3 (Faster Switch)",
  "Maks. 8 (semua siap)": "Up to 8 (Keep All Warm)",
  "Akun latar tidur senyap (kurangi risiko IP yang sama)": "Hibernate & Auto-Reclaim Idle Background Accounts",
  "Setelah beralih, koneksi panjang dan heartbeat akun tersembunyi dijeda otomatis untuk mengurangi aktivitas bersamaan di jaringan yang sama serta menghemat memori dan baterai; saat kembali, pulih otomatis tanpa terasa.":
    "Suspends background connections after switching away and automatically unloads idle WebViews after 4 min to save RAM and battery (sessions stay saved on disk).",
  "Pengingat tugas latar selesai & izin (notifikasi sistem macOS)": "Background Completion & Approval Notifications",
  "Pengingat tugas latar selesai & izin (notifikasi sistem)": "Background Completion & Approval Notifications",
  "Kirim notifikasi sistem saat akun Muse di latar atau diminimalkan selesai membalas atau menunggu konfirmasi izin; klik untuk langsung ke akun itu.":
    "Send a desktop notification when a background account finishes replying or requests tool approval.",
  "Minimalkan ke tray sistem saat jendela ditutup": "Minimize to System Tray on Close",
  "Pertahankan pintasan menu bar dan status jaga-aktif di latar.": "Keep menu bar / tray shortcut active when closing the window.",
  "Interval jaga-aktif senyap / pemeriksaan kuota di latar": "Background Quota & Keep-Alive Interval",
  "Periksa kuota akun dan status sesi secara senyap sesuai interval.": "Silently refresh account quota and session status on this interval.",
  "Bebaskan memori latar sekarang": "Free Background Memory",
  "Bongkar semua proses WebView latar yang tidak ditampilkan sekarang untuk membebaskan memori (sesi masuk dan Cookie tetap tersimpan utuh di disk lokal).":
    "Immediately unload all hidden background WebView processes to reclaim RAM (login sessions & cookies remain persisted on disk).",
  "Bebaskan memori": "Free RAM",
  "Pintasan global untuk menampilkan": "Global Show/Hide Shortcut",
  "Pintasan": "Shortcut",
  "Tampilan & personalisasi": "Appearance & Personalization",
  "Warna tema dinamis dari avatar": "Dynamic Avatar Accent",
  "Jika aktif, warna aksen diambil dari avatar akun terpilih (default mati, mempertahankan nuansa biru-putih/gelap native).":
    "Subtly adapt the accent color from the active account avatar (off by default).",
  "Folder data & adapter lanjutan": "Data Directory & Site Adapters",
  "Folder data lokal": "Local Data Directory",
  "Folder Skill": "Skills Directory",
  "Override selector situs (lanjutan)": "Site Adapter Overrides (Advanced)",
  "Simpan override": "Save Overrides",
  "Kembalikan default": "Reset Defaults",
  "Tampilan & bahasa": "Appearance & Language",
  "Privasi & keamanan": "Privacy & Security",
  "Setiap 15 menit": "Every 15 min",
  "Setiap 30 menit": "Every 30 min",
  "Setiap 60 menit": "Every 60 min",
  "Setiap 2 jam": "Every 2 hours",
  "Matikan pemeriksaan berkala": "Disabled",

  // Group chat, skills, plugins, sync
  "Buat grup kolaborasi Muse multi-akun": "Create a Multi-Account Muse Group Chat",
  "Buat grup": "Create Group Chat",
  "Pustaka Skill (kompatibel SKILL.md)": "Skill Library (SKILL.md Compatible)",
  "Kelola plugin Muse": "Muse Plugins",
  "Cadangan terenkripsi & sinkron antar-perangkat": "Encrypted Backup & Cross-Device Sync",
  "Ekspor cadangan terenkripsi": "Export Encrypted Backup",
  "Impor cadangan terenkripsi": "Import Encrypted Backup",
  "Simpan konfigurasi": "Save Config",
  "Batal": "Cancel",
  "OK": "Confirm",
  "Simpan": "Save",
  "Tutup": "Close",
  "Hapus": "Delete",
  "Edit": "Edit",
  "Muat ulang": "Refresh",
  "Baru": "New",
  "Impor": "Import",
  "Kosongkan": "Clear",
  "Aktifkan": "Enabled",
  "Nonaktif": "Disabled",
  "Aktif": "Enabled",
  "Kirim": "Send",
  "Coba lagi": "Retry",
  "Salin": "Copy",
  "Relay HP (Muse Relay)": "Mobile Relay (Muse Relay)",
  "Berhenti": "Stopped",
  "Berjalan": "Running",
  "Semua anggota": "All Members",
  "Diskusi paralel": "Parallel",
  "Pipeline tinjauan": "Review Pipeline",
  "Topik baru": "New Topic",
  "Agent eksternal": "External Agents",
  "Tambah agent eksternal": "Add External Agent",
  "Impor .md lokal": "Import .md",
  "Pindai folder": "Scan Folder",
  "Sinkron antar-akun": "Cross-Account Sync",
  "Pustaka Skill": "Skills",
  "Plugin": "Plugins",
  "Bebaskan memori kontainer latar": "Free Background WebView Memory",
};

const REGEX_RULES: Array<[RegExp, string]> = [
  [/^Versi saat ini:?\s*v([\d.]+)$/, "Current v$1"],
  [/^Terbaru\s*v([\d.]+)$/, "Latest v$1"],
  [/^Versi baru v([\d.]+)$/, "New v$1"],
  [/^Installer ±\s*(.+)$/, "Installer ~$1"],
  [/^Pengetahuan & Skill\s*\((\d+)\)$/, "Knowledge & Skills ($1)"],
  [/^Skill grup\s*\((\d+)\)$/, "Group Skills ($1)"],
  [/^Atur plugin:\s*(.+)$/, "Configure Plugin: $1"],
  [/^●\s*Server LAN berjalan\s*\(port\s*(\d+)\)$/, "● LAN Relay Running (Port $1)"],
  [/^● Relay publik terenkripsi terhubung · (\d+) HP online$/, "● Public E2EE Relay Connected · $1 phone(s) online"],
  [/^Ada (\d+) akun menunggu konfirmasi; lebarkan sidebar untuk melihat$/, "$1 account(s) awaiting approval; expand sidebar to view"],
  [/^(\d+) akun menunggu konfirmasi:\s*(.+)$/, "$1 account(s) awaiting approval: $2"],
  [/^(\d+) akun menunggu konfirmasi\/persetujuan$/, "$1 account(s) awaiting approval"],
  [/^"(.+)" menunggu konfirmasi \/ persetujuan$/, '"$1" awaiting approval'],
  [/^(\d+) anggota$/, "$1 members"],
  [/^(\d+) lompatan$/, "$1 hops"],
  [/^(\d+) pesan\s*·\s*(\d+) Skill aktif$/, "$1 messages · $2 skills enabled"],
  [/^(\d+) pesan\s*·\s*(.+)$/, "$1 messages · $2"],
  [/^(\d+) Skill aktif$/, "$1 skills enabled"],
  [/^(\d+) Skill$/, "$1 skills"],
  [/^(\d+) grup\s*·\s*(\d+) anggota eksternal$/, "$1 groups · $2 external"],
  [/^(\d+) file$/, "$1 file(s)"],
  [/^Tersimpan (\d+)$/, "Saved $1"],
  [/^Setiap (\d+) menit$/, "Every $1 min"],
  [/^Pilih otomatis:\s*(.+)$/, "Auto-route: $1"],
  [/^Sudah versi terbaru\s*\(?v?([\d.]+)\)?$/, "You're up to date (v$1)"],
  [/^Versi baru v?([\d.]+)\s+.*$/, "New version v$1 available"],
  [/^Memperbarui ke v?([\d.]+).*$/, "Updating to v$1, app will restart automatically…"],
  [/^Kuota & status semua (\d+) akun tersinkron$/, "Synced quota & status for all $1 account(s)"],
  [/^Sesi lama dibersihkan dan (\d+) Cookie diimpor untuk "(.+)"$/, 'Cleared session and imported $1 cookies for "$2"'],
  [/^Akun "(.+)" dihapus$/, 'Deleted account "$1"'],
  [/^Sesi "(.+)" dibersihkan, silakan masuk lagi$/, 'Cleared session for "$1" — please sign in again'],
  [/^(\d+) Cookie disalin \(([^)]+)\)$/, "Copied $1 cookies ($2)"],
  [/^Beralih ke akun kuota terbanyak "(.+)"$/, 'Switched to best-quota account "$1"'],
  [/^Beralih ke "(.+)" dan konteks percakapan terakhir diisi ke kotak input.*$/, 'Switched to "$1" and inserted recent context into composer'],
  [/^Prompt cepat "(.+)" tersimpan$/, 'Saved quick prompt "$1"'],
  [/^(\d+) percakapan diekspor ke (.+)$/, "Exported $1 messages to $2"],
  [/^(\d+) file SKILL\.md diimpor$/, "Imported $1 SKILL.md file(s)"],
  [/^"(.+)" dipasang ke grup "(.+)"$/, 'Attached "$1" to group "$2"'],
  [/^Konfigurasi plugin "(.+)" tersimpan$/, 'Saved plugin "$1" configuration'],
  [/^Plugin "(.+)" terpasang$/, 'Installed plugin "$1"'],
  [/^Plugin "(.+)" diekspor$/, 'Exported plugin "$1"'],
  [/^Plugin "(.+)" dicopot$/, 'Uninstalled plugin "$1"'],
  [/^Webhook "(.+)" berhasil$/, 'Webhook "$1" succeeded'],
  [/^(\d+) akun diekspor terenkripsi$/, "Encrypted & exported $1 account(s)"],
  [/^Impor selesai: (\d+) akun baru, (\d+) Skill baru$/, "Import complete: +$1 account(s), +$2 skill(s)"],
  [/^Impor dari HP selesai: (\d+) masuk, (\d+) ditimpa, (\d+) dilewati, (\d+) gagal\.(.*)$/, "Phone import done: $1 added, $2 overwritten, $3 skipped, $4 failed.$5"],
  [/^Impor dari HP: (\d+) masuk, (\d+) ditimpa, (\d+) dilewati, (\d+) gagal$/, "Phone import: $1 added, $2 overwritten, $3 skipped, $4 failed"],
  [/^(.+): masuk · (\d+) cookie terpasang$/, "$1: added · $2 cookies installed"],
  [/^(.+): ditimpa · (\d+) cookie terpasang$/, "$1: overwritten · $2 cookies installed"],
  [/^(.+): masuk · tanpa cookie · (.+)$/, "$1: added · no cookies · $2"],
  [/^(.+): ditimpa · tanpa cookie · (.+)$/, "$1: overwritten · no cookies · $2"],
  [/^(.+): dilewati · (.+)$/, "$1: skipped · $2"],
  [/^(.+): gagal · (.+)$/, "$1: failed · $2"],
  [/^(\d+) akun Muse dimigrasi dari ekstensi Chrome lama$/, "Migrated $1 Muse account(s) from legacy Chrome extension"],
  [/^(\d+) akun diunggah terenkripsi ke WebDAV$/, "Encrypted & uploaded $1 account(s) to WebDAV"],
  [/^Tarik & gabung WebDAV selesai: (\d+) akun baru$/, "WebDAV pull complete: +$1 account(s)"],
  [/^Memeriksa pembaruan.*$/, "Checking for updates…"],
  [/^Pemeriksaan pembaruan gagal:\s*(.+)$/, "Update check failed: $1"],
  [/^Pemeriksaan gagal:\s*(.+)$/, "Check failed: $1"],
  [/^Unduhan gagal:\s*(.+)$/, "Download failed: $1"],
  [/^(.+) · mengunduh…$/, "$1 · downloading…"],
  [/^Tersimpan · (.+)$/, "Saved · $1"],
  [/^Memperbarui (\d+)%$/, "Updating $1%"],
  [/^Sisa (\d+) hari$/, "$1d left"],
  [/^Sisa (\d+) jam$/, "$1h left"],
  [/^(\d+) hari$/, "$1d"],
  [/^(\d+) jam$/, "$1h"],
  [/^Gratis\s*[·•]?\s*(\d+)%$/, "Free $1%"],
  [/^Pro\s*[·•]?\s*(\d+)%$/, "Pro $1%"],
  [/^Dasar\s*[·•]?\s*(\d+)%$/, "Basic $1%"],
  [/^Tim\s*[·•]?\s*(\d+)%$/, "Team $1%"],
  [/^Tambahan (\d+)%$/, "Extra $1%"],
  [/^Terpakai (\d+)%$/, "$1% used"],
  [/^Terpakai (\d+)%\s*\(sisa ([^)]+)\)$/, "$1% used ($2 left)"],
  [/^Reset batas mingguan:\s*(.+)$/, "Weekly reset: $1"],
  [/^Kuota dasar penuh\s*·\s*tambahan (\d+)%$/, "Base full · Extra $1%"],
  [/^(\d+) akun\s*·\s*(\d+) (?:siap|sudah dipanaskan)$/, "$1 accounts · $2 warm"],
  [/^(\d+) akun$/, "$1 accounts"],
  [/^⌘1-9 ganti akun$/, "⌘1-9 Switch"],
  [/^Ctrl\+1-9 ganti akun$/, "Ctrl+1-9 Switch"],
  [/^Memuat kontainer sesi Muse terpisah untuk "(.+)"…$/, 'Loading isolated Muse workspace for "$1"…'],
  [/^Memori (\d+) kontainer latar dibebaskan$/, "Freed $1 background WebView(s)"],
  [/^Tidak ada kontainer latar yang bisa dibebaskan$/, "No idle background WebViews to free"],
  [/^Skill preset "(.+)" ditambahkan$/, 'Added preset skill "$1"'],
  [/^Skill "(.+)" diisi ke kedua akun kiri-kanan$/, 'Inserted skill "$1" into both split panes'],
  [/^Skill "(.+)" diisi ke kotak input Muse$/, 'Inserted skill "$1" into composer'],
  [/^"(.+)" terkirim ke kedua akun kiri-kanan$/, 'Sent "$1" to both split panes'],
  [/^"(.+)" diisi ke kedua akun kiri-kanan$/, 'Inserted "$1" into both split panes'],
  [/^"(.+)" terkirim$/, 'Sent "$1"'],
  [/^"(.+)" diisi ke kotak input Muse$/, 'Inserted "$1" into composer'],
  [/^VPN Kanada nyala · (.+)$/, "Canada VPN on · $1"],
  [/^VPN Kanada nyala$/, "Canada VPN on"],
  [/^VPN Config nyala · (.+)$/, "Config VPN on · $1"],
  [/^VPN Config nyala$/, "Config VPN on"],
  [/^Diekspor:?\s*(.+)$/, "Exported $1"],
];

const ID_MONTHS: Record<string, string> = {
  jan: "Jan", januari: "Jan", feb: "Feb", februari: "Feb", mar: "Mar", maret: "Mar",
  apr: "Apr", april: "Apr", mei: "May", jun: "Jun", juni: "Jun", jul: "Jul", juli: "Jul",
  agu: "Aug", agustus: "Aug", sep: "Sep", september: "Sep", okt: "Oct", oktober: "Oct",
  nov: "Nov", november: "Nov", des: "Dec", desember: "Dec",
};

function localizeEmbeddedUnits(text: string): string {
  let out = text;
  // Dates like "16 Des" / "16 Desember" -> "Dec 16"
  out = out.replace(
    /\b(\d{1,2})\s+(Januari|Februari|Maret|April|Mei|Juni|Juli|Agustus|September|Oktober|November|Desember|Jan|Feb|Mar|Apr|Jun|Jul|Agu|Sep|Okt|Nov|Des)\b/g,
    (_m, day, mon) => `${ID_MONTHS[String(mon).toLowerCase()] || mon} ${day}`
  );
  // Token counts like "26,5 miliar token" -> "26.5B tokens", "1,2 juta token" -> "1.2M tokens",
  // "500 ribu token" -> "500K tokens", "500 token" -> "500 tokens"
  const num = (s: string) => s.replace(",", ".");
  out = out.replace(/([\d.,]+)\s*miliar\s*token/g, (_m, n) => `${num(n)}B tokens`);
  out = out.replace(/([\d.,]+)\s*juta\s*token/g, (_m, n) => `${num(n)}M tokens`);
  out = out.replace(/([\d.,]+)\s*ribu\s*token/g, (_m, n) => `${num(n)}K tokens`);
  out = out.replace(/([\d.,]+)\s*token\b/g, (_m, n) => `${num(n)} tokens`);
  out = out
    .replace(/\bBesok\b/g, "Tomorrow")
    .replace(/\bbesok\b/g, "tomorrow")
    .replace(/\bHari ini\b/g, "Today")
    .replace(/\bhari ini\b/g, "today");
  // Embedded durations captured by a regex rule, e.g. "(sisa 3 hari)" -> "(3d left)"
  out = out.replace(/(\d+) hari\b/g, "$1d").replace(/(\d+) jam\b/g, "$1h");
  return out;
}

export function translateZhToEn(raw: string): string {
  if (!raw) return raw;
  const trimmed = raw.trim();
  if (!trimmed) return raw;

  const exact = EXACT_PHRASES[trimmed];
  if (exact) {
    return raw.replace(trimmed, exact);
  }
  for (const [pattern, replacement] of REGEX_RULES) {
    if (pattern.test(trimmed)) {
      const replaced = localizeEmbeddedUnits(trimmed.replace(pattern, replacement));
      return raw.replace(trimmed, replaced);
    }
  }
  const unitPass = localizeEmbeddedUnits(trimmed);
  if (unitPass !== trimmed) {
    return raw.replace(trimmed, unitPass);
  }
  return raw;
}

const SKIP_TAGS = new Set(["SCRIPT", "STYLE", "TEXTAREA", "CODE", "PRE"]);

export function pickLocalizedReleaseNotes(raw: string, lang: "id-ID" | "en-US"): string {
  const text = (raw || "").trim();
  if (!text) return "";
  const enMatch = text.match(/(?:^|\n)#{1,3}\s*English\s*\n([\s\S]*?)(?=\n#{1,3}\s|$)/i);
  const idMatch = text.match(/(?:^|\n)#{1,3}\s*(?:Bahasa Indonesia|Indonesia)\s*\n([\s\S]*?)(?=\n#{1,3}\s|$)/i);
  if (lang === "en-US" && enMatch?.[1]?.trim()) return enMatch[1].trim();
  if (lang === "id-ID" && idMatch?.[1]?.trim()) return idMatch[1].trim();
  return text;
}

export function applyEnglishDomPass(root: HTMLElement): void {
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
  let node: Node | null = walker.nextNode();
  while (node) {
    const parent = node.parentElement;
    if (parent && !SKIP_TAGS.has(parent.tagName) && !parent.closest('[data-no-i18n="1"]')) {
      const val = node.nodeValue;
      if (val && val.trim()) {
        const next = translateZhToEn(val);
        if (next !== val) node.nodeValue = next;
      }
    }
    node = walker.nextNode();
  }

  root.querySelectorAll<HTMLElement>("[placeholder], [title]").forEach((el) => {
    if (el.closest('[data-no-i18n="1"]')) return;
    const ph = el.getAttribute("placeholder");
    if (ph) {
      const next = translateZhToEn(ph);
      if (next !== ph) el.setAttribute("placeholder", next);
    }
    const title = el.getAttribute("title");
    if (title) {
      const next = translateZhToEn(title);
      if (next !== title) el.setAttribute("title", next);
    }
  });
}
