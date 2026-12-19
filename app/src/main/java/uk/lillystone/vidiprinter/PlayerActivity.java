package uk.lillystone.vidiprinter;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import java.util.HashMap;
import java.util.Map;

/** Plays a YouTube live stream through YouTube's own embedded player. */
public class PlayerActivity extends Activity {
    private WebView w;
    private FrameLayout root;
    private View custom;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        w = new WebView(this);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        w.setWebViewClient(new WebViewClient());
        w.setWebChromeClient(new WebChromeClient() {
            @Override public void onShowCustomView(View v, CustomViewCallback cb) {
                custom = v;
                root.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                w.setVisibility(View.GONE);
            }
            @Override public void onHideCustomView() {
                if (custom != null) root.removeView(custom);
                custom = null;
                w.setVisibility(View.VISIBLE);
            }
        });
        root.addView(w, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        String id = getIntent().getStringExtra("id");
        Map<String, String> hdr = new HashMap<>();
        hdr.put("Referer", "https://uk.lillystone.vidiprinter/");
        w.loadUrl("https://www.youtube.com/embed/" + id + "?autoplay=1&playsinline=0&rel=0&modestbranding=1", hdr);
    }

    @Override public void onBackPressed() {
        if (custom != null) { w.getWebChromeClient().onHideCustomView(); return; }
        super.onBackPressed();
    }

    @Override protected void onDestroy() {
        w.destroy();
        super.onDestroy();
    }
}
