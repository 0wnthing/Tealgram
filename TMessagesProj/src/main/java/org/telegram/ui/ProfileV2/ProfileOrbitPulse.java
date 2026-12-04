package org.telegram.ui.ProfileV2;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The music this frame (Telegram-iOS {@code ProfileOrbitPulse}): how much this peer's music is on, its beat, bass and
 * energy, and its last beats. Silence until a pulse source fills it.
 */
public final class ProfileOrbitPulse {

    public static final class Hit {
        /** Seconds since the beat. */
        public final double since;
        public final double accent;

        public Hit(double since, double accent) {
            this.since = since;
            this.accent = accent;
        }
    }

    public final double on;
    public final double beat;
    public final double bass;
    public final double energy;
    public final List<Hit> recent;

    public ProfileOrbitPulse(double on, double beat, double bass, double energy, List<Hit> recent) {
        this.on = on;
        this.beat = beat;
        this.bass = bass;
        this.energy = energy;
        this.recent = recent == null ? Collections.emptyList() : recent;
    }

    public static final ProfileOrbitPulse SILENCE = new ProfileOrbitPulse(0.0, 0.0, 0.0, 0.0, new ArrayList<>());

    /** The music with its slow part only (its level and energy: the groove's speed) and none of its beats. */
    public ProfileOrbitPulse withoutBeats() {
        return new ProfileOrbitPulse(on, 0.0, 0.0, energy, null);
    }

    /** The beats' springy push arriving {@code delay} late (a wave from the avatar), summed over the last beats. */
    public double ripple(double delay) {
        double sum = 0.0;
        for (int i = 0; i < recent.size(); i++) {
            final Hit hit = recent.get(i);
            final double lag = hit.since - delay;
            if (!(lag > 0.0 && lag < 3.0)) {
                continue;
            }
            sum += Math.exp(-lag / 0.32) * Math.sin(lag * 13.0) * hit.accent;
        }
        return sum * on;
    }
}
