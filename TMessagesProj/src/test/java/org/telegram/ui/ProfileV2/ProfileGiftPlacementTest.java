package org.telegram.ui.ProfileV2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Where a gift's drop is drawn, ported from Telegram-iOS's {@code ProfileGiftDropPlacementTests}. */
public class ProfileGiftPlacementTest {

    private static ProfileGiftPlacement.Inputs rest() {
        final ProfileGiftPlacement.Inputs inputs = new ProfileGiftPlacement.Inputs();
        inputs.centerX = 200.0;
        inputs.centerY = 136.0;
        inputs.suckCenterX = 200.0;
        inputs.suckCenterY = 136.0;
        inputs.expandIsRising = false;
        inputs.gates.shown = 1.0;
        inputs.gates.isInteractive = true;
        return inputs;
    }

    private static ProfileOrbit.Moment moment(double x, double y, double z, double radius, int ring) {
        final ProfileOrbit.Moment m = new ProfileOrbit.Moment();
        m.id = "g";
        m.x = x;
        m.y = y;
        m.z = z;
        m.radius = radius;
        m.liquid = 1.0;
        m.presence = 1.0;
        m.ringIndex = ring;
        return m;
    }

    @Test
    public void atRestADropIsWhereItsOrbitPutsIt() {
        final ProfileGiftPlacement.Placement p = new ProfileGiftPlacement.Placement();
        ProfileGiftPlacement.place(moment(260, 150, 20, 26, 1), null, rest(), 0.0, false, p);
        assertEquals(260.0, p.x, 0);
        assertEquals(150.0, p.y, 0);
        assertEquals(26.0, p.radius, 0);
        assertEquals(1.0, p.alpha, 0);
        assertTrue(p.isFront);
    }

    @Test
    public void drawnInADropIsAtTheAvatarAndGone() {
        final ProfileGiftPlacement.Inputs inputs = rest();
        inputs.gates.suck = 1.0;
        inputs.suckCenterY = 40.0;
        final ProfileGiftPlacement.Placement p = new ProfileGiftPlacement.Placement();
        ProfileGiftPlacement.place(moment(260, 150, -20, 26, 1), null, inputs, 0.0, false, p);
        assertEquals(200.0, p.x, 1e-6);
        assertEquals(40.0, p.y, 1e-6);
        assertEquals(0.0, p.alpha, 0);
        assertEquals(26.0 * 0.3, p.radius, 1e-6);
        assertFalse(p.isFront);
    }

    @Test
    public void farDropsAreDrawnInLater() {
        final ProfileGiftPlacement.Inputs inputs = rest();
        inputs.gates.suck = 0.3;
        final ProfileGiftPlacement.Placement p = new ProfileGiftPlacement.Placement();
        ProfileGiftPlacement.place(moment(450, 136, 0, 22, 2), null, inputs, 0.0, false, p);
        assertEquals(450.0, p.x, 1e-6);
        assertEquals(136.0, p.y, 1e-6);
        assertEquals(0.0, p.sucked, 0);
    }

    @Test
    public void thePullSpreadsTheDropsFromTheAvatar() {
        final ProfileGiftPlacement.Inputs inputs = rest();
        inputs.stretch = 100.0;
        final ProfileGiftPlacement.Placement p = new ProfileGiftPlacement.Placement();
        ProfileGiftPlacement.place(moment(300, 136, 0, 30, 0), null, inputs, 0.0, false, p);
        assertEquals(345.0, p.x, 1e-6);
        assertEquals(196.0, p.y, 1e-6);
    }

    @Test
    public void theSpringsMoveOnlyWithTheClock() {
        final ProfileGiftPlacement.Inputs inputs = rest();
        inputs.stretch = 100.0;
        final ProfileGiftPlacement.Placement p = new ProfileGiftPlacement.Placement();
        final ProfileGiftPlacement.Flight f = ProfileGiftPlacement.place(moment(300, 136, 0, 30, 0), new ProfileGiftPlacement.Flight(0, 0), inputs, 1.0 / 60.0, true, p);
        assertTrue(f.spread > 0.0);
        assertTrue(f.spread < 45.0);
        assertEquals(45.0, f.spreadTarget, 1e-6);
    }

    @Test
    public void thePhotoScattersAndMeltsTheDrops() {
        final ProfileGiftPlacement.Inputs inputs = rest();
        inputs.gates.scatterTarget = 1.0;
        final ProfileGiftPlacement.Placement p = new ProfileGiftPlacement.Placement();
        ProfileGiftPlacement.place(moment(300, 136, 0, 30, 0), null, inputs, 0.0, false, p);
        assertEquals(1.0, p.out, 0);
        assertEquals(0.0, p.alpha, 0);
        assertEquals(24.0, p.radius, 1e-6);
    }

    @Test
    public void gates() {
        final ProfileGiftPlacement.Gates g = new ProfileGiftPlacement.Gates();
        ProfileGiftPlacement.gates(false, 0.0, true, 0.0, g);
        assertEquals(1.0, g.shown, 0);
        assertTrue(g.isInteractive);
        assertFalse(g.isGone);
        ProfileGiftPlacement.gates(true, 0.0, true, 0.0, g);
        assertFalse(g.isInteractive);
        ProfileGiftPlacement.gates(false, 0.0, true, 0.8, g);
        assertTrue(g.isGone);
        assertEquals(1.0, g.suck, 0);
        ProfileGiftPlacement.gates(false, 0.3, true, 0.0, g);
        assertEquals(1.0, g.scatterTarget, 0);
    }

    @Test
    public void springIsExact() {
        final ProfileSpring a = new ProfileSpring(0.4, 0.3);
        a.advance(0, 0, 1, 0.2);
        final double v1 = a.value, vel1 = a.velocity;
        a.advance(v1, vel1, 1, 0.2);
        final ProfileSpring b = new ProfileSpring(0.4, 0.3).advance(0, 0, 1, 0.4);
        assertEquals(b.value, a.value, 1e-9);
        assertEquals(b.velocity, a.velocity, 1e-9);
    }

    @Test
    public void sparkles_seedLayoutAndPacking() {
        final ProfileGiftSparkles a = new ProfileGiftSparkles();
        final ProfileGiftSparkles b = new ProfileGiftSparkles();
        assertEquals(16, a.stars.length);
        int back = 0, keep = 0;
        for (int i = 0; i < 16; i++) {
            assertEquals(a.stars[i].x, b.stars[i].x, 0);
            assertEquals(a.stars[i].y, b.stars[i].y, 0);
            if (!a.stars[i].front) back++;
            if (a.stars[i].keep) keep++;
            final double r = Math.hypot(a.stars[i].x, a.stars[i].y);
            assertTrue(r >= 0.15 - 1e-9 && r <= 0.77 + 1e-9);
        }
        assertEquals(6, back);
        assertEquals(8, keep);
        final float[] out = new float[16 * 8];
        assertEquals(16, a.packed(30, 0, 0, 0, out));
        assertEquals(8, a.packed(30, 0, 1, 0, out));
    }

    @Test
    public void sparkles_shakeStirsAndSettles() {
        final ProfileGiftSparkles s = new ProfileGiftSparkles();
        double cx = 100;
        s.step(1.0 / 60.0, cx, 100, 30, 0, 0);
        for (int i = 0; i < 30; i++) {
            cx = 100.0 + (i % 2 == 0 ? 25.0 : -25.0);
            s.step(1.0 / 60.0, cx, 100, 30, 0, 0);
        }
        assertTrue(s.getStir() > 0.1);
        for (int i = 0; i < 600; i++) {
            s.step(1.0 / 60.0, cx, 100, 30, 0, 0);
        }
        assertTrue(s.getStir() < 0.01);
        for (ProfileGiftSparkles.Star star : s.stars) {
            assertTrue(Math.hypot(star.x, star.y) <= 0.88 + 1e-6);
        }
    }
}
