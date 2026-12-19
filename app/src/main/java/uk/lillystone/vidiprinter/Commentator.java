package uk.lillystone.vidiprinter;

import android.content.Context;
import android.media.AudioAttributes;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.util.Locale;

/** A continental-style commentator, using the phone's own text-to-speech in Spanish: "GOOOOOL! Gol gol gol gol!" */
final class Commentator {
    private static TextToSpeech tts;
    private static boolean ready;
    private static Runnable pending;
    private static Runnable after;

    static synchronized void shout(Context c, String scorer, String team, Runnable then) {
        Context app = c.getApplicationContext();
        Runnable go = () -> speak(scorer, team, then);
        if (tts != null && ready) { go.run(); return; }
        pending = go;
        if (tts != null) return;
        tts = new TextToSpeech(app, status -> {
            synchronized (Commentator.class) {
                ready = status == TextToSpeech.SUCCESS;
                if (!ready) { tts = null; if (then != null) then.run(); return; }
                int r = tts.setLanguage(new Locale("es", "ES"));
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) tts.setLanguage(new Locale("es"));
                tts.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) { }
                    @Override public void onError(String id) { finish(id); }
                    @Override public void onDone(String id) { finish(id); }
                    private void finish(String id) {
                        if (!"end".equals(id)) return;
                        Runnable a;
                        synchronized (Commentator.class) { a = after; after = null; }
                        if (a != null) a.run();
                    }
                });
                if (pending != null) { Runnable p = pending; pending = null; p.run(); }
            }
        });
    }

    private static synchronized void speak(String scorer, String team, Runnable then) {
        after = then;
        tts.stop();
        // a long, stretched-out GOL...
        tts.setPitch(1.35f); tts.setSpeechRate(0.32f);
        tts.speak("¡Gooool!", TextToSpeech.QUEUE_FLUSH, null, "a");
        // ...then the machine-gun gol gol gol gol
        tts.setPitch(1.45f); tts.setSpeechRate(1.9f);
        tts.speak("¡Gol! ¡Gol! ¡Gol! ¡Gol! ¡Gol! ¡Gol!", TextToSpeech.QUEUE_ADD, null, "b");
        tts.setPitch(1.25f); tts.setSpeechRate(1.25f);
        String who = scorer == null || scorer.isEmpty() || "Goal".equals(scorer) ? "" : " de " + scorer;
        tts.speak("¡Golazo" + who + "! ¡" + (team == null ? "" : team) + "!", TextToSpeech.QUEUE_ADD, null, "end");
    }

    static synchronized void stop() {
        if (tts != null) tts.stop();
        after = null;
    }
}
