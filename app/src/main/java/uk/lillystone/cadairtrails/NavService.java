package uk.lillystone.cadairtrails;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.Icon;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Keeps following the route while the screen is off: buzzes, speaks and keeps the lock screen notice up to date. */
public class NavService extends Service implements LocationListener {
    static final String STOP = "uk.lillystone.cadairtrails.STOP";
    private static final String CHANNEL = "nav";
    private static final int ID = 1;
    /** Set by the activity just before it starts the service. */
    static volatile String plan;
    static volatile boolean running;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Engine engine;
    private LocationManager lm;
    private PowerManager.WakeLock cpu;
    private TextToSpeech tts;
    private boolean ttsReady, lost;
    private String waiting, shown = "";
    private long lastFix;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        lm = getSystemService(LocationManager.class);
        NotificationChannel c = new NotificationChannel(CHANNEL, "Route guidance", NotificationManager.IMPORTANCE_DEFAULT);
        c.setDescription("The next turn, shown on the lock screen while you walk");
        c.setSound(null, null);
        c.enableVibration(false);
        c.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        getSystemService(NotificationManager.class).createNotificationChannel(c);
        tts = new TextToSpeech(this, st -> main.post(() -> {
            if (st != TextToSpeech.SUCCESS || tts == null) return;
            if (tts.setLanguage(Locale.UK) < 0) tts.setLanguage(Locale.getDefault());
            tts.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            ttsReady = true;
            if (waiting != null) { speak(waiting); waiting = null; }
        }));
    }

    @Override public int onStartCommand(Intent in, int flags, int startId) {
        if (in == null || STOP.equals(in.getAction()) || plan == null) { finish(true); return START_NOT_STICKY; }
        try {
            engine = new Engine(plan);
            startForeground(ID, build("straight", "Finding your position", "Route to " + engine.name), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            lm.removeUpdates(this);
            lm.requestLocationUpdates(lm.hasProvider(LocationManager.GPS_PROVIDER) ? LocationManager.GPS_PROVIDER : LocationManager.FUSED_PROVIDER, 2000, 0, this, Looper.getMainLooper());
        } catch (RuntimeException e) { finish(true); return START_NOT_STICKY; }
        if (cpu == null) {
            cpu = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CadairTrails:nav");
            cpu.acquire(14 * 3600 * 1000L);
        }
        running = true; lost = false; shown = "";
        lastFix = System.currentTimeMillis();
        main.removeCallbacks(watch);
        main.postDelayed(watch, 20000);
        return START_NOT_STICKY;
    }

    @Override public void onLocationChanged(Location l) {
        lastFix = System.currentTimeMillis(); lost = false;
        MainActivity a = MainActivity.current;
        if (a != null) a.fix(l);
        Engine.Out o = engine.update(l.getLatitude(), l.getLongitude(), l.hasAccuracy() ? l.getAccuracy() : 100, lastFix);
        if (o.wake) wakeScreen();
        if (o.buzz != Engine.NONE) buzz(o.buzz);
        if (o.say != null) speak(o.say);
        String title = o.toTurn >= 0 && !o.arrived ? Engine.dist(o.toTurn) + "  ·  " + o.text : o.text;
        String eta = new SimpleDateFormat("HH:mm", Locale.UK).format(new Date(lastFix + (long) (engine.minutes * 60000 * o.left / Math.max(1, engine.len))));
        show(o.kind, title, o.arrived ? engine.name : Engine.dist(o.left) + " to " + engine.name + "  ·  arrive about " + eta);
    }
    @Override public void onProviderDisabled(String p) { show("off", "Location is switched off", "Turn it on to carry on navigating"); }
    @Override public void onProviderEnabled(String p) { }

    private final Runnable watch = new Runnable() {
        @Override public void run() {
            if (!lost && System.currentTimeMillis() - lastFix > 75000) {
                lost = true;
                show("off", "No GPS signal", "Stop and check the map before going on");
                buzz(Engine.ALERT);
                speak("GPS signal lost. Check the map before you go on.");
            }
            main.postDelayed(this, 20000);
        }
    };

    private SharedPreferences opts() { return getSharedPreferences("walk", MODE_PRIVATE); }

    private void speak(String s) {
        if (!opts().getBoolean("voice", true)) return;
        if (!ttsReady) { waiting = s; return; }
        tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, "nav");
    }

    private void buzz(int kind) {
        long[] p = kind == Engine.RIGHT ? new long[]{0, 550}
            : kind == Engine.LEFT ? new long[]{0, 220, 180, 220}
            : kind == Engine.ALERT ? new long[]{0, 500, 200, 500, 200, 500}
            : kind == Engine.ARRIVED ? new long[]{0, 120, 100, 120, 100, 120, 100, 500} : new long[]{0, 120};
        getSystemService(Vibrator.class).vibrate(VibrationEffect.createWaveform(p, -1),
            new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
    }

    @SuppressWarnings("deprecation")
    private void wakeScreen() {
        if (!opts().getBoolean("wake", true) || !opts().getBoolean("lock", true)) return;
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm.isInteractive()) return;
        try {
            pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP | PowerManager.ON_AFTER_RELEASE, "CadairTrails:turn").acquire(12000);
        } catch (RuntimeException ignored) { }
    }

    private void show(String kind, String title, String text) {
        String key = kind + title + text;
        if (key.equals(shown)) return;
        shown = key;
        getSystemService(NotificationManager.class).notify(ID, build(kind, title, text));
    }

    private Notification build(String kind, String title, String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, NavService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setLargeIcon(arrow(kind))
            .setContentTitle(title).setContentText(text)
            .setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_NAVIGATION)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setColor(0xFF14403A).setColorized(true)
            .addAction(new Notification.Action.Builder((Icon) null, "Stop", stop).build())
            .build();
    }

    private static Bitmap arrow(String kind) {
        Bitmap b = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean bad = kind.equals("off") || kind.equals("uturn");
        p.setColor(bad ? 0xFFB3261E : 0xFFE2571E);
        c.drawRoundRect(0, 0, 192, 192, 48, 48, p);
        p.setColor(0xFFFFFFFF); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(20); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        Path a = new Path();
        if (kind.equals("off")) { a.moveTo(96, 48); a.lineTo(96, 108); a.moveTo(96, 143); a.lineTo(96, 144); }
        else if (kind.equals("arrive")) { a.moveTo(66, 152); a.lineTo(66, 44); a.lineTo(134, 66); a.lineTo(66, 92); }
        else if (kind.equals("uturn")) { a.moveTo(64, 150); a.lineTo(64, 84); a.cubicTo(64, 34, 132, 34, 132, 84); a.lineTo(132, 126); a.moveTo(106, 102); a.lineTo(132, 130); a.lineTo(158, 102); }
        else {
            double t = Math.toRadians(kind.startsWith("sharp") ? 130 : kind.startsWith("bear") ? 40 : kind.equals("straight") ? 0 : 88);
            float m = kind.endsWith("left") ? -1 : 1, cx = 96 - m * 14 * (float) Math.min(1, t), cy = 98;
            float ex = cx + m * 58 * (float) Math.sin(t), ey = cy - 58 * (float) Math.cos(t);
            a.moveTo(cx, 156); a.lineTo(cx, cy); a.lineTo(ex, ey);
            for (int s = -1; s <= 1; s += 2) {
                double q = m * t + Math.PI + s * .72;
                a.moveTo(ex, ey); a.lineTo(ex + 36 * (float) Math.sin(q), ey - 36 * (float) Math.cos(q));
            }
        }
        c.drawPath(a, p);
        return b;
    }

    private void finish(boolean tell) {
        running = false; plan = null;
        lm.removeUpdates(this);
        main.removeCallbacks(watch);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        MainActivity a = MainActivity.current;
        if (tell && a != null) a.navStopped();
    }

    @Override public void onDestroy() {
        running = false;
        lm.removeUpdates(this);
        main.removeCallbacksAndMessages(null);
        if (cpu != null && cpu.isHeld()) cpu.release();
        if (tts != null) { tts.shutdown(); tts = null; }
        super.onDestroy();
    }
}
