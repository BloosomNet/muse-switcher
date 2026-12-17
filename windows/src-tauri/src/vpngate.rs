// Pencari config .ovpn gratis gaya OvpnSpider, sumber daftar publik VPNGate.
//
// Aplikasi hanya mengambil daftar server Kanada dan Hong Kong lalu
// mengunduh file .ovpn pilihan pengguna ke folder Unduhan. Aplikasi tidak
// menjalankan OpenVPN dan tidak meminta hak admin. Pengguna membuka file
// itu sendiri dengan OpenVPN Connect (username dan password: vpn / vpn).
//
// Daftar VPNGate bersifat parsial dan berganti-ganti. Negara yang dicari
// bisa saja kosong pada suatu saat; itu keadaan normal, bukan error.

use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use serde::Serialize;
use std::path::PathBuf;
use std::time::Duration;

const VPNGATE_CSV_URL: &str = "http://www.vpngate.net/api/iphone/";
const MAX_SERVERS: usize = 50;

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
}

struct ParsedRow {
  server: VpnGateServer,
  config_base64: String,
}

/// Normalisasi pilihan negara dari renderer. Hanya Kanada dan Hong Kong.
pub fn normalize_country(raw: &str) -> Result<(&'static str, &'static str), String> {
  match raw.trim().to_ascii_lowercase().as_str() {
    "ca" | "canada" | "kanada" => Ok(("CA", "Kanada")),
    "hk" | "hong kong" | "hongkong" => Ok(("HK", "Hong Kong")),
    _ => Err("Negara hanya boleh Kanada atau Hong Kong".into()),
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
    },
    config_base64: config_base64.trim().to_string(),
  })
}

fn parse_csv(csv: &str, country_code: &str) -> Vec<ParsedRow> {
  let mut rows: Vec<ParsedRow> = csv
    .lines()
    .filter_map(parse_row)
    .filter(|r| r.server.country_code == country_code)
    .filter(|r| !r.config_base64.is_empty())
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
      "Saat ini tidak ada server {label} di daftar VPNGate. Daftarnya berganti-ganti, coba muat ulang beberapa saat lagi."
    )
  } else {
    format!("{} server {label} ditemukan di daftar VPNGate.", servers.len())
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
    "message": "Config tersimpan. Buka file .ovpn itu dengan OpenVPN Connect, username dan password-nya vpn dan vpn. Sesudah tersambung, aplikasi ini ikut lewat VPN tersebut.",
  }))
}

#[cfg(test)]
mod tests {
  use super::*;

  const SAMPLE: &str = "*vpn_servers\n#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64\nvpn-ca-1,203.0.113.10,5000,12,173000000,Canada,CA,3,86400000,100,999,2weeks,Operator, with comma,,QUJD\nvpn-hk-1,203.0.113.20,9000,40,50000000,Hong Kong,HK,1,3600000,10,999,2weeks,Op,,REVG\nvpn-jp-1,203.0.113.30,99000,5,300000000,Japan,JP,9,86400000,100,999,2weeks,Op,,R0hJ\n";

  #[test]
  fn filters_country_and_sorts_by_score() {
    let ca = parse_csv(SAMPLE, "CA");
    assert_eq!(ca.len(), 1);
    assert_eq!(ca[0].server.ip, "203.0.113.10");
    assert_eq!(ca[0].server.speed_mbps, 173.0);
    assert_eq!(ca[0].config_base64, "QUJD");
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
    assert!(normalize_country("Japan").is_err());
  }
}
