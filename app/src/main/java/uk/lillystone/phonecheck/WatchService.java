package uk.lillystone.phonecheck;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Logs every time the camera or microphone is used, while this service runs. */
public class WatchService extends Service {
    static final String PREFS = "watch";
    private static final String CH = "watch";
    private final Handler h = new Handler(Looper.getMainLooper());
    private CameraManager cam;
    private AudioManager audio;
    private final Map<String, Integer> camOpen = new HashMap<>();
    private int micOpen = -1;
    private long startedAt;

    private final CameraManager.AvailabilityCallback camCb = new CameraManager.AvailabilityCallback() {
        @Override public void onCameraUnavailable(String id) {
            if (System.currentTimeMillis() - startedAt < 3000) return;
            if (!camOpen.containsKey(id)) camOpen.put(id, log("camera"));
        }
        @Override public void onCameraAvailable(String id) {
            Integer idx = camOpen.remove(id);
            if (idx != null) end(idx);
        }
    };

    private final AudioManager.AudioRecordingCallback micCb = new AudioManager.AudioRecordingCallback() {
        @Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
            boolean on = configs != null && !configs.isEmpty();
            if (on && micOpen < 0) micOpen = log("microphone");
            else if (!on && micOpen >= 0) { end(micOpen); micOpen = -1; }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        startedAt = System.currentTimeMillis();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH, "Camera and mic watch", NotificationManager.IMPORTANCE_LOW));
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("Phone Check is watching")
                .setContentText("Logging when the camera or microphone is used")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(1, n);

        cam = getSystemService(CameraManager.class);
        audio = getSystemService(AudioManager.class);
        try { cam.registerAvailabilityCallback(camCb, h); } catch (Exception ignored) { }
        try { audio.registerAudioRecordingCallback(micCb, h); } catch (Exception ignored) { }
        prefs(this).edit().putBoolean("on", true).apply();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) { return START_STICKY; }

    @Override
    public void onDestroy() {
        try { cam.unregisterAvailabilityCallback(camCb); } catch (Exception ignored) { }
        try { audio.unregisterAudioRecordingCallback(micCb); } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, MODE_PRIVATE); }

    private String foregroundApp() {
        try {
            UsageStatsManager usm = getSystemService(UsageStatsManager.class);
            long now = System.currentTimeMillis();
            UsageEvents ev = usm.queryEvents(now - 15 * 60 * 1000L, now);
            UsageEvents.Event e = new UsageEvents.Event();
            String last = null;
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                if (e.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED) last = e.getPackageName();
                else if (e.getEventType() == UsageEvents.Event.ACTIVITY_PAUSED && e.getPackageName().equals(last)) last = null;
            }
            if (last == null) return "";
            PackageManager pm = getPackageManager();
            try {
                ApplicationInfo ai = pm.getApplicationInfo(last, 0);
                return pm.getApplicationLabel(ai) + " (" + last + ")";
            } catch (Exception x) { return last; }
        } catch (Exception e) { return ""; }
    }

    /** Adds an event to the log and returns its index. */
    private synchronized int log(String kind) {
        try {
            SharedPreferences p = prefs(this);
            JSONArray a = new JSONArray(p.getString("log", "[]"));
            PowerManager pw = getSystemService(PowerManager.class);
            KeyguardManager km = getSystemService(KeyguardManager.class);
            JSONObject o = new JSONObject();
            o.put("kind", kind);
            o.put("t", System.currentTimeMillis());
            o.put("screen", pw != null && pw.isInteractive());
            o.put("locked", km != null && km.isKeyguardLocked());
            o.put("app", foregroundApp());
            o.put("who", Suspects.summary(Suspects.find(this, "camera".equals(kind) ? android.Manifest.permission.CAMERA : android.Manifest.permission.RECORD_AUDIO)));
            o.put("secs", -1);
            a.put(o);
            JSONArray out = a;
            if (a.length() > 300) {
                out = new JSONArray();
                for (int i = a.length() - 300; i < a.length(); i++) out.put(a.get(i));
            }
            p.edit().putString("log", out.toString()).apply();
            return out.length() - 1;
        } catch (Exception e) { return -1; }
    }

    private synchronized void end(int idx) {
        if (idx < 0) return;
        try {
            SharedPreferences p = prefs(this);
            JSONArray a = new JSONArray(p.getString("log", "[]"));
            if (idx >= a.length()) return;
            JSONObject o = a.getJSONObject(idx);
            o.put("secs", (System.currentTimeMillis() - o.getLong("t")) / 1000);
            p.edit().putString("log", a.toString()).apply();
        } catch (Exception ignored) { }
    }
}
