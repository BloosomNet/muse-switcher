// Muse Switcher Sync Worker
//
// Server sinkronisasi ini sengaja "buta": klien tidak pernah mengirim kata
// sandi polos atau cookie polos. Klien mengirim authKey (hasil PBKDF2 di
// perangkat, lihat README) untuk daftar/masuk, dan envelope cadangan
// terenkripsi (format muse-switcher-backup-v1) yang diperlakukan server
// sebagai data opaque: tidak didekripsi, tidak diurai isinya, tidak dicatat
// ke log. Yang disimpan server hanya hash SHA-256 dari authKey dan token.

const USERNAME_RE = /^[a-zA-Z0-9._-]{3,64}$/;
const HEX_64_RE = /^[0-9a-fA-F]{64}$/;
const ENVELOPE_FORMAT = "muse-switcher-backup-v1";

const MAX_BLOB_BODY_BYTES = 2 * 1024 * 1024; // 2 MB untuk PUT /api/blob
const MAX_AUTH_BODY_BYTES = 16 * 1024; // register/login jauh lebih kecil
const TOKEN_TTL_SECONDS = 30 * 24 * 60 * 60; // token berlaku 30 hari
const RATE_LIMIT_MAX = 20; // percobaan register+login ...
const RATE_LIMIT_WINDOW_MS = 10 * 60 * 1000; // ... per 10 menit per IP+username

const CORS_HEADERS = {
  // Token dikirim lewat header Authorization (bukan cookie), jadi origin
  // boleh terbuka untuk aplikasi PC/HP/WebView mana pun.
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, PUT, DELETE, OPTIONS",
  "Access-Control-Allow-Headers": "Authorization, Content-Type",
  "Access-Control-Max-Age": "86400",
};

function jsonResponse(status, body, extraHeaders = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      ...CORS_HEADERS,
      ...extraHeaders,
    },
  });
}

function errorResponse(status, message, extra = {}, extraHeaders = {}) {
  return jsonResponse(status, { error: message, ...extra }, extraHeaders);
}

const unauthorizedSession = () =>
  errorResponse(401, "Sesi tidak valid atau sudah kedaluwarsa. Silakan masuk lagi.");

// --- Util hash / acak (Web Crypto, jalan di Workers dan Node >= 18) ---

async function sha256Hex(text) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function randomHex32() {
  const bytes = new Uint8Array(32);
  crypto.getRandomValues(bytes);
  return [...bytes].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function timingSafeEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string" || a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

// --- Kunci KV ---
// user:<usernameLower>  -> { username, authKeyHash, createdAtMs, tokenHashes[] }
// blob:<usernameLower>  -> { version, envelope|null, updatedAtMs }
// token:<sha256(token)> -> { usernameLower, createdAtMs, expiresAtMs }
// rl:<sha256(ip|user)>  -> { count, windowStartMs }

const userKey = (usernameLower) => `user:${usernameLower}`;
const blobKey = (usernameLower) => `blob:${usernameLower}`;
const tokenKey = (tokenHash) => `token:${tokenHash}`;

async function kvGetJson(kv, key) {
  const raw = await kv.get(key);
  if (raw == null) return null;
  try {
    return JSON.parse(raw);
  } catch {
    return null;
  }
}

async function kvPutJson(kv, key, value, options) {
  await kv.put(key, JSON.stringify(value), options);
}

// --- Body JSON dengan batas ukuran ---

async function readJsonBody(request, maxBytes) {
  const declared = Number(request.headers.get("content-length") || 0);
  if (declared > maxBytes) return { tooLarge: true };
  const buffer = await request.arrayBuffer();
  if (buffer.byteLength > maxBytes) return { tooLarge: true };
  if (buffer.byteLength === 0) return { body: null };
  try {
    return { body: JSON.parse(new TextDecoder().decode(buffer)) };
  } catch {
    return { invalid: true };
  }
}

// --- Rate limit register/login: counter KV, jendela tetap 10 menit ---
// KV tidak atomik dan konsisten akhirnya, jadi ini pembatas best-effort
// untuk menahan tebakan kata sandi, bukan penghitung yang presisi mutlak.

async function checkRateLimit(kv, request, usernameLower) {
  const ip =
    request.headers.get("cf-connecting-ip") ||
    (request.headers.get("x-forwarded-for") || "").split(",")[0].trim() ||
    "unknown";
  const key = `rl:${await sha256Hex(`${ip}\n${usernameLower}`)}`;
  const now = Date.now();
  const current = await kvGetJson(kv, key);
  if (!current || now - current.windowStartMs >= RATE_LIMIT_WINDOW_MS) {
    await kvPutJson(
      kv,
      key,
      { count: 1, windowStartMs: now },
      { expirationTtl: Math.ceil(RATE_LIMIT_WINDOW_MS / 1000) }
    );
    return { allowed: true };
  }
  if (current.count >= RATE_LIMIT_MAX) {
    const retryAfterSeconds = Math.max(
      1,
      Math.ceil((current.windowStartMs + RATE_LIMIT_WINDOW_MS - now) / 1000)
    );
    return { allowed: false, retryAfterSeconds };
  }
  current.count += 1;
  await kvPutJson(kv, key, current, {
    expirationTtl: Math.max(
      60,
      Math.ceil((current.windowStartMs + RATE_LIMIT_WINDOW_MS - now) / 1000)
    ),
  });
  return { allowed: true };
}

function rateLimitedResponse(retryAfterSeconds) {
  return errorResponse(
    429,
    "Terlalu banyak percobaan. Tunggu beberapa menit lalu coba lagi.",
    { retryAfterSeconds },
    { "Retry-After": String(retryAfterSeconds) }
  );
}

// --- Token sesi ---

async function issueToken(kv, user, usernameLower) {
  const token = randomHex32(); // 32 byte acak, hex 64 karakter
  const tokenHash = await sha256Hex(token);
  const now = Date.now();
  await kvPutJson(
    kv,
    tokenKey(tokenHash),
    { usernameLower, createdAtMs: now, expiresAtMs: now + TOKEN_TTL_SECONDS * 1000 },
    { expirationTtl: TOKEN_TTL_SECONDS }
  );
  // Indeks hash token di record user supaya DELETE /api/account bisa
  // mencabut semua sesi (semua perangkat), bukan cuma token yang dipakai.
  user.tokenHashes = [...(user.tokenHashes || []), tokenHash];
  await kvPutJson(kv, userKey(usernameLower), user);
  return token;
}

async function authenticate(kv, request) {
  const header = request.headers.get("authorization") || "";
  const match = /^Bearer ([0-9a-fA-F]{64})$/.exec(header.trim());
  if (!match) return null;
  const tokenHash = await sha256Hex(match[1].toLowerCase());
  const session = await kvGetJson(kv, tokenKey(tokenHash));
  if (!session || typeof session.usernameLower !== "string") return null;
  if (typeof session.expiresAtMs !== "number" || session.expiresAtMs <= Date.now()) {
    await kv.delete(tokenKey(tokenHash));
    return null;
  }
  const user = await kvGetJson(kv, userKey(session.usernameLower));
  if (!user) {
    await kv.delete(tokenKey(tokenHash));
    return null;
  }
  return { user, usernameLower: session.usernameLower, tokenHash };
}

async function getBlobRecord(kv, usernameLower) {
  const blob = await kvGetJson(kv, blobKey(usernameLower));
  if (!blob || typeof blob.version !== "number") {
    return { version: 0, envelope: null, updatedAtMs: 0 };
  }
  return {
    version: blob.version,
    envelope: blob.envelope ?? null,
    updatedAtMs: typeof blob.updatedAtMs === "number" ? blob.updatedAtMs : 0,
  };
}

// --- Handler per endpoint ---

async function handleRegister(kv, request) {
  const { body, invalid, tooLarge } = await readJsonBody(request, MAX_AUTH_BODY_BYTES);
  if (tooLarge) return errorResponse(413, "Isi permintaan terlalu besar.");
  if (invalid || !body || typeof body !== "object") {
    return errorResponse(400, "Isi permintaan harus JSON yang valid.");
  }
  const { username, authKey } = body;
  if (typeof username !== "string" || !USERNAME_RE.test(username)) {
    return errorResponse(
      400,
      "Nama pengguna harus 3-64 karakter: huruf, angka, titik, garis bawah, atau tanda hubung."
    );
  }
  if (typeof authKey !== "string" || !HEX_64_RE.test(authKey)) {
    return errorResponse(400, "authKey tidak valid.");
  }
  const usernameLower = username.toLowerCase();
  const limit = await checkRateLimit(kv, request, usernameLower);
  if (!limit.allowed) return rateLimitedResponse(limit.retryAfterSeconds);

  const existing = await kvGetJson(kv, userKey(usernameLower));
  if (existing) return errorResponse(409, "Nama pengguna sudah dipakai.");

  const user = {
    username,
    // Hanya hash-nya yang disimpan. authKey dinormalisasi huruf kecil dulu
    // supaya hex huruf besar/kecil dari klien mana pun menghasilkan hash sama.
    authKeyHash: await sha256Hex(authKey.toLowerCase()),
    createdAtMs: Date.now(),
    tokenHashes: [],
  };
  await kvPutJson(kv, userKey(usernameLower), user);
  await kvPutJson(kv, blobKey(usernameLower), { version: 0, envelope: null, updatedAtMs: 0 });
  const token = await issueToken(kv, user, usernameLower);
  return jsonResponse(201, { token, username: user.username });
}

async function handleLogin(kv, request) {
  const { body, invalid, tooLarge } = await readJsonBody(request, MAX_AUTH_BODY_BYTES);
  if (tooLarge) return errorResponse(413, "Isi permintaan terlalu besar.");
  if (invalid || !body || typeof body !== "object") {
    return errorResponse(400, "Isi permintaan harus JSON yang valid.");
  }
  const { username, authKey } = body;
  if (typeof username !== "string" || typeof authKey !== "string") {
    return errorResponse(400, "Isi permintaan harus JSON yang valid.");
  }
  const usernameLower = username.toLowerCase();
  const limit = await checkRateLimit(kv, request, usernameLower);
  if (!limit.allowed) return rateLimitedResponse(limit.retryAfterSeconds);

  // Pesan generik yang sama untuk username tidak ada, format salah, maupun
  // authKey salah, supaya respons tidak membocorkan username mana yang ada.
  const generic401 = () => errorResponse(401, "Nama pengguna atau kata sandi salah.");
  if (!USERNAME_RE.test(username) || !HEX_64_RE.test(authKey)) return generic401();

  const user = await kvGetJson(kv, userKey(usernameLower));
  const candidateHash = await sha256Hex(authKey.toLowerCase());
  const storedHash = user?.authKeyHash || "0".repeat(64);
  if (!user || !timingSafeEqual(candidateHash, storedHash)) return generic401();

  const token = await issueToken(kv, user, usernameLower);
  const blob = await getBlobRecord(kv, usernameLower);
  return jsonResponse(200, { token, username: user.username, version: blob.version });
}

async function handleGetBlob(kv, request) {
  const auth = await authenticate(kv, request);
  if (!auth) return unauthorizedSession();
  const blob = await getBlobRecord(kv, auth.usernameLower);
  return jsonResponse(200, {
    version: blob.version,
    envelope: blob.envelope,
    updatedAtMs: blob.updatedAtMs,
  });
}

async function handlePutBlob(kv, request) {
  const auth = await authenticate(kv, request);
  if (!auth) return unauthorizedSession();
  const { body, invalid, tooLarge } = await readJsonBody(request, MAX_BLOB_BODY_BYTES);
  if (tooLarge) return errorResponse(413, "Data sinkronisasi terlalu besar (maksimal 2 MB).");
  if (invalid || !body || typeof body !== "object") {
    return errorResponse(400, "Isi permintaan harus JSON yang valid.");
  }
  const { baseVersion, envelope } = body;
  if (!Number.isInteger(baseVersion) || baseVersion < 0) {
    return errorResponse(400, "baseVersion harus bilangan bulat 0 atau lebih.");
  }
  if (
    !envelope ||
    typeof envelope !== "object" ||
    Array.isArray(envelope) ||
    envelope.format !== ENVELOPE_FORMAT
  ) {
    return errorResponse(400, `Envelope harus berformat ${ENVELOPE_FORMAT}.`);
  }
  // Selain field format, envelope opaque: server tidak memeriksa, mengurai,
  // atau mencatat isinya. Enkripsi/dekripsi sepenuhnya urusan klien.
  const current = await getBlobRecord(kv, auth.usernameLower);
  if (baseVersion !== current.version) {
    return errorResponse(
      409,
      "Data di server sudah berubah. Ambil versi terbaru dulu, lalu coba lagi.",
      { version: current.version }
    );
  }
  const next = { version: current.version + 1, envelope, updatedAtMs: Date.now() };
  await kvPutJson(kv, blobKey(auth.usernameLower), next);
  return jsonResponse(200, { version: next.version, updatedAtMs: next.updatedAtMs });
}

async function handleDeleteAccount(kv, request) {
  const auth = await authenticate(kv, request);
  if (!auth) return unauthorizedSession();
  const tokenHashes = new Set([...(auth.user.tokenHashes || []), auth.tokenHash]);
  await Promise.all([
    kv.delete(userKey(auth.usernameLower)),
    kv.delete(blobKey(auth.usernameLower)),
    ...[...tokenHashes].map((hash) => kv.delete(tokenKey(hash))),
  ]);
  return jsonResponse(200, { ok: true });
}

export default {
  async fetch(request, env) {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }
    const url = new URL(request.url);
    const path = url.pathname.length > 1 ? url.pathname.replace(/\/+$/, "") : url.pathname;

    if (path === "/api/health") {
      if (request.method !== "GET") return errorResponse(405, "Metode tidak didukung.");
      return jsonResponse(200, { ok: true });
    }

    const kv = env?.SYNC_KV;
    if (!kv) return errorResponse(500, "Server belum terkonfigurasi dengan benar.");

    try {
      if (path === "/api/register") {
        if (request.method !== "POST") return errorResponse(405, "Metode tidak didukung.");
        return await handleRegister(kv, request);
      }
      if (path === "/api/login") {
        if (request.method !== "POST") return errorResponse(405, "Metode tidak didukung.");
        return await handleLogin(kv, request);
      }
      if (path === "/api/blob") {
        if (request.method === "GET") return await handleGetBlob(kv, request);
        if (request.method === "PUT") return await handlePutBlob(kv, request);
        return errorResponse(405, "Metode tidak didukung.");
      }
      if (path === "/api/account") {
        if (request.method !== "DELETE") return errorResponse(405, "Metode tidak didukung.");
        return await handleDeleteAccount(kv, request);
      }
      return errorResponse(404, "Endpoint tidak ditemukan.");
    } catch {
      // Jangan pernah mencatat body/authKey/token/envelope ke log.
      return errorResponse(500, "Terjadi kesalahan di server. Coba lagi nanti.");
    }
  },
};
