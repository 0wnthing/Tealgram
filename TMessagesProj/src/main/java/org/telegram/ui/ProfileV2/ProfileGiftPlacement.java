package org.telegram.ui.ProfileV2;

/**
 * Where an orbit's moment is drawn: the pull's spread, the photo's scatter, the scroll's suck-in spiral and the melt.
 * Telegram-iOS {@code ProfileMotion/ProfileGiftDropPlacement.swift}, {@code ProfileModel/ProfileGiftOrbits.swift} (the
 * gates) and {@code ProfileMotion/ProfileGiftDropSurface.swift}, ported line for line.
 */
public final class ProfileGiftPlacement {

    private ProfileGiftPlacement() {
    }

    /** A drop's flight away from the avatar: the pull's spread and the photo's scatter, one spring each, and its melt. */
    public static final class Flight {
        public double spread, spreadVelocity;
        public double scatter, scatterVelocity;
        public double vanish;
        /** The melt's target last pass: a melted drop recovers towards it over frames. */
        public double fading;
        /** The springs' targets last pass: a flight off them still needs frames. */
        public double spreadTarget, scatterTarget;

        /** At rest on {@code spread} and {@code scatter}, their targets. */
        public Flight(double spread, double scatter) {
            this.spread = spread;
            this.scatter = scatter;
            this.spreadTarget = spread;
            this.scatterTarget = scatter;
        }

        public boolean isMoving() {
            return Math.abs(spreadVelocity) > 0.5 || Math.abs(scatterVelocity) > 0.005 || vanish > fading + 0.001
                || Math.abs(spread - spreadTarget) > 0.5 || Math.abs(scatter - scatterTarget) > 0.005;
        }
    }

    /** The page's say over the drops this frame. */
    public static final class Gates {
        /** 1 shown, 0 hidden (edit mode, search, selection); the view fades between them over 0.2 s. */
        public double shown;
        /** Where the photo's scatter is heading, 0…1: the drops fly off past the screen's edges as the photo opens. */
        public double scatterTarget;
        /** The suction's draw behind the avatar, 0…1. */
        public double suck;
        /** The drops take touches. */
        public boolean isInteractive;
        /** Every drop is away (drawn in, or scattered): the clock may stop. */
        public boolean isGone;
    }

    /**
     * The suction at which the drops are drawn in: 0.72 of the suction's run ({@code profileGiftOrbitsGoneScroll}; on
     * Android the suction is the header's pull-up into the camera cutout, 0…1).
     */
    public static final double GONE_SUCTION = 0.72;

    /** The page's gates (iOS {@code profileGiftOrbitsGates}), the scroll given as the suction's share of its run. */
    public static void gates(boolean isHidden, double expand, boolean expandIsRising, double suction, Gates out) {
        // The drops leave almost at once as the photo opens, and come back once it is half closed.
        out.scatterTarget = expandIsRising ? ProfileCurve.smooth(ProfileCurve.ramp(expand, 0.02, 0.25)) : ProfileCurve.smooth(ProfileCurve.ramp(expand, 0.05, 0.6));
        out.suck = ProfileCurve.smooth(ProfileCurve.ramp(suction, 0.0, 0.7));
        out.shown = isHidden ? 0.0 : 1.0;
        out.isGone = suction >= GONE_SUCTION || expand >= 0.999;
        out.isInteractive = out.shown > 0.0 && expand < 0.02 && out.suck < 0.05;
    }

    /** What the page gives the placement: the orbits' centre, the avatar now, the pull's stretch, the photo, the gates. */
    public static final class Inputs {
        public double centerX, centerY;
        public double suckCenterX, suckCenterY;
        public double stretch;
        public double expand;
        public boolean expandIsRising = true;
        public final Gates gates = new Gates();
        public double shownFade = 1.0;
        public boolean reduceMotion;
    }

    /** Where a drop is drawn. */
    public static final class Placement {
        public double x, y;
        public double radius;
        public double alpha;
        /** In front of the avatar: over the page. */
        public boolean isFront;
        /** How far the photo threw it, 0…1. */
        public double out;
        /** How far the scroll drew it in, 0…1. */
        public double sucked;
    }

    /** The scatter's reach at 1: past the screen's edges. */
    private static final double SCATTER_REACH = 300.0;

    /** One spring for every flight (the UI thread's): each result is read before the next advance, so a frame allocates none. */
    private static final ProfileSpring SPRING = new ProfileSpring(1.0, 0.0);

    private static ProfileSpring advance(double value, double velocity, double target, double duration, double bounce, boolean reduceMotion, double dt) {
        return SPRING.set(duration, reduceMotion ? 0.0 : bounce).advance(value, velocity, target, dt);
    }

    /**
     * Where the orbit's moment {@code m} is drawn, and the drop's flight after {@code dt}: the pull spreads the drops from
     * the avatar (outer rings further and a little later), the photo throws them past the screen's edges and back, the
     * scroll draws a drop behind the avatar on a spiral (nearer ones first), and flying off a drop melts, coming back no
     * faster than in about 0.17 s. The springs advance only with {@code dt}; with the orbits' clock still and no {@code dt},
     * the flight and the melt stand at their targets. Returns the flight (the one given, updated, or a new one).
     */
    public static Flight place(ProfileOrbit.Moment m, Flight existing, Inputs inputs, double dt, boolean isClockRunning, Placement out) {
        final double ring = m.ringIndex;
        final Gates gates = inputs.gates;
        final double scatterTarget = gates.scatterTarget;
        final double spreadTarget = Math.max(inputs.stretch, 0.0) * (0.45 + 0.12 * ring);
        final Flight flight = existing != null ? existing : new Flight(spreadTarget, scatterTarget);
        if (dt > 0.0) {
            final ProfileSpring spread = advance(flight.spread, flight.spreadVelocity, spreadTarget, 0.34 + 0.04 * ring, 0.18, inputs.reduceMotion, dt);
            flight.spread = spread.value;
            flight.spreadVelocity = spread.velocity;
            final ProfileSpring scatter = scatterTarget > 0.5
                ? advance(flight.scatter, flight.scatterVelocity, scatterTarget, 0.3 + 0.03 * ring, 0.0, inputs.reduceMotion, dt)
                : advance(flight.scatter, flight.scatterVelocity, scatterTarget, 0.6 + 0.07 * ring, 0.3, inputs.reduceMotion, dt);
            flight.scatter = scatter.value;
            flight.scatterVelocity = scatter.velocity;
        } else if (!isClockRunning) {
            flight.spread = spreadTarget;
            flight.spreadVelocity = 0.0;
            flight.scatter = scatterTarget;
            flight.scatterVelocity = 0.0;
        }
        flight.spreadTarget = spreadTarget;
        flight.scatterTarget = scatterTarget;

        final double dx = m.x - inputs.centerX;
        final double dy = m.y - inputs.centerY;
        final double r = Math.max(Math.hypot(dx, dy), 1.0);
        final double push = flight.spread + SCATTER_REACH * flight.scatter;
        double px = m.x + dx / r * push;
        double py = m.y + dy / r * push + inputs.stretch * 0.6;
        final double outAmount = Math.min(Math.max(flight.scatter, 0.0), 1.0);
        double sucked = 0.0;
        if (gates.suck > 0.001) {
            final double relX = px - inputs.centerX;
            final double relY = py - inputs.centerY;
            final double delay = 0.3 * Math.min(Math.hypot(relX, relY) / 250.0, 1.0);
            sucked = Math.min(Math.max((gates.suck - delay) / (1.0 - delay), 0.0), 1.0);
            final double e = sucked * sucked;
            final double turn = 1.3 * e * (relX < 0.0 ? -1.0 : 1.0);
            final double c = Math.cos(turn);
            final double s = Math.sin(turn);
            px = inputs.suckCenterX + (relX * c - relY * s) * (1.0 - e);
            py = inputs.suckCenterY + (relX * s + relY * c) * (1.0 - e);
        }
        final double gone = ProfileCurve.smooth(ProfileCurve.ramp(outAmount, 0.25, 0.7));
        final double fading = inputs.expandIsRising ? Math.max(ProfileCurve.smooth(ProfileCurve.ramp(inputs.expand, 0.02, 0.2)), gone) : gone;
        double vanish = Math.max(fading, flight.vanish - dt * 6.0);
        if (dt == 0.0 && !isClockRunning) {
            vanish = fading;
        }
        flight.vanish = vanish;
        flight.fading = fading;
        out.x = px;
        out.y = py;
        out.alpha = (1.0 - vanish) * (1.0 - ProfileCurve.smooth(ProfileCurve.ramp(sucked, 0.8, 1.0))) * inputs.shownFade;
        out.radius = m.radius * (1.0 - 0.2 * outAmount) * (1.0 - 0.7 * sucked);
        out.isFront = m.z >= 0.0;
        out.out = outAmount;
        out.sucked = sucked;
        return flight;
    }

    /**
     * The liquid's pull as the shader draws it in a surface of {@code renderRadius} shown at {@code radius}: the pull held on
     * a rubber band of 0.55 shown radii (nearly level at first, never past the band), into {@code out}.
     */
    public static void surfacePull(double pullX, double pullY, double radius, double renderRadius, double[] out) {
        final double length = Math.hypot(pullX, pullY);
        if (!(length > 0.01) || !(radius > 0.0)) {
            out[0] = 0.0;
            out[1] = 0.0;
            return;
        }
        final double limit = radius * 0.55;
        final double k = limit * Math.tanh(length / limit) / length * (renderRadius / radius);
        out[0] = pullX * k;
        out[1] = pullY * k;
    }

    /** A drop's inner light in the night club: neon, glow·(1 + 1.3·night) + 0.25·night. */
    public static double clubNeonGlow(double glow, double night) {
        return glow * (1.0 + 1.3 * night) + 0.25 * night;
    }
}
