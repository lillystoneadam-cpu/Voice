package uk.lillystone.vidiprinter;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import android.media.MediaPlayer;
import android.net.Uri;

/** Plays a team's goal sound: the built-in crowd chant, or a sound file the user picked. */
final class Sound {
    private static MediaPlayer player;

    /** Returns the sound set for a team: "" none, "chant" built-in, or a content:// uri. Followed teams default to the chant. */
    static String forTeam(Context c, String teamId, boolean fav) {
        return Prefs.get(c, "sound_" + teamId, fav ? "chant" : "");
    }

    static Uri uri(Context c, String s) {
        if ("chant".equals(s)) return Uri.parse("android.resource://" + c.getPackageName() + "/" + R.raw.blue_army);
        return Uri.parse(s);
    }

    /** Goal alerts: plays through media volume, but stays quiet if the phone is on silent or vibrate. */
    static boolean play(Context c, String s) { return play(c, s, "", ""); }

    static boolean play(Context c, String s, String scorer, String team) {
        AudioManager am = c.getSystemService(AudioManager.class);
        if (am != null && am.getRingerMode() != AudioManager.RINGER_MODE_NORMAL) return false;
        if ("gol".equals(s) || "golchant".equals(s)) {
            stop();
            Commentator.shout(c, scorer, team, "golchant".equals(s) ? () -> start(c, "chant", false) : null);
            return true;
        }
        return start(c, s, false);
    }

    /** The Play button: always plays, and says why if it can't. */
    static void preview(Context c, String s) {
        if (s == null || s.isEmpty()) { toast(c, "This team uses the standard alert sound"); return; }
        AudioManager am = c.getSystemService(AudioManager.class);
        if (am != null && am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) toast(c, "Media volume is off — turn it up to hear it");
        if ("gol".equals(s) || "golchant".equals(s)) {
            stop();
            Commentator.shout(c, "Jamie Vardy", "Leicester", "golchant".equals(s) ? () -> start(c, "chant", true) : null);
            return;
        }
        start(c, s, true);
    }

    private static void toast(Context c, String m) {
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(c.getApplicationContext(), m, Toast.LENGTH_LONG).show());
    }

    private static synchronized boolean start(Context c, String s, boolean loud) {
        if (s == null || s.isEmpty()) return false;
        stop();
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            mp.setDataSource(c.getApplicationContext(), uri(c, s));
            mp.setOnCompletionListener(m -> { m.release(); synchronized (Sound.class) { if (player == m) player = null; } });
            mp.prepare();
            mp.start();
            player = mp;
            return true;
        } catch (Exception e) {
            if (loud) toast(c, "Couldn't play that sound: " + e.getClass().getSimpleName());
            return false;
        }
    }

    static synchronized void stop() {
        Commentator.stop();
        if (player != null) {
            try { player.stop(); player.release(); } catch (Exception ignored) { }
            player = null;
        }
    }
}
