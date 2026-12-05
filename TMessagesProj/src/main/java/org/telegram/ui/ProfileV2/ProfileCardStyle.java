package org.telegram.ui.ProfileV2;

import android.graphics.Color;

/**
 * The info cards over a colored profile's page (after iOS's {@code ProfileCardStyle}, a bit brighter): the page's color
 * under the card lifted toward white (lowered toward black on the lightest pages), so the card reads as a lighter pane of
 * the page. The texts are not tinted by the color: white values and a translucent white label on a card that white reads
 * on (3:1), near-black ones on a light card. The cards lie below the middle of the screen, on the gradient's edge color,
 * so the style is computed from it.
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
        final float[] card;
        if (lightness > 80f) {
            // a very light page: a lighter card would vanish, it goes a little darker
            card = mix(e, BLACK, 0.07f);
        } else {
            // brighter on the darkest pages, so the card still shows
            final float lift = lightness < 26f ? 0.14f : 0.11f;
            card = mix(e, WHITE, lift);
        }
        final ProfileCardStyle style;
        if (contrast(WHITE, card) >= 3f) {
            style = new ProfileCardStyle(toColor(card), 0xB3FFFFFF, 0xFFFFFFFF, 0x26FFFFFF, false);
        } else {
            style = new ProfileCardStyle(toColor(card), 0x99000000, 0xE6000000, 0x1F000000, true);
        }
        cachedEdge = edge;
        cached = style;
        return style;
    }

    private static final float[] BLACK = {0f, 0f, 0f};
    private static final float[] WHITE = {1f, 1f, 1f};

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
