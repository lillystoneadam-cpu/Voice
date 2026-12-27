package uk.lillystone.cadairtrails;

/** Points a pretend phone in every direction at many tilts and checks the answer. */
public class HeadingTest {
    public static void main(String[] a) {
        double worst = 0; int n = 0;
        for (int rot = 0; rot < 4; rot++) for (int h = 0; h < 360; h += 15) for (int e = -90; e <= 30; e += 10) {
            double H = Math.toRadians(h), E = Math.toRadians(e);
            double[] back = {Math.sin(H) * Math.cos(E), Math.cos(H) * Math.cos(E), Math.sin(E)};
            double[] up = {-Math.sin(H) * Math.sin(E), -Math.cos(H) * Math.sin(E), Math.cos(E)};
            double[] z = {-back[0], -back[1], -back[2]};
            double[] right = {up[1] * z[2] - up[2] * z[1], up[2] * z[0] - up[0] * z[2], up[0] * z[1] - up[1] * z[0]};
            double[] x, y;                                         // phone axes for this screen rotation
            if (rot == 0) { x = right; y = up; } else if (rot == 1) { x = neg(up); y = right; } else if (rot == 2) { x = neg(right); y = neg(up); } else { x = up; y = neg(right); }
            float[] m = {(float) x[0], (float) y[0], (float) z[0], (float) x[1], (float) y[1], (float) z[1], (float) x[2], (float) y[2], (float) z[2]};
            double[] r = Heading.of(m, rot, 0);
            worst = Math.max(worst, Math.max(Math.abs(((r[0] - h) % 360 + 540) % 360 - 180), Math.abs(r[1] - e))); n++;
        }
        System.out.printf("%d phone positions, worst error %.3f degrees%n", n, worst);
        if (worst > .1) System.exit(1);
    }
    static double[] neg(double[] v) { return new double[]{-v[0], -v[1], -v[2]}; }
}
