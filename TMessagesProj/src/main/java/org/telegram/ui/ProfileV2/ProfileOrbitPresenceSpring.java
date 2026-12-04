package org.telegram.ui.ProfileV2;

/**
 * A gift's spring-in ({@link ProfileOrbit}'s presence spring: stiffness {@link ProfileOrbit#PRESENCE_STIFFNESS}, damping
 * {@link ProfileOrbit#PRESENCE_DAMPING}, mass 1) in closed form, from 0 at rest toward 1 (Telegram-iOS
 * {@code ProfileOrbitPresenceSpring}).
 */
public final class ProfileOrbitPresenceSpring {

    private ProfileOrbitPresenceSpring() {
    }

    private static double omega0() {
        return Math.sqrt(ProfileOrbit.PRESENCE_STIFFNESS);
    }

    private static double decayRate() {
        return ProfileOrbit.PRESENCE_DAMPING * 0.5;
    }

    private static double omegaD() {
        final double a = decayRate();
        final double w0 = omega0();
        return Math.sqrt(w0 * w0 - a * a);
    }

    /** The value {@code t} seconds in: 1 − e^(−αt)·(cos ωd·t + α/ωd · sin ωd·t). */
    public static double value(double t) {
        t = Math.max(0.0, t);
        final double a = decayRate();
        final double wd = omegaD();
        return 1.0 - Math.exp(-a * t) * (Math.cos(wd * t) + a / wd * Math.sin(wd * t));
    }

    /** The velocity {@code t} seconds in: e^(−αt)·ω0²/ωd · sin ωd·t. */
    public static double velocity(double t) {
        t = Math.max(0.0, t);
        final double wd = omegaD();
        final double w0 = omega0();
        return Math.exp(-decayRate() * t) * w0 * w0 / wd * Math.sin(wd * t);
    }

    /** When the spring stays within {@code tolerance} of 1. */
    public static double settleTime(double tolerance) {
        final double a = decayRate();
        final double r = a / omegaD();
        final double amplitude = Math.sqrt(1.0 + r * r);
        return Math.max(0.0, Math.log(amplitude / tolerance) / a);
    }
}
