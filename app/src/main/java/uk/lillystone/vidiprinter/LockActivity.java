package uk.lillystone.vidiprinter;

import android.app.Activity;
import android.app.KeyguardManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;

/** Live scores shown over the lock screen whenever the phone is woken. */
public class LockActivity extends Activity {
    private WebView w;
    private final Handler h = new Handler(Looper.getMainLooper());

    @SuppressWarnings("deprecation")
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setShowWhenLocked(true);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        w = new WebView(this);
        w.setBackgroundColor(0xFF0B0F14);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        w.addJavascriptInterface(new Object() {
            @JavascriptInterface public String get(String k, String d) { return Prefs.get(LockActivity.this, k, d); }
            @JavascriptInterface public void set(String k, String v) { Prefs.put(LockActivity.this, k, v); }
            @JavascriptInterface public void unlock() {
                h.post(() -> {
                    KeyguardManager km = getSystemService(KeyguardManager.class);
                    if (km.isKeyguardLocked()) km.requestDismissKeyguard(LockActivity.this, null);
                    finish();
                });
            }
            @JavascriptInterface public void close() { h.post(LockActivity.this::finish); }
        }, "App");
        w.loadUrl("file:///android_asset/index.html?lock=1");
        setContentView(w);
    }

    @Override protected void onResume() {
        super.onResume();
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (!km.isKeyguardLocked()) { finish(); return; }
        w.evaluateJavascript("window.onResumeApp && window.onResumeApp()", null);
    }

    @Override public void onBackPressed() { finish(); }

    @Override protected void onDestroy() { w.destroy(); super.onDestroy(); }
}
