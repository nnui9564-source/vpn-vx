package com.vexon.vpn;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** The big connect button: glowing orb with a ring that spins while connecting. */
public class OrbView extends View {
    public static final int IDLE = 0, CONNECTING = 1, CONNECTED = 2, ERROR = 3;
    private int state = IDLE;
    private float phase = 0f;
    private ValueAnimator anim;
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG),
            disc = new Paint(Paint.ANTI_ALIAS_FLAG), track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Drawable icon;

    public OrbView(Context c) {
        super(c);
        icon = c.getResources().getDrawable(R.drawable.ic_power).mutate();
        ring.setStyle(Paint.Style.STROKE); ring.setStrokeCap(Paint.Cap.ROUND);
        track.setStyle(Paint.Style.STROKE);
        disc.setStyle(Paint.Style.FILL);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }

    public void setState(int s) { state = s; invalidate(); }

    private int color() {
        switch (state) {
            case CONNECTING: return Color.rgb(255, 196, 48);
            case CONNECTED: return Color.rgb(52, 235, 160);
            case ERROR: return Color.rgb(255, 92, 110);
            default: return Color.rgb(255, 45, 166);
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(2600); anim.setRepeatCount(ValueAnimator.INFINITE); anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(a -> { phase = (float) a.getAnimatedValue(); invalidate(); });
        anim.start();
    }

    @Override protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) * 0.30f;
        int col = color();
        float pulse = (float) (0.5 + 0.5 * Math.sin(phase * 2 * Math.PI));

        // soft glow
        float gr = r * (1.75f + 0.12f * pulse);
        glow.setShader(new RadialGradient(cx, cy, gr, new int[]{(col & 0x00FFFFFF) | ((int) (90 + 50 * pulse) << 24), (col & 0x00FFFFFF)},
                new float[]{0.35f, 1f}, Shader.TileMode.CLAMP));
        cv.drawCircle(cx, cy, gr, glow);

        // outer thin track
        float tr = r * 1.32f;
        track.setStrokeWidth(r * 0.03f); track.setColor((col & 0x00FFFFFF) | (0x40 << 24));
        cv.drawCircle(cx, cy, tr, track);

        // inner disc
        disc.setShader(new RadialGradient(cx, cy - r * 0.3f, r * 1.2f, Color.rgb(58, 14, 62), Color.rgb(12, 5, 18), Shader.TileMode.CLAMP));
        cv.drawCircle(cx, cy, r, disc);

        // ring
        ring.setStrokeWidth(r * 0.09f); ring.setColor(col);
        box.set(cx - r, cy - r, cx + r, cy + r);
        if (state == CONNECTING) {
            ring.setAlpha(255);
            cv.drawArc(box, phase * 720f, 110f, false, ring);
            cv.drawArc(box, phase * 720f + 180f, 60f, false, ring);
        } else {
            ring.setAlpha(state == IDLE ? 190 : 255);
            cv.drawCircle(cx, cy, r, ring);
        }

        // icon
        int is = (int) (r * 0.95f);
        icon.setBounds((int) cx - is / 2, (int) cy - is / 2, (int) cx + is / 2, (int) cy + is / 2);
        icon.setTint(state == IDLE ? Color.rgb(255, 190, 232) : col);
        icon.draw(cv);
    }
}
