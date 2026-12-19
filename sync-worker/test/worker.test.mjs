// Tes lokal sync-worker: mock KV di Node, panggil fetch handler worker
// langsung (tanpa wrangler, tanpa jaringan). Jalankan: npm test
import assert from "node:assert/strict";
import crypto from "node:crypto";
import test from "node:test";
import worker from "../src/worker.js";

// Mock Cloudflare KV secukupnya: get/put/delete + expirationTtl.
class MockKV {
  constructor() {
    this.store = new Map(); // key -> { value, expiresAtMs|null }
  }
  async get(key) {
    const entry = this.store.get(key);
    if (!entry) return null;
    if (entry.expiresAtMs != null && entry.expiresAtMs <= Date.now()) {
      this.store.delete(key);
      return null;
    }
    return entry.value;
  }
  async put(key, value, options = {}) {
    this.store.set(key, {
      value: String(value),
      expiresAtMs: options.expirationTtl ? Date.now() + options.expirationTtl * 1000 : null,
    });
  }
  async delete(key) {
    this.store.delete(key);
  }
  dump() {
    return [...this.store.entries()].map(([k, v]) => `${k}=${v.value}`).join("\n");
  }
}

// Turunan authKey persis seperti yang wajib dipakai klien PC/HP (README).
function deriveAuthKey(username, password) {
  const salt = "muse-switcher-sync-auth:" + username.toLowerCase();
  return crypto.pbkdf2Sync(password, salt, 210000, 32, "sha256").toString("hex");
}

// Envelope contoh yang benar-benar terenkripsi AES-256-GCM, meniru bentuk
// muse-switcher-backup-v1 dari aplikasi. Teks polos contoh di dalamnya
// tidak boleh muncul di KV maupun respons server.
function makeEnvelope(plaintext, password) {
  const salt = crypto.randomBytes(16);
  const iv = crypto.randomBytes(12);
  const key = crypto.pbkdf2Sync(password, salt, 120000, 32, "sha256");
  const cipher = crypto.createCipheriv("aes-256-gcm", key, iv);
  const ciphertext = Buffer.concat([cipher.update(plaintext, "utf8"), cipher.final()]);
  return {
    format: "muse-switcher-backup-v1",
    kdf: "pbkdf2-sha256",
    iterations: 120000,
    salt: salt.toString("base64"),
    iv: iv.toString("base64"),
    tag: cipher.getAuthTag().toString("base64"),
    ciphertext: ciphertext.toString("base64"),
    exportedAtMs: Date.now(),
    summary: { accountCount: 1, cookieAccountCount: 1, groupCount: 0, skillCount: 0, pluginCount: 0 },
  };
}

const kv = new MockKV();
const env = { SYNC_KV: kv };

async function call(method, path, { body, token, ip = "203.0.113.10" } = {}) {
  const headers = { "cf-connecting-ip": ip };
  if (body !== undefined) headers["content-type"] = "application/json";
  if (token) headers.authorization = `Bearer ${token}`;
  const res = await worker.fetch(
    new Request(`https://sync.bloosomnet.my.id${path}`, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    }),
    env
  );
  const text = await res.text();
  let json = null;
  try {
    json = JSON.parse(text);
  } catch {
    /* respons kosong, mis. preflight 204 */
  }
  return { status: res.status, headers: res.headers, json, text };
}

const USERNAME = "Net.Test";
const PASSWORD = "contoh-kata-sandi";
const PLAINTEXT = "CONTOH-RAHASIA-cookie-polos-jangan-sampai-bocor";
let authKey;
let registerToken;
let loginToken1;
let loginToken2;

test("sync-worker end to end", async (t) => {
  await t.test("authKey mengikuti vektor turunan yang didokumentasikan", () => {
    authKey = deriveAuthKey(USERNAME, PASSWORD);
    assert.equal(
      authKey,
      "77bb8e3dff0f35aba53ed4a17891117e12a4bc41173673c0671955e52a033638"
    );
  });

  await t.test("health dan CORS preflight", async () => {
    const health = await call("GET", "/api/health");
    assert.equal(health.status, 200);
    assert.deepEqual(health.json, { ok: true });
    assert.equal(health.headers.get("access-control-allow-origin"), "*");

    const preflight = await call("OPTIONS", "/api/blob");
    assert.equal(preflight.status, 204);
    assert.match(preflight.headers.get("access-control-allow-methods"), /PUT/);
    assert.match(preflight.headers.get("access-control-allow-headers"), /Authorization/);
  });

  await t.test("daftar akun baru dapat token, username sama ditolak 409", async () => {
    const res = await call("POST", "/api/register", { body: { username: USERNAME, authKey } });
    assert.equal(res.status, 201);
    assert.equal(res.json.username, USERNAME);
    assert.match(res.json.token, /^[0-9a-f]{64}$/);
    registerToken = res.json.token;

    const dup = await call("POST", "/api/register", { body: { username: USERNAME, authKey } });
    assert.equal(dup.status, 409);

    // Unik tidak peka huruf besar/kecil, selaras salt authKey usernameLower.
    const dupCase = await call("POST", "/api/register", {
      body: { username: USERNAME.toLowerCase(), authKey },
    });
    assert.equal(dupCase.status, 409);

    const badName = await call("POST", "/api/register", {
      body: { username: "ab!", authKey },
    });
    assert.equal(badName.status, 400);
    const badKey = await call("POST", "/api/register", {
      body: { username: "pengguna.lain", authKey: "bukan-hex" },
    });
    assert.equal(badKey.status, 400);
  });

  await t.test("server hanya menyimpan hash authKey dan hash token", async () => {
    const dump = kv.dump();
    assert.ok(!dump.includes(PASSWORD), "kata sandi polos tidak boleh tersimpan");
    assert.ok(!dump.includes(authKey), "authKey polos tidak boleh tersimpan");
    assert.ok(!dump.includes(registerToken), "token polos tidak boleh tersimpan");
    const user = JSON.parse(await kv.get(`user:${USERNAME.toLowerCase()}`));
    const expectedHash = crypto.createHash("sha256").update(authKey, "utf8").digest("hex");
    assert.equal(user.authKeyHash, expectedHash);
  });

  await t.test("login salah dan username tidak ada sama-sama 401 generik", async () => {
    const wrongKey = deriveAuthKey(USERNAME, "kata-sandi-yang-salah");
    const wrong = await call("POST", "/api/login", {
      body: { username: USERNAME, authKey: wrongKey },
    });
    assert.equal(wrong.status, 401);
    assert.equal(wrong.json.error, "Nama pengguna atau kata sandi salah.");

    const ghost = await call("POST", "/api/login", {
      body: { username: "tidak.ada", authKey: deriveAuthKey("tidak.ada", PASSWORD) },
    });
    assert.equal(ghost.status, 401);
    assert.equal(ghost.json.error, wrong.json.error);
  });

  await t.test("login dua kali menghasilkan dua token yang sama-sama jalan", async () => {
    const first = await call("POST", "/api/login", { body: { username: USERNAME, authKey } });
    assert.equal(first.status, 200);
    assert.equal(first.json.username, USERNAME);
    assert.equal(first.json.version, 0);
    loginToken1 = first.json.token;

    // Huruf besar/kecil username tidak masalah saat masuk.
    const second = await call("POST", "/api/login", {
      body: { username: USERNAME.toLowerCase(), authKey },
    });
    assert.equal(second.status, 200);
    loginToken2 = second.json.token;

    assert.match(loginToken1, /^[0-9a-f]{64}$/);
    assert.match(loginToken2, /^[0-9a-f]{64}$/);
    assert.notEqual(loginToken1, loginToken2);

    for (const token of [registerToken, loginToken1, loginToken2]) {
      const blob = await call("GET", "/api/blob", { token });
      assert.equal(blob.status, 200);
      assert.deepEqual(blob.json, { version: 0, envelope: null, updatedAtMs: 0 });
    }

    const noToken = await call("GET", "/api/blob");
    assert.equal(noToken.status, 401);
    const badToken = await call("GET", "/api/blob", { token: "0".repeat(64) });
    assert.equal(badToken.status, 401);
  });

  await t.test("put lalu get blob, tanpa teks polos contoh di server", async () => {
    const envelope = makeEnvelope(JSON.stringify({ cookie: PLAINTEXT }), PASSWORD);
    const put = await call("PUT", "/api/blob", {
      token: loginToken1,
      body: { baseVersion: 0, envelope },
    });
    assert.equal(put.status, 200);
    assert.equal(put.json.version, 1);
    assert.ok(put.json.updatedAtMs > 0);

    const get = await call("GET", "/api/blob", { token: loginToken2 });
    assert.equal(get.status, 200);
    assert.equal(get.json.version, 1);
    assert.deepEqual(get.json.envelope, envelope);
    assert.equal(get.json.updatedAtMs, put.json.updatedAtMs);

    assert.ok(!get.text.includes(PLAINTEXT), "teks polos tidak boleh ada di respons");
    const dump = kv.dump();
    assert.ok(!dump.includes(PLAINTEXT), "teks polos tidak boleh ada di KV");
    assert.ok(!dump.includes(PASSWORD));
    assert.ok(!dump.includes(authKey));
    assert.ok(!dump.includes(loginToken1) && !dump.includes(loginToken2));
  });

  await t.test("baseVersion basi konflik 409, envelope salah format 400, body raksasa 413", async () => {
    const envelope = makeEnvelope("{}", PASSWORD);
    const stale = await call("PUT", "/api/blob", {
      token: loginToken2,
      body: { baseVersion: 0, envelope },
    });
    assert.equal(stale.status, 409);
    assert.equal(stale.json.version, 1);

    const badFormat = await call("PUT", "/api/blob", {
      token: loginToken1,
      body: { baseVersion: 1, envelope: { format: "format-lain", ciphertext: "abc" } },
    });
    assert.equal(badFormat.status, 400);

    const huge = await call("PUT", "/api/blob", {
      token: loginToken1,
      body: {
        baseVersion: 1,
        envelope: { format: "muse-switcher-backup-v1", ciphertext: "A".repeat(2 * 1024 * 1024) },
      },
    });
    assert.equal(huge.status, 413);

    // Versi tidak bergerak oleh percobaan yang gagal di atas.
    const get = await call("GET", "/api/blob", { token: loginToken1 });
    assert.equal(get.json.version, 1);
  });

  await t.test("rate limit login: percobaan ke-21 dalam 10 menit kena 429", async () => {
    const wrongKey = deriveAuthKey("target.rate", "salah-terus");
    for (let i = 1; i <= 20; i++) {
      const res = await call("POST", "/api/login", {
        body: { username: "target.rate", authKey: wrongKey },
        ip: "198.51.100.7",
      });
      assert.equal(res.status, 401, `percobaan ${i} harusnya 401`);
    }
    const limited = await call("POST", "/api/login", {
      body: { username: "target.rate", authKey: wrongKey },
      ip: "198.51.100.7",
    });
    assert.equal(limited.status, 429);
    assert.ok(limited.json.retryAfterSeconds > 0);
    assert.ok(limited.headers.get("retry-after"));
  });

  await t.test("hapus akun mencabut semua token dan data", async () => {
    const del = await call("DELETE", "/api/account", { token: loginToken1 });
    assert.equal(del.status, 200);
    assert.deepEqual(del.json, { ok: true });

    for (const token of [registerToken, loginToken1, loginToken2]) {
      const blob = await call("GET", "/api/blob", { token });
      assert.equal(blob.status, 401, "semua token perangkat harus ikut tercabut");
    }
    const login = await call("POST", "/api/login", { body: { username: USERNAME, authKey } });
    assert.equal(login.status, 401);

    const dump = kv.dump();
    assert.ok(!dump.includes(`user:${USERNAME.toLowerCase()}`));
    assert.ok(!dump.includes(`blob:${USERNAME.toLowerCase()}`));

    // Username bebas dipakai lagi sesudah akun dihapus.
    const again = await call("POST", "/api/register", { body: { username: USERNAME, authKey } });
    assert.equal(again.status, 201);
    const cleanup = await call("DELETE", "/api/account", { token: again.json.token });
    assert.equal(cleanup.status, 200);
  });
});
