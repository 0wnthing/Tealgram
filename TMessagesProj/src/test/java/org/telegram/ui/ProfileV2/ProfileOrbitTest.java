package org.telegram.ui.ProfileV2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** The gifts' orbits, ported from Telegram-iOS's {@code ProfileOrbitTests}. */
public class ProfileOrbitTest {

    private static final double CX = 201.0, CY = 136.0;

    private static ProfileOrbit makeOrbit(int count) {
        final ArrayList<String> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add("g" + i);
        }
        final ProfileOrbit orbit = new ProfileOrbit(ids);
        orbit.centerX = CX;
        orbit.centerY = CY;
        orbit.avatarRadius = 60.0;
        orbit.boundsLeft = 0.0;
        orbit.boundsTop = 0.0;
        orbit.boundsRight = 402.0;
        orbit.boundsBottom = 874.0;
        return orbit;
    }

    private static final class Run {
        List<ProfileOrbit.Moment> moments;
        double now;
    }

    private static Run run(ProfileOrbit orbit, double seconds, double start) {
        final double step = 1.0 / 60.0;
        final Run r = new Run();
        r.now = start;
        r.moments = new ArrayList<>();
        double elapsed = 0.0;
        while (elapsed < seconds - 1e-9) {
            r.now += step;
            elapsed += step;
            r.moments = orbit.step(step, r.now, ProfileOrbitPulse.SILENCE);
        }
        return r;
    }

    private static Run run(ProfileOrbit orbit, double seconds) {
        return run(orbit, seconds, 0.0);
    }

    private static double wrap(double a) {
        double x = a % (2.0 * Math.PI);
        if (x < 0.0) {
            x += 2.0 * Math.PI;
        }
        return x;
    }

    private static ProfileOrbit.Satellite satellite(ProfileOrbit orbit, String id) {
        for (ProfileOrbit.Satellite s : orbit.getSatellites()) {
            if (s.id.equals(id)) {
                return s;
            }
        }
        return null;
    }

    private static ProfileOrbit.Moment nearest(List<ProfileOrbit.Moment> moments) {
        ProfileOrbit.Moment best = null;
        for (ProfileOrbit.Moment m : moments) {
            if (best == null || best.z < m.z) {
                best = m;
            }
        }
        return best;
    }

    @Test
    public void rings_numbers() {
        final double[] radius = new double[3], tilt = new double[3], roll = new double[3], size = new double[3];
        for (int i = 0; i < 3; i++) {
            radius[i] = ProfileOrbitRing.ALL[i].radius;
            tilt[i] = ProfileOrbitRing.ALL[i].tilt;
            roll[i] = ProfileOrbitRing.ALL[i].roll;
            size[i] = ProfileOrbitRing.ALL[i].size;
        }
        assertTrue(Arrays.equals(new double[] {96, 138, 176}, radius));
        assertTrue(Arrays.equals(new double[] {30, 26, 22}, tilt));
        assertTrue(Arrays.equals(new double[] {14, -10, 6}, roll));
        assertTrue(Arrays.equals(new double[] {30, 26, 22}, size));
        final double[] forGift = new double[6];
        for (int i = 0; i < 6; i++) {
            forGift[i] = ProfileOrbitRing.ALL[ProfileOrbitRing.ringIndex(i)].radius;
        }
        assertTrue(Arrays.equals(new double[] {138, 96, 176, 138, 96, 176}, forGift));
    }

    @Test
    public void ring_point_nearAtHalfPi() {
        final double[] near = new double[3], far = new double[3], p = new double[3];
        for (ProfileOrbitRing ring : ProfileOrbitRing.ALL) {
            ring.point(Math.PI / 2.0, CX, CY, near);
            ring.point(-Math.PI / 2.0, CX, CY, far);
            assertTrue(near[2] > 0.0);
            assertTrue(far[2] < 0.0);
            assertTrue(near[1] > CY);
            assertTrue(far[1] < CY);
            for (int step = 0; step < 36; step++) {
                ring.point(step * Math.PI / 18.0, CX, CY, p);
                assertTrue(p[2] <= near[2] + 1e-9);
            }
        }
    }

    @Test
    public void partners_opposite() {
        final ProfileOrbit orbit = makeOrbit(6);
        final Map<String, Double> angles = new HashMap<>();
        for (ProfileOrbit.Satellite s : orbit.getSatellites()) {
            angles.put(s.id, s.angle);
        }
        assertEquals(Math.PI, wrap(angles.get("g3") - angles.get("g0")), 1e-9);
        assertEquals(Math.PI, wrap(angles.get("g4") - angles.get("g1")), 1e-9);
        assertEquals(Math.PI, wrap(angles.get("g5") - angles.get("g2")), 1e-9);
    }

    @Test
    public void crowdScale() {
        assertEquals(1.0, ProfileOrbit.crowdScale(1), 0);
        assertEquals(1.0, ProfileOrbit.crowdScale(3), 0);
        assertEquals(0.92, ProfileOrbit.crowdScale(4), 1e-9);
        assertEquals(0.86, ProfileOrbit.crowdScale(5), 1e-9);
        assertEquals(0.8, ProfileOrbit.crowdScale(6), 1e-9);
        assertEquals(0.74, ProfileOrbit.crowdScale(7), 1e-9);
        assertEquals(0.5, ProfileOrbit.crowdScale(20), 1e-9);
    }

    @Test
    public void formation_spreadsEvenly() {
        final ProfileOrbit orbit = makeOrbit(3);
        final Map<String, Double> set = new HashMap<>();
        set.put("g0", 0.0);
        set.put("g1", 0.2);
        set.put("g2", 0.4);
        orbit.setAngles(set);
        run(orbit, 60.0);
        final ArrayList<Double> angles = new ArrayList<>();
        for (ProfileOrbit.Satellite s : orbit.getSatellites()) {
            angles.add(wrap(s.angle));
        }
        Collections.sort(angles);
        final double[] gaps = {angles.get(1) - angles.get(0), angles.get(2) - angles.get(1), 2.0 * Math.PI - angles.get(2) + angles.get(0)};
        for (double gap : gaps) {
            assertEquals(2.0 * Math.PI / 3.0, gap, 0.05);
        }
    }

    @Test
    public void cruise_speed() {
        final ProfileOrbit orbit = makeOrbit(1);
        final double start = orbit.getSatellites().get(0).angle;
        run(orbit, 1.0);
        assertEquals(0.35, orbit.getSatellites().get(0).angle - start, 0.01);

        final ProfileOrbit still = makeOrbit(1);
        still.setCruise(0.0);
        final double stillStart = still.getSatellites().get(0).angle;
        run(still, 1.0);
        assertEquals(0.0, still.getSatellites().get(0).angle - stillStart, 1e-9);
    }

    @Test
    public void grab_nearestByDepth() {
        final ProfileOrbit orbit = makeOrbit(2);
        final Map<String, Double> set = new HashMap<>();
        set.put("g0", Math.PI / 2.0);
        set.put("g1", Math.PI / 2.0);
        orbit.setAngles(set);
        final ProfileOrbit.Moment near = nearest(run(orbit, 1.0 / 60.0).moments);
        final ProfileOrbit.TouchEvent event = orbit.drag(0, 0, near.x, near.y, 1.0);
        assertEquals(ProfileOrbit.TouchEvent.GRABBED, event.type);
        assertEquals(near.id, event.id);
        assertEquals(0.0, satellite(orbit, near.id).speed, 0);

        final ProfileOrbit other = makeOrbit(1);
        run(other, 1.0 / 60.0);
        assertEquals(ProfileOrbit.TouchEvent.SPIN_STARTED, other.drag(0, 0, 5.0, 860.0, 1.0).type);
    }

    @Test
    public void tap_isShortAndStill() {
        final ProfileOrbit orbit = makeOrbit(1);
        Run r = run(orbit, 1.0 / 60.0);
        final ProfileOrbit.Moment m = r.moments.get(0);
        assertEquals(ProfileOrbit.TouchEvent.GRABBED, orbit.drag(0, 0, m.x, m.y, r.now).type);
        ProfileOrbit.TouchEvent e = orbit.release(2.0, 1.0, 0, 0, r.now + 0.1);
        assertEquals(ProfileOrbit.TouchEvent.TAPPED, e.type);
        assertEquals(m.id, e.id);
        r = run(orbit, 1.0 / 60.0, r.now + 0.1);
        assertNotEquals(0.0, r.moments.get(0).pop, 0.0);

        final ProfileOrbit ordinary = makeOrbit(1);
        final Run o = run(ordinary, 1.0 / 60.0);
        ordinary.drag(0, 0, o.moments.get(0).x, o.moments.get(0).y, o.now);
        assertEquals(ProfileOrbit.TouchEvent.TAPPED, ordinary.release(0, 0, 0, 0, o.now + 0.3).type);

        final ProfileOrbit slow = makeOrbit(1);
        final Run s = run(slow, 1.0 / 60.0);
        slow.drag(0, 0, s.moments.get(0).x, s.moments.get(0).y, s.now);
        assertEquals(ProfileOrbit.TouchEvent.RELEASED, slow.release(0, 0, 0, 0, s.now + 0.6).type);

        final ProfileOrbit moved = makeOrbit(1);
        final Run mv = run(moved, 1.0 / 60.0);
        moved.drag(0, 0, mv.moments.get(0).x, mv.moments.get(0).y, mv.now);
        assertEquals(ProfileOrbit.TouchEvent.RELEASED, moved.release(20.0, 0, 0, 0, mv.now + 0.1).type);
    }

    @Test
    public void release_speedClamped() {
        final ProfileOrbit orbit = makeOrbit(1);
        final Run r = run(orbit, 1.0 / 60.0);
        orbit.drag(0, 0, r.moments.get(0).x, r.moments.get(0).y, r.now);
        orbit.release(100.0, 100.0, 1.0e6, 1.0e6, r.now + 0.5);
        final ProfileOrbit.Satellite s = orbit.getSatellites().get(0);
        assertTrue(Math.abs(s.speed) <= 8.0);
        assertTrue(Math.hypot(s.offVX, s.offVY) <= 1500.0 + 1e-6);
    }

    @Test
    public void spin_turnsByReference() {
        final ProfileOrbit orbit = makeOrbit(3);
        final Run r = run(orbit, 1.0 / 60.0);
        final double[] before = new double[3];
        for (int i = 0; i < 3; i++) {
            before[i] = orbit.getSatellites().get(i).angle;
        }
        assertEquals(ProfileOrbit.TouchEvent.SPIN_STARTED, orbit.drag(0, 0, 5.0, 860.0, r.now).type);
        orbit.drag(138.0, 0.0, 5.0, 860.0, r.now + 0.1);
        for (int i = 0; i < 3; i++) {
            assertEquals(-1.0, orbit.getSatellites().get(i).angle - before[i], 1e-9);
        }
        final ProfileOrbit.TouchEvent e = orbit.release(138.0, 0.0, -600.0, 0.0, r.now + 0.2);
        assertEquals(ProfileOrbit.TouchEvent.SPIN_RELEASED, e.type);
        assertTrue(e.fast);
        for (ProfileOrbit.Satellite s : orbit.getSatellites()) {
            assertEquals(600.0 / 138.0, s.speed, 1e-9);
        }

        final ProfileOrbit gentle = makeOrbit(3);
        final Run g = run(gentle, 1.0 / 60.0);
        gentle.drag(0, 0, 5.0, 860.0, g.now);
        assertFalse(gentle.release(0, 0, -100.0, 0.0, g.now + 0.2).fast);
    }

    @Test
    public void held_grows() {
        final ProfileOrbit orbit = makeOrbit(1);
        final Run r = run(orbit, 1.0);
        final double restRadius = r.moments.get(0).radius;
        orbit.drag(0, 0, r.moments.get(0).x, r.moments.get(0).y, r.now);
        final List<ProfileOrbit.Moment> held = run(orbit, 1.0, r.now).moments;
        assertEquals(1.0, held.get(0).grow, 0.05);
        assertTrue(held.get(0).held);
        assertEquals(ProfileOrbitRing.ALL[ProfileOrbitRing.ringIndex(0)].size * 3.0, held.get(0).radius, 1.5);
        assertNotEquals(restRadius, held.get(0).radius, 0.0);
    }

    @Test
    public void setIds_keepsAndRemoves() {
        final ProfileOrbit orbit = new ProfileOrbit(Arrays.asList("a", "b", "c"));
        orbit.centerX = CX;
        orbit.centerY = CY;
        final double now = run(orbit, 1.0).now;
        final double b = satellite(orbit, "b").angle, c = satellite(orbit, "c").angle;
        orbit.setIds(Arrays.asList("b", "c", "d"));
        assertEquals(b, satellite(orbit, "b").angle, 0);
        assertEquals(c, satellite(orbit, "c").angle, 0);
        assertEquals(0.0, satellite(orbit, "d").presence, 0);
        final List<ProfileOrbit.Moment> moments = run(orbit, 2.0, now).moments;
        final HashSet<String> ids = new HashSet<>();
        double dPresence = -1;
        for (ProfileOrbit.Moment m : moments) {
            ids.add(m.id);
            if (m.id.equals("d")) {
                dPresence = m.presence;
            }
        }
        assertEquals(new HashSet<>(Arrays.asList("b", "c", "d")), ids);
        assertEquals(1.0, dPresence, 0.02);
    }

    @Test
    public void setIds_dropsHeldTouch() {
        final ProfileOrbit orbit = makeOrbit(2);
        final Run r = run(orbit, 1.0 / 60.0);
        final ProfileOrbit.Moment held = nearest(r.moments);
        assertEquals(ProfileOrbit.TouchEvent.GRABBED, orbit.drag(0, 0, held.x, held.y, r.now).type);
        assertTrue(orbit.hasTouch());
        final ArrayList<String> rest = new ArrayList<>();
        for (ProfileOrbit.Satellite s : orbit.getSatellites()) {
            if (!s.id.equals(held.id)) {
                rest.add(s.id);
            }
        }
        orbit.setIds(rest);
        assertFalse(orbit.hasTouch());
        orbit.drag(0, 0, 5.0, 860.0, r.now);
        assertTrue(orbit.hasTouch());
        orbit.cancelTouch();
        assertFalse(orbit.hasTouch());
    }

    @Test
    public void grab_reach() {
        final ProfileOrbit orbit = makeOrbit(1);
        final ProfileOrbit.Moment m = run(orbit, 1.0 / 60.0).moments.get(0);
        assertNull(orbit.hitTest(m.x + m.radius * 1.3, m.y));
        assertEquals(m.id, orbit.hitTest(m.x + m.radius * 1.0, m.y));
    }

    @Test
    public void grab_ignoresDropsBehindAvatar() {
        final ProfileOrbit orbit = makeOrbit(1);
        orbit.setAngles(Collections.singletonMap("g0", -Math.PI / 2.0 + 0.2));
        final ProfileOrbit.Moment m = run(orbit, 1.0 / 60.0).moments.get(0);
        assertTrue(m.z < 0.0);
        final double dx = CX - m.x, dy = CY - m.y, d = Math.hypot(dx, dy);
        final double ix = m.x + dx / d * m.radius * 0.9, iy = m.y + dy / d * m.radius * 0.9;
        assertTrue(Math.hypot(ix - CX, iy - CY) < orbit.avatarRadius);
        assertNull(orbit.hitTest(ix, iy));
        final double ox = m.x - dx / d * m.radius * 0.5, oy = m.y - dy / d * m.radius * 0.5;
        assertTrue(Math.hypot(ox - CX, oy - CY) > orbit.avatarRadius);
        assertEquals(m.id, orbit.hitTest(ox, oy));
    }

    @Test
    public void reduceMotion_noOvershoot() {
        final ProfileOrbit orbit = new ProfileOrbit(new ArrayList<>());
        orbit.centerX = CX;
        orbit.centerY = CY;
        orbit.reduceMotion = true;
        orbit.setIds(Collections.singletonList("a"));
        double now = 0.0;
        double maxPresence = 0.0;
        for (int i = 0; i < 180; i++) {
            now += 1.0 / 60.0;
            maxPresence = Math.max(maxPresence, orbit.step(1.0 / 60.0, now, ProfileOrbitPulse.SILENCE).get(0).presence);
        }
        assertTrue(maxPresence <= 1.0 + 1e-6);
        final ProfileOrbit.Moment m = orbit.step(1.0 / 60.0, now, ProfileOrbitPulse.SILENCE).get(0);
        orbit.drag(0, 0, m.x, m.y, now);
        double maxGrow = 0.0;
        for (int i = 0; i < 120; i++) {
            now += 1.0 / 60.0;
            maxGrow = Math.max(maxGrow, orbit.step(1.0 / 60.0, now, ProfileOrbitPulse.SILENCE).get(0).grow);
        }
        assertTrue(maxGrow <= 1.0 + 1e-6);
        assertEquals(ProfileOrbit.TouchEvent.RELEASED, orbit.release(0, 0, 0, 0, now + 0.1).type);

        final ProfileOrbit tap = new ProfileOrbit(Collections.singletonList("b"));
        tap.centerX = CX;
        tap.centerY = CY;
        tap.reduceMotion = true;
        final ProfileOrbit.Moment tm = tap.step(1.0 / 60.0, 1.0, ProfileOrbitPulse.SILENCE).get(0);
        tap.drag(0, 0, tm.x, tm.y, 1.0);
        assertEquals(ProfileOrbit.TouchEvent.TAPPED, tap.release(0, 0, 0, 0, 1.05).type);
        assertEquals(0.0, tap.step(1.0 / 60.0, 1.08, ProfileOrbitPulse.SILENCE).get(0).pop, 0);
    }

    @Test
    public void cancelTouch_rehomesHeld() {
        final ProfileOrbit orbit = makeOrbit(1);
        orbit.setAngles(Collections.singletonMap("g0", -Math.PI / 2.0 + 0.6));
        Run r = run(orbit, 1.0 / 60.0);
        orbit.drag(0, 0, r.moments.get(0).x, r.moments.get(0).y, r.now);
        run(orbit, 0.5, r.now);
        orbit.cancelTouch();
        final double angle = wrap(orbit.getSatellites().get(0).angle);
        assertTrue(angle > 0.0);
        assertTrue(angle < Math.PI);
        assertFalse(orbit.hasTouch());
    }

    @Test
    public void aRestoredOrbitStepsAsTheOneItWasTakenFrom() {
        final ProfileOrbit a = makeOrbit(4);
        final Run r = run(a, 0.7);
        final ProfileOrbit b = makeOrbit(1);
        b.restore(a.snapshot());
        final List<ProfileOrbit.Moment> ma = run(a, 0.5, r.now).moments;
        final List<ProfileOrbit.Moment> mb = run(b, 0.5, r.now).moments;
        assertEquals(ma.size(), mb.size());
        for (int i = 0; i < ma.size(); i++) {
            assertEquals(ma.get(i).id, mb.get(i).id);
            assertEquals(ma.get(i).x, mb.get(i).x, 0);
            assertEquals(ma.get(i).y, mb.get(i).y, 0);
            assertEquals(ma.get(i).radius, mb.get(i).radius, 0);
        }
    }

    @Test
    public void presenceSpring_matchesTheOrbitsSpring() {
        assertEquals(0.0, ProfileOrbitPresenceSpring.value(0.0), 1e-12);
        assertEquals(0.0, ProfileOrbitPresenceSpring.velocity(0.0), 1e-12);
        final double settle = ProfileOrbitPresenceSpring.settleTime(0.001);
        assertEquals(1.0, ProfileOrbitPresenceSpring.value(settle), 0.001);
        final ProfileOrbit orbit = new ProfileOrbit(new ArrayList<>());
        orbit.setIds(Collections.singletonList("a"));
        double now = 0.0;
        for (int i = 0; i < 240; i++) {
            now += 1.0 / 240.0;
            orbit.step(1.0 / 240.0, now, ProfileOrbitPulse.SILENCE);
        }
        assertEquals(ProfileOrbitPresenceSpring.value(1.0), orbit.getSatellites().get(0).presence, 0.02);
    }

    @Test
    public void ripple_ofSilenceIsNothing() {
        assertEquals(0.0, ProfileOrbitPulse.SILENCE.ripple(0.1), 0);
        final ProfileOrbitPulse pulse = new ProfileOrbitPulse(1.0, 0.5, 0.5, 0.5, Collections.singletonList(new ProfileOrbitPulse.Hit(0.1, 1.0)));
        assertNotEquals(0.0, pulse.ripple(0.0), 0.0);
        assertEquals(0.0, pulse.withoutBeats().beat, 0);
        assertEquals(0.5, pulse.withoutBeats().energy, 0);
    }
}
