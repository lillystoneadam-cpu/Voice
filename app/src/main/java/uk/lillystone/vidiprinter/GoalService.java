package uk.lillystone.vidiprinter;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Background watcher: polls live scores for followed teams/leagues, raises goal alerts, and scans YouTube for live football. */
public class GoalService extends Service {
    static final String CH_WATCH = "watch", CH_GOAL = "goals2", CH_QUIET = "goals_custom", CH_LOCK = "lock",
            CH_SHADE = "goals_shade", CH_SHADE_Q = "goals_shade_q";
    static final int ID_WATCH = 1;
    static final String ESPN = "https://site.api.espn.com/apis/site/v2/sports/soccer/";

    private HandlerThread thread;
    private Handler h;
    private PowerManager.WakeLock wake;
    private long lastScan = 0;
    private final Set<String> knownEvents = new HashSet<>();
    private int alertId = 100;

    static void start(Context c) {
        Intent i = new Intent(c, GoalService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    static void stop(Context c) { c.stopService(new Intent(c, GoalService.class)); }

    static void channels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel w = new NotificationChannel(CH_WATCH, "Score watcher", NotificationManager.IMPORTANCE_MIN);
        w.setShowBadge(false);
        nm.createNotificationChannel(w);
        NotificationChannel g = new NotificationChannel(CH_GOAL, "Goal alerts", NotificationManager.IMPORTANCE_HIGH);
        g.enableVibration(true);
        g.setVibrationPattern(new long[]{0, 400, 150, 400, 150, 800});
        g.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        g.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build());
        nm.createNotificationChannel(g);
        NotificationChannel q = new NotificationChannel(CH_QUIET, "Goal alerts (team sound)", NotificationManager.IMPORTANCE_HIGH);
        q.setSound(null, null);
        q.enableVibration(true);
        q.setVibrationPattern(new long[]{0, 400, 150, 400, 150, 800});
        q.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(q);
        NotificationChannel l = new NotificationChannel(CH_LOCK, "Lock screen scores", NotificationManager.IMPORTANCE_HIGH);
        l.setSound(null, null);
        l.enableVibration(false);
        l.setShowBadge(false);
        nm.createNotificationChannel(l);
        // Used while our own drop-down card is on screen: sound and buzz, but no system pop-up on top of it.
        NotificationChannel sh = new NotificationChannel(CH_SHADE, "Goal alerts (while using phone)", NotificationManager.IMPORTANCE_DEFAULT);
        sh.enableVibration(true);
        sh.setVibrationPattern(new long[]{0, 400, 150, 400, 150, 800});
        sh.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        sh.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build());
        nm.createNotificationChannel(sh);
        NotificationChannel shq = new NotificationChannel(CH_SHADE_Q, "Goal alerts (while using phone, team sound)", NotificationManager.IMPORTANCE_DEFAULT);
        shq.setSound(null, null);
        shq.enableVibration(true);
        shq.setVibrationPattern(new long[]{0, 400, 150, 400, 150, 800});
        shq.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(shq);
    }

    /** When the screen goes off, queue the live-scores screen so it is what shows when the phone is woken. */
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (!"1".equals(Prefs.get(c, "lockScores", "0"))) return;
            Intent li = new Intent(c, LockActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(c, 7, li, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(c, CH_LOCK)
                    .setSmallIcon(R.drawable.ic_notif)
                    .setContentTitle("Live scores")
                    .setCategory(Notification.CATEGORY_STATUS)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setFullScreenIntent(pi, true)
                    .setTimeoutAfter(3000)
                    .build();
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            nm.notify(8, n);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        channels(this);
        thread = new HandlerThread("vidi-watch");
        thread.start();
        h = new Handler(thread.getLooper());
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vidi:live");
        wake.setReferenceCounted(false);
        registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = watchNote("Watching your teams");
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID_WATCH, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(ID_WATCH, n);
        h.removeCallbacksAndMessages(null);
        h.post(this::tick);
        return START_STICKY;
    }

    private Notification watchNote(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CH_WATCH)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("Vidiprinter")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }

    private void tick() {
        long next = 5 * 60_000L;
        try {
            int live = poll();
            next = live > 0 ? 40_000L : 5 * 60_000L;
            if (live > 0) wake.acquire(10 * 60_000L); else if (wake.isHeld()) wake.release();
            getSystemService(NotificationManager.class).notify(ID_WATCH,
                    watchNote(live > 0 ? live + " match" + (live == 1 ? "" : "es") + " live that you follow" : "No followed matches live right now"));
        } catch (Exception ignored) { }
        if ("1".equals(Prefs.get(this, "yt_bg", "1")) && System.currentTimeMillis() - lastScan > 12 * 60_000L) {
            lastScan = System.currentTimeMillis();
            try { YouTubeScanner.scan(this); } catch (Exception ignored) { }
        }
        h.postDelayed(this::tick, next);
    }

    /** Returns the number of live matches involving followed teams or alert leagues. */
    private int poll() throws Exception {
        JSONArray favs = new JSONArray(Prefs.get(this, "favs", "[]"));
        JSONArray alertLeagues = new JSONArray(Prefs.get(this, "alertLeagues", "[]"));
        boolean ftAlerts = "1".equals(Prefs.get(this, "ftAlerts", "1"));
        Set<String> favIds = new HashSet<>();
        Set<String> leagues = new LinkedHashSet<>();
        Set<String> allGoalLeagues = new HashSet<>();
        for (int i = 0; i < favs.length(); i++) {
            JSONObject f = favs.getJSONObject(i);
            favIds.add(f.optString("id"));
            leagues.add(f.optString("league"));
        }
        for (int i = 0; i < alertLeagues.length(); i++) {
            leagues.add(alertLeagues.getString(i));
            allGoalLeagues.add(alertLeagues.getString(i));
        }
        if (leagues.isEmpty()) return 0;

        Set<String> seen = new HashSet<>();
        JSONArray seenArr = new JSONArray(Prefs.get(this, "seenGoals", "[]"));
        for (int i = 0; i < seenArr.length(); i++) seen.add(seenArr.getString(i));
        List<String> newlySeen = new ArrayList<>();
        int live = 0;

        for (String lg : leagues) {
            if (lg == null || lg.isEmpty()) continue;
            JSONObject sb;
            try { sb = Sofa.handles(lg) ? Sofa.scoreboard(lg) : new JSONObject(Net.get(ESPN + lg + "/scoreboard", null)); } catch (Exception e) { continue; }
            String leagueName = "";
            JSONArray lgs = sb.optJSONArray("leagues");
            if (lgs != null && lgs.length() > 0) leagueName = lgs.getJSONObject(0).optString("name");
            JSONArray events = sb.optJSONArray("events");
            if (events == null) continue;
            for (int i = 0; i < events.length(); i++) {
                JSONObject ev = events.getJSONObject(i);
                String evId = ev.optString("id");
                JSONObject comp = ev.getJSONArray("competitions").getJSONObject(0);
                JSONObject st = ev.getJSONObject("status");
                String state = st.getJSONObject("type").optString("state");
                JSONArray cs = comp.getJSONArray("competitors");
                JSONObject home = null, away = null;
                for (int k = 0; k < cs.length(); k++) {
                    JSONObject c = cs.getJSONObject(k);
                    if ("home".equals(c.optString("homeAway"))) home = c; else away = c;
                }
                if (home == null || away == null) continue;
                String hId = home.getJSONObject("team").optString("id"), aId = away.getJSONObject("team").optString("id");
                boolean isFav = favIds.contains(hId) || favIds.contains(aId);
                boolean watch = isFav || allGoalLeagues.contains(lg);
                if (!watch) continue;
                if ("in".equals(state)) live++;
                boolean firstLook = !knownEvents.contains(evId) && !"1".equals(Prefs.get(this, "ev_" + evId, ""));
                knownEvents.add(evId);
                Prefs.put(this, "ev_" + evId, "1");

                String hName = home.getJSONObject("team").optString("shortDisplayName"), aName = away.getJSONObject("team").optString("shortDisplayName");
                String line = hName + " " + home.optString("score") + " – " + away.optString("score") + " " + aName;

                JSONArray det = comp.optJSONArray("details");
                StringBuilder goals = new StringBuilder();
                String hAb = home.getJSONObject("team").optString("abbreviation"), aAb = away.getJSONObject("team").optString("abbreviation");
                if (det != null) for (int d = 0; d < det.length(); d++) {
                    JSONObject g = det.getJSONObject(d);
                    if (!g.optBoolean("scoringPlay")) continue;
                    JSONArray ath = g.optJSONArray("athletesInvolved");
                    String who = ath != null && ath.length() > 0 ? ath.getJSONObject(0).optString("displayName") : "Goal";
                    String tid = g.optJSONObject("team") != null ? g.getJSONObject("team").optString("id") : "";
                    String clk = g.optJSONObject("clock") != null ? g.getJSONObject("clock").optString("displayValue") : "";
                    if (goals.length() > 0) goals.append("\n");
                    goals.append("⚽ ").append(clk).append("  ").append(who)
                         .append(g.optBoolean("ownGoal") ? " (og)" : g.optBoolean("penaltyKick") ? " (pen)" : "")
                         .append("  ").append(tid.equals(hId) ? hAb : aAb);
                }
                String matchClock = st.optString("displayClock");
                if (det != null) {
                    for (int d = 0; d < det.length(); d++) {
                        JSONObject g = det.getJSONObject(d);
                        if (!g.optBoolean("scoringPlay")) continue;
                        String clock = g.optJSONObject("clock") != null ? g.getJSONObject("clock").optString("displayValue") : "";
                        String scorer = "";
                        JSONArray ath = g.optJSONArray("athletesInvolved");
                        if (ath != null && ath.length() > 0) scorer = ath.getJSONObject(0).optString("displayName");
                        String key = evId + "|" + clock + "|" + scorer;
                        if (seen.contains(key)) continue;
                        seen.add(key);
                        newlySeen.add(key);
                        if (firstLook || !"in".equals(state) && !"post".equals(state)) continue;
                        String teamId = g.optJSONObject("team") != null ? g.getJSONObject("team").optString("id") : "";
                        String teamName = teamId.equals(hId) ? home.getJSONObject("team").optString("displayName") : away.getJSONObject("team").optString("displayName");
                        String logo = teamId.equals(hId) ? home.getJSONObject("team").optString("logo") : away.getJSONObject("team").optString("logo");
                        String kind = g.optBoolean("ownGoal") ? "Own goal" : g.optBoolean("penaltyKick") ? "Penalty" : "Goal";
                        goalAlert(kind, scorer.isEmpty() ? "Goal" : scorer, teamName, clock, line, leagueName, logo, favIds.contains(teamId), teamId, goals.toString(), matchClock);
                    }
                }
                if (ftAlerts && isFav && "post".equals(state) && !firstLook) {
                    String k = evId + "|FT";
                    if (!seen.contains(k)) {
                        seen.add(k);
                        newlySeen.add(k);
                        simpleAlert("Full time · " + line, leagueName + (goals.length() > 0 ? "\n" + goals : ""));
                    }
                } else if ("post".equals(state)) {
                    String k = evId + "|FT";
                    if (!seen.contains(k)) { seen.add(k); newlySeen.add(k); }
                }
            }
        }
        if (!newlySeen.isEmpty()) {
            for (String k : newlySeen) seenArr.put(k);
            JSONArray trimmed = new JSONArray();
            for (int i = Math.max(0, seenArr.length() - 600); i < seenArr.length(); i++) trimmed.put(seenArr.get(i));
            Prefs.put(this, "seenGoals", trimmed.toString());
        }
        return live;
    }

    private static android.graphics.Bitmap badge(String url) {
        if (url == null || url.isEmpty()) return null;
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(4000); c.setReadTimeout(4000);
            try (java.io.InputStream in = c.getInputStream()) { return android.graphics.BitmapFactory.decodeStream(in); }
        } catch (Exception e) { return null; }
    }

    private void goalAlert(String kind, String scorer, String team, String minute, String line, String league, String logo, boolean forFav, String teamId, String goals, String matchClock) {
        String snd = g_ownGoalSafe(kind) ? Sound.forTeam(this, teamId, forFav) : "";
        boolean custom = Sound.play(this, snd, scorer, team);
        android.graphics.Bitmap big = badge(logo);
        Intent gi = new Intent(this, GoalActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("kind", kind).putExtra("scorer", scorer).putExtra("team", team)
                .putExtra("minute", minute).putExtra("line", line).putExtra("league", league)
                .putExtra("logo", logo).putExtra("fav", forFav).putExtra("goals", goals);
        deliver(this, alertId++, custom, gi, kind, line, scorer, minute, team, league, matchClock, goals, big);
        Prefs.put(this, "lastGoal", line + " · " + scorer + " " + minute);
    }

    private void simpleAlert(String title, String text) {
        Notification n = new Notification.Builder(this, CH_GOAL)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .build();
        getSystemService(NotificationManager.class).notify(alertId++, n);
    }

    private static boolean g_ownGoalSafe(String kind) { return !"Own goal".equals(kind); }

    /** Used by the "Test alert" button in settings. */
    static void test(Context c, String teamId) {
        channels(c);
        if (teamId != null && !teamId.isEmpty()) Sound.preview(c, Sound.forTeam(c, teamId, true));
        boolean custom = teamId != null && !teamId.isEmpty() && !Sound.forTeam(c, teamId, true).isEmpty();
        Intent gi = new Intent(c, GoalActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("kind", "Goal").putExtra("scorer", "Test Scorer").putExtra("team", "Your Team")
                .putExtra("minute", "90'+3'").putExtra("line", "Your Team 2 – 1 Rivals").putExtra("league", "Test alert")
                .putExtra("goals", "⚽ 12'  Rival Striker  RIV\n⚽ 55'  Test Winger  YOU\n⚽ 90'+3'  Test Scorer  YOU")
                .putExtra("fav", true);
        deliver(c, 99, custom, gi, "Goal", "Your Team 2 – 1 Rivals", "Test Scorer", "90'+3'", "Your Team", "Test alert", "90'+3'",
                "⚽ 12'  Rival Striker  RIV\n⚽ 55'  Test Winger  YOU\n⚽ 90'+3'  Test Scorer  YOU", null);
    }

    /**
     * Shows a goal. Phone in use and "appear on top" allowed: our own drop-down card plus a quiet entry in the shade
     * (Samsung's Brief pop-up style would otherwise shrink it to a tiny pill). Otherwise: high-priority notification
     * whose full-screen intent wakes the lock screen with the GOAL! splash.
     */
    static void deliver(Context c, int id, boolean custom, Intent gi, String kind, String line, String scorer, String minute,
                        String team, String league, String matchClock, String goals, android.graphics.Bitmap big) {
        boolean banner = GoalBanner.allowed(c) && GoalBanner.phoneInUse(c);
        String who = scorer + " " + minute + " · " + team;
        PendingIntent full = PendingIntent.getActivity(c, id, gi, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String ch = banner ? (custom ? CH_SHADE_Q : CH_SHADE) : (custom ? CH_QUIET : CH_GOAL);
        Notification.Builder b = new Notification.Builder(c, ch)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("⚽ " + kind.toUpperCase() + "!  " + line)
                .setContentText(who)
                .setSubText(league + (matchClock == null || matchClock.isEmpty() ? "" : " · " + matchClock))
                .setColor(0xFFFFD400)
                .setStyle(new Notification.BigTextStyle()
                        .setBigContentTitle("⚽ " + kind.toUpperCase() + "!  " + line)
                        .bigText(scorer + " " + minute + " for " + team + (goals == null || goals.isEmpty() ? "" : "\n\n" + goals)))
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(full)
                .setAutoCancel(true)
                .setTimeoutAfter(10 * 60_000L);
        if (big != null) b.setLargeIcon(big);
        if (!banner) b.setFullScreenIntent(full, true);
        c.getSystemService(NotificationManager.class).notify(id, b.build());
        if (banner) GoalBanner.show(c, gi, kind, line, who, league, goals, big);
    }

    @Override public void onDestroy() {
        h.removeCallbacksAndMessages(null);
        thread.quitSafely();
        try { unregisterReceiver(screenOff); } catch (Exception ignored) { }
        if (wake.isHeld()) wake.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
