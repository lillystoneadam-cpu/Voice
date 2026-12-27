package uk.lillystone.cadairtrails;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Walks pretend routes through the guidance engine. */
public class EngineTest {
    static final double LA = 52.70, LO = -3.90, K = Math.cos(Math.toRadians(LA)) * 111320;
    static double[][] P = {{0, 0}, {0, 300}, {200, 300}, {200, 600}};   // north, right turn, left turn
    static String plan(double gap) {
        StringBuilder b = new StringBuilder("Llyn Cau|20|" + gap + "|0\n"); double s = 0;
        for (int i = 0; i < P.length; i++) {
            if (i > 0) s += Math.hypot(P[i][0] - P[i - 1][0], P[i][1] - P[i - 1][1]);
            b.append(LA + P[i][1] / 111320).append(',').append(LO + P[i][0] / K).append(',').append(s).append(';');
        }
        return b + "\n300|right|Turn right|Turn right\n500|left|Turn left|Turn left";
    }
    static List<String> log = new ArrayList<>();
    static long t = 1000000;
    static Engine.Out go(Engine e, double x, double y, double acc) {
        Engine.Out o = e.update(LA + y / 111320, LO + x / K, acc, t += 2000);
        if (o.say != null) log.add(o.buzz + ":" + o.say);
        return o;
    }
    static void walk(Engine e, double x0, double y0, double x1, double y1, Random r, double noise) {
        double d = Math.hypot(x1 - x0, y1 - y0);
        for (double a = 0; a < d; a += 2.6) go(e, x0 + (x1 - x0) * a / d + r.nextGaussian() * noise, y0 + (y1 - y0) * a / d + r.nextGaussian() * noise, 8);
    }
    static void check(boolean ok, String what) { if (!ok) { System.out.println(what + " FAILED\n" + String.join("\n", log)); System.exit(1); } System.out.println("ok  " + what); }
    static long count(String s) { return log.stream().filter(l -> l.contains(s)).count(); }

    public static void main(String[] a) {
        for (int seed = 0; seed < 40; seed++) {
            log.clear(); Random r = new Random(seed); Engine e = new Engine(plan(0));
            walk(e, 0, 0, 0, 300, r, 5); walk(e, 0, 300, 200, 300, r, 5); walk(e, 200, 300, 200, 600, r, 5);
            for (int i = 0; i < 5; i++) go(e, 200, 600, 8);
            if (count("1:Turn right now") != 1 || count("2:Turn left now") != 1 || count("In ") != 2 || count("5:You have arrived") != 1 || log.size() != 6) check(false, "clean walk, seed " + seed);
        }
        check(true, "40 noisy walks: every turn called once early and once at the turn, no false alarms");
        log.clear(); Random r = new Random(1); Engine e = new Engine(plan(0));
        walk(e, 0, 0, 0, 300, r, 3); walk(e, 0, 300, 0, 420, r, 3);
        check(count("4:You are off the route") == 1 && log.get(log.size() - 1).contains("south"), "missed turn is caught, with the direction back");
        walk(e, 0, 420, 0, 300, r, 3); walk(e, 0, 300, 200, 300, r, 3);
        check(count("Back on the route") == 1 && count("Turn left now") == 1, "rejoins and carries on");
        log.clear(); e = new Engine(plan(0)); walk(e, 0, 0, 0, 200, r, 3); walk(e, 0, 200, 0, 60, r, 3);
        check(count("4:You are walking away") == 2, "walking the wrong way is caught, then repeated once a minute");
        log.clear(); e = new Engine(plan(0)); for (int i = 0; i < 20; i++) go(e, 400, 0, 120);
        check(log.isEmpty(), "poor GPS says nothing");
        log.clear(); e = new Engine(plan(0)); for (int i = 0; i < 6; i++) go(e, -300, 0, 8);
        check(count("The route starts 300 metres to your east") == 1, "starting away from the path");
        log.clear(); e = new Engine(plan(180)); walk(e, 0, 0, 0, 300, r, 3); walk(e, 0, 300, 200, 300, r, 3); walk(e, 200, 300, 200, 600, r, 3);
        check(count("end of the path. Llyn Cau is 180 metres further on") == 1, "path that stops short");
    }
}
