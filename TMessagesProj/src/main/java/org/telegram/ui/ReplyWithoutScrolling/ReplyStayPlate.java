/*
 * Reply Without Scrolling, after riveaux's concept (https://github.com/riveauxmia/telegram-reply-without-scrolling).
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.ReplyWithoutScrolling;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.graphics.Canvas;
import android.graphics.RectF;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.ButtonBounce;
import org.telegram.ui.Components.ReplyMessageLine;
import org.telegram.ui.Components.Text;

/**
 * The "Your reply" plate of one message cell: Telegram's own reply block (the colored line, the tinted background, the
 * name and the beginning of the message, drawn with {@link ReplyMessageLine} and the reply paints) at the bottom of the
 * original's bubble, with the name replaced by "Your reply" ("Your N replies" for several, the preview showing the latest)
 * in violet, or "Not sent" with "Tap to retry" in red for a failed reply.
 */
public final class ReplyStayPlate {

    /** Above the block (under the message's time row) and below it (to the bubble's edge). */
    private static final int GAP_TOP_DP = 2;
    private static final int GAP_BOTTOM_DP = 7;
    /** Inside the block: after the line on the left, and on the right. */
    private static final int TEXT_LEFT_DP = 10;
    private static final int TEXT_RIGHT_DP = 8;

    private final View parent;
    private final ButtonBounce bounce;
    public final ReplyMessageLine line;

    private Text title;
    private Text preview;
    private boolean failed;
    private float textWidth;
    private boolean pressed;
    /** The block as last drawn, in the cell's content coordinates (as {@code ChatMessageCell.getEventY}). */
    public final RectF rect = new RectF();
    /** False while the plate goes away (its texts stay for the fade-out). */
    public boolean visible;

    public ReplyStayPlate(View parent) {
        this.parent = parent;
        this.bounce = new ButtonBounce(parent, 2.0f, 2.0f);
        this.line = new ReplyMessageLine(parent);
    }

    public boolean isFailed() {
        return failed;
    }

    /** The block's height, from the reply paints (as the stock reply block's). */
    public int blockHeight() {
        return (int) (dp(11) + (title != null ? title.getHeight() : Theme.chat_replyNamePaint.getTextSize()) + (preview != null ? preview.getHeight() : Theme.chat_replyTextPaint.getTextSize()));
    }

    /** The height the plate adds at the bottom of the bubble. */
    public int innerHeight() {
        return dp(GAP_TOP_DP + GAP_BOTTOM_DP) + blockHeight();
    }

    /** Where the block starts under the area the plate adds at the bottom of the bubble. */
    public static int blockTopInArea() {
        return dp(GAP_TOP_DP);
    }

    /** The width the block's texts would like, with the block's own paddings (not the bubble's). */
    public int neededWidth() {
        return (int) Math.ceil(dp(3 + TEXT_LEFT_DP + TEXT_RIGHT_DP) + textWidth);
    }

    /** Lays the plate out for {@code plate}. */
    public void set(ReplyStayIndex.Plate plate, Theme.ResourcesProvider resourcesProvider) {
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
        title = new Text(titleText, 14, AndroidUtilities.bold()).setTextSizePx(Theme.chat_replyNamePaint.getTextSize());
        final Text p = new Text("", 14).setTextSizePx(Theme.chat_replyTextPaint.getTextSize());
        p.setText(Emoji.replaceEmoji(previewText, p.paint.getFontMetricsInt(), false));
        preview = p;
        textWidth = Math.max(title.getCurrentWidth(), preview.getCurrentWidth());
        final boolean dark = resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark();
        line.setSimpleColor(Theme.getColor(failed ? Theme.key_text_RedBold : Theme.key_avatar_nameInMessageViolet, resourcesProvider), dark);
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

    /** Draws the block into {@link #rect} (set by the cell). */
    public void draw(Canvas canvas, int textColor, float alpha) {
        if (title == null || preview == null || alpha <= 0f) {
            return;
        }
        canvas.save();
        final float s = bounce.getScale(0.0125f);
        canvas.scale(s, s, rect.centerX(), rect.centerY());
        line.drawBackground(canvas, rect, 6, 6, 6, alpha);
        line.drawLine(canvas, rect, alpha);
        final float textLeft = rect.left + dp(3 + TEXT_LEFT_DP - 2);
        final float maxText = Math.max(dp(20), rect.right - dp(TEXT_RIGHT_DP) - textLeft);
        title.ellipsize(maxText);
        preview.ellipsize(maxText);
        final float titleCy = rect.top + dp(5.5f) + title.getHeight() / 2f;
        final float previewCy = rect.bottom - dp(5.5f) - preview.getHeight() / 2f;
        title.draw(canvas, textLeft, titleCy, line.getColor(), alpha);
        preview.draw(canvas, textLeft, previewCy, textColor, alpha);
        canvas.restore();
    }

    /**
     * A touch on the block; {@code y} is in the cell's content coordinates. Returns whether the block takes the touch,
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
                parent.playSoundEffect(SoundEffectConstants.CLICK);
                onTap.run();
            }
            return true;
        }
        pressed = false;
        bounce.setPressed(false);
        return true;
    }
}
