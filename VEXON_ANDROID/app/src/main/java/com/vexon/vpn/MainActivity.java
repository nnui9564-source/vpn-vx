package com.vexon.vpn;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    // ---- palette
    private static final int BG = Color.rgb(6, 3, 12), CARD = Color.rgb(18, 10, 28), CARD2 = Color.rgb(34, 16, 48),
            LINE = Color.rgb(78, 28, 86), TEXT = Color.rgb(248, 238, 252), MUTED = Color.rgb(166, 140, 182),
            ACCENT = Color.rgb(255, 45, 166), VIOLET = Color.rgb(176, 76, 255), GREEN = Color.rgb(52, 235, 160),
            AMBER = Color.rgb(255, 196, 48), RED = Color.rgb(255, 92, 110);
    private static final int REQ_VPN = 701, REQ_PICK = 702;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout content;
    private LinearLayout nav;
    private int tab = 0;
    private int vpnState = OrbView.IDLE;
    private String vpnError = "";
    private OrbView orb;
    private TextView statusText, timerText, speedDown, speedUp;
    private long lastRx = -1, lastTx = -1, lastT = 0;
    private final java.util.Map<String, Integer> pings = new java.util.concurrent.ConcurrentHashMap<>();
    private boolean syncing = false;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (timerText != null && VexonVpnService.running && VexonVpnService.connectedAt > 0) {
                long s = (System.currentTimeMillis() - VexonVpnService.connectedAt) / 1000;
                timerText.setText(String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60));
            }
            if (speedDown != null) {
                long now = System.currentTimeMillis();
                long rx = android.net.TrafficStats.getUidRxBytes(android.os.Process.myUid());
                long tx = android.net.TrafficStats.getUidTxBytes(android.os.Process.myUid());
                if (VexonVpnService.running && lastRx >= 0 && now > lastT && rx >= 0) {
                    double dt = (now - lastT) / 1000.0;
                    speedDown.setText(fmtSpeed((rx - lastRx) / dt));
                    speedUp.setText(fmtSpeed((tx - lastTx) / dt));
                } else { speedDown.setText("0 KB/s"); speedUp.setText("0 KB/s"); }
                lastRx = rx; lastTx = tx; lastT = now;
            }
            ui.postDelayed(this, 1000);
        }
    };

    private static String fmtSpeed(double bps) {
        if (bps < 0) bps = 0;
        if (bps >= 1048576) return String.format(Locale.US, "%.1f MB/s", bps / 1048576.0);
        return String.format(Locale.US, "%.0f KB/s", bps / 1024.0);
    }

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String st = i.getStringExtra(VexonVpnService.EXTRA_STATE);
            if ("connecting".equals(st)) vpnState = OrbView.CONNECTING;
            else if ("connected".equals(st)) vpnState = OrbView.CONNECTED;
            else if ("error".equals(st)) { vpnState = OrbView.ERROR; vpnError = i.getStringExtra(VexonVpnService.EXTRA_MESSAGE); }
            else vpnState = OrbView.IDLE;
            applyState();
            if ("connected".equals(st)) beep(true); else if ("error".equals(st)) beep(false);
            logState(st);
            if ("error".equals(st)) {
                Profile sel = ProfileStore.selected(MainActivity.this);
                String em = vpnError == null || vpnError.isEmpty() ? "حدث خطأ غير معروف" : vpnError;
                if (sel != null && sel.locked()) em = "تعذر الاتصال بهذا الإعداد. جرّب إعداداً آخر أو أعد المحاولة لاحقاً.";
                new AlertDialog.Builder(MainActivity.this).setTitle("فشل الاتصال")
                    .setMessage(em)
                    .setPositiveButton("حسناً", null).show();
            }
        }
    };

    // ------------------------------------------------------------------ lifecycle
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(CARD);
        FrameLayout root = new FrameLayout(this);
        GradientDrawable bgd = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(26, 6, 36), BG, Color.rgb(10, 3, 16)});
        root.setBackground(bgd);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        content = new FrameLayout(this);
        col.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));
        nav = new LinearLayout(this);
        nav.setBackgroundColor(CARD);
        nav.setPadding(0, dp(6), 0, dp(6));
        col.addView(nav, new LinearLayout.LayoutParams(-1, dp(64)));
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        createChannels();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0) {
            try { requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 703); } catch (Exception ignored) { }
        }
        vpnState = VexonVpnService.running ? OrbView.CONNECTED : (VexonVpnService.busy ? OrbView.CONNECTING : OrbView.IDLE);
        showTab(0);
        handleIntent(getIntent());
        startSync(false);
        checkForceUpdate();
    }

    @Override protected void onStart() {
        super.onStart();
        IntentFilter f = new IntentFilter(VexonVpnService.BROADCAST_STATE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(stateReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(stateReceiver, f);
        vpnState = VexonVpnService.running ? OrbView.CONNECTED : (VexonVpnService.busy ? OrbView.CONNECTING : OrbView.IDLE);
        applyState();
        ui.post(ticker);
    }

    @Override protected void onStop() {
        super.onStop();
        try { unregisterReceiver(stateReceiver); } catch (Exception ignored) { }
        ui.removeCallbacks(ticker);
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); handleIntent(i); }

    // ------------------------------------------------------------------ helpers
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private GradientDrawable rect(int fill, int radiusDp, int stroke, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill); d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    private TextView tv(String t, int sp, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t); v.setTextSize(sp); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return v;
    }

    private ImageView icon(int res, int color, int sizeDp) {
        ImageView v = new ImageView(this);
        v.setImageResource(res); v.setColorFilter(color);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return v;
    }

    private LinearLayout.LayoutParams lp(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }

    private TextView chip(String t, int color) {
        TextView v = tv(t, 11, color, true);
        v.setPadding(dp(9), dp(3), dp(9), dp(3));
        v.setBackground(rect((color & 0x00FFFFFF) | (0x26 << 24), 20, (color & 0x00FFFFFF) | (0x55 << 24), 1));
        return v;
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(16), dp(14), dp(16), dp(14));
        l.setBackground(rect(CARD, 18, LINE, 1));
        return l;
    }

    private TextView button(String t, int fill, int textColor) {
        TextView v = tv(t, 13, textColor, true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(14), dp(11), dp(14), dp(11));
        if (fill == ACCENT) {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{ACCENT, VIOLET});
            g.setCornerRadius(dp(14)); v.setBackground(g);
        } else v.setBackground(rect(fill, 14, LINE, fill == CARD2 ? 1 : 0));
        Fx.press(v);
        return v;
    }

    private ScrollView page() {
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.setVerticalScrollBarEnabled(false);
        return s;
    }

    private LinearLayout pageColumn(ScrollView s) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(18), dp(20), dp(18), dp(24));
        s.addView(c, new ViewGroup.LayoutParams(-1, -2));
        return c;
    }

    private String catLabel(String c) {
        if (Profile.SNAP.equals(c)) return "Snapchat";
        if (Profile.YT.equals(c)) return "YouTube";
        if (c == null || c.isEmpty()) return "بدون قسم";
        return c;                                   // custom category: show the name as typed
    }
    private int catIcon(String c) {
        if (c == null || c.isEmpty()) return R.drawable.ic_apps;
        return R.drawable.ic_folder;                 // custom categories get a neutral folder icon
    }

    /** Official supplied artwork for Snapchat and YouTube; keep original colors (no tint). */
    private ImageView categoryIconView(String category, int sizeDp) {
        ImageView v = new ImageView(this);
        if (Profile.SNAP.equals(category)) {
            v.setImageResource(R.drawable.ic_snapchat_brand);
        } else if (Profile.YT.equals(category)) {
            v.setImageResource(R.drawable.ic_youtube_brand);
        } else {
            v.setImageResource(catIcon(category));
            v.setColorFilter(catColor(category));
        }
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return v;
    }
    private int catColor(String c) {
        if (Profile.SNAP.equals(c)) return AMBER;
        if (Profile.YT.equals(c)) return RED;
        if (c == null || c.isEmpty()) return MUTED;
        return VIOLET;
    }

    /** Distinct categories currently in use, ordered: Snapchat, YouTube, then custom ones A→Z, "بدون قسم" last. */
    private List<String> existingCategories() {
        java.util.TreeSet<String> custom = new java.util.TreeSet<>();
        boolean hasNone = false;
        for (Profile p : ProfileStore.list(this)) {
            String c = p.category == null ? "" : p.category;
            if (c.isEmpty()) hasNone = true;
            else if (!Profile.SNAP.equals(c) && !Profile.YT.equals(c)) custom.add(c);
        }
        List<String> out = new ArrayList<>();
        out.add(Profile.SNAP); out.add(Profile.YT);
        out.addAll(custom);
        if (hasNone) out.add(Profile.NONE);
        return out;
    }

    private interface CatPick { void onPick(String category); }

    /** Reusable picker: existing categories + "قسم جديد" (free text) + "بدون قسم". Used at import time and to move a profile later. */
    private void pickCategory(String title, CatPick cb) {
        List<String> cats = existingCategories();
        List<String> labels = new ArrayList<>();
        for (String c : cats) if (!c.isEmpty()) labels.add(catLabel(c));
        labels.add("➕ قسم جديد");
        labels.add("🚫 بدون قسم");
        final List<String> catsNoNone = new ArrayList<>();
        for (String c : cats) if (!c.isEmpty()) catsNoNone.add(c);
        new AlertDialog.Builder(this).setTitle(title)
            .setItems(labels.toArray(new String[0]), (d, which) -> {
                if (which < catsNoNone.size()) { cb.onPick(catsNoNone.get(which)); return; }
                if (which == catsNoNone.size()) {               // قسم جديد
                    EditText e = new EditText(this);
                    e.setHint("اسم القسم");
                    new AlertDialog.Builder(this).setTitle("قسم جديد").setView(e)
                        .setPositiveButton("إنشاء", (d2, w2) -> {
                            String n = e.getText().toString().trim();
                            cb.onPick(n.isEmpty() ? Profile.NONE : n);
                        }).setNegativeButton("إلغاء", null).show();
                } else cb.onPick(Profile.NONE);                 // بدون قسم
            }).show();
    }

    // ------------------------------------------------------------------ navigation
    private void showTab(int t) {
        tab = t;
        content.removeAllViews();
        View v;
        if (t == 0) v = homePage(); else if (t == 1) v = configsPage(); else if (t == 2) v = inboxPage(); else v = aboutPage();
        content.addView(v, new FrameLayout.LayoutParams(-1, -1));
        nav.removeAllViews();
        String[] labels = {"الرئيسية", "الإعدادات", "الرسائل", "حول"};
        int[] icons = {R.drawable.ic_home, R.drawable.ic_folder, R.drawable.ic_bell, R.drawable.ic_info};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            int col = i == t ? ACCENT : MUTED;
            ImageView navIc = icon(icons[i], col, 24);
            item.addView(navIc);
            if (i == t) Fx.pop(navIc);
            Fx.press(item);
            TextView l = tv(labels[i], 11, col, i == t);
            l.setPadding(0, dp(2), 0, 0);
            item.addView(l);
            item.setOnClickListener(x -> showTab(idx));
            nav.addView(item, new LinearLayout.LayoutParams(0, -1, 1f));
        }
        applyState();
    }

    // ------------------------------------------------------------------ Home
    private View homePage() {
        ScrollView s = page();
        LinearLayout c = pageColumn(s);
        LinearLayout hdr = new LinearLayout(this);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        ImageView lg = new ImageView(this);
        lg.setImageResource(R.drawable.vexon_logo);
        Fx.pressIcon(lg);
        hdr.addView(lg, new LinearLayout.LayoutParams(dp(46), dp(46)));
        LinearLayout ht = new LinearLayout(this); ht.setOrientation(LinearLayout.VERTICAL);
        TextView logo = tv("VEXON", 24, TEXT, true);
        logo.setLetterSpacing(0.18f);
        logo.post(() -> logo.getPaint().setShader(new LinearGradient(0, 0, logo.getWidth(), 0, ACCENT, VIOLET, Shader.TileMode.CLAMP)));
        ht.addView(logo);
        ht.addView(tv("اتصال آمن وسريع", 12, MUTED, false));
        hdr.addView(ht, lp(-2, -2, 12, 0, 0, 0));
        c.addView(hdr, lp(-1, -2, 0, 0, 0, 10));

        LinearLayout banners = new LinearLayout(this);
        banners.setOrientation(LinearLayout.VERTICAL);
        if ("1".equals(ProfileStore.get(this, "maintenance")))
            banners.addView(banner("وضع الصيانة مفعّل حالياً. قد يتعذر الاتصال.", R.drawable.ic_bolt, AMBER), lp(-1, -2, 0, 0, 0, 8));
        if ("0".equals(ProfileStore.get(this, "connect_enabled")))
            banners.addView(banner("الاتصال متوقف مؤقتاً من الإدارة.", R.drawable.ic_lock, RED), lp(-1, -2, 0, 0, 0, 8));
        String motd = ProfileStore.get(this, "motd");
        if (!motd.isEmpty()) banners.addView(banner(motd, R.drawable.ic_info, VIOLET), lp(-1, -2, 0, 0, 0, 8));
        c.addView(banners, lp(-1, -2, 0, 0, 0, 0));

        orb = new OrbView(this);
        orb.setOnClickListener(v -> onConnect());
        Fx.press(orb);
        c.addView(orb, lp(-1, dp(290), 0, 0, 0, 0));

        statusText = tv("غير متصل", 20, TEXT, true);
        statusText.setGravity(Gravity.CENTER);
        c.addView(statusText, lp(-1, -2, 0, -6, 0, 0));
        timerText = tv("00:00:00", 14, MUTED, false);
        timerText.setGravity(Gravity.CENTER);
        c.addView(timerText, lp(-1, -2, 0, 2, 0, 16));

        // live speed
        LinearLayout sp = card();
        LinearLayout srow = new LinearLayout(this);
        srow.setGravity(Gravity.CENTER_VERTICAL);
        srow.addView(icon(R.drawable.ic_arrow_down, GREEN, 18));
        speedDown = tv("0 KB/s", 14, TEXT, true);
        srow.addView(speedDown, lp(0, -2, 6, 0, 0, 0)); ((LinearLayout.LayoutParams) speedDown.getLayoutParams()).weight = 1;
        srow.addView(icon(R.drawable.ic_arrow_up, ACCENT, 18));
        speedUp = tv("0 KB/s", 14, TEXT, true);
        srow.addView(speedUp, lp(0, -2, 6, 0, 0, 0)); ((LinearLayout.LayoutParams) speedUp.getLayoutParams()).weight = 1;
        sp.addView(srow);
        c.addView(sp, lp(-1, -2, 0, 0, 0, 12));

        // selected profile
        Profile p = ProfileStore.selected(this);
        LinearLayout pc = card();
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (p == null) {
            row.addView(icon(R.drawable.ic_plus, ACCENT, 26));
            LinearLayout t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL);
            t.addView(tv("لا يوجد إعداد محدد", 15, TEXT, true));
            t.addView(tv("استورد ملف .vxn أو زامن من السيرفر", 12, MUTED, false));
            row.addView(t, lp(0, -2, 12, 0, 0, 0)); ((LinearLayout.LayoutParams) t.getLayoutParams()).weight = 1;
        } else {
            row.addView(icon("SSH".equals(p.type) ? R.drawable.ic_terminal : R.drawable.ic_bolt, ACCENT, 26));
            LinearLayout t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL);
            t.addView(tv(p.name, 15, TEXT, true));
            LinearLayout chips = new LinearLayout(this);
            chips.addView(chip(p.type, ACCENT));
            chips.addView(chip(catLabel(p.category), catColor(p.category)), lp(-2, -2, 6, 0, 0, 0));
            t.addView(chips, lp(-2, -2, 0, 6, 0, 0));
            row.addView(t, lp(0, -2, 12, 0, 0, 0)); ((LinearLayout.LayoutParams) t.getLayoutParams()).weight = 1;
        }
        TextView change = button(p == null ? "إضافة" : "تغيير", CARD2, TEXT);
        change.setOnClickListener(v -> showTab(1));
        row.addView(change);
        pc.addView(row);
        c.addView(pc, lp(-1, -2, 0, 0, 0, 12));

        // announcements
        try {
            JSONArray an = new JSONArray(ProfileStore.get(this, "announcements").isEmpty() ? "[]" : ProfileStore.get(this, "announcements"));
            for (int i = 0; i < an.length(); i++)
                c.addView(banner(an.getJSONObject(i).optString("text"), R.drawable.ic_bell, ACCENT), lp(-1, -2, 0, 0, 0, 8));
        } catch (Exception ignored) { }

        // connection log — small, fixed-height panel with a copy-last-10 action
        LinearLayout lc = card();
        LinearLayout lh = new LinearLayout(this);
        lh.setGravity(Gravity.CENTER_VERTICAL);
        TextView lt = tv("سجل الاتصال", 13, MUTED, true);
        lh.addView(lt, lp(0, -2, 0, 0, 0, 0)); ((LinearLayout.LayoutParams) lt.getLayoutParams()).weight = 1;
        ImageView copyIc = icon(R.drawable.ic_copy, VIOLET, 18);
        copyIc.setPadding(dp(6), dp(6), dp(6), dp(6));
        Fx.pressIcon(copyIc);
        copyIc.setOnClickListener(v -> {
            List<String> all = ProfileStore.logs(this);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(10, all.size()); i++) sb.append(all.get(i)).append("\n");
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("vexon_log", sb.toString().trim()));
            toast("تم النسخ");
        });
        lh.addView(copyIc);
        lc.addView(lh, lp(-1, -2, 0, 0, 0, 6));

        ScrollView logScroll = new ScrollView(this);
        logListView = new LinearLayout(this);
        logListView.setOrientation(LinearLayout.VERTICAL);
        logScroll.addView(logListView, new ScrollView.LayoutParams(-1, -2));
        lc.addView(logScroll, lp(-1, dp(150), 0, 0, 0, 0));
        c.addView(lc, lp(-1, -2, 0, 4, 0, 0));
        refreshLogPanel();

        applyState();
        return s;
    }

    private View banner(String text, int ic, int color) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(14), dp(12), dp(14), dp(12));
        l.setBackground(rect((color & 0x00FFFFFF) | (0x1A << 24), 16, (color & 0x00FFFFFF) | (0x55 << 24), 1));
        l.addView(icon(ic, color, 20));
        TextView t = tv(text, 13, TEXT, false);
        l.addView(t, lp(0, -2, 10, 0, 0, 0));
        ((LinearLayout.LayoutParams) t.getLayoutParams()).weight = 1;
        return l;
    }

    // ------------------------------------------------------------------ Configs
    private View configsPage() {
        ScrollView s = page();
        LinearLayout c = pageColumn(s);
        c.addView(tv("الإعدادات", 24, TEXT, true));
        c.addView(tv("اختر إعداداً للاتصال، أو أضف جديداً", 12, MUTED, false), lp(-2, -2, 0, 2, 0, 14));

        LinearLayout actions = new LinearLayout(this);
        TextView imp = button("استيراد ملف", ACCENT, Color.WHITE);
        imp.setOnClickListener(v -> pickFile());
        TextView paste = button("لصق إعداد", CARD2, TEXT);
        paste.setOnClickListener(v -> showPasteDialog());
        TextView sync = button(syncing ? "جارٍ المزامنة…" : "مزامنة", CARD2, TEXT);
        sync.setOnClickListener(v -> startSync(true));
        actions.addView(imp, new LinearLayout.LayoutParams(0, -2, 1f));
        actions.addView(paste, lp(0, -2, 8, 0, 0, 0)); ((LinearLayout.LayoutParams) paste.getLayoutParams()).weight = 1;
        actions.addView(sync, lp(0, -2, 8, 0, 0, 0)); ((LinearLayout.LayoutParams) sync.getLayoutParams()).weight = 1;
        c.addView(actions, lp(-1, -2, 0, 0, 0, 8));
        TextView pingAll = button("فحص سرعة الاتصال بالخوادم", CARD2, TEXT);
        pingAll.setOnClickListener(v -> pingAll());
        c.addView(pingAll, lp(-1, -2, 0, 0, 0, 16));

        List<Profile> all = ProfileStore.list(this);
        if (all.isEmpty()) {
            LinearLayout e = card();
            e.setGravity(Gravity.CENTER);
            e.setPadding(dp(20), dp(30), dp(20), dp(30));
            e.addView(icon(R.drawable.ic_download, MUTED, 40));
            TextView t = tv("لا توجد إعدادات بعد", 15, TEXT, true); t.setGravity(Gravity.CENTER);
            e.addView(t, lp(-2, -2, 0, 10, 0, 0));
            TextView d = tv("افتح ملف .vxn من تيليجرام أو مدير الملفات واختر VEXON، أو اضغط استيراد ملف.", 12, MUTED, false);
            d.setGravity(Gravity.CENTER);
            e.addView(d, lp(-2, -2, 0, 6, 0, 0));
            c.addView(e, lp(-1, -2, 0, 0, 0, 0));
            return s;
        }
        Profile sel = ProfileStore.selected(this);
        java.util.LinkedHashSet<String> cats = new java.util.LinkedHashSet<>();
        cats.add(Profile.SNAP); cats.add(Profile.YT);
        for (Profile p : all) if (p.category != null && !p.category.isEmpty()) cats.add(p.category);
        cats.add(Profile.NONE);
        for (String cat : cats) {
            List<Profile> list = new ArrayList<>();
            for (Profile p : all) if (cat.equals(p.category) || (cat.isEmpty() && (p.category == null || p.category.isEmpty()))) list.add(p);
            if (list.isEmpty()) continue;
            LinearLayout head = new LinearLayout(this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(categoryIconView(cat, 26));
            head.addView(tv(catLabel(cat) + " (" + list.size() + ")", 13, MUTED, true), lp(-2, -2, 8, 0, 0, 0));
            c.addView(head, lp(-2, -2, 0, 4, 0, 8));
            if (cat.isEmpty())
                c.addView(tv("اضغط مطوّلاً على أي إعداد هنا لنقله إلى قسم.", 11, MUTED, false), lp(-2, -2, 0, 0, 0, 6));
            for (Profile p : list) c.addView(profileRow(p, sel != null && sel.id.equals(p.id)), lp(-1, -2, 0, 0, 0, 8));
        }
        return s;
    }

    private void exportVxn(Profile p) {
        try {
            File dir = new File(getCacheDir(), "vxn_exports");
            dir.mkdirs();
            String safe = p.name.replaceAll("[^\\p{L}\\p{N} _-]", "").trim();
            if (safe.isEmpty()) safe = "vexon";
            File f = new File(dir, safe + "_" + p.id + ".vxn");
            byte[] data = VxnWriter.pack(safe + ".vxn", p.raw);
            java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
            fo.write(data); fo.close();
            Uri uri = VxnFileProvider.uriFor(this, f);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("application/octet-stream");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "مشاركة/حفظ " + safe + ".vxn"));
        } catch (Exception e) {
            toast("تعذر إنشاء الملف: " + (e.getMessage() == null ? "" : e.getMessage()));
        }
    }

    private View profileRow(Profile p, boolean selected) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(12), dp(14), dp(12));
        r.setBackground(rect(selected ? CARD2 : CARD, 16, selected ? ACCENT : LINE, selected ? 2 : 1));
        FrameLayout badge = new FrameLayout(this);
        badge.setBackground(rect((catColor(p.category) & 0x00FFFFFF) | (0x22 << 24), 12, 0, 0));
        ImageView ic = "SSH".equals(p.type) ? icon(R.drawable.ic_terminal, catColor(p.category), 22)
                : categoryIconView(p.category, 26);
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(dp(22), dp(22)); fp.gravity = Gravity.CENTER;
        badge.addView(ic, fp);
        r.addView(badge, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL);
        t.addView(tv(p.name, 14, TEXT, true));
        LinearLayout chips = new LinearLayout(this);
        chips.addView(chip(p.type, ACCENT));
        chips.addView(chip(p.locked() ? "🔒 محمي" : "محلي", p.locked() ? VIOLET : MUTED), lp(-2, -2, 6, 0, 0, 0));
        Integer ms = pings.get(p.id);
        if (ms != null) chips.addView(chip(ms < 0 ? "لا استجابة" : ms + " ms", ms < 0 ? RED : (ms < 250 ? GREEN : AMBER)), lp(-2, -2, 6, 0, 0, 0));
        t.addView(chips, lp(-2, -2, 0, 6, 0, 0));
        r.addView(t, lp(0, -2, 12, 0, 0, 0)); ((LinearLayout.LayoutParams) t.getLayoutParams()).weight = 1;
        ImageView dl = icon(R.drawable.ic_download, VIOLET, 20);
        dl.setPadding(dp(6), dp(6), dp(6), dp(6));
        Fx.pressIcon(dl);
        dl.setOnClickListener(v -> exportVxn(p));
        r.addView(dl, lp(-2, -2, 4, 0, 0, 0));
        if (selected) r.addView(icon(R.drawable.ic_check, GREEN, 22), lp(-2, -2, 6, 0, 0, 0));
        Fx.press(r);
        r.setOnClickListener(v -> { ProfileStore.select(this, p.id); showTab(1); });
        r.setOnLongClickListener(v -> {
            if (p.locked()) {            // sealed profile: no copy, only removal + category move
                new AlertDialog.Builder(this).setTitle(p.name)
                    .setItems(new String[]{"نقل إلى قسم", "حذف"}, (d, which) -> {
                        if (which == 0) pickCategory("نقل \"" + p.name + "\" إلى", cat -> { p.category = cat; ProfileStore.update(this, p); showTab(1); });
                        else new AlertDialog.Builder(this).setTitle(p.name).setMessage("إعداد محمي من الإدارة. هل تريد حذفه من جهازك؟")
                            .setPositiveButton("حذف", (d2, w) -> { ProfileStore.remove(this, p.id); showTab(1); })
                            .setNegativeButton("إلغاء", null).show();
                    }).show();
                return true;
            }
            new AlertDialog.Builder(this).setTitle(p.name)
                .setItems(new String[]{"نسخ الإعداد", "نقل إلى قسم", "حذف"}, (d, which) -> {
                    if (which == 0) {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("vexon", p.raw));
                        toast("تم النسخ");
                    } else if (which == 1) {
                        pickCategory("نقل \"" + p.name + "\" إلى", cat -> { p.category = cat; ProfileStore.update(this, p); showTab(1); });
                    } else {
                        new AlertDialog.Builder(this).setTitle(p.name).setMessage("حذف هذا الإعداد؟")
                            .setPositiveButton("حذف", (d2, w) -> { ProfileStore.remove(this, p.id); showTab(1); })
                            .setNegativeButton("إلغاء", null).show();
                    }
                }).show();
            return true;
        });
        return r;
    }

    // ------------------------------------------------------------------ Inbox
    private View inboxPage() {
        ScrollView s = page();
        LinearLayout c = pageColumn(s);
        c.addView(tv("الرسائل", 24, TEXT, true));
        c.addView(tv("إشعارات وإعلانات من الإدارة", 12, MUTED, false), lp(-2, -2, 0, 2, 0, 14));
        JSONArray inbox = ProfileStore.inbox(this);
        if (inbox.length() == 0) {
            LinearLayout e = card();
            e.setGravity(Gravity.CENTER);
            e.setPadding(dp(20), dp(30), dp(20), dp(30));
            e.addView(icon(R.drawable.ic_bell, MUTED, 40));
            TextView t = tv("لا توجد رسائل", 15, TEXT, true); t.setGravity(Gravity.CENTER);
            e.addView(t, lp(-2, -2, 0, 10, 0, 0));
            c.addView(e, lp(-1, -2, 0, 0, 0, 0));
            return s;
        }
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        for (int i = 0; i < inbox.length(); i++) {
            JSONObject o = inbox.optJSONObject(i);
            if (o == null) continue;
            LinearLayout card = card();
            card.addView(tv(o.optString("text"), 14, TEXT, false));
            card.addView(tv(f.format(new Date(o.optLong("ts") * 1000L)), 11, MUTED, false), lp(-2, -2, 0, 8, 0, 0));
            c.addView(card, lp(-1, -2, 0, 0, 0, 8));
        }
        return s;
    }

    // ------------------------------------------------------------------ About
    private View aboutPage() {
        ScrollView s = page();
        LinearLayout c = pageColumn(s);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.vexon_logo);
        Fx.pressIcon(logo);
        c.addView(logo, lp(dp(96), dp(96), 0, 10, 0, 0));
        TextView n = tv("VEXON", 24, TEXT, true); n.setLetterSpacing(0.18f);
        c.addView(n, lp(-2, -2, 0, 12, 0, 0));
        c.addView(tv("الإصدار " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")", 12, MUTED, false), lp(-2, -2, 0, 2, 0, 18));

        LinearLayout info = card();
        info.addView(infoRow("حالة الخادم", ServerApi.configured() ? "مضبوط" : "غير مضبوط (لا مفتاح)", ServerApi.configured() ? GREEN : RED));
        info.addView(infoRow("آخر مزامنة", ProfileStore.get(this, "last_sync").isEmpty() ? "—" : ProfileStore.get(this, "last_sync"), TEXT));
        info.addView(infoRow("معرّف الجهاز", ProfileStore.deviceId(this).substring(0, 8), TEXT));
        c.addView(info, lp(-1, -2, 0, 0, 0, 12));

        TextView sync = button("مزامنة الآن", ACCENT, Color.WHITE);
        sync.setOnClickListener(v -> startSync(true));
        c.addView(sync, lp(-1, -2, 0, 0, 0, 8));
        String url = ProfileStore.get(this, "update_url");
        if (!url.isEmpty()) {
            TextView up = button("تحميل آخر تحديث", CARD2, TEXT);
            up.setOnClickListener(v -> openUrl(url));
            c.addView(up, lp(-1, -2, 0, 0, 0, 8));
        }
        TextView note = tv("ملفات .vxn تُفتح مباشرة: اضغط على الملف في تيليجرام أو مدير الملفات واختر VEXON.", 12, MUTED, false);
        note.setGravity(Gravity.CENTER);
        c.addView(note, lp(-1, -2, 8, 12, 8, 14));

        // supported formats
        LinearLayout fm = card();
        fm.addView(tv("الصيغ المدعومة", 13, MUTED, true));
        TextView ft = tv("VLESS • VMess • Trojan • Shadowsocks • SOCKS • Hysteria2 • WireGuard\nXray JSON (حتى مع الحقن عبر بروكسي) • SSH + Payload/SNI\nروابط الاشتراك (URL) وقوائم Base64 • ملفات .vxn", 12, TEXT, false);
        ft.setLineSpacing(dp(3), 1f);
        fm.addView(ft, lp(-1, -2, 0, 6, 0, 0));
        c.addView(fm, lp(-1, -2, 0, 0, 0, 14));

        // developer credit
        LinearLayout dev = card();
        dev.setGravity(Gravity.CENTER_HORIZONTAL);
        dev.setPadding(dp(16), dp(18), dp(16), dp(18));
        dev.addView(tv("المطوّر", 11, MUTED, false));
        TextView dn = tv("VEXON", 22, TEXT, true); dn.setLetterSpacing(0.2f);
        dn.post(() -> dn.getPaint().setShader(new LinearGradient(0, 0, dn.getWidth(), 0, ACCENT, VIOLET, Shader.TileMode.CLAMP)));
        dev.addView(dn, lp(-2, -2, 0, 2, 0, 12));
        LinearLayout tg = new LinearLayout(this);
        tg.setGravity(Gravity.CENTER_VERTICAL);
        tg.setPadding(dp(18), dp(10), dp(18), dp(10));
        GradientDrawable tgBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{ACCENT, VIOLET});
        tgBg.setCornerRadius(dp(26)); tg.setBackground(tgBg);
        tg.addView(icon(R.drawable.ic_telegram, Color.WHITE, 22));
        tg.addView(tv("t.me/VE_X_O_N", 14, Color.WHITE, true), lp(-2, -2, 10, 0, 0, 0));
        Fx.press(tg);
        tg.setOnClickListener(v -> openUrl("https://t.me/VE_X_O_N"));
        dev.addView(tg);
        dev.addView(tv("© 2026 VEXON — جميع الحقوق محفوظة", 11, MUTED, false), lp(-2, -2, 0, 12, 0, 0));
        c.addView(dev, lp(-1, -2, 0, 0, 0, 0));
        return s;
    }

    private View infoRow(String k, String v, int color) {
        LinearLayout r = new LinearLayout(this);
        r.setPadding(0, dp(7), 0, dp(7));
        TextView a = tv(k, 13, MUTED, false);
        r.addView(a, new LinearLayout.LayoutParams(0, -2, 1f));
        r.addView(tv(v, 13, color, true));
        return r;
    }

    // ------------------------------------------------------------------ connect
    private void applyState() {
        if (orb != null) orb.setState(vpnState);
        if (statusText != null) {
            String[] names = {"غير متصل", "جارٍ الاتصال…", "متصل", "فشل الاتصال"};
            int[] cols = {TEXT, AMBER, GREEN, RED};
            statusText.setText(names[vpnState]); statusText.setTextColor(cols[vpnState]);
        }
        if (timerText != null && vpnState != OrbView.CONNECTED) timerText.setText("00:00:00");
    }

    private void onConnect() {
        if (vpnState == OrbView.CONNECTING) return;
        if (VexonVpnService.running) {
            startService(new Intent(this, VexonVpnService.class).setAction(VexonVpnService.ACTION_STOP));
            return;
        }
        if ("0".equals(ProfileStore.get(this, "connect_enabled"))) { toast("الاتصال متوقف مؤقتاً من الإدارة"); return; }
        if (forceUpdateNeeded()) { checkForceUpdate(); return; }
        Profile p = ProfileStore.selected(this);
        if (p == null) { toast("اختر إعداداً أولاً"); showTab(1); return; }
        try {
            Intent consent = VpnService.prepare(this);
            if (consent != null) startActivityForResult(consent, REQ_VPN);
            else startVpn();
        } catch (Exception e) { toast("تعذر طلب موافقة VPN"); }
    }

    private void startVpn() {
        Profile p = ProfileStore.selected(this);
        if (p == null) return;
        Intent i = new Intent(this, VexonVpnService.class).setAction(VexonVpnService.ACTION_START)
                .putExtra(VexonVpnService.EXTRA_CONFIG, p.raw)
                .putExtra(VexonVpnService.EXTRA_NAME, p.name)
                .putExtra(VexonVpnService.EXTRA_SERVER_ID, p.serverId);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
            vpnState = OrbView.CONNECTING; applyState();
        } catch (Exception e) { toast("تعذر تشغيل الخدمة"); }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_VPN && res == RESULT_OK) startVpn();
        if (req == REQ_PICK && res == RESULT_OK && data != null && data.getData() != null) importUri(data.getData());
    }

    // ------------------------------------------------------------------ import
    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try { startActivityForResult(i, REQ_PICK); } catch (Exception e) { toast("لا يوجد مدير ملفات"); }
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        Uri uri = null;
        String a = intent.getAction();
        if (Intent.ACTION_VIEW.equals(a)) uri = intent.getData();
        else if (Intent.ACTION_SEND.equals(a)) {
            try {
                if (Build.VERSION.SDK_INT >= 33) uri = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
                else uri = (Uri) intent.getParcelableExtra(Intent.EXTRA_STREAM);
            } catch (Exception ignored) { }
        }
        if (uri != null) { importUri(uri); setIntent(new Intent()); }
    }

    private void importUri(Uri uri) {
        new Thread(() -> {
            try {
                byte[] data = Importer.readUri(this, uri);
                String name = uri.getLastPathSegment() == null ? "VEXON" : uri.getLastPathSegment();
                Importer.Result r = Importer.fromBytes(data, name, "local", -1);
                ui.post(() -> finishImport(r));
            } catch (Exception e) {
                ui.post(() -> new AlertDialog.Builder(this).setTitle("تعذر فتح الملف")
                    .setMessage(e.getMessage() == null ? "ملف غير صالح" : e.getMessage())
                    .setPositiveButton("حسناً", null).show());
            }
        }).start();
    }

    private void finishImport(Importer.Result r) {
        if (!r.profiles.isEmpty()) ProfileStore.add(this, r.profiles);
        String msg;
        if (r.profiles.isEmpty()) {
            msg = r.locked > 0
                ? "الملف يحتوي إعدادات مقفلة/مشفرة بتنسيق آخر لا يمكن تشغيلها هنا."
                : "لم أجد داخل الملف رابط vless/vmess/trojan/ss ولا إعداد SSH صالحاً.";
        } else {
            msg = "تم استيراد " + r.profiles.size() + " إعداد";
            if (r.locked > 0) msg += "\n(" + r.locked + " ملف مقفل تم تجاهله)";
        }
        new AlertDialog.Builder(this).setTitle(r.profiles.isEmpty() ? "لا توجد إعدادات" : "تم الاستيراد")
            .setMessage(msg).setPositiveButton("حسناً", null).show();
        showTab(1);
    }

    private void showPasteDialog() {
        EditText e = new EditText(this);
        e.setHint("الصق رابط (vless / vmess / trojan / ss / wireguard …) أو إعداد Xray JSON أو SSH أو رابط اشتراك");
        e.setMinLines(5); e.setGravity(Gravity.TOP);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        new AlertDialog.Builder(this).setTitle("لصق إعداد").setView(e)
            .setPositiveButton("التالي", (d, w) -> pasteImport(e.getText().toString().trim()))
            .setNegativeButton("إلغاء", null).show();
    }

    private void pasteImport(String txt) {
        if (txt.isEmpty()) { toast("لا يوجد نص"); return; }
        if (Importer.isUrl(txt)) {
            toast("جارٍ جلب الاشتراك…");
            new Thread(() -> {
                try {
                    String body = Importer.fetchUrl(txt);
                    Importer.Result r = new Importer.Result();
                    Importer.parseText("اشتراك", body, "local", -1, r);
                    ui.post(() -> askCategory(r));
                } catch (Exception ex) {
                    ui.post(() -> toast("تعذر جلب الرابط: " + (ex.getMessage() == null ? "" : ex.getMessage())));
                }
            }).start();
            return;
        }
        Importer.Result r = new Importer.Result();
        Importer.parseText("pasted", txt, "local", -1, r);
        askCategory(r);
    }

    private void askCategory(Importer.Result r) {
        if (r.profiles.isEmpty()) { finishImport(r); return; }
        pickCategory("إلى أي قسم؟ (" + r.profiles.size() + " إعداد)", cat -> {
            for (Profile p : r.profiles) p.category = cat;
            finishImport(r);
        });
    }

    // ------------------------------------------------------------------ latency test
    private void pingAll() {
        final List<Profile> all = ProfileStore.list(this);
        if (all.isEmpty()) { toast("لا توجد إعدادات"); return; }
        toast("جارٍ الفحص…");
        pings.clear();
        final java.util.concurrent.atomic.AtomicInteger left = new java.util.concurrent.atomic.AtomicInteger(all.size());
        for (final Profile p : all) {
            new Thread(() -> {
                int ms = -1;
                try {
                    String host = null; int port = 0;
                    SshConfig sc = XrayConfigBuilder.extractLink(p.raw) == null && XrayConfigBuilder.jsonOutbound(p.raw) == null ? SshConfig.parse(p.raw) : null;
                    org.json.JSONObject inj = XrayConfigBuilder.injectionOf(p.raw);
                    if (sc != null) { host = sc.host; port = sc.port; }
                    else if (inj != null) { host = inj.getString("host"); port = inj.getInt("port"); }
                    else { String[] ep = XrayConfigBuilder.endpointOfText(p.raw); if (ep != null) { host = ep[0]; port = Integer.parseInt(ep[1]); } }
                    if (host != null) {
                        long t0 = System.nanoTime();
                        java.net.Socket sk = new java.net.Socket();
                        sk.connect(new java.net.InetSocketAddress(host, port), 4000);
                        ms = (int) ((System.nanoTime() - t0) / 1000000L);
                        sk.close();
                    }
                } catch (Exception ignored) { }
                pings.put(p.id, ms);
                if (left.decrementAndGet() == 0) ui.post(() -> { if (tab == 1) showTab(1); });
            }).start();
        }
    }

    // ------------------------------------------------------------------ server sync
    private void startSync(boolean manual) {
        if (!ServerApi.configured()) { if (manual) toast("مفتاح الخادم غير مضبوط في هذا الإصدار"); return; }
        if (syncing) return;
        syncing = true;
        if (manual) toast("جارٍ المزامنة…");
        new Thread(() -> {
            String err = null; int got = 0;
            try {
                JSONObject j = ServerApi.sync(ProfileStore.deviceId(this), ProfileStore.lastMessageId(this));
                JSONObject st = j.getJSONObject("settings");
                ProfileStore.put(this, "connect_enabled", st.optBoolean("connect_enabled", true) ? "1" : "0");
                ProfileStore.put(this, "maintenance", st.optBoolean("maintenance", false) ? "1" : "0");
                ProfileStore.put(this, "min_version", String.valueOf(st.optInt("min_version", 1)));
                ProfileStore.put(this, "update_url", st.optString("update_url", ""));
                ProfileStore.put(this, "motd", st.optString("motd", ""));
                ProfileStore.put(this, "announcements", j.optJSONArray("announcements") == null ? "[]" : j.getJSONArray("announcements").toString());

                JSONArray notes = j.optJSONArray("notifications");
                for (int i = 0; notes != null && i < notes.length(); i++) {
                    JSONObject n = notes.getJSONObject(i);
                    ProfileStore.addInbox(this, "notify", n.optString("text"), n.optLong("ts"));
                    systemNotify(n.optString("text"));
                }
                ProfileStore.setLastMessageId(this, j.optLong("last_message_id", ProfileStore.lastMessageId(this)));

                List<Profile> fromServer = new ArrayList<>();
                JSONArray cfgs = j.optJSONArray("configs");
                for (int i = 0; cfgs != null && i < cfgs.length(); i++) {
                    JSONObject c = cfgs.getJSONObject(i);
                    try {
                        byte[] data = ServerApi.downloadConfig(c.getInt("id"));
                        Importer.Result r = Importer.fromBytes(data, c.optString("name", "server"), "server", c.getInt("id"));
                        for (Profile p : r.profiles) { p.category = c.optString("category", p.category); fromServer.add(p); }
                    } catch (Exception ignored) { /* skip one bad config, keep going */ }
                }
                // keep the previous selection if the same server profile still exists
                ProfileStore.replaceServer(this, fromServer);
                got = fromServer.size();
                ProfileStore.put(this, "last_sync", new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date()));
            } catch (Exception e) { err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(); }
            final String fe = err; final int fg = got;
            ui.post(() -> {
                syncing = false;
                if (fe != null) { if (manual) toast("تعذرت المزامنة: " + fe); }
                else if (manual) toast("تمت المزامنة • " + fg + " إعداد من السيرفر");
                showTab(tab);
                checkForceUpdate();
            });
        }).start();
    }

    private boolean forceUpdateNeeded() {
        try { return Integer.parseInt(ProfileStore.get(this, "min_version").isEmpty() ? "1" : ProfileStore.get(this, "min_version")) > BuildConfig.VERSION_CODE; }
        catch (Exception e) { return false; }
    }

    private void checkForceUpdate() {
        if (!forceUpdateNeeded()) return;
        String url = ProfileStore.get(this, "update_url");
        AlertDialog.Builder b = new AlertDialog.Builder(this).setCancelable(false).setTitle("تحديث مطلوب")
            .setMessage("هذا الإصدار لم يعد مدعوماً. حدّث التطبيق للمتابعة.");
        if (!url.isEmpty()) b.setPositiveButton("تحديث", (d, w) -> { openUrl(url); finish(); });
        b.setNegativeButton("خروج", (d, w) -> finish()).show();
    }

    // ------------------------------------------------------------------ misc
    private void openUrl(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception e) { toast("تعذر فتح الرابط"); }
    }

    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }

    private static final java.text.SimpleDateFormat LOG_TIME = new java.text.SimpleDateFormat("HH:mm:ss", Locale.US);

    private void logState(String st) {
        Profile sel = ProfileStore.selected(this);
        String who = sel == null ? "" : " — " + sel.name;
        String line;
        switch (st) {
            case "connecting": line = "⏳ جارٍ الاتصال" + who; break;
            case "connected": line = "✅ تم الاتصال بنجاح" + who; break;
            case "error": line = "❌ فشل الاتصال" + who; break;
            case "disconnected": line = "🔌 تم قطع الاتصال" + who; break;
            default: return;
        }
        ProfileStore.addLog(this, "[" + LOG_TIME.format(new java.util.Date()) + "] " + line);
        refreshLogPanel();
    }

    private LinearLayout logListView;

    private void refreshLogPanel() {
        if (logListView == null) return;
        logListView.removeAllViews();
        List<String> logs = ProfileStore.logs(this);
        if (logs.isEmpty()) {
            TextView t = tv("لا توجد سجلات بعد", 12, MUTED, false);
            t.setPadding(0, dp(6), 0, dp(6));
            logListView.addView(t);
            return;
        }
        for (String line : logs) {
            TextView t = tv(line, 12, TEXT, false);
            t.setPadding(0, dp(5), 0, dp(5));
            logListView.addView(t);
        }
    }

    private void createChannels() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel("vexon_alerts", "تنبيهات VEXON", NotificationManager.IMPORTANCE_HIGH);
                android.media.AudioAttributes aa = new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
                ch.setSound(android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION), aa);
                ch.enableVibration(true); ch.setVibrationPattern(new long[]{0, 120, 80, 120});
                ch.enableLights(true); ch.setLightColor(ACCENT);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private void beep(boolean ok) {
        try {
            android.media.ToneGenerator tg = new android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 70);
            tg.startTone(ok ? android.media.ToneGenerator.TONE_PROP_ACK : android.media.ToneGenerator.TONE_PROP_NACK, ok ? 180 : 300);
            ui.postDelayed(tg::release, 700);
        } catch (Throwable ignored) { }
    }

    private void systemNotify(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            android.app.Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new android.app.Notification.Builder(this, "vexon_alerts") : new android.app.Notification.Builder(this);
            b.setSmallIcon(R.drawable.ic_bell).setContentTitle("VEXON").setContentText(text).setAutoCancel(true)
             .setColor(ACCENT)
             .setStyle(new android.app.Notification.BigTextStyle().bigText(text));
            if (Build.VERSION.SDK_INT < 26) { b.setDefaults(android.app.Notification.DEFAULT_ALL); b.setPriority(android.app.Notification.PRIORITY_HIGH); }
            if (nm != null) nm.notify((int) (System.currentTimeMillis() % 100000), b.build());
        } catch (Exception ignored) { }
    }
}
