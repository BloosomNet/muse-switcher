// VPN Config: user menempel link config (vless://, vmess://, trojan://,
// ss://, mis. dari vpnlk.online), aplikasi menjalankannya lewat Xray-core
// resmi jadi pintu lokal socks5://127.0.0.1:11081 untuk akun-akun Muse.
//
// Config user adalah rahasia: tidak pernah ditulis ke log/UI selain kolom
// tempelnya sendiri, hanya disimpan di setting aplikasi dan file config
// Xray di folder data aplikasi. Server gratis milik orang asing, jangan
// dipakai untuk perbankan atau hal sensitif.

use crate::models::VpnConfigState;
use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use serde_json::{json, Map, Value};
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::io::{Cursor, Read, Write};
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::sync::{Mutex, OnceLock};
use std::time::Duration;

pub const VPN_CONFIG_PROXY_URL: &str = "socks5://127.0.0.1:11081";
const LOCAL_PORT: u16 = 11081;
// URL unduhan langsung rilis terbaru (tanpa API GitHub, jadi tidak kena
// batas permintaan API). Checksum .dgst dari rilis yang sama.
const XRAY_ZIP_URL: &str =
  "https://github.com/XTLS/Xray-core/releases/latest/download/Xray-windows-64.zip";
const XRAY_DGST_URL: &str =
  "https://github.com/XTLS/Xray-core/releases/latest/download/Xray-windows-64.zip.dgst";

pub const GLOBAL_KEY: &str = "global";
pub const ACCOUNT_PORT_START: u16 = 11082;

struct Instance {
  child: Option<tokio::process::Child>,
  state: VpnConfigState,
  stderr: Vec<String>,
  port: u16,
}

fn instances() -> &'static Mutex<HashMap<String, Instance>> {
  static CELL: OnceLock<Mutex<HashMap<String, Instance>>> = OnceLock::new();
  CELL.get_or_init(|| Mutex::new(HashMap::new()))
}

fn idle_state(key: &str, port: u16) -> VpnConfigState {
  let mut st = VpnConfigState::idle();
  st.proxy_url = format!("socks5://127.0.0.1:{port}");
  st.port = Some(port);
  st.account_id = if key == GLOBAL_KEY { None } else { Some(key.to_string()) };
  st
}

pub fn status() -> VpnConfigState {
  status_for(GLOBAL_KEY, LOCAL_PORT)
}

pub fn status_for(key: &str, port: u16) -> VpnConfigState {
  let mut g = instances().lock().unwrap();
  let inst = g.entry(key.to_string()).or_insert_with(|| Instance {
    child: None,
    state: idle_state(key, port),
    stderr: Vec::new(),
    port,
  });
  if inst.port != port && inst.child.is_none() {
    inst.port = port;
    inst.state = idle_state(key, port);
  }
  if let Some(child) = inst.child.as_mut() {
    if let Ok(Some(_)) = child.try_wait() {
      inst.child = None;
      inst.state.running = false;
      inst.state.exit_ip = None;
      let tail = inst.stderr.join("\n");
      inst.state.message = if tail.trim().is_empty() {
        "VPN Config berhenti. Servernya mungkin mati, coba config lain.".into()
      } else {
        format!("VPN Config berhenti. {}", explain_xray_error(&tail))
      };
    }
  }
  inst.state.clone()
}

/// Terjemahkan error Xray jadi pesan aman: tanpa config, UUID, password,
/// atau token panjang. Alasan asli tetap disebut supaya bisa diperbaiki.
fn explain_xray_error(raw: &str) -> String {
  let lower = raw.to_lowercase();
  let hint = if lower.contains("allowinsecure") {
    "Config memakai allowInsecure yang sudah dihapus Xray terbaru. Update aplikasi lalu coba config yang sama lagi."
  } else if lower.contains("address already in use") || lower.contains("bind") {
    "Port 11081 bentrok dengan program lain. Tutup program itu lalu coba lagi."
  } else if lower.contains("publickey") || lower.contains("shortid") || lower.contains("reality") {
    "Bagian REALITY config (pbk/sid/sni) tidak cocok. Salin ulang config-nya utuh atau coba config lain."
  } else if lower.contains("fingerprint") {
    "Fingerprint TLS config tidak dikenal Xray. Coba config lain."
  } else if lower.contains("certificate") || lower.contains("tls") {
    "Sertifikat/TLS server ditolak. Servernya mungkin memakai sni samaran, coba config lain."
  } else if lower.contains("unknown") && (lower.contains("transport") || lower.contains("network")) {
    "Transport config tidak didukung Xray. Coba config tcp/ws/grpc."
  } else if lower.contains("permission") || lower.contains("access is denied") {
    "Xray-core tidak bisa dijalankan, mungkin diblokir antivirus. Izinkan xray.exe di antivirus lalu coba lagi."
  } else {
    "Config-nya ditolak Xray-core. Coba config lain dari sumbernya."
  };
  // Baris terakhir yang bermakna, dibersihkan dari rahasia.
  let detail = raw
    .lines()
    .rev()
    .map(|l| l.trim())
    .find(|l| l.len() > 10 && !l.contains("Xray 2") && !l.contains("Reading config"))
    .unwrap_or("");
  let clean: String = detail
    .split_whitespace()
    .map(|w| {
      let bare = w.trim_matches(|c: char| !c.is_ascii_alphanumeric() && c != '-' && c != '_' && c != '.');
      if is_uuid(bare) || bare.len() > 40 {
        "[disembunyikan]"
      } else {
        w
      }
    })
    .collect::<Vec<_>>()
    .join(" ");
  let clean: String = clean.chars().take(220).collect();
  if clean.is_empty() {
    hint.to_string()
  } else {
    format!("{hint} (Xray: {clean})")
  }
}

fn set_state(key: &str, port: u16, running: bool, busy: bool, message: &str, exit_ip: Option<String>) {
  let mut g = instances().lock().unwrap();
  let inst = g.entry(key.to_string()).or_insert_with(|| Instance {
    child: None,
    state: idle_state(key, port),
    stderr: Vec::new(),
    port,
  });
  inst.port = port;
  inst.state.running = running;
  inst.state.busy = busy;
  inst.state.message = message.to_string();
  inst.state.exit_ip = exit_ip;
  inst.state.proxy_url = format!("socks5://127.0.0.1:{port}");
  inst.state.port = Some(port);
  inst.state.account_id = if key == GLOBAL_KEY { None } else { Some(key.to_string()) };
}

// ---------- Parser config ----------

fn pct_decode(s: &str) -> String {
  let bytes = s.as_bytes();
  let mut out: Vec<u8> = Vec::with_capacity(bytes.len());
  let mut i = 0;
  while i < bytes.len() {
    if bytes[i] == b'%' && i + 2 < bytes.len() {
      let hex = std::str::from_utf8(&bytes[i + 1..i + 3]).unwrap_or("");
      if let Ok(v) = u8::from_str_radix(hex, 16) {
        out.push(v);
        i += 3;
        continue;
      }
    }
    out.push(if bytes[i] == b'+' { b' ' } else { bytes[i] });
    i += 1;
  }
  String::from_utf8_lossy(&out).into_owned()
}

fn b64_decode_flex(s: &str) -> Option<Vec<u8>> {
  let mut t = s.trim().replace('-', "+").replace('_', "/");
  while t.len() % 4 != 0 {
    t.push('=');
  }
  B64.decode(t.as_bytes()).ok()
}

fn parse_query(q: &str) -> HashMap<String, String> {
  let mut map = HashMap::new();
  for pair in q.split('&') {
    if pair.is_empty() {
      continue;
    }
    let (k, v) = pair.split_once('=').unwrap_or((pair, ""));
    map.insert(pct_decode(k).to_lowercase(), pct_decode(v));
  }
  map
}

struct LinkParts {
  userinfo: String,
  host: String,
  port: u16,
  query: HashMap<String, String>,
  name: String,
}

/// Pecah "userinfo@host:port?query#nama" (bagian sesudah scheme://).
fn split_link(rest: &str) -> Result<LinkParts, String> {
  let (main, name) = match rest.split_once('#') {
    Some((m, n)) => (m, pct_decode(n)),
    None => (rest, String::new()),
  };
  let (authority, query) = match main.split_once('?') {
    Some((a, q)) => (a, parse_query(q)),
    None => (main, HashMap::new()),
  };
  let (userinfo, hostport) = authority
    .rsplit_once('@')
    .ok_or("Config tidak valid: bagian server (@host:port) tidak ditemukan.")?;
  let (host, port_str) = if let Some(stripped) = hostport.strip_prefix('[') {
    let (h, p) = stripped
      .split_once("]:")
      .ok_or("Config tidak valid: alamat IPv6 server tidak terbaca.")?;
    (h.to_string(), p)
  } else {
    let (h, p) = hostport
      .rsplit_once(':')
      .ok_or("Config tidak valid: port server tidak ditemukan.")?;
    (h.to_string(), p)
  };
  let host = pct_decode(&host);
  if host.is_empty() || host.contains(char::is_whitespace) {
    return Err("Config tidak valid: alamat server kosong atau aneh.".into());
  }
  let port: u16 = port_str
    .trim_end_matches('/')
    .parse()
    .map_err(|_| "Config tidak valid: port server bukan angka 1-65535.".to_string())?;
  if port == 0 {
    return Err("Config tidak valid: port server tidak boleh 0.".into());
  }
  Ok(LinkParts {
    userinfo: pct_decode(userinfo),
    host,
    port,
    query,
    name,
  })
}

fn is_uuid(s: &str) -> bool {
  let parts: Vec<&str> = s.split('-').collect();
  parts.len() == 5
    && [8, 4, 4, 4, 12]
      .iter()
      .zip(parts.iter())
      .all(|(len, p)| p.len() == *len && p.chars().all(|c| c.is_ascii_hexdigit()))
}

const FINGERPRINTS: &[&str] = &[
  "chrome", "firefox", "safari", "ios", "android", "edge", "360", "qq", "random", "randomized",
];

fn valid_fingerprint(q: &HashMap<String, String>) -> Option<String> {
  q.get("fp")
    .map(|v| v.trim().to_lowercase())
    .filter(|v| FINGERPRINTS.contains(&v.as_str()))
}

fn is_domain(s: &str) -> bool {
  !s.is_empty()
    && s.contains('.')
    && s.chars()
      .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '-')
    && s.parse::<std::net::IpAddr>().is_err()
}

/// Hasil streamSettings + catatan aman untuk ditampilkan ke user.
struct StreamOut {
  value: Value,
  notes: Vec<String>,
}

fn stream_settings(
  network: &str,
  security: &str,
  sni: &str,
  host_header: &str,
  path: &str,
  server_host: &str,
  q: &HashMap<String, String>,
) -> Result<StreamOut, String> {
  let mut notes: Vec<String> = Vec::new();
  let net = match network.to_lowercase().as_str() {
    "" | "tcp" | "raw" => "tcp",
    "ws" | "websocket" => "ws",
    "grpc" => "grpc",
    "httpupgrade" => "httpupgrade",
    "xhttp" | "splithttp" => "xhttp",
    other => {
      return Err(format!(
        "Config memakai transport \"{other}\" yang belum didukung aplikasi. Coba config lain (tcp/ws/grpc)."
      ))
    }
  };
  let mut stream = Map::new();
  stream.insert("network".into(), json!(net));
  match security.to_lowercase().as_str() {
    "" | "none" => {}
    "tls" => {
      stream.insert("security".into(), json!("tls"));
      let mut tls = Map::new();
      let server_name = if !sni.is_empty() {
        sni
      } else if !host_header.is_empty() {
        host_header
      } else {
        ""
      };
      if !server_name.is_empty() {
        tls.insert("serverName".into(), json!(server_name));
      }
      if let Some(fp) = valid_fingerprint(q) {
        tls.insert("fingerprint".into(), json!(fp));
      }
      if let Some(alpn) = q.get("alpn").filter(|v| !v.is_empty()) {
        let list: Vec<&str> = alpn
          .split(',')
          .map(|s| s.trim())
          .filter(|s| matches!(*s, "h2" | "http/1.1" | "h3"))
          .collect();
        if !list.is_empty() {
          tls.insert("alpn".into(), json!(list));
        }
      }
      // Xray-core terbaru menghapus allowInsecure (config yang memuatnya
      // ditolak total). Penggantinya verifyPeerCertByName: sertifikat
      // diverifikasi terhadap nama server asli, bukan sni samaran.
      if let Some(pcs) = q.get("pcs").filter(|v| !v.is_empty()) {
        tls.insert("pinnedPeerCertSha256".into(), json!(pcs));
      }
      if let Some(vcn) = q.get("vcn").filter(|v| !v.is_empty()) {
        tls.insert("verifyPeerCertByName".into(), json!(vcn));
      } else if matches!(
        q.get("allowinsecure").or_else(|| q.get("insecure")).map(|v| v.as_str()),
        Some("1") | Some("true")
      ) {
        let verify_name = if is_domain(server_host) {
          server_host
        } else if !server_name.is_empty() {
          server_name
        } else {
          host_header
        };
        if !verify_name.is_empty() {
          tls.insert("verifyPeerCertByName".into(), json!(verify_name));
        }
        notes.push(
          "Config ini minta sertifikat server tidak diverifikasi (allowInsecure); aplikasi memverifikasinya terhadap nama server asli supaya Xray terbaru tetap jalan."
            .into(),
        );
      }
      stream.insert("tlsSettings".into(), Value::Object(tls));
    }
    "reality" => {
      stream.insert("security".into(), json!("reality"));
      let pbk = q
        .get("pbk")
        .filter(|v| !v.is_empty())
        .ok_or("Config REALITY tidak valid: kunci publik (pbk) kosong.")?;
      if b64_decode_flex(pbk).map(|b| b.len()) != Some(32) {
        return Err(
          "Config REALITY tidak valid: kunci publik (pbk) bukan kunci 32 byte. Salin ulang config-nya utuh."
            .into(),
        );
      }
      let mut reality = Map::new();
      reality.insert(
        "serverName".into(),
        json!(if sni.is_empty() { server_host } else { sni }),
      );
      reality.insert(
        "fingerprint".into(),
        json!(valid_fingerprint(q).unwrap_or_else(|| "chrome".into())),
      );
      reality.insert("publicKey".into(), json!(pbk));
      if let Some(sid) = q.get("sid").filter(|v| !v.is_empty()) {
        if sid.len() % 2 == 0
          && sid.len() <= 16
          && sid.chars().all(|c| c.is_ascii_hexdigit())
        {
          reality.insert("shortId".into(), json!(sid));
        } else {
          return Err(
            "Config REALITY tidak valid: shortId (sid) harus hex genap maksimal 16 karakter."
              .into(),
          );
        }
      }
      if let Some(spx) = q.get("spx").filter(|v| !v.is_empty()) {
        let spx = if spx.starts_with('/') {
          spx.clone()
        } else {
          format!("/{spx}")
        };
        reality.insert("spiderX".into(), json!(spx));
      }
      stream.insert("realitySettings".into(), Value::Object(reality));
    }
    other => {
      return Err(format!(
        "Config memakai keamanan \"{other}\" yang belum didukung aplikasi. Coba config lain (tls/reality)."
      ))
    }
  }
  match net {
    "ws" => {
      let mut ws = Map::new();
      ws.insert(
        "path".into(),
        json!(if path.is_empty() { "/" } else { path }),
      );
      if !host_header.is_empty() {
        ws.insert("headers".into(), json!({ "Host": host_header }));
      }
      stream.insert("wsSettings".into(), Value::Object(ws));
    }
    "httpupgrade" => {
      // Xray menolak headers Host di httpupgrade, pakai field host.
      let mut hu = Map::new();
      hu.insert(
        "path".into(),
        json!(if path.is_empty() { "/" } else { path }),
      );
      if !host_header.is_empty() {
        hu.insert("host".into(), json!(host_header));
      }
      stream.insert("httpupgradeSettings".into(), Value::Object(hu));
    }
    "grpc" => {
      let mut grpc = Map::new();
      grpc.insert(
        "serviceName".into(),
        json!(path.trim_start_matches('/')),
      );
      if q.get("mode").map(|v| v.as_str()) == Some("multi") {
        grpc.insert("multiMode".into(), json!(true));
      }
      stream.insert("grpcSettings".into(), Value::Object(grpc));
    }
    "xhttp" => {
      let mut xh = Map::new();
      xh.insert("path".into(), json!(if path.is_empty() { "/" } else { path }));
      if !host_header.is_empty() {
        xh.insert("host".into(), json!(host_header));
      }
      if let Some(mode) = q
        .get("mode")
        .map(|v| v.trim().to_lowercase())
        .filter(|v| matches!(v.as_str(), "auto" | "stream-up" | "packet-up" | "stream-one"))
      {
        xh.insert("mode".into(), json!(mode));
      }
      stream.insert("xhttpSettings".into(), Value::Object(xh));
    }
    _ => {
      // tcp dengan header http (type=http) dari vmess/vless.
      if q.get("headertype").map(|v| v.to_lowercase()).as_deref() == Some("http") {
        let paths: Vec<&str> = if path.is_empty() { vec!["/"] } else { path.split(',').collect() };
        let hosts: Vec<&str> = host_header.split(',').filter(|s| !s.is_empty()).collect();
        stream.insert(
          "tcpSettings".into(),
          json!({
            "header": {
              "type": "http",
              "request": {
                "version": "1.1",
                "method": "GET",
                "path": paths,
                "headers": { "Host": hosts, "User-Agent": ["Mozilla/5.0"], "Accept-Encoding": ["gzip, deflate"], "Connection": ["keep-alive"] }
              }
            }
          }),
        );
      }
    }
  }
  Ok(StreamOut {
    value: Value::Object(stream),
    notes,
  })
}

/// flow xtls-rprx-vision hanya sah di tcp + tls/reality; di luar itu
/// Xray menolak start, jadi dibuang dengan catatan.
fn usable_flow(
  q: &HashMap<String, String>,
  network: &str,
  security: &str,
  notes: &mut Vec<String>,
) -> Option<String> {
  let flow = q.get("flow").filter(|v| !v.is_empty())?;
  let net_ok = matches!(network.to_lowercase().as_str(), "" | "tcp" | "raw");
  let sec_ok = matches!(security.to_lowercase().as_str(), "tls" | "reality");
  if net_ok && sec_ok {
    Some(flow.clone())
  } else {
    notes.push(format!(
      "flow {flow} diabaikan karena hanya sah di tcp+tls/reality."
    ));
    None
  }
}

fn wrap_xray_config(outbound: Value, port: u16) -> Value {
  json!({
    "log": { "loglevel": "warning" },
    "inbounds": [{
      "tag": "socks-in",
      "listen": "127.0.0.1",
      "port": port,
      "protocol": "socks",
      "settings": { "auth": "noauth", "udp": true }
    }],
    "outbounds": [
      outbound,
      { "tag": "direct", "protocol": "freedom" },
      { "tag": "block", "protocol": "blackhole" }
    ]
  })
}

pub struct ParsedConfig {
  pub protocol: String,
  pub label: String,
  pub xray_json: Value,
  pub notes: Vec<String>,
}

/// Ambil link config pertama dari teks tempelan user.
fn extract_link(text: &str) -> Option<String> {
  let lower = text.to_lowercase();
  let mut best: Option<usize> = None;
  for scheme in ["vless://", "vmess://", "trojan://", "ss://"] {
    if let Some(pos) = lower.find(scheme) {
      if best.map(|b| pos < b).unwrap_or(true) {
        best = Some(pos);
      }
    }
  }
  let start = best?;
  let link: String = text[start..]
    .chars()
    .take_while(|c| !c.is_whitespace() && *c != '"' && *c != '\'' && *c != '<' && *c != '>')
    .collect();
  Some(link)
}

pub fn parse_config(text: &str) -> Result<ParsedConfig, String> {
  parse_config_port(text, LOCAL_PORT)
}

pub fn parse_config_port(text: &str, port: u16) -> Result<ParsedConfig, String> {
  let link = extract_link(text).ok_or(
    "Config tidak dikenali. Tempel link vless://, vmess://, trojan://, atau ss:// (mis. dari vpnlk.online).",
  )?;
  let (scheme, rest) = link.split_once("://").unwrap();
  match scheme.to_lowercase().as_str() {
    "vmess" => parse_vmess(rest, port),
    "vless" => parse_vless(rest, port),
    "trojan" => parse_trojan(rest, port),
    "ss" => parse_ss(rest, port),
    _ => Err("Config tidak dikenali.".into()),
  }
}

/// Label aman untuk UI: protokol + nama config/host, tanpa rahasia.
pub fn describe(text: &str) -> Option<String> {
  parse_config(text).ok().map(|p| p.label)
}

fn parse_vmess(rest: &str, local_port: u16) -> Result<ParsedConfig, String> {
  let body = rest.split('#').next().unwrap_or(rest);
  let decoded = b64_decode_flex(body)
    .ok_or("Config VMess tidak valid: isinya bukan base64 yang terbaca.")?;
  let v: Value = serde_json::from_slice(&decoded)
    .map_err(|_| "Config VMess tidak valid: isinya bukan JSON VMess.".to_string())?;
  let get = |k: &str| -> String {
    match v.get(k) {
      Some(Value::String(s)) => s.clone(),
      Some(Value::Number(n)) => n.to_string(),
      _ => String::new(),
    }
  };
  let host = get("add");
  let port: u16 = get("port")
    .parse()
    .map_err(|_| "Config VMess tidak valid: port server tidak terbaca.".to_string())?;
  let id = get("id");
  if host.is_empty() || port == 0 {
    return Err("Config VMess tidak valid: alamat atau port server kosong.".into());
  }
  if !is_uuid(&id) {
    return Err("Config VMess tidak valid: UUID tidak terbaca.".into());
  }
  let alter_id: u64 = get("aid").parse().unwrap_or(0);
  let scy = {
    let s = get("scy").to_lowercase();
    if matches!(
      s.as_str(),
      "auto" | "aes-128-gcm" | "chacha20-poly1305" | "none" | "zero"
    ) {
      s
    } else {
      "auto".to_string()
    }
  };
  let mut q = HashMap::new();
  if get("type") == "http" {
    q.insert("headertype".into(), "http".into());
  }
  if !get("fp").is_empty() {
    q.insert("fp".into(), get("fp"));
  }
  if !get("alpn").is_empty() {
    q.insert("alpn".into(), get("alpn"));
  }
  if matches!(get("allowInsecure").as_str(), "1" | "true") {
    q.insert("allowinsecure".into(), "1".into());
  }
  let stream = stream_settings(&get("net"), &get("tls"), &get("sni"), &get("host"), &get("path"), &host, &q)?;
  let name = get("ps");
  let label = if name.is_empty() {
    format!("VMess · {host}")
  } else {
    format!("VMess · {name}")
  };
  Ok(ParsedConfig {
    protocol: "vmess".into(),
    label,
    xray_json: wrap_xray_config(json!({
      "tag": "proxy",
      "protocol": "vmess",
      "settings": { "vnext": [{
        "address": host,
        "port": port,
        "users": [{ "id": id, "alterId": alter_id, "security": scy }]
      }]},
      "streamSettings": stream.value
    }), local_port),
    notes: stream.notes,
  })
}

fn parse_vless(rest: &str, local_port: u16) -> Result<ParsedConfig, String> {
  let p = split_link(rest)?;
  if !is_uuid(&p.userinfo) {
    return Err("Config VLESS tidak valid: UUID tidak terbaca.".into());
  }
  let q = &p.query;
  let security = q.get("security").map(|v| v.as_str()).unwrap_or("none");
  let sni = q.get("sni").map(|v| v.as_str()).unwrap_or("");
  let host_header = q.get("host").map(|v| v.as_str()).unwrap_or("");
  let path = q
    .get("path")
    .or_else(|| q.get("servicename"))
    .map(|v| v.as_str())
    .unwrap_or("");
  let stream = stream_settings(
    q.get("type").map(|v| v.as_str()).unwrap_or("tcp"),
    security,
    sni,
    host_header,
    path,
    &p.host,
    q,
  )?;
  let mut user = Map::new();
  user.insert("id".into(), json!(p.userinfo));
  let encryption = q
    .get("encryption")
    .filter(|v| !v.is_empty())
    .map(|v| v.as_str())
    .unwrap_or("none");
  if encryption != "none" && !encryption.starts_with("mlkem768x25519plus.") {
    return Err(format!(
      "Config VLESS memakai encryption \"{encryption}\" yang tidak dikenal Xray. Coba config lain."
    ));
  }
  user.insert("encryption".into(), json!(encryption));
  let mut notes = stream.notes.clone();
  if let Some(flow) = usable_flow(
    q,
    q.get("type").map(|v| v.as_str()).unwrap_or("tcp"),
    security,
    &mut notes,
  ) {
    user.insert("flow".into(), json!(flow));
  }
  let label = if p.name.is_empty() {
    format!("VLESS · {}", p.host)
  } else {
    format!("VLESS · {}", p.name)
  };
  Ok(ParsedConfig {
    protocol: "vless".into(),
    label,
    xray_json: wrap_xray_config(json!({
      "tag": "proxy",
      "protocol": "vless",
      "settings": { "vnext": [{
        "address": p.host,
        "port": p.port,
        "users": [Value::Object(user)]
      }]},
      "streamSettings": stream.value
    }), local_port),
    notes,
  })
}

fn parse_trojan(rest: &str, local_port: u16) -> Result<ParsedConfig, String> {
  let p = split_link(rest)?;
  if p.userinfo.is_empty() {
    return Err("Config Trojan tidak valid: password kosong.".into());
  }
  let q = &p.query;
  // Trojan bawaan TLS kecuali security=none eksplisit.
  let security = q.get("security").map(|v| v.as_str()).unwrap_or("tls");
  let sni = q
    .get("sni")
    .or_else(|| q.get("peer"))
    .map(|v| v.as_str())
    .unwrap_or("");
  let host_header = q.get("host").map(|v| v.as_str()).unwrap_or("");
  let path = q
    .get("path")
    .or_else(|| q.get("servicename"))
    .map(|v| v.as_str())
    .unwrap_or("");
  let stream = stream_settings(
    q.get("type").map(|v| v.as_str()).unwrap_or("tcp"),
    security,
    sni,
    host_header,
    path,
    &p.host,
    q,
  )?;
  let mut server = Map::new();
  server.insert("address".into(), json!(p.host));
  server.insert("port".into(), json!(p.port));
  server.insert("password".into(), json!(p.userinfo));
  let mut notes = stream.notes.clone();
  if let Some(flow) = usable_flow(
    q,
    q.get("type").map(|v| v.as_str()).unwrap_or("tcp"),
    security,
    &mut notes,
  ) {
    server.insert("flow".into(), json!(flow));
  }
  let label = if p.name.is_empty() {
    format!("Trojan · {}", p.host)
  } else {
    format!("Trojan · {}", p.name)
  };
  Ok(ParsedConfig {
    protocol: "trojan".into(),
    label,
    xray_json: wrap_xray_config(json!({
      "tag": "proxy",
      "protocol": "trojan",
      "settings": { "servers": [Value::Object(server)] },
      "streamSettings": stream.value
    }), local_port),
    notes,
  })
}

const SS_METHODS: &[&str] = &[
  "aes-128-gcm",
  "aes-256-gcm",
  "chacha20-ietf-poly1305",
  "xchacha20-ietf-poly1305",
  "2022-blake3-aes-128-gcm",
  "2022-blake3-aes-256-gcm",
  "2022-blake3-chacha20-poly1305",
];

fn parse_ss(rest: &str, local_port: u16) -> Result<ParsedConfig, String> {
  // Bentuk SIP002: ss://base64(method:pass)@host:port?plugin=..#nama
  // Bentuk lama:   ss://base64(method:pass@host:port)#nama
  let (main, name) = match rest.split_once('#') {
    Some((m, n)) => (m, pct_decode(n)),
    None => (rest, String::new()),
  };
  let (method, password, host, port);
  if main.contains('@') {
    let p = split_link(rest)?;
    if p.query.contains_key("plugin") {
      return Err(
        "Config Shadowsocks ini memakai plugin yang belum didukung aplikasi. Coba config ss:// tanpa plugin, atau vless/vmess/trojan."
          .into(),
      );
    }
    // userinfo bisa base64(method:pass) atau method:pass polos.
    let cred = if p.userinfo.contains(':') {
      p.userinfo.clone()
    } else {
      b64_decode_flex(&p.userinfo)
        .and_then(|b| String::from_utf8(b).ok())
        .ok_or("Config Shadowsocks tidak valid: kredensial tidak terbaca.")?
    };
    let (m, pw) = cred
      .split_once(':')
      .ok_or("Config Shadowsocks tidak valid: metode dan password tidak terbaca.")?;
    method = m.to_lowercase();
    password = pw.to_string();
    host = p.host;
    port = p.port;
  } else {
    let decoded = b64_decode_flex(main.trim_end_matches('/'))
      .and_then(|b| String::from_utf8(b).ok())
      .ok_or("Config Shadowsocks tidak valid: isinya tidak terbaca.")?;
    let p = split_link(&decoded)?;
    let (m, pw) = p
      .userinfo
      .split_once(':')
      .ok_or("Config Shadowsocks tidak valid: metode dan password tidak terbaca.")?;
    method = m.to_lowercase();
    password = pw.to_string();
    host = p.host;
    port = p.port;
  }
  if !SS_METHODS.contains(&method.as_str()) {
    return Err(format!(
      "Config Shadowsocks memakai metode \"{method}\" yang sudah tidak didukung Xray terbaru. Coba config ss aes-gcm/chacha20, atau vless/vmess/trojan."
    ));
  }
  if password.is_empty() {
    return Err("Config Shadowsocks tidak valid: password kosong.".into());
  }
  if method.starts_with("2022-") {
    let want = if method.contains("aes-128") { 16 } else { 32 };
    if b64_decode_flex(&password).map(|b| b.len()) != Some(want) {
      return Err(
        "Config Shadowsocks 2022 tidak valid: password harus kunci base64 utuh. Salin ulang config-nya."
          .into(),
      );
    }
  }
  let label = if name.is_empty() {
    format!("Shadowsocks · {host}")
  } else {
    format!("Shadowsocks · {name}")
  };
  Ok(ParsedConfig {
    protocol: "shadowsocks".into(),
    label,
    xray_json: wrap_xray_config(json!({
      "tag": "proxy",
      "protocol": "shadowsocks",
      "settings": { "servers": [{
        "address": host,
        "port": port,
        "method": method,
        "password": password
      }]}
    }), local_port),
    notes: Vec::new(),
  })
}

// ---------- Unduh Xray-core resmi + verifikasi SHA256 ----------

fn http_client() -> Result<reqwest::Client, String> {
  reqwest::Client::builder()
    .timeout(Duration::from_secs(120))
    .user_agent("MuseSwitcher-VpnConfig")
    .build()
    .map_err(|e| format!("Klien HTTP gagal dibuat: {e}"))
}

fn parse_dgst_sha256(text: &str) -> Option<String> {
  for line in text.lines() {
    let line = line.trim();
    if let Some(rest) = line.strip_prefix("SHA2-256=") {
      let hex = rest.trim().to_lowercase();
      if hex.len() == 64 && hex.chars().all(|c| c.is_ascii_hexdigit()) {
        return Some(hex);
      }
    }
  }
  None
}

async fn xray_binary_ok(exe: &Path) -> bool {
  let size_ok = std::fs::metadata(exe).map(|m| m.len() > 1_000_000).unwrap_or(false);
  if !size_ok {
    return false;
  }
  let mut cmd = tokio::process::Command::new(exe);
  cmd.arg("version").stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null());
  #[cfg(target_os = "windows")]
  {
    const CREATE_NO_WINDOW: u32 = 0x0800_0000;
    cmd.creation_flags(CREATE_NO_WINDOW);
  }
  matches!(
    tokio::time::timeout(Duration::from_secs(10), cmd.status()).await,
    Ok(Ok(st)) if st.success()
  )
}

async fn ensure_xray(dir: &Path) -> Result<PathBuf, String> {
  let exe = dir.join("xray.exe");
  if exe.is_file() {
    if xray_binary_ok(&exe).await {
      return Ok(exe);
    }
    // Binary rusak/dipotong antivirus: hapus dan unduh ulang terverifikasi.
    let _ = std::fs::remove_file(&exe);
  }
  std::fs::create_dir_all(dir).map_err(|e| format!("Folder VPN Config gagal dibuat: {e}"))?;
  let client = http_client()?;
  let zip_url = XRAY_ZIP_URL;
  let dgst_url = XRAY_DGST_URL;
  let dgst_text = client
    .get(dgst_url)
    .send()
    .await
    .map_err(|e| format!("Checksum Xray-core gagal diambil: {e}"))?
    .error_for_status()
    .map_err(|e| format!("Checksum Xray-core ditolak server: {e}"))?
    .text()
    .await
    .map_err(|e| format!("Checksum Xray-core tidak terbaca: {e}"))?;
  let expected = parse_dgst_sha256(&dgst_text)
    .ok_or("Checksum SHA256 Xray-core tidak terbaca, dibatalkan demi keamanan.")?;
  let bytes = client
    .get(zip_url)
    .send()
    .await
    .map_err(|e| format!("Unduhan Xray-core gagal: {e}"))?
    .error_for_status()
    .map_err(|e| format!("Unduhan Xray-core ditolak server: {e}"))?
    .bytes()
    .await
    .map_err(|e| format!("Unduhan Xray-core terputus: {e}"))?;
  let actual = format!("{:x}", Sha256::digest(&bytes));
  if actual != expected {
    return Err(
      "Checksum Xray-core tidak cocok dengan rilis resmi, unduhan dibatalkan demi keamanan.".into(),
    );
  }
  let mut archive = zip::ZipArchive::new(Cursor::new(bytes.to_vec()))
    .map_err(|e| format!("Paket Xray-core tidak bisa dibuka: {e}"))?;
  let mut found = false;
  for i in 0..archive.len() {
    let mut entry = archive
      .by_index(i)
      .map_err(|e| format!("Isi paket Xray-core tidak terbaca: {e}"))?;
    let name = entry.name().replace('\\', "/");
    let base = name.rsplit('/').next().unwrap_or("");
    if matches!(base, "xray.exe" | "geoip.dat" | "geosite.dat") {
      let mut buf = Vec::new();
      entry
        .read_to_end(&mut buf)
        .map_err(|e| format!("{base} gagal diekstrak: {e}"))?;
      let tmp = dir.join(format!("{base}.tmp"));
      {
        let mut f =
          std::fs::File::create(&tmp).map_err(|e| format!("{base} gagal ditulis: {e}"))?;
        f.write_all(&buf)
          .map_err(|e| format!("{base} gagal ditulis: {e}"))?;
      }
      std::fs::rename(&tmp, dir.join(base)).map_err(|e| format!("{base} gagal dipasang: {e}"))?;
      if base == "xray.exe" {
        found = true;
      }
    }
  }
  if !found {
    return Err("xray.exe tidak ada di dalam paket unduhan.".into());
  }
  Ok(exe)
}

async fn check_exit_ip(port: u16) -> Option<String> {
  let proxy = reqwest::Proxy::all(format!("socks5h://127.0.0.1:{port}")).ok()?;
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

pub async fn start(data_dir: &Path, link: &str) -> VpnConfigState {
  start_for(data_dir, GLOBAL_KEY, link, LOCAL_PORT).await
}

pub async fn start_for(data_dir: &Path, key: &str, link: &str, port: u16) -> VpnConfigState {
  if status_for(key, port).running {
    stop_for(key, port);
    tokio::time::sleep(Duration::from_millis(300)).await;
  }
  let parsed = match parse_config_port(link, port) {
    Ok(p) => p,
    Err(e) => {
      set_state(key, port, false, false, &e, None);
      return status_for(key, port);
    }
  };
  match std::net::TcpListener::bind(("127.0.0.1", port)) {
    Ok(listener) => drop(listener),
    Err(_) => {
      set_state(
        key,
        port,
        false,
        false,
        &format!("Port {port} sudah dipakai program lain. Tutup dulu program itu, lalu coba lagi."),
        None,
      );
      return status_for(key, port);
    }
  }
  set_state(
    key,
    port,
    false,
    true,
    "Menyalakan VPN Config… (unduhan pertama Xray-core bisa agak lama)",
    None,
  );
  match start_inner(data_dir, key, port, &parsed).await {
    Ok(ip) => {
      let mut msg = match &ip {
        Some(ip) => format!(
          "VPN Config nyala ({}) di port {port}. IP keluar: {ip}",
          parsed.label
        ),
        None => format!(
          "VPN Config nyala ({}) di port {port}, tapi cek IP keluar belum berhasil. Servernya mungkin lambat atau mati.",
          parsed.label
        ),
      };
      if !parsed.notes.is_empty() {
        msg = format!("{msg} Catatan: {}", parsed.notes.join(" "));
      }
      set_state(key, port, true, false, &msg, ip);
    }
    Err(e) => {
      kill_instance(key);
      set_state(key, port, false, false, &e, None);
    }
  }
  status_for(key, port)
}

async fn start_inner(
  data_dir: &Path,
  key: &str,
  port: u16,
  parsed: &ParsedConfig,
) -> Result<Option<String>, String> {
  let dir = data_dir.join("vpn-config");
  let exe = ensure_xray(&dir).await?;
  let safe_key: String = key
    .chars()
    .map(|c| if c.is_ascii_alphanumeric() || c == '-' { c } else { '_' })
    .collect();
  let config_path = dir.join(format!("config-{safe_key}.json"));
  std::fs::write(
    &config_path,
    serde_json::to_string_pretty(&parsed.xray_json).unwrap_or_default(),
  )
  .map_err(|e| format!("Config Xray gagal ditulis: {e}"))?;

  // Pre-flight: config invalid ketahuan sebelum start sungguhan,
  // dengan alasan asli dari Xray.
  {
    let mut test = tokio::process::Command::new(&exe);
    test
      .arg("run")
      .arg("-test")
      .arg("-c")
      .arg(&config_path)
      .current_dir(&dir)
      .stdin(Stdio::null());
    #[cfg(target_os = "windows")]
    {
      const CREATE_NO_WINDOW: u32 = 0x0800_0000;
      test.creation_flags(CREATE_NO_WINDOW);
    }
    let out = tokio::time::timeout(Duration::from_secs(20), test.output())
      .await
      .map_err(|_| "Pemeriksaan config Xray kelamaan, coba lagi.".to_string())?
      .map_err(|e| {
        format!(
          "Xray-core tidak bisa dijalankan ({e}). Mungkin diblokir antivirus, izinkan xray.exe lalu coba lagi."
        )
      })?;
    if !out.status.success() {
      let raw = format!(
        "{}{}",
        String::from_utf8_lossy(&out.stdout),
        String::from_utf8_lossy(&out.stderr)
      );
      return Err(format!(
        "Config ditolak sebelum VPN dinyalakan. {}",
        explain_xray_error(&raw)
      ));
    }
  }

  {
    let mut g = instances().lock().unwrap();
    if let Some(inst) = g.get_mut(key) {
      inst.stderr.clear();
    }
  }
  let mut cmd = tokio::process::Command::new(&exe);
  cmd.arg("run")
    .arg("-c")
    .arg(&config_path)
    .current_dir(&dir)
    .stdin(Stdio::null())
    .stdout(Stdio::null())
    .stderr(Stdio::piped())
    .kill_on_drop(true);
  #[cfg(target_os = "windows")]
  {
    const CREATE_NO_WINDOW: u32 = 0x0800_0000;
    cmd.creation_flags(CREATE_NO_WINDOW);
  }
  let mut child = cmd.spawn().map_err(|e| {
    format!(
      "Xray-core gagal dijalankan ({e}). Mungkin diblokir antivirus, izinkan xray.exe lalu coba lagi."
    )
  })?;
  if let Some(stderr) = child.stderr.take() {
    let key_owned = key.to_string();
    tokio::spawn(async move {
      use tokio::io::{AsyncBufReadExt, BufReader};
      let mut lines = BufReader::new(stderr).lines();
      while let Ok(Some(line)) = lines.next_line().await {
        let mut g = instances().lock().unwrap();
        if let Some(inst) = g.get_mut(&key_owned) {
          inst.stderr.push(line);
          if inst.stderr.len() > 20 {
            inst.stderr.remove(0);
          }
        }
      }
    });
  }
  {
    let mut g = instances().lock().unwrap();
    let inst = g.entry(key.to_string()).or_insert_with(|| Instance {
      child: None,
      state: idle_state(key, port),
      stderr: Vec::new(),
      port,
    });
    inst.child = Some(child);
    inst.port = port;
  }
  for _ in 0..50 {
    let exited = {
      let mut g = instances().lock().unwrap();
      match g.get_mut(key).and_then(|i| i.child.as_mut()) {
        Some(child) => matches!(child.try_wait(), Ok(Some(_))),
        None => false,
      }
    };
    if exited {
      if let Some(inst) = instances().lock().unwrap().get_mut(key) {
        inst.child = None;
      }
      tokio::time::sleep(Duration::from_millis(300)).await;
      let tail = instances()
        .lock()
        .unwrap()
        .get(key)
        .map(|i| i.stderr.join("\n"))
        .unwrap_or_default();
      return Err(if tail.trim().is_empty() {
        "Xray-core berhenti sendiri tanpa pesan. Mungkin diblokir antivirus, izinkan xray.exe lalu coba lagi."
          .into()
      } else {
        format!("Xray-core berhenti sendiri. {}", explain_xray_error(&tail))
      });
    }
    if tokio::net::TcpStream::connect(("127.0.0.1", port))
      .await
      .is_ok()
    {
      return Ok(check_exit_ip(port).await);
    }
    tokio::time::sleep(Duration::from_millis(200)).await;
  }
  Err("VPN Config tidak kunjung siap dalam 10 detik. Coba lagi atau ganti config.".into())
}

fn kill_instance(key: &str) {
  let child = {
    let mut g = instances().lock().unwrap();
    g.get_mut(key).and_then(|i| i.child.take())
  };
  if let Some(mut child) = child {
    let _ = child.start_kill();
  }
}

pub fn stop() -> VpnConfigState {
  stop_for(GLOBAL_KEY, LOCAL_PORT)
}

pub fn stop_for(key: &str, port: u16) -> VpnConfigState {
  kill_instance(key);
  set_state(key, port, false, false, "VPN Config mati.", None);
  status_for(key, port)
}

/// Matikan semua proses Xray (global + per akun) saat aplikasi tutup.
pub fn shutdown() {
  let children: Vec<tokio::process::Child> = {
    let mut g = instances().lock().unwrap();
    g.values_mut().filter_map(|i| i.child.take()).collect()
  };
  for mut child in children {
    let _ = child.start_kill();
  }
}

#[cfg(test)]
mod tests {
  use super::*;

  const UUID: &str = "11111111-2222-4333-8444-555555555555";

  #[test]
  fn parses_vless_reality() {
    let link = format!(
      "vless://{UUID}@example.com:443?encryption=none&security=reality&sni=www.microsoft.com&fp=chrome&pbk=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8&sid=ab12&type=tcp&flow=xtls-rprx-vision#Singapura%2001"
    );
    let p = parse_config(&link).expect("vless reality harus terbaca");
    assert_eq!(p.protocol, "vless");
    let out = &p.xray_json["outbounds"][0];
    assert_eq!(out["protocol"], "vless");
    assert_eq!(out["settings"]["vnext"][0]["address"], "example.com");
    assert_eq!(out["streamSettings"]["security"], "reality");
    assert_eq!(
      out["streamSettings"]["realitySettings"]["publicKey"],
      "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
    );
    assert_eq!(p.xray_json["inbounds"][0]["port"], 11081);
  }

  #[test]
  fn parses_vmess_ws_tls() {
    let inner = json!({
      "v": "2", "ps": "VMess Uji", "add": "vm.example.net", "port": "8443",
      "id": UUID, "aid": "0", "scy": "auto", "net": "ws", "type": "none",
      "host": "cdn.example.net", "path": "/ws-path", "tls": "tls", "sni": "vm.example.net"
    });
    let link = format!("vmess://{}", B64.encode(inner.to_string()));
    let p = parse_config(&link).expect("vmess harus terbaca");
    let out = &p.xray_json["outbounds"][0];
    assert_eq!(out["protocol"], "vmess");
    assert_eq!(out["streamSettings"]["network"], "ws");
    assert_eq!(out["streamSettings"]["wsSettings"]["path"], "/ws-path");
    assert_eq!(out["streamSettings"]["tlsSettings"]["serverName"], "vm.example.net");
  }

  #[test]
  fn parses_trojan_grpc() {
    let link = "trojan://password-uji@tj.example.org:443?security=tls&sni=tj.example.org&type=grpc&serviceName=grpc-svc#Trojan%20Uji";
    let p = parse_config(link).expect("trojan harus terbaca");
    let out = &p.xray_json["outbounds"][0];
    assert_eq!(out["protocol"], "trojan");
    assert_eq!(out["streamSettings"]["grpcSettings"]["serviceName"], "grpc-svc");
  }

  #[test]
    fn parses_ss_sip002_and_legacy() {
    let cred = B64.encode("chacha20-ietf-poly1305:password-uji");
    let link = format!("ss://{cred}@ss.example.com:8388#SS%20Uji");
    let p = parse_config(&link).expect("ss sip002 harus terbaca");
    let out = &p.xray_json["outbounds"][0];
    assert_eq!(out["protocol"], "shadowsocks");
    assert_eq!(out["settings"]["servers"][0]["method"], "chacha20-ietf-poly1305");

    let legacy = B64.encode("aes-256-gcm:password-uji@ss2.example.com:443");
    let p2 = parse_config(&format!("ss://{legacy}#Lama")).expect("ss lama harus terbaca");
    assert_eq!(
      p2.xray_json["outbounds"][0]["settings"]["servers"][0]["address"],
      "ss2.example.com"
    );
  }

  #[test]
  fn rejects_garbage() {
    assert!(parse_config("halo dunia").is_err());
    assert!(parse_config("vless://bukan-uuid@example.com:443").is_err());
    assert!(parse_config("ss://AAAA@example.com:8388?plugin=obfs-local").is_err());
  }

  #[test]
  fn allow_insecure_becomes_verify_peer_cert_by_name() {
    // Bentuk config yang bikin v1.7.19 gagal: vless tcp+tls,
    // allowInsecure=1 + insecure=1, sni beda dari host.
    let link = format!(
      "vless://{UUID}@server.example.net:443?encryption=none&security=tls&sni=www.microsoft.com&allowInsecure=1&insecure=1&type=tcp#Uji"
    );
    let p = parse_config(&link).expect("vless allowInsecure harus terbaca");
    let tls = &p.xray_json["outbounds"][0]["streamSettings"]["tlsSettings"];
    assert!(tls.get("allowInsecure").is_none(), "allowInsecure tidak boleh ditulis ke Xray");
    assert_eq!(tls["serverName"], "www.microsoft.com");
    assert_eq!(tls["verifyPeerCertByName"], "server.example.net");
    assert!(!p.notes.is_empty());
  }

  #[test]
  fn httpupgrade_uses_host_field() {
    let link = format!(
      "vless://{UUID}@example.com:443?security=tls&sni=example.com&type=httpupgrade&host=cdn.example.com&path=%2Fhu#Uji"
    );
    let p = parse_config(&link).expect("httpupgrade harus terbaca");
    let hu = &p.xray_json["outbounds"][0]["streamSettings"]["httpupgradeSettings"];
    assert_eq!(hu["host"], "cdn.example.com");
    assert!(hu.get("headers").is_none());
  }

  #[test]
  fn reality_and_flow_validation() {
    let bad_pbk = format!(
      "vless://{UUID}@example.com:443?security=reality&sni=example.com&pbk=abc&type=tcp#Uji"
    );
    assert!(parse_config(&bad_pbk).is_err());
    let bad_sid = format!(
      "vless://{UUID}@example.com:443?security=reality&sni=example.com&pbk=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8&sid=abc&type=tcp#Uji"
    );
    assert!(parse_config(&bad_sid).is_err());
    // flow tanpa TLS dibuang, bukan bikin Xray berhenti.
    let flow_none = format!(
      "vless://{UUID}@example.com:80?security=none&type=tcp&flow=xtls-rprx-vision#Uji"
    );
    let p = parse_config(&flow_none).expect("flow tanpa tls tetap terbaca");
    assert!(p.xray_json["outbounds"][0]["settings"]["vnext"][0]["users"][0]
      .get("flow")
      .is_none());
    assert!(!p.notes.is_empty());
  }

  #[test]
  fn ss_legacy_method_rejected_clearly() {
    let cred = B64.encode("rc4-md5:password-uji");
    let err = parse_config(&format!("ss://{cred}@ss.example.com:8388#Uji"))
      .err()
      .expect("rc4-md5 harus ditolak");
    assert!(err.contains("tidak didukung"));
  }

  #[test]
  fn explains_allow_insecure_error_safely() {
    let raw = "Failed to start: The feature \"allowInsecure\" has been removed";
    let msg = explain_xray_error(raw);
    assert!(msg.contains("allowInsecure"));
  }

  #[test]
  fn per_account_port_in_config() {
    let link = format!(
      "vless://{UUID}@example.com:443?security=tls&sni=example.com&type=tcp#Akun"
    );
    let p = parse_config_port(&link, 11082).expect("config per akun harus terbaca");
    assert_eq!(p.xray_json["inbounds"][0]["port"], 11082);
    let p2 = parse_config_port(&link, 11083).expect("config akun kedua harus terbaca");
    assert_eq!(p2.xray_json["inbounds"][0]["port"], 11083);
  }

  #[test]
  fn parses_dgst() {
    let text = "MD5= abc\nSHA1= def\nSHA2-256= ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789\nSHA2-512= 00\n";
    assert_eq!(
      parse_dgst_sha256(text).unwrap(),
      "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
    );
  }
}
