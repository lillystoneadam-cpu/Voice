package uk.lillystone.phonecheck;

import android.app.Activity;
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

    // Permission -> [plain-English label, points]
    private static final Map<String, Object[]> RISKY = new HashMap<>();
    static {
        RISKY.put("android.permission.READ_SMS", new Object[]{"Reads your texts", 2});
        RISKY.put("android.permission.RECEIVE_SMS", new Object[]{"Sees incoming texts", 2});
        RISKY.put("android.permission.SEND_SMS", new Object[]{"Can send texts", 2});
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
                    apps.put(o);
                }
                root.put("apps", apps);
                root.put("device", deviceChecks(pm));
                root.put("model", Build.MANUFACTURER + " " + Build.MODEL);
                root.put("android", Build.VERSION.RELEASE);
            } catch (Exception e) {
                try { root.put("error", String.valueOf(e)); } catch (Exception ignored) { }
            }
            return root.toString();
        }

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
