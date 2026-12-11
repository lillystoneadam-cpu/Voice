package uk.lillystone.phrasemachine;

import android.app.Activity;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends Activity implements TextToSpeech.OnInitListener {
    private WebView web;
    private TextToSpeech tts;
    private volatile boolean ready = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.setWebViewClient(new WebViewClient());
        web.addJavascriptInterface(new Bridge(), "AndroidTTS");
        tts = new TextToSpeech(this, this);
        web.loadUrl("file:///android_asset/index.html");
        setContentView(web);
    }

    @Override
    public void onInit(int status) {
        ready = status == TextToSpeech.SUCCESS;
        if (!ready) return;
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { js("start"); }
            @Override public void onDone(String id) { js("end"); }
            @Override public void onError(String id) { js("end"); }
            @Override public void onStop(String id, boolean interrupted) { js("end"); }
        });
        web.post(() -> web.evaluateJavascript("window.nativeReady&&nativeReady()", null));
    }

    private void js(String state) {
        web.post(() -> web.evaluateJavascript("window.ttsState&&ttsState('" + state + "')", null));
    }

    private List<Voice> allVoices() {
        List<Voice> out = new ArrayList<>();
        try {
            Set<Voice> vs = tts.getVoices();
            if (vs != null) out.addAll(vs);
        } catch (Exception ignored) { }
        Collections.sort(out, (a, b) -> a.getName().compareTo(b.getName()));
        return out;
    }

    private class Bridge {
        @JavascriptInterface
        public boolean isReady() { return ready; }

        @JavascriptInterface
        public String voices() {
            JSONArray a = new JSONArray();
            if (!ready) return a.toString();
            for (Voice v : allVoices()) {
                try {
                    JSONObject o = new JSONObject();
                    o.put("name", v.getName());
                    o.put("lang", v.getLocale().toLanguageTag());
                    a.put(o);
                } catch (Exception ignored) { }
            }
            return a.toString();
        }

        @JavascriptInterface
        public void speak(String text, String lang, float pitch, float rate, String voiceName, int seed) {
            if (!ready || text == null) return;
            List<Voice> vs = allVoices();
            Voice chosen = null;
            if (voiceName != null && !voiceName.isEmpty()) {
                for (Voice v : vs) if (v.getName().equals(voiceName)) { chosen = v; break; }
            }
            if (chosen == null) {
                Locale want = Locale.forLanguageTag(lang == null || lang.isEmpty() ? "en-GB" : lang);
                List<Voice> exact = new ArrayList<>(), sameLang = new ArrayList<>();
                for (Voice v : vs) {
                    Locale l = v.getLocale();
                    if (!l.getLanguage().equals(want.getLanguage())) continue;
                    if (l.getCountry().equalsIgnoreCase(want.getCountry())) exact.add(v); else sameLang.add(v);
                }
                List<Voice> pool = !exact.isEmpty() ? exact : sameLang;
                if (!pool.isEmpty()) chosen = pool.get(Math.abs(seed) % pool.size());
                else {
                    int r = tts.setLanguage(want);
                    if (r < 0) tts.setLanguage(Locale.UK);
                }
            }
            if (chosen != null) tts.setVoice(chosen);
            tts.setPitch(Math.max(0.1f, pitch));
            tts.setSpeechRate(Math.max(0.1f, rate));
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "u" + System.nanoTime());
        }

        @JavascriptInterface
        public void stop() {
            if (ready) tts.stop();
            js("end");
        }
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }
}
