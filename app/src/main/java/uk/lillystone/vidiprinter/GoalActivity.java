package uk.lillystone.vidiprinter;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

/** Full-screen goal splash. Shows over the lock screen and wakes the display. */
public class GoalActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        show(getIntent());
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        show(i);
    }

    private void show(Intent i) {
        WebView w = new WebView(this);
        w.getSettings().setJavaScriptEnabled(true);
        w.setBackgroundColor(0xFF0B0F14);
        w.addJavascriptInterface(new Object() {
            @JavascriptInterface public void close() { h.post(GoalActivity.this::finish); }
            @JavascriptInterface public void open() {
                h.post(() -> {
                    KeyguardManager km = getSystemService(KeyguardManager.class);
                    if (km.isKeyguardLocked()) km.requestDismissKeyguard(GoalActivity.this, null);
                    startActivity(new Intent(GoalActivity.this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    finish();
                });
            }
        }, "Goal");
        String q = "?kind=" + enc(i, "kind") + "&scorer=" + enc(i, "scorer") + "&team=" + enc(i, "team")
                + "&minute=" + enc(i, "minute") + "&line=" + enc(i, "line") + "&league=" + enc(i, "league")
                + "&logo=" + enc(i, "logo") + "&goals=" + enc(i, "goals") + "&fav=" + (i.getBooleanExtra("fav", false) ? "1" : "0");
        w.loadUrl("file:///android_asset/goal.html" + q);
        setContentView(w);
        h.removeCallbacksAndMessages(null);
        h.postDelayed(this::finish, 20_000);
    }

    private static String enc(Intent i, String k) {
        String v = i.getStringExtra(k);
        return Uri.encode(v == null ? "" : v);
    }

    @Override protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
