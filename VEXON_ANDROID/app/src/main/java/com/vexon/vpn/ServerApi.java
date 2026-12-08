package com.vexon.vpn;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/** Talks to the VEXON control server (Render). All calls are blocking: run them off the UI thread. */
public final class ServerApi {
    private static HttpURLConnection open(String path, String method) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(BuildConfig.SERVER_URL + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(20000);
        c.setReadTimeout(40000);                       // free Render instances need time to wake up
        c.setRequestProperty("X-App-Key", BuildConfig.API_KEY);
        c.setRequestProperty("Accept", "application/json");
        return c;
    }

    private static byte[] body(HttpURLConnection c) throws Exception {
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if (in != null) { byte[] b = new byte[8192]; int n; while ((n = in.read(b)) != -1) o.write(b, 0, n); in.close(); }
        if (code >= 400) throw new Exception(code == 401 ? "مفتاح الخادم غير صحيح (401)" : "خطأ من الخادم (" + code + ")");
        return o.toByteArray();
    }

    public static boolean configured() { return !BuildConfig.SERVER_URL.isEmpty() && !BuildConfig.API_KEY.isEmpty(); }

    public static JSONObject sync(String deviceId, long since) throws Exception {
        String q = "/api/sync?device_id=" + URLEncoder.encode(deviceId, "UTF-8") + "&v=" + BuildConfig.VERSION_CODE
                + "&android=" + android.os.Build.VERSION.SDK_INT + "&since=" + since;
        return new JSONObject(new String(body(open(q, "GET")), "UTF-8"));
    }

    public static byte[] downloadConfig(int id) throws Exception { return body(open("/api/config/" + id, "GET")); }

    public static void event(String deviceId, String event, int configId) {
        try {
            HttpURLConnection c = open("/api/event", "POST");
            c.setRequestProperty("Content-Type", "application/json");
            c.setDoOutput(true);
            JSONObject j = new JSONObject().put("device_id", deviceId).put("event", event);
            if (configId >= 0) j.put("config_id", configId);
            OutputStream o = c.getOutputStream(); o.write(j.toString().getBytes("UTF-8")); o.close();
            body(c);
        } catch (Exception ignored) { /* statistics are best-effort */ }
    }

    private ServerApi() {}
}
