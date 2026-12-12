package uk.lillystone.phonecheck;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.PowerManager;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Works out which apps could be behind camera or microphone use right now.
 * Android 11+ only lets an app use the camera or mic when it is on screen or running
 * a foreground service, so the culprit is the on-screen app or one with a running
 * foreground service, and it must hold the permission.
 */
final class Suspects {
    private Suspects() { }

    static JSONArray find(Context c, String permission) {
        JSONArray out = new JSONArray();
        try {
            UsageStatsManager usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            PackageManager pm = c.getPackageManager();
            PowerManager pw = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            boolean screen = pw != null && pw.isInteractive();
            long now = System.currentTimeMillis();
            UsageEvents ev = usm.queryEvents(now - 6L * 3600 * 1000, now);
            UsageEvents.Event e = new UsageEvents.Event();
            Map<String, Integer> fgs = new HashMap<>();
            String onScreen = null;
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                String p = e.getPackageName();
                int t = e.getEventType();
                if (t == UsageEvents.Event.ACTIVITY_RESUMED) onScreen = p;
                else if (t == UsageEvents.Event.ACTIVITY_PAUSED && p.equals(onScreen)) onScreen = null;
                else if (t == UsageEvents.Event.FOREGROUND_SERVICE_START) fgs.put(p, (fgs.containsKey(p) ? fgs.get(p) : 0) + 1);
                else if (t == UsageEvents.Event.FOREGROUND_SERVICE_STOP) fgs.put(p, (fgs.containsKey(p) ? fgs.get(p) : 0) - 1);
            }
            Map<String, String> found = new LinkedHashMap<>();
            if (screen && onScreen != null) found.put(onScreen, "On screen");
            for (Map.Entry<String, Integer> f : fgs.entrySet())
                if (f.getValue() > 0 && !found.containsKey(f.getKey())) found.put(f.getKey(), "Running in the background");
            for (Map.Entry<String, String> f : found.entrySet()) {
                String p = f.getKey();
                if (p.equals(c.getPackageName())) continue;
                if (pm.checkPermission(permission, p) != PackageManager.PERMISSION_GRANTED) continue;
                JSONObject o = new JSONObject();
                String name = p;
                boolean system = false;
                try {
                    ApplicationInfo ai = pm.getApplicationInfo(p, 0);
                    name = String.valueOf(pm.getApplicationLabel(ai));
                    system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                } catch (Exception ignored) { }
                o.put("pkg", p);
                o.put("name", name);
                o.put("why", f.getValue());
                o.put("system", system);
                out.put(o);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static String summary(JSONArray a) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            if (b.length() > 0) b.append(", ");
            b.append(o.optString("name")).append(" (").append(o.optString("why").toLowerCase()).append(")");
        }
        return b.toString();
    }
}
