package uk.lillystone.megatable;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

public class MainActivity extends Activity {
    private WebView w;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @SuppressWarnings("deprecation")
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        w = new WebView(this);
        w.setBackgroundColor(0xFF0A0E1A);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        w.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (u.startsWith("file:")) return false;
                open(u);
                return true;
            }
        });
        w.setWebChromeClient(new android.webkit.WebChromeClient());
        w.addJavascriptInterface(new Bridge(), "App");
        w.loadUrl("file:///android_asset/index.html");
        setContentView(w);
    }

    private void open(String u) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (ActivityNotFoundException ignored) { }
    }

    @Override public void onBackPressed() {
        w.evaluateJavascript("window.goBack && window.goBack()", v -> {
            if (!"true".equals(v)) MainActivity.super.onBackPressed();
        });
    }

    @Override protected void onResume() {
        super.onResume();
        if (w != null) w.evaluateJavascript("window.onResumeApp && window.onResumeApp()", null);
    }

    final class Bridge {
        @JavascriptInterface public void share(String text) {
            ui.post(() -> {
                Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
                try { startActivity(Intent.createChooser(i, "Share")); } catch (Exception ignored) { }
            });
        }
        @JavascriptInterface public void toast(String text) {
            ui.post(() -> Toast.makeText(MainActivity.this, text, Toast.LENGTH_SHORT).show());
        }
        @JavascriptInterface public void openUrl(String url) { ui.post(() -> open(url)); }
    }
}
