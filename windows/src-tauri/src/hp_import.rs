//! Logika murni impor akun dari HP (.musebackup): pencocokan akun lama
//! (id / alias / email) dan pemetaan CookieSpec ke cookie Tauri.
//! Dipisah dari manager.rs supaya bisa dites unit tanpa WebView.
//! Nilai cookie dan kata sandi tidak pernah masuk laporan/log di sini;
//! yang keluar hanya nama akun, status, dan hitungan.

use crate::crypto_backup::is_muse_allowed_cookie_domain;
use crate::models::{CookieSpec, MuseAccountRecord};
use serde::Serialize;
use std::collections::HashSet;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ConflictMode {
  Overwrite,
  Skip,
}

impl ConflictMode {
  pub fn parse(raw: Option<&str>) -> Self {
    match raw.map(|s| s.trim().to_ascii_lowercase()).as_deref() {
      Some("skip") => ConflictMode::Skip,
      _ => ConflictMode::Overwrite,
    }
  }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ImportAction {
  Added,
  Overwritten,
  Skipped,
}

impl ImportAction {
  pub fn as_str(&self) -> &'static str {
    match self {
      ImportAction::Added => "added",
      ImportAction::Overwritten => "overwritten",
      ImportAction::Skipped => "skipped",
    }
  }
}

/// Hasil menerapkan satu akun dari payload ke daftar akun lokal.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AppliedImport {
  /// Id akun di dalam file (kunci accountCookies).
  pub incoming_id: String,
  /// Nama akun dari file, untuk laporan per akun.
  pub alias: String,
  pub action: ImportAction,
  /// Id akun lokal tujuan (None bila dilewati).
  pub target_id: Option<String>,
}

/// Laporan per akun yang dikembalikan ke renderer.
#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HpImportAccountReport {
  pub alias: String,
  /// "added" | "overwritten" | "skipped" | "failed"
  pub status: String,
  pub cookie_count: usize,
  pub has_cookies: bool,
  pub message: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HpImportSummary {
  pub added: usize,
  pub overwritten: usize,
  pub skipped: usize,
  pub failed: usize,
  pub no_cookie_account_names: Vec<String>,
  pub accounts: Vec<HpImportAccountReport>,
}

fn norm(s: &str) -> String {
  s.trim().to_lowercase()
}

/// Akun lama yang sama dengan akun masuk: id sama, atau alias sama
/// (case-insensitive), atau email sama (case-insensitive, keduanya ada).
fn find_match<'a>(
  accounts: &'a [MuseAccountRecord],
  incoming: &MuseAccountRecord,
) -> Option<&'a MuseAccountRecord> {
  let inc_id = incoming.id.trim();
  if !inc_id.is_empty() {
    if let Some(hit) = accounts.iter().find(|a| a.id == inc_id) {
      return Some(hit);
    }
  }
  let inc_alias = norm(&incoming.alias);
  if !inc_alias.is_empty() {
    if let Some(hit) = accounts.iter().find(|a| norm(&a.alias) == inc_alias) {
      return Some(hit);
    }
  }
  if let Some(inc_email) = incoming.email.as_deref().map(norm).filter(|e| !e.is_empty()) {
    if let Some(hit) = accounts.iter().find(|a| {
      a.email
        .as_deref()
        .map(norm)
        .filter(|e| !e.is_empty())
        .as_deref()
        == Some(inc_email.as_str())
    }) {
      return Some(hit);
    }
  }
  None
}

/// Terapkan semua akun payload ke daftar akun lokal sekaligus, berurutan,
/// sehingga akun duplikat di dalam file yang sama juga kena aturan
/// konflik terhadap akun yang baru saja dimasukkan.
/// - Nama/id/email sama + overwrite: akun lama dipakai (id lama
///   dipertahankan, pengaturan lokal seperti proxy/VPN/pin tidak
///   ditimpa), sesi cookie-nya diganti pemanggil.
/// - Nama/id/email sama + skip: akun itu dilewati.
/// - Akun baru: id dari payload bila belum dipakai, selain itu id baru
///   dari `new_id`.
pub fn apply_hp_import_to_accounts(
  accounts: &mut Vec<MuseAccountRecord>,
  incoming_accounts: &[MuseAccountRecord],
  mode: ConflictMode,
  mut new_id: impl FnMut() -> String,
) -> Vec<AppliedImport> {
  let mut out = Vec::with_capacity(incoming_accounts.len());
  for incoming in incoming_accounts {
    let alias = if incoming.alias.trim().is_empty() {
      "Akun dari HP".to_string()
    } else {
      incoming.alias.trim().to_string()
    };
    if let Some(existing) = find_match(accounts, incoming) {
      let existing_id = existing.id.clone();
      match mode {
        ConflictMode::Skip => out.push(AppliedImport {
          incoming_id: incoming.id.clone(),
          alias,
          action: ImportAction::Skipped,
          target_id: None,
        }),
        ConflictMode::Overwrite => {
          if let Some(acc) = accounts.iter_mut().find(|a| a.id == existing_id) {
            // Lengkapi identitas dari file, tapi jangan timpa
            // pengaturan lokal (proxy, VPN, timezone, pin, tag).
            if incoming.email.is_some() {
              acc.email = incoming.email.clone();
            }
            if incoming.display_name.is_some() {
              acc.display_name = incoming.display_name.clone();
            }
            if acc.note.trim().is_empty() && !incoming.note.trim().is_empty() {
              acc.note = incoming.note.clone();
            }
          }
          out.push(AppliedImport {
            incoming_id: incoming.id.clone(),
            alias,
            action: ImportAction::Overwritten,
            target_id: Some(existing_id),
          });
        }
      }
      continue;
    }

    let used: HashSet<&str> = accounts.iter().map(|a| a.id.as_str()).collect();
    let inc_id = incoming.id.trim();
    let target_id = if !inc_id.is_empty() && !used.contains(inc_id) {
      inc_id.to_string()
    } else {
      let mut candidate = new_id();
      while used.contains(candidate.as_str()) {
        candidate = new_id();
      }
      candidate
    };
    let mut record = incoming.clone();
    record.id = target_id.clone();
    record.alias = alias.clone();
    // Port VPN per akun dari HP bisa bentrok dengan akun lokal lain;
    // kosongkan bila sudah dipakai supaya dialokasikan ulang nanti.
    if let Some(port) = record.vpn_config_port {
      if accounts.iter().any(|a| a.vpn_config_port == Some(port)) {
        record.vpn_config_port = None;
      }
    }
    accounts.push(record);
    out.push(AppliedImport {
      incoming_id: incoming.id.clone(),
      alias,
      action: ImportAction::Added,
      target_id: Some(target_id),
    });
  }
  out
}

/// Petakan satu CookieSpec ke cookie Tauri (crate `cookie` via
/// tauri::webview). None bila domain di luar muse.ai/meta.com/
/// facebook.com, nama kosong, atau sudah kedaluwarsa.
/// HttpOnly, domain, path, secure, sameSite, dan expiry dipertahankan.
/// SameSite=None tanpa Secure ditolak WebView2, jadi Secure dipaksa
/// menyala khusus kombinasi itu.
pub fn cookie_spec_to_tauri(
  spec: &CookieSpec,
  now_sec: i64,
) -> Option<tauri::webview::Cookie<'static>> {
  use tauri::webview::cookie::{time::OffsetDateTime, CookieBuilder, SameSite};

  let name = spec.name.trim();
  if name.is_empty() || !is_muse_allowed_cookie_domain(&spec.domain) {
    return None;
  }
  if let Some(exp) = spec.expiration_date {
    if exp.is_finite() && exp <= now_sec as f64 {
      return None;
    }
  }
  let same_site = spec
    .same_site
    .as_deref()
    .map(|s| s.trim().to_ascii_lowercase())
    .and_then(|s| match s.as_str() {
      "strict" => Some(SameSite::Strict),
      "lax" => Some(SameSite::Lax),
      "none" | "no_restriction" | "no-restriction" => Some(SameSite::None),
      _ => None,
    });
  let secure = spec.secure || same_site == Some(SameSite::None);
  let path = if spec.path.trim().is_empty() {
    "/".to_string()
  } else {
    spec.path.trim().to_string()
  };
  let mut builder = CookieBuilder::new(name.to_string(), spec.value.clone())
    .domain(spec.domain.trim().to_string())
    .path(path)
    .secure(secure)
    .http_only(spec.http_only);
  if let Some(ss) = same_site {
    builder = builder.same_site(ss);
  }
  if spec.session != Some(true) {
    if let Some(exp) = spec.expiration_date {
      if exp.is_finite() && exp > now_sec as f64 {
        if let Ok(when) = OffsetDateTime::from_unix_timestamp(exp as i64) {
          builder = builder.expires(when);
        }
      }
    }
  }
  Some(builder.build())
}

/// Cookie yang layak dipasang: terfilter domain, belum kedaluwarsa,
/// didedupe per (nama, domain ternormalisasi, path), yang terakhir menang.
pub fn installable_cookies(
  specs: &[CookieSpec],
  now_sec: i64,
) -> Vec<tauri::webview::Cookie<'static>> {
  let mut order: Vec<(String, String, String)> = Vec::new();
  let mut by_key: std::collections::HashMap<(String, String, String), tauri::webview::Cookie<'static>> =
    std::collections::HashMap::new();
  for spec in specs {
    let Some(cookie) = cookie_spec_to_tauri(spec, now_sec) else {
      continue;
    };
    let key = (
      cookie.name().to_string(),
      cookie
        .domain()
        .unwrap_or("")
        .trim_start_matches('.')
        .to_lowercase(),
      cookie.path().unwrap_or("/").to_string(),
    );
    if !by_key.contains_key(&key) {
      order.push(key.clone());
    }
    by_key.insert(key, cookie);
  }
  order
    .into_iter()
    .filter_map(|k| by_key.remove(&k))
    .collect()
}

#[cfg(test)]
mod tests {
  use super::*;
  use crate::crypto_backup::{decrypt_backup_envelope, encrypt_backup_payload};
  use crate::models::BackupPayload;
  use std::collections::HashMap;

  fn account(id: &str, alias: &str, email: Option<&str>) -> MuseAccountRecord {
    MuseAccountRecord {
      id: id.into(),
      alias: alias.into(),
      email: email.map(|e| e.into()),
      display_name: None,
      note: String::new(),
      created_at_ms: 1_765_000_000_000,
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

  fn cookie(name: &str, domain: &str) -> CookieSpec {
    CookieSpec {
      name: name.into(),
      value: "nilai-rahasia-tes".into(),
      domain: domain.into(),
      path: "/".into(),
      secure: true,
      http_only: true,
      same_site: Some("Lax".into()),
      expiration_date: Some(2_000_000_000.0),
      host_only: Some(false),
      session: Some(false),
    }
  }

  fn counter_ids() -> impl FnMut() -> String {
    let mut n = 0;
    move || {
      n += 1;
      format!("uuid-baru-{n}")
    }
  }

  #[test]
  fn overwrite_alias_case_insensitive_keeps_old_id() {
    let mut accounts = vec![account("lama-1", "Akun Utama", Some("lama@example.com"))];
    accounts[0].proxy_url = Some("socks5://127.0.0.1:11080".into());
    let incoming = vec![account("hp-9", "akun utama", Some("baru@example.com"))];
    let applied = apply_hp_import_to_accounts(
      &mut accounts,
      &incoming,
      ConflictMode::Overwrite,
      counter_ids(),
    );
    assert_eq!(applied.len(), 1);
    assert_eq!(applied[0].action, ImportAction::Overwritten);
    assert_eq!(applied[0].target_id.as_deref(), Some("lama-1"));
    assert_eq!(accounts.len(), 1);
    assert_eq!(accounts[0].id, "lama-1");
    assert_eq!(accounts[0].email.as_deref(), Some("baru@example.com"));
    // Pengaturan lokal tidak ditimpa.
    assert_eq!(
      accounts[0].proxy_url.as_deref(),
      Some("socks5://127.0.0.1:11080")
    );
  }

  #[test]
  fn skip_alias_case_insensitive_leaves_old_account() {
    let mut accounts = vec![account("lama-1", "Akun Utama", None)];
    let incoming = vec![account("hp-9", "AKUN UTAMA", Some("baru@example.com"))];
    let applied =
      apply_hp_import_to_accounts(&mut accounts, &incoming, ConflictMode::Skip, counter_ids());
    assert_eq!(applied[0].action, ImportAction::Skipped);
    assert_eq!(applied[0].target_id, None);
    assert_eq!(accounts.len(), 1);
    assert_eq!(accounts[0].email, None);
  }

  #[test]
  fn matches_by_id_and_by_email() {
    let mut accounts = vec![
      account("sama-id", "Nama Lama", None),
      account("lain", "Nama Lain", Some("Orang@Example.com")),
    ];
    let incoming = vec![
      account("sama-id", "Nama Beda Total", None),
      account("hp-2", "Nama Beda Juga", Some("orang@example.COM")),
    ];
    let applied = apply_hp_import_to_accounts(
      &mut accounts,
      &incoming,
      ConflictMode::Overwrite,
      counter_ids(),
    );
    assert_eq!(applied[0].action, ImportAction::Overwritten);
    assert_eq!(applied[0].target_id.as_deref(), Some("sama-id"));
    assert_eq!(applied[1].action, ImportAction::Overwritten);
    assert_eq!(applied[1].target_id.as_deref(), Some("lain"));
    assert_eq!(accounts.len(), 2);
  }

  #[test]
  fn new_account_keeps_payload_id_or_gets_fresh_one() {
    let mut accounts = vec![account("lama-1", "Lama", None)];
    let incoming = vec![
      account("hp-baru", "Baru", None),
      account("", "Tanpa Id", None),
    ];
    let applied = apply_hp_import_to_accounts(
      &mut accounts,
      &incoming,
      ConflictMode::Overwrite,
      counter_ids(),
    );
    assert_eq!(applied[0].action, ImportAction::Added);
    assert_eq!(applied[0].target_id.as_deref(), Some("hp-baru"));
    assert_eq!(applied[1].action, ImportAction::Added);
    assert_eq!(applied[1].target_id.as_deref(), Some("uuid-baru-1"));
    assert_eq!(accounts.len(), 3);
  }

  #[test]
  fn three_accounts_at_once_all_intact() {
    // File contoh 3 akun sekaligus: 1 nama sama (overwrite), 2 baru.
    let mut accounts = vec![account("pc-1", "Satu", None)];
    let incoming = vec![
      account("hp-1", "satu", Some("satu@example.com")),
      account("hp-2", "Dua", Some("dua@example.com")),
      account("hp-3", "Tiga", Some("tiga@example.com")),
    ];
    let applied = apply_hp_import_to_accounts(
      &mut accounts,
      &incoming,
      ConflictMode::Overwrite,
      counter_ids(),
    );
    assert_eq!(applied.len(), 3);
    assert_eq!(applied[0].action, ImportAction::Overwritten);
    assert_eq!(applied[0].target_id.as_deref(), Some("pc-1"));
    assert_eq!(applied[1].action, ImportAction::Added);
    assert_eq!(applied[2].action, ImportAction::Added);
    assert_eq!(accounts.len(), 3);
    let aliases: Vec<&str> = accounts.iter().map(|a| a.alias.as_str()).collect();
    assert_eq!(aliases, vec!["Satu", "Dua", "Tiga"]);

    // Mode skip: yang nama sama dilewati, dua lainnya tetap masuk.
    let mut accounts = vec![account("pc-1", "Satu", None)];
    let applied =
      apply_hp_import_to_accounts(&mut accounts, &incoming, ConflictMode::Skip, counter_ids());
    assert_eq!(applied[0].action, ImportAction::Skipped);
    assert_eq!(applied[1].action, ImportAction::Added);
    assert_eq!(applied[2].action, ImportAction::Added);
    assert_eq!(accounts.len(), 3);
  }

  #[test]
  fn cookie_spec_mapping_preserves_attributes() {
    let now = 1_765_000_000;
    let c = cookie_spec_to_tauri(&cookie("session", ".muse.ai"), now).expect("cookie valid");
    assert_eq!(c.name(), "session");
    assert_eq!(c.domain(), Some("muse.ai"));
    assert_eq!(c.path(), Some("/"));
    assert_eq!(c.secure(), Some(true));
    assert_eq!(c.http_only(), Some(true));
    assert_eq!(
      format!("{:?}", c.same_site().expect("sameSite")),
      "Lax"
    );
    assert_eq!(
      c.expires_datetime().map(|t| t.unix_timestamp()),
      Some(2_000_000_000)
    );

    // Domain di luar daftar ditolak.
    assert!(cookie_spec_to_tauri(&cookie("x", ".evil.example.com"), now).is_none());
    assert!(cookie_spec_to_tauri(&cookie("x", "muse.ai.evil.com"), now).is_none());
    // Subdomain resmi lolos.
    assert!(cookie_spec_to_tauri(&cookie("x", "www.meta.com"), now).is_some());
    assert!(cookie_spec_to_tauri(&cookie("x", ".facebook.com"), now).is_some());

    // Kedaluwarsa ditolak.
    let mut expired = cookie("lama", ".muse.ai");
    expired.expiration_date = Some((now - 10) as f64);
    assert!(cookie_spec_to_tauri(&expired, now).is_none());

    // SameSite=None memaksa Secure; varian no_restriction dikenali.
    let mut none_ss = cookie("n", ".muse.ai");
    none_ss.same_site = Some("no_restriction".into());
    none_ss.secure = false;
    let c = cookie_spec_to_tauri(&none_ss, now).expect("none sameSite");
    assert_eq!(format!("{:?}", c.same_site().unwrap()), "None");
    assert_eq!(c.secure(), Some(true));

    // Cookie sesi: tanpa expiry.
    let mut sess = cookie("s", ".muse.ai");
    sess.session = Some(true);
    sess.expiration_date = None;
    let c = cookie_spec_to_tauri(&sess, now).expect("session cookie");
    assert!(c.expires_datetime().is_none());
  }

  #[test]
  fn installable_cookies_dedupes_and_filters() {
    let now = 1_765_000_000;
    let mut dupe = cookie("session", "muse.ai");
    dupe.value = "terbaru".into();
    let specs = vec![
      cookie("session", ".muse.ai"),
      dupe,
      cookie("jahat", ".evil.example.com"),
      cookie("lain", ".meta.com"),
    ];
    let list = installable_cookies(&specs, now);
    assert_eq!(list.len(), 2);
    assert_eq!(list[0].name(), "session");
    assert_eq!(list[0].value(), "terbaru");
    assert_eq!(list[1].name(), "lain");
  }

  fn three_account_payload() -> BackupPayload {
    let accounts = vec![
      account("hp-1", "Satu", Some("satu@example.com")),
      account("hp-2", "Dua", Some("dua@example.com")),
      account("hp-3", "Tiga", Some("tiga@example.com")),
    ];
    let mut account_cookies: HashMap<String, Vec<CookieSpec>> = HashMap::new();
    for (i, acc) in accounts.iter().enumerate() {
      account_cookies.insert(
        acc.id.clone(),
        vec![
          cookie(&format!("session-{}", i + 1), ".muse.ai"),
          cookie("meta-id", ".meta.com"),
        ],
      );
    }
    BackupPayload {
      version: 1,
      exported_at_ms: 1_765_000_000_000,
      accounts,
      account_cookies,
      group_chats: vec![],
      external_agents: vec![],
      skills: vec![],
      plugins: vec![],
      site_adapter_overrides: vec![],
      sync_meta: None,
    }
  }

  #[test]
  fn three_account_envelope_round_trip_and_wrong_password_rejected() {
    let payload = three_account_payload();
    let env = encrypt_backup_payload(&payload, "tes-hp-ke-pc-123").expect("encrypt");
    let raw = serde_json::to_vec(&env).unwrap();

    // Kata sandi salah wajib ditolak.
    assert!(decrypt_backup_envelope(&raw, "kata-sandi-salah").is_err());

    let decoded = decrypt_backup_envelope(&raw, "tes-hp-ke-pc-123").expect("decrypt");
    assert_eq!(decoded.accounts.len(), 3);
    let mut local: Vec<MuseAccountRecord> = vec![];
    let applied = apply_hp_import_to_accounts(
      &mut local,
      &decoded.accounts,
      ConflictMode::Overwrite,
      counter_ids(),
    );
    assert_eq!(applied.len(), 3);
    assert!(applied.iter().all(|a| a.action == ImportAction::Added));
    assert_eq!(local.len(), 3);
    // Cookie tiga-tiganya utuh dan layak pasang.
    for acc in &decoded.accounts {
      let specs = decoded
        .account_cookies
        .get(&acc.id)
        .expect("cookie per akun");
      assert_eq!(specs.len(), 2);
      assert_eq!(installable_cookies(specs, 1_765_000_000).len(), 2);
    }
  }

  /// Fixture asli dari sisi APK: jalankan manual dengan
  /// MUSE_HP_FIXTURE=path/ke/contoh-dari-hp.musebackup cargo test -- --ignored
  #[test]
  #[ignore]
  fn decrypts_apk_fixture_three_accounts() {
    let path = std::env::var("MUSE_HP_FIXTURE").expect("set MUSE_HP_FIXTURE");
    let raw = std::fs::read(&path).expect("baca fixture");
    assert!(decrypt_backup_envelope(&raw, "kata-sandi-salah").is_err());
    let payload = decrypt_backup_envelope(&raw, "tes-hp-ke-pc-123").expect("dekripsi fixture APK");
    assert_eq!(payload.accounts.len(), 3, "fixture harus berisi 3 akun");
    let mut local: Vec<MuseAccountRecord> = vec![];
    let applied = apply_hp_import_to_accounts(
      &mut local,
      &payload.accounts,
      ConflictMode::Overwrite,
      counter_ids(),
    );
    assert_eq!(applied.len(), 3);
    assert_eq!(local.len(), 3);
    for acc in &payload.accounts {
      let specs = payload
        .account_cookies
        .get(&acc.id)
        .cloned()
        .unwrap_or_default();
      assert!(
        !installable_cookies(&specs, crate::models::now_ms() / 1000).is_empty(),
        "akun {} harus membawa cookie yang bisa dipasang",
        acc.alias
      );
    }
  }
}
