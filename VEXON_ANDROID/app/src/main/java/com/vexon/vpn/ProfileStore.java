package com.vexon.vpn;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Persists profiles, the selected profile, the device id and the in-app inbox. */
public final class ProfileStore {
    private static SharedPreferences p(Context c) { return c.getSharedPreferences("vexon_store", Context.MODE_PRIVATE); }

    public static synchronized List<Profile> list(Context c) {
        List<Profile> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p(c).getString("profiles", "[]"));
            for (int i = 0; i < a.length(); i++) { Profile q = Profile.fromJson(a.getJSONObject(i)); q.raw = Vault.dec(q.raw); out.add(q); }
        } catch (Exception ignored) { }
        return out;
    }

    private static void save(Context c, List<Profile> l) {
        try {
            JSONArray a = new JSONArray();
            for (Profile x : l) { JSONObject j = x.toJson(); j.put("raw", Vault.enc(x.raw)); a.put(j); }
            p(c).edit().putString("profiles", a.toString()).apply();
        } catch (Exception ignored) { }
    }

    public static synchronized void add(Context c, List<Profile> add) {
        List<Profile> l = list(c);
        for (Profile n : add) {
            boolean dup = false;
            for (Profile e : l) if (e.raw.equals(n.raw) && e.category.equals(n.category)) { dup = true; break; }
            if (!dup) l.add(n);
        }
        save(c, l);
        if (selected(c) == null && !l.isEmpty()) select(c, l.get(0).id);
    }

    /** Replaces everything that came from the server with the given list (keeps local profiles). */
    public static synchronized void replaceServer(Context c, List<Profile> fromServer) {
        List<Profile> l = new ArrayList<>();
        for (Profile e : list(c)) if (!"server".equals(e.source)) l.add(e);
        l.addAll(fromServer);
        save(c, l);
        Profile s = selected(c);
        if (s == null && !l.isEmpty()) select(c, l.get(0).id);
    }

    /** Updates one profile's mutable fields (category etc.) in place by id. */
    public static synchronized void update(Context c, Profile changed) {
        List<Profile> l = list(c);
        for (int i = 0; i < l.size(); i++) if (l.get(i).id.equals(changed.id)) { l.set(i, changed); break; }
        save(c, l);
    }

    public static synchronized void remove(Context c, String id) {
        List<Profile> l = list(c);
        for (int i = 0; i < l.size(); i++) if (l.get(i).id.equals(id)) { l.remove(i); break; }
        save(c, l);
    }

    public static void select(Context c, String id) { p(c).edit().putString("selected", id).apply(); }

    public static Profile selected(Context c) {
        String id = p(c).getString("selected", "");
        for (Profile x : list(c)) if (x.id.equals(id)) return x;
        return null;
    }

    public static String newId() { return UUID.randomUUID().toString().substring(0, 8); }

    public static String deviceId(Context c) {
        String d = p(c).getString("device_id", "");
        if (d.isEmpty()) { d = UUID.randomUUID().toString().replace("-", ""); p(c).edit().putString("device_id", d).apply(); }
        return d;
    }

    // ---- inbox (notifications + announcements shown in the app)
    public static synchronized JSONArray inbox(Context c) {
        try { return new JSONArray(p(c).getString("inbox", "[]")); } catch (Exception e) { return new JSONArray(); }
    }
    public static synchronized void addInbox(Context c, String kind, String text, long ts) {
        try {
            JSONArray old = inbox(c), n = new JSONArray();
            n.put(new JSONObject().put("kind", kind).put("text", text).put("ts", ts));
            for (int i = 0; i < old.length() && n.length() < 50; i++) n.put(old.get(i));
            p(c).edit().putString("inbox", n.toString()).apply();
        } catch (Exception ignored) { }
    }

    public static long lastMessageId(Context c) { return p(c).getLong("last_msg", 0); }
    public static void setLastMessageId(Context c, long v) { p(c).edit().putLong("last_msg", v).apply(); }

    // ---- connection log (local only, rolling, newest first)
    public static synchronized void addLog(Context c, String line) {
        try {
            JSONArray a = new JSONArray(p(c).getString("conn_log", "[]"));
            JSONArray n = new JSONArray();
            n.put(line);
            for (int i = 0; i < a.length() && n.length() < 60; i++) n.put(a.get(i));
            p(c).edit().putString("conn_log", n.toString()).apply();
        } catch (Exception ignored) { }
    }

    public static synchronized List<String> logs(Context c) {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p(c).getString("conn_log", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) { }
        return out;
    }

    public static String get(Context c, String k) { return p(c).getString(k, ""); }
    public static void put(Context c, String k, String v) { p(c).edit().putString(k, v).apply(); }

    private ProfileStore() {}
}
