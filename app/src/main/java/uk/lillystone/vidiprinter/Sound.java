package uk.lillystone.vidiprinter;

import android.content.Context;
import android.media.AudioAttributes;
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

    static synchronized boolean play(Context c, String s) {
        if (s == null || s.isEmpty()) return false;
        stop();
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            mp.setDataSource(c.getApplicationContext(), uri(c, s));
            mp.setOnCompletionListener(m -> { m.release(); synchronized (Sound.class) { if (player == m) player = null; } });
            mp.prepare();
            mp.start();
            player = mp;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static synchronized void stop() {
        if (player != null) {
            try { player.stop(); player.release(); } catch (Exception ignored) { }
            player = null;
        }
    }
}
