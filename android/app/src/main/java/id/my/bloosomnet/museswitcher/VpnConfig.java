package id.my.bloosomnet.museswitcher;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parser config VPN per akun (vless://, vmess://, trojan://, ss://),
 * port dari parser desktop (windows/src-tauri/src/vpn_config.rs) supaya
 * perilaku dan pesan errornya sama, termasuk allowInsecure yang TIDAK
 * diteruskan ke Xray (diganti verifyPeerCertByName terhadap nama server
 * asli, sama seperti desktop).
 *
 * Hasil parse adalah config Xray JSON dengan inbound socks lokal, siap
 * dipakai core Xray Android bila core resmi sudah terpasang terverifikasi.
 * Di versi ini core belum terpasang, jadi config hanya divalidasi dan
 * disimpan per akun, belum bisa dinyalakan.
 *
 * Config user adalah rahasia: tidak pernah ditulis ke log, dan label yang
 * ditampilkan ke UI hanya protokol + nama config/host.
 *
 * Kelas ini murni Java standar supaya bisa diuji di JVM desktop.
 */
final class VpnConfig {
    private VpnConfig() { }

    static final int LOCAL_PORT = 11081;

    static final class Parsed {
        final String protocol;
        final String label;
        final String xrayJson;
        final List<String> notes;
        Parsed(String protocol, String label, String xrayJson, List<String> notes) {
            this.protocol = protocol;
            this.label = label;
            this.xrayJson = xrayJson;
            this.notes = notes;
        }
    }

    static final class VpnException extends Exception {
        VpnException(String msg) { super(msg); }
    }

    static Parsed parse(String text) throws VpnException {
        return parse(text, LOCAL_PORT);
    }

    static Parsed parse(String text, int localPort) throws VpnException {
        String link = extractLink(text);
        if (link == null) {
            throw new VpnException("Config tidak dikenali. Tempel link vless://, "
                    + "vmess://, trojan://, atau ss:// (mis. dari vpnlk.online).");
        }
        int sep = link.indexOf("://");
        String scheme = link.substring(0, sep).toLowerCase(Locale.ROOT);
        String rest = link.substring(sep + 3);
        switch (scheme) {
            case "vmess": return parseVmess(rest, localPort);
            case "vless": return parseVless(rest, localPort);
            case "trojan": return parseTrojan(rest, localPort);
            case "ss": return parseSs(rest, localPort);
            default: throw new VpnException("Config tidak dikenali.");
        }
    }

    /** Label aman untuk UI: protokol + nama config/host, tanpa rahasia. */
    static String describe(String text) {
        try {
            return parse(text).label;
        } catch (Exception e) {
            return null;
        }
    }

    /** Ambil link config pertama dari teks tempelan user. */
    private static String extractLink(String text) {
        if (text == null) return null;
        String lower = text.toLowerCase(Locale.ROOT);
        int best = -1;
        for (String scheme : new String[]{"vless://", "vmess://", "trojan://", "ss://"}) {
            int pos = lower.indexOf(scheme);
            if (pos >= 0 && (best < 0 || pos < best)) best = pos;
        }
        if (best < 0) return null;
        int end = best;
        while (end < text.length()) {
            char c = text.charAt(end);
            if (Character.isWhitespace(c) || c == '"' || c == '\'' || c == '<' || c == '>') break;
            end++;
        }
        return text.substring(best, end);
    }

    // ---- Pecah link ----

    private static final class LinkParts {
        String userinfo, host, name;
        int port;
        Map<String, String> query;
    }

    private static LinkParts splitLink(String rest) throws VpnException {
        LinkParts p = new LinkParts();
        String main = rest;
        p.name = "";
        int hash = rest.indexOf('#');
        if (hash >= 0) {
            main = rest.substring(0, hash);
            p.name = pctDecode(rest.substring(hash + 1));
        }
        String authority = main;
        p.query = new HashMap<>();
        int q = main.indexOf('?');
        if (q >= 0) {
            authority = main.substring(0, q);
            p.query = parseQuery(main.substring(q + 1));
        }
        int at = authority.lastIndexOf('@');
        if (at < 0) {
            throw new VpnException("Config tidak valid: bagian server (@host:port) "
                    + "tidak ditemukan.");
        }
        String hostport = authority.substring(at + 1);
        p.userinfo = pctDecode(authority.substring(0, at));
        String portStr;
        if (hostport.startsWith("[")) {
            int close = hostport.indexOf("]:");
            if (close < 0) {
                throw new VpnException("Config tidak valid: alamat IPv6 server "
                        + "tidak terbaca.");
            }
            p.host = hostport.substring(1, close);
            portStr = hostport.substring(close + 2);
        } else {
            int colon = hostport.lastIndexOf(':');
            if (colon < 0) {
                throw new VpnException("Config tidak valid: port server tidak ditemukan.");
            }
            p.host = hostport.substring(0, colon);
            portStr = hostport.substring(colon + 1);
        }
        p.host = pctDecode(p.host);
        if (p.host.isEmpty() || containsWhitespace(p.host)) {
            throw new VpnException("Config tidak valid: alamat server kosong atau aneh.");
        }
        while (portStr.endsWith("/")) portStr = portStr.substring(0, portStr.length() - 1);
        try {
            p.port = Integer.parseInt(portStr);
        } catch (NumberFormatException e) {
            throw new VpnException("Config tidak valid: port server bukan angka 1-65535.");
        }
        if (p.port < 1 || p.port > 65535) {
            throw new VpnException(p.port == 0
                    ? "Config tidak valid: port server tidak boleh 0."
                    : "Config tidak valid: port server bukan angka 1-65535.");
        }
        return p;
    }

    private static boolean containsWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) return true;
        }
        return false;
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> map = new HashMap<>();
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String k = eq >= 0 ? pair.substring(0, eq) : pair;
            String v = eq >= 0 ? pair.substring(eq + 1) : "";
            map.put(pctDecode(k).toLowerCase(Locale.ROOT), pctDecode(v));
        }
        return map;
    }

    private static String pctDecode(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                try {
                    out.write(Integer.parseInt(s.substring(i + 1, i + 3), 16));
                    i += 2;
                    continue;
                } catch (NumberFormatException ignored) { }
            }
            byte[] b = String.valueOf(c == '+' ? ' ' : c)
                    .getBytes(StandardCharsets.UTF_8);
            out.write(b, 0, b.length);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static byte[] b64DecodeFlex(String s) {
        if (s == null) return null;
        String t = s.trim().replace('-', '+').replace('_', '/');
        while (t.length() % 4 != 0) t += "=";
        try {
            return Base64.getDecoder().decode(t);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean isUuid(String s) {
        if (s == null) return false;
        String[] parts = s.split("-", -1);
        int[] lens = {8, 4, 4, 4, 12};
        if (parts.length != 5) return false;
        for (int i = 0; i < 5; i++) {
            if (parts[i].length() != lens[i]) return false;
            for (int j = 0; j < parts[i].length(); j++) {
                char c = parts[i].charAt(j);
                boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')
                        || (c >= 'A' && c <= 'F');
                if (!hex) return false;
            }
        }
        return true;
    }

    private static final String[] FINGERPRINTS = {
            "chrome", "firefox", "safari", "ios", "android", "edge", "360", "qq",
            "random", "randomized"};

    private static String validFingerprint(Map<String, String> q) {
        String fp = q.get("fp");
        if (fp == null) return null;
        fp = fp.trim().toLowerCase(Locale.ROOT);
        return Arrays.asList(FINGERPRINTS).contains(fp) ? fp : null;
    }

    private static boolean isDomain(String s) {
        if (s == null || s.isEmpty() || !s.contains(".")) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '-';
            if (!ok) return false;
        }
        // Bukan alamat IPv4.
        String[] parts = s.split("\\.", -1);
        if (parts.length == 4) {
            boolean allNum = true;
            for (String part : parts) {
                if (part.isEmpty()) { allNum = false; break; }
                for (int i = 0; i < part.length(); i++) {
                    if (!Character.isDigit(part.charAt(i))) { allNum = false; break; }
                }
            }
            if (allNum) return false;
        }
        return true;
    }

    // ---- Pembangun JSON kecil ----

    private static final class JObj {
        private final List<String> parts = new ArrayList<>();
        JObj putStr(String key, String value) {
            parts.add(BackupExport.quote(key) + ":" + BackupExport.quote(value));
            return this;
        }
        JObj putNum(String key, long value) {
            parts.add(BackupExport.quote(key) + ":" + value);
            return this;
        }
        JObj putBool(String key, boolean value) {
            parts.add(BackupExport.quote(key) + ":" + value);
            return this;
        }
        JObj putRaw(String key, String rawJson) {
            parts.add(BackupExport.quote(key) + ":" + rawJson);
            return this;
        }
        @Override public String toString() {
            return "{" + String.join(",", parts) + "}";
        }
    }

    private static String strArray(List<String> items) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(BackupExport.quote(items.get(i)));
        }
        return sb.append(']').toString();
    }

    private static String get(Map<String, String> q, String key, String fallback) {
        String v = q.get(key);
        return v == null ? fallback : v;
    }

    // ---- streamSettings (sama seperti desktop) ----

    private static final class StreamOut {
        String json;
        final List<String> notes = new ArrayList<>();
    }

    private static StreamOut streamSettings(String network, String security, String sni,
                                            String hostHeader, String path,
                                            String serverHost, Map<String, String> q)
            throws VpnException {
        StreamOut out = new StreamOut();
        String net;
        switch (network.toLowerCase(Locale.ROOT)) {
            case "": case "tcp": case "raw": net = "tcp"; break;
            case "ws": case "websocket": net = "ws"; break;
            case "grpc": net = "grpc"; break;
            case "httpupgrade": net = "httpupgrade"; break;
            case "xhttp": case "splithttp": net = "xhttp"; break;
            default:
                throw new VpnException("Config memakai transport \"" + network
                        + "\" yang belum didukung aplikasi. Coba config lain (tcp/ws/grpc).");
        }
        JObj stream = new JObj().putStr("network", net);
        switch (security.toLowerCase(Locale.ROOT)) {
            case "": case "none":
                break;
            case "tls": {
                stream.putStr("security", "tls");
                JObj tls = new JObj();
                String serverName = !sni.isEmpty() ? sni : hostHeader;
                if (!serverName.isEmpty()) tls.putStr("serverName", serverName);
                String fp = validFingerprint(q);
                if (fp != null) tls.putStr("fingerprint", fp);
                String alpn = q.get("alpn");
                if (alpn != null && !alpn.isEmpty()) {
                    List<String> list = new ArrayList<>();
                    for (String a : alpn.split(",")) {
                        String t = a.trim();
                        if (t.equals("h2") || t.equals("http/1.1") || t.equals("h3")) {
                            list.add(t);
                        }
                    }
                    if (!list.isEmpty()) tls.putRaw("alpn", strArray(list));
                }
                // allowInsecure TIDAK diteruskan (Xray terbaru menghapusnya dan
                // menolak config yang memuatnya). Penggantinya sama seperti
                // desktop: verifyPeerCertByName terhadap nama server asli.
                String pcs = q.get("pcs");
                if (pcs != null && !pcs.isEmpty()) {
                    tls.putStr("pinnedPeerCertSha256", pcs);
                }
                String vcn = q.get("vcn");
                if (vcn != null && !vcn.isEmpty()) {
                    tls.putStr("verifyPeerCertByName", vcn);
                } else {
                    String insecure = q.get("allowinsecure");
                    if (insecure == null) insecure = q.get("insecure");
                    if ("1".equals(insecure) || "true".equals(insecure)) {
                        String verifyName = isDomain(serverHost) ? serverHost
                                : !serverName.isEmpty() ? serverName : hostHeader;
                        if (!verifyName.isEmpty()) {
                            tls.putStr("verifyPeerCertByName", verifyName);
                        }
                        out.notes.add("Config ini minta sertifikat server tidak "
                                + "diverifikasi (allowInsecure); aplikasi "
                                + "memverifikasinya terhadap nama server asli supaya "
                                + "Xray terbaru tetap jalan.");
                    }
                }
                stream.putRaw("tlsSettings", tls.toString());
                break;
            }
            case "reality": {
                stream.putStr("security", "reality");
                String pbk = q.get("pbk");
                if (pbk == null || pbk.isEmpty()) {
                    throw new VpnException("Config REALITY tidak valid: kunci publik "
                            + "(pbk) kosong.");
                }
                byte[] pbkBytes = b64DecodeFlex(pbk);
                if (pbkBytes == null || pbkBytes.length != 32) {
                    throw new VpnException("Config REALITY tidak valid: kunci publik "
                            + "(pbk) bukan kunci 32 byte. Salin ulang config-nya utuh.");
                }
                JObj reality = new JObj();
                reality.putStr("serverName", sni.isEmpty() ? serverHost : sni);
                String fp = validFingerprint(q);
                reality.putStr("fingerprint", fp == null ? "chrome" : fp);
                reality.putStr("publicKey", pbk);
                String sid = q.get("sid");
                if (sid != null && !sid.isEmpty()) {
                    boolean ok = sid.length() % 2 == 0 && sid.length() <= 16;
                    for (int i = 0; ok && i < sid.length(); i++) {
                        char c = sid.charAt(i);
                        ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')
                                || (c >= 'A' && c <= 'F');
                    }
                    if (!ok) {
                        throw new VpnException("Config REALITY tidak valid: shortId "
                                + "(sid) harus hex genap maksimal 16 karakter.");
                    }
                    reality.putStr("shortId", sid);
                }
                String spx = q.get("spx");
                if (spx != null && !spx.isEmpty()) {
                    reality.putStr("spiderX", spx.startsWith("/") ? spx : "/" + spx);
                }
                stream.putRaw("realitySettings", reality.toString());
                break;
            }
            default:
                throw new VpnException("Config memakai keamanan \"" + security
                        + "\" yang belum didukung aplikasi. Coba config lain "
                        + "(tls/reality).");
        }
        switch (net) {
            case "ws": {
                JObj ws = new JObj().putStr("path", path.isEmpty() ? "/" : path);
                if (!hostHeader.isEmpty()) {
                    ws.putRaw("headers",
                            new JObj().putStr("Host", hostHeader).toString());
                }
                stream.putRaw("wsSettings", ws.toString());
                break;
            }
            case "httpupgrade": {
                JObj hu = new JObj().putStr("path", path.isEmpty() ? "/" : path);
                if (!hostHeader.isEmpty()) hu.putStr("host", hostHeader);
                stream.putRaw("httpupgradeSettings", hu.toString());
                break;
            }
            case "grpc": {
                String service = path;
                while (service.startsWith("/")) service = service.substring(1);
                JObj grpc = new JObj().putStr("serviceName", service);
                if ("multi".equals(q.get("mode"))) grpc.putBool("multiMode", true);
                stream.putRaw("grpcSettings", grpc.toString());
                break;
            }
            case "xhttp": {
                JObj xh = new JObj().putStr("path", path.isEmpty() ? "/" : path);
                if (!hostHeader.isEmpty()) xh.putStr("host", hostHeader);
                String mode = q.get("mode");
                if (mode != null) {
                    mode = mode.trim().toLowerCase(Locale.ROOT);
                    if (mode.equals("auto") || mode.equals("stream-up")
                            || mode.equals("packet-up") || mode.equals("stream-one")) {
                        xh.putStr("mode", mode);
                    }
                }
                stream.putRaw("xhttpSettings", xh.toString());
                break;
            }
            default: {
                String headerType = q.get("headertype");
                if (headerType != null && headerType.equalsIgnoreCase("http")) {
                    List<String> paths = path.isEmpty()
                            ? Arrays.asList("/") : Arrays.asList(path.split(","));
                    List<String> hosts = new ArrayList<>();
                    for (String h : hostHeader.split(",")) {
                        if (!h.isEmpty()) hosts.add(h);
                    }
                    JObj headers = new JObj()
                            .putRaw("Host", strArray(hosts))
                            .putRaw("User-Agent", strArray(Arrays.asList("Mozilla/5.0")))
                            .putRaw("Accept-Encoding",
                                    strArray(Arrays.asList("gzip, deflate")))
                            .putRaw("Connection", strArray(Arrays.asList("keep-alive")));
                    JObj request = new JObj()
                            .putStr("version", "1.1")
                            .putStr("method", "GET")
                            .putRaw("path", strArray(paths))
                            .putRaw("headers", headers.toString());
                    JObj header = new JObj()
                            .putStr("type", "http")
                            .putRaw("request", request.toString());
                    stream.putRaw("tcpSettings",
                            new JObj().putRaw("header", header.toString()).toString());
                }
                break;
            }
        }
        out.json = stream.toString();
        return out;
    }

    /** flow xtls-rprx-vision hanya sah di tcp + tls/reality. */
    private static String usableFlow(Map<String, String> q, String network,
                                     String security, List<String> notes) {
        String flow = q.get("flow");
        if (flow == null || flow.isEmpty()) return null;
        String net = network.toLowerCase(Locale.ROOT);
        String sec = security.toLowerCase(Locale.ROOT);
        boolean netOk = net.isEmpty() || net.equals("tcp") || net.equals("raw");
        boolean secOk = sec.equals("tls") || sec.equals("reality");
        if (netOk && secOk) return flow;
        notes.add("flow " + flow + " diabaikan karena hanya sah di tcp+tls/reality.");
        return null;
    }

    private static String wrapXrayConfig(String outboundJson, int port) {
        JObj inbound = new JObj()
                .putStr("tag", "socks-in")
                .putStr("listen", "127.0.0.1")
                .putNum("port", port)
                .putStr("protocol", "socks")
                .putRaw("settings", new JObj()
                        .putStr("auth", "noauth").putBool("udp", true).toString());
        String direct = new JObj().putStr("tag", "direct")
                .putStr("protocol", "freedom").toString();
        String block = new JObj().putStr("tag", "block")
                .putStr("protocol", "blackhole").toString();
        return new JObj()
                .putRaw("log", new JObj().putStr("loglevel", "warning").toString())
                .putRaw("inbounds", "[" + inbound + "]")
                .putRaw("outbounds", "[" + outboundJson + "," + direct + "," + block + "]")
                .toString();
    }

    // ---- Per protokol ----

    private static Parsed parseVmess(String rest, int localPort) throws VpnException {
        String body = rest.split("#", 2)[0];
        byte[] decoded = b64DecodeFlex(body);
        if (decoded == null) {
            throw new VpnException("Config VMess tidak valid: isinya bukan base64 "
                    + "yang terbaca.");
        }
        String json = new String(decoded, StandardCharsets.UTF_8);
        if (!json.trim().startsWith("{")) {
            throw new VpnException("Config VMess tidak valid: isinya bukan JSON VMess.");
        }
        String host = vmessField(json, "add");
        int port;
        try {
            port = Integer.parseInt(vmessField(json, "port"));
        } catch (NumberFormatException e) {
            throw new VpnException("Config VMess tidak valid: port server tidak terbaca.");
        }
        String id = vmessField(json, "id");
        if (host.isEmpty() || port == 0) {
            throw new VpnException("Config VMess tidak valid: alamat atau port server "
                    + "kosong.");
        }
        if (!isUuid(id)) {
            throw new VpnException("Config VMess tidak valid: UUID tidak terbaca.");
        }
        long alterId = 0;
        try {
            alterId = Long.parseLong(vmessField(json, "aid"));
        } catch (NumberFormatException ignored) { }
        String scy = vmessField(json, "scy").toLowerCase(Locale.ROOT);
        if (!Arrays.asList("auto", "aes-128-gcm", "chacha20-poly1305", "none", "zero")
                .contains(scy)) {
            scy = "auto";
        }
        Map<String, String> q = new HashMap<>();
        if (vmessField(json, "type").equals("http")) q.put("headertype", "http");
        if (!vmessField(json, "fp").isEmpty()) q.put("fp", vmessField(json, "fp"));
        if (!vmessField(json, "alpn").isEmpty()) q.put("alpn", vmessField(json, "alpn"));
        String allowInsecure = vmessField(json, "allowInsecure");
        if (allowInsecure.equals("1") || allowInsecure.equals("true")) {
            q.put("allowinsecure", "1");
        }
        StreamOut stream = streamSettings(vmessField(json, "net"),
                vmessField(json, "tls"), vmessField(json, "sni"),
                vmessField(json, "host"), vmessField(json, "path"), host, q);
        String name = vmessField(json, "ps");
        String label = "VMess · " + (name.isEmpty() ? host : name);
        JObj user = new JObj().putStr("id", id).putNum("alterId", alterId)
                .putStr("security", scy);
        JObj vnext = new JObj().putStr("address", host).putNum("port", port)
                .putRaw("users", "[" + user + "]");
        String outbound = new JObj()
                .putStr("tag", "proxy").putStr("protocol", "vmess")
                .putRaw("settings", new JObj()
                        .putRaw("vnext", "[" + vnext + "]").toString())
                .putRaw("streamSettings", stream.json)
                .toString();
        return new Parsed("vmess", label, wrapXrayConfig(outbound, localPort),
                stream.notes);
    }

    /** Ambil field string/angka dari JSON VMess datar. */
    private static String vmessField(String json, String key) {
        Matcher str = Pattern.compile(
                "\"" + Pattern.quote(key) + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
                .matcher(json);
        if (str.find()) return unescapeJson(str.group(1));
        Matcher num = Pattern.compile(
                "\"" + Pattern.quote(key) + "\"\\s*:\\s*(-?\\d+)").matcher(json);
        if (num.find()) return num.group(1);
        return "";
    }

    private static String unescapeJson(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                switch (n) {
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'u':
                        if (i + 4 < s.length()) {
                            try {
                                sb.append((char) Integer.parseInt(
                                        s.substring(i + 1, i + 5), 16));
                                i += 4;
                            } catch (NumberFormatException e) {
                                sb.append('u');
                            }
                        } else {
                            sb.append('u');
                        }
                        break;
                    default: sb.append(n); break;
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static Parsed parseVless(String rest, int localPort) throws VpnException {
        LinkParts p = splitLink(rest);
        if (!isUuid(p.userinfo)) {
            throw new VpnException("Config VLESS tidak valid: UUID tidak terbaca.");
        }
        Map<String, String> q = p.query;
        String security = get(q, "security", "none");
        String path = q.containsKey("path") ? q.get("path")
                : get(q, "servicename", "");
        StreamOut stream = streamSettings(get(q, "type", "tcp"), security,
                get(q, "sni", ""), get(q, "host", ""), path, p.host, q);
        String encryption = get(q, "encryption", "");
        if (encryption.isEmpty()) encryption = "none";
        if (!encryption.equals("none")
                && !encryption.startsWith("mlkem768x25519plus.")) {
            throw new VpnException("Config VLESS memakai encryption \"" + encryption
                    + "\" yang tidak dikenal Xray. Coba config lain.");
        }
        List<String> notes = new ArrayList<>(stream.notes);
        JObj user = new JObj().putStr("id", p.userinfo)
                .putStr("encryption", encryption);
        String flow = usableFlow(q, get(q, "type", "tcp"), security, notes);
        if (flow != null) user.putStr("flow", flow);
        String label = "VLESS · " + (p.name.isEmpty() ? p.host : p.name);
        JObj vnext = new JObj().putStr("address", p.host).putNum("port", p.port)
                .putRaw("users", "[" + user + "]");
        String outbound = new JObj()
                .putStr("tag", "proxy").putStr("protocol", "vless")
                .putRaw("settings", new JObj()
                        .putRaw("vnext", "[" + vnext + "]").toString())
                .putRaw("streamSettings", stream.json)
                .toString();
        return new Parsed("vless", label, wrapXrayConfig(outbound, localPort), notes);
    }

    private static Parsed parseTrojan(String rest, int localPort) throws VpnException {
        LinkParts p = splitLink(rest);
        if (p.userinfo.isEmpty()) {
            throw new VpnException("Config Trojan tidak valid: password kosong.");
        }
        Map<String, String> q = p.query;
        // Trojan bawaan TLS kecuali security=none eksplisit.
        String security = get(q, "security", "tls");
        String sni = q.containsKey("sni") ? q.get("sni") : get(q, "peer", "");
        String path = q.containsKey("path") ? q.get("path")
                : get(q, "servicename", "");
        StreamOut stream = streamSettings(get(q, "type", "tcp"), security, sni,
                get(q, "host", ""), path, p.host, q);
        List<String> notes = new ArrayList<>(stream.notes);
        JObj server = new JObj().putStr("address", p.host).putNum("port", p.port)
                .putStr("password", p.userinfo);
        String flow = usableFlow(q, get(q, "type", "tcp"), security, notes);
        if (flow != null) server.putStr("flow", flow);
        String label = "Trojan · " + (p.name.isEmpty() ? p.host : p.name);
        String outbound = new JObj()
                .putStr("tag", "proxy").putStr("protocol", "trojan")
                .putRaw("settings", new JObj()
                        .putRaw("servers", "[" + server + "]").toString())
                .putRaw("streamSettings", stream.json)
                .toString();
        return new Parsed("trojan", label, wrapXrayConfig(outbound, localPort), notes);
    }

    private static final String[] SS_METHODS = {
            "aes-128-gcm", "aes-256-gcm", "chacha20-ietf-poly1305",
            "xchacha20-ietf-poly1305", "2022-blake3-aes-128-gcm",
            "2022-blake3-aes-256-gcm", "2022-blake3-chacha20-poly1305"};

    private static Parsed parseSs(String rest, int localPort) throws VpnException {
        // SIP002: ss://base64(method:pass)@host:port?plugin=..#nama
        // Lama:   ss://base64(method:pass@host:port)#nama
        String main = rest;
        String name = "";
        int hash = rest.indexOf('#');
        if (hash >= 0) {
            main = rest.substring(0, hash);
            name = pctDecode(rest.substring(hash + 1));
        }
        String method, password, host;
        int port;
        if (main.contains("@")) {
            LinkParts p = splitLink(rest);
            if (p.query.containsKey("plugin")) {
                throw new VpnException("Config Shadowsocks ini memakai plugin yang "
                        + "belum didukung aplikasi. Coba config ss:// tanpa plugin, "
                        + "atau vless/vmess/trojan.");
            }
            String cred;
            if (p.userinfo.contains(":")) {
                cred = p.userinfo;
            } else {
                byte[] decoded = b64DecodeFlex(p.userinfo);
                if (decoded == null) {
                    throw new VpnException("Config Shadowsocks tidak valid: "
                            + "kredensial tidak terbaca.");
                }
                cred = new String(decoded, StandardCharsets.UTF_8);
            }
            int colon = cred.indexOf(':');
            if (colon < 0) {
                throw new VpnException("Config Shadowsocks tidak valid: metode dan "
                        + "password tidak terbaca.");
            }
            method = cred.substring(0, colon).toLowerCase(Locale.ROOT);
            password = cred.substring(colon + 1);
            host = p.host;
            port = p.port;
        } else {
            String trimmed = main;
            while (trimmed.endsWith("/")) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            byte[] decoded = b64DecodeFlex(trimmed);
            if (decoded == null) {
                throw new VpnException("Config Shadowsocks tidak valid: isinya "
                        + "tidak terbaca.");
            }
            LinkParts p = splitLink(new String(decoded, StandardCharsets.UTF_8));
            int colon = p.userinfo.indexOf(':');
            if (colon < 0) {
                throw new VpnException("Config Shadowsocks tidak valid: metode dan "
                        + "password tidak terbaca.");
            }
            method = p.userinfo.substring(0, colon).toLowerCase(Locale.ROOT);
            password = p.userinfo.substring(colon + 1);
            host = p.host;
            port = p.port;
        }
        if (!Arrays.asList(SS_METHODS).contains(method)) {
            throw new VpnException("Config Shadowsocks memakai metode \"" + method
                    + "\" yang sudah tidak didukung Xray terbaru. Coba config ss "
                    + "aes-gcm/chacha20, atau vless/vmess/trojan.");
        }
        if (password.isEmpty()) {
            throw new VpnException("Config Shadowsocks tidak valid: password kosong.");
        }
        if (method.startsWith("2022-")) {
            int want = method.contains("aes-128") ? 16 : 32;
            byte[] keyBytes = b64DecodeFlex(password);
            if (keyBytes == null || keyBytes.length != want) {
                throw new VpnException("Config Shadowsocks 2022 tidak valid: password "
                        + "harus kunci base64 utuh. Salin ulang config-nya.");
            }
        }
        String label = "Shadowsocks · " + (name.isEmpty() ? host : name);
        JObj server = new JObj().putStr("address", host).putNum("port", port)
                .putStr("method", method).putStr("password", password);
        String outbound = new JObj()
                .putStr("tag", "proxy").putStr("protocol", "shadowsocks")
                .putRaw("settings", new JObj()
                        .putRaw("servers", "[" + server + "]").toString())
                .toString();
        return new Parsed("shadowsocks", label, wrapXrayConfig(outbound, localPort),
                new ArrayList<>());
    }
}
