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

struct VpnConfigInner {
  child: Option<tokio::process::Child>,
  state: VpnConfigState,
}

fn inner() -> &'static Mutex<VpnConfigInner> {
  static CELL: OnceLock<Mutex<VpnConfigInner>> = OnceLock::new();
  CELL.get_or_init(|| {
    Mutex::new(VpnConfigInner {
      child: None,
      state: VpnConfigState::idle(),
    })
  })
}

pub fn status() -> VpnConfigState {
  let mut g = inner().lock().unwrap();
  if let Some(child) = g.child.as_mut() {
    if let Ok(Some(_)) = child.try_wait() {
      g.child = None;
      g.state.running = false;
      g.state.exit_ip = None;
      g.state.message = "VPN Config berhenti. Servernya mungkin mati, coba config lain.".into();
    }
  }
  g.state.clone()
}

fn set_state(running: bool, busy: bool, message: &str, exit_ip: Option<String>) {
  let mut g = inner().lock().unwrap();
  g.state.running = running;
  g.state.busy = busy;
  g.state.message = message.to_string();
  g.state.exit_ip = exit_ip;
  g.state.proxy_url = VPN_CONFIG_PROXY_URL.to_string();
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

fn stream_settings(
  network: &str,
  security: &str,
  sni: &str,
  host_header: &str,
  path: &str,
  q: &HashMap<String, String>,
) -> Result<Value, String> {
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
      if let Some(fp) = q.get("fp").filter(|v| !v.is_empty()) {
        tls.insert("fingerprint".into(), json!(fp));
      }
      if let Some(alpn) = q.get("alpn").filter(|v| !v.is_empty()) {
        tls.insert(
          "alpn".into(),
          json!(alpn.split(',').map(|s| s.trim()).collect::<Vec<_>>()),
        );
      }
      if matches!(
        q.get("allowinsecure").or_else(|| q.get("insecure")).map(|v| v.as_str()),
        Some("1") | Some("true")
      ) {
        tls.insert("allowInsecure".into(), json!(true));
      }
      stream.insert("tlsSettings".into(), Value::Object(tls));
    }
    "reality" => {
      stream.insert("security".into(), json!("reality"));
      let pbk = q
        .get("pbk")
        .filter(|v| !v.is_empty())
        .ok_or("Config REALITY tidak valid: kunci publik (pbk) kosong.")?;
      let mut reality = Map::new();
      reality.insert("serverName".into(), json!(sni));
      reality.insert(
        "fingerprint".into(),
        json!(q.get("fp").filter(|v| !v.is_empty()).map(|v| v.as_str()).unwrap_or("chrome")),
      );
      reality.insert("publicKey".into(), json!(pbk));
      if let Some(sid) = q.get("sid").filter(|v| !v.is_empty()) {
        reality.insert("shortId".into(), json!(sid));
      }
      if let Some(spx) = q.get("spx").filter(|v| !v.is_empty()) {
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
    "ws" | "httpupgrade" => {
      let key = if net == "ws" { "wsSettings" } else { "httpupgradeSettings" };
      let mut ws = Map::new();
      ws.insert(
        "path".into(),
        json!(if path.is_empty() { "/" } else { path }),
      );
      if !host_header.is_empty() {
        ws.insert("headers".into(), json!({ "Host": host_header }));
      }
      stream.insert(key.into(), Value::Object(ws));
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
      if let Some(mode) = q.get("mode").filter(|v| !v.is_empty()) {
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
  Ok(Value::Object(stream))
}

fn wrap_xray_config(outbound: Value) -> Value {
  json!({
    "log": { "loglevel": "warning" },
    "inbounds": [{
      "tag": "socks-in",
      "listen": "127.0.0.1",
      "port": LOCAL_PORT,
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
  let link = extract_link(text).ok_or(
    "Config tidak dikenali. Tempel link vless://, vmess://, trojan://, atau ss:// (mis. dari vpnlk.online).",
  )?;
  let (scheme, rest) = link.split_once("://").unwrap();
  match scheme.to_lowercase().as_str() {
    "vmess" => parse_vmess(rest),
    "vless" => parse_vless(rest),
    "trojan" => parse_trojan(rest),
    "ss" => parse_ss(rest),
    _ => Err("Config tidak dikenali.".into()),
  }
}

/// Label aman untuk UI: protokol + nama config/host, tanpa rahasia.
pub fn describe(text: &str) -> Option<String> {
  parse_config(text).ok().map(|p| p.label)
}

fn parse_vmess(rest: &str) -> Result<ParsedConfig, String> {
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
    let s = get("scy");
    if s.is_empty() { "auto".to_string() } else { s }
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
  let stream = stream_settings(&get("net"), &get("tls"), &get("sni"), &get("host"), &get("path"), &q)?;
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
      "streamSettings": stream
    })),
  })
}

fn parse_vless(rest: &str) -> Result<ParsedConfig, String> {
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
    q,
  )?;
  let mut user = Map::new();
  user.insert("id".into(), json!(p.userinfo));
  user.insert(
    "encryption".into(),
    json!(q.get("encryption").filter(|v| !v.is_empty()).map(|v| v.as_str()).unwrap_or("none")),
  );
  if let Some(flow) = q.get("flow").filter(|v| !v.is_empty()) {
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
      "streamSettings": stream
    })),
  })
}

fn parse_trojan(rest: &str) -> Result<ParsedConfig, String> {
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
    q,
  )?;
  let mut server = Map::new();
  server.insert("address".into(), json!(p.host));
  server.insert("port".into(), json!(p.port));
  server.insert("password".into(), json!(p.userinfo));
  if let Some(flow) = q.get("flow").filter(|v| !v.is_empty()) {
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
      "streamSettings": stream
    })),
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
  "aes-128-cfb",
  "aes-256-cfb",
  "aes-128-ctr",
  "aes-256-ctr",
  "chacha20-ietf",
  "rc4-md5",
  "none",
  "plain",
];

fn parse_ss(rest: &str) -> Result<ParsedConfig, String> {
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
      "Config Shadowsocks memakai metode \"{method}\" yang tidak dikenal. Coba config lain."
    ));
  }
  if password.is_empty() {
    return Err("Config Shadowsocks tidak valid: password kosong.".into());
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
    })),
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

async fn ensure_xray(dir: &Path) -> Result<PathBuf, String> {
  let exe = dir.join("xray.exe");
  if exe.is_file() {
    return Ok(exe);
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

pub async fn start(data_dir: &Path, link: &str) -> VpnConfigState {
  if status().running {
    stop();
  }
  let parsed = match parse_config(link) {
    Ok(p) => p,
    Err(e) => {
      set_state(false, false, &e, None);
      return status();
    }
  };
  match std::net::TcpListener::bind(("127.0.0.1", LOCAL_PORT)) {
    Ok(listener) => drop(listener),
    Err(_) => {
      set_state(
        false,
        false,
        "Port 11081 sudah dipakai program lain. Tutup dulu program itu, lalu coba lagi.",
        None,
      );
      return status();
    }
  }
  set_state(
    false,
    true,
    "Menyalakan VPN Config… (unduhan pertama Xray-core bisa agak lama)",
    None,
  );
  match start_inner(data_dir, &parsed).await {
    Ok(ip) => {
      let msg = match &ip {
        Some(ip) => format!("VPN Config nyala ({}). IP keluar: {ip}", parsed.label),
        None => format!(
          "VPN Config nyala ({}), tapi cek IP keluar belum berhasil. Servernya mungkin lambat atau mati.",
          parsed.label
        ),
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

async fn start_inner(data_dir: &Path, parsed: &ParsedConfig) -> Result<Option<String>, String> {
  let dir = data_dir.join("vpn-config");
  let exe = ensure_xray(&dir).await?;
  let config_path = dir.join("config.json");
  std::fs::write(
    &config_path,
    serde_json::to_string_pretty(&parsed.xray_json).unwrap_or_default(),
  )
  .map_err(|e| format!("Config Xray gagal ditulis: {e}"))?;

  let mut cmd = tokio::process::Command::new(&exe);
  cmd.arg("run")
    .arg("-c")
    .arg(&config_path)
    .current_dir(&dir)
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
    .map_err(|e| format!("Xray-core gagal dijalankan: {e}"))?;
  {
    let mut g = inner().lock().unwrap();
    g.child = Some(child);
  }
  for _ in 0..50 {
    {
      let mut g = inner().lock().unwrap();
      if let Some(child) = g.child.as_mut() {
        if let Ok(Some(_)) = child.try_wait() {
          g.child = None;
          return Err(
            "Xray-core berhenti sendiri. Config-nya mungkin tidak cocok, coba config lain dari sumbernya."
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
  Err("VPN Config tidak kunjung siap dalam 10 detik. Coba lagi atau ganti config.".into())
}

pub fn stop() -> VpnConfigState {
  shutdown();
  set_state(false, false, "VPN Config mati.", None);
  status()
}

pub fn shutdown() {
  let child = {
    let mut g = inner().lock().unwrap();
    g.child.take()
  };
  if let Some(mut child) = child {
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
  fn parses_dgst() {
    let text = "MD5= abc\nSHA1= def\nSHA2-256= ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789\nSHA2-512= 00\n";
    assert_eq!(
      parse_dgst_sha256(text).unwrap(),
      "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
    );
  }
}
