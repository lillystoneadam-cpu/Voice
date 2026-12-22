package uk.lillystone.redeye;
import java.util.*;
/** Plays made-up nights to the engine and checks what it reports. Run: see .github/workflows/build.yml */
public class EngineTest {
    static Random R = new Random(7); static int fails = 0;
    static double[][] room(double sec, double db) { int n = (int) (sec * 16000); double[][] x = new double[2][n]; double g = Math.pow(10, db / 20); double a = 0, b = 0;
        for (int i = 0; i < n; i++) { a = .7 * a + g * R.nextGaussian(); b = .7 * b + g * R.nextGaussian(); x[0][i] = a * .7; x[1][i] = b * .7; } return x; }
    /** add a mono source with a delay (samples) and level per side */
    static void add(double[][] x, double at, double[] s, double itd, double ild) {
        double gl = Math.pow(10, ild / 40), gr = 1 / gl; int o = (int) (at * 16000);
        for (int i = 2; i < s.length - 12; i++) { int p = o + i; if (p < 10 || p >= x[0].length - 10) continue; x[0][p] += gl * s[i];
            double q = i - itd; int k = (int) Math.floor(q); double f = q - k; if (k >= 0 && k + 1 < s.length) x[1][p] += gr * (s[k] * (1 - f) + s[k + 1] * f); } }
    static double env(double t, double d) { return Math.pow(Math.sin(Math.PI * Math.min(1, Math.max(0, t / d))), .6); }
    static double[] snore(double d, double f, double amp, double tone) { int n = (int) (d * 16000); double[] s = new double[n]; double lp = 0, ph = 0;
        for (int i = 0; i < n; i++) { double t = i / 16000.0; ph += f * (1 + .05 * R.nextGaussian()) / 16000; double pulse = Math.pow(Math.max(0, Math.cos(2 * Math.PI * ph)), 6);
            lp += tone * (R.nextGaussian() - lp); s[i] = amp * env(t, d) * (lp * (.3 + pulse) + .4 * pulse * Math.sin(2 * Math.PI * 300 * t)); } return s; }
    static double[] voiced(double d, double f0, double f1, double amp) { int n = (int) (d * 16000); double[] s = new double[n]; double ph = 0;
        for (int i = 0; i < n; i++) { double t = i / 16000.0; ph += (f0 + (f1 - f0) * t / d) / 16000; double v = 0; for (int h = 1; h < 9; h++) v += Math.sin(2 * Math.PI * ph * h) / h; s[i] = amp * env(t, d) * v; } return s; }
    static double[] noise(double d, double amp, boolean hp, double decay) { int n = (int) (d * 16000); double[] s = new double[n]; double lp = 0;
        for (int i = 0; i < n; i++) { double w = R.nextGaussian(); lp += .5 * (w - lp); double t = i / 16000.0; s[i] = amp * (hp ? w - lp : w) * (decay > 0 ? Math.exp(-t / decay) : env(t, d)); } return s; }
    static class Out { List<Engine.Event> ev = new ArrayList<>(); int clips; Engine en; int moves;
        int n(String k) { int c = 0; for (Engine.Event e : ev) if (e.type.equals(k)) c++; return c; }
        double secs(String k) { double c = 0; for (Engine.Event e : ev) if (e.type.equals(k)) c += (e.t1 - e.t0) / 1000.0; return c; } public String toString() { StringBuilder b = new StringBuilder(); for (Engine.Event e : ev) b.append(String.format(" %s@%.0fs+%.0fs x%d pk%.0f itd%.1f p%d", e.type, e.t0 / 1000., (e.t1 - e.t0) / 1000., e.count, e.peak, e.vec[4], e.pauses.size())); return b.toString(); } }
    static Out run(double[][] x) { Out o = new Out(); o.en = new Engine(new Engine.Sink() { public void event(Engine.Event e, boolean done) { if (done) o.ev.add(e); } public void clip(Engine.Event e, long a, long b) { o.clips++; if (b <= a) throw new RuntimeException("empty clip"); } });
        short[] l = new short[1024], r = new short[1024]; int n = x[0].length / 1024;
        for (int i = 0; i < n; i++) { for (int j = 0; j < 1024; j++) { l[j] = (short) Math.max(-32768, Math.min(32767, 32768 * x[0][i * 1024 + j])); r[j] = (short) Math.max(-32768, Math.min(32767, 32768 * x[1][i * 1024 + j])); } o.en.process(l, r, i * 64L); }
        o.en.finish(n * 64L); o.moves = o.en.takeMinute().moves; return o; }
    static void ok(String what, boolean b, Out o) { System.out.println((b ? "ok    " : "FAIL  ") + what + (b && !V ? "" : "  ->" + o)); if (!b) fails++; }
    static boolean V = false;
    static double j(double s) { return s * R.nextGaussian(); }
    public static void main(String[] a) {
        V = a.length > 0; double q = -62;
        Out o = run(room(600, q)); ok("silent room reports nothing", o.ev.isEmpty(), o);
        double[][] x = room(400, q); for (double t = 60; t < 300; t += 4 + j(.25)) add(x, t, snore(1.3 + j(.1), 70, .06, .12), 4, 4); Out me = run(x); ok("steady snoring, four minutes", me.n("snore") == 1 && me.secs("snore") > 200 && me.ev.size() == 1 && me.clips > 0, me);
        ok("direction is measured", Math.abs(Math.abs(me.ev.get(0).vec[4]) - 4) < .6, me);
        x = room(400, q); for (double t = 60; t < 300; t += 4.4 + j(.3)) { add(x, t, snore(1.2 + j(.1), 90, .03, .3), -3, -3); } Out her = run(x); ok("quieter snorer on the other side", her.n("snore") == 1 && her.secs("snore") > 200, her);
        x = room(500, q); for (double t = 60; t < 380; t += 4 + j(.2)) add(x, t, snore(1.3, 70, .06, .12), 4, 4); for (double t = 61.8; t < 380; t += 4.9 + j(.2)) add(x, t, snore(1.1, 95, .035, .35), -3, -3);
        o = run(x); ok("both at once: both heard", o.secs("snore") > 300, o);
        x = room(500, q); for (double t = 60; t < 180; t += 4 + j(.2)) add(x, t, snore(1.3, 70, .06, .12), 4, 4); for (double t = 204; t < 340; t += 4 + j(.2)) add(x, t, snore(1.3, 70, .06, .12), 4, 4);
        o = run(x); ok("a 20-second silence inside snoring is one pause", o.n("snore") == 1 && o.ev.get(0).pauses.size() == 1 && Math.abs(o.ev.get(0).pauses.get(0)[1] - 23500) < 3000, o);
        int asSnore = 0, asVoice = 0;
        for (int k = 0; k < 30; k++) { x = room(300, q); double base = 90 + R.nextDouble() * 130;
            for (double t = 40; t < 160; ) { double d = .25 + R.nextDouble() * 1.4; double f = base * (.85 + R.nextDouble() * .4); add(x, t, voiced(d, f, f * (.75 + R.nextDouble() * .5), .03), k % 3 - 1, 0); t += d + .15 + R.nextDouble() * (1 + k % 4); }
            o = run(x); if (o.secs("snore") > 0) asSnore++; if (o.n("voice") > 0) asVoice++; }
        ok("talking is talking, 30 conversations (" + asVoice + " heard as talking, " + asSnore + " with any snoring)", asVoice == 30 && asSnore <= 2, o);
        x = room(300, q); for (double t = 40; t < 240; t += 4.1 + j(.2)) add(x, t, voiced(1.2 + j(.08), 125 + j(3), 118 + j(3), .02), 3, 3); o = run(x); ok("a snore with a clear note is still snoring", o.secs("snore") > 150, o);
        x = room(300, q); for (int i = 0; i < 9; i++) add(x, 60 + i * .7 + (i / 3) * 2.2, voiced(.22, 620, 480, .06), 0, 0); o = run(x); ok("barking is the pet", o.n("pet") >= 1 && o.n("snore") == 0 && o.n("voice") == 0, o);
        x = room(300, q); add(x, 60, voiced(.9, 480, 620, .03), 0, 0); add(x, 75, voiced(.8, 520, 440, .03), 0, 0); o = run(x); ok("a meow is the pet", o.n("pet") == 2 && o.ev.size() == 2, o);
        x = room(300, q); add(x, 60, noise(.45, .15, false, .1), 0, 0); add(x, 61, noise(.45, .15, false, .1), 0, 0); o = run(x); ok("a cough", o.n("cough") == 1 && o.ev.size() == 1, o);
        x = room(300, q); for (double t : new double[]{50, 52.1, 58, 90, 93.5}) add(x, t, noise(1.1 + R.nextDouble(), .012, true, 0), 0, 0); o = run(x); ok("duvet rustle is movement", o.n("snore") == 0 && o.moves >= 4, o);
        x = room(700, q); double[] h = noise(500, .004, false, 0); add(x, 100, h, 0, 0); o = run(x); ok("heating coming on isn't snoring", o.n("snore") == 0 && o.ev.size() < 3, o);
        x = room(300, q); for (double t = 30; t < 280; t += 1) add(x, t, noise(.03, .05, false, .006), 0, 0); o = run(x); ok("a ticking clock isn't snoring", o.n("snore") == 0, o);
        x = room(400, q); for (double t = 60; t < 300; t += 4 + j(.2)) add(x, t, snore(1.3, 70, .0022, .3), 4, 4); o = run(x); ok("quiet breathing isn't snoring", o.n("snore") == 0, o);
        // who is it: teach one of each, then test fresh ones
        List<double[]> ex = Arrays.asList(me.ev.get(0).vec, her.ev.get(0).vec); List<Integer> lb = Arrays.asList(0, 1); int right = 0, unsure = 0;
        for (int i = 0; i < 20; i++) { boolean m = i % 2 == 0; x = room(130, q); double g = 1 + j(.2); for (double t = 20; t < 110; t += 4.2 + j(.25)) if (m) add(x, t, snore(1.3 + j(.1), 74, .055 * g, .14), 4 + j(.2), 3.5); else add(x, t, snore(1.2 + j(.1), 88, .03 * g, .28), -3 + j(.2), -3); o = run(x);
            if (o.n("snore") > 0) { double[] w = Engine.who(o.ev.get(0).vec, ex, lb); if (w[0] < 0) unsure++; else if (w[0] == (m ? 0 : 1)) right++; } }
        ok("tells two snorers apart (" + right + "/20 right, " + unsure + " unsure)", right >= 18, me);
        long t0 = System.nanoTime(); run(room(600, q)); System.out.printf("ten minutes of audio took %.1f s%n", (System.nanoTime() - t0) / 1e9);
        if (fails > 0) { System.out.println(fails + " failed"); System.exit(1); }
    }
}
