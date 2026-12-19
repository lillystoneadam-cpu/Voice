package uk.lillystone.vidiprinter;

import android.content.Context;
import java.net.URLEncoder;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Looks through YouTube's public "Live" search results for football being streamed right now. */
final class YouTubeScanner {
    static final String[] QUERIES = {
        "football live", "live football match", "soccer live stream", "football live stream today",
        "non league football live", "grassroots football live", "sunday league football live", "academy football live",
        "u21 football live", "u18 football live", "women's football live", "wsl live", "futsal live", "beach soccer live",
        "fifa+ live", "dazn football live", "club tv live match", "pre season friendly live", "fa cup live", "fa vase live",
        "futbol en vivo", "fútbol en vivo hoy", "futebol ao vivo", "cazetv ao vivo", "calcio in diretta", "serie c diretta",
        "fussball live", "fußball live regionalliga", "football en direct", "voetbal live", "piłka nożna na żywo",
        "fotboll live", "fotball direkte", "canlı maç", "nogomet uživo", "fudbal uživo", "футбол прямой эфир",
        "كرة القدم بث مباشر", "sepak bola live", "bóng đá trực tiếp", "サッカー ライブ", "축구 생중계",
        "indian super league live", "i-league live", "isl live", "a-league live", "j league live", "k league live",
        "mls next pro live", "usl live", "nwsl live", "liga mx en vivo", "copa libertadores en vivo", "psl live south africa",
        "npfl live", "egyptian league live", "saudi league live", "college soccer live"
    };
    static final String[] SKIP = {
        "efootball", "e-football", "fifa 2", "fc 2", "fc2", "pes 20", "pes20", "simulation", "gameplay",
        "video game", "ps5", "xbox", "football manager", "fm2", "fm 2", "dream league", "dls", "prediction",
        "rocket league", "american football", "nfl", "college football", "ncaa", "high school football",
        "radio", "music", "lofi", "24/7", "24 7"
    };
    static final String COOKIE = "CONSENT=YES+cb; SOCS=CAI";

    static synchronized int scan(Context ctx) {
        JSONArray out = new JSONArray();
        Set<String> seen = new HashSet<>();
        java.util.List<String[]> qs = new java.util.ArrayList<>();
        try {
            JSONArray extra = new JSONArray(Prefs.get(ctx, "yt_extra", "[]"));
            for (int i = 0; i < extra.length() && i < 14; i++) {
                JSONObject x = extra.getJSONObject(i);
                qs.add(new String[]{x.optString("q"), x.optString("label")});
            }
        } catch (Exception ignored) { }
        for (String q : QUERIES) qs.add(new String[]{q, ""});
        for (String[] pair : qs) {
            String q = pair[0];
            String label = pair[1];
            try {
                String url = "https://www.youtube.com/results?search_query=" + URLEncoder.encode(q, "UTF-8") + "&sp=EgJAAQ%253D%253D&hl=en&gl=GB";
                String html = Net.get(url, COOKIE);
                int i = html.indexOf("ytInitialData = ");
                if (i < 0) i = html.indexOf("ytInitialData\"] = ");
                if (i < 0) continue;
                int s = html.indexOf('{', i);
                int e = html.indexOf(";</script>", s);
                if (s < 0 || e < 0) continue;
                JSONObject data = new JSONObject(html.substring(s, e));
                walk(data, out, seen, q, label);
            } catch (Exception ignored) { }
        }
        Prefs.put(ctx, "yt_live", out.toString());
        Prefs.put(ctx, "yt_time", String.valueOf(System.currentTimeMillis()));
        return out.length();
    }

    private static void walk(Object node, JSONArray out, Set<String> seen, String q, String label) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject vr = o.optJSONObject("videoRenderer");
            if (vr != null) consider(vr, out, seen, q, label);
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (k.equals("videoRenderer")) continue;
                walk(o.opt(k), out, seen, q, label);
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) walk(a.opt(i), out, seen, q, label);
        }
    }

    private static String text(JSONObject o) {
        if (o == null) return "";
        if (o.has("simpleText")) return o.optString("simpleText");
        JSONArray runs = o.optJSONArray("runs");
        if (runs == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) b.append(runs.optJSONObject(i).optString("text"));
        return b.toString();
    }

    private static void consider(JSONObject vr, JSONArray out, Set<String> seen, String q, String label) {
        String id = vr.optString("videoId");
        if (id.isEmpty() || seen.contains(id)) return;
        String raw = vr.toString();
        boolean live = raw.contains("BADGE_STYLE_TYPE_LIVE_NOW") || raw.contains("\"style\":\"LIVE\"");
        if (!live) return;
        String title = text(vr.optJSONObject("title"));
        String lower = title.toLowerCase(Locale.ROOT);
        for (String s : SKIP) if (lower.contains(s)) return;
        boolean footy = !label.isEmpty() || lower.matches(".*(football|soccer|futbol|fútbol|calcio|fussball|fußball|voetbal|futebol|futsal|piłka|fotboll|fotball|maç|nogomet|fudbal|футбол|كرة|sepak bola|bóng đá|サッカー|축구|ao vivo|na żywo|uživo|direkte|trực tiếp| vs | v | vs\\.|league|cup|fc |united|city|town|rovers|athletic|en vivo|direct|diretta).*");
        if (!footy) return;
        seen.add(id);
        try {
            JSONObject v = new JSONObject();
            v.put("id", id);
            v.put("title", title);
            v.put("channel", text(vr.optJSONObject("ownerText")));
            v.put("viewers", text(vr.optJSONObject("viewCountText")));
            v.put("watchalong", lower.contains("watchalong") || lower.contains("watch along") || lower.contains("reaction") || lower.contains("audio only"));
            v.put("q", q);
            v.put("match", label);
            out.put(v);
        } catch (Exception ignored) { }
    }
}
