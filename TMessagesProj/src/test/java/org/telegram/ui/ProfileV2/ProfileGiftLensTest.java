package org.telegram.ui.ProfileV2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The drops' lens, ported from Telegram-iOS {@code ProfileGiftOrbitsTests}' lens tests. */
public class ProfileGiftLensTest {

    @Test
    public void lensProfile_demoCurveAtTheStrength() {
        assertEquals(3.5, ProfileGiftDropShaders.LENS_STRENGTH, 1e-9);
        assertEquals(0.3, ProfileGiftDropShaders.lensProfile(0.0), 1e-9);
        assertEquals(1.0 + 0.42 * 3.5, ProfileGiftDropShaders.lensProfile(1.0), 1e-9);
        double last = ProfileGiftDropShaders.lensProfile(0.0);
        for (int i = 1; i <= 20; i++) {
            final double value = ProfileGiftDropShaders.lensProfile(i / 20.0);
            assertTrue(value > last);
            last = value;
        }
    }

    /** The capture reaches past the largest shift (the rim's, plus the sway's 0.02 r). */
    @Test
    public void lensAmount_boundsTheShift() {
        for (double radius : new double[] { 8.0, 20.0, 34.0 }) {
            double largest = 0.0;
            for (int i = 0; i <= 50; i++) {
                final double rho = i / 50.0;
                final double shift = rho * radius * (ProfileGiftDropShaders.lensProfile(rho) - 1.0);
                largest = Math.max(largest, Math.abs(shift) + 0.02 * radius);
            }
            assertTrue(largest < ProfileGiftDropShaders.lensAmount(radius));
            assertTrue(ProfileGiftDropShaders.lensAmount(radius) < largest * 1.2);
            final double side = ProfileGiftDropShaders.lensSide(radius);
            assertEquals(0.0, side % 32.0, 1e-9);
            assertTrue(side / 2.0 >= radius + ProfileGiftDropShaders.lensAmount(radius));
        }
    }
}
