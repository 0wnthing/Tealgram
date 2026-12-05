package org.telegram.ui.ProfileV2;

/**
 * The gift's symbol repeated in its drop, a snow globe: the stars drift on a slow flow, turn and twinkle; shaken, they
 * swirl up and settle slowly. Ported line for line from Telegram-iOS ({@code ProfileMotion/ProfileGiftSparkles.swift}).
 * Positions are in drop radii from its middle.
 */
public final class ProfileGiftSparkles {

    public static final class Star {
        public double x, y;
        double vx, vy;
        /** In drop radii. */
        double size;
        double phase;
        double tilt;
        double spin;
        double rate;
        /** In front of the gift, or behind it. */
        public boolean front;
        double weight;
        /** Stays in a held drop: half as many stars there, each three times as large. */
        public boolean keep;
    }

    /** Eight numbers a star in {@link #packed}. */
    public static final int STRIDE = 8;

    public final Star[] stars;

    private boolean hasLastCenter;
    private double lastX, lastY;
    private double velX, velY;
    private double accX, accY;
    /** How stirred the globe is: shaking raises it, it settles by itself. */
    private double stir = 0.0;
    /** The stars keep this far from the wall. */
    private static final double WALL = 0.78;

    private long rng;
    private final double[] spreadX, spreadY;
    private final int[] active;

    public ProfileGiftSparkles() {
        this(16, 7);
    }

    public ProfileGiftSparkles(int count, long seed) {
        rng = seed;
        stars = new Star[count];
        for (int i = 0; i < count; i++) {
            final double angle = random() * 2.0 * Math.PI;
            final double r = 0.15 + 0.62 * Math.sqrt(random());
            final boolean big = random() < 0.3;
            final Star star = new Star();
            star.x = Math.cos(angle) * r;
            star.y = Math.sin(angle) * r;
            star.size = big ? 0.085 + 0.03 * random() : 0.055 + 0.025 * random();
            star.phase = random() * 2.0 * Math.PI;
            star.tilt = (random() - 0.5) * 0.9;
            star.spin = (random() - 0.5) * 0.5;
            star.rate = 0.5 + 0.5 * random();
            star.front = i % 3 != 0;
            star.weight = big ? 1.3 : 0.9;
            star.keep = i % 2 == 0;
            stars[i] = star;
        }
        spreadX = new double[count];
        spreadY = new double[count];
        active = new int[count];
    }

    /** The same 64-bit LCG as iOS (wrapping), so the stars start where they start there. */
    private double random() {
        rng = rng * 6364136223846793005L + 1442695040888963407L;
        return (double) (rng >>> 11) / (double) (1L << 53);
    }

    public double getStir() {
        return stir;
    }

    /** {@code grow}: how large the drop is (which stars are out and how much room each needs); {@code kick}: a beat stirs the globe. */
    public void step(double rawDt, double centerX, double centerY, double radius, double grow, double kick) {
        final double dt = Math.min(Math.max(rawDt, 0.0), 1.0 / 30.0);
        try {
            if (!(dt > 0.0) || !hasLastCenter || !(radius > 1.0)) {
                return;
            }

            // The drop's velocity and acceleration, smoothed over frames.
            final double rawX = (centerX - lastX) / dt;
            final double rawY = (centerY - lastY) / dt;
            final double prevX = velX, prevY = velY;
            final double kv = 1.0 - Math.exp(-dt / 0.03);
            velX += (rawX - velX) * kv;
            velY += (rawY - velY) * kv;
            final double ka = 1.0 - Math.exp(-dt / 0.05);
            accX += ((velX - prevX) / dt - accX) * ka;
            accY += ((velY - prevY) / dt - accY) * ka;

            // Inertia against the drop's acceleration, in radii.
            final double inertia = 0.9 / radius;
            final double pushX = -accX * inertia;
            final double pushY = -accY * inertia;
            // Shaking stirs the globe; it calms down in about three seconds.
            final double shake = Math.hypot(accX, accY) / radius;
            stir = Math.min(stir + shake * dt * 0.08, 1.0);
            stir = Math.max(stir, 0.22 * kick);
            stir *= Math.exp(-dt / 1.6);

            // The stars keep apart and off the gift in the middle; a held drop has fewer, with more room each.
            final double big = Math.min(Math.max(grow, 0.0), 1.0);
            int activeCount = 0;
            for (int i = 0; i < stars.length; i++) {
                spreadX[i] = 0.0;
                spreadY[i] = 0.0;
                if (stars[i].keep || big < 0.5) {
                    active[activeCount++] = i;
                }
            }
            final double reach = 0.34 + 0.18 * big;
            for (int n = 0; n < activeCount; n++) {
                final int i = active[n];
                for (int m = n + 1; m < activeCount; m++) {
                    final int j = active[m];
                    final double dx = stars[i].x - stars[j].x;
                    final double dy = stars[i].y - stars[j].y;
                    final double d = Math.max(Math.hypot(dx, dy), 0.001);
                    if (!(d < reach)) {
                        continue;
                    }
                    final double f = (reach - d) / reach * 2.4;
                    spreadX[i] += dx / d * f;
                    spreadY[i] += dy / d * f;
                    spreadX[j] -= dx / d * f;
                    spreadY[j] -= dy / d * f;
                }
            }

            for (int i = 0; i < stars.length; i++) {
                final Star star = stars[i];
                final double px = star.x;
                final double py = star.y;
                final double r = Math.hypot(px, py);
                // At rest a faint flow around, a touch faster at the wall; stirred, a whirl with eddies of each star's own.
                final double swirl = 0.08 + 0.9 * stir;
                double flowX = -py * swirl;
                double flowY = px * swirl;
                if (stir > 0.02) {
                    final double eddy = Math.sin(px * 5.0 + star.phase * 3.0) * Math.cos(py * 4.0 - star.phase);
                    flowX += eddy * 1.2 * stir;
                    flowY += Math.cos(px * 4.0 + star.phase) * 1.2 * stir;
                }
                // Viscosity: at rest a star settles on the flow at once; in the whirl it is freer.
                final double drag = 3.0 - 1.8 * stir;
                double ax = pushX * star.weight + (flowX - star.vx) * drag;
                double ay = pushY * star.weight + (flowY - star.vy) * drag;
                // Snow is heavier than the liquid: it sinks a little while the globe is calm; away from each other and the gift.
                ay += 0.03 * star.weight * (1.0 - stir);
                ax += spreadX[i];
                ay += spreadY[i];
                final double gift = 0.36 + 0.06 * big;
                if (r < gift && r > 0.001) {
                    ax += px / r * (gift - r) * 6.0;
                    ay += py / r * (gift - r) * 6.0;
                }
                // The wall is a soft spring.
                if (r > WALL) {
                    final double over = r - WALL;
                    ax -= px / r * over * 90.0;
                    ay -= py / r * over * 90.0;
                }
                star.vx += ax * dt;
                star.vy += ay * dt;
                final double speed = Math.hypot(star.vx, star.vy);
                if (speed > 5.0) {
                    star.vx *= 5.0 / speed;
                    star.vy *= 5.0 / speed;
                }
                star.x += star.vx * dt;
                star.y += star.vy * dt;
                // Never through the glass.
                final double out = Math.hypot(star.x, star.y);
                if (out > 0.88) {
                    star.x *= 0.88 / out;
                    star.y *= 0.88 / out;
                }
            }
        } finally {
            hasLastCenter = true;
            lastX = centerX;
            lastY = centerY;
        }
    }

    /**
     * The stars this frame for the drop's shaders: eight numbers a star (x, y in points from the drop's middle, size, the
     * turn's cos and sin, the icon's and the halo's opacity, 1 in front of the gift), into {@code out}. Returns how many
     * stars were written; none left writes one star far away.
     */
    public int packed(double radius, double time, double grow, double beat, float[] out) {
        final double big = Math.min(Math.max(grow, 0.0), 1.0);
        int count = 0;
        for (Star star : stars) {
            final double presence = star.keep ? 1.0 : 1.0 - big;
            if (presence < 0.02) {
                continue;
            }
            if ((count + 1) * STRIDE > out.length) {
                break;
            }
            final double twinkle = Math.min((0.5 + 0.5 * Math.sin(time * star.rate + star.phase)) * presence * (1.0 + 0.8 * beat), 1.0);
            final double size = star.size * radius * (0.8 + 0.2 * twinkle) * (star.keep ? 1.0 + 2.0 * big : 1.0) * (1.0 + 0.45 * beat);
            final double spread = radius * (1.0 + 0.1 * beat);
            final double angle = -(star.tilt + star.spin * time);
            final int o = count * STRIDE;
            out[o] = (float) (star.x * spread);
            out[o + 1] = (float) (star.y * spread);
            out[o + 2] = (float) size;
            out[o + 3] = (float) Math.cos(angle);
            out[o + 4] = (float) Math.sin(angle);
            out[o + 5] = (float) ((0.35 + 0.55 * twinkle) * presence);
            out[o + 6] = (float) (0.4 * twinkle);
            out[o + 7] = star.front ? 1f : 0f;
            count++;
        }
        if (count == 0 && out.length >= STRIDE) {
            out[0] = 1e4f;
            out[1] = 1e4f;
            out[2] = 1f;
            out[3] = 1f;
            out[4] = 0f;
            out[5] = 0f;
            out[6] = 0f;
            out[7] = 0f;
            count = 1;
        }
        return count;
    }
}
