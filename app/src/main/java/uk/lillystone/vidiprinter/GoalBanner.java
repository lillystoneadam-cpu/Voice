package uk.lillystone.vidiprinter;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Our own drop-down goal card, drawn on top of whatever app is open.
 * Samsung's "Brief" pop-up style shrinks normal heads-up notifications to a tiny pill,
 * so while the phone is in use we show this instead: score, scorer, minute and every goal.
 */
final class GoalBanner {
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static View current;
    private static final long SHOW_MS = 9_000L;

    static boolean allowed(Context c) { return Settings.canDrawOverlays(c); }

    /** Screen on and unlocked: the full-screen splash won't appear, so the banner is what they'll see. */
    static boolean phoneInUse(Context c) {
        PowerManager pm = c.getSystemService(PowerManager.class);
        KeyguardManager km = c.getSystemService(KeyguardManager.class);
        return pm != null && pm.isInteractive() && (km == null || !km.isKeyguardLocked());
    }

    static void show(Context ctx, Intent open, String kind, String line, String who, String league, String goals, Bitmap badge) {
        final Context c = ctx.getApplicationContext();
        ui.post(() -> {
            try { build(c, open, kind, line, who, league, goals, badge); } catch (Exception ignored) { }
        });
    }

    private static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    private static TextView text(Context c, String s, float sp, int color, Typeface tf, int maxLines) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(tf);
        t.setMaxLines(maxLines);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private static void build(Context c, Intent open, String kind, String line, String who, String league, String goals, Bitmap badge) {
        WindowManager wm = c.getSystemService(WindowManager.class);
        dismissNow(wm);

        int statusBar = 0;
        int res = c.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (res > 0) statusBar = c.getResources().getDimensionPixelSize(res);

        FrameLayout root = new FrameLayout(c);
        root.setPadding(dp(c, 10), statusBar + dp(c, 6), dp(c, 10), dp(c, 6));

        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF20B0F14);
        bg.setCornerRadius(dp(c, 14));
        bg.setStroke(dp(c, 2), 0xFFFFD400);
        card.setBackground(bg);
        card.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        card.setElevation(dp(c, 8));

        if (badge != null) {
            ImageView iv = new ImageView(c);
            iv.setImageBitmap(badge);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(c, 46), dp(c, 46));
            ip.rightMargin = dp(c, 12);
            card.addView(iv, ip);
        }

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        String head = "⚽ " + kind.toUpperCase() + "!" + (league.isEmpty() ? "" : "   " + league.toUpperCase());
        col.addView(text(c, head, 12, 0xFFFFD400, Typeface.create("sans-serif-condensed", Typeface.BOLD), 1));
        col.addView(text(c, line, 21, 0xFFECE7DA, Typeface.create("sans-serif-condensed", Typeface.BOLD), 2));
        col.addView(text(c, who, 15, 0xFFECE7DA, Typeface.create("sans-serif", Typeface.NORMAL), 2));
        if (goals != null && !goals.isEmpty()) {
            TextView g = text(c, goals, 12, 0xFF8A93A0, Typeface.MONOSPACE, 8);
            g.setPadding(0, dp(c, 6), 0, 0);
            col.addView(g);
        }
        card.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(card, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP;
        if (android.os.Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;

        // Tap opens the big GOAL! screen; flick up to dismiss.
        final float[] downY = {0};
        card.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: downY[0] = e.getRawY(); return true;
                case MotionEvent.ACTION_MOVE:
                    root.setTranslationY(Math.min(0, e.getRawY() - downY[0]));
                    return true;
                case MotionEvent.ACTION_UP:
                    float dy = e.getRawY() - downY[0];
                    if (dy < -dp(c, 30)) { slideAway(wm, root); }
                    else if (Math.abs(dy) < dp(c, 10)) {
                        dismissNow(wm);
                        try { c.startActivity(new Intent(open).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) { }
                    } else root.animate().translationY(0).setDuration(150).start();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    root.animate().translationY(0).setDuration(150).start();
                    return true;
            }
            return false;
        });

        wm.addView(root, lp);
        current = root;
        root.setTranslationY(-dp(c, 260));
        root.animate().translationY(0).setDuration(320).start();
        ui.postDelayed(() -> { if (current == root) slideAway(wm, root); }, SHOW_MS);
    }

    private static void slideAway(WindowManager wm, View v) {
        v.animate().translationY(-v.getHeight() - 40).setDuration(220).withEndAction(() -> {
            try { wm.removeView(v); } catch (Exception ignored) { }
            if (current == v) current = null;
        }).start();
    }

    private static void dismissNow(WindowManager wm) {
        if (current != null) {
            try { wm.removeView(current); } catch (Exception ignored) { }
            current = null;
        }
    }
}
