package org.telegram.ui.ProfileV2;

/**
 * The prototype's curves (Telegram-iOS {@code ProfileModel/ProfileCollapse.swift}, {@code ProfileCurve}).
 */
public final class ProfileCurve {

    private ProfileCurve() {
    }

    /** clamp((x − a)/(b − a), 0, 1). */
    public static double ramp(double x, double a, double b) {
        return Math.min(1.0, Math.max(0.0, (x - a) / (b - a)));
    }

    /** Smoothstep: x²(3 − 2x), on x clamped to 0…1. */
    public static double smooth(double x) {
        final double t = Math.min(1.0, Math.max(0.0, x));
        return t * t * (3.0 - 2.0 * t);
    }

    public static double mix(double a, double b, double t) {
        return a + (b - a) * t;
    }

    public static double clamp(double x, double lo, double hi) {
        return Math.min(Math.max(x, lo), hi);
    }
}
