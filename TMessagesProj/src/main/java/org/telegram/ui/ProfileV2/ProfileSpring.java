package org.telegram.ui.ProfileV2;

/**
 * A damped spring with an exact solution, so a result does not depend on how the time is split into frames
 * (Telegram-iOS {@code Display/NavigationTransitionSpring.swift}). {@code ProfileSpring(duration, bounce)} is
 * SwiftUI's {@code Spring(duration:bounce:)}: response = duration, damping ratio = 1 − bounce.
 */
public final class ProfileSpring {

    public double dampingRatio;
    public double response;

    /** The spring's state after {@link #advance}: written in place, so a frame allocates nothing. */
    public double value;
    public double velocity;

    public ProfileSpring(double duration, double bounce) {
        set(duration, bounce);
    }

    /** Re-tunes this spring (one instance can serve many springs a frame: read its result before the next use). */
    public ProfileSpring set(double duration, double bounce) {
        this.response = duration;
        if (bounce >= 0.0) {
            this.dampingRatio = bounce == 0.0 ? 1.0 : 1.0 - bounce;
        } else {
            this.dampingRatio = 1.0 / (1.0 + bounce);
        }
        return this;
    }

    /** The state {@code time} seconds later moving toward {@code target}, into {@link #value} and {@link #velocity}. */
    public ProfileSpring advance(double value, double velocity, double target, double time) {
        final double omega = 2.0 * Math.PI / response;
        final double x0 = value - target;
        if (dampingRatio < 1.0) {
            final double zeta = dampingRatio;
            final double omegaD = omega * Math.sqrt(1.0 - zeta * zeta);
            final double decay = Math.exp(-zeta * omega * time);
            final double a = x0;
            final double b = (velocity + zeta * omega * x0) / omegaD;
            final double cosine = Math.cos(omegaD * time);
            final double sine = Math.sin(omegaD * time);
            final double x = decay * (a * cosine + b * sine);
            final double v = decay * ((b * omegaD - zeta * omega * a) * cosine - (a * omegaD + zeta * omega * b) * sine);
            this.value = target + x;
            this.velocity = v;
        } else {
            final double decay = Math.exp(-omega * time);
            final double a = x0;
            final double b = velocity + omega * x0;
            this.value = target + (a + b * time) * decay;
            this.velocity = (b - omega * (a + b * time)) * decay;
        }
        return this;
    }
}
