package com.vexon.vpn;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Shown only on the very first launch: pick a language, see a welcome line in it, tap Continue.
 * After that it is skipped forever (flag in ProfileStore) and the app opens straight to MainActivity.
 * NOTE: this screen only sets the welcome language; the rest of the app's interface stays Arabic for now.
 */
public class SplashActivity extends Activity {
    private static final int BG = Color.rgb(6, 3, 12), CARD = Color.rgb(18, 10, 28),
            ACCENT = Color.rgb(255, 45, 166), VIOLET = Color.rgb(176, 76, 255),
            TEXT = Color.rgb(248, 238, 252), MUTED = Color.rgb(166, 140, 182);

    private String lang = null;
    private LinearLayout welcomeBox;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!ProfileStore.get(this, "lang_chosen").isEmpty()) { goMain(); return; }

        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        FrameLayout root = new FrameLayout(this);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(26, 6, 36), BG, Color.rgb(10, 3, 16)}));

        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(28);
        col.setPadding(pad, dp(70), pad, dp(40));

        ImageView lg = new ImageView(this);
        lg.setImageResource(R.drawable.vexon_logo);
        col.addView(lg, size(dp(96), dp(96)));

        TextView title = new TextView(this);
        title.setText("VEXON");
        title.setTextSize(30); title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(TEXT); title.setLetterSpacing(0.2f);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2); tp.topMargin = dp(14);
        col.addView(title, tp);
        title.post(() -> title.getPaint().setShader(new LinearGradient(0, 0, title.getWidth(), 0, ACCENT, VIOLET, Shader.TileMode.CLAMP)));

        TextView pick = txt("اختر لغتك — Choose your language — Выберите язык", 13, MUTED, false);
        pick.setGravity(Gravity.CENTER);
        add(col, pick, dp(10), dp(30));

        LinearLayout langs = new LinearLayout(this);
        langs.setOrientation(LinearLayout.VERTICAL);
        langs.addView(langButton("🇩🇿  العربية", "ar"), full(dp(10)));
        langs.addView(langButton("🇬🇧  English", "en"), full(dp(10)));
        langs.addView(langButton("🇷🇺  Русский", "ru"), full(dp(10)));
        col.addView(langs, new LinearLayout.LayoutParams(-1, -2));

        welcomeBox = new LinearLayout(this);
        welcomeBox.setOrientation(LinearLayout.VERTICAL);
        welcomeBox.setGravity(Gravity.CENTER_HORIZONTAL);
        welcomeBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(-1, -2); wp.topMargin = dp(34);
        col.addView(welcomeBox, wp);

        scroll.addView(col, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
    }

    private LinearLayout.LayoutParams full(int topMargin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = topMargin;
        return p;
    }

    private FrameLayout.LayoutParams size(int w, int h) { return new FrameLayout.LayoutParams(w, h); }

    private void add(LinearLayout parent, View v, int topMargin, int bottomMargin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.topMargin = topMargin; p.bottomMargin = bottomMargin;
        parent.addView(v, p);
    }

    private TextView txt(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        return t;
    }

    private View langButton(String label, String code) {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), dp(16), dp(18), dp(16));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(CARD);
        bg.setStroke(dp(1), (ACCENT & 0x00FFFFFF) | (0x55 << 24));
        b.setBackground(bg);
        TextView t = txt(label, 16, TEXT, true);
        b.addView(t);
        Fx.press(b);
        b.setOnClickListener(v -> selectLang(code));
        return b;
    }

    private void selectLang(String code) {
        lang = code;
        welcomeBox.removeAllViews();
        String welcome; String contTxt; float welcomeSize;
        switch (code) {
            case "ar": welcome = "مـࢪحـبـا بيـڪ"; contTxt = "متابعة"; welcomeSize = 30; break;
            case "ru": welcome = "Добро пожаловать"; contTxt = "Продолжить"; welcomeSize = 24; break;
            default:   welcome = "Welcome"; contTxt = "Continue"; welcomeSize = 26; break;
        }
        TextView w = txt(welcome, (int) welcomeSize, TEXT, true);
        w.setGravity(Gravity.CENTER);
        w.post(() -> w.getPaint().setShader(new LinearGradient(0, 0, w.getWidth(), 0, ACCENT, VIOLET, Shader.TileMode.CLAMP)));
        welcomeBox.addView(w);

        LinearLayout cont = new LinearLayout(this);
        cont.setOrientation(LinearLayout.VERTICAL);
        cont.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2); cp.topMargin = dp(26);
        welcomeBox.addView(cont, cp);
        TextView ct = txt(contTxt, 14, MUTED, true);
        cont.addView(ct);
        ImageView arrow = new ImageView(this);
        arrow.setImageResource(R.drawable.ic_arrow_down);
        arrow.setColorFilter(ACCENT);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(30), dp(30)); ap.topMargin = dp(6);
        cont.addView(arrow, ap);
        Fx.press(cont);
        cont.setOnClickListener(v -> {
            ProfileStore.put(this, "lang_chosen", lang);
            goMain();
        });

        welcomeBox.setAlpha(0f);
        welcomeBox.setVisibility(View.VISIBLE);
        welcomeBox.animate().alpha(1f).setDuration(350).start();
    }

    private void goMain() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
}
