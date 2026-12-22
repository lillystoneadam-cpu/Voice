package uk.lillystone.redeye;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.app.NotificationManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Map;

public class MainActivity extends Activity {
    private WebView web; private MediaPlayer player; private boolean pageUp, wantStart, clock;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (SleepService.live == null) SleepService.restoreDnd(this);
        wantStart = b == null && getIntent().getBooleanExtra("lightsOut", false);
        web = new WebView(this); web.setBackgroundColor(0xFF000000);
        web.getSettings().setJavaScriptEnabled(true); web.getSettings().setTextZoom(100);
        web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        web.addJavascriptInterface(new Bridge(), "Phone");
        web.loadUrl("file:///android_asset/index.html"); setContentView(web);
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); if (i.getBooleanExtra("lightsOut", false)) { wantStart = true; if (pageUp) js("autoStart()"); } }
    @Override protected void onResume() { super.onResume(); SleepService.clockUp = clock; if (pageUp) js("refresh()"); }
    @Override protected void onPause() { super.onPause(); SleepService.clockUp = false; if (getSystemService(PowerManager.class).isInteractive()) SleepService.leftClock(); stopPlayer(); }
    @Override protected void onDestroy() { stopPlayer(); web.destroy(); super.onDestroy(); }
    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { js("refresh()"); }
    @Override public void onBackPressed() { web.evaluateJavascript("back()", v -> { if (!"true".equals(v)) moveTaskToBack(true); }); }
    private void js(String s) { runOnUiThread(() -> { if (web != null) web.evaluateJavascript(s, null); }); }
    private void stopPlayer() { if (player != null) { try { player.release(); } catch (Exception ignored) { } player = null; } }

    /** The bedside clock: near-black, lowest brightness, over the lock screen, and only kept on while charging. */
    private void setClock(boolean on) {
        clock = on; SleepService.clockUp = on; setShowWhenLocked(on);
        WindowManager.LayoutParams p = getWindow().getAttributes(); p.screenBrightness = on ? .01f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE; getWindow().setAttributes(p);
        if (on && getSystemService(BatteryManager.class).isCharging()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowInsetsController c = getWindow().getInsetsController(); if (c == null) return;
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); if (on) c.hide(WindowInsets.Type.systemBars()); else c.show(WindowInsets.Type.systemBars());
    }
    private boolean usageOk() { return getSystemService(AppOpsManager.class).unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), getPackageName()) == AppOpsManager.MODE_ALLOWED; }

    /** What was on screen in the hour before lights out. */
    private void screenTime(JSONObject o) throws Exception {
        if (!usageOk()) return;
        long to = System.currentTimeMillis(), from = to - 3600000; UsageEvents ev = getSystemService(UsageStatsManager.class).queryEvents(from - 7200000, to); UsageEvents.Event e = new UsageEvents.Event();
        Map<String, Long> at = new HashMap<>(), sum = new HashMap<>(); long total = 0;
        while (ev.hasNextEvent()) { ev.getNextEvent(e); String p = e.getPackageName(); if (p == null) continue;
            if (e.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED) at.put(p, e.getTimeStamp());
            else if (e.getEventType() == UsageEvents.Event.ACTIVITY_PAUSED && at.containsKey(p)) { long d = e.getTimeStamp() - Math.max(from, at.remove(p)); if (d > 0) sum.merge(p, d, Long::sum); } }
        String top = null; for (Map.Entry<String, Long> x : sum.entrySet()) { if (x.getKey().equals(getPackageName()) || x.getKey().contains("launcher")) continue; total += x.getValue(); if (top == null || x.getValue() > sum.get(top)) top = x.getKey(); }
        o.put("screenMin", Math.min(60, Math.round(total / 60000.0)));
        if (top != null) try { o.put("topApp", getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(top, 0)).toString()); } catch (PackageManager.NameNotFoundException ignored) { }
    }

    private class Bridge {
        @JavascriptInterface public String state() {
            try {
                JSONObject o = new JSONObject(); SleepService s = SleepService.live; BatteryManager bm = getSystemService(BatteryManager.class); pageUp = true;
                if (s != null && s.running) o.put("live", new JSONObject().put("id", String.valueOf(s.began)).put("start", s.began).put("over", Math.max(0, s.engine.level() - s.engine.floor())).put("heard", s.heard).put("mics", s.source));
                else if (s != null) o.put("ending", true);
                o.put("problem", SleepService.problem).put("battery", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)).put("charging", bm.isCharging()).put("sdk", Build.VERSION.SDK_INT);
                AlarmManager.AlarmClockInfo a = getSystemService(AlarmManager.class).getNextAlarmClock(); o.put("alarm", a == null ? 0 : a.getTriggerTime());
                boolean h = Build.VERSION.SDK_INT >= 34;
                o.put("ok", new JSONObject().put("mic", checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                        .put("notif", Build.VERSION.SDK_INT < 33 || checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED)
                        .put("dnd", getSystemService(NotificationManager.class).isNotificationPolicyAccessGranted()).put("battery", getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()))
                        .put("usage", usageOk()).put("health", h && Health.may(MainActivity.this, Health.WRITE)));
                SensorManager sm = getSystemService(SensorManager.class);
                o.put("sensors", new JSONObject().put("light", sm.getDefaultSensor(Sensor.TYPE_LIGHT) != null).put("pressure", sm.getDefaultSensor(Sensor.TYPE_PRESSURE) != null).put("accel", sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null));
                return o.toString();
            } catch (Exception e) { return "{\"ok\":{},\"sensors\":{}}"; }
        }
        @JavascriptInterface public boolean wantsStart() { boolean w = wantStart; wantStart = false; return w; }
        @JavascriptInterface public String start(String ctx) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { ask("mic"); return "mic"; }
            try {
                JSONObject o = new JSONObject(ctx); try { screenTime(o); } catch (Exception ignored) { }
                if (Build.VERSION.SDK_INT >= 34) try { Calendar c = Calendar.getInstance(); long now = c.getTimeInMillis(); if (c.get(Calendar.HOUR_OF_DAY) < 5) c.add(Calendar.DATE, -1); c.set(Calendar.HOUR_OF_DAY, 5); c.set(Calendar.MINUTE, 0); long st = Health.steps(MainActivity.this, c.getTimeInMillis(), now); if (st >= 0) o.put("steps", st); } catch (Throwable ignored) { }
                SleepService.startContext = o.toString(); startForegroundService(new Intent(MainActivity.this, SleepService.class)); return "ok";
            } catch (Exception e) { return "error"; }
        }
        @JavascriptInterface public void stop() { SleepService s = SleepService.live; if (s != null) s.finishNight(); }
        @JavascriptInterface public void touched() { SleepService.touched(); }
        @JavascriptInterface public void clock(boolean on) { runOnUiThread(() -> setClock(on)); }
        @JavascriptInterface public void day(boolean on) { runOnUiThread(() -> { int c = on ? 0xFFAEB8AE : 0xFF000000; getWindow().setStatusBarColor(c); getWindow().setNavigationBarColor(c); WindowInsetsController w = getWindow().getInsetsController(); int f = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS; if (w != null) w.setSystemBarsAppearance(on ? f : 0, f); }); }
        @JavascriptInterface public void buzz() { getSystemService(Vibrator.class).vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)); }

        @JavascriptInterface public String nights() { try { return NightStore.list(MainActivity.this).toString(); } catch (Exception e) { return "[]"; } }
        @JavascriptInterface public String night(String id) { JSONObject n; synchronized (NightStore.LOCK) { n = NightStore.read(MainActivity.this, id); } return n == null ? "null" : n.toString(); }
        @JavascriptInterface public void sum(String id, String json) { NightStore.write(new File(NightStore.dir(MainActivity.this, id), "sum.json"), json); }
        /** Close a night that was cut off, say by the battery dying. */
        @JavascriptInterface public String mend(String id) { try { synchronized (NightStore.LOCK) { JSONObject n = NightStore.read(MainActivity.this, id); if (n.optLong("end") == 0) { n.put("end", n.optLong("last", n.getLong("start"))).put("cut", true); NightStore.save(MainActivity.this, n); } return n.toString(); } } catch (Exception e) { return "null"; } }
        @JavascriptInterface public String label(String id, int e, String who) { try { return NightStore.label(MainActivity.this, id, e, who).toString(); } catch (Exception x) { return "null"; } }
        @JavascriptInterface public void patch(String id, String key, String json) { if (!key.equals("feel") && !key.equals("tags")) return; try { synchronized (NightStore.LOCK) { JSONObject n = NightStore.read(MainActivity.this, id); if (key.equals("feel")) n.put("feel", Integer.parseInt(json)); else n.getJSONObject("ctx").put("tags", new JSONArray(json)); NightStore.save(MainActivity.this, n); } } catch (Exception ignored) { } }
        @JavascriptInterface public void keep(String id, int e, boolean on) { try { synchronized (NightStore.LOCK) { JSONObject n = NightStore.read(MainActivity.this, id); JSONArray a = n.getJSONArray("e"); for (int i = 0; i < a.length(); i++) if (a.getJSONObject(i).getInt("id") == e) a.getJSONObject(i).put("keep", on); NightStore.save(MainActivity.this, n); } } catch (Exception ignored) { } }
        @JavascriptInterface public void dropClip(String id, int e) { try { synchronized (NightStore.LOCK) { JSONObject n = NightStore.read(MainActivity.this, id); JSONArray a = n.getJSONArray("e"); for (int i = 0; i < a.length(); i++) if (a.getJSONObject(i).getInt("id") == e) a.getJSONObject(i).put("clip", false); NightStore.clip(MainActivity.this, id, e).delete(); NightStore.save(MainActivity.this, n); } } catch (Exception ignored) { } }
        @JavascriptInterface public void drop(String id) { synchronized (NightStore.LOCK) { NightStore.delete(NightStore.dir(MainActivity.this, id)); } }
        @JavascriptInterface public void forget() { new File(getFilesDir(), "taught.json").delete(); }
        @JavascriptInterface public int lessons() { return NightStore.lessons(MainActivity.this).length(); }

        @JavascriptInterface public String wave(String id, int e) { return NightStore.wave(NightStore.clip(MainActivity.this, id, e), 56).toString(); }
        @JavascriptInterface public void play(String id, int e) { runOnUiThread(() -> { stopPlayer(); try { player = new MediaPlayer(); player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()); player.setDataSource(NightStore.clip(MainActivity.this, id, e).getPath()); player.setOnCompletionListener(m -> js("played()")); player.prepare(); player.start(); } catch (Exception x) { js("played()"); } }); }
        @JavascriptInterface public void hush() { runOnUiThread(() -> stopPlayer()); }
        @JavascriptInterface public boolean export(String id, int e, String name) {
            try { ContentValues v = new ContentValues(); v.put(MediaStore.MediaColumns.DISPLAY_NAME, name.replaceAll("[^A-Za-z0-9 _.-]", "") + ".wav"); v.put(MediaStore.MediaColumns.MIME_TYPE, "audio/x-wav"); v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Music/Red Eye");
                Uri u = getContentResolver().insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v); if (u == null) return false;
                try (OutputStream o = getContentResolver().openOutputStream(u); FileInputStream in = new FileInputStream(NightStore.clip(MainActivity.this, id, e))) { byte[] b = new byte[16384]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n); } return true;
            } catch (Exception x) { return false; }
        }
        @JavascriptInterface public String prefs() { return SleepService.prefs(MainActivity.this).toString(); }
        @JavascriptInterface public void setPrefs(String j) { getSharedPreferences("redeye", 0).edit().putString("prefs", j).apply(); }
        @JavascriptInterface public boolean health(String id, String a, String b) { try { return Build.VERSION.SDK_INT >= 34 && Health.writeSleep(MainActivity.this, id, Long.parseLong(a), Long.parseLong(b)); } catch (Throwable t) { return false; } }

        @JavascriptInterface public void ask(String what) {
            runOnUiThread(() -> { Uri me = Uri.parse("package:" + getPackageName()); try { switch (what) {
                case "mic": if (getSharedPreferences("redeye", 0).getBoolean("askedMic", false) && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me)); else { getSharedPreferences("redeye", 0).edit().putBoolean("askedMic", true).apply(); requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1); } break;
                case "notif": requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2); break;
                case "dnd": startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)); break;
                case "battery": startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, me)); break;
                case "usage": startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); break;
                case "health": if (Build.VERSION.SDK_INT >= 34) requestPermissions(new String[]{Health.WRITE, Health.STEPS}, 3); break;
                case "alarm": startActivity(new Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)); break;
            } } catch (Exception e) { js("toast('That settings page isn\\'t available on this phone.')"); } });
        }
    }
}
