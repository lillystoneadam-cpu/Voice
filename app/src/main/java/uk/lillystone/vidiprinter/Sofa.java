package uk.lillystone.vidiprinter;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Non-league scores (codes "nl.<id>") from Sofascore's feed, reshaped into the ESPN scoreboard
 * layout GoalService already understands, so goal alerts work the same for every league.
 */
final class Sofa {
    private static final String API = "https://api.sofascore.com/api/v1/";
    private static String dayKey = "";
    private static JSONArray dayEvents = new JSONArray();
    private static long dayAt = 0;
    /** event id -> {score/status key, ESPN-style details} so incidents are only re-fetched when something changes */
    private static final Map<Long, Object[]> memo = new HashMap<>();

    private Sofa() { }

    static boolean handles(String code) { return code != null && code.startsWith("nl."); }

    private static synchronized JSONArray today() throws Exception {
        String key = new SimpleDateFormat("yyyy-MM-dd", Locale.UK).format(new Date());
        if (!key.equals(dayKey) || System.currentTimeMillis() - dayAt > 25_000L) {
            JSONObject r = new JSONObject(Net.get(API + "sport/football/scheduled-events/" + key, null));
            dayEvents = r.optJSONArray("events");
            if (dayEvents == null) dayEvents = new JSONArray();
            dayKey = key;
            dayAt = System.currentTimeMillis();
        }
        return dayEvents;
    }

    static JSONObject scoreboard(String code) throws Exception {
        long ut = Long.parseLong(code.substring(3));
        JSONArray all = today();
        JSONArray out = new JSONArray();
        String leagueName = "";
        for (int i = 0; i < all.length(); i++) {
            JSONObject e = all.getJSONObject(i);
            JSONObject t = e.optJSONObject("tournament");
            JSONObject u = t == null ? null : t.optJSONObject("uniqueTournament");
            if (u == null || u.optLong("id") != ut) continue;
            leagueName = u.optString("name", leagueName);
            out.put(event(e));
        }
        return new JSONObject()
                .put("leagues", new JSONArray().put(new JSONObject().put("name", leagueName)))
                .put("events", out);
    }

    private static JSONObject team(JSONObject t) throws Exception {
        String name = t.optString("name");
        String shortName = t.optString("shortName", name);
        String code = t.optString("nameCode", "");
        if (code.isEmpty()) code = shortName.length() > 3 ? shortName.substring(0, 3).toUpperCase(Locale.UK) : shortName.toUpperCase(Locale.UK);
        return new JSONObject().put("id", "s" + t.optLong("id")).put("displayName", name)
                .put("shortDisplayName", shortName).put("abbreviation", code)
                .put("logo", "https://api.sofascore.app/api/v1/team/" + t.optLong("id") + "/image");
    }

    private static String score(JSONObject s) {
        if (s == null) return "0";
        if (s.has("display")) return String.valueOf(s.optInt("display"));
        return String.valueOf(s.optInt("current"));
    }

    private static JSONObject event(JSONObject e) throws Exception {
        JSONObject status = e.optJSONObject("status");
        String type = status == null ? "" : status.optString("type");
        int code = status == null ? 0 : status.optInt("code");
        String state = "inprogress".equals(type) ? "in" : "finished".equals(type) ? "post" : "pre";
        String clock = "";
        if ("in".equals(state)) {
            if (code == 31) clock = "HT";
            else {
                JSONObject t = e.optJSONObject("time");
                long start = t == null ? 0 : t.optLong("currentPeriodStartTimestamp");
                if (start > 0) {
                    int base = code == 7 ? 45 : code == 41 ? 90 : code == 42 ? 105 : 0;
                    int cap = code == 7 ? 90 : code == 41 ? 105 : code == 42 ? 120 : 45;
                    int m = (int) Math.max(1, (System.currentTimeMillis() / 1000 - start) / 60 + 1 + base);
                    clock = m > cap ? cap + "'+" + (m - cap) + "'" : m + "'";
                }
            }
        }
        JSONObject home = team(e.getJSONObject("homeTeam")), away = team(e.getJSONObject("awayTeam"));
        JSONArray details = "pre".equals(state) ? new JSONArray() : details(e, home.optString("id"), away.optString("id"));
        JSONObject comp = new JSONObject()
                .put("competitors", new JSONArray()
                        .put(new JSONObject().put("homeAway", "home").put("team", home).put("score", "pre".equals(state) ? "" : score(e.optJSONObject("homeScore"))))
                        .put(new JSONObject().put("homeAway", "away").put("team", away).put("score", "pre".equals(state) ? "" : score(e.optJSONObject("awayScore")))))
                .put("details", details);
        return new JSONObject().put("id", "s" + e.optLong("id"))
                .put("status", new JSONObject().put("displayClock", clock)
                        .put("type", new JSONObject().put("state", state)))
                .put("competitions", new JSONArray().put(comp));
    }

    private static JSONArray details(JSONObject e, String homeId, String awayId) {
        long id = e.optLong("id");
        JSONObject st = e.optJSONObject("status");
        String type = st == null ? "" : st.optString("type");
        String key = score(e.optJSONObject("homeScore")) + "-" + score(e.optJSONObject("awayScore")) + "|" + type;
        synchronized (memo) {
            Object[] m = memo.get(id);
            if (m != null && key.equals(m[0])) return (JSONArray) m[1];
        }
        JSONArray out = new JSONArray();
        try {
            JSONObject r = new JSONObject(Net.get(API + "event/" + id + "/incidents", null));
            JSONArray inc = r.optJSONArray("incidents");
            if (inc != null) for (int i = inc.length() - 1; i >= 0; i--) {
                JSONObject x = inc.getJSONObject(i);
                if (!"goal".equals(x.optString("incidentType"))) continue;
                String cls = x.optString("incidentClass");
                if ("penaltyShootout".equals(cls)) continue;
                int added = x.optInt("addedTime", 0);
                String clock = x.optInt("time") + "'" + (added > 0 && added < 60 ? "+" + added + "'" : "");
                JSONObject p = x.optJSONObject("player");
                String name = p != null ? p.optString("name") : x.optString("playerName", "");
                out.put(new JSONObject().put("scoringPlay", true)
                        .put("ownGoal", "ownGoal".equals(cls)).put("penaltyKick", "penalty".equals(cls))
                        .put("clock", new JSONObject().put("displayValue", clock))
                        .put("team", new JSONObject().put("id", x.optBoolean("isHome") ? homeId : awayId))
                        .put("athletesInvolved", new JSONArray().put(new JSONObject().put("displayName", name))));
            }
        } catch (Exception ex) {
            synchronized (memo) {
                Object[] m = memo.get(id);
                return m != null ? (JSONArray) m[1] : out;
            }
        }
        synchronized (memo) {
            if (memo.size() > 800) memo.clear();
            memo.put(id, new Object[]{key, out});
        }
        return out;
    }
}
