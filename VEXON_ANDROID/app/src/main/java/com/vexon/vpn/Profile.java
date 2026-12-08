package com.vexon.vpn;

import org.json.JSONObject;

/** One connection profile (a link or an SSH block) the user can select. */
public final class Profile {
    public String id, name, category, type, raw, source;   // source: "local" | "vxn" | "server"
    public int serverId = -1;                               // id on the VEXON server, if any

    /** Only profiles the user typed/pasted themselves are open to the user; server and .vxn profiles stay sealed. */
    public boolean locked() { return !"local".equals(source); }

    /** Categories are free-form now: SNAP/YT are just the two defaults the bot suggests. "" = unassigned ("دون قسم"). */
    public static final String SNAP = "snapchat", YT = "youtube", NONE = "";

    public JSONObject toJson() throws Exception {
        return new JSONObject().put("id", id).put("name", name).put("category", category).put("type", type)
                .put("raw", raw).put("source", source).put("serverId", serverId);
    }

    public static Profile fromJson(JSONObject j) {
        Profile p = new Profile();
        p.id = j.optString("id"); p.name = j.optString("name"); p.category = j.optString("category", NONE);
        p.type = j.optString("type"); p.raw = j.optString("raw"); p.source = j.optString("source", "local");
        p.serverId = j.optInt("serverId", -1);
        return p;
    }
}
