package uk.lillystone.cadairtrails;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.os.Build;
import android.os.Bundle;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Shows the built-in map and feeds it positions straight from the phone's own GPS.
 * The only thing fetched from the internet is the forecast for two fixed spots. The phone's position is never sent.
 */
public class MainActivity extends Activity implements LocationListener, SensorEventListener {
    private static final int ASK = 7, ASK_NOTICE = 8;
    /** The screen now open, if any, so the guidance service can pass positions to it. */
    static volatile MainActivity current;
    private static final String PAGE = "file:///android_asset/index.html";
    private WebView web;
    private LocationManager lm;
    private boolean wanted, running, visible, looking, compassPoor;
    private SensorManager sensors;
    private final float[] turn = new float[9];
    private float declination = 0;
    private double sentHead = 999, sentTilt = 999;
    private long sentAt;
    private String pendingPlan;
    private Location held;
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private static final String[][] SPOTS = {
        {"summit", "lat=52.6997&lon=-3.9087&altitude=893"},
        {"valley", "lat=52.7430&lon=-3.8855&altitude=20"}};

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        current = this;
        lm = getSystemService(LocationManager.class);
        overLock(NavService.running);
        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(0xDF, 0xE5, 0xE6));
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setTextZoom(100);
        web.getSettings().setBlockNetworkLoads(true);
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

    private void js(String s) { if (!isDestroyed()) web.evaluateJavascript(s, null); }

    /** Shows the saved forecast at once, then asks MET Norway for a newer one when the old one has expired. */
    private void weather() {
        SharedPreferences sp = getSharedPreferences("weather", MODE_PRIVATE);
        for (String[] spot : SPOTS) {
            String k = spot[0];
            File f = new File(getFilesDir(), k + ".json");
            if (f.exists()) try { show(k, new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8), sp.getLong(k + "At", 0)); }
                catch (IOException ignored) { }
            if (f.exists() && System.currentTimeMillis() < sp.getLong(k + "Expires", 0)) continue;
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL("https://api.met.no/weatherapi/locationforecast/2.0/compact?" + spot[1]).openConnection();
                c.setConnectTimeout(12000);
                c.setReadTimeout(12000);
                c.setRequestProperty("User-Agent", "CadairTrails/1.8 github.com/lillystoneadam-cpu/Voice");
                String since = sp.getString(k + "Modified", null);
                if (f.exists() && since != null) c.setRequestProperty("If-Modified-Since", since);
                int code = c.getResponseCode();
                long now = System.currentTimeMillis();
                if (code != 304) {
                    if (code != 200 && code != 203) throw new IOException("HTTP " + code);
                    String body = read(c.getInputStream());
                    new JSONObject(body).getJSONObject("properties").getJSONArray("timeseries").getJSONObject(0);
                    try (FileOutputStream o = new FileOutputStream(f)) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
                }
                sp.edit().putLong(k + "At", now).putLong(k + "Expires", Math.max(now + 600000, c.getHeaderFieldDate("Expires", 0)))
                    .putString(k + "Modified", c.getHeaderField("Last-Modified") != null ? c.getHeaderField("Last-Modified") : since).commit();
                show(k, new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8), now);
            } catch (Exception e) {
                runOnUiThread(() -> js("window.__wxErr&&__wxErr()"));
            } finally { if (c != null) c.disconnect(); }
        }
    }
    private void show(String k, String body, long at) {
        String s = "window.__wx&&__wx('" + k + "'," + JSONObject.quote(body) + "," + at + ")";
        runOnUiThread(() -> js(s));
    }
    private static String read(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = i.read(b)) > 0; ) { o.write(b, 0, n); if (o.size() > 2000000) throw new IOException("too big"); }
            return o.toString("UTF-8");
        }
    }
    private boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    private void begin() {
        boolean fine = has(Manifest.permission.ACCESS_FINE_LOCATION);
        if (!fine && !has(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, ASK);
            return;
        }
        if (!fine) { wanted = false; js("window.__locErr&&__locErr(4)"); return; }
        if (pendingPlan != null) { String p = pendingPlan; pendingPlan = null; guide(p); }
        if (!lm.isLocationEnabled()) js("window.__locErr&&__locErr(3)");
        if (running || NavService.running) return; // while guiding, positions come from the service
        try {
            for (String p : new String[]{LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER}) {
                if (!lm.hasProvider(p)) continue;
                Location l = lm.getLastKnownLocation(p);
                if (l != null && System.currentTimeMillis() - l.getTime() < 60000) onLocationChanged(l);
            }
            follow(this, lm, this, 1000);
            running = true;
        } catch (SecurityException | IllegalArgumentException e) { js("window.__locErr&&__locErr(1)"); }
    }

    /** Lets the route show on top of the lock screen. The phone itself stays locked. */
    private void overLock(boolean on) { setShowWhenLocked(on && getSharedPreferences("walk", MODE_PRIVATE).getBoolean("lock", true)); }

    private void guide(String plan) {
        wanted = true;
        if (!has(Manifest.permission.ACCESS_FINE_LOCATION)) { pendingPlan = plan; begin(); return; }
        NavService.plan = plan;
        try { startForegroundService(new Intent(this, NavService.class)); NavService.running = true; }
        catch (RuntimeException e) { NavService.plan = null; return; }
        end();
        overLock(true);
        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS))
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, ASK_NOTICE);
    }

    /** Called by the service when guidance ends, for example from the lock screen Stop button. */
    void navStopped() {
        runOnUiThread(() -> { overLock(false); js("window.__navStopped&&__navStopped()"); if (wanted && visible) begin(); });
    }

    /**
     * Asks for the phone's best position. The fused source blends GPS with the motion sensors and nearby Wi-Fi,
     * which is steadier than raw GPS among buildings, trees and cliffs.
     */
    static void follow(Context c, LocationManager lm, LocationListener to, long ms) {
        LocationRequest q = new LocationRequest.Builder(ms).setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).setMinUpdateIntervalMillis(ms).build();
        String use = lm.hasProvider(LocationManager.FUSED_PROVIDER) ? LocationManager.FUSED_PROVIDER : LocationManager.GPS_PROVIDER;
        lm.requestLocationUpdates(use, q, c.getMainExecutor(), to);
    }

    /** Turns the compass on only while the 3D view is showing. */
    private void listen() {
        if (sensors == null) sensors = getSystemService(SensorManager.class);
        sensors.unregisterListener(this);
        Sensor q = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (looking && visible && q != null) sensors.registerListener(this, q, 33000);
    }

    @Override public void onSensorChanged(SensorEvent e) {
        long now = System.currentTimeMillis();
        if (now - sentAt < 40) return;
        SensorManager.getRotationMatrixFromVector(turn, e.values);
        double[] d = Heading.of(turn, getDisplay() == null ? 0 : getDisplay().getRotation(), declination);
        boolean poor = compassPoor || e.values.length > 4 && e.values[4] > .6f;
        double dh = Math.abs(((d[0] - sentHead) % 360 + 540) % 360 - 180);
        if (dh < .4 && Math.abs(d[1] - sentTilt) < .6 && now - sentAt < 900) return;
        sentAt = now; sentHead = d[0]; sentTilt = d[1];
        js(String.format(Locale.ROOT, "window.__ori&&__ori(%.1f,%.1f,%b)", d[0], d[1], poor));
    }
    @Override public void onAccuracyChanged(Sensor x, int a) { compassPoor = a == SensorManager.SENSOR_STATUS_UNRELIABLE || a == SensorManager.SENSOR_STATUS_ACCURACY_LOW; }

    private void end() { lm.removeUpdates(this); running = false; }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] g) {
        super.onRequestPermissionsResult(code, p, g);
        if (code != ASK || !wanted) return;
        if (has(Manifest.permission.ACCESS_COARSE_LOCATION) || has(Manifest.permission.ACCESS_FINE_LOCATION)) begin();
        else { wanted = false; js("window.__locErr&&__locErr(1)"); }
    }

    @Override public void onLocationChanged(Location l) { fix(l); }
    void fix(Location l) {
        declination = new GeomagneticField((float) l.getLatitude(), (float) l.getLongitude(), (float) l.getAltitude(), System.currentTimeMillis()).getDeclination();
        if (!visible) { held = l; return; }
        js(String.format(Locale.ROOT, "window.__fix&&__fix(%.7f,%.7f,%.1f,%s,%s,%d)", l.getLatitude(), l.getLongitude(),
            l.hasAccuracy() ? l.getAccuracy() : 100f,
            l.hasSpeed() ? String.format(Locale.ROOT, "%.2f", l.getSpeed()) : "null",
            l.hasBearing() ? String.format(Locale.ROOT, "%.1f", l.getBearing()) : "null", l.getTime()));
    }
    @Override public void onProviderDisabled(String p) { js("window.__locErr&&__locErr(3)"); }
    @Override public void onProviderEnabled(String p) { }

    @Override protected void onResume() {
        super.onResume(); web.onResume(); visible = true;
        if (held != null) { Location l = held; held = null; if (System.currentTimeMillis() - l.getTime() < 60000) fix(l); }
        if (wanted) begin();
        listen();
    }
    @Override protected void onPause() { visible = false; listen(); end(); web.onPause(); super.onPause(); }
    @Override protected void onDestroy() { if (current == this) current = null; end(); net.shutdownNow(); web.destroy(); super.onDestroy(); }

    private class Bridge {
        @JavascriptInterface public void start() { runOnUiThread(() -> { wanted = true; begin(); }); }
        @JavascriptInterface public void stop() { runOnUiThread(() -> { wanted = false; end(); }); }
        @JavascriptInterface public void nav(String plan) { runOnUiThread(() -> guide(plan)); }
        @JavascriptInterface public void endNav() {
            runOnUiThread(() -> { pendingPlan = null; NavService.plan = null; NavService.running = false; stopService(new Intent(MainActivity.this, NavService.class)); overLock(false); if (wanted && visible) begin(); });
        }
        @JavascriptInterface public boolean navOn() { return NavService.running; }
        @JavascriptInterface public void opts(boolean voice, boolean wake, boolean lock) {
            getSharedPreferences("walk", MODE_PRIVATE).edit().putBoolean("voice", voice).putBoolean("wake", wake).putBoolean("lock", lock).apply();
            runOnUiThread(() -> overLock(NavService.running));
        }
        @JavascriptInterface public void compass(boolean on) { runOnUiThread(() -> { looking = on; listen(); }); }
        /** Map tiles as text, because the 3D view may not read picture files directly. */
        @JavascriptInterface public String asset(String name) {
            if (!name.matches("m/(low|[0-2]/\\d+_\\d+)\\.webp")) return "";
            try (InputStream in = getAssets().open(name)) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] b = new byte[16384];
                for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
                return Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
            } catch (IOException e) { return ""; }
        }
        @JavascriptInterface public void weather() { if (!net.isShutdown()) net.execute(MainActivity.this::weather); }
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
