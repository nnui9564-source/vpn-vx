package com.vexon.vpn;

import android.content.Context;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/** Turns .vxn bytes (or plain text) into profiles. */
public final class Importer {
    public static final class Result {
        public final List<Profile> profiles = new ArrayList<>();
        public int locked = 0;          // files that exist but have encrypted / unsupported content
        public int files = 0;
    }

    private static final Pattern LINK = Pattern.compile(
        "(?:vless|vmess|trojan|ss|socks5?|hysteria2|hy2|wireguard|wg)://[^\\s\"'`<>]+", Pattern.CASE_INSENSITIVE);

    public static byte[] readUri(Context c, Uri uri) throws Exception {
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("تعذر فتح الملف");
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[8192]; int n;
            while ((n = in.read(b)) != -1) { out.write(b, 0, n); if (out.size() > 4 * 1024 * 1024) throw new Exception("الملف كبير جداً"); }
            return out.toByteArray();
        } finally { in.close(); }
    }

    /** @param source "local" or "server". */
    public static Result fromBytes(byte[] data, String fallbackName, String source, int serverId) throws Exception {
        Result r = new Result();
        if (VxnReader.isVxn(data)) {
            String src = "server".equals(source) ? "server" : "vxn";     // sealed: the user cannot view or copy these
            for (VxnReader.VxnFile f : VxnReader.read(data)) { r.files++; parseText(f.name, f.text, src, serverId, r); }
        } else {
            r.files = 1;
            parseText(fallbackName, new String(data, "UTF-8"), source, serverId, r);
        }
        return r;
    }

    private static int addLinks(String fileName, String text, String category, String source, int serverId, Result r) {
        Matcher m = LINK.matcher(text);
        int n = 0;
        while (m.find()) {
            String link = m.group();
            Profile p = new Profile();
            p.id = ProfileStore.newId(); p.raw = link; p.category = category; p.source = source; p.serverId = serverId;
            p.type = XrayConfigBuilder.protocolOf(link);
            p.name = nameOf(link, baseName(fileName) + (++n > 1 ? " " + n : ""));
            r.profiles.add(p);
        }
        return n;
    }

    /** Subscriptions are often one base64 blob holding many links. */
    private static String tryBase64(String text) {
        try {
            String t = text.replaceAll("\\s+", "");
            if (t.length() < 24 || !t.matches("[A-Za-z0-9+/=_-]+")) return null;
            byte[] d = android.util.Base64.decode(t, android.util.Base64.DEFAULT | android.util.Base64.URL_SAFE);
            return new String(d, "UTF-8");
        } catch (Exception e) { return null; }
    }

    public static boolean isUrl(String t) { return t.matches("(?i)https?://\\S+"); }

    /** Downloads a subscription URL (blocking). */
    public static String fetchUrl(String url) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(25000);
        c.setRequestProperty("User-Agent", "v2rayNG/1.8 VEXON");
        if (c.getResponseCode() >= 400) throw new Exception("رد الخادم " + c.getResponseCode());
        InputStream in = c.getInputStream();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192]; int n;
        while ((n = in.read(b)) != -1) { o.write(b, 0, n); if (o.size() > 2 * 1024 * 1024) throw new Exception("الاشتراك كبير جداً"); }
        in.close();
        return new String(o.toByteArray(), "UTF-8");
    }

    public static void parseText(String fileName, String text, String source, int serverId, Result r) {
        text = text.trim();
        String category = category(fileName + " " + text.substring(0, Math.min(text.length(), 200)));
        if (addLinks(fileName, text, category, source, serverId, r) > 0) return;

        // Xray JSON (optionally with a metadata block that carries name + injection settings)
        JSONObject xo = XrayConfigBuilder.jsonOutbound(text);
        if (xo != null) {
            Profile p = new Profile();
            p.id = ProfileStore.newId(); p.raw = text; p.category = category; p.source = source; p.serverId = serverId;
            p.type = XrayConfigBuilder.protocolOf(text);
            if (XrayConfigBuilder.injectionOf(text) != null) p.type += "+INJECT";
            String nm = XrayConfigBuilder.jsonName(text);
            p.name = nm.isEmpty() ? baseName(fileName) : nm;
            r.profiles.add(p);
            return;
        }
        SshConfig ssh = SshConfig.parse(text);
        if (ssh != null) {
            Profile p = new Profile();
            p.id = ProfileStore.newId(); p.raw = text; p.category = category; p.source = source; p.serverId = serverId;
            p.type = "SSH"; p.name = ssh.name.isEmpty() ? baseName(fileName) : ssh.name;
            r.profiles.add(p);
            return;
        }
        String dec = tryBase64(text);
        if (dec != null && addLinks(fileName, dec, category, source, serverId, r) > 0) return;
        if (text.contains("Encrypted") || text.contains("IsEncrypted")) r.locked++;
    }

    public static String category(String hint) {
        String h = hint.toLowerCase();
        return (h.contains("snap") || h.contains("سناب")) ? Profile.SNAP : (h.contains("you tube") || h.contains("youtube") || h.contains("يوتيوب")) ? Profile.YT : Profile.NONE;
    }

    private static String baseName(String f) {
        int i = f.lastIndexOf('.'); String s = i > 0 ? f.substring(0, i) : f;
        return s.isEmpty() ? "VEXON" : s;
    }

    private static String nameOf(String link, String def) {
        int i = link.indexOf('#');
        if (i > 0 && i < link.length() - 1) {
            try { String n = URLDecoder.decode(link.substring(i + 1), "UTF-8").trim(); if (!n.isEmpty()) return n; } catch (Exception ignored) { }
        }
        return def;
    }

    private Importer() {}
}
