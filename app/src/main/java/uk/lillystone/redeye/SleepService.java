package uk.lillystone.redeye;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.BatteryManager;
import android.os.IBinder;
import android.os.PowerManager;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Runs all night: listens through both microphones and watches the light sensor, barometer, accelerometer and screen. */
public class SleepService extends Service implements SensorEventListener, Engine.Sink {
    static final String STOP = "uk.lillystone.redeye.STOP";
    static volatile SleepService live; static volatile boolean clockUp;
    static volatile String startContext = "{}", problem = "";
    private static final int RING = Engine.RATE * 80, MAX_CLIPS = 60;
    private static final long LONGEST = 14 * 3600000L;

    volatile boolean running; volatile int heard; volatile String source = ""; private Thread thread;
    Engine engine; JSONObject night; private String id; long began;
    private final short[] ring = new short[RING]; private long samples, base;
    private final Map<Engine.Event, JSONObject> open = new HashMap<>(); private int nextId, clips; private JSONArray lessons = new JSONArray();
    private PowerManager.WakeLock wake; private SensorManager sm; private boolean saveTalk, dnd; private int priorFilter = -1;
    private volatile float lux = -1, luxMax = -1, hpa; private volatile int bumps, phoneMs; private float grav = 9.8f; private long lastBump, screenOn;

    static JSONObject prefs(Context c) { try { return new JSONObject(c.getSharedPreferences("redeye", 0).getString("prefs", "{}")); } catch (Exception e) { return new JSONObject(); } }

    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction(); long now = System.currentTimeMillis();
            if (Intent.ACTION_USER_PRESENT.equals(a)) { if (screenOn == 0) screenOn = now; }
            else if (Intent.ACTION_SCREEN_ON.equals(a)) { if (!clockUp) screenOn = now; }
            else if (Intent.ACTION_SCREEN_OFF.equals(a)) { bankScreen(now); screenOn = 0; }
        }
    };
    private synchronized void bankScreen(long now) { if (screenOn > 0) { if (!clockUp) phoneMs += (int) (now - screenOn); screenOn = now; } }
    /** Touching the bedside clock counts as being awake. */
    static void touched() { SleepService s = live; if (s != null && System.currentTimeMillis() - s.began > 120000) synchronized (s) { s.phoneMs += 5000; } }
    static void leftClock() { SleepService s = live; if (s != null && s.screenOn == 0) { PowerManager p = s.getSystemService(PowerManager.class); if (p.isInteractive()) s.screenOn = System.currentTimeMillis(); } }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent in, int f, int startId) {
        if (in != null && STOP.equals(in.getAction())) { finishNight(); return START_NOT_STICKY; }
        if (running) return START_NOT_STICKY;
        problem = "";
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("night", "Recording the night", NotificationManager.IMPORTANCE_LOW));
        PendingIntent openApp = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, SleepService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "night").setSmallIcon(R.drawable.ic_notif).setContentTitle("Red Eye is listening")
                .setContentText("Everything stays on this phone").setOngoing(true).setContentIntent(openApp)
                .addAction(new Notification.Action.Builder(null, "I'm up", stop).build()).build();
        try { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE); }
        catch (Exception e) { problem = "Android wouldn't let the recording start. Open the app and press Lights out again."; stopSelf(); return START_NOT_STICKY; }
        try {
            JSONObject p = prefs(this); saveTalk = p.optBoolean("saveTalk"); dnd = p.optBoolean("dnd", true);
            began = System.currentTimeMillis(); id = String.valueOf(began); lessons = NightStore.lessons(this);
            night = new JSONObject().put("id", id).put("start", began).put("end", 0).put("m", new JSONArray()).put("e", new JSONArray()).put("ctx", new JSONObject(startContext));
        } catch (Exception e) { problem = "Couldn't set up tonight's log."; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY; }
        engine = new Engine(this); running = true; live = this;
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "redeye:night"); wake.acquire(LONGEST + 600000);
        sm = getSystemService(SensorManager.class);
        for (int t : new int[]{Sensor.TYPE_LIGHT, Sensor.TYPE_PRESSURE, Sensor.TYPE_ACCELEROMETER}) { Sensor s = sm.getDefaultSensor(t); if (s != null) sm.registerListener(this, s, t == Sensor.TYPE_ACCELEROMETER ? 40000 : 1000000); }
        IntentFilter fl = new IntentFilter(Intent.ACTION_SCREEN_ON); fl.addAction(Intent.ACTION_SCREEN_OFF); fl.addAction(Intent.ACTION_USER_PRESENT); registerReceiver(screen, fl);
        if (dnd && nm.isNotificationPolicyAccessGranted() && nm.getCurrentInterruptionFilter() == NotificationManager.INTERRUPTION_FILTER_ALL) {
            priorFilter = NotificationManager.INTERRUPTION_FILTER_ALL; nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY);
            getSharedPreferences("redeye", 0).edit().putBoolean("dndOn", true).apply();
        }
        thread = new Thread(this::listen, "listen"); thread.setPriority(Thread.MAX_PRIORITY - 2); thread.start();
        return START_NOT_STICKY;
    }

    /** If the app was killed mid-night, put Do Not Disturb back when it is next opened. */
    static void restoreDnd(Context c) {
        SharedPreferences p = c.getSharedPreferences("redeye", 0); if (!p.getBoolean("dndOn", false)) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm.isNotificationPolicyAccessGranted() && nm.getCurrentInterruptionFilter() == NotificationManager.INTERRUPTION_FILTER_PRIORITY) nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);
        p.edit().putBoolean("dndOn", false).apply();
    }

    /** Prefer the rawest source that really gives two different microphones; the difference between them is what tells left from right. */
    private AudioRecord mic() {
        Map<Integer, String> tries = new LinkedHashMap<>();
        if ("true".equals(getSystemService(AudioManager.class).getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED))) tries.put(MediaRecorder.AudioSource.UNPROCESSED, "raw");
        tries.put(MediaRecorder.AudioSource.VOICE_RECOGNITION, "clean"); tries.put(MediaRecorder.AudioSource.CAMCORDER, "camera"); tries.put(MediaRecorder.AudioSource.MIC, "standard");
        int first = -1;
        for (int pass = 0; pass < 2; pass++) for (Map.Entry<Integer, String> t : tries.entrySet()) {
            if (pass == 1 && t.getKey() != first) continue;
            AudioRecord r = open(t.getKey()); if (r == null) continue;
            if (first < 0) first = t.getKey();
            if (pass == 1) { source = t.getValue() + ", one mic"; return r; }
            short[] b = new short[2048]; double d = 0, a = 0;
            for (int i = 0; i < 12; i++) { int n = r.read(b, 0, b.length); if (i > 3) for (int j = 0; j + 1 < n; j += 2) { double x = b[j] - b[j + 1]; d += x * x; a += b[j] * (double) b[j] + b[j + 1] * (double) b[j + 1]; } }
            if (a > 0 && d / a > 1e-3) { source = t.getValue() + ", two mics"; return r; }
            r.stop(); r.release();
        }
        return null;
    }
    private AudioRecord open(int src) {
        try {
            int min = AudioRecord.getMinBufferSize(Engine.RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord r = new AudioRecord(src, Engine.RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, Engine.RATE * 4));
            if (r.getState() != AudioRecord.STATE_INITIALIZED) { r.release(); return null; }
            r.startRecording(); if (r.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) { r.release(); return null; } return r;
        } catch (Exception e) { return null; }
    }

    private void listen() {
        AudioRecord r = mic();
        if (r == null) { problem = "The microphone is being used by something else, so tonight couldn't be recorded."; finishNight(); wrapUp(false); return; }
        try { night.getJSONObject("ctx").put("mics", source); } catch (Exception ignored) { }
        short[] b = new short[Engine.N * 2], l = new short[Engine.N], q = new short[Engine.N]; int have = 0; base = System.currentTimeMillis(); long nextMin = base + 60000; int bad = 0;
        while (running) {
            int n = r.read(b, have, b.length - have);
            if (n <= 0) { if (++bad > 50) { try { r.stop(); } catch (Exception ignored) { } r.release(); try { Thread.sleep(5000); } catch (InterruptedException ignored) { } r = mic(); bad = 0; if (r == null) { problem = "The microphone was taken by another app part way through the night."; running = false; break; } } continue; }
            bad = 0; have += n; if (have < b.length) continue; have = 0;
            long t = base + samples * 1000 / Engine.RATE, now = System.currentTimeMillis();
            if (Math.abs(now - t) > 4000) { base += now - t; t = now; }
            for (int i = 0; i < Engine.N; i++) { l[i] = b[2 * i]; q[i] = b[2 * i + 1]; ring[(int) ((samples + i) % RING)] = (short) ((l[i] + q[i]) / 2); }
            samples += Engine.N;
            engine.process(l, q, t);
            if (t >= nextMin) { nextMin += 60000; if (nextMin < t) nextMin = t + 60000; minute(t); if (t - began > LONGEST || flat()) running = false; }
        }
        if (r != null) { try { r.stop(); } catch (Exception ignored) { } r.release(); }
        long t = base + samples * 1000 / Engine.RATE; engine.finish(t); minute(t); wrapUp(true);
    }

    private boolean flat() { BatteryManager m = getSystemService(BatteryManager.class); return !m.isCharging() && m.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) <= 5; }

    private void minute(long t) {
        Engine.Minute m = engine.takeMinute(); bankScreen(t); int ph, bm; synchronized (this) { ph = phoneMs; phoneMs = 0; bm = bumps; bumps = 0; }
        if (m.frames == 0) return;
        JSONArray a = new JSONArray();
        try {
            a.put(Math.round((t - began) / 1000.0)).put(m.n == 0 ? 0 : Math.round(m.sum / m.n * 10) / 10.0).put(Math.round(m.floor * 10) / 10.0).put(Math.round(m.peak)).put(m.moves).put(Math.round(Math.min(60, m.snoreSec)))
                    .put(Math.round(100f * m.dead / m.frames)).put(luxMax < 0 ? -1 : Math.round(luxMax * 10) / 10.0).put(bm).put(ph / 1000).put(Math.round(hpa * 10) / 10.0);
            luxMax = lux;
            synchronized (NightStore.LOCK) { night.getJSONArray("m").put(a); night.put("last", t); NightStore.save(this, night); }
        } catch (Exception ignored) { }
    }

    // ---- what the engine hears ----
    private JSONObject make(Engine.Event e) throws Exception {
        JSONObject o = open.get(e); if (o == null) { o = new JSONObject().put("id", nextId++).put("clip", false); open.put(e, o); synchronized (NightStore.LOCK) { night.getJSONArray("e").put(o); } heard++; }
        double[] v = e.vec.clone(); if (!engine.stereo()) { v[4] = 0; v[5] = 0; }
        JSONArray vec = new JSONArray(); for (double x : v) vec.put(Math.round(x * 1000) / 1000.0); JSONArray p = new JSONArray(); for (long[] g : e.pauses) p.put(new JSONArray().put(g[0]).put(g[1]));
        synchronized (NightStore.LOCK) { o.put("type", e.type).put("t0", e.t0).put("t1", e.t1).put("peak", Math.round(e.peak)).put("n", e.count).put("vec", vec).put("pauses", p).put("period", Math.round(e.period * 10) / 10.0); NightStore.guess(o, lessons); }
        return o;
    }
    @Override public void event(Engine.Event e, boolean done) { try { make(e); } catch (Exception ignored) { } }
    @Override public void clip(Engine.Event e, long from, long to) {
        try {
            JSONObject o = make(e); boolean again = o.optBoolean("clip");
            if (e.type.equals("voice") && !saveTalk) return;
            if (!again && clips >= MAX_CLIPS) return;
            if (e.type.equals("thud") && e.peak < 24 || e.type.equals("noise") && e.peak < 18 || e.type.equals("move") && e.peak < 24) return;
            long a = Math.max(samples - RING + Engine.N, (from - base) * Engine.RATE / 1000), b = Math.min(samples, (to - base) * Engine.RATE / 1000); a = Math.max(0, a); if (b - a < Engine.RATE / 3) return;
            short[] s = new short[(int) (b - a)]; for (int i = 0; i < s.length; i++) s[i] = ring[(int) ((a + i) % RING)];
            if (NightStore.wav(NightStore.clip(this, id, o.getInt("id")), s)) { if (!again) clips++; synchronized (NightStore.LOCK) { o.put("clip", true).put("clipSec", Math.round(s.length / (double) Engine.RATE)); } }
        } catch (Exception ignored) { }
    }

    @Override public void onSensorChanged(SensorEvent e) {
        int t = e.sensor.getType();
        if (t == Sensor.TYPE_LIGHT) { lux = e.values[0]; luxMax = Math.max(luxMax, lux); }
        else if (t == Sensor.TYPE_PRESSURE) hpa = e.values[0];
        else { float g = (float) Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]); float d = Math.abs(g - grav); grav += .05f * (g - grav); long now = System.currentTimeMillis(); if (d > .18f && now - lastBump > 1500) { lastBump = now; synchronized (this) { bumps++; } } }
    }
    @Override public void onAccuracyChanged(Sensor s, int a) { }

    void finishNight() { if (!running) { if (live == null) stopSelf(); return; } running = false; }

    private void wrapUp(boolean keep) {
        try {
            sm.unregisterListener(this); try { unregisterReceiver(screen); } catch (Exception ignored) { }
            restoreDnd(this);
            long end = System.currentTimeMillis();
            if (keep) { synchronized (NightStore.LOCK) { night.put("end", end); NightStore.save(this, night); } NightStore.tidy(this, prefs(this).optInt("keepNights", 14)); }
        } catch (Exception ignored) { }
        if (wake.isHeld()) wake.release(); running = false; live = null; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf();
    }
    @Override public void onDestroy() { running = false; super.onDestroy(); }
}
