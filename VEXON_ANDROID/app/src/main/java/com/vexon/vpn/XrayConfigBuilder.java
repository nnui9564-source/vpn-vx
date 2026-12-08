package com.vexon.vpn;

import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URI;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts a share link (vless / vmess / trojan / ss / socks / hysteria2)
 * into a complete Xray JSON config that uses a TUN inbound.
 */
public final class XrayConfigBuilder {
    private static final Pattern LINK = Pattern.compile(
        "(?:vless|vmess|trojan|ss|socks5?|hysteria2|hy2|wireguard|wg)://[^\\s\"'`<>]+", Pattern.CASE_INSENSITIVE);

    /** Finds the first supported link inside arbitrary text (markdown, json, plain). */
    public static String extractLink(String text) {
        if (text == null) return null;
        Matcher m = LINK.matcher(text);
        return m.find() ? m.group() : null;
    }

    public static String build(String text) throws Exception {
        String link = extractLink(text);
        if (link == null) {
            JSONObject o = jsonOutbound(text);
            if (o == null) throw new Exception("لا يوجد رابط vless/vmess/trojan/ss ولا إعداد Xray في هذا النص");
            return wrap(o);
        }
        return wrap(parseOutbound(link));
    }

    /** Splits text into its top-level {...} JSON objects (a config may be pasted as two blocks). */
    public static java.util.List<JSONObject> jsonObjects(String text) {
        java.util.List<JSONObject> res = new java.util.ArrayList<>();
        if (text == null) return res;
        int depth = 0, start = -1; boolean inStr = false, esc = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inStr) { if (esc) esc = false; else if (c == '\\') esc = true; else if (c == '"') inStr = false; continue; }
            if (c == '"' && depth > 0) { inStr = true; continue; }
            if (c == '{') { if (depth == 0) start = i; depth++; }
            else if (c == '}' && depth > 0) {
                depth--;
                if (depth == 0 && start >= 0) {
                    try { res.add(new JSONObject(text.substring(start, i + 1))); } catch (Exception ignored) { }
                    start = -1;
                }
            }
        }
        return res;
    }

    private static JSONObject unwrapEncrypted(JSONObject o) {
        JSONObject e = o.optJSONObject("EncryptedConfig");
        return e != null ? e : o;
    }

    /** Reads a ready Xray JSON config (optionally inside "EncryptedConfig") and returns its first proxy outbound, or null. */
    public static JSONObject jsonOutbound(String text) {
        try {
            for (JSONObject root0 : jsonObjects(text)) {
                JSONObject root = unwrapEncrypted(root0);
                JSONArray outs = root.optJSONArray("outbounds");
                if (outs == null) continue;
                for (int i = 0; i < outs.length(); i++) {
                    JSONObject o = outs.optJSONObject(i);
                    if (o == null) continue;
                    String pr = o.optString("protocol", "").toLowerCase();
                    if (pr.equals("vmess") || pr.equals("vless") || pr.equals("trojan") || pr.equals("shadowsocks")
                            || pr.equals("socks") || pr.equals("hysteria") || pr.equals("wireguard") || pr.equals("http")) {
                        JSONObject mux = o.optJSONObject("mux");
                        if (mux != null && !(mux.opt("enabled") instanceof Boolean && mux.optBoolean("enabled"))) o.remove("mux");
                        o.remove("tag");
                        return o;
                    }
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** Display name from a metadata block ({"name": ...}) if present. */
    public static String jsonName(String text) {
        for (JSONObject o : jsonObjects(text)) { String n = o.optString("name", ""); if (!n.isEmpty()) return n; }
        return "";
    }

    /** Injection settings {host, port, sni, payload} when the text carries an InjectConfig in PROXY mode, else null. */
    public static JSONObject injectionOf(String text) {
        try {
            for (JSONObject o : jsonObjects(text)) {
                JSONObject ic = o.optJSONObject("InjectConfig");
                if (ic == null) continue;
                String mode = ic.optString("EncryptedMode", "");
                String host = ic.optString("EncryptedProxyHost", "").trim();
                if (!"PROXY".equalsIgnoreCase(mode) || host.isEmpty()) continue;
                return new JSONObject().put("host", host)
                    .put("port", Integer.parseInt(ic.optString("EncryptedProxyPort", "80").trim()))
                    .put("sni", ic.optString("EncryptedServerNameIndication", "").trim())
                    .put("payload", ic.optString("EncryptedPayload", ""));
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** Returns {address, port} of an outbound (vnext / servers / peers), or null. */
    public static String[] endpointOf(JSONObject out) {
        try {
            JSONObject st = out.optJSONObject("settings");
            if (st == null) return null;
            JSONArray arr = st.optJSONArray("vnext");
            if (arr == null) arr = st.optJSONArray("servers");
            if (arr != null && arr.length() > 0) { JSONObject v = arr.getJSONObject(0); return new String[]{v.getString("address"), String.valueOf(v.get("port"))}; }
            JSONArray peers = st.optJSONArray("peers");
            if (peers != null && peers.length() > 0) {
                String ep = peers.getJSONObject(0).getString("endpoint"); int i = ep.lastIndexOf(':');
                return new String[]{ep.substring(0, i), ep.substring(i + 1)};
            }
            if (st.has("address") && st.has("port")) return new String[]{st.getString("address"), String.valueOf(st.get("port"))};
        } catch (Exception ignored) { }
        return null;
    }

    /** Endpoint of a stored profile text (link / xray json), or null (SSH is handled by the caller). */
    public static String[] endpointOfText(String text) {
        try {
            String link = extractLink(text);
            JSONObject o = link != null ? parseOutbound(link) : jsonOutbound(text);
            return o == null ? null : endpointOf(o);
        } catch (Exception e) { return null; }
    }

    private static boolean truthy(Object o) { return Boolean.TRUE.equals(o) || "true".equalsIgnoreCase(String.valueOf(o)) || "1".equals(String.valueOf(o)); }

    /** allowInsecure no longer exists in current Xray: turn it into a pin of the server's present certificate. */
    private static void migrateInsecure(JSONObject outbound) throws Exception {
        JSONObject ss = outbound.optJSONObject("streamSettings");
        JSONObject tls = ss == null ? null : ss.optJSONObject("tlsSettings");
        if (tls == null) return;
        boolean insecure = truthy(tls.opt("allowInsecure"));
        tls.remove("allowInsecure");
        if (!insecure || tls.has("pinnedPeerCertSha256") || tls.has("verifyPeerCertByName")) return;
        String[] ep = endpointOf(outbound);
        if (ep == null) return;
        String sni = tls.optString("serverName", "");
        tls.put("pinnedPeerCertSha256", CertPin.fetch(ep[0], Integer.parseInt(ep[1]), sni.isEmpty() ? ep[0] : sni));
    }

    /** Public wrapper used by the service for outbounds it modified itself. */
    public static String wrapOutbound(JSONObject outbound) throws Exception { return wrap(outbound); }

    /** Re-points a vnext/servers outbound at 127.0.0.1:port and keeps TLS SNI / ws Host pointing at the real server. */
    public static String[] redirectOutbound(JSONObject out, int localPort) throws Exception {
        String[] ep = endpointOf(out);
        if (ep == null) throw new Exception("تعذر تحديد عنوان الخادم لإعداد الحقن");
        JSONObject st = out.getJSONObject("settings");
        JSONArray arr = st.optJSONArray("vnext"); if (arr == null) arr = st.optJSONArray("servers");
        if (arr == null) throw new Exception("إعداد الحقن يدعم vmess / vless / trojan / ss فقط");
        arr.getJSONObject(0).put("address", "127.0.0.1").put("port", localPort);
        JSONObject ss = out.optJSONObject("streamSettings");
        if (ss != null) {
            JSONObject tls = ss.optJSONObject("tlsSettings");
            if (tls != null && tls.optString("serverName", "").isEmpty()) tls.put("serverName", ep[0]);
            JSONObject ws = ss.optJSONObject("wsSettings");
            if (ws != null) {
                JSONObject h = ws.optJSONObject("headers");
                if (h == null) { h = new JSONObject(); ws.put("headers", h); }
                if (h.optString("Host", "").isEmpty()) h.put("Host", ep[0]);
            }
        }
        return ep;
    }

    /** Config whose only outbound is a local SOCKS5 server (used by the SSH tunnel). */
    public static String buildSocks(int port) throws Exception {
        JSONObject server = new JSONObject().put("address", "127.0.0.1").put("port", port);
        JSONObject out = new JSONObject().put("protocol", "socks")
            .put("settings", new JSONObject().put("servers", new JSONArray().put(server)));
        return wrap(out);
    }

    private static String wrap(JSONObject outbound) throws Exception {
        migrateInsecure(outbound);
        outbound.put("tag", "proxy");
        JSONObject root = new JSONObject();
        root.put("log", new JSONObject().put("loglevel", "warning"));

        // DNS is answered by Xray and resolved over TCP through the proxy (UDP is not carried by SSH/SOCKS).
        root.put("dns", new JSONObject().put("servers", new JSONArray().put("tcp://1.1.1.1").put("tcp://8.8.8.8")));

        JSONObject tun = new JSONObject();
        tun.put("tag", "tun-in");
        tun.put("protocol", "tun");
        tun.put("settings", new JSONObject().put("name", "xray0").put("MTU", 1500));
        tun.put("sniffing", new JSONObject()
            .put("enabled", true)
            .put("destOverride", new JSONArray().put("http").put("tls")));
        root.put("inbounds", new JSONArray().put(tun));

        JSONArray outs = new JSONArray();
        outs.put(outbound);
        outs.put(new JSONObject().put("tag", "direct").put("protocol", "freedom"));
        outs.put(new JSONObject().put("tag", "block").put("protocol", "blackhole"));
        outs.put(new JSONObject().put("tag", "dns-out").put("protocol", "dns"));
        root.put("outbounds", outs);

        JSONArray rules = new JSONArray();
        rules.put(new JSONObject().put("type", "field").put("inboundTag", new JSONArray().put("tun-in"))
            .put("port", "53").put("outboundTag", "dns-out"));
        rules.put(new JSONObject().put("type", "field").put("inboundTag", new JSONArray().put("tun-in"))
            .put("outboundTag", "proxy"));
        root.put("routing", new JSONObject().put("domainStrategy", "AsIs").put("rules", rules));
        return root.toString();
    }

    public static String protocolOf(String text) {
        String l = extractLink(text);
        if (l == null) {
            JSONObject o = jsonOutbound(text);
            if (o == null) return "Unknown";
            String pr = o.optString("protocol", "?");
            return pr.equals("shadowsocks") ? "Shadowsocks" : pr.toUpperCase();
        }
        String s = l.substring(0, l.indexOf("://")).toLowerCase();
        switch (s) {
            case "vless": return "VLESS";
            case "vmess": return "VMess";
            case "wireguard": case "wg": return "WireGuard";
            case "trojan": return "Trojan";
            case "ss": return "Shadowsocks";
            case "hysteria2": case "hy2": return "Hysteria2";
            default: return "SOCKS";
        }
    }

    // ---------------------------------------------------------------- parsing

    private static JSONObject parseOutbound(String link) throws Exception {
        String scheme = link.substring(0, link.indexOf("://")).toLowerCase();
        switch (scheme) {
            case "vmess": return vmess(link);
            case "vless": return vless(link);
            case "trojan": return trojan(link);
            case "ss": return shadowsocks(link);
            case "hysteria2": case "hy2": return hysteria2(link);
            case "socks": case "socks5": return socks(link);
            case "wireguard": case "wg": return wireguard(link);
            default: throw new Exception("بروتوكول غير مدعوم: " + scheme);
        }
    }

    private static JSONObject vmess(String link) throws Exception {
        String b64 = link.substring("vmess://".length());
        int hash = b64.indexOf('#'); if (hash >= 0) b64 = b64.substring(0, hash);
        JSONObject j = new JSONObject(new String(b64decode(b64), "UTF-8"));
        String add = j.optString("add");
        int port = Integer.parseInt(j.optString("port", "443"));
        JSONObject user = new JSONObject()
            .put("id", j.optString("id"))
            .put("alterId", Integer.parseInt(j.optString("aid", "0").isEmpty() ? "0" : j.optString("aid", "0")))
            .put("security", j.optString("scy", "auto").isEmpty() ? "auto" : j.optString("scy", "auto"));
        JSONObject vnext = new JSONObject().put("address", add).put("port", port)
            .put("users", new JSONArray().put(user));
        JSONObject out = new JSONObject().put("protocol", "vmess")
            .put("settings", new JSONObject().put("vnext", new JSONArray().put(vnext)));
        Map<String, String> q = new HashMap<>();
        q.put("type", j.optString("net", "tcp"));
        q.put("security", j.optString("tls", ""));
        q.put("sni", j.optString("sni", ""));
        String ai = j.optString("allowInsecure", j.optString("insecure", ""));
        q.put("allowInsecure", ("1".equals(ai) || "true".equalsIgnoreCase(ai)) ? "1" : "0");
        q.put("host", j.optString("host", ""));
        q.put("path", j.optString("path", ""));
        q.put("alpn", j.optString("alpn", ""));
        q.put("fp", j.optString("fp", ""));
        q.put("headerType", j.optString("type", "none"));
        q.put("serviceName", j.optString("path", ""));
        out.put("streamSettings", stream(q, add));
        return out;
    }

    private static JSONObject vless(String link) throws Exception {
        URI u = new URI(link.replace(" ", "%20"));
        Map<String, String> q = query(u.getRawQuery());
        JSONObject user = new JSONObject()
            .put("id", decode(u.getRawUserInfo()))
            .put("encryption", q.containsKey("encryption") ? q.get("encryption") : "none");
        if (q.get("flow") != null && !q.get("flow").isEmpty()) user.put("flow", q.get("flow"));
        JSONObject vnext = new JSONObject().put("address", u.getHost()).put("port", port(u, 443))
            .put("users", new JSONArray().put(user));
        JSONObject out = new JSONObject().put("protocol", "vless")
            .put("settings", new JSONObject().put("vnext", new JSONArray().put(vnext)));
        out.put("streamSettings", stream(q, u.getHost()));
        return out;
    }

    private static JSONObject trojan(String link) throws Exception {
        URI u = new URI(link.replace(" ", "%20"));
        Map<String, String> q = query(u.getRawQuery());
        JSONObject server = new JSONObject().put("address", u.getHost()).put("port", port(u, 443))
            .put("password", decode(u.getRawUserInfo()));
        JSONObject out = new JSONObject().put("protocol", "trojan")
            .put("settings", new JSONObject().put("servers", new JSONArray().put(server)));
        if (!q.containsKey("security")) q.put("security", "tls");
        out.put("streamSettings", stream(q, u.getHost()));
        return out;
    }

    private static JSONObject shadowsocks(String link) throws Exception {
        String body = link.substring("ss://".length());
        int hash = body.indexOf('#'); if (hash >= 0) body = body.substring(0, hash);
        String query = null;
        int qi = body.indexOf('?'); if (qi >= 0) { query = body.substring(qi + 1); body = body.substring(0, qi); }
        if (body.endsWith("/")) body = body.substring(0, body.length() - 1);
        String method, password, host; int port;
        if (body.contains("@")) {
            int at = body.lastIndexOf('@');
            String cred = body.substring(0, at);
            String hp = body.substring(at + 1);
            if (!cred.contains(":")) cred = new String(b64decode(decode(cred)), "UTF-8");
            else cred = decode(cred);
            int c = cred.indexOf(':'); method = cred.substring(0, c); password = cred.substring(c + 1);
            int pc = hp.lastIndexOf(':'); host = hp.substring(0, pc); port = Integer.parseInt(hp.substring(pc + 1));
        } else {
            String dec = new String(b64decode(body), "UTF-8");
            int at = dec.lastIndexOf('@');
            String cred = dec.substring(0, at); String hp = dec.substring(at + 1);
            int c = cred.indexOf(':'); method = cred.substring(0, c); password = cred.substring(c + 1);
            int pc = hp.lastIndexOf(':'); host = hp.substring(0, pc); port = Integer.parseInt(hp.substring(pc + 1));
        }
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        JSONObject server = new JSONObject().put("address", host).put("port", port)
            .put("method", method).put("password", password);
        JSONObject out = new JSONObject().put("protocol", "shadowsocks")
            .put("settings", new JSONObject().put("servers", new JSONArray().put(server)));
        Map<String, String> q = query(query);
        out.put("streamSettings", stream(q, host));
        return out;
    }

    private static JSONObject socks(String link) throws Exception {
        URI u = new URI(link.replace(" ", "%20"));
        JSONObject server = new JSONObject().put("address", u.getHost()).put("port", port(u, 1080));
        if (u.getRawUserInfo() != null && u.getRawUserInfo().contains(":")) {
            String[] up = decode(u.getRawUserInfo()).split(":", 2);
            server.put("users", new JSONArray().put(new JSONObject().put("user", up[0]).put("pass", up[1])));
        }
        return new JSONObject().put("protocol", "socks")
            .put("settings", new JSONObject().put("servers", new JSONArray().put(server)));
    }

    /** wireguard://PRIVATE_KEY@host:port?publickey=..&address=10.0.0.2/32&mtu=1280&reserved=1,2,3#name */
    private static JSONObject wireguard(String link) throws Exception {
        URI u = new URI(link.replace(" ", "%20"));
        Map<String, String> q = query(u.getRawQuery());
        String pub = orDefault(q.get("publickey"), orDefault(q.get("public_key"), q.get("peer_public_key")));
        if (isEmpty(pub)) throw new Exception("رابط wireguard بلا publickey");
        JSONArray addr = new JSONArray();
        for (String a : orDefault(q.get("address"), "10.0.0.2/32").split(",")) addr.put(a.trim());
        JSONObject peer = new JSONObject().put("publicKey", pub).put("endpoint", u.getHost() + ":" + port(u, 51820));
        JSONObject st = new JSONObject().put("secretKey", decode(u.getRawUserInfo()))
            .put("address", addr).put("peers", new JSONArray().put(peer))
            .put("mtu", Integer.parseInt(orDefault(q.get("mtu"), "1280")));
        if (!isEmpty(q.get("reserved"))) {
            JSONArray r = new JSONArray();
            for (String x : q.get("reserved").split(",")) r.put(Integer.parseInt(x.trim()));
            st.put("reserved", r);
        }
        return new JSONObject().put("protocol", "wireguard").put("settings", st);
    }

    private static JSONObject hysteria2(String link) throws Exception {
        URI u = new URI(link.replaceFirst("^hy2://", "hysteria2://").replace(" ", "%20"));
        Map<String, String> q = query(u.getRawQuery());
        JSONObject out = new JSONObject().put("protocol", "hysteria")
            .put("settings", new JSONObject().put("version", 2).put("address", u.getHost()).put("port", port(u, 443)));
        JSONObject tls = new JSONObject().put("serverName", orDefault(q.get("sni"), u.getHost()))
            .put("alpn", new JSONArray().put("h3"));
        if ("1".equals(q.get("insecure"))) tls.put("allowInsecure", true);
        JSONObject hy = new JSONObject().put("version", 2).put("auth", decode(u.getRawUserInfo()));
        JSONObject ss = new JSONObject().put("network", "hysteria").put("security", "tls")
            .put("tlsSettings", tls).put("hysteriaSettings", hy);
        out.put("streamSettings", ss);
        return out;
    }

    // ------------------------------------------------------- stream settings

    private static JSONObject stream(Map<String, String> q, String defaultHost) throws Exception {
        String net = orDefault(q.get("type"), "tcp");
        if (net.equals("h2")) net = "http";
        if (net.equals("splithttp")) net = "xhttp";
        String security = orDefault(q.get("security"), "none");
        String host = q.get("host");
        String path = q.get("path");
        JSONObject s = new JSONObject();
        s.put("network", net.equals("http") ? "h2" : net);

        switch (net) {
            case "ws": {
                JSONObject ws = new JSONObject().put("path", orDefault(path, "/"));
                if (!isEmpty(host)) ws.put("headers", new JSONObject().put("Host", host));
                s.put("wsSettings", ws); break;
            }
            case "grpc": {
                s.put("grpcSettings", new JSONObject()
                    .put("serviceName", orDefault(q.get("serviceName"), ""))
                    .put("multiMode", "multi".equals(q.get("mode"))));
                break;
            }
            case "httpupgrade": {
                JSONObject h = new JSONObject().put("path", orDefault(path, "/"));
                if (!isEmpty(host)) h.put("host", host);
                s.put("httpupgradeSettings", h); break;
            }
            case "xhttp": {
                JSONObject h = new JSONObject().put("path", orDefault(path, "/"));
                if (!isEmpty(host)) h.put("host", host);
                if (!isEmpty(q.get("mode"))) h.put("mode", q.get("mode"));
                s.put("xhttpSettings", h); break;
            }
            case "http": {
                JSONObject h = new JSONObject().put("path", orDefault(path, "/"));
                if (!isEmpty(host)) h.put("host", new JSONArray(host.split(",")));
                s.put("httpSettings", h); break;
            }
            case "kcp": {
                JSONObject k = new JSONObject();
                if (!isEmpty(q.get("seed"))) k.put("seed", q.get("seed"));
                s.put("kcpSettings", k); break;
            }
            default: { // tcp
                if ("http".equals(q.get("headerType"))) {
                    JSONObject req = new JSONObject()
                        .put("path", new JSONArray().put(orDefault(path, "/")));
                    if (!isEmpty(host)) req.put("headers", new JSONObject().put("Host", new JSONArray(host.split(","))));
                    s.put("tcpSettings", new JSONObject().put("header",
                        new JSONObject().put("type", "http").put("request", req)));
                }
            }
        }

        if (security.equals("tls") || security.equals("xtls")) {
            s.put("security", "tls");
            JSONObject tls = new JSONObject();
            String sni = !isEmpty(q.get("sni")) ? q.get("sni") : (!isEmpty(host) ? host : defaultHost);
            tls.put("serverName", sni);
            if (!isEmpty(q.get("alpn"))) tls.put("alpn", new JSONArray(q.get("alpn").split(",")));
            if (!isEmpty(q.get("fp"))) tls.put("fingerprint", q.get("fp"));
            if ("1".equals(q.get("allowInsecure")) || "1".equals(q.get("insecure"))) tls.put("allowInsecure", true);
            s.put("tlsSettings", tls);
        } else if (security.equals("reality")) {
            s.put("security", "reality");
            JSONObject r = new JSONObject();
            r.put("serverName", orDefault(q.get("sni"), defaultHost));
            r.put("fingerprint", orDefault(q.get("fp"), "chrome"));
            r.put("publicKey", orDefault(q.get("pbk"), ""));
            r.put("shortId", orDefault(q.get("sid"), ""));
            if (!isEmpty(q.get("spx"))) r.put("spiderX", q.get("spx"));
            s.put("realitySettings", r);
        } else {
            s.put("security", "none");
        }
        return s;
    }

    // ---------------------------------------------------------------- helpers

    private static int port(URI u, int def) { return u.getPort() > 0 ? u.getPort() : def; }
    private static boolean isEmpty(String s) { return s == null || s.isEmpty(); }
    private static String orDefault(String s, String d) { return isEmpty(s) ? d : s; }

    private static String decode(String s) throws Exception {
        return s == null ? "" : URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
    }

    private static Map<String, String> query(String raw) throws Exception {
        Map<String, String> m = new HashMap<>();
        if (raw == null) return m;
        for (String kv : raw.split("&")) {
            int i = kv.indexOf('=');
            if (i <= 0) continue;
            m.put(kv.substring(0, i), URLDecoder.decode(kv.substring(i + 1), "UTF-8"));
        }
        return m;
    }

    private static byte[] b64decode(String s) {
        s = s.trim().replace('-', '+').replace('_', '/');
        while (s.length() % 4 != 0) s += "=";
        return Base64.decode(s, Base64.DEFAULT);
    }

    private XrayConfigBuilder() {}
}
