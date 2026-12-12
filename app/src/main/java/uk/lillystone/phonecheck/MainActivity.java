package uk.lillystone.phonecheck;

import android.Manifest;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.TrafficStats;
import android.net.VpnService;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.app.Activity;
import android.app.usage.NetworkStats;
import android.app.usage.NetworkStatsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.database.Cursor;
import android.provider.CallLog;
import android.app.AppOpsManager;
import android.app.KeyguardManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.security.KeyStore;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    private WebView web;
    private final Set<String> camBusy = Collections.synchronizedSet(new HashSet<>());
    private CameraManager camMgr;
    private long suspectsAt = 0;
    private String suspectsCache = "[]";
    private final CameraManager.AvailabilityCallback camCb = new CameraManager.AvailabilityCallback() {
        @Override public void onCameraUnavailable(String id) { camBusy.add(id); }
        @Override public void onCameraAvailable(String id) { camBusy.remove(id); }
    };

    // Permission -> [plain-English label, points]
    private static final Map<String, Object[]> RISKY = new HashMap<>();
    static {
        RISKY.put("android.permission.READ_SMS", new Object[]{"Reads your texts", 2});
        RISKY.put("android.permission.RECEIVE_SMS", new Object[]{"Sees incoming texts", 2});
        RISKY.put("android.permission.SEND_SMS", new Object[]{"Can send texts", 2});
        RISKY.put("android.permission.CALL_PHONE", new Object[]{"Can make phone calls", 2});
        RISKY.put("android.permission.READ_CALL_LOG", new Object[]{"Reads call history", 2});
        RISKY.put("android.permission.PROCESS_OUTGOING_CALLS", new Object[]{"Sees outgoing calls", 2});
        RISKY.put("android.permission.RECORD_AUDIO", new Object[]{"Microphone", 1});
        RISKY.put("android.permission.CAMERA", new Object[]{"Camera", 1});
        RISKY.put("android.permission.ACCESS_BACKGROUND_LOCATION", new Object[]{"Location all the time", 2});
        RISKY.put("android.permission.ACCESS_FINE_LOCATION", new Object[]{"Precise location", 1});
        RISKY.put("android.permission.READ_CONTACTS", new Object[]{"Reads contacts", 1});
        RISKY.put("android.permission.READ_MEDIA_IMAGES", new Object[]{"Reads photos", 1});
        RISKY.put("android.permission.READ_EXTERNAL_STORAGE", new Object[]{"Reads files", 1});
    }
    private static final Set<String> STORES = new HashSet<>();
    static {
        STORES.add("com.android.vending");
        STORES.add("com.sec.android.app.samsungapps");
        STORES.add("com.google.android.packageinstaller.preinstalled");
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient());
        web.addJavascriptInterface(new Bridge(), "Phone");
        web.loadUrl("file:///android_asset/index.html");
        try {
            camMgr = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            camMgr.registerAvailabilityCallback(camCb, new Handler(Looper.getMainLooper()));
        } catch (Exception ignored) { }
        setContentView(web);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.evaluateJavascript("window.onBack&&onBack()", null);
    }

    private static Set<String> splitComponents(String s) {
        Set<String> out = new HashSet<>();
        if (s == null) return out;
        for (String part : s.split(":")) {
            if (part.isEmpty()) continue;
            int slash = part.indexOf('/');
            out.add(slash > 0 ? part.substring(0, slash) : part);
        }
        return out;
    }

    private boolean opAllowed(AppOpsManager ops, String op, int uid, String pkg) {
        try {
            int m;
            if (Build.VERSION.SDK_INT >= 29) m = ops.unsafeCheckOpNoThrow(op, uid, pkg);
            else m = ops.checkOpNoThrow(op, uid, pkg);
            return m == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    private String installer(PackageManager pm, String pkg) {
        try {
            if (Build.VERSION.SDK_INT >= 30) return pm.getInstallSourceInfo(pkg).getInstallingPackageName();
            return pm.getInstallerPackageName(pkg);
        } catch (Exception e) {
            return null;
        }
    }

    private JSONObject check(String id, String title, String status, String detail, String action) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", id); o.put("title", title); o.put("status", status);
        o.put("detail", detail); o.put("action", action == null ? "" : action);
        return o;
    }

    private JSONArray deviceChecks(PackageManager pm) {
        JSONArray a = new JSONArray();
        ContentResolver cr = getContentResolver();
        try {
            String patch = Build.VERSION.SECURITY_PATCH;
            int months = 99;
            try {
                String[] p = patch.split("-");
                java.util.Calendar now = java.util.Calendar.getInstance();
                months = (now.get(java.util.Calendar.YEAR) - Integer.parseInt(p[0])) * 12
                        + (now.get(java.util.Calendar.MONTH) + 1 - Integer.parseInt(p[1]));
            } catch (Exception ignored) { }
            a.put(check("patch", "Security updates",
                    months <= 3 ? "ok" : months <= 6 ? "warn" : "bad",
                    "Last security patch: " + patch + (months <= 3 ? "." : ". Check Settings > Software update."),
                    "update"));

            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            boolean secure = km != null && km.isDeviceSecure();
            a.put(check("lock", "Screen lock", secure ? "ok" : "bad",
                    secure ? "A PIN, pattern, password or fingerprint is set." : "No screen lock. Anyone holding your phone can install spyware.",
                    "lock"));

            boolean dev = Settings.Global.getInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1;
            boolean adb = Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1;
            a.put(check("adb", "USB debugging", adb ? "bad" : dev ? "warn" : "ok",
                    adb ? "USB debugging is ON. A computer could install or control apps. Turn it off unless you use it."
                        : dev ? "Developer options are on, but USB debugging is off." : "Off.",
                    "dev"));

            boolean root = false;
            String[] su = {"/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/data/local/xbin/su", "/data/local/bin/su", "/system/sd/xbin/su"};
            for (String p : su) if (new File(p).exists()) root = true;
            if (Build.TAGS != null && Build.TAGS.contains("test-keys")) root = true;
            try { pm.getPackageInfo("com.topjohnwu.magisk", 0); root = true; } catch (Exception ignored) { }
            a.put(check("root", "Rooted phone", root ? "bad" : "ok",
                    root ? "Signs of root were found. Root lets apps bypass Android's protections." : "No signs of root.",
                    ""));

            int userCerts = 0;
            try {
                KeyStore ks = KeyStore.getInstance("AndroidCAStore");
                ks.load(null, null);
                Enumeration<String> al = ks.aliases();
                while (al.hasMoreElements()) if (al.nextElement().startsWith("user:")) userCerts++;
            } catch (Exception ignored) { }
            a.put(check("certs", "Installed certificates", userCerts > 0 ? "warn" : "ok",
                    userCerts > 0 ? userCerts + " user-installed certificate(s). These can let someone read your internet traffic. Remove any you don't recognise (Settings > Security > Other security settings > User certificates)."
                                  : "None added by a user.",
                    "security"));

            boolean vpn = false;
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                for (Network n : cm.getAllNetworks()) {
                    NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                    if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) vpn = true;
                }
            }
            String proxy = System.getProperty("http.proxyHost");
            boolean hasProxy = proxy != null && !proxy.isEmpty();
            a.put(check("vpn", "VPN or proxy", (vpn || hasProxy) ? "warn" : "ok",
                    vpn ? "A VPN is active. Fine if it's yours; if not, your traffic may be going through someone else."
                        : hasProxy ? "A proxy is set (" + proxy + "). Your traffic may be going through someone else."
                        : "None active.",
                    "vpn"));
        } catch (Exception e) {
            try { a.put(check("err", "Device checks", "warn", "Some checks failed: " + e.getMessage(), "")); } catch (Exception ignored) { }
        }
        return a;
    }

    @Override
    protected void onDestroy() {
        try { if (camMgr != null) camMgr.unregisterAvailabilityCallback(camCb); } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == 9 && result == RESULT_OK) startFirewall();
        if (web != null) web.post(() -> web.evaluateJavascript("window.onFw&&onFw()", null));
    }

    private void startFirewall() {
        try { startService(new Intent(this, FirewallService.class).setAction("start")); } catch (Exception ignored) { }
    }

    private String label(PackageManager pm, int uid) {
        if (uid < 0) return "Unknown app";
        String[] pk = pm.getPackagesForUid(uid);
        if (pk == null || pk.length == 0) return "App " + uid;
        try { return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pk[0], 0))); }
        catch (Exception e) { return pk[0]; }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (web != null) web.post(() -> web.evaluateJavascript("window.onPerm&&onPerm()", null));
    }

    private boolean hasUsage() {
        try {
            AppOpsManager ops = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
            return opAllowed(ops, AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), getPackageName());
        } catch (Exception e) { return false; }
    }

    /** uid -> {sent, received, sentInBackground, receivedInBackground, sentOnMobile} over the last 7 days. */
    private Map<Integer, long[]> traffic() {
        Map<Integer, long[]> m = new HashMap<>();
        if (!hasUsage()) return m;
        NetworkStatsManager nsm = (NetworkStatsManager) getSystemService(Context.NETWORK_STATS_SERVICE);
        long end = System.currentTimeMillis(), start = end - 7L * 24 * 3600 * 1000;
        int[] types = {ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE};
        for (int type : types) {
            NetworkStats ns = null;
            try {
                ns = nsm.querySummary(type, null, start, end);
                NetworkStats.Bucket b = new NetworkStats.Bucket();
                while (ns.hasNextBucket()) {
                    ns.getNextBucket(b);
                    long[] v = m.get(b.getUid());
                    if (v == null) { v = new long[5]; m.put(b.getUid(), v); }
                    v[0] += b.getTxBytes(); v[1] += b.getRxBytes();
                    if (b.getState() != NetworkStats.Bucket.STATE_FOREGROUND) { v[2] += b.getTxBytes(); v[3] += b.getRxBytes(); }
                    if (type == ConnectivityManager.TYPE_MOBILE) v[4] += b.getTxBytes();
                }
            } catch (Exception ignored) {
            } finally {
                if (ns != null) ns.close();
            }
        }
        return m;
    }

    private Map<String, Long> lastUsed() {
        Map<String, Long> m = new HashMap<>();
        if (!hasUsage()) return m;
        try {
            UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            long end = System.currentTimeMillis(), start = end - 30L * 24 * 3600 * 1000;
            Map<String, UsageStats> all = usm.queryAndAggregateUsageStats(start, end);
            for (Map.Entry<String, UsageStats> e : all.entrySet())
                if (e.getValue().getTotalTimeInForeground() > 0) m.put(e.getKey(), e.getValue().getLastTimeUsed());
        } catch (Exception ignored) { }
        return m;
    }

    private static String mb(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) return String.format(java.util.Locale.UK, "%.1f GB", bytes / 1073741824.0);
        return String.format(java.util.Locale.UK, "%.0f MB", bytes / 1048576.0);
    }

    private class Bridge {
        @JavascriptInterface
        public String scan() {
            JSONObject root = new JSONObject();
            try {
                PackageManager pm = getPackageManager();
                ContentResolver cr = getContentResolver();
                AppOpsManager ops = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
                Set<String> access = splitComponents(Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES));
                Set<String> notif = splitComponents(Settings.Secure.getString(cr, "enabled_notification_listeners"));
                Set<String> admins = new HashSet<>();
                DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
                List<ComponentName> act = dpm == null ? null : dpm.getActiveAdmins();
                if (act != null) for (ComponentName c : act) admins.add(c.getPackageName());

                Map<Integer, long[]> net = traffic();
                Map<String, Long> used = lastUsed();
                boolean usage = hasUsage();
                long now = System.currentTimeMillis(), week = 7L * 24 * 3600 * 1000;
                List<PackageInfo> pkgs = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS);
                if (pkgs == null) pkgs = Collections.emptyList();
                JSONArray apps = new JSONArray();
                for (PackageInfo pi : pkgs) {
                    ApplicationInfo ai = pi.applicationInfo;
                    if (ai == null || pi.packageName.equals(getPackageName())) continue;
                    boolean system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                    boolean updatedSystem = (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                    String inst = installer(pm, pi.packageName);
                    boolean fromStore = inst != null && STORES.contains(inst);
                    boolean launcher = pm.getLaunchIntentForPackage(pi.packageName) != null;
                    int score = 0;
                    JSONArray why = new JSONArray();
                    JSONArray perms = new JSONArray();

                    if (!system && !fromStore) { score += 2; why.put("Not from Play Store or Galaxy Store" + (inst == null ? "" : " (" + inst + ")")); }
                    if (!system && !launcher) { score += 2; why.put("No app icon (hidden)"); }
                    if (access.contains(pi.packageName)) { score += 3; why.put("Accessibility access: can read your screen and tap for you"); }
                    if (admins.contains(pi.packageName)) { score += 3; why.put("Device admin: harder to uninstall, can lock or wipe"); }
                    if (notif.contains(pi.packageName)) { score += 2; why.put("Reads all your notifications and messages"); }
                    if (opAllowed(ops, AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, ai.uid, pi.packageName)) { score += 1; perms.put("Draws over other apps"); }
                    if (opAllowed(ops, AppOpsManager.OPSTR_GET_USAGE_STATS, ai.uid, pi.packageName)) { score += 1; perms.put("Sees which apps you use"); }
                    if (opAllowed(ops, "android:request_install_packages", ai.uid, pi.packageName)) { score += 1; perms.put("Can install other apps"); }

                    if (pi.requestedPermissions != null && pi.requestedPermissionsFlags != null) {
                        for (int i = 0; i < pi.requestedPermissions.length; i++) {
                            boolean granted = (pi.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0;
                            Object[] r = RISKY.get(pi.requestedPermissions[i]);
                            if (granted && r != null) { score += (Integer) r[1]; perms.put(r[0]); }
                        }
                    }
                    long[] t = net.get(ai.uid);
                    Long lu = used.get(pi.packageName);
                    boolean openedThisWeek = lu != null && now - lu < week;
                    if (usage && t != null) {
                        long bgUp = t[2];
                        if (!system && !openedThisWeek && bgUp > 20L * 1048576) { score += 3; why.put("Sent " + mb(bgUp) + " in the background this week without you opening it"); }
                        else if (!system && bgUp > 300L * 1048576) { score += 1; why.put("Sent " + mb(bgUp) + " in the background this week"); }
                    }
                    if (usage && !system && lu == null && !launcher && pi.firstInstallTime < now - week) { score += 1; why.put("Never opened by you in 30 days"); }
                    if (system && !updatedSystem) score = Math.max(0, score - 4);

                    JSONObject o = new JSONObject();
                    o.put("pkg", pi.packageName);
                    o.put("name", String.valueOf(pm.getApplicationLabel(ai)));
                    o.put("system", system);
                    o.put("installer", inst == null ? "" : inst);
                    o.put("installed", pi.firstInstallTime);
                    o.put("score", score);
                    o.put("why", why);
                    o.put("perms", perms);
                    o.put("up", t == null ? 0 : t[0]);
                    o.put("down", t == null ? 0 : t[1]);
                    o.put("bgUp", t == null ? 0 : t[2]);
                    o.put("mobUp", t == null ? 0 : t[4]);
                    o.put("lastUsed", lu == null ? 0 : lu);
                    apps.put(o);
                }
                root.put("apps", apps);
                root.put("usage", usage);
                root.put("device", deviceChecks(pm));
                root.put("model", Build.MANUFACTURER + " " + Build.MODEL);
                root.put("android", Build.VERSION.RELEASE);
            } catch (Exception e) {
                try { root.put("error", String.valueOf(e)); } catch (Exception ignored) { }
            }
            return root.toString();
        }

        @JavascriptInterface
        public String live() {
            JSONObject o = new JSONObject();
            try {
                boolean cam = !camBusy.isEmpty();
                boolean mic = false;
                try {
                    AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                    mic = am.getActiveRecordingConfigurations() != null && !am.getActiveRecordingConfigurations().isEmpty();
                } catch (Exception ignored) { }
                PowerManager pw = (PowerManager) getSystemService(Context.POWER_SERVICE);
                o.put("cam", cam);
                o.put("mic", mic);
                o.put("t", System.currentTimeMillis());
                o.put("tx", TrafficStats.getTotalTxBytes());
                o.put("rx", TrafficStats.getTotalRxBytes());
                o.put("mtx", TrafficStats.getMobileTxBytes());
                o.put("screen", pw != null && pw.isInteractive());
                if ((cam || mic) && System.currentTimeMillis() - suspectsAt > 3000) {
                    JSONObject s = new JSONObject();
                    s.put("cam", cam ? Suspects.find(MainActivity.this, Manifest.permission.CAMERA) : new JSONArray());
                    s.put("mic", mic ? Suspects.find(MainActivity.this, Manifest.permission.RECORD_AUDIO) : new JSONArray());
                    suspectsCache = s.toString();
                    suspectsAt = System.currentTimeMillis();
                }
                o.put("who", new JSONObject((cam || mic) ? suspectsCache : "{}"));
                o.put("fw", FirewallService.running);
                o.put("fwWanted", FirewallService.prefs(MainActivity.this).getBoolean("on", false));
                o.put("blocked", new JSONArray(FirewallService.blocked(MainActivity.this)));
                PackageManager pm = getPackageManager();
                JSONArray at = new JSONArray();
                int total = 0;
                for (Map.Entry<Integer, Integer> e : new HashMap<Integer, Integer>(FirewallService.attempts).entrySet()) {
                    JSONObject x = new JSONObject();
                    x.put("name", label(pm, e.getKey()));
                    x.put("n", e.getValue());
                    total += e.getValue();
                    at.put(x);
                }
                o.put("attempts", at);
                o.put("attemptTotal", total);
                o.put("lastAttempt", FirewallService.lastAttempt);
            } catch (Exception e) {
                try { o.put("error", String.valueOf(e)); } catch (Exception ignored) { }
            }
            return o.toString();
        }

        @JavascriptInterface
        public void fwStart() {
            runOnUiThread(() -> {
                Intent prep = VpnService.prepare(MainActivity.this);
                if (prep != null) {
                    try { startActivityForResult(prep, 9); } catch (Exception ignored) { }
                } else startFirewall();
            });
        }

        @JavascriptInterface
        public void fwStop() {
            try { startService(new Intent(MainActivity.this, FirewallService.class).setAction("stop")); } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public boolean fwToggle(String pkg) {
            Set<String> s = FirewallService.blocked(MainActivity.this);
            boolean now;
            if (s.contains(pkg)) { s.remove(pkg); now = false; } else { s.add(pkg); now = true; }
            FirewallService.setBlocked(MainActivity.this, s);
            if (FirewallService.prefs(MainActivity.this).getBoolean("on", false)) startFirewall();
            return now;
        }

        @JavascriptInterface
        public void fwBlockMany(String json) {
            try {
                JSONArray a = new JSONArray(json);
                Set<String> s = FirewallService.blocked(MainActivity.this);
                for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
                FirewallService.setBlocked(MainActivity.this, s);
            } catch (Exception ignored) { }
            fwStart();
        }

        @JavascriptInterface
        public void fwClearCounts() { FirewallService.attempts.clear(); }

        @JavascriptInterface
        public boolean hasUsage() { return MainActivity.this.hasUsage(); }

        @JavascriptInterface
        public void openUsage() {
            try {
                Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:" + getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception e) {
                go(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
            }
        }

        private String perm(String name) {
            if ("calls".equals(name)) return Manifest.permission.READ_CALL_LOG;
            if ("notif".equals(name)) return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.POST_NOTIFICATIONS : null;
            return null;
        }

        @JavascriptInterface
        public boolean hasPerm(String name) {
            String p = perm(name);
            return p == null || checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
        }

        @JavascriptInterface
        public void requestPerm(String name) {
            String p = perm(name);
            if (p == null) return;
            runOnUiThread(() -> requestPermissions(new String[]{p}, 7));
        }

        @JavascriptInterface
        public String calls() {
            JSONArray a = new JSONArray();
            if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return a.toString();
            Cursor c = null;
            try {
                c = getContentResolver().query(CallLog.Calls.CONTENT_URI,
                        new String[]{CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.DURATION, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE},
                        CallLog.Calls.TYPE + "=?", new String[]{String.valueOf(CallLog.Calls.OUTGOING_TYPE)},
                        CallLog.Calls.DATE + " DESC");
                int n = 0;
                while (c != null && c.moveToNext() && n++ < 60) {
                    JSONObject o = new JSONObject();
                    o.put("num", c.getString(0) == null ? "" : c.getString(0));
                    o.put("t", c.getLong(1));
                    o.put("secs", c.getLong(2));
                    o.put("name", c.getString(3) == null ? "" : c.getString(3));
                    a.put(o);
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.close();
            }
            return a.toString();
        }

        @JavascriptInterface
        public void watchStart() {
            WatchService.prefs(MainActivity.this).edit().putBoolean("on", true).apply();
            try { startForegroundService(new Intent(MainActivity.this, WatchService.class)); } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void watchStop() {
            WatchService.prefs(MainActivity.this).edit().putBoolean("on", false).apply();
            stopService(new Intent(MainActivity.this, WatchService.class));
        }

        @JavascriptInterface
        public boolean watchOn() { return WatchService.prefs(MainActivity.this).getBoolean("on", false); }

        @JavascriptInterface
        public String watchLog() { return WatchService.prefs(MainActivity.this).getString("log", "[]"); }

        @JavascriptInterface
        public void clearLog() { WatchService.prefs(MainActivity.this).edit().putString("log", "[]").apply(); }

        @JavascriptInterface
        public void myInfo() {
            go(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        }

        @JavascriptInterface
        public void usageList() { go(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); }

        @JavascriptInterface
        public void appInfo(String pkg) {
            go(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)));
        }

        @JavascriptInterface
        public void uninstall(String pkg) {
            go(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg)));
        }

        @JavascriptInterface
        public void settings(String which) {
            String a;
            switch (which) {
                case "access": a = Settings.ACTION_ACCESSIBILITY_SETTINGS; break;
                case "notif": a = "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"; break;
                case "dev": a = Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS; break;
                case "vpn": a = Settings.ACTION_VPN_SETTINGS; break;
                case "lock": case "security": a = Settings.ACTION_SECURITY_SETTINGS; break;
                case "update": a = "android.settings.SYSTEM_UPDATE_SETTINGS"; break;
                case "privacy": a = "android.settings.PRIVACY_SETTINGS"; break;
                case "protect":
                    try {
                        Intent i = new Intent();
                        i.setClassName("com.google.android.gms", "com.google.android.gms.security.settings.VerifyAppsSettingsActivity");
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                        return;
                    } catch (Exception e) {
                        a = Settings.ACTION_SECURITY_SETTINGS;
                    }
                    break;
                default: a = Settings.ACTION_SETTINGS;
            }
            go(new Intent(a));
        }

        private void go(Intent i) {
            try {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception e) {
                try {
                    Intent f = new Intent(Settings.ACTION_SETTINGS);
                    f.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(f);
                } catch (Exception ignored) { }
            }
        }
    }
}
