package org.telegram.ui.ProfileV2;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The gifts' orbits around the avatar: the satellites together, their motion, the finger, a thrown drop's knocks.
 * Ported line for line from Telegram-iOS's Profile v2 ({@code ProfileMotion/Sources/ProfileOrbit.swift}). The drops
 * keep formation: one speed for all, each its equal share of the circle; one knocked out of place catches up.
 * <p>
 * Lengths are the orbit's points (iOS points), time is seconds. The view maps points to pixels, so every number here
 * stays as iOS has it.
 */
public final class ProfileOrbit {

    /** One drop's state on its orbit. */
    public static final class Satellite {
        public final String id;
        /** Its place in the current list. */
        int index;
        final ProfileOrbitRing ring;
        public final int ringIndex;
        public double angle;
        /** Along the ring, radians per second. */
        public double speed;
        /** Away from the ring, and its velocity. */
        double offX, offY, offZ;
        double offVX, offVY, offVZ;
        /** 0 at rest, 1 three times as large: a spring, a little past both. */
        double grow, growVelocity;
        /** A tap's pop: when it started, or NaN. */
        double pop = Double.NaN;
        double pullX, pullY, pullVX, pullVY;
        double velX, velY;
        boolean hasLastPosition;
        double lastX, lastY;
        double squashX, squashY;
        double jelly, jellyVelocity;
        double posX, posY, posZ;
        double radius;
        boolean held;
        boolean landing;
        /** Thrown and not yet back on its ring: only it can knock others. */
        boolean launched;
        /** 0 gone, 1 here: a new drop springs in past 1, a removed one shrinks out. */
        public double presence;
        double presenceVelocity;
        boolean leaving;
        /** The formation's lag this frame (radians, > 0 ahead along the motion). */
        double lag;
        /** A knock's dent this frame. */
        double dentX, dentY;

        Satellite(String id, int index, double angle, double cruise) {
            this.id = id;
            this.index = index;
            this.ringIndex = ProfileOrbitRing.ringIndex(index);
            this.ring = ProfileOrbitRing.ALL[ringIndex];
            this.angle = angle;
            this.speed = cruise;
        }

        Satellite(Satellite s) {
            this.id = s.id;
            this.index = s.index;
            this.ringIndex = s.ringIndex;
            this.ring = s.ring;
            this.angle = s.angle;
            this.speed = s.speed;
            this.offX = s.offX; this.offY = s.offY; this.offZ = s.offZ;
            this.offVX = s.offVX; this.offVY = s.offVY; this.offVZ = s.offVZ;
            this.grow = s.grow; this.growVelocity = s.growVelocity;
            this.pop = s.pop;
            this.pullX = s.pullX; this.pullY = s.pullY; this.pullVX = s.pullVX; this.pullVY = s.pullVY;
            this.velX = s.velX; this.velY = s.velY;
            this.hasLastPosition = s.hasLastPosition; this.lastX = s.lastX; this.lastY = s.lastY;
            this.squashX = s.squashX; this.squashY = s.squashY;
            this.jelly = s.jelly; this.jellyVelocity = s.jellyVelocity;
            this.posX = s.posX; this.posY = s.posY; this.posZ = s.posZ;
            this.radius = s.radius;
            this.launched = s.launched;
            this.landing = s.landing;
            this.presence = s.presence; this.presenceVelocity = s.presenceVelocity;
            this.leaving = s.leaving;
        }

        double offsetLength() {
            return Math.sqrt(offX * offX + offY * offY + offZ * offZ);
        }

        double offsetVelocityLength() {
            return Math.sqrt(offVX * offVX + offVY * offVY + offVZ * offVZ);
        }

        public double positionX() {
            return posX;
        }

        public double positionY() {
            return posY;
        }

        public double positionZ() {
            return posZ;
        }
    }

    /** A drop this frame. */
    public static final class Moment {
        public String id;
        public double x, y;
        /** Depth: below 0 behind the avatar. The held drop is 500 in front of everything. */
        public double z;
        public double radius;
        /** The liquid lagging its motion, points. */
        public double pullX, pullY;
        /** A knock's dent. */
        public double squashX, squashY;
        /** A tap's pop, −1…1. */
        public double pop;
        /** Held: its sticker plays. */
        public boolean isPlaying;
        /** 0 at rest, 1 three times as large. */
        public double grow;
        public boolean held;
        /** Inner light with the beat, 0…1. */
        public double glow;
        /** 1 as usual, more with the bass and the beat. */
        public double liquid;
        public double beat;
        public double presence;
        public int ringIndex;
    }

    /** What a touch did: the page plays the haptics and opens a tapped gift. */
    public static final class TouchEvent {
        public static final int GRABBED = 0;
        public static final int SPIN_STARTED = 1;
        public static final int RELEASED = 2;
        public static final int TAPPED = 3;
        public static final int SPIN_RELEASED = 4;

        public final int type;
        public final String id;
        public final boolean fast;

        TouchEvent(int type, String id, boolean fast) {
            this.type = type;
            this.id = id;
            this.fast = fast;
        }
    }

    /** The orbit's state as a value: everything {@link #step} reads or writes but the finger. */
    public static final class State {
        final ArrayList<Satellite> satellites;
        final double crowd, groove, throb, direction;
        final double centerX, centerY, avatarRadius;
        final double boundsLeft, boundsTop, boundsRight, boundsBottom;
        final double cruise;
        final boolean reduceMotion;

        State(ProfileOrbit o) {
            satellites = new ArrayList<>(o.satellites.size());
            for (Satellite s : o.satellites) {
                satellites.add(new Satellite(s));
            }
            crowd = o.crowd;
            groove = o.groove;
            throb = o.throb;
            direction = o.direction;
            centerX = o.centerX;
            centerY = o.centerY;
            avatarRadius = o.avatarRadius;
            boundsLeft = o.boundsLeft;
            boundsTop = o.boundsTop;
            boundsRight = o.boundsRight;
            boundsBottom = o.boundsBottom;
            cruise = o.cruise;
            reduceMotion = o.reduceMotion;
        }
    }

    /** Radians per second: a turn in about 18 s. 0 under Reduce Motion. */
    public static final double CRUISE = 0.35;
    /** The arrival spring's stiffness and damping (mass 1): {@link ProfileOrbitPresenceSpring} is its closed form. */
    public static final double PRESENCE_STIFFNESS = 160.0;
    public static final double PRESENCE_DAMPING = 9.5;
    /** A touch within this many drop radii takes the drop. */
    static final double REACH = 1.1;
    /** A release this soon and this still is a tap (it opens the gift). */
    static final double TAP_DURATION = 0.5;

    public double centerX = 201.0, centerY = 136.0;
    /** The avatar is a body too: a thrown drop goes around it. */
    public double avatarRadius = 60.0;
    private double cruise = CRUISE;
    /** Where a held drop may go: the header. The page sets it. */
    public double boundsLeft = 0.0, boundsTop = 0.0, boundsRight = 402.0, boundsBottom = 402.0;
    /** Reduce Motion: the springs come to rest without overshoot, a tap does not bounce. */
    public boolean reduceMotion = false;

    private final boolean keepsHeldGiftCentered;
    private double direction = 1.0;
    private static final double MAX_SPEED = 8.0;
    /** The ring a spin is measured on: every ring turns by the same angle. */
    private static final double REFERENCE = 138.0;

    private final ArrayList<Satellite> satellites = new ArrayList<>();
    /** The drops' size for how many share the orbits, eased towards it with the clock. */
    private double crowd = 1.0;
    private double groove = 0.0;
    private double throb = 0.0;

    private static final int TOUCH_NONE = 0, TOUCH_SPIN = 1, TOUCH_HOLD = 2;
    private int touch = TOUCH_NONE;
    private Satellite holdSatellite;
    private double holdSince;
    private boolean hasHoldOrigin;
    private double holdOriginX, holdOriginY;
    private double translationX, translationY;
    private double lastTranslationX, lastTranslationY;

    private final double[] tmp3 = new double[3];
    private final double[] tmp2 = new double[2];

    public ProfileOrbit(List<String> ids) {
        this(ids, false);
    }

    public ProfileOrbit(List<String> ids, boolean keepsHeldGiftCentered) {
        this.keepsHeldGiftCentered = keepsHeldGiftCentered;
        setIds(ids);
        for (Satellite s : satellites) {
            s.presence = 1.0;
        }
    }

    public List<Satellite> getSatellites() {
        return Collections.unmodifiableList(satellites);
    }

    public double getCruise() {
        return cruise;
    }

    public void setCruise(double cruise) {
        this.cruise = cruise;
        for (Satellite s : satellites) {
            s.speed = cruise * direction;
        }
    }

    double getCrowd() {
        return crowd;
    }

    /** Smaller drops the more there are: 1 up to three, 0.92 / 0.86 / 0.8 at four / five / six, then on down to 0.5. */
    public static double crowdScale(int count) {
        if (count <= 3) {
            return 1.0;
        }
        return Math.max(0.5, 0.92 - 0.06 * (count - 4));
    }

    /** The tight tether a held drop follows the finger on: half at first, then a lag of about 55 pt. */
    static void tether(double vx, double vy, double[] out) {
        final double length = Math.hypot(vx, vy);
        if (!(length > 0.01)) {
            out[0] = 0.0;
            out[1] = 0.0;
            return;
        }
        final double k = (length - 55.0 * Math.tanh(length / 110.0)) / length;
        out[0] = vx * k;
        out[1] = vy * k;
    }

    /** Every present satellite's presence and its velocity. */
    public void setPresence(double value, double velocity) {
        for (Satellite s : satellites) {
            if (!s.leaving) {
                s.presence = value;
                s.presenceVelocity = velocity;
            }
        }
    }

    /** The crowd scale at once at its value for the present satellites. */
    public void settleCrowd() {
        int members = 0;
        for (Satellite s : satellites) {
            if (!s.leaving) {
                members++;
            }
        }
        crowd = crowdScale(Math.max(members, 1));
    }

    /**
     * The gifts on the orbits, in order. Kept ids keep their place; new ones spring in where the prototype seats them
     * (a third of the circle apart, then opposite their ring's partner); removed ones shrink out.
     */
    public void setIds(List<String> ids) {
        final HashMap<String, Integer> indices = new HashMap<>();
        for (int index = 0; index < ids.size(); index++) {
            final String id = ids.get(index);
            if (!indices.containsKey(id)) {
                indices.put(id, index);
            }
        }
        for (Satellite s : satellites) {
            final Integer index = indices.get(s.id);
            if (index != null) {
                s.index = index;
                s.leaving = false;
            } else {
                s.leaving = true;
            }
        }
        double base = 0.6;
        Satellite firstPresent = null;
        Satellite firstZero = null;
        for (Satellite s : satellites) {
            if (!s.leaving) {
                if (firstPresent == null) {
                    firstPresent = s;
                }
                if (firstZero == null && s.index == 0) {
                    firstZero = s;
                }
            }
        }
        if (firstZero != null) {
            base = firstZero.angle;
        } else if (firstPresent != null) {
            base = firstPresent.angle;
        }
        for (int index = 0; index < ids.size(); index++) {
            final String id = ids.get(index);
            final Integer seated = indices.get(id);
            if (seated == null || seated != index || find(id) != null) {
                continue;
            }
            Satellite partner = null;
            for (Satellite s : satellites) {
                if (!s.leaving && s.index == index - 3) {
                    partner = s;
                    break;
                }
            }
            final double angle;
            if (partner != null) {
                angle = partner.angle + Math.PI;
            } else {
                angle = base + 2.0 * Math.PI / 3.0 * (index % 3);
            }
            satellites.add(new Satellite(id, index, angle, cruise * direction));
        }
        if (touch == TOUCH_HOLD && holdSatellite != null && holdSatellite.leaving) {
            clearTouch();
        }
        Collections.sort(satellites, (lhs, rhs) -> {
            if (lhs.leaving != rhs.leaving) {
                return lhs.leaving ? 1 : -1;
            }
            return Integer.compare(lhs.index, rhs.index);
        });
    }

    private Satellite find(String id) {
        for (Satellite s : satellites) {
            if (s.id.equals(id)) {
                return s;
            }
        }
        return null;
    }

    /** The state {@link #step} works on, as a value (the finger is not part of it). */
    public State snapshot() {
        return new State(this);
    }

    /** The orbit as {@link #snapshot()} took it: its satellites, springs and inputs; a touch in progress ends. */
    public void restore(State state) {
        clearTouch();
        direction = state.direction;
        cruise = state.cruise;
        centerX = state.centerX;
        centerY = state.centerY;
        avatarRadius = state.avatarRadius;
        boundsLeft = state.boundsLeft;
        boundsTop = state.boundsTop;
        boundsRight = state.boundsRight;
        boundsBottom = state.boundsBottom;
        reduceMotion = state.reduceMotion;
        crowd = state.crowd;
        groove = state.groove;
        throb = state.throb;
        satellites.clear();
        for (Satellite s : state.satellites) {
            satellites.add(new Satellite(s));
        }
    }

    /** For tests: places the satellites. */
    void setAngles(Map<String, Double> angles) {
        for (Satellite s : satellites) {
            final Double angle = angles.get(s.id);
            if (angle != null) {
                s.angle = angle;
            }
        }
    }

    // The frame

    /** A little past critical damping for a unit-mass spring of stiffness {@code k}: no overshoot under Reduce Motion. */
    static double damping(double k) {
        return 2.2 * Math.sqrt(k);
    }

    public ArrayList<Moment> step(double rawDt, double now, ProfileOrbitPulse pulse) {
        // A long pause is no reason to fly half a turn at once.
        final double dt = Math.min(Math.max(rawDt, 0.0), 1.0 / 30.0);

        Satellite held = touch == TOUCH_HOLD ? holdSatellite : null;
        final boolean hasOrigin = touch == TOUCH_HOLD && hasHoldOrigin;
        formation();
        int members = 0;
        for (Satellite s : satellites) {
            if (!s.leaving) {
                members++;
            }
        }
        final double tightness = crowdScale(Math.max(members, 1));
        crowd += (tightness - crowd) * (1.0 - Math.exp(-dt / 0.4));
        final double grooveTarget = cruise * direction * pulse.on * 0.35 * pulse.energy;
        groove += (grooveTarget - groove) * (1.0 - Math.exp(-dt / 0.4));
        throb += (pulse.on * pulse.beat - throb) * (1.0 - Math.exp(-dt / 0.08));

        for (Satellite s : satellites) {
            s.held = s == held;
            if (!s.held && !s.landing) {
                if (touch != TOUCH_SPIN) {
                    // Back to the common speed, corrected towards its place in the formation; never to a stop.
                    final double correction = Math.min(Math.max(-0.6 * s.lag, -0.55), 0.55);
                    final double target = cruise * direction * (1.0 + correction * (cruise > 0.0 ? 1.0 : 0.0));
                    s.speed += (target - s.speed) * (1.0 - Math.exp(-dt / 0.9));
                }
                s.speed = Math.min(Math.max(s.speed, -MAX_SPEED), MAX_SPEED);
                s.angle += (s.speed + groove) * dt;
            }

            // Growing overshoots, like jelly; under Reduce Motion no spring overshoots.
            final boolean rm = reduceMotion;
            s.growVelocity += (200.0 * ((s.held ? 1.0 : 0.0) - s.grow) - (rm ? damping(200.0) : 15.0) * s.growVelocity) * dt;
            s.grow += s.growVelocity * dt;
            // Arriving overshoots, leaving does not.
            s.presenceVelocity += (PRESENCE_STIFFNESS * ((s.leaving ? 0.0 : 1.0) - s.presence) - (rm ? damping(PRESENCE_STIFFNESS) : (s.leaving ? 14.0 : PRESENCE_DAMPING)) * s.presenceVelocity) * dt;
            s.presence += s.presenceVelocity * dt;
            if (s.leaving) {
                s.presence = Math.max(s.presence, 0.0);
            }
            final double lift = Math.min(Math.max(s.grow, 0.0), 1.0);

            // The drop follows the touch tether, softly held at the header's edges. On release its offset springs back.
            s.ring.point(s.angle, centerX, centerY, tmp3);
            final double homeX = tmp3[0], homeY = tmp3[1], homeZ = tmp3[2];
            double targetX = 0.0, targetY = 0.0, targetZ = 0.0;
            if (s.held) {
                final double margin = s.radius * 0.45;
                double px, py;
                if (hasOrigin) {
                    soften(holdOriginX + translationX, holdOriginY + translationY, margin, true, holdOriginX, holdOriginY, tmp2);
                } else {
                    tether(translationX, translationY, tmp2);
                    soften(homeX + tmp2[0] - 34.0 * lift, homeY + tmp2[1] - 46.0 * lift, margin, false, 0, 0, tmp2);
                }
                px = tmp2[0];
                py = tmp2[1];
                targetX = px - homeX;
                targetY = py - homeY;
                targetZ = Math.max(0.0, 40.0 - homeZ);
            }
            final double k, c;
            if (s.held) {
                k = 260.0;
                c = rm ? damping(260.0) : 26.0;
            } else {
                k = 90.0;
                c = rm ? damping(90.0) : 9.0;
            }
            s.offVX = s.offVX + (targetX - s.offX) * (k * dt) - s.offVX * (c * dt);
            s.offVY = s.offVY + (targetY - s.offY) * (k * dt) - s.offVY * (c * dt);
            s.offVZ = s.offVZ + (targetZ - s.offZ) * (k * dt) - s.offVZ * (c * dt);
            s.offX = s.offX + s.offVX * dt;
            s.offY = s.offY + s.offVY * dt;
            s.offZ = s.offZ + s.offVZ * dt;
            s.posX = homeX + s.offX;
            s.posY = homeY + s.offY;
            s.posZ = homeZ + s.offZ;

            double beatPulse = 0.0;
            if (!s.held && pulse.on > 0.001) {
                beatPulse = pulse.ripple(Math.hypot(homeX - centerX, homeY - centerY) / 650.0);
            }
            final double stiffness = 170.0 - 35.0 * s.ringIndex;
            s.jellyVelocity += (stiffness * (throb - s.jelly) - (rm ? damping(stiffness) : 12.0) * s.jellyVelocity) * dt;
            s.jelly += s.jellyVelocity * dt;
            // Back on its ring: it knocks no more.
            if (s.launched && s.offsetLength() < 3.0 && s.offsetVelocityLength() < 30.0) {
                s.launched = false;
            }
            if (s.landing && Math.abs(s.grow) < 0.025 && Math.abs(s.growVelocity) < 0.3 && s.offsetLength() < 3.0 && s.offsetVelocityLength() < 30.0) {
                s.landing = false;
            }

            // Perspective: smaller behind the avatar, larger in front; none on the held drop.
            final double depth = homeZ / s.ring.radius;
            final double perspective = 1.0 + 0.32 * depth * (1.0 - lift);
            s.radius = s.ring.size * crowd * (1.0 + 2.0 * lift) * perspective * Math.max(s.presence, 0.0) * (1.0 + 0.12 * beatPulse + 0.02 * pulse.on * pulse.bass);
        }
        for (int i = satellites.size() - 1; i >= 0; i--) {
            final Satellite s = satellites.get(i);
            if (s.leaving && s.presence < 0.02) {
                satellites.remove(i);
            }
        }

        strike(dt);

        final ArrayList<Moment> moments = new ArrayList<>(satellites.size());
        for (Satellite s : satellites) {
            final double positionX = s.posX, positionY = s.posY;
            // Screen velocity, smoothed over frames.
            if (s.hasLastPosition && dt > 0.0) {
                final double rawX = (positionX - s.lastX) / dt;
                final double rawY = (positionY - s.lastY) / dt;
                final double kv = 1.0 - Math.exp(-dt / 0.05);
                s.velX += (rawX - s.velX) * kv;
                s.velY += (rawY - s.velY) * kv;
            }
            s.hasLastPosition = true;
            s.lastX = positionX;
            s.lastY = positionY;

            // The liquid lags: its pull springs towards minus the velocity; a held drop is also stretched home.
            double lagX = -s.velX * 0.03;
            double lagY = -s.velY * 0.03;
            if (s.held) {
                final double away = Math.hypot(s.offX, s.offY);
                if (away > 1.0) {
                    final double tension = Math.min(away / 220.0, 1.0) * s.radius * 0.4;
                    lagX -= s.offX / away * tension;
                    lagY -= s.offY / away * tension;
                }
            }
            final double pullDamping = reduceMotion ? damping(170.0) : 9.0;
            s.pullVX += (170.0 * (lagX - s.pullX) - pullDamping * s.pullVX) * dt;
            s.pullVY += (170.0 * (lagY - s.pullY) - pullDamping * s.pullVY) * dt;
            s.pullX += s.pullVX * dt;
            s.pullY += s.pullVY * dt;

            double bounce = 0.0;
            if (!Double.isNaN(s.pop)) {
                final double t = now - s.pop;
                bounce = Math.exp(-6.0 * t) * Math.sin(16.0 * t);
                if (t > 1.5) {
                    s.pop = Double.NaN;
                }
            }

            final Moment m = new Moment();
            m.id = s.id;
            m.x = positionX;
            m.y = positionY;
            m.z = s.posZ + (s.held || s.landing ? 500.0 : 0.0);
            m.radius = s.radius * (1.0 + 0.1 * bounce);
            m.pullX = s.pullX;
            m.pullY = s.pullY;
            m.squashX = s.squashX;
            m.squashY = s.squashY;
            m.pop = bounce;
            m.isPlaying = s.held;
            m.grow = s.grow;
            m.held = s.held;
            m.glow = Math.min(0.25 * pulse.on * pulse.bass + 0.55 * throb, 1.0);
            m.liquid = Math.min(1.0 + 0.4 * pulse.on * pulse.bass + 0.5 * Math.abs(s.jelly), 1.5);
            m.beat = throb;
            m.presence = s.presence;
            m.ringIndex = s.ringIndex;
            moments.add(m);
        }
        Collections.sort(moments, (a, b) -> Double.compare(a.z, b.z));
        return moments;
    }

    /** Whether anything still moves: a touch, a speed, a spring off its rest. With a cruise, always. */
    public boolean isMoving() {
        if (touch != TOUCH_NONE) {
            return true;
        }
        if (cruise != 0.0) {
            return !satellites.isEmpty();
        }
        for (Satellite s : satellites) {
            if (Math.abs(s.speed) > 1e-3 || s.offsetLength() > 0.05 || s.offsetVelocityLength() > 0.5 || Math.abs(s.grow) > 1e-3 || Math.abs(s.growVelocity) > 1e-2
                    || Math.abs(s.presence - (s.leaving ? 0.0 : 1.0)) > 1e-3 || Math.abs(s.presenceVelocity) > 1e-2 || Math.hypot(s.pullX, s.pullY) > 0.05
                    || Math.hypot(s.pullVX, s.pullVY) > 0.5 || !Double.isNaN(s.pop) || Math.abs(s.jelly) > 1e-3 || Math.hypot(s.squashX, s.squashY) > 1e-3) {
                return true;
            }
        }
        return false;
    }

    private static double softAxis(double v, double lo, double hi) {
        if (v < lo) {
            return lo - 16.0 * Math.tanh((lo - v) / 16.0);
        }
        if (v > hi) {
            return hi + 16.0 * Math.tanh((v - hi) / 16.0);
        }
        return v;
    }

    /** A point in the header, softly held at its edges: no more than about 16 pt past them. */
    private void soften(double px, double py, double margin, boolean hasOrigin, double ox, double oy, double[] out) {
        final double minX = boundsLeft + margin;
        final double maxX = boundsRight - margin;
        final double minY = boundsTop + margin;
        final double maxY = boundsBottom - margin;
        out[0] = softAxis(px, Math.min(minX, hasOrigin ? ox : minX), Math.max(maxX, hasOrigin ? ox : maxX));
        out[1] = softAxis(py, Math.min(minY, hasOrigin ? oy : minY), Math.max(maxY, hasOrigin ? oy : maxY));
    }

    private static double wrap(double a) {
        double x = a % (2.0 * Math.PI);
        if (x > Math.PI) {
            x -= 2.0 * Math.PI;
        }
        if (x <= -Math.PI) {
            x += 2.0 * Math.PI;
        }
        return x;
    }

    /** How far each drop is from its place in the formation, radians, > 0 ahead along the motion. */
    private void formation() {
        final ArrayList<Satellite> members = new ArrayList<>();
        for (Satellite s : satellites) {
            s.lag = 0.0;
            if (!s.leaving) {
                members.add(s);
            }
        }
        final int n = members.size();
        if (n <= 1) {
            return;
        }
        final double share = 2.0 * Math.PI / n;
        Collections.sort(members, (a, b) -> Double.compare(wrap(a.angle), wrap(b.angle)));
        double sx = 0.0;
        double sy = 0.0;
        for (int k = 0; k < n; k++) {
            final Satellite s = members.get(k);
            sx += Math.cos(s.angle - share * k);
            sy += Math.sin(s.angle - share * k);
        }
        final double phase = Math.atan2(sy, sx);
        for (int k = 0; k < n; k++) {
            final Satellite s = members.get(k);
            s.lag = wrap(s.angle - phase - share * k) * direction;
        }
    }

    /** A thrown drop knocks others on its depth with a damped spring, and goes around the avatar. */
    private void strike(double dt) {
        if (!(dt > 0.0)) {
            return;
        }
        for (Satellite s : satellites) {
            s.dentX = 0.0;
            s.dentY = 0.0;
        }
        for (Satellite a : satellites) {
            if (!a.launched || a.held) {
                continue;
            }
            for (Satellite b : satellites) {
                if (b == a || b.held) {
                    continue;
                }
                final double gap = a.radius + b.radius + 4.0;
                final double depth = 1.0 - Math.min(Math.abs(a.posZ - b.posZ) / (gap * 1.5), 1.0);
                if (!(depth > 0.0)) {
                    continue;
                }
                double dx = b.posX - a.posX;
                double dy = b.posY - a.posY;
                double distance = Math.hypot(dx, dy);
                if (distance < 0.01) {
                    dx = 1.0;
                    dy = 0.0;
                    distance = 0.01;
                }
                final double overlap = gap - distance;
                if (!(overlap > 0.0)) {
                    continue;
                }
                final double nx = dx / distance, ny = dy / distance;
                final double relX = b.offVX - a.offVX, relY = b.offVY - a.offVY;
                final double closing = relX * nx + relY * ny;
                final double force = (260.0 * overlap - 40.0 * Math.min(closing, 0.0)) * depth;
                push(a, nx * -force * 0.5, ny * -force * 0.5, dt);
                push(b, nx * force * 0.5, ny * force * 0.5, dt);
                final double dent = Math.min(overlap / Math.max(Math.min(a.radius, b.radius), 1.0), 0.3);
                a.dentX += nx * dent;
                a.dentY += ny * dent;
                b.dentX -= nx * dent;
                b.dentY -= ny * dent;
            }
            if (!(Math.abs(a.posZ) < avatarRadius)) {
                continue;
            }
            final double dx = a.posX - centerX;
            final double dy = a.posY - centerY;
            final double distance = Math.max(Math.hypot(dx, dy), 0.01);
            final double overlap = avatarRadius + a.radius * 0.7 - distance;
            if (overlap > 0.0) {
                final double nx = dx / distance, ny = dy / distance;
                final double closing = a.offVX * nx + a.offVY * ny;
                final double force = 260.0 * overlap - 40.0 * Math.min(closing, 0.0);
                push(a, nx * force, ny * force, dt);
            }
        }
        // The dent springs, so it does not flicker at the touching point.
        final double k = 1.0 - Math.exp(-dt / 0.08);
        for (Satellite s : satellites) {
            s.squashX += (s.dentX - s.squashX) * k;
            s.squashY += (s.dentY - s.squashY) * k;
        }
    }

    /** A knock, pt/s²: half of its part along the ring goes into the drop's speed, the rest into its offset. */
    private void push(Satellite s, double fx, double fy, double dt) {
        s.ring.tangent(s.angle, centerX, centerY, tmp2);
        final double length = Math.max(Math.hypot(tmp2[0], tmp2[1]), 1.0);
        final double tx = tmp2[0] / length, ty = tmp2[1] / length;
        final double along = fx * tx + fy * ty;
        s.speed += along / length * 0.5 * dt;
        final double acrossX = fx - tx * along * 0.5;
        final double acrossY = fy - ty * along * 0.5;
        s.offVX += acrossX * dt;
        s.offVY += acrossY * dt;
    }

    // The finger

    /** The drop a touch at (x, y) takes: within {@link #REACH} radii, the nearest by depth. */
    public String hitTest(double x, double y) {
        final Satellite s = hit(x, y);
        return s == null ? null : s.id;
    }

    private Satellite hit(double x, double y) {
        // The avatar covers the drops behind it: a touch on the avatar never takes one of them.
        final boolean onAvatar = Math.hypot(x - centerX, y - centerY) < avatarRadius;
        Satellite best = null;
        for (Satellite s : satellites) {
            if (s.leaving || !(s.presence > 0.5) || (onAvatar && s.posZ < 0.0) || !(Math.hypot(x - s.posX, y - s.posY) < s.radius * REACH)) {
                continue;
            }
            if (best == null || best.posZ < s.posZ) {
                best = s;
            }
        }
        return best;
    }

    private void clearTouch() {
        touch = TOUCH_NONE;
        holdSatellite = null;
        hasHoldOrigin = false;
    }

    /** The finger moved: its first call takes a drop or starts a spin (and returns which); later ones carry it. */
    public TouchEvent drag(double translationX, double translationY, double startX, double startY, double now) {
        TouchEvent event = null;
        if (touch == TOUCH_NONE) {
            final Satellite hit = hit(startX, startY);
            if (hit != null) {
                touch = TOUCH_HOLD;
                holdSatellite = hit;
                holdSince = now;
                hasHoldOrigin = keepsHeldGiftCentered;
                if (hasHoldOrigin) {
                    holdOriginX = hit.posX;
                    holdOriginY = hit.posY;
                    hit.offVX = 0.0;
                    hit.offVY = 0.0;
                    hit.offVZ = 0.0;
                }
                hit.speed = 0.0;
                hit.launched = false;
                hit.landing = false;
                event = new TouchEvent(TouchEvent.GRABBED, hit.id, false);
            } else {
                touch = TOUCH_SPIN;
                for (Satellite s : satellites) {
                    s.speed = 0.0;
                    s.landing = false;
                }
                event = new TouchEvent(TouchEvent.SPIN_STARTED, null, false);
            }
            lastTranslationX = 0.0;
            lastTranslationY = 0.0;
        }
        this.translationX = translationX;
        this.translationY = translationY;
        if (touch == TOUCH_SPIN) {
            // The near side follows the finger.
            final double turn = (translationX - lastTranslationX) / REFERENCE;
            for (Satellite s : satellites) {
                s.angle -= turn;
            }
        }
        lastTranslationX = translationX;
        lastTranslationY = translationY;
        return event;
    }

    public TouchEvent release(double translationX, double translationY, double vx, double vy, double now) {
        return release(translationX, translationY, vx, vy, now, false);
    }

    /** The finger lifted. */
    public TouchEvent release(double translationX, double translationY, double vx, double vy, double now, boolean wasDragged) {
        try {
            if (touch == TOUCH_HOLD && holdSatellite != null) {
                final Satellite s = holdSatellite;
                final boolean tapSized = Math.hypot(translationX, translationY) < 8.0;
                if (hasHoldOrigin && !wasDragged && tapSized) {
                    s.offVX = 0.0;
                    s.offVY = reduceMotion ? 0.0 : 240.0;
                    s.offVZ = 0.0;
                    s.landing = true;
                } else {
                    // Back to the nearest place on the near half, the offset recomputed from it so the drop does not jump.
                    final double px = s.posX, py = s.posY, pz = s.posZ;
                    s.angle = s.ring.nearestFront(px, py, centerX, centerY);
                    s.ring.point(s.angle, centerX, centerY, tmp3);
                    s.offX = px - tmp3[0];
                    s.offY = py - tmp3[1];
                    s.offZ = pz - tmp3[2];

                    // The finger's velocity along the ring becomes the drop's speed; the rest a flight back to it.
                    s.ring.tangent(s.angle, centerX, centerY, tmp2);
                    final double tx = tmp2[0], ty = tmp2[1];
                    final double along = (vx * tx + vy * ty) / Math.max(tx * tx + ty * ty, 1.0);
                    s.speed = Math.min(Math.max(along, -MAX_SPEED), MAX_SPEED);
                    double restX = vx - tx * along;
                    double restY = vy - ty * along;
                    final double restSpeed = Math.hypot(restX, restY);
                    if (restSpeed > 1500.0) {
                        restX *= 1500.0 / restSpeed;
                        restY *= 1500.0 / restSpeed;
                    }
                    s.offVX = restX;
                    s.offVY = restY;
                    s.offVZ = 0.0;
                    s.launched = true;
                }
                if (now - holdSince < TAP_DURATION && tapSized && (!hasHoldOrigin || !wasDragged)) {
                    if (!reduceMotion) {
                        s.pop = now;
                    }
                    return new TouchEvent(TouchEvent.TAPPED, s.id, false);
                }
                return new TouchEvent(TouchEvent.RELEASED, s.id, false);
            } else if (touch == TOUCH_SPIN) {
                final double speed = Math.min(Math.max(-vx / REFERENCE, -MAX_SPEED), MAX_SPEED);
                for (Satellite s : satellites) {
                    s.speed = speed;
                }
                if (Math.abs(speed) > 0.25) {
                    direction = speed > 0.0 ? 1.0 : -1.0;
                }
                return new TouchEvent(TouchEvent.SPIN_RELEASED, null, Math.abs(vx) > 300.0);
            }
            return null;
        } finally {
            clearTouch();
        }
    }

    /**
     * The gesture ended without a release (the page left, edit mode, the list changed): a held drop goes back to the near
     * half of its ring as a release sends it, without the finger's speed; a spin keeps its angles.
     */
    public void cancelTouch() {
        if (touch == TOUCH_HOLD && holdSatellite != null) {
            final Satellite s = holdSatellite;
            final double px = s.posX, py = s.posY, pz = s.posZ;
            s.angle = s.ring.nearestFront(px, py, centerX, centerY);
            s.ring.point(s.angle, centerX, centerY, tmp3);
            s.offX = px - tmp3[0];
            s.offY = py - tmp3[1];
            s.offZ = pz - tmp3[2];
            s.offVX = 0.0;
            s.offVY = 0.0;
            s.offVZ = 0.0;
            s.speed = 0.0;
        }
        clearTouch();
    }

    /** A finger holds a drop or spins the rings. */
    public boolean hasTouch() {
        return touch != TOUCH_NONE;
    }
}
