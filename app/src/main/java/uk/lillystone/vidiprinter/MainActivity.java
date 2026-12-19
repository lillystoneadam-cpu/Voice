package uk.lillystone.vidiprinter;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;

public class MainActivity extends Activity {
    private WebView w;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String pickFor = "";

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != 42 || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) { }
        String name = u.getLastPathSegment();
        try (android.database.Cursor c = getContentResolver().query(u, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (Exception ignored) { }
        Prefs.put(this, "sound_" + pickFor, u.toString());
        Prefs.put(this, "soundname_" + pickFor, name == null ? "Your sound" : name);
        w.evaluateJavascript("window.onSoundPicked && window.onSoundPicked()", null);
    }

    @SuppressWarnings("deprecation")
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        GoalService.channels(this);
        w = new WebView(this);
        w.setBackgroundColor(0xFF0B0F14);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        w.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (u.startsWith("file:")) return false;
                openExternal(u);
                return true;
            }
        });
        w.addJavascriptInterface(new Bridge(), "App");
        w.loadUrl("file:///android_asset/index.html");
        setContentView(w);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        if ("1".equals(Prefs.get(this, "alertsOn", "0"))) GoalService.start(this);
    }

    private void openExternal(String u) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException ignored) { }
    }

    @Override public void onBackPressed() {
        w.evaluateJavascript("window.goBack && window.goBack()", v -> {
            if (!"true".equals(v)) MainActivity.super.onBackPressed();
        });
    }

    @Override protected void onResume() {
        super.onResume();
        w.evaluateJavascript("window.onResumeApp && window.onResumeApp()", null);
    }

    class Bridge {
        @JavascriptInterface public String get(String k, String d) { return Prefs.get(MainActivity.this, k, d); }
        @JavascriptInterface public void set(String k, String v) { Prefs.put(MainActivity.this, k, v); }

        @JavascriptInterface public void alerts(boolean on) {
            Prefs.put(MainActivity.this, "alertsOn", on ? "1" : "0");
            ui.post(() -> { if (on) GoalService.start(MainActivity.this); else GoalService.stop(MainActivity.this); });
        }
        @JavascriptInterface public void restartWatcher() {
            if ("1".equals(Prefs.get(MainActivity.this, "alertsOn", "0"))) ui.post(() -> GoalService.start(MainActivity.this));
        }
        @JavascriptInterface public void testGoal() { GoalService.test(MainActivity.this, ""); }
        @JavascriptInterface public void testTeam(String id) { GoalService.test(MainActivity.this, id); }
        @JavascriptInterface public void pickSound(String id) {
            pickFor = id;
            ui.post(() -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*");
                startActivityForResult(i, 42);
            });
        }
        @JavascriptInterface public void setSound(String id, String v) { Prefs.put(MainActivity.this, "sound_" + id, v); }
        @JavascriptInterface public void preview(String id) { ui.post(() -> Sound.preview(MainActivity.this, Sound.forTeam(MainActivity.this, id, true))); }
        @JavascriptInterface public void stopSound() { Sound.stop(); }
        @JavascriptInterface public void lockScores(boolean on) {
            Prefs.put(MainActivity.this, "lockScores", on ? "1" : "0");
            if (on) { Prefs.put(MainActivity.this, "alertsOn", "1"); ui.post(() -> GoalService.start(MainActivity.this)); }
        }
        @JavascriptInterface public void previewLock() {
            ui.post(() -> startActivity(new Intent(MainActivity.this, LockActivity.class)));
        }

        @JavascriptInterface public boolean canFullScreen() {
            if (Build.VERSION.SDK_INT < 34) return true;
            return getSystemService(NotificationManager.class).canUseFullScreenIntent();
        }
        @JavascriptInterface public void fixFullScreen() {
            ui.post(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= 34) {
                        startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + getPackageName())));
                        return;
                    }
                } catch (Exception ignored) { }
                notifSettings();
            });
        }
        @JavascriptInterface public boolean canOverlay() { return Settings.canDrawOverlays(MainActivity.this); }
        @JavascriptInterface public void fixOverlay() {
            ui.post(() -> {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                } catch (Exception e) { notifSettings(); }
            });
        }
        @JavascriptInterface public boolean batteryOk() {
            return getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
        }
        @SuppressWarnings("BatteryLife")
        @JavascriptInterface public void fixBattery() {
            ui.post(() -> {
                try {
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                }
            });
        }
        @JavascriptInterface public void notifSettings() {
            ui.post(() -> startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
        }

        @JavascriptInterface public void scanStreams() {
            new Thread(() -> {
                int n = YouTubeScanner.scan(MainActivity.this);
                ui.post(() -> w.evaluateJavascript("window.onStreams && window.onStreams(" + n + ")", null));
            }).start();
        }
        @JavascriptInterface public void play(String id) {
            ui.post(() -> startActivity(new Intent(MainActivity.this, PlayerActivity.class).putExtra("id", id)));
        }
        @JavascriptInterface public void open(String url) { ui.post(() -> openExternal(url)); }
    }
}
