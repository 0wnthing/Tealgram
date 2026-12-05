package org.telegram.ui.ProfileV2;

/**
 * A gift's orbit: a ring tilted towards the viewer, an ellipse on the screen. Its near half passes in front of the avatar
 * and below its middle, the far half behind it and above (Telegram-iOS {@code ProfileMotion/ProfileOrbit.swift},
 * {@code ProfileOrbitRing}). Lengths are in the orbit's points (iOS points; the view maps them to pixels).
 */
public final class ProfileOrbitRing {

    /** The major semi-axis, points. */
    public final double radius;
    /** The ring's plane against the view ray, degrees: 0 edge-on, 90 face-on. */
    public final double tilt;
    /** The ring's turn in the screen's plane, degrees. */
    public final double roll;
    /** A drop's radius at rest on this ring, points. */
    public final double size;

    private final double sinTilt, cosTilt, sinRoll, cosRoll;

    public ProfileOrbitRing(double radius, double tilt, double roll, double size) {
        this.radius = radius;
        this.tilt = tilt;
        this.roll = roll;
        this.size = size;
        final double t = tilt * Math.PI / 180.0;
        final double r = roll * Math.PI / 180.0;
        sinTilt = Math.sin(t);
        cosTilt = Math.cos(t);
        sinRoll = Math.sin(r);
        cosRoll = Math.cos(r);
    }

    /** Inner, middle, outer: they never cross, and their far halves go behind the avatar. */
    public static final ProfileOrbitRing[] ALL = new ProfileOrbitRing[] {
        new ProfileOrbitRing(96.0, 30.0, 14.0, 30.0),
        new ProfileOrbitRing(138.0, 26.0, -10.0, 26.0),
        new ProfileOrbitRing(176.0, 22.0, 6.0, 22.0)
    };

    private static final int[] RING_FOR_GIFT = new int[] { 1, 0, 2 };

    /**
     * The ring's index in {@link #ALL} for a gift: the first on the middle ring, the second inner, the third outer, then
     * around; gifts three apart share a ring, opposite each other.
     */
    public static int ringIndex(int giftIndex) {
        return RING_FOR_GIFT[((giftIndex % 3) + 3) % 3];
    }

    /** The ring's point at {@code angle} around (cx, cy), into {@code out}: nearest the viewer at π/2. */
    public void point(double angle, double cx, double cy, double[] out) {
        final double x = Math.cos(angle) * radius;
        final double y = Math.sin(angle) * radius * sinTilt;
        final double z = Math.sin(angle) * radius * cosTilt;
        out[0] = cx + (x * cosRoll - y * sinRoll);
        out[1] = cy + (x * sinRoll + y * cosRoll);
        out[2] = z;
    }

    /** The angle on the near half nearest to (px, py). */
    public double nearestFront(double px, double py, double cx, double cy) {
        double best = Math.PI / 2.0;
        double bestDistance = Double.POSITIVE_INFINITY;
        final double[] q = new double[3];
        for (int step = 0; step <= 72; step++) {
            final double a = Math.PI * (0.08 + 0.84 * step / 72.0);
            point(a, cx, cy, q);
            final double distance = Math.hypot(q[0] - px, q[1] - py);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = a;
            }
        }
        return best;
    }

    /** The tangent at {@code angle}: screen points per radian, into {@code out} (dx, dy). */
    public void tangent(double angle, double cx, double cy, double[] out) {
        final double[] ahead = new double[3];
        final double[] behind = new double[3];
        point(angle + 0.001, cx, cy, ahead);
        point(angle - 0.001, cx, cy, behind);
        out[0] = (ahead[0] - behind[0]) / 0.002;
        out[1] = (ahead[1] - behind[1]) / 0.002;
    }
}
