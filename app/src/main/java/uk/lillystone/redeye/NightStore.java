package uk.lillystone.redeye;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Every night is a folder in the app's private storage: night.json plus its clips as WAV files. */
final class NightStore {
    static final String[] PEOPLE = {"you", "partner", "pet", "other"};
    static final Object LOCK = new Object();
    private NightStore() { }

    static File root(Context c) { File f = new File(c.getFilesDir(), "nights"); f.mkdirs(); return f; }
    static File dir(Context c, String id) { if (id == null || !id.matches("[0-9]{6,20}")) throw new IllegalArgumentException("bad night"); return new File(root(c), id); }
    static File clip(Context c, String id, int e) { return new File(dir(c, id), "c" + e + ".wav"); }

    static String text(File f) {
        try (InputStream in = new FileInputStream(f)) { ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[16384]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n); return o.toString("UTF-8"); }
        catch (Exception e) { return null; }
    }
    static boolean write(File f, String s) {
        File t = new File(f.getPath() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(t)) { o.write(s.getBytes("UTF-8")); o.getFD().sync(); } catch (Exception e) { return false; }
        return t.renameTo(f);
    }
    static JSONObject read(Context c, String id) { try { String s = text(new File(dir(c, id), "night.json")); return s == null ? null : new JSONObject(s); } catch (Exception e) { return null; } }
    static void save(Context c, JSONObject n) { File d = dir(c, n.optString("id")); d.mkdirs(); write(new File(d, "night.json"), n.toString()); }

    static List<String> ids(Context c) {
        String[] l = root(c).list(); List<String> o = new ArrayList<>(); if (l == null) return o; Arrays.sort(l);
        for (int i = l.length - 1; i >= 0; i--) if (l[i].matches("[0-9]{6,20}") && new File(root(c), l[i] + "/night.json").exists()) o.add(l[i]);
        return o;
    }
    /** The log: just enough of each night to list it and compare it. */
    static JSONArray list(Context c) throws Exception {
        JSONArray a = new JSONArray();
        synchronized (LOCK) { for (String id : ids(c)) {
            JSONObject side = null; File s = new File(dir(c, id), "sum.json"); String t = text(s); if (t != null) try { side = new JSONObject(t); } catch (Exception ignored) { }
            a.put(new JSONObject().put("id", id).put("sum", side == null ? JSONObject.NULL : side));
        } }
        return a;
    }
    static void delete(File f) { File[] k = f.listFiles(); if (k != null) for (File x : k) delete(x); f.delete(); }

    /** Old clips go after `nights` nights unless starred. The figures stay. */
    static void tidy(Context c, int nights) {
        synchronized (LOCK) { List<String> ids = ids(c); for (int i = nights; i < ids.size(); i++) try {
            JSONObject n = read(c, ids.get(i)); if (n == null) continue; JSONArray e = n.getJSONArray("e"); boolean ch = false;
            for (int j = 0; j < e.length(); j++) { JSONObject o = e.getJSONObject(j); if (o.optBoolean("clip") && !o.optBoolean("keep")) { clip(c, ids.get(i), o.getInt("id")).delete(); o.put("clip", false); ch = true; } }
            if (ch) save(c, n);
        } catch (Exception ignored) { } }
    }

    // ---- who made that noise ----
    private static File taught(Context c) { return new File(c.getFilesDir(), "taught.json"); }
    static JSONArray lessons(Context c) { try { String s = text(taught(c)); return s == null ? new JSONArray() : new JSONArray(s); } catch (Exception e) { return new JSONArray(); } }
    static double[] vec(JSONObject e) { JSONArray v = e.optJSONArray("vec"); if (v == null) return null; double[] o = new double[v.length()]; for (int i = 0; i < o.length; i++) o[i] = v.optDouble(i); return o; }

    static void guess(JSONObject e, JSONArray lessons) throws Exception {
        if (e.optBoolean("set")) return;
        String type = e.optString("type"); double[] v = vec(e); String who = ""; double conf = 0;
        if (v != null && (type.equals("snore") || type.equals("voice") || type.equals("cough"))) {
            List<double[]> ex = new ArrayList<>(); List<Integer> lb = new ArrayList<>();
            for (int i = 0; i < lessons.length(); i++) { JSONObject l = lessons.getJSONObject(i); if (!l.optString("type").equals(type)) continue; ex.add(vec(l)); lb.add(Arrays.asList(PEOPLE).indexOf(l.getString("who"))); }
            if (!ex.isEmpty()) { double[] w = Engine.who(v, ex, lb); if (w[0] >= 0) { who = PEOPLE[(int) w[0]]; conf = w[1]; } }
        } else if (type.equals("pet")) { who = "pet"; conf = .6; }
        e.put("who", who); e.put("conf", Math.round(conf * 100) / 100.0);
    }

    /** The user has said who it was. Remember the sound, then look again at everything still unnamed that night. */
    static JSONObject label(Context c, String id, int eid, String who) throws Exception {
        synchronized (LOCK) {
            JSONObject n = read(c, id); JSONArray es = n.getJSONArray("e"), old = lessons(c), all = new JSONArray(); String key = id + "/" + eid;
            for (int i = 0; i < old.length(); i++) if (!old.getJSONObject(i).optString("key").equals(key)) all.put(old.getJSONObject(i));
            while (all.length() > 150) all.remove(0);
            for (int i = 0; i < es.length(); i++) { JSONObject e = es.getJSONObject(i); if (e.getInt("id") != eid) continue;
                if (!Arrays.asList(PEOPLE).contains(who)) { e.put("set", false); continue; }
                e.put("who", who); e.put("set", true); e.put("conf", 1);
                if (e.has("vec")) all.put(new JSONObject().put("key", key).put("who", who).put("type", e.getString("type")).put("vec", e.getJSONArray("vec"))); }
            write(taught(c), all.toString());
            for (int i = 0; i < es.length(); i++) guess(es.getJSONObject(i), all);
            save(c, n); return n;
        }
    }

    /** Clips are lifted to a comfortable level, since a bedroom across a table is very quiet. */
    static boolean wav(File f, short[] s) {
        int pk = 1; for (short x : s) pk = Math.max(pk, Math.abs((int) x)); double g = Math.min(24, 23000.0 / pk);
        ByteBuffer b = ByteBuffer.allocate(44 + s.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + s.length * 2).put("WAVEfmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1).putInt(Engine.RATE).putInt(Engine.RATE * 2).putShort((short) 2).putShort((short) 16).put("data".getBytes()).putInt(s.length * 2);
        for (short x : s) b.putShort((short) (x * g));
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(b.array()); return true; } catch (Exception e) { return false; }
    }
    static JSONArray wave(File f, int bars) {
        JSONArray a = new JSONArray();
        try (InputStream in = new FileInputStream(f)) { byte[] d = new byte[(int) f.length()]; int n = 0, r; while (n < d.length && (r = in.read(d, n, d.length - n)) > 0) n += r;
            ByteBuffer b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN); int count = (n - 44) / 2, per = Math.max(1, count / bars);
            for (int i = 0; i < bars; i++) { int m = 0; for (int j = 0; j < per; j += 4) { int p = 44 + (i * per + j) * 2; if (p + 1 < n) m = Math.max(m, Math.abs((int) b.getShort(p))); } a.put(Math.round(m / 327.68)); }
        } catch (Exception ignored) { }
        return a;
    }
}
