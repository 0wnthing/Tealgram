package org.telegram.ui.WordBan;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.FrameLayout;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Emoji;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;

/**
 * The word at the top of the ban sheet, large, showing the choice below it: as it is; with the strip pressed over it;
 * or, once something is typed for Replace, moved back behind the replacement (smaller, blurred, fading downwards)
 * while the replacement appears in front, letter by letter.
 */
@SuppressLint("ViewConstructor")
public class WordBanPreviewView extends FrameLayout {

    private final Theme.ResourcesProvider resourcesProvider;
    private final String word;
    private final TextPaint wordPaint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
    private final android.graphics.Rect wordBounds = new android.graphics.Rect();
    private final AnimatedTextView replacementView;

    private int mode;
    private boolean hasReplacement;

    /** 0..1: the word moved back behind the replacement. */
    private float behind;
    /** 0..1: the word in the placeholder colour (Replace with nothing typed yet). */
    private float hint;
    /** 0..1: the strip shown (fades when leaving Censored). */
    private float stripAlpha;
    /** Uptime the strip started being pressed on. */
    private long pressStart;
    private ValueAnimator behindAnimator, hintAnimator, stripAnimator;

    public WordBanPreviewView(Context context, String word, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.word = word;
        this.resourcesProvider = resourcesProvider;
        setWillNotDraw(false);
        wordPaint.setTypeface(AndroidUtilities.bold());
        wordPaint.setTextSize(AndroidUtilities.dp(34));

        replacementView = new AnimatedTextView(context, false, true, false);
        replacementView.setTypeface(AndroidUtilities.bold());
        replacementView.setTextSize(AndroidUtilities.dp(34));
        replacementView.setGravity(Gravity.CENTER);
        replacementView.setEllipsizeByGradient(true);
        // Each letter at once, also when typing faster than the letters appear.
        replacementView.getDrawable().setAllowCancel(true);
        replacementView.setAnimationProperties(0.4f, 0, 320, CubicBezierInterpolator.EASE_OUT_QUINT);
        replacementView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        addView(replacementView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 48, Gravity.CENTER, 16, 10, 16, 0));
    }

    public void set(int mode, CharSequence replacement, boolean animated) {
        boolean wasCensor = this.mode == WordBanRule.MODE_CENSOR;
        this.mode = mode;
        hasReplacement = mode == WordBanRule.MODE_REPLACE && !TextUtils.isEmpty(replacement);
        // A copy (toString): the field's own text keeps changing as the user types, and emoji spans put into it would
        // break the keyboard's composing.
        if (hasReplacement) {
            // A long replacement gets smaller to fit; past the smallest size its end fades out.
            final int viewWidth = getWidth() > 0 ? getWidth() : AndroidUtilities.displaySize.x;
            // 16 on the sides, and as much again inside: the view fades its last 16, on the right.
            final float available = viewWidth - AndroidUtilities.dp(64);
            final float width = wordPaint.measureText(replacement.toString());
            final float fit = width > available && width > 0 ? available / width : 1f;
            replacementView.setTextSize(Math.max(AndroidUtilities.dp(14), AndroidUtilities.dp(34) * fit));
        }
        CharSequence shown = hasReplacement ? Emoji.replaceEmoji(replacement.toString(), replacementView.getPaint().getFontMetricsInt(), false) : "";
        replacementView.setText(shown, animated);

        float behindTo = hasReplacement ? 1f : 0f;
        float hintTo = mode == WordBanRule.MODE_REPLACE && !hasReplacement ? 1f : 0f;
        float stripTo = mode == WordBanRule.MODE_CENSOR ? 1f : 0f;
        if (!animated) {
            behind = behindTo;
            hint = hintTo;
            stripAlpha = stripTo;
            pressStart = 0;
            invalidate();
            return;
        }
        behindAnimator = animate(behindAnimator, behind, behindTo, v -> behind = v);
        hintAnimator = animate(hintAnimator, hint, hintTo, v -> hint = v);
        if (mode == WordBanRule.MODE_CENSOR && !wasCensor) {
            if (stripAnimator != null) {
                stripAnimator.cancel();
            }
            stripAlpha = 1f;
            pressStart = SystemClock.uptimeMillis();
            invalidate();
        } else if (mode != WordBanRule.MODE_CENSOR) {
            stripAnimator = animate(stripAnimator, stripAlpha, stripTo, v -> stripAlpha = v);
        }
    }

    private interface FloatSetter {
        void set(float v);
    }

    private ValueAnimator animate(ValueAnimator old, float from, float to, FloatSetter setter) {
        if (old != null) {
            old.cancel();
        }
        if (from == to) {
            return null;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(from, to);
        animator.addUpdateListener(a -> {
            setter.set((float) a.getAnimatedValue());
            invalidate();
        });
        animator.setDuration(320);
        animator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        animator.start();
        return animator;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(84), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int textColor = Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider);
        final int hintColor = Theme.getColor(Theme.key_dialogTextHint, resourcesProvider);
        int color = ColorUtils.blendARGB(textColor, hintColor, Math.max(hint, behind * 0.6f));

        float width = wordPaint.measureText(word);
        float available = getWidth() - AndroidUtilities.dp(40);
        float fit = width > available && width > 0 ? available / width : 1f;
        float scale = fit * AndroidUtilities.lerp(1f, 0.62f, behind);

        float ascent = wordPaint.ascent();
        float descent = wordPaint.descent();
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f + AndroidUtilities.dp(5) - AndroidUtilities.dp(26) * behind;
        float baseline = -(ascent + descent) / 2f;

        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(scale, scale);
        if (behind > 0.02f) {
            wordPaint.setMaskFilter(new BlurMaskFilter(AndroidUtilities.dp(3.5f) * behind, BlurMaskFilter.Blur.NORMAL));
            int top = ColorUtils.setAlphaComponent(color, (int) (Color.alpha(color) * AndroidUtilities.lerp(1f, 0.75f, behind)));
            int bottom = ColorUtils.setAlphaComponent(color, (int) (Color.alpha(color) * AndroidUtilities.lerp(1f, 0f, behind)));
            wordPaint.setShader(new LinearGradient(0, baseline + ascent, 0, baseline + descent, top, bottom, Shader.TileMode.CLAMP));
        } else {
            wordPaint.setMaskFilter(null);
            wordPaint.setShader(null);
        }
        wordPaint.setColor(color);
        canvas.drawText(word, -width / 2f, baseline, wordPaint);
        wordPaint.setShader(null);
        wordPaint.setMaskFilter(null);

        if (stripAlpha > 0f) {
            float progress = 1f;
            if (pressStart != 0) {
                progress = Math.min(1f, (SystemClock.uptimeMillis() - pressStart) / (float) (WordBan.PRESS_DURATION + 120));
                if (progress < 1f) {
                    invalidate();
                } else {
                    pressStart = 0;
                }
            }
            // Over the whole word, tall letters and tails included.
            wordPaint.getTextBounds(word, 0, word.length(), wordBounds);
            WordBanSpan.drawStrip(canvas, -width / 2f, baseline + wordBounds.exactCenterY(), width, wordBounds.height() + AndroidUtilities.dp(8), textColor, (int) (255 * stripAlpha), -1.2f, progress);
        }
        canvas.restore();
    }
}
