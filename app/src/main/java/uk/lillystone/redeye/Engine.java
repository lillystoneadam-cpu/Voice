package uk.lillystone.redeye;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

/**
 * Listens to the room. Plain Java with no Android in it, so it can be tested on a computer (see tools/EngineTest.java).
 * Feed it 16 kHz stereo in blocks of 1024 samples. It finds separate sounds above the room's own background,
 * works out which ones are a regular breathing-paced run (snoring), and names the rest.
 */
public class Engine {
    public static final int RATE = 16000, N = 1024;
    static final double FRAME_MS = 1000.0 * N / RATE;
    static final int MAXLAG = 8;                       // the S22's mics are about 14 cm apart: 6.5 samples at 16 kHz

    /** One sound, from when it rises above the room to when it falls back. */
    static class Seg {
        long t0, t1; int frames;
        double peak = -200, abs = -200, attack, low, mid, high, centroid, flat, voicing, f0, itd, ild;
        int run = 1; double period; boolean snore; Seg prev;
        double[] cr = new double[N / 2], ci = new double[N / 2]; double pl, pr;
        double[] f0s = new double[64]; int nf0;
        double dur() { return (t1 - t0) / 1000.0; }
        double[] vec() { return new double[]{abs, Math.log(centroid), logit(low), logit(high), itd, ild, voicing}; }
    }
    static double logit(double p) { p = Math.min(.98, Math.max(.02, p)); return Math.log(p / (1 - p)); }

    public static class Event {
        public String type; public long t0, t1; public double peak; public int count = 1;
        public double[] vec; public List<long[]> pauses = new ArrayList<>(); public double period; public boolean fresh = true;
        double clipPeak = -200; long clipAt;
    }
    public interface Sink {
        /** Something worth keeping. For snoring this is called when the run opens, with done=false, then again when it ends. */
        void event(Event e, boolean done);
        /** Ask for the audio between two times to be saved against this event. */
        void clip(Event e, long from, long to);
    }
    public static class Minute { public double sum; public int n; public double floor, peak; public int moves; public double snoreSec; public int dead; public int frames; }

    private final Sink sink;
    private final double[] win = new double[N], re = new double[N], im = new double[N], pw = new double[N / 2], ar = new double[N], ai = new double[N];
    private final double[] hist = new double[360]; private int hn, hi, tick; private double floor = -60; private double last = -200;
    private Seg cur; private int below, warm;
    private final List<Seg> recent = new ArrayList<>();
    private final List<Event> open = new ArrayList<>();
    private Event group;
    private Minute minute = new Minute();
    private double stereoDiff, stereoAll;

    public Engine(Sink s) { sink = s; for (int i = 0; i < N; i++) win[i] = .5 - .5 * Math.cos(2 * Math.PI * i / N); }

    public double floor() { return floor; }
    public double level() { return last; }
    /** True once the two channels have proved to be different microphones rather than one copied twice. */
    public boolean stereo() { return stereoAll > 0 && stereoDiff / stereoAll > 1e-4; }
    public Minute takeMinute() { Minute m = minute; m.floor = floor; minute = new Minute(); return m; }

    public void process(short[] l, short[] r, long t) {
        boolean dead = true;
        for (int i = 0; i < N; i++) {
            if (l[i] != 0 || r[i] != 0) dead = false;
            double a = l[i] / 32768.0, b = r[i] / 32768.0;
            stereoDiff += (a - b) * (a - b); stereoAll += a * a + b * b;
            re[i] = a * win[i]; im[i] = b * win[i];
        }
        minute.frames++;
        if (dead) { minute.dead++; if (cur != null) close(t); flush(t); return; }   // another app has the mic
        fft(re, im);
        double tot = 0, low = 0, mid = 0, high = 0, cen = 0, lg = 0, pl = 0, pr = 0; int bins = 0;
        double[] cr = new double[N / 2], ci = new double[N / 2];
        for (int k = 5; k < 448; k++) {                 // 78 Hz to 7 kHz
            int m = N - k;
            double lr = (re[k] + re[m]) / 2, li = (im[k] - im[m]) / 2, rr = (im[k] + im[m]) / 2, ri = (re[m] - re[k]) / 2;
            double a = lr * lr + li * li, b = rr * rr + ri * ri, p = (a + b) / 2 + 1e-16;
            pw[k] = p; tot += p; pl += a; pr += b; cen += p * k; lg += Math.log(p); bins++;
            double hz = k * (double) RATE / N;
            if (hz < 500) low += p; else if (hz < 1500) mid += p; else high += p;
            if (hz < 3500) { cr[k] = lr * rr + li * ri; ci[k] = li * rr - lr * ri; }
        }
        double db = 10 * Math.log10(tot / (N * N * .375 / 2) + 1e-14);
        double rise = db - last; last = db;
        if (++tick % 4 == 0) {
            hist[hi] = db; hi = (hi + 1) % hist.length; if (hn < hist.length) hn++;
            if (tick % 16 == 0) { double[] s = Arrays.copyOf(hist, hn); Arrays.sort(s); floor = Math.max(-100, s[(int) (hn * .2)]); }
        }
        minute.sum += db; minute.n++; minute.peak = Math.max(minute.peak, db - floor);
        if (++warm < 48) return;                        // three seconds to learn the room
        double over = db - floor;
        if (cur == null && over > 7) { cur = new Seg(); cur.t0 = t; cur.attack = rise; below = 0; }
        if (cur != null) {
            if (over > 4.5) {
                below = 0; Seg s = cur; s.frames++; s.t1 = t + (long) FRAME_MS;
                s.peak = Math.max(s.peak, over); s.abs = Math.max(s.abs, db); s.attack = Math.max(s.attack, rise);
                double w = Math.min(1, over / 20);
                s.low += low / tot; s.mid += mid / tot; s.high += high / tot; s.centroid += cen / tot * RATE / N;
                s.flat += Math.exp(lg / bins) / (tot / bins); s.pl += pl; s.pr += pr;
                for (int k = 6; k < 224; k++) { double g = Math.hypot(cr[k], ci[k]) + 1e-18; s.cr[k] += w * cr[k] / g; s.ci[k] += w * ci[k] / g; }
                double[] v = pitch(); s.voicing += v[0]; if (v[0] > .5 && s.nf0 < 64) s.f0s[s.nf0++] = v[1];
                if (s.dur() > 12) close(t);
            } else if (++below > 4) close(t);
        }
        flush(t);
    }

    /** Autocorrelation from the power spectrum: how voiced the frame is, and at what pitch. */
    private double[] pitch() {
        Arrays.fill(ar, 0); Arrays.fill(ai, 0);
        for (int k = 5; k < 256; k++) { ar[k] = pw[k]; ar[N - k] = pw[k]; }
        fft(ar, ai);
        double best = 0; int at = 0; boolean dipped = false;
        for (int lag = 10; lag < 230; lag++) {
            double v = ar[lag] / ar[0]; if (v < .3) dipped = true;
            // the window tapers the autocorrelation, so lift longer lags back up a little
            v *= 1 + lag / 900.0;
            if (dipped && v > best * 1.08) { best = v; at = lag; }
        }
        return new double[]{best, at == 0 ? 0 : RATE / (double) at};
    }

    private void close(long t) {
        Seg s = cur; cur = null; below = 0;
        if (s == null || s.frames < 1) return;
        double n = s.frames; s.low /= n; s.mid /= n; s.high /= n; s.centroid /= n; s.flat /= n; s.voicing /= n;
        if (s.nf0 > 0) { double[] f = Arrays.copyOf(s.f0s, s.nf0); Arrays.sort(f); s.f0 = f[s.nf0 / 2]; }
        s.ild = 10 * Math.log10((s.pl + 1e-15) / (s.pr + 1e-15));
        double best = -1e9;
        for (int q = -MAXLAG * 8; q <= MAXLAG * 8; q++) {
            double tau = q / 8.0, sum = 0;
            for (int k = 6; k < 224; k++) { double a = 2 * Math.PI * k * tau / N; sum += s.cr[k] * Math.cos(a) - s.ci[k] * Math.sin(a); }
            if (sum > best) { best = sum; s.itd = tau; }
        }
        s.cr = s.ci = null; s.f0s = null;
        link(s); recent.add(s);
    }

    static double unlike(Seg a, Seg b) {
        double d = Math.abs(Math.log(a.centroid / b.centroid)) / .35 + Math.abs(logit(a.low) - logit(b.low)) / 1.3
                + Math.abs(a.abs - b.abs) / 9 + Math.abs(Math.log(a.dur() / b.dur())) / .7
                + Math.abs(a.itd - b.itd) / 3 + Math.abs(a.ild - b.ild) / 5;
        // a snore keeps its pitch from breath to breath; a voice wanders
        if (a.voicing > .5 && b.voicing > .5 && a.f0 > 0 && b.f0 > 0) d += Math.abs(Math.log(a.f0 / b.f0)) / .09;
        return d / 6;
    }
    static boolean breathy(Seg s) { return s.dur() >= .32 && s.dur() <= 3.6 && s.centroid < 2600 && !(s.voicing > .6 && s.f0 > 330); }

    /** Snoring is the same sound coming back at breathing pace. Find the run this sound continues, if any. */
    private void link(Seg s) {
        if (!breathy(s)) return;
        for (Seg p : recent) {
            if (!breathy(p)) continue;
            double d = (s.t0 - p.t0) / 1000.0;
            if (d < 2 || d > 8 || unlike(p, s) > .62) continue;
            boolean steady = p.period == 0 || Math.abs(d - p.period) / p.period < .32;
            int run = steady ? p.run + 1 : 2;
            if (run > s.run || (run == s.run && s.prev != null && unlike(p, s) < unlike(s.prev, s))) { s.run = run; s.prev = p; s.period = steady && p.period > 0 ? .6 * p.period + .4 * d : d; }
        }
        if (s.run < 4 || s.peak < 9 || (tonal(s) && !lone(s))) return;
        double pk = 0; Seg q = s; for (int i = 0; i < 4 && q != null; i++, q = q.prev) pk += q.peak / 4;
        if (pk < 10) return;                             // audible breathing, not snoring
        if (!s.prev.snore) { List<Seg> late = new ArrayList<>(); for (q = s.prev; q != null && !q.snore; q = q.prev) late.add(0, q); for (Seg x : late) { x.snore = true; join(x, false); } }
        s.snore = true; join(s, true);
    }

    static boolean tonal(Seg s) { return s.voicing > .55 && s.f0 >= 80; }

    /** A snore with a clear note could be a voice. Believe it only as a long, even run with little else voiced in between. */
    private boolean lone(Seg s) {
        if (s.run < 7) return false;
        Seg q = s; int n = 1; double lo = 99, hi = 0; List<Seg> mine = new ArrayList<>(); mine.add(s);
        while (q.prev != null && n < 7) { double d = (q.t0 - q.prev.t0) / 1000.0; lo = Math.min(lo, d); hi = Math.max(hi, d); q = q.prev; mine.add(q); n++; }
        if (n < 7 || hi / lo > 1.45) return false;
        int others = 0; for (Seg o : recent) if (o.t0 > q.t0 && tonal(o) && !mine.contains(o) && o.peak > s.peak - 10) others++;
        return others <= 1;
    }

    private static double[] mix(double[] a, double[] b, double w) { double[] o = new double[a.length]; for (int i = 0; i < a.length; i++) o[i] = a[i] * (1 - w) + b[i] * w; return o; }

    private void join(Seg s, boolean live) {
        minute.snoreSec += s.period > 0 ? Math.min(8, s.period) : 4;
        double[] v = s.vec(); Event e = null; double bd = .75;
        for (Event o : open) {
            double d = (Math.abs(o.vec[0] - v[0]) / 9 + Math.abs(o.vec[1] - v[1]) / .4 + Math.abs(o.vec[2] - v[2]) / 1.4 + Math.abs(o.vec[4] - v[4]) / 3 + Math.abs(o.vec[5] - v[5]) / 5) / 5;
            if (d < bd) { bd = d; e = o; }
        }
        if (e == null) {
            e = new Event(); e.type = "snore"; e.t0 = s.t0; e.t1 = s.t1; e.vec = v; e.peak = s.peak; e.count = 1; e.period = s.period; open.add(e);
        } else {
            if (s.t0 < e.t0) e.t0 = s.t0;
            // a silence of ten seconds or more with steady snoring either side
            long gap = s.t0 - e.t1;
            if (gap >= 10000 && gap <= 60000 && e.count >= 5) e.pauses.add(new long[]{e.t1, gap});
            e.t1 = Math.max(e.t1, s.t1); e.count++; e.vec = mix(e.vec, v, Math.max(.05, 1.0 / e.count)); e.peak = Math.max(e.peak, s.peak);
            if (s.period > 0) e.period = e.period > 0 ? .9 * e.period + .1 * s.period : s.period;
        }
        if (live) {
            if (e.fresh) { e.fresh = false; sink.event(e, false); }
            if (s.peak > e.clipPeak + (e.clipAt == 0 ? 0 : 4) && s.t1 - e.clipAt > 12000) { e.clipPeak = s.peak; e.clipAt = s.t1; sink.clip(e, Math.max(s.t1 - 16000, e.t0 - 1000), s.t1 + 300); }
        }
    }

    static String name(Seg s) {
        double d = s.dur();
        if (s.voicing > .58 && s.f0 > 330 && d < 2.5) return "pet";
        if (s.peak >= 14 && d <= .3 && s.centroid < 700) return "thud";
        if (s.voicing > .55 && s.f0 >= 80 && d >= .15) return "voice";
        if (s.peak >= 18 && s.attack > 12 && d >= .12 && d <= .75 && s.centroid > 700) return "cough";
        if (s.high > .3 && d >= .25) return "move";
        return "noise";
    }

    private void flush(long t) {
        for (Iterator<Seg> it = recent.iterator(); it.hasNext(); ) {
            Seg s = it.next();
            if (t - s.t1 < 36000) break;
            it.remove(); s.prev = null; if (!s.snore) other(s);
        }
        for (Iterator<Event> it = open.iterator(); it.hasNext(); ) { Event e = it.next(); if (t - e.t1 > 65000) { it.remove(); if (!e.fresh) sink.event(e, true); } }
        if (group != null && t - group.t1 > 50000) endGroup();
    }

    /** Everything that wasn't snoring. Sounds of one kind close together count as one. */
    private void other(Seg s) {
        String k = name(s);
        if (k.equals("move")) minute.moves++;
        if (s.peak < (k.equals("move") ? 12 : 14)) return;
        if (group != null && (s.t0 - group.t1 > 9000 || !group.type.equals(k) || s.t1 - group.t0 > 120000)) endGroup();
        if (group == null) { group = new Event(); group.type = k; group.t0 = s.t0; group.vec = s.vec(); group.count = 0; }
        group.t1 = s.t1; group.count++; if (s.peak > group.peak) { group.peak = s.peak; group.vec = s.vec(); }
    }
    private void endGroup() {
        Event g = group; group = null;
        sink.event(g, true); sink.clip(g, g.t0 - 1000, Math.min(g.t1 + 1200, g.t0 + 11000));
    }

    public void finish(long t) {
        if (cur != null) close(t);
        for (Seg s : recent) if (!s.snore) other(s);
        recent.clear(); if (group != null) endGroup();
        for (Event e : open) if (!e.fresh) sink.event(e, true);
        open.clear();
    }

    /**
     * Who does this sound match? Each example is one sound the user has already put a name to.
     * Returns {index of best label, confidence 0..1}, or index -1 when nothing fits.
     */
    static final double[] SCALE = {6, .3, 1, 1, 1.2, 2.5, .2};
    public static double distance(double[] a, double[] b) {
        double s = 0; for (int i = 0; i < SCALE.length; i++) { double d = (a[i] - b[i]) / SCALE[i]; s += Math.min(9, d * d); }
        return Math.sqrt(s / SCALE.length);
    }
    public static double[] who(double[] v, List<double[]> examples, List<Integer> labels) {
        double[] near = new double[8]; Arrays.fill(near, 9);
        for (int i = 0; i < examples.size(); i++) near[labels.get(i)] = Math.min(near[labels.get(i)], distance(v, examples.get(i)));
        int b = 0; for (int i = 1; i < 8; i++) if (near[i] < near[b]) b = i;
        double second = 9; for (int i = 0; i < 8; i++) if (i != b) second = Math.min(second, near[i]);
        if (near[b] > 1.5) return new double[]{-1, 0};
        double c = Math.min(1, (second - near[b]) / (near[b] + .4)) * Math.max(0, 1 - near[b] / 2);
        return c < .12 ? new double[]{-1, c} : new double[]{b, c};
    }

    static void fft(double[] a, double[] b) {
        int n = a.length;
        for (int i = 1, j = 0; i < n; i++) { int bit = n >> 1; for (; (j & bit) != 0; bit >>= 1) j ^= bit; j ^= bit; if (i < j) { double x = a[i]; a[i] = a[j]; a[j] = x; x = b[i]; b[i] = b[j]; b[j] = x; } }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len, wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) { double cr = 1, ci = 0; for (int k = 0; k < len / 2; k++) {
                int p = i + k, q = p + len / 2; double x = a[q] * cr - b[q] * ci, y = a[q] * ci + b[q] * cr;
                a[q] = a[p] - x; b[q] = b[p] - y; a[p] += x; b[p] += y; double c = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = c; } }
        }
    }
}
