package uk.lillystone.cadairtrails;

import java.util.Locale;

/**
 * Follows a route from GPS fixes and decides what to say and when to buzz.
 * Plain Java with no Android in it, so it can be tested on a computer (tools/EngineTest.java).
 *
 * The plan is text: "name|minutes|gapMetres|pathGapStart" on line 1, "lat,lon,metres;" points on line 2,
 * then one line per turn: "metres|kind|short text|spoken text".
 */
final class Engine {
    static final int NONE = 0, RIGHT = 1, LEFT = 2, AHEAD = 3, ALERT = 4, ARRIVED = 5;

    static final class Turn { double s; String kind, text, speech; boolean far, near; }
    static final class Out {
        double left, toTurn = -1, off;
        String kind = "straight", text = "Follow the path", say;
        int buzz = NONE;
        boolean wake, offRoute, wrongWay, arrived, weak;
    }

    final String name;
    final double minutes, len;
    private final double gap, k;
    private final double[] x, y, s;
    final Turn[] turns;
    private double along = -1, best = 0;
    private int offCount, backCount;
    private long offSaid, backSaid;
    private boolean arrived, wasOff, began;

    Engine(String plan) {
        String[] l = plan.split("\n");
        String[] h = l[0].split("\\|");
        name = h[0]; minutes = Double.parseDouble(h[1]); gap = Double.parseDouble(h[2]);
        String[] p = l[1].split(";");
        x = new double[p.length]; y = new double[p.length]; s = new double[p.length];
        k = Math.cos(Math.toRadians(Double.parseDouble(p[0].split(",")[0]))) * 111320;
        for (int i = 0; i < p.length; i++) {
            String[] q = p[i].split(",");
            y[i] = Double.parseDouble(q[0]) * 111320; x[i] = Double.parseDouble(q[1]) * k; s[i] = Double.parseDouble(q[2]);
        }
        len = s[s.length - 1];
        turns = new Turn[l.length - 2];
        for (int i = 2; i < l.length; i++) {
            String[] q = l[i].split("\\|");
            Turn t = turns[i - 2] = new Turn();
            t.s = Double.parseDouble(q[0]); t.kind = q[1]; t.text = q[2]; t.speech = q[3];
        }
    }

    Out update(double lat, double lon, double acc, long now) {
        Out o = new Out();
        double px = lon * k, py = lat * 111320, bs = 1e18, d = 0, at = 0, bx = 0, by = 0;
        for (int i = 0; i < x.length - 1; i++) {
            double dx = x[i + 1] - x[i], dy = y[i + 1] - y[i], q = dx * dx + dy * dy;
            double t = q == 0 ? 0 : Math.max(0, Math.min(1, ((px - x[i]) * dx + (py - y[i]) * dy) / q));
            double cx = x[i] + t * dx, cy = y[i] + t * dy, e = Math.hypot(px - cx, py - cy), a = s[i] + t * (s[i + 1] - s[i]);
            // Where a route crosses or doubles back on itself, prefer the part near where we were.
            double cost = e + (along < 0 ? a * .0005 : Math.min(60, Math.abs(a - along) * .05));
            if (cost < bs) { bs = cost; d = e; at = a; bx = cx; by = cy; }
        }
        o.off = d; o.left = len - at; o.weak = acc > 60;
        if (o.weak) { o.text = "Weak GPS signal"; return o; }
        along = at;

        boolean off = d > Math.max(40, acc * 1.5);
        offCount = off ? offCount + 1 : 0;
        o.offRoute = offCount >= 3;
        if (o.offRoute) {
            o.kind = "off"; o.text = "Off route by " + dist(d);
            if (!wasOff || now - offSaid > 60000) {
                boolean start = !began;
                o.say = start ? "The route starts " + spoken(d) + " to your " + compass(bx - px, by - py) + "."
                    : "You are off the route. The path is " + spoken(d) + " to your " + compass(bx - px, by - py) + ". Check for cliffs before you cross.";
                o.buzz = start ? AHEAD : ALERT; o.wake = true; offSaid = now;
            }
            wasOff = true;
            return o;
        }
        if (off) return o;
        if (wasOff) { wasOff = false; if (began) { o.say = "Back on the route."; o.buzz = AHEAD; } best = at; }
        if (!began) { began = true; best = at; o.say = "Following the route to " + name + "."; }

        // Walking back along the route
        if (at > best) { best = at; backCount = 0; }
        else if (best - at > 45) {
            backCount++;
            o.wrongWay = backCount >= 2;
            if (o.wrongWay) {
                o.kind = "uturn"; o.text = "Wrong way. Turn round";
                if (now - backSaid > 60000) { o.say = "You are walking away from " + name + ". Turn round."; o.buzz = ALERT; o.wake = true; backSaid = now; }
                // They mean it: start judging from here so the warning does not go on for ever.
                if (best - at > 300) { best = at; backCount = 0; for (Turn t : turns) if (t.s > at) { t.far = false; t.near = false; } }
                return o;
            }
        }

        if (o.left < 25 && (arrived || best > len * .5)) {
            o.arrived = true; o.kind = "arrive";
            o.text = gap > 30 ? "End of the path" : "You have arrived";
            if (!arrived) {
                arrived = true; o.buzz = ARRIVED; o.wake = true;
                o.say = gap > 30 ? "This is the end of the path. " + name + " is " + spoken(gap) + " further on. Take care if you leave the path."
                    : "You have arrived at " + name + ".";
            }
            return o;
        }
        for (Turn t : turns) {
            double g = t.s - at;
            if (g < -8) continue;
            o.toTurn = Math.max(0, g); o.kind = t.kind; o.text = t.text;
            double near = Math.max(22, Math.min(35, acc + 14));
            if (g <= near && !t.near) {
                t.near = t.far = true; o.wake = true; o.say = t.speech + " now.";
                o.buzz = t.kind.contains("left") ? LEFT : t.kind.contains("right") ? RIGHT : AHEAD;
            } else if (g <= 110 && !t.far) {
                t.far = true;
                if (g > near + 25) { o.wake = true; o.say = "In " + spoken(g) + ", " + t.speech.substring(0, 1).toLowerCase(Locale.UK) + t.speech.substring(1) + "."; }
            }
            break;
        }
        if (o.toTurn < 0) { o.toTurn = o.left; o.kind = "arrive"; o.text = "To " + name; }
        return o;
    }

    static String dist(double m) { return m < 95 ? Math.max(5, Math.round(m / 5) * 5) + " m" : m < 950 ? Math.round(m / 10) * 10 + " m" : String.format(Locale.UK, "%.1f km", m / 1000); }
    static String spoken(double m) {
        if (m < 950) return Math.max(10, Math.round(m / 10) * 10) + " metres";
        return String.format(Locale.UK, "%.1f", m / 1000).replace(".0", "") + " kilometres";
    }
    private static String compass(double dx, double dy) {
        String[] n = {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"};
        return n[(int) Math.round((Math.toDegrees(Math.atan2(dx, dy)) + 360) % 360 / 45) % 8];
    }
}
