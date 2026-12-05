/*
 * Reply Without Scrolling, after riveaux's concept (https://github.com/riveauxmia/telegram-reply-without-scrolling).
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.ReplyWithoutScrolling;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.ui.Components.ButtonBounce;
import org.telegram.ui.Components.Text;

/**
 * The "Your reply" plate of one message cell: the stock reply block (a colored line, the title and the beginning of the
 * reply) on the wallpaper's service backdrop, under the original's bubble, on the bubble's side. One reply reads
 * "Your reply", several "Your N replies" (the preview shows the latest one), a failed one "Not sent · Tap to retry" in red.
 * <p>
 * The cell owns the drawing of the backdrop (it has the service shader); this class lays out the texts, keeps the
 * plate's rect for touches and gives the press effect.
 */
public final class ReplyStayPlate {

    /** Between the bubble's body (or the sticker, or the bot buttons under the bubble) and the plate. */
    public static final int GAP_TOP_DP = 3;
    public static final int HEIGHT_DP = 42;
    public static final int GAP_BOTTOM_DP = 4;
    /** Left of the texts: the inset, the line and the space after it. */
    private static final int TEXT_LEFT_DP = 10 + 3 + 8;
    private static final int TEXT_RIGHT_DP = 12;

    private static final int LINE_COLOR = 0xFFA78BFA;
    private static final int LINE_COLOR_FAILED = 0xFFFF6B6B;

    private final View parent;
    private final ButtonBounce bounce;
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private Text title;
    private Text preview;
    private boolean failed;
    private float width;
    private boolean pressed;
    /** Where the plate was drawn last, in the cell's content coordinates (as {@code ChatMessageCell.getEventY}). */
    public final RectF rect = new RectF();
    /** False while the plate goes away (its texts stay for the fade-out). */
    public boolean visible;

    public ReplyStayPlate(View parent) {
        this.parent = parent;
        this.bounce = new ButtonBounce(parent, 1f, 3f);
    }

    /** The cell's height under the bubble taken by the plate. */
    public static int padding() {
        return dp(GAP_TOP_DP + HEIGHT_DP + GAP_BOTTOM_DP);
    }

    public float getWidth() {
        return width;
    }

    public boolean isFailed() {
        return failed;
    }

    /** Lays the plate out for {@code plate}; {@code maxWidth} is the widest it may be. */
    public void set(ReplyStayIndex.Plate plate, int maxWidth) {
        visible = true;
        final ReplyStayIndex.Reply shown = plate.shown();
        failed = plate.hasFailed();
        final CharSequence titleText;
        final CharSequence previewText;
        if (failed) {
            titleText = LocaleController.getString(R.string.ReplyStayNotSent);
            previewText = LocaleController.getString(R.string.ReplyStayTapToRetry);
        } else {
            final int count = plate.count();
            titleText = count > 1 ? LocaleController.formatPluralString("ReplyStayReplies", count) : LocaleController.getString(R.string.ReplyStayYourReply);
            previewText = previewOf(shown == null ? null : shown.message);
        }
        title = new Text(titleText, 13, AndroidUtilities.bold());
        final Text p = new Text("", 13);
        p.setText(Emoji.replaceEmoji(previewText, p.paint.getFontMetricsInt(), false));
        preview = p;
        // the width the texts would like; the cell widens it to the bubble's and the texts fade out at its end
        width = Math.min(maxWidth, dp(TEXT_LEFT_DP + TEXT_RIGHT_DP) + Math.max(dp(80), Math.max(title.getCurrentWidth(), preview.getCurrentWidth())));
    }

    private static CharSequence previewOf(MessageObject message) {
        if (message == null) {
            return "";
        }
        if (message.isVoice()) {
            final int duration = (int) Math.round(message.getDuration());
            return LocaleController.formatString(R.string.ReplyStayVoice, AndroidUtilities.formatShortDuration(duration));
        }
        CharSequence text = !TextUtils.isEmpty(message.caption) ? message.caption : message.messageText;
        if (text == null) {
            return "";
        }
        String s = text.toString().replace('\n', ' ');
        if (s.length() > 200) {
            s = s.substring(0, 200);
        }
        return s;
    }

    /** The texts and the line, after the cell drew the backdrop into {@link #rect}. */
    public void drawContent(Canvas canvas, int textColor, float alpha) {
        if (title == null || preview == null) {
            return;
        }
        final float r = dp(1.5f);
        linePaint.setColor(failed ? LINE_COLOR_FAILED : LINE_COLOR);
        linePaint.setAlpha((int) (255 * alpha));
        final float lineLeft = rect.left + dp(10);
        canvas.drawRoundRect(lineLeft, rect.top + dp(7), lineLeft + dp(3), rect.bottom - dp(7), r, r, linePaint);
        final float textLeft = rect.left + dp(TEXT_LEFT_DP);
        final float textWidth = Math.max(dp(20), rect.right - dp(TEXT_RIGHT_DP) - textLeft);
        title.ellipsize(textWidth);
        preview.ellipsize(textWidth);
        // two lines centered in the plate, as in the stock reply block
        title.draw(canvas, textLeft, rect.top + dp(13), failed ? LINE_COLOR_FAILED : textColor, alpha);
        preview.draw(canvas, textLeft, rect.top + dp(29), textColor, alpha * .85f);
    }

    /** The press effect: the plate shrinks to 0.95 while it is held. */
    public float getScale() {
        return bounce.getScale(.05f);
    }

    /**
     * A touch on the plate; {@code y} is in the cell's content coordinates. Returns whether the plate takes the touch,
     * and calls {@code onTap} on a release over it.
     */
    public boolean onTouch(int action, float x, float y, Runnable onTap) {
        if (!visible) {
            pressed = false;
            return false;
        }
        final boolean inside = rect.contains(x, y);
        if (action == MotionEvent.ACTION_DOWN) {
            if (inside) {
                pressed = true;
                bounce.setPressed(true);
                return true;
            }
            return false;
        }
        if (!pressed) {
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (!inside) {
                pressed = false;
                bounce.setPressed(false);
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            pressed = false;
            bounce.setPressed(false);
            if (inside && onTap != null) {
                parent.playSoundEffect(android.view.SoundEffectConstants.CLICK);
                onTap.run();
            }
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            pressed = false;
            bounce.setPressed(false);
            return true;
        }
        return true;
    }
}
