package org.telegram.ui.WordBan;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.style.ReplacementSpan;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.Components.CubicBezierInterpolator;

/**
 * A censored word: a strip of paper over it, in the text's colour, slightly tilted, with a soft shadow. Takes the
 * word's width, so the line doesn't move. A ban just made presses it on from left to right: the free end lifted and
 * bending until it lies flat.
 */
public class WordBanSpan extends ReplacementSpan {

    /** Uptime the strip starts being pressed on; 0: already flat. */
    private final long pressStart;
    /** A slight tilt, different from word to word, so the strips look stuck on by hand. */
    private final float tilt;

    private static final RectF rect = new RectF();
    private static final Paint stripPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public WordBanSpan(long pressStart, int seed) {
        this.pressStart = pressStart;
        int h = (seed * 7919 + 13) % 7;
        this.tilt = (h - 3) * 0.35f;
    }

    @Override
    public int getSize(@NonNull Paint paint, CharSequence text, int start, int end, @Nullable Paint.FontMetricsInt fm) {
        if (fm != null) {
            paint.getFontMetricsInt(fm);
        }
        return (int) Math.ceil(paint.measureText(text, start, end));
    }

    /** 0..1: how far the strip is pressed on. */
    public float progress() {
        if (pressStart == 0) {
            return 1f;
        }
        float t = (SystemClock.uptimeMillis() - pressStart) / (float) WordBan.PRESS_DURATION;
        return t >= 1f ? 1f : Math.max(0f, t);
    }

    @Override
    public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, @NonNull Paint paint) {
        float width = paint.measureText(text, start, end);
        Paint.FontMetrics fm = paint.getFontMetrics();
        drawStrip(canvas, x, y + (fm.ascent + fm.descent) / 2f, width, (fm.descent - fm.ascent) * 0.72f, paint.getColor(), paint.getAlpha(), tilt, progress());
    }

    /**
     * The strip over a word of {@code width} whose middle is at {@code centerY}, pressed on to {@code progress}.
     * Also the ban sheet's preview.
     */
    public static void drawStrip(Canvas canvas, float x, float centerY, float width, float height, int color, int alpha, float tilt, float progress) {
        if (progress <= 0f || width <= 0) {
            return;
        }
        final float overhang = AndroidUtilities.dp(1.5f);
        final float left = x - overhang;
        final float full = width + overhang * 2;
        final float radius = AndroidUtilities.dp(2);
        final float p = CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation(progress);

        stripPaint.setColor(color);
        stripPaint.setAlpha(alpha);
        shadowPaint.setColor(Color.BLACK);

        // Pressed part: flat, from the left to where the strip is pressed now.
        final float flat = full * p;
        // The free end: a part still held up, shorter and steeper the less is pressed.
        final float flap = Math.min(full - flat, full * 0.32f * (1f - p) + AndroidUtilities.dp(2) * (1f - p));
        final float lift = 28f * (1f - p);

        canvas.save();
        canvas.rotate(tilt, left + full / 2f, centerY);

        final int shadowAlpha = (int) (alpha * 0.16f);
        if (flat > 0) {
            shadowPaint.setAlpha(shadowAlpha);
            rect.set(left + AndroidUtilities.dp(0.5f), centerY - height / 2f + AndroidUtilities.dp(1.2f), left + flat + AndroidUtilities.dp(0.5f), centerY + height / 2f + AndroidUtilities.dp(1.2f));
            canvas.drawRoundRect(rect, radius, radius, shadowPaint);
            rect.set(left, centerY - height / 2f, left + flat, centerY + height / 2f);
            canvas.drawRoundRect(rect, radius, radius, stripPaint);
        }
        if (flap > 0.5f && lift > 0.1f) {
            canvas.save();
            canvas.rotate(-lift, left + flat, centerY + height / 2f);
            // Its shadow falls further the higher it is.
            shadowPaint.setAlpha((int) (shadowAlpha * (1f + (1f - p))));
            rect.set(left + flat, centerY - height / 2f + AndroidUtilities.dp(1.2f) + AndroidUtilities.dp(3) * (1f - p), left + flat + flap, centerY + height / 2f + AndroidUtilities.dp(1.2f) + AndroidUtilities.dp(3) * (1f - p));
            canvas.drawRoundRect(rect, radius, radius, shadowPaint);
            // The lifted end catches more light: a little lighter than the pressed part.
            stripPaint.setColor(ColorUtils.blendARGB(color, Color.WHITE, 0.12f * (1f - p)));
            stripPaint.setAlpha(alpha);
            rect.set(left + flat - radius, centerY - height / 2f, left + flat + flap, centerY + height / 2f);
            canvas.drawRoundRect(rect, radius, radius, stripPaint);
            canvas.restore();
        }
        canvas.restore();
    }
}
