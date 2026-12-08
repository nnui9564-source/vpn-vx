package com.vexon.vpn;

import org.json.JSONObject;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SSH tunnel settings, parsed from friendly text such as:
 *
 *   SSH
 *   name: My server
 *   server: 1.2.3.4:22          (or  1.2.3.4:22@user:pass  on one line)
 *   user: me
 *   pass: secret
 *   proxy: 5.6.7.8:80           (optional - HTTP proxy / payload mode)
 *   payload: CONNECT [host_port] HTTP/1.1[crlf]Host: example.com[crlf][crlf]
 *   sni: example.com            (optional - wraps the proxy connection in TLS)
 *
 * JSON with the same keys also works.
 */
public final class SshConfig {
    public String name = "", host = "", user = "", pass = "", proxyHost = "", payload = "", sni = "";
    public int port = 22, proxyPort = 80;

    public boolean valid() { return !host.isEmpty() && !user.isEmpty() && !pass.isEmpty() && port > 0; }
    public boolean usesProxy() { return !proxyHost.isEmpty(); }

    private static final Pattern ONE_LINE = Pattern.compile("^\\s*([^\\s:@/]+):(\\d{1,5})@([^:\\s]+):(.+?)\\s*$");

    public static SshConfig parse(String text) {
        if (text == null) return null;
        SshConfig c = new SshConfig();
        String t = text.replace("```json", "").replace("```", "").trim();
        if (t.startsWith("{")) {
            try {
                JSONObject j = new JSONObject(t);
                c.host = first(j, "host", "ip", "server", "address");
                c.user = first(j, "user", "username");
                c.pass = first(j, "pass", "password", "pwd");
                c.name = first(j, "name", "remark");
                c.payload = first(j, "payload");
                c.sni = first(j, "sni", "servername");
                String port = first(j, "port", "sshport");
                if (!port.isEmpty()) c.port = toInt(port, 22);
                String proxy = first(j, "proxy", "proxyhost");
                if (!proxy.isEmpty()) setProxy(c, proxy);
                String pp = first(j, "proxyport");
                if (!pp.isEmpty()) c.proxyPort = toInt(pp, 80);
                splitHostPort(c);
                return c.valid() ? c : null;
            } catch (Exception ignored) { /* fall through to line mode */ }
        }
        for (String raw : t.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#") || line.equalsIgnoreCase("ssh")) continue;
            Matcher m = ONE_LINE.matcher(line);
            if (m.matches()) {
                c.host = m.group(1); c.port = toInt(m.group(2), 22); c.user = m.group(3); c.pass = m.group(4);
                continue;
            }
            int i = indexOfSep(line);
            if (i <= 0) continue;
            String key = line.substring(0, i).trim().toLowerCase().replace(" ", "").replace("_", "");
            String val = line.substring(i + 1).trim();
            switch (key) {
                case "name": case "remark": c.name = val; break;
                case "server": case "host": case "ip": case "ssh": case "address": {
                    Matcher mm = ONE_LINE.matcher(val);
                    if (mm.matches()) { c.host = mm.group(1); c.port = toInt(mm.group(2), 22); c.user = mm.group(3); c.pass = mm.group(4); }
                    else { c.host = val; splitHostPort(c); }
                    break;
                }
                case "port": case "sshport": c.port = toInt(val, 22); break;
                case "user": case "username": c.user = val; break;
                case "pass": case "password": case "pwd": c.pass = val; break;
                case "proxy": case "proxyhost": setProxy(c, val); break;
                case "proxyport": c.proxyPort = toInt(val, 80); break;
                case "payload": c.payload = val; break;
                case "sni": case "servername": c.sni = val; break;
                default: break;
            }
        }
        return c.valid() ? c : null;
    }

    public static boolean looksLikeSsh(String text) { return parse(text) != null; }

    /** Expands payload macros for the given SSH destination. */
    public String expandedPayload() {
        String p = payload;
        p = p.replace("\\r\\n", "\r\n").replace("\\n", "\n").replace("\\r", "\r");
        return p.replace("[crlf]", "\r\n").replace("[cr]", "\r").replace("[lf]", "\n")
                .replace("[host_port]", host + ":" + port).replace("[host]", host)
                .replace("[port]", String.valueOf(port)).replace("[protocol]", "HTTP/1.1")
                .replace("[split]", "").replace("[delay_split]", "").replace("[instant_split]", "");
    }

    // ------------------------------------------------------------ helpers
    private static int indexOfSep(String s) {
        int a = s.indexOf(':'), b = s.indexOf('=');
        if (a < 0) return b;
        if (b < 0) return a;
        return Math.min(a, b);
    }
    private static String first(JSONObject j, String... keys) {
        java.util.Iterator<String> it = j.keys();
        while (it.hasNext()) {
            String k = it.next();
            for (String w : keys) if (k.equalsIgnoreCase(w)) return j.optString(k, "").trim();
        }
        return "";
    }
    private static int toInt(String s, int d) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return d; } }
    private static void splitHostPort(SshConfig c) {
        int i = c.host.lastIndexOf(':');
        if (i > 0 && c.host.indexOf(':') == i) { c.port = toInt(c.host.substring(i + 1), c.port); c.host = c.host.substring(0, i); }
    }
    private static void setProxy(SshConfig c, String v) {
        v = v.replaceFirst("^[a-zA-Z]+://", "");
        int i = v.lastIndexOf(':');
        if (i > 0) { c.proxyHost = v.substring(0, i); c.proxyPort = toInt(v.substring(i + 1), 80); }
        else c.proxyHost = v;
    }

    private SshConfig() {}
}
