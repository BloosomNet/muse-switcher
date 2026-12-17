// VPN Kanada nempel di aplikasi (VPNBook Shadowsocks).
//
// Sekali klik di UI: unduh sslocal resmi shadowsocks-rust sekali saja ke
// folder data aplikasi, ambil kunci akses VPNBook segar tiap menyalakan
// (password mereka rotasi 1-2 minggu), jalankan sslocal tersembunyi tanpa
// jendela terminal, buka pintu lokal socks5://127.0.0.1:11080.
// Akun dengan Dedicated Proxy socks5://127.0.0.1:11080 langsung jalan.
//
// Password VPNBook tidak pernah ditulis ke repo/log/UI; hanya config lokal
// di folder data aplikasi. Server ini gratis dan dipakai bersama, jangan
// dipakai untuk perbankan.

use crate::models::VpnKanadaState;
use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use serde_json::Value;
use std::io::{Cursor, Read, Write};
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::sync::{Mutex, OnceLock};
use std::time::Duration;

pub const VPN_PROXY_URL: &str = "socks5://127.0.0.1:11080";
const LOCAL_PORT: u16 = 11080;
const SERVER_HOST: &str = "ca225.vpnbook.com";
const VPNBOOK_PAGE: &str = "https://www.vpnbook.com/freevpn/outline-vpn";
const SS_RELEASE_API: &str =
  "https://api.github.com/repos/shadowsocks/shadowsocks-rust/releases/latest";
const SS_DOWNLOAD_PREFIX: &str =
  "https://github.com/shadowsocks/shadowsocks-rust/releases/download/";

struct VpnInner {
  child: Option<tokio::process::Child>,
  state: VpnKanadaState,
}

fn inner() -> &'static Mutex<VpnInner> {
  static CELL: OnceLock<Mutex<VpnInner>> = OnceLock::new();
  CELL.get_or_init(|| {
    Mutex::new(VpnInner {
      child: None,
      state: VpnKanadaState::idle(),
    })
  })
}

pub fn status() -> VpnKanadaState {
  let mut g = inner().lock().unwrap();
  if let Some(child) = g.child.as_mut() {
    match child.try_wait() {
      Ok(Some(_)) => {
        g.child = None;
        g.state.running = false;
        g.state.exit_ip = None;
        g.state.message = "VPN Kanada berhenti. Klik tombolnya untuk menyalakan lagi.".into();
      }
      Ok(None) => {}
      Err(_) => {}
    }
  }
  g.state.clone()
}

fn set_state(running: bool, busy: bool, message: &str, exit_ip: Option<String>) {
  let mut g = inner().lock().unwrap();
  g.state = VpnKanadaState {
    running,
    busy,
    message: message.to_string(),
    exit_ip,
    proxy_url: VPN_PROXY_URL.to_string(),
  };
}

/// Parse kunci akses Kanada dari halaman VPNBook.
/// Mengembalikan (metode, password, port server). Password tidak dilog.
pub fn parse_vpnbook_key(html: &str) -> Option<(String, String, u16)> {
  let needle = format!("@{SERVER_HOST}:");
  let mut search_from = 0usize;
  while let Some(rel) = html[search_from..].find("ss://") {
    let start = search_from + rel + 5;
    let rest = &html[start..];
    if let Some(at) = rest.find(&needle) {
      let encoded = &rest[..at];
      let port_str: String = rest[at + needle.len()..]
        .chars()
        .take_while(|c| c.is_ascii_digit())
        .collect();
      if let Ok(port) = port_str.parse::<u16>() {
        let mut b64 = encoded.replace('-', "+").replace('_', "/");
        while b64.len() % 4 != 0 {
          b64.push('=');
        }
        if let Ok(decoded) = B64.decode(b64.as_bytes()) {
          if let Ok(text) = String::from_utf8(decoded) {
            if let Some((method, password)) = text.split_once(':') {
              if !method.is_empty() && !password.is_empty() {
                return Some((method.to_string(), password.to_string(), port));
              }
            }
          }
        }
      }
    }
    search_from = start;
  }
  None
}

fn http_client() -> Result<reqwest::Client, String> {
  reqwest::Client::builder()
    .timeout(Duration::from_secs(60))
    .user_agent("MuseSwitcher-VpnKanada")
    .build()
    .map_err(|e| format!("Klien HTTP gagal dibuat: {e}"))
}

async fn ensure_sslocal(dir: &Path) -> Result<PathBuf, String> {
  let exe = dir.join("sslocal.exe");
  if exe.is_file() {
    return Ok(exe);
  }
  std::fs::create_dir_all(dir).map_err(|e| format!("Folder VPN gagal dibuat: {e}"))?;
  let client = http_client()?;
  let rel: Value = client
    .get(SS_RELEASE_API)
    .header("Accept", "application/vnd.github+json")
    .send()
    .await
    .map_err(|e| format!("Gagal mengecek rilis shadowsocks-rust: {e}"))?
    .error_for_status()
    .map_err(|e| format!("Rilis shadowsocks-rust tidak bisa diambil: {e}"))?
    .json()
    .await
    .map_err(|e| format!("Data rilis shadowsocks-rust tidak terbaca: {e}"))?;
  let assets = rel
    .get("assets")
    .and_then(|v| v.as_array())
    .ok_or("Rilis shadowsocks-rust tidak punya aset unduhan.")?;
  let asset = assets
    .iter()
    .find(|a| {
      a.get("name")
        .and_then(|v| v.as_str())
        .map(|n| n.ends_with("x86_64-pc-windows-msvc.zip"))
        .unwrap_or(false)
    })
    .ok_or("Aset Windows shadowsocks-rust tidak ditemukan di rilis terbaru.")?;
  let url = asset
    .get("browser_download_url")
    .and_then(|v| v.as_str())
    .ok_or("URL unduhan sslocal tidak ada.")?;
  if !url.starts_with(SS_DOWNLOAD_PREFIX) {
    return Err("URL unduhan sslocal bukan dari rilis resmi shadowsocks-rust, dibatalkan.".into());
  }
  let expected_size = asset.get("size").and_then(|v| v.as_u64());
  let bytes = client
    .get(url)
    .send()
    .await
    .map_err(|e| format!("Unduhan sslocal gagal: {e}"))?
    .error_for_status()
    .map_err(|e| format!("Unduhan sslocal ditolak server: {e}"))?
    .bytes()
    .await
    .map_err(|e| format!("Unduhan sslocal terputus: {e}"))?;
  if let Some(size) = expected_size {
    if bytes.len() as u64 != size {
      return Err("Ukuran unduhan sslocal tidak cocok dengan data rilis, dibatalkan.".into());
    }
  }
  // Rilis shadowsocks-rust tidak menyediakan file checksum terpisah, jadi
  // verifikasi yang bisa dilakukan: HTTPS resmi + ukuran cocok data rilis.
  let mut archive = zip::ZipArchive::new(Cursor::new(bytes.to_vec()))
    .map_err(|e| format!("Paket sslocal tidak bisa dibuka: {e}"))?;
  for i in 0..archive.len() {
    let mut entry = archive
      .by_index(i)
      .map_err(|e| format!("Isi paket sslocal tidak terbaca: {e}"))?;
    let name = entry.name().replace('\\', "/");
    if name == "sslocal.exe" || name.ends_with("/sslocal.exe") {
      let mut buf = Vec::new();
      entry
        .read_to_end(&mut buf)
        .map_err(|e| format!("sslocal.exe gagal diekstrak: {e}"))?;
      let tmp = dir.join("sslocal.exe.tmp");
      {
        let mut f =
          std::fs::File::create(&tmp).map_err(|e| format!("sslocal.exe gagal ditulis: {e}"))?;
        f.write_all(&buf)
          .map_err(|e| format!("sslocal.exe gagal ditulis: {e}"))?;
      }
      std::fs::rename(&tmp, &exe).map_err(|e| format!("sslocal.exe gagal dipasang: {e}"))?;
      return Ok(exe);
    }
  }
  Err("sslocal.exe tidak ada di dalam paket unduhan.".into())
}

async fn fetch_fresh_key() -> Result<(String, String, u16), String> {
  let client = http_client()?;
  let html = client
    .get(VPNBOOK_PAGE)
    .header(
      "User-Agent",
      "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36",
    )
    .send()
    .await
    .map_err(|e| format!("Halaman VPNBook tidak bisa diambil: {e}"))?
    .error_for_status()
    .map_err(|e| format!("Halaman VPNBook menolak: {e}"))?
    .text()
    .await
    .map_err(|e| format!("Halaman VPNBook tidak terbaca: {e}"))?;
  parse_vpnbook_key(&html)
    .ok_or_else(|| "Kunci akses Kanada tidak ditemukan di halaman VPNBook. Coba lagi nanti.".into())
}

async fn check_exit_ip() -> Option<String> {
  let proxy = reqwest::Proxy::all(format!("socks5h://127.0.0.1:{LOCAL_PORT}")).ok()?;
  let client = reqwest::Client::builder()
    .proxy(proxy)
    .timeout(Duration::from_secs(20))
    .build()
    .ok()?;
  let text = client
    .get("https://api.ipify.org")
    .send()
    .await
    .ok()?
    .error_for_status()
    .ok()?
    .text()
    .await
    .ok()?;
  let ip = text.trim().to_string();
  if ip.is_empty() || ip.len() > 64 {
    None
  } else {
    Some(ip)
  }
}

pub async fn start(data_dir: &Path) -> VpnKanadaState {
  if status().running {
    return status();
  }
  // Port sudah dipakai (mis. file .bat lama masih jalan): laporkan jelas,
  // jangan bunuh proses orang lain.
  match std::net::TcpListener::bind(("127.0.0.1", LOCAL_PORT)) {
    Ok(listener) => drop(listener),
    Err(_) => {
      set_state(
        false,
        false,
        "Port 11080 sudah dipakai program lain (mungkin file .bat VPN lama masih jalan). Tutup dulu, lalu klik lagi.",
        None,
      );
      return status();
    }
  }
  set_state(false, true, "Menyalakan VPN Kanada…", None);
  match start_inner(data_dir).await {
    Ok(ip) => {
      let msg = match &ip {
        Some(ip) => format!("VPN Kanada nyala. IP keluar: {ip}"),
        None => "VPN Kanada nyala, tapi cek IP keluar belum berhasil.".to_string(),
      };
      set_state(true, false, &msg, ip);
    }
    Err(e) => {
      shutdown();
      set_state(false, false, &e, None);
    }
  }
  status()
}

async fn start_inner(data_dir: &Path) -> Result<Option<String>, String> {
  let dir = data_dir.join("vpn-kanada");
  let exe = ensure_sslocal(&dir).await?;
  let (method, password, server_port) = fetch_fresh_key().await?;
  let config = serde_json::json!({
    "server": SERVER_HOST,
    "server_port": server_port,
    "method": method,
    "password": password,
    "local_address": "127.0.0.1",
    "local_port": LOCAL_PORT,
    "mode": "tcp_and_udp"
  });
  let config_path = dir.join("config.json");
  std::fs::write(&config_path, config.to_string())
    .map_err(|e| format!("Config VPN gagal ditulis: {e}"))?;

  let mut cmd = tokio::process::Command::new(&exe);
  cmd.arg("-c")
    .arg(&config_path)
    .stdin(Stdio::null())
    .stdout(Stdio::null())
    .stderr(Stdio::null())
    .kill_on_drop(true);
  #[cfg(target_os = "windows")]
  {
    const CREATE_NO_WINDOW: u32 = 0x0800_0000;
    cmd.creation_flags(CREATE_NO_WINDOW);
  }
  let child = cmd
    .spawn()
    .map_err(|e| format!("sslocal gagal dijalankan: {e}"))?;
  {
    let mut g = inner().lock().unwrap();
    g.child = Some(child);
  }

  // Tunggu pintu socks5 siap, sambil memastikan prosesnya tidak mati.
  for _ in 0..50 {
    {
      let mut g = inner().lock().unwrap();
      if let Some(child) = g.child.as_mut() {
        if let Ok(Some(_)) = child.try_wait() {
          g.child = None;
          return Err(
            "sslocal berhenti sendiri. Kunci VPNBook mungkin baru diganti, klik lagi untuk mengambil yang segar."
              .into(),
          );
        }
      }
    }
    if tokio::net::TcpStream::connect(("127.0.0.1", LOCAL_PORT))
      .await
      .is_ok()
    {
      return Ok(check_exit_ip().await);
    }
    tokio::time::sleep(Duration::from_millis(200)).await;
  }
  Err("VPN Kanada tidak kunjung siap dalam 10 detik. Klik lagi untuk mencoba ulang.".into())
}

pub fn stop() -> VpnKanadaState {
  shutdown();
  set_state(false, false, "VPN Kanada mati.", None);
  status()
}

/// Bunuh proses anak bersih. Dipanggil saat dimatikan dan aplikasi ditutup.
pub fn shutdown() {
  let child = {
    let mut g = inner().lock().unwrap();
    g.child.take()
  };
  if let Some(mut child) = child {
    let _ = child.start_kill();
  }
}

pub async fn toggle(data_dir: &Path) -> VpnKanadaState {
  if status().running {
    stop()
  } else {
    start(data_dir).await
  }
}

#[cfg(test)]
mod tests {
  use super::parse_vpnbook_key;
  use base64::{engine::general_purpose::STANDARD as B64, Engine as _};

  #[test]
  fn parses_canada_key_from_fixture() {
    let encoded = B64.encode("chacha20-ietf-poly1305:contoh-password-fixture");
    let html = format!(
      "<a href=\"ss://{encoded}@ca225.vpnbook.com:443#Canada\">key</a>\
       <a href=\"ss://AAAA@us1.vpnbook.com:443\">other</a>"
    );
    let (method, password, port) = parse_vpnbook_key(&html).expect("key harus ketemu");
    assert_eq!(method, "chacha20-ietf-poly1305");
    assert_eq!(password, "contoh-password-fixture");
    assert_eq!(port, 443);
  }

  #[test]
  fn returns_none_without_canada_key() {
    assert!(parse_vpnbook_key("<html>tidak ada kunci</html>").is_none());
  }
}
