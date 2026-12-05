package org.telegram.ui.ProfileV2;

import android.graphics.Color;

/**
 * The info cards over a colored profile's page, as iOS draws them ({@code ProfileCardStyle}): the page's color under the
 * card darkened (black in overlay blend, then black), so the card is a darker, solid pane of the page; on the darkest
 * pages it is lifted with white instead. White values, and a soft label lifted toward white until it reads (contrast
 * 3.5:1) and is barely tinted (saturation at most 0.3). The cards lie below the middle of the screen, on the gradient's
 * edge color, so the style is computed from it.
 */
public final class ProfileCardStyle {

    /** The card's fill, opaque. */
    public final int card;
    /** A row's label (the "mobile", "bio", "username" under the values) and the icons. */
    public final int label;
    /** A row's value and the action rows' titles (destructive ones too, as on iOS: the theme's red does not read). */
    public final int value;
    /** The separators between the rows. */
    public final int separator;
    /** Whether the texts are dark (a light card). */
    public final boolean darkText;

    private ProfileCardStyle(int card, int label, int value, int separator, boolean darkText) {
        this.card = card;
        this.label = label;
        this.value = value;
        this.separator = separator;
        this.darkText = darkText;
    }

    private static int cachedEdge;
    private static ProfileCardStyle cached;

    /** The style over a page whose gradient ends in {@code edge} (its alpha is ignored). */
    public static ProfileCardStyle of(int edge) {
        edge |= 0xFF000000;
        final ProfileCardStyle c = cached;
        if (c != null && cachedEdge == edge) {
            return c;
        }
        final float[] e = rgb(edge);
        final float lightness = lightness(e);
        final float darken, shade, lift;
        if (lightness < 26f) {
            darken = 0f;
            shade = 0f;
            lift = 0.06f;
        } else {
            final float x = clamp((lightness - 52f) / (66f - 52f));
            final float t = x * x * (3f - 2f * x);
            darken = 0.2f * DEPTH;
            shade = (0.1f + 0.08f * t) * DEPTH;
            lift = 0f;
        }
        final float[] card = mix(mix(overlay(e, BLACK, darken), BLACK, shade), WHITE, lift);
        final ProfileCardStyle style;
        if (contrast(WHITE, card) >= 3f) {
            final float[] soft = overlay(overlay(card, WHITE, 1f), WHITE, 0.5f);
            float[] label = soft;
            float k = 0f;
            while ((saturation(label) > 0.3f || contrast(label, card) < 3.5f) && k < 0.7f) {
                k += 0.02f;
                label = mix(soft, WHITE, k);
            }
            style = new ProfileCardStyle(toColor(card), toColor(label), 0xFFFFFFFF, 0x26FFFFFF, false);
        } else {
            // a card white does not read on (iOS has none so light): near-black texts
            style = new ProfileCardStyle(toColor(card), 0x99000000, 0xE6000000, 0x1F000000, true);
        }
        cachedEdge = edge;
        cached = style;
        return style;
    }

    /** iOS's prototype darkens to this share of the mock's depth. */
    private static final float DEPTH = 0.6f;

    private static final float[] BLACK = {0f, 0f, 0f};
    private static final float[] WHITE = {1f, 1f, 1f};

    /** An overlay blend of {@code blend} at {@code amount}, per sRGB channel. */
    private static float[] overlay(float[] base, float[] blend, float amount) {
        final float[] out = new float[3];
        for (int i = 0; i < 3; i++) {
            final float b = base[i], src = blend[i];
            final float overlaid = b < 0.5f ? 2f * b * src : 1f - 2f * (1f - b) * (1f - src);
            out[i] = b + (overlaid - b) * amount;
        }
        return out;
    }

    private static float saturation(float[] c) {
        final float high = Math.max(c[0], Math.max(c[1], c[2]));
        final float low = Math.min(c[0], Math.min(c[1], c[2]));
        return high > 0f ? (high - low) / high : 0f;
    }

    private static float[] mix(float[] a, float[] b, float t) {
        return new float[]{a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t};
    }

    private static float linear(float c) {
        return c <= 0.04045f ? c / 12.92f : (float) Math.pow((c + 0.055f) / 1.055f, 2.4f);
    }

    private static float luminance(float[] c) {
        return 0.2126f * linear(c[0]) + 0.7152f * linear(c[1]) + 0.0722f * linear(c[2]);
    }

    /** CIELAB L*, 0…100. */
    private static float lightness(float[] c) {
        final float y = luminance(c);
        return y > 0.008856f ? 116f * (float) Math.cbrt(y) - 16f : 903.3f * y;
    }

    private static float contrast(float[] a, float[] b) {
        final float la = luminance(a), lb = luminance(b);
        return (Math.max(la, lb) + 0.05f) / (Math.min(la, lb) + 0.05f);
    }

    private static float clamp(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    private static float[] rgb(int color) {
        return new float[]{Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f};
    }

    private static int toColor(float[] c) {
        return Color.rgb(Math.round(clamp(c[0]) * 255f), Math.round(clamp(c[1]) * 255f), Math.round(clamp(c[2]) * 255f));
    }
}
