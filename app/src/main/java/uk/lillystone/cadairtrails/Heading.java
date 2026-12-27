package uk.lillystone.cadairtrails;

/** Works out which way the phone is facing, whether it is held upright, tilted or nearly flat. */
final class Heading {
    /**
     * @param m Android rotation matrix (phone axes to east, north, up)
     * @param rotation how the screen is turned: 0 to 3, as Display.getRotation()
     * @return direction in degrees from true north, and how far the back of the phone points above level
     */
    static double[] of(float[] m, int rotation, double declination) {
        int col = rotation % 2 == 0 ? 1 : 0;                      // the axis that points up the screen
        double sign = rotation == 0 || rotation == 3 ? 1 : -1;
        // Up the screen gives the direction when flat, out of the back gives it when upright. Their sum works for both.
        double e = sign * m[col] - m[2], n = sign * m[col + 3] - m[5];
        return new double[]{(Math.toDegrees(Math.atan2(e, n)) + declination + 720) % 360, Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, -m[8]))))};
    }
}
