//! Login sinkron HP dan PC: klien API server sinkron + logika gabung
//! akun murni (bisa dites tanpa WebView/jaringan).
//!
//! Keamanan: kata sandi tidak pernah dikirim polos. Yang dikirim ke
//! server hanya authKey hasil PBKDF2 dan envelope terenkripsi format
//! cadangan lama (muse-switcher-backup-v1) yang kuncinya kata sandi
//! yang sama. Server tidak bisa membaca isi akun/cookie. Token, kata
//! sandi, authKey, dan nilai cookie tidak pernah masuk log/pesan error
//! di modul ini.

use crate::models::{
  BackupPayload, CookieSpec, MuseAccountRecord, SyncAccountSettings, DEFAULT_SYNC_SERVER_URL,
};
use hmac::Hmac;
use pbkdf2::pbkdf2;
use serde::Deserialize;
use serde_json::{json, Value};
use sha2::Sha256;
use std::collections::HashMap;
use std::time::Duration;

pub const AUTH_PBKDF2_ITERATIONS: u32 = 210_000;

/// authKey = PBKDF2-HMAC-SHA256(password, "muse-switcher-sync-auth:" +
/// usernameLower, 210000, 32 byte) sebagai hex huruf kecil.
pub fn derive_auth_key(password: &str, username: &str) -> String {
  let salt = format!(
    "muse-switcher-sync-auth:{}",
    username.trim().to_lowercase()
  );
  let mut key = [0u8; 32];
  let _ = pbkdf2::<Hmac<Sha256>>(
    password.as_bytes(),
    salt.as_bytes(),
    AUTH_PBKDF2_ITERATIONS,
    &mut key,
  );
  key.iter().map(|b| format!("{b:02x}")).collect()
}

pub fn normalize_server_url(raw: &str) -> Result<String, String> {
  let trimmed = raw.trim().trim_end_matches('/');
  let candidate = if trimmed.is_empty() {
    DEFAULT_SYNC_SERVER_URL
  } else {
    trimmed
  };
  let parsed = url::Url::parse(candidate)
    .map_err(|_| "Alamat server sinkron tidak valid".to_string())?;
  if !matches!(parsed.scheme(), "http" | "https") || parsed.host_str().unwrap_or("").is_empty() {
    return Err("Alamat server sinkron harus diawali https:// (atau http:// untuk server lokal)".into());
  }
  Ok(candidate.to_string())
}

/// Catat akun ditambah/diubah sekarang; hapus tombstone lama untuk id itu.
pub fn touch_account(sync: &mut SyncAccountSettings, account_id: &str, at_ms: i64) {
  sync
    .account_updated_at
    .insert(account_id.to_string(), at_ms);
  sync.tombstones.remove(account_id);
}

/// Catat akun dihapus sekarang supaya penghapusan menyebar ke HP.
pub fn tombstone_account(sync: &mut SyncAccountSettings, account_id: &str, at_ms: i64) {
  sync.tombstones.insert(account_id.to_string(), at_ms);
  sync.account_updated_at.remove(account_id);
}

#[derive(Debug, Clone, Default)]
pub struct SyncMergeOutcome {
  pub accounts: Vec<MuseAccountRecord>,
  pub account_updated_at: HashMap<String, i64>,
  pub tombstones: HashMap<String, i64>,
  /// Cookie dari sisi yang lebih baru, siap dipasang pemanggil.
  pub cookies_to_install: Vec<(String, Vec<CookieSpec>)>,
  pub added_ids: Vec<String>,
  pub updated_ids: Vec<String>,
  pub removed_ids: Vec<String>,
}

fn account_time(
  updated: &HashMap<String, i64>,
  account: &MuseAccountRecord,
) -> i64 {
  updated
    .get(&account.id)
    .copied()
    .unwrap_or(account.created_at_ms)
}

/// Gabung akun lokal dengan payload dari server, per akun berdasarkan
/// updatedAt (akun tanpa catatan dianggap createdAtMs):
/// - akun baru dari server masuk (+ cookie-nya dipasang pemanggil),
/// - akun yang berubah di sisi lebih baru diperbarui (alias, email,
///   proxy, vpnConfigLink, dan field akun lain; port VPN lokal dan
///   data kuota lokal dipertahankan karena khas perangkat ini),
/// - tombstone yang lebih baru/sama menghapus akun lokal,
/// - akun lokal yang tidak ada di server tetap dipertahankan,
/// - cookie hanya dipasang dari sisi yang lebih baru.
pub fn merge_sync_accounts(
  local_accounts: &[MuseAccountRecord],
  local_updated: &HashMap<String, i64>,
  local_tombstones: &HashMap<String, i64>,
  remote: &BackupPayload,
) -> SyncMergeOutcome {
  let remote_meta = remote.sync_meta.clone().unwrap_or_default();
  let mut accounts: Vec<MuseAccountRecord> = local_accounts.to_vec();
  let mut updated: HashMap<String, i64> = local_updated.clone();
  let mut tombstones: HashMap<String, i64> = local_tombstones.clone();
  for (id, at) in &remote_meta.tombstones {
    let entry = tombstones.entry(id.clone()).or_insert(*at);
    if *at > *entry {
      *entry = *at;
    }
  }

  let mut out = SyncMergeOutcome::default();

  for incoming in &remote.accounts {
    let id = incoming.id.trim();
    if id.is_empty() {
      continue;
    }
    let remote_time = account_time(&remote_meta.account_updated_at, incoming);
    if let Some(deleted_at) = tombstones.get(id) {
      if *deleted_at >= remote_time {
        continue;
      }
    }
    // Daftar cookie kosong yang eksplisit dari sisi lebih baru berarti
    // sesi dibersihkan di sana; tetap diteruskan supaya pemanggil
    // menghapus cookie lama, bukan mempertahankannya.
    let cookies = remote.account_cookies.get(id).cloned();

    if let Some(idx) = accounts.iter().position(|a| a.id == id) {
      let local_time = account_time(&updated, &accounts[idx]);
      if remote_time <= local_time {
        continue;
      }
      let acc = &mut accounts[idx];
      if !incoming.alias.trim().is_empty() {
        acc.alias = incoming.alias.clone();
      }
      acc.email = incoming.email.clone();
      acc.display_name = incoming.display_name.clone();
      acc.note = incoming.note.clone();
      acc.auto_alias = incoming.auto_alias;
      acc.proxy_url = incoming.proxy_url.clone();
      acc.vpn_config_link = incoming.vpn_config_link.clone();
      acc.timezone = incoming.timezone.clone();
      acc.avatar_url = incoming.avatar_url.clone();
      acc.pinned = incoming.pinned;
      acc.tags = incoming.tags.clone();
      acc.email_locked = incoming.email_locked;
      // vpn_config_port, kuota, dan status auth khas perangkat ini:
      // dipertahankan, cookie baru dipasang pemanggil sesudah ini.
      updated.insert(id.to_string(), remote_time);
      tombstones.remove(id);
      out.updated_ids.push(id.to_string());
      if let Some(list) = cookies {
        out.cookies_to_install.push((id.to_string(), list));
      }
    } else {
      let mut record = incoming.clone();
      if record.alias.trim().is_empty() {
        record.alias = "Akun dari sinkron".to_string();
      }
      // Port VPN per akun dari perangkat lain bisa bentrok; kosongkan
      // bila sudah dipakai akun lokal, nanti dialokasikan ulang.
      if let Some(port) = record.vpn_config_port {
        if accounts.iter().any(|a| a.vpn_config_port == Some(port)) {
          record.vpn_config_port = None;
        }
      }
      accounts.push(record);
      updated.insert(id.to_string(), remote_time);
      tombstones.remove(id);
      out.added_ids.push(id.to_string());
      if let Some(list) = cookies {
        out.cookies_to_install.push((id.to_string(), list));
      }
    }
  }

  // Tombstone menghapus akun lokal yang tidak lebih baru dari hapusnya.
  let mut kept: Vec<MuseAccountRecord> = Vec::with_capacity(accounts.len());
  for acc in accounts {
    let deleted_at = tombstones.get(&acc.id).copied();
    match deleted_at {
      Some(at) if at >= account_time(&updated, &acc) => {
        out.removed_ids.push(acc.id.clone());
        updated.remove(&acc.id);
      }
      _ => kept.push(acc),
    }
  }
  accounts = kept;

  // Rapikan metadata: updatedAt hanya untuk akun yang masih ada (akun
  // tanpa catatan diisi createdAtMs), tombstone hanya untuk akun yang
  // sudah tidak ada atau lebih baru dari ubah terakhirnya.
  let mut final_updated: HashMap<String, i64> = HashMap::new();
  for acc in &accounts {
    final_updated.insert(acc.id.clone(), account_time(&updated, acc));
  }
  tombstones.retain(|id, at| match final_updated.get(id) {
    Some(updated_at) => *at > *updated_at,
    None => true,
  });

  out.accounts = accounts;
  out.account_updated_at = final_updated;
  out.tombstones = tombstones;
  out
}

// ---- Klien HTTP API server sinkron ----

#[derive(Debug, Clone)]
pub struct SyncHttpError {
  /// 0 bila gagal jaringan sebelum ada jawaban HTTP.
  pub status: u16,
  pub message: String,
}

impl std::fmt::Display for SyncHttpError {
  fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
    write!(f, "{}", self.message)
  }
}

impl From<SyncHttpError> for String {
  fn from(e: SyncHttpError) -> String {
    e.message
  }
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthResponse {
  pub token: String,
  #[serde(default)]
  pub username: Option<String>,
  #[serde(default)]
  pub version: Option<i64>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BlobResponse {
  #[serde(default)]
  pub version: i64,
  #[serde(default)]
  pub envelope: Option<Value>,
  #[serde(default)]
  pub updated_at_ms: Option<i64>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PutBlobResponse {
  #[serde(default)]
  pub version: Option<i64>,
  #[serde(default)]
  pub updated_at_ms: Option<i64>,
}

fn http_client() -> Result<reqwest::Client, SyncHttpError> {
  reqwest::Client::builder()
    .timeout(Duration::from_secs(25))
    .build()
    .map_err(|e| SyncHttpError {
      status: 0,
      message: format!("Membuat klien jaringan gagal: {e}"),
    })
}

fn server_error_message(status: u16, body: &str) -> String {
  if let Ok(val) = serde_json::from_str::<Value>(body) {
    for key in ["error", "message"] {
      if let Some(msg) = val.get(key).and_then(|v| v.as_str()) {
        if !msg.trim().is_empty() {
          return msg.trim().to_string();
        }
      }
    }
  }
  match status {
    400 => "Permintaan ditolak server sinkron (400)".into(),
    401 | 403 => "Nama pengguna atau kata sandi salah, atau sesi sinkron kedaluwarsa".into(),
    404 => "Server sinkron tidak ditemukan (404), periksa alamat server".into(),
    409 => "Data di server berubah dari perangkat lain (409)".into(),
    _ => format!("Server sinkron membalas HTTP {status}"),
  }
}

async fn read_json<T: serde::de::DeserializeOwned>(
  resp: reqwest::Response,
) -> Result<T, SyncHttpError> {
  let status = resp.status().as_u16();
  let body = resp.text().await.map_err(|e| SyncHttpError {
    status,
    message: format!("Membaca jawaban server sinkron gagal: {e}"),
  })?;
  if !(200..300).contains(&status) {
    return Err(SyncHttpError {
      status,
      message: server_error_message(status, &body),
    });
  }
  serde_json::from_str::<T>(&body).map_err(|_| SyncHttpError {
    status,
    message: "Jawaban server sinkron tidak bisa dibaca".into(),
  })
}

fn network_error(server_url: &str, e: reqwest::Error) -> SyncHttpError {
  SyncHttpError {
    status: 0,
    message: format!("Tidak bisa menghubungi server sinkron {server_url}: {e}"),
  }
}

/// POST /api/register atau /api/login {username, authKey}.
/// Kata sandi polos tidak dikirim; hanya authKey hasil PBKDF2.
pub async fn auth_request(
  server_url: &str,
  register: bool,
  username: &str,
  password: &str,
) -> Result<AuthResponse, SyncHttpError> {
  let base = normalize_server_url(server_url).map_err(|message| SyncHttpError {
    status: 0,
    message,
  })?;
  let path = if register { "register" } else { "login" };
  let auth_key = derive_auth_key(password, username);
  let resp = http_client()?
    .post(format!("{base}/api/{path}"))
    .json(&json!({
      "username": username.trim().to_lowercase(),
      "authKey": auth_key,
    }))
    .send()
    .await
    .map_err(|e| network_error(&base, e))?;
  read_json(resp).await
}

/// GET /api/blob dengan Bearer token. Belum ada data di server (404)
/// dianggap versi 0 tanpa envelope, bukan error.
pub async fn get_blob(server_url: &str, token: &str) -> Result<BlobResponse, SyncHttpError> {
  let base = normalize_server_url(server_url).map_err(|message| SyncHttpError {
    status: 0,
    message,
  })?;
  let resp = http_client()?
    .get(format!("{base}/api/blob"))
    .bearer_auth(token)
    .send()
    .await
    .map_err(|e| network_error(&base, e))?;
  if resp.status().as_u16() == 404 {
    return Ok(BlobResponse {
      version: 0,
      envelope: None,
      updated_at_ms: None,
    });
  }
  read_json(resp).await
}

/// PUT /api/blob {baseVersion, envelope}; 409 bila versi server sudah
/// bergerak dari baseVersion.
pub async fn put_blob(
  server_url: &str,
  token: &str,
  base_version: i64,
  envelope: Value,
) -> Result<PutBlobResponse, SyncHttpError> {
  let base = normalize_server_url(server_url).map_err(|message| SyncHttpError {
    status: 0,
    message,
  })?;
  let resp = http_client()?
    .put(format!("{base}/api/blob"))
    .bearer_auth(token)
    .json(&json!({
      "baseVersion": base_version,
      "envelope": envelope,
    }))
    .send()
    .await
    .map_err(|e| network_error(&base, e))?;
  read_json(resp).await
}

/// DELETE /api/account dengan Bearer token. 404 dianggap sudah terhapus.
pub async fn delete_account(server_url: &str, token: &str) -> Result<(), SyncHttpError> {
  let base = normalize_server_url(server_url).map_err(|message| SyncHttpError {
    status: 0,
    message,
  })?;
  let resp = http_client()?
    .delete(format!("{base}/api/account"))
    .bearer_auth(token)
    .send()
    .await
    .map_err(|e| network_error(&base, e))?;
  let status = resp.status().as_u16();
  if (200..300).contains(&status) || status == 404 {
    return Ok(());
  }
  let body = resp.text().await.unwrap_or_default();
  Err(SyncHttpError {
    status,
    message: server_error_message(status, &body),
  })
}

/// Envelope dari server bisa berupa objek JSON atau string JSON;
/// keduanya diubah jadi byte untuk decrypt_backup_envelope.
pub fn envelope_to_bytes(envelope: &Value) -> Vec<u8> {
  match envelope {
    Value::String(s) => s.clone().into_bytes(),
    other => serde_json::to_vec(other).unwrap_or_default(),
  }
}

#[cfg(test)]
mod tests {
  use super::*;
  use crate::crypto_backup::{decrypt_backup_envelope, encrypt_backup_payload};
  use crate::models::SyncMeta;

  fn account(id: &str, alias: &str, created_at_ms: i64) -> MuseAccountRecord {
    MuseAccountRecord {
      id: id.into(),
      alias: alias.into(),
      email: None,
      display_name: None,
      note: String::new(),
      created_at_ms,
      auto_alias: false,
      proxy_url: None,
      vpn_config_link: None,
      vpn_config_port: None,
      timezone: None,
      avatar_url: None,
      quota_text: None,
      quota_percent: None,
      quota_detail: None,
      auth_state: "unknown".into(),
      cookie_expires_at_ms: None,
      cookie_session_only: false,
      last_synced_at_ms: None,
      pinned: false,
      tags: vec![],
      email_locked: false,
    }
  }

  fn cookie(name: &str) -> CookieSpec {
    CookieSpec {
      name: name.into(),
      value: "nilai-rahasia-tes".into(),
      domain: ".muse.ai".into(),
      path: "/".into(),
      secure: true,
      http_only: true,
      same_site: Some("Lax".into()),
      expiration_date: Some(2_000_000_000.0),
      host_only: Some(false),
      session: Some(false),
    }
  }

  fn payload(
    accounts: Vec<MuseAccountRecord>,
    updated: HashMap<String, i64>,
    tombstones: HashMap<String, i64>,
  ) -> BackupPayload {
    BackupPayload {
      version: 1,
      exported_at_ms: 1_765_000_000_000,
      accounts,
      account_cookies: HashMap::new(),
      group_chats: vec![],
      external_agents: vec![],
      skills: vec![],
      plugins: vec![],
      site_adapter_overrides: vec![],
      sync_meta: Some(SyncMeta {
        account_updated_at: updated,
        tombstones,
      }),
    }
  }

  fn map(pairs: &[(&str, i64)]) -> HashMap<String, i64> {
    pairs.iter().map(|(k, v)| (k.to_string(), *v)).collect()
  }

  #[test]
  fn account_added_on_one_side_appears_and_local_only_is_kept() {
    let local = vec![account("pc-1", "Dari PC", 1000)];
    let mut remote = payload(
      vec![account("hp-1", "Dari HP", 2000)],
      map(&[("hp-1", 2000)]),
      HashMap::new(),
    );
    remote
      .account_cookies
      .insert("hp-1".into(), vec![cookie("session")]);

    let out = merge_sync_accounts(&local, &map(&[("pc-1", 1000)]), &HashMap::new(), &remote);
    assert_eq!(out.accounts.len(), 2);
    assert_eq!(out.added_ids, vec!["hp-1".to_string()]);
    assert!(out.removed_ids.is_empty());
    assert_eq!(out.cookies_to_install.len(), 1);
    assert_eq!(out.cookies_to_install[0].0, "hp-1");
    // Akun lokal tanpa catatan updatedAt diisi createdAtMs.
    let out2 = merge_sync_accounts(&local, &HashMap::new(), &HashMap::new(), &remote);
    assert_eq!(out2.account_updated_at.get("pc-1"), Some(&1000));
  }

  #[test]
  fn newer_update_wins_older_update_does_not() {
    let mut local_acc = account("acc-1", "Nama PC", 1000);
    local_acc.email = Some("pc@example.com".into());
    local_acc.vpn_config_port = Some(11082);
    let local = vec![local_acc];

    let mut remote_acc = account("acc-1", "Nama HP Baru", 1000);
    remote_acc.email = Some("hp@example.com".into());
    remote_acc.proxy_url = Some("socks5://127.0.0.1:11083".into());
    remote_acc.vpn_config_link = Some("vless://contoh".into());
    remote_acc.vpn_config_port = Some(11099);
    let mut remote = payload(vec![remote_acc], map(&[("acc-1", 5000)]), HashMap::new());
    remote
      .account_cookies
      .insert("acc-1".into(), vec![cookie("session")]);

    let out = merge_sync_accounts(&local, &map(&[("acc-1", 3000)]), &HashMap::new(), &remote);
    assert_eq!(out.updated_ids, vec!["acc-1".to_string()]);
    assert_eq!(out.accounts[0].alias, "Nama HP Baru");
    assert_eq!(out.accounts[0].email.as_deref(), Some("hp@example.com"));
    assert_eq!(
      out.accounts[0].vpn_config_link.as_deref(),
      Some("vless://contoh")
    );
    // Port VPN lokal dipertahankan, cookie sisi lebih baru dipasang.
    assert_eq!(out.accounts[0].vpn_config_port, Some(11082));
    assert_eq!(out.cookies_to_install.len(), 1);
    assert_eq!(out.account_updated_at.get("acc-1"), Some(&5000));

    // Sisi server lebih lama: lokal menang, cookie server tidak dipasang.
    let out_old = merge_sync_accounts(&local, &map(&[("acc-1", 9000)]), &HashMap::new(), &remote);
    assert!(out_old.updated_ids.is_empty());
    assert_eq!(out_old.accounts[0].alias, "Nama PC");
    assert!(out_old.cookies_to_install.is_empty());

    // Sesi dibersihkan di sisi lebih baru: daftar cookie kosong
    // diteruskan supaya cookie lama ikut terhapus.
    let mut remote_cleared = payload(
      vec![account("acc-1", "Nama HP Baru", 1000)],
      map(&[("acc-1", 5000)]),
      HashMap::new(),
    );
    remote_cleared
      .account_cookies
      .insert("acc-1".into(), Vec::new());
    let out_cleared =
      merge_sync_accounts(&local, &map(&[("acc-1", 3000)]), &HashMap::new(), &remote_cleared);
    assert_eq!(out_cleared.cookies_to_install.len(), 1);
    assert!(out_cleared.cookies_to_install[0].1.is_empty());
  }

  #[test]
  fn tombstone_deletes_but_newer_local_update_survives() {
    let local = vec![account("acc-1", "Akan Dihapus", 1000)];
    let remote = payload(vec![], HashMap::new(), map(&[("acc-1", 5000)]));

    let out = merge_sync_accounts(&local, &map(&[("acc-1", 3000)]), &HashMap::new(), &remote);
    assert!(out.accounts.is_empty());
    assert_eq!(out.removed_ids, vec!["acc-1".to_string()]);
    assert_eq!(out.tombstones.get("acc-1"), Some(&5000));

    // Ubah lokal lebih baru dari hapus di server: akun tetap hidup.
    let out_alive =
      merge_sync_accounts(&local, &map(&[("acc-1", 9000)]), &HashMap::new(), &remote);
    assert_eq!(out_alive.accounts.len(), 1);
    assert!(out_alive.removed_ids.is_empty());
    assert!(!out_alive.tombstones.contains_key("acc-1"));

    // Akun server yang lebih lama dari tombstone lokal tidak bangkit lagi.
    let remote_old = payload(
      vec![account("acc-1", "Versi Lama", 1000)],
      map(&[("acc-1", 2000)]),
      HashMap::new(),
    );
    let out_dead = merge_sync_accounts(
      &[],
      &HashMap::new(),
      &map(&[("acc-1", 5000)]),
      &remote_old,
    );
    assert!(out_dead.accounts.is_empty());
    assert!(out_dead.added_ids.is_empty());
  }

  #[test]
  fn wrong_password_cannot_decrypt_sync_envelope() {
    let remote = payload(
      vec![account("hp-1", "Dari HP", 2000)],
      map(&[("hp-1", 2000)]),
      map(&[("lama-1", 1500)]),
    );
    let env = encrypt_backup_payload(&remote, "kata-sandi-sinkron").expect("encrypt");
    let raw = serde_json::to_vec(&env).unwrap();
    assert!(decrypt_backup_envelope(&raw, "kata-sandi-salah").is_err());
    let decoded = decrypt_backup_envelope(&raw, "kata-sandi-sinkron").expect("decrypt");
    let meta = decoded.sync_meta.expect("syncMeta ikut terenkripsi");
    assert_eq!(meta.account_updated_at.get("hp-1"), Some(&2000));
    assert_eq!(meta.tombstones.get("lama-1"), Some(&1500));
  }

  #[test]
  fn old_payload_without_sync_meta_still_parses() {
    let old = serde_json::json!({
      "version": 1,
      "exportedAtMs": 1765000000000_i64,
      "accounts": [],
      "accountCookies": {},
      "groupChats": [],
      "externalAgents": [],
      "skills": [],
      "plugins": [],
      "siteAdapterOverrides": []
    });
    let parsed: BackupPayload = serde_json::from_value(old).expect("payload lama");
    assert!(parsed.sync_meta.is_none());
    // Ekspor biasa tidak menulis field syncMeta sama sekali.
    let written = serde_json::to_value(&parsed).unwrap();
    assert!(written.get("syncMeta").is_none());
  }

  #[test]
  fn auth_key_is_deterministic_and_username_case_insensitive() {
    let a = derive_auth_key("kata-sandi-sinkron", "Net");
    let b = derive_auth_key("kata-sandi-sinkron", " net ");
    assert_eq!(a, b);
    assert_eq!(a.len(), 64);
    assert!(a.chars().all(|c| c.is_ascii_hexdigit() && !c.is_ascii_uppercase()));
    assert_ne!(a, derive_auth_key("kata-sandi-lain", "net"));
    assert_ne!(a, derive_auth_key("kata-sandi-sinkron", "orang-lain"));
  }

  #[test]
  fn server_url_normalization() {
    assert_eq!(
      normalize_server_url("").unwrap(),
      "https://sync.bloosomnet.my.id"
    );
    assert_eq!(
      normalize_server_url("https://sync.bloosomnet.my.id/").unwrap(),
      "https://sync.bloosomnet.my.id"
    );
    assert!(normalize_server_url("bukan-url").is_err());
    assert!(normalize_server_url("ftp://contoh.id").is_err());
  }
}
