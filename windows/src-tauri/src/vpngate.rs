// Pencari config .ovpn gratis gaya OvpnSpider, sumber daftar publik VPNGate.
//
// Aplikasi mengambil daftar server Kanada, Amerika Serikat, dan Hong Kong
// (hanya config TCP), mengunduh file .ovpn pilihan pengguna ke folder
// Unduhan, dan bisa menyambungkannya sendiri memakai openvpn.exe yang
// sudah terpasang di PC (Windows akan meminta izin administrator).
// Sumber tetap Kanada dan Amerika: VPNBook TCP 443 dari endpoint resmi
// vpnbook.com.
//
// Daftar VPNGate bersifat parsial dan berganti-ganti. Negara yang dicari
// bisa saja kosong pada suatu saat; itu keadaan normal, bukan error.

use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use serde::Serialize;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};
use std::time::Duration;

const VPNGATE_CSV_URL: &str = "http://www.vpngate.net/api/iphone/";
const MAX_SERVERS: usize = 50;
const VPNBOOK_CA_HOSTS: [&str; 2] = ["ca149.vpnbook.com", "ca196.vpnbook.com"];
const VPNBOOK_US_HOSTS: [&str; 2] = ["us16.vpnbook.com", "us178.vpnbook.com"];
const VPNBOOK_PAGE: &str = "https://www.vpnbook.com/freevpn/openvpn";
pub const OPENVPN_DOWNLOAD_URL: &str = "https://openvpn.net/client/";

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct VpnGateServer {
  pub hostname: String,
  pub ip: String,
  pub country: String,
  pub country_code: String,
  pub ping_ms: Option<i64>,
  pub speed_mbps: f64,
  pub score: i64,
  pub uptime_ms: Option<i64>,
  pub sessions: Option<i64>,
  pub protocol: String,
  pub port: Option<u16>,
}

struct ParsedRow {
  server: VpnGateServer,
  config_base64: String,
}

/// Normalisasi pilihan negara dari renderer.
pub fn normalize_country(raw: &str) -> Result<(&'static str, &'static str), String> {
  match raw.trim().to_ascii_lowercase().as_str() {
    "ca" | "canada" | "kanada" => Ok(("CA", "Kanada")),
    "us" | "usa" | "amerika" | "amerika serikat" | "united states" => {
      Ok(("US", "Amerika Serikat"))
    }
    "hk" | "hong kong" | "hongkong" => Ok(("HK", "Hong Kong")),
    _ => Err("Negara hanya boleh Kanada, Amerika Serikat, atau Hong Kong".into()),
  }
}

/// Hostname VPNBook resmi per negara. Hong Kong tidak punya server VPNBook.
fn vpnbook_hosts(code: &str) -> Option<&'static [&'static str; 2]> {
  match code {
    "CA" => Some(&VPNBOOK_CA_HOSTS),
    "US" => Some(&VPNBOOK_US_HOSTS),
    _ => None,
  }
}

fn parse_i64(raw: &str) -> Option<i64> {
  raw.trim().parse::<i64>().ok()
}

/// Parse satu baris CSV VPNGate.
///
/// Kolom awal tetap urutannya: HostName, IP, Score, Ping, Speed,
/// CountryLong, CountryShort, NumVpnSessions, Uptime. Kolom operator dan
/// pesan sesudahnya boleh mengandung koma, jadi config base64 diambil dari
/// koma terakhir (base64 tidak pernah mengandung koma).
fn parse_row(line: &str) -> Option<ParsedRow> {
  let (head, config_base64) = line.rsplit_once(',')?;
  let cols: Vec<&str> = head.split(',').collect();
  if cols.len() < 9 {
    return None;
  }
  let hostname = cols[0].trim().to_string();
  let ip = cols[1].trim().to_string();
  if hostname.is_empty() || ip.is_empty() || hostname.starts_with('#') {
    return None;
  }
  let speed_bps = parse_i64(cols[4]).unwrap_or(0) as f64;
  Some(ParsedRow {
    server: VpnGateServer {
      hostname,
      ip,
      country: cols[5].trim().to_string(),
      country_code: cols[6].trim().to_ascii_uppercase(),
      ping_ms: parse_i64(cols[3]).filter(|v| *v >= 0),
      speed_mbps: (speed_bps / 1_000_000.0 * 10.0).round() / 10.0,
      score: parse_i64(cols[2]).unwrap_or(0),
      uptime_ms: parse_i64(cols[8]).filter(|v| *v >= 0),
      sessions: parse_i64(cols[7]).filter(|v| *v >= 0),
      protocol: "TCP".into(),
      port: None,
    },
    config_base64: config_base64.trim().to_string(),
  })
}

/// Baca proto dan port dari isi config .ovpn. Hanya TCP yang diterima.
pub fn config_tcp_port(text: &str) -> Option<u16> {
  let mut proto_tcp = false;
  let mut port: Option<u16> = None;
  for line in text.lines() {
    let line = line.trim();
    if line.starts_with('#') || line.starts_with(';') {
      continue;
    }
    let mut parts = line.split_whitespace();
    match parts.next() {
      Some("proto") => {
        let v = parts.next().unwrap_or("");
        proto_tcp = v == "tcp" || v == "tcp-client" || v == "tcp-server";
      }
      Some("remote") => {
        let _host = parts.next();
        if let Some(p) = parts.next() {
          port = p.parse::<u16>().ok().or(port);
        }
      }
      Some("port") => {
        if let Some(p) = parts.next() {
          port = p.parse::<u16>().ok().or(port);
        }
      }
      _ => {}
    }
  }
  if proto_tcp { Some(port.unwrap_or(443)) } else { None }
}

fn parse_csv(csv: &str, country_code: &str) -> Vec<ParsedRow> {
  let mut rows: Vec<ParsedRow> = csv
    .lines()
    .filter_map(parse_row)
    .filter(|r| r.server.country_code == country_code)
    .filter(|r| !r.config_base64.is_empty())
    .filter_map(|mut r| {
      // Semua harus TCP: decode config dan periksa proto-nya.
      let bytes = B64.decode(r.config_base64.as_bytes()).ok()?;
      let text = String::from_utf8_lossy(&bytes);
      r.server.port = Some(config_tcp_port(&text)?);
      Some(r)
    })
    .collect();
  rows.sort_by(|a, b| b.server.score.cmp(&a.server.score));
  rows.truncate(MAX_SERVERS);
  rows
}

async fn fetch_csv() -> Result<String, String> {
  let client = reqwest::Client::builder()
    .timeout(Duration::from_secs(25))
    .user_agent("MuseSwitcher/1.7")
    .build()
    .map_err(|e| format!("Gagal menyiapkan koneksi ke VPNGate: {e}"))?;
  let resp = client
    .get(VPNGATE_CSV_URL)
    .send()
    .await
    .map_err(|_| "Tidak bisa menghubungi VPNGate. Periksa koneksi internet lalu coba muat ulang.".to_string())?;
  if !resp.status().is_success() {
    return Err(format!(
      "VPNGate menjawab dengan status {}. Coba muat ulang sebentar lagi.",
      resp.status().as_u16()
    ));
  }
  resp
    .text()
    .await
    .map_err(|_| "Gagal membaca daftar server VPNGate. Coba muat ulang.".to_string())
}

/// Daftar server satu negara, tanpa config base64 supaya ringan ke renderer.
pub async fn list_servers(country_raw: &str) -> Result<serde_json::Value, String> {
  let (code, label) = normalize_country(country_raw)?;
  let csv = fetch_csv().await?;
  let servers: Vec<VpnGateServer> = parse_csv(&csv, code).into_iter().map(|r| r.server).collect();
  let message = if servers.is_empty() {
    format!(
      "Saat ini tidak ada server TCP {label} di daftar VPNGate. Daftarnya berganti-ganti, coba muat ulang beberapa saat lagi."
    )
  } else {
    format!("{} server TCP {label} ditemukan di daftar VPNGate.", servers.len())
  };
  Ok(serde_json::json!({
    "country": code,
    "countryLabel": label,
    "servers": servers,
    "message": message,
  }))
}

fn safe_file_part(raw: &str) -> String {
  raw.chars()
    .map(|c| if c.is_ascii_alphanumeric() || c == '.' || c == '-' { c } else { '-' })
    .collect()
}

fn unique_dest(dir: &PathBuf, filename: &str) -> PathBuf {
  let first = dir.join(filename);
  if !first.exists() {
    return first;
  }
  let stem = filename.trim_end_matches(".ovpn");
  for n in 2..100 {
    let candidate = dir.join(format!("{stem}-{n}.ovpn"));
    if !candidate.exists() {
      return candidate;
    }
  }
  first
}

/// Unduh config .ovpn satu server ke folder Unduhan, kembalikan path-nya.
pub async fn download_config(country_raw: &str, ip_raw: &str) -> Result<serde_json::Value, String> {
  let (code, label) = normalize_country(country_raw)?;
  let ip = ip_raw.trim();
  if ip.is_empty()
    || ip.len() > 64
    || !ip.chars().all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '-' || c == ':')
  {
    return Err("Alamat server tidak valid".into());
  }
  let csv = fetch_csv().await?;
  let row = parse_csv(&csv, code)
    .into_iter()
    .find(|r| r.server.ip == ip || r.server.hostname == ip)
    .ok_or_else(|| {
      format!("Server {label} itu sudah tidak ada di daftar VPNGate terbaru. Muat ulang daftarnya lalu pilih server lain.")
    })?;
  let config = B64
    .decode(row.config_base64.as_bytes())
    .map_err(|_| "Config server dari VPNGate rusak, coba server lain.".to_string())?;
  let text = String::from_utf8_lossy(&config);
  if !text.contains("remote ") || !text.contains("<ca>") {
    return Err("Config server dari VPNGate tidak lengkap, coba server lain.".into());
  }
  if config_tcp_port(&text).is_none() {
    return Err("Config server itu bukan TCP, jadi tidak dipakai. Pilih server TCP lain.".into());
  }
  let dir = dirs::download_dir().unwrap_or_else(std::env::temp_dir);
  std::fs::create_dir_all(&dir)
    .map_err(|e| format!("Tidak bisa membuat folder Unduhan: {e}"))?;
  let filename = format!(
    "vpngate-{}-{}.ovpn",
    code.to_ascii_lowercase(),
    safe_file_part(&row.server.ip)
  );
  let dest = unique_dest(&dir, &filename);
  std::fs::write(&dest, &config)
    .map_err(|e| format!("Tidak bisa menyimpan file config: {e}"))?;
  Ok(serde_json::json!({
    "path": dest.to_string_lossy(),
    "filename": dest.file_name().map(|s| s.to_string_lossy().to_string()).unwrap_or(filename),
    "hostname": row.server.hostname,
    "ip": row.server.ip,
    "countryLabel": label,
    "message": "Config TCP tersimpan. Sambungkan dari tombol Sambungkan di aplikasi ini, atau buka file .ovpn itu dengan OpenVPN Connect. Username dan password-nya vpn dan vpn.",
  }))
}

/// Ambil config VPNBook TCP 443 satu negara dari endpoint resmi
/// vpnbook.com. Dicoba server pertama, lalu kedua bila yang pertama gagal.
async fn fetch_vpnbook(code: &str, label: &str) -> Result<(String, Vec<u8>), String> {
  let hosts = vpnbook_hosts(code)
    .ok_or_else(|| format!("VPNBook tidak punya server {label}."))?;
  let client = reqwest::Client::builder()
    .timeout(Duration::from_secs(25))
    .user_agent("MuseSwitcher/1.7")
    .build()
    .map_err(|e| format!("Gagal menyiapkan koneksi ke VPNBook: {e}"))?;
  let mut last_err = String::new();
  for host in hosts {
    let url = format!(
      "https://www.vpnbook.com/api/openvpn?hostname={host}&protocol=tcp443"
    );
    match client.get(&url).header("Referer", VPNBOOK_PAGE).send().await {
      Ok(resp) if resp.status().is_success() => match resp.bytes().await {
        Ok(bytes) => {
          let text = String::from_utf8_lossy(&bytes);
          let valid = text.contains(&format!("remote {host} 443"))
            && text.contains("<ca>")
            && config_tcp_port(&text) == Some(443);
          if valid {
            return Ok((host.to_string(), bytes.to_vec()));
          }
          last_err = "Config VPNBook tidak lolos pemeriksaan TCP 443.".into();
        }
        Err(_) => last_err = "Gagal membaca config VPNBook.".into(),
      },
      Ok(resp) => {
        last_err = format!("VPNBook menjawab status {}.", resp.status().as_u16());
      }
      Err(_) => last_err = "Tidak bisa menghubungi VPNBook.".into(),
    }
  }
  Err(format!(
    "{last_err} Coba lagi nanti, atau ambil config manual di {VPNBOOK_PAGE}."
  ))
}

/// Unduh config VPNBook TCP 443 satu negara ke folder Unduhan.
pub async fn download_vpnbook(country_raw: &str) -> Result<serde_json::Value, String> {
  let (code, label) = normalize_country(country_raw)?;
  let (host, config) = fetch_vpnbook(code, label).await?;
  let file_label = if code == "US" { "amerika" } else { "kanada" };
  let dir = dirs::download_dir().unwrap_or_else(std::env::temp_dir);
  std::fs::create_dir_all(&dir)
    .map_err(|e| format!("Tidak bisa membuat folder Unduhan: {e}"))?;
  let dest = unique_dest(&dir, &format!("vpnbook-{file_label}-tcp443.ovpn"));
  std::fs::write(&dest, &config)
    .map_err(|e| format!("Tidak bisa menyimpan file config: {e}"))?;
  Ok(serde_json::json!({
    "path": dest.to_string_lossy(),
    "filename": dest.file_name().map(|s| s.to_string_lossy().to_string()).unwrap_or_default(),
    "hostname": host,
    "ip": host,
    "countryLabel": label,
    "username": "vpnbook",
    "message": format!("Config VPNBook {label} TCP 443 tersimpan. Username vpnbook, password terkini lihat di vpnbook.com (berganti tiap 1 sampai 2 minggu). Sambungkan dari tombol Sambungkan di aplikasi ini."),
  }))
}

// ---------- Sambung / putus dari aplikasi sendiri ----------

#[derive(Clone, Default)]
struct ConnState {
  pid: Option<u32>,
  label: String,
  message: String,
}

fn conn_cell() -> &'static Mutex<ConnState> {
  static CELL: OnceLock<Mutex<ConnState>> = OnceLock::new();
  CELL.get_or_init(|| Mutex::new(ConnState::default()))
}

/// Cari openvpn.exe yang sudah terpasang di PC. Tidak mengunduh apa pun.
pub fn find_openvpn() -> Option<PathBuf> {
  let mut candidates: Vec<PathBuf> = Vec::new();
  for var in ["ProgramFiles", "ProgramFiles(x86)"] {
    if let Ok(base) = std::env::var(var) {
      candidates.push(Path::new(&base).join("OpenVPN").join("bin").join("openvpn.exe"));
      candidates.push(
        Path::new(&base)
          .join("OpenVPN Connect")
          .join("resources")
          .join("openvpn.exe"),
      );
    }
  }
  for c in candidates {
    if c.exists() {
      return Some(c);
    }
  }
  // Terakhir, cari di PATH.
  if let Ok(out) = std::process::Command::new("where").arg("openvpn").output() {
    if out.status.success() {
      let text = String::from_utf8_lossy(&out.stdout);
      if let Some(first) = text.lines().next() {
        let p = PathBuf::from(first.trim());
        if p.exists() {
          return Some(p);
        }
      }
    }
  }
  None
}

fn pid_alive(pid: u32) -> bool {
  std::process::Command::new("tasklist")
    .args(["/FI", &format!("PID eq {pid}"), "/NH"])
    .output()
    .map(|o| String::from_utf8_lossy(&o.stdout).contains(&pid.to_string()))
    .unwrap_or(false)
}

fn status_value() -> serde_json::Value {
  let mut g = conn_cell().lock().unwrap();
  let mut state = "disconnected";
  if let Some(pid) = g.pid {
    if pid_alive(pid) {
      state = "connected";
    } else {
      g.pid = None;
      if g.message.is_empty() {
        g.message = "VPN terputus.".into();
      }
    }
  }
  serde_json::json!({
    "state": state,
    "label": g.label,
    "message": g.message,
    "openvpnFound": find_openvpn().is_some(),
    "openvpnDownloadUrl": OPENVPN_DOWNLOAD_URL,
  })
}

pub fn vpn_status() -> serde_json::Value {
  status_value()
}

fn ps_quote(path: &Path) -> String {
  format!("'{}'", path.to_string_lossy().replace('\'', "''"))
}

/// Sambungkan config pilihan. source: "vpnbook" atau "vpngate".
/// Password hanya dipakai sesaat di file auth sementara lalu dihapus,
/// tidak disimpan dan tidak ditulis ke log.
pub async fn connect_vpn(
  data_dir: &Path,
  source: &str,
  country_raw: &str,
  ip_raw: &str,
  username: &str,
  password: &str,
) -> Result<serde_json::Value, String> {
  let Some(exe) = find_openvpn() else {
    return Ok(serde_json::json!({
      "state": "disconnected",
      "label": "",
      "message": "OpenVPN belum terpasang di PC ini, jadi aplikasi belum bisa menyambungkan VPN sendiri. Pasang OpenVPN resmi dulu, lalu coba lagi.",
      "openvpnFound": false,
      "openvpnDownloadUrl": OPENVPN_DOWNLOAD_URL,
      "errorCode": "openvpn_not_found",
    }));
  };
  if username.trim().is_empty() || password.is_empty() {
    return Err("Username dan password VPN harus diisi.".into());
  }
  // Ambil config segar sesuai sumber, selalu TCP.
  let (label, config): (String, Vec<u8>) = if source == "vpnbook" {
    let (code, country_label) = normalize_country(if country_raw.trim().is_empty() {
      "CA"
    } else {
      country_raw
    })?;
    let (host, bytes) = fetch_vpnbook(code, country_label).await?;
    (format!("VPNBook {country_label} TCP 443 ({host})"), bytes)
  } else {
    let (code, country_label) = normalize_country(country_raw)?;
    let csv = fetch_csv().await?;
    let row = parse_csv(&csv, code)
      .into_iter()
      .find(|r| r.server.ip == ip_raw.trim() || r.server.hostname == ip_raw.trim())
      .ok_or_else(|| {
        format!("Server TCP {country_label} itu sudah tidak ada di daftar VPNGate terbaru. Muat ulang daftarnya.")
      })?;
    let bytes = B64
      .decode(row.config_base64.as_bytes())
      .map_err(|_| "Config server dari VPNGate rusak, coba server lain.".to_string())?;
    (
      format!("VPNGate {country_label} TCP {} ({})", row.server.port.unwrap_or(443), row.server.ip),
      bytes,
    )
  };
  let text = String::from_utf8_lossy(&config);
  if config_tcp_port(&text).is_none() || !text.contains("<ca>") {
    return Err("Config itu bukan TCP yang lengkap, jadi tidak disambungkan.".into());
  }
  let work = data_dir.join("vpn-gratis");
  std::fs::create_dir_all(&work)
    .map_err(|e| format!("Tidak bisa membuat folder kerja VPN: {e}"))?;
  let cfg_path = work.join("config.ovpn");
  let auth_path = work.join("auth.txt");
  let log_path = work.join("openvpn.log");
  std::fs::write(&cfg_path, &config)
    .map_err(|e| format!("Tidak bisa menulis config VPN: {e}"))?;
  std::fs::write(&auth_path, format!("{}\n{}\n", username.trim(), password))
    .map_err(|e| format!("Tidak bisa menulis file login sementara: {e}"))?;
  let _ = std::fs::remove_file(&log_path);
  // Jalankan dengan elevasi administrator, Windows menampilkan izinnya.
  let ps = format!(
    "$p = Start-Process -FilePath {} -ArgumentList @('--config', {}, '--auth-user-pass', {}, '--log', {}) -Verb RunAs -WindowStyle Hidden -PassThru; $p.Id",
    ps_quote(&exe),
    ps_quote(&cfg_path),
    ps_quote(&auth_path),
    ps_quote(&log_path),
  );
  let out = tokio::process::Command::new("powershell")
    .args(["-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", &ps])
    .output()
    .await;
  // File auth dihapus sesudah OpenVPN sempat membacanya.
  let auth_cleanup = auth_path.clone();
  tokio::spawn(async move {
    tokio::time::sleep(Duration::from_secs(20)).await;
    let _ = std::fs::remove_file(&auth_cleanup);
  });
  let out = out.map_err(|e| format!("Gagal menjalankan OpenVPN: {e}"))?;
  if !out.status.success() {
    let _ = std::fs::remove_file(&auth_path);
    return Err(
      "OpenVPN tidak jadi jalan. Mungkin izin administrator ditolak. Coba lagi dan setujui izin Windows-nya."
        .into(),
    );
  }
  let pid: Option<u32> = String::from_utf8_lossy(&out.stdout)
    .lines()
    .last()
    .and_then(|l| l.trim().parse::<u32>().ok());
  {
    let mut g = conn_cell().lock().unwrap();
    g.pid = pid;
    g.label = label.clone();
    g.message = format!("Menyambungkan {label}…");
  }
  // Tunggu tanda tersambung atau gagal dari log, maks 45 detik.
  let mut message = format!("Menyambungkan {label}…");
  for _ in 0..45 {
    tokio::time::sleep(Duration::from_secs(1)).await;
    let log = std::fs::read_to_string(&log_path).unwrap_or_default();
    if log.contains("Initialization Sequence Completed") {
      message = format!("Tersambung ke {label}. Seluruh koneksi PC lewat VPN ini.");
      break;
    }
    if log.contains("AUTH_FAILED") {
      message = "Login VPN ditolak. Periksa password-nya, untuk VPNBook lihat password terkini di vpnbook.com.".into();
      break;
    }
    if let Some(pid) = pid {
      if !pid_alive(pid) {
        message = "OpenVPN berhenti sebelum tersambung. Coba server lain.".into();
        break;
      }
    }
  }
  let _ = std::fs::remove_file(&auth_path);
  {
    let mut g = conn_cell().lock().unwrap();
    g.message = message;
  }
  Ok(status_value())
}

/// Putuskan VPN yang disambungkan aplikasi ini.
pub async fn disconnect_vpn() -> Result<serde_json::Value, String> {
  let pid = { conn_cell().lock().unwrap().pid };
  if let Some(pid) = pid {
    // Prosesnya berjalan sebagai administrator, mematikannya juga perlu izin.
    let ps = format!(
      "Start-Process -FilePath 'taskkill' -ArgumentList @('/PID', '{pid}', '/T', '/F') -Verb RunAs -WindowStyle Hidden -Wait"
    );
    let _ = tokio::process::Command::new("powershell")
      .args(["-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", &ps])
      .output()
      .await;
  }
  {
    let mut g = conn_cell().lock().unwrap();
    g.pid = None;
    g.label = String::new();
    g.message = "VPN diputus.".into();
  }
  Ok(status_value())
}

#[cfg(test)]
mod tests {
  use super::*;

  const SAMPLE: &str = "*vpn_servers\n#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64\nvpn-ca-1,203.0.113.10,5000,12,173000000,Canada,CA,3,86400000,100,999,2weeks,Operator, with comma,,Y2xpZW50CnByb3RvIHRjcApyZW1vdGUgMjAzLjAuMTEzLjEgNDQzCjxjYT4KeAo8L2NhPgo=\nvpn-hk-1,203.0.113.20,9000,40,50000000,Hong Kong,HK,1,3600000,10,999,2weeks,Op,,Y2xpZW50CnByb3RvIHRjcApyZW1vdGUgMjAzLjAuMTEzLjEgMTE5NAo8Y2E+CngKPC9jYT4K\nvpn-jp-1,203.0.113.30,99000,5,300000000,Japan,JP,9,86400000,100,999,2weeks,Op,,Y2xpZW50CnByb3RvIHRjcApyZW1vdGUgMjAzLjAuMTEzLjEgNDQzCjxjYT4KeAo8L2NhPgo=\n";

  #[test]
  fn filters_country_and_sorts_by_score() {
    let ca = parse_csv(SAMPLE, "CA");
    assert_eq!(ca.len(), 1);
    assert_eq!(ca[0].server.ip, "203.0.113.10");
    assert_eq!(ca[0].server.speed_mbps, 173.0);
    assert_eq!(ca[0].config_base64, "Y2xpZW50CnByb3RvIHRjcApyZW1vdGUgMjAzLjAuMTEzLjEgNDQzCjxjYT4KeAo8L2NhPgo=");
    let hk = parse_csv(SAMPLE, "HK");
    assert_eq!(hk.len(), 1);
    assert_eq!(hk[0].server.hostname, "vpn-hk-1");
  }

  #[test]
  fn empty_country_is_not_error() {
    assert!(parse_csv(SAMPLE, "CA").len() == 1);
    assert!(parse_csv("*vpn_servers\n", "HK").is_empty());
  }

  #[test]
  fn country_validation() {
    assert_eq!(normalize_country("Kanada").unwrap().0, "CA");
    assert_eq!(normalize_country("hongkong").unwrap().0, "HK");
    assert_eq!(normalize_country("Amerika").unwrap().0, "US");
    assert!(vpnbook_hosts("US").is_some());
    assert!(vpnbook_hosts("HK").is_none());
    assert!(normalize_country("Japan").is_err());
  }
}
