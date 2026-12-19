// Tes ujung ke ujung dua klien (PC dan HP) melawan Worker asli dengan mock KV.
// Membuktikan: daftar, login dua sisi, tambah akun di satu sisi muncul di sisi
// lain sesudah sinkron, ubah lebih baru menang, hapus ikut tersinkron,
// kata sandi salah ditolak. Enkripsi envelope sama format .musebackup.
import { test } from "node:test";
import assert from "node:assert/strict";
import crypto from "node:crypto";
import worker from "../src/worker.js";

class MockKV {
  constructor() { this.map = new Map(); }
  async get(k) { const v = this.map.get(k); return v ? v.value : null; }
  async put(k, v) { this.map.set(k, { value: v }); }
  async delete(k) { this.map.delete(k); }
}
const env = { SYNC_KV: new MockKV() };
async function api(method, path, body, token) {
  const res = await worker.fetch(new Request("https://sync.bloosomnet.my.id" + path, {
    method, headers: { "content-type": "application/json", ...(token ? { authorization: "Bearer " + token } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  }), env);
  return { status: res.status, data: await res.json().catch(() => ({})) };
}
function authKey(username, password) {
  return crypto.pbkdf2Sync(password, "muse-switcher-sync-auth:" + username.toLowerCase(), 210000, 32, "sha256").toString("hex");
}
function encrypt(payload, password) {
  const salt = crypto.randomBytes(16), iv = crypto.randomBytes(12);
  const key = crypto.pbkdf2Sync(password, salt, 150000, 32, "sha256");
  const c = crypto.createCipheriv("aes-256-gcm", key, iv);
  const ct = Buffer.concat([c.update(JSON.stringify(payload), "utf8"), c.final()]);
  return { format: "muse-switcher-backup-v1", version: 1, kdf: "pbkdf2-sha256", iterations: 150000,
    cipher: "AES-256-GCM", salt: salt.toString("base64"), iv: iv.toString("base64"),
    tag: c.getAuthTag().toString("base64"), ciphertext: ct.toString("base64"),
    exportedAtMs: Date.now(), summary: { accountCount: payload.accounts.length, cookieAccountCount: 0, groupCount: 0, skillCount: 0, pluginCount: 0 } };
}
function decrypt(envObj, password) {
  const key = crypto.pbkdf2Sync(password, Buffer.from(envObj.salt, "base64"), envObj.iterations, 32, "sha256");
  const d = crypto.createDecipheriv("aes-256-gcm", key, Buffer.from(envObj.iv, "base64"));
  d.setAuthTag(Buffer.from(envObj.tag, "base64"));
  return JSON.parse(Buffer.concat([d.update(Buffer.from(envObj.ciphertext, "base64")), d.final()]).toString("utf8"));
}
// Klien sinkron mini: gabung per akun updatedAt + tombstone, sama aturan aplikasi.
class Client {
  constructor(name) { this.name = name; this.accounts = new Map(); this.updated = {}; this.tomb = {}; this.version = 0; this.token = null; }
  add(id, alias, at) { this.accounts.set(id, { id, alias }); this.updated[id] = at; delete this.tomb[id]; }
  remove(id, at) { this.accounts.delete(id); this.tomb[id] = at; }
  async sync(password) {
    const got = await api("GET", "/api/blob", null, this.token);
    assert.equal(got.status, 200);
    this.version = got.data.version;
    if (got.data.envelope) {
      const p = decrypt(got.data.envelope, password);
      const meta = p.syncMeta || { accountUpdatedAt: {}, tombstones: {} };
      for (const [id, at] of Object.entries(meta.tombstones || {})) {
        if ((this.updated[id] || 0) <= at) { this.accounts.delete(id); this.tomb[id] = Math.max(this.tomb[id] || 0, at); }
      }
      for (const acc of p.accounts) {
        const at = (meta.accountUpdatedAt || {})[acc.id] || 0;
        if ((this.tomb[acc.id] || 0) >= at && this.tomb[acc.id]) continue;
        if (at >= (this.updated[acc.id] || 0)) { this.accounts.set(acc.id, acc); this.updated[acc.id] = at; }
      }
      for (const [id, at] of Object.entries(meta.accountUpdatedAt || {})) this.updated[id] = Math.max(this.updated[id] || 0, at);
    }
    const payload = { version: 1, exportedAtMs: Date.now(), accounts: [...this.accounts.values()],
      accountCookies: {}, groupChats: [], externalAgents: [], skills: [], plugins: [], siteAdapterOverrides: [],
      syncMeta: { accountUpdatedAt: this.updated, tombstones: this.tomb } };
    const put = await api("PUT", "/api/blob", { baseVersion: this.version, envelope: encrypt(payload, password) }, this.token);
    assert.equal(put.status, 200, JSON.stringify(put.data));
    this.version = put.data.version;
  }
}

test("sinkron otomatis PC dan HP: daftar, login dua sisi, tambah, ubah, hapus, kata sandi salah", async () => {
  const user = "farid.contoh", pass = "kata-sandi-contoh-kuat";
  const pc = new Client("PC"), hp = new Client("HP");
  const reg = await api("POST", "/api/register", { username: user, authKey: authKey(user, pass) });
  assert.equal(reg.status, 201); pc.token = reg.data.token;
  const loginHp = await api("POST", "/api/login", { username: user, authKey: authKey(user, pass) });
  assert.equal(loginHp.status, 200); hp.token = loginHp.data.token;
  const wrong = await api("POST", "/api/login", { username: user, authKey: authKey(user, "salah-total") });
  assert.equal(wrong.status, 401);
  // Tambah di HP, sinkron HP, sinkron PC: muncul di PC tanpa ekspor manual.
  hp.add("hp-akun1", "Akun Satu", 1000);
  await hp.sync(pass); await pc.sync(pass);
  assert.equal(pc.accounts.get("hp-akun1")?.alias, "Akun Satu");
  // Ubah di PC lebih baru, sinkron dua sisi: HP ikut berubah.
  pc.add("hp-akun1", "Akun Satu Baru", 2000);
  await pc.sync(pass); await hp.sync(pass);
  assert.equal(hp.accounts.get("hp-akun1")?.alias, "Akun Satu Baru");
  // Tambah di PC, muncul di HP.
  pc.add("pc-akun2", "Akun Dua", 3000);
  await pc.sync(pass); await hp.sync(pass);
  assert.equal(hp.accounts.get("pc-akun2")?.alias, "Akun Dua");
  // Hapus di HP, ikut hilang di PC.
  hp.remove("hp-akun1", 4000);
  await hp.sync(pass); await pc.sync(pass);
  assert.equal(pc.accounts.has("hp-akun1"), false);
  assert.equal(pc.accounts.has("pc-akun2"), true);
  // Server tidak menyimpan teks polos.
  const kvText = [...env.SYNC_KV.map.values()].map(v => v.value).join("\n");
  assert.ok(!kvText.includes("Akun Dua") && !kvText.includes(pass));
  // Bersihkan akun contoh.
  const del = await api("DELETE", "/api/account", null, pc.token);
  assert.equal(del.status, 200);
});
