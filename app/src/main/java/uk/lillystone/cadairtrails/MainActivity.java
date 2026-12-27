package uk.lillystone.cadairtrails;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.util.Locale;

/** Shows the built-in map and feeds it positions straight from the phone's own GPS. */
public class MainActivity extends Activity implements LocationListener {
    private static final int ASK = 7;
    private static final String PAGE = "file:///android_asset/index.html";
    private WebView web;
    private LocationManager lm;
    private boolean wanted, running;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        lm = getSystemService(LocationManager.class);
        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(0xDF, 0xE5, 0xE6));
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setTextZoom(100);
        web.addJavascriptInterface(new Bridge(), "Phone");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String s = r.getUrl().getScheme();
                try {
                    if ("tel".equals(s)) startActivity(new Intent(Intent.ACTION_DIAL, r.getUrl()));
                    else if ("https".equals(s)) startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl()));
                } catch (ActivityNotFoundException ignored) { }
                return true;
            }
        });
        setContentView(web);
        web.loadUrl(PAGE);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        web.evaluateJavascript("window.__back?__back():false", r -> { if (!"true".equals(r)) moveTaskToBack(true); });
    }

    private void js(String s) { web.evaluateJavascript(s, null); }
    private boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    private void begin() {
        boolean fine = has(Manifest.permission.ACCESS_FINE_LOCATION);
        if (!fine && !has(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, ASK);
            return;
        }
        if (!fine) { wanted = false; js("window.__locErr&&__locErr(4)"); return; }
        if (!lm.isLocationEnabled()) js("window.__locErr&&__locErr(3)");
        if (running) return;
        try {
            for (String p : new String[]{LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER}) {
                if (!lm.hasProvider(p)) continue;
                Location l = lm.getLastKnownLocation(p);
                if (l != null && System.currentTimeMillis() - l.getTime() < 60000) onLocationChanged(l);
            }
            // GPS alone, so a rough network position never replaces a good one on the hill.
            String use = lm.hasProvider(LocationManager.GPS_PROVIDER) ? LocationManager.GPS_PROVIDER : LocationManager.FUSED_PROVIDER;
            lm.requestLocationUpdates(use, 2000, 0, this);
            running = true;
        } catch (SecurityException | IllegalArgumentException e) { js("window.__locErr&&__locErr(1)"); }
    }

    private void end() { lm.removeUpdates(this); running = false; }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] g) {
        super.onRequestPermissionsResult(code, p, g);
        if (code != ASK || !wanted) return;
        if (has(Manifest.permission.ACCESS_COARSE_LOCATION) || has(Manifest.permission.ACCESS_FINE_LOCATION)) begin();
        else { wanted = false; js("window.__locErr&&__locErr(1)"); }
    }

    @Override public void onLocationChanged(Location l) {
        js(String.format(Locale.ROOT, "window.__fix&&__fix(%.7f,%.7f,%.1f,%s,%s,%d)", l.getLatitude(), l.getLongitude(),
            l.hasAccuracy() ? l.getAccuracy() : 100f,
            l.hasSpeed() ? String.format(Locale.ROOT, "%.2f", l.getSpeed()) : "null",
            l.hasBearing() ? String.format(Locale.ROOT, "%.1f", l.getBearing()) : "null", l.getTime()));
    }
    @Override public void onProviderDisabled(String p) { js("window.__locErr&&__locErr(3)"); }
    @Override public void onProviderEnabled(String p) { }

    @Override protected void onResume() { super.onResume(); web.onResume(); if (wanted) begin(); }
    @Override protected void onPause() { end(); web.onPause(); super.onPause(); }
    @Override protected void onDestroy() { end(); web.destroy(); super.onDestroy(); }

    private class Bridge {
        @JavascriptInterface public void start() { runOnUiThread(() -> { wanted = true; begin(); }); }
        @JavascriptInterface public void stop() { runOnUiThread(() -> { wanted = false; end(); }); }
        @JavascriptInterface public void keepOn(boolean on) {
            runOnUiThread(() -> {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }
        @JavascriptInterface public void copy(String t) {
            runOnUiThread(() -> getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Location", t)));
        }
    }
}
