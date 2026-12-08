package com.vexon.vpn;

import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;

/** Touch feedback used on every tappable element: squeeze + dim + haptic tick, then springy release. */
public final class Fx {
    public static void press(final View v) {
        v.setOnTouchListener((x, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x.animate().cancel();
                    x.animate().scaleX(0.92f).scaleY(0.92f).alpha(0.82f).setDuration(90).start();
                    try { x.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) { }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    x.animate().cancel();
                    x.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260).setInterpolator(new OvershootInterpolator(3.2f)).start();
                    break;
                default: break;
            }
            return false;
        });
    }

    /** A standalone (non-clickable) icon that reacts to touch. */
    public static void pressIcon(View v) { v.setClickable(true); press(v); }

    /** Small "pop" used when a tab becomes selected. */
    public static void pop(View v) {
        v.setScaleX(0.6f); v.setScaleY(0.6f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(new OvershootInterpolator(4f)).start();
    }

    private Fx() {}
}
