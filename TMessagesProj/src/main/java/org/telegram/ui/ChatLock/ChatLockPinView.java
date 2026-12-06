package org.telegram.ui.ChatLock;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;

/**
 * The keypad Chat Lock asks with: a title, four dots and a number pad for a PIN, or a field for a password. It knows
 * nothing about what the answer is for; {@link ChatLockSheet} decides.
 */
public class ChatLockPinView extends LinearLayout {

    public interface Listener {
        /** The user finished typing: four digits, or a password and Done. */
        void onEntered(String secret);

        /** Only shown when {@link #setFingerprintVisible} is on. */
        void onFingerprint();

        /** Only shown when {@link #setSwitchText} gave it a text. */
        void onSwitch();
    }

    private final Theme.ResourcesProvider resourcesProvider;
    private final TextView titleView;
    private final TextView subtitleView;
    private final DotsView dotsView;
    private final EditTextBoldCursor passwordField;
    private final TextView doneButton;
    private final LinearLayout keypad;
    private final TextView switchView;
    private ImageView fingerprintKey;
    private final ImageView lock;
    /** How filled each dot is, 0..1, animated toward its digit being there or not. */
    private final float[] dotFill = new float[ChatLockState.PIN_LENGTH];
    private final ValueAnimator[] dotAnimators = new ValueAnimator[ChatLockState.PIN_LENGTH];
    private Listener listener;

    private final StringBuilder digits = new StringBuilder();
    private int pinType = ChatLockState.PIN_TYPE_PIN;
    private boolean enabled = true;
    private CharSequence subtitleText;

    public ChatLockPinView(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        setPadding(0, dp(20), 0, dp(12));

        lock = new ImageView(context);
        lock.setImageResource(R.drawable.ic_lock_header);
        lock.setColorFilter(new PorterDuffColorFilter(color(Theme.key_featuredStickers_addButton), PorterDuff.Mode.SRC_IN));
        lock.setScaleType(ImageView.ScaleType.CENTER);
        addView(lock, LayoutHelper.createLinear(48, 48, Gravity.CENTER_HORIZONTAL));

        titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(color(Theme.key_dialogTextBlack));
        titleView.setGravity(Gravity.CENTER);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        addView(titleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 24, 10, 24, 0));

        subtitleView = new TextView(context);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        subtitleView.setTextColor(color(Theme.key_dialogTextGray3));
        subtitleView.setGravity(Gravity.CENTER);
        subtitleView.setMinLines(2);
        subtitleView.setMaxLines(3);
        addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 32, 6, 32, 0));

        dotsView = new DotsView(context);
        addView(dotsView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 36, Gravity.CENTER_HORIZONTAL, 0, 8, 0, 8));

        passwordField = new EditTextBoldCursor(context);
        passwordField.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        passwordField.setTextColor(color(Theme.key_dialogTextBlack));
        passwordField.setCursorColor(color(Theme.key_dialogTextBlack));
        passwordField.setLineColors(color(Theme.key_windowBackgroundWhiteInputField), color(Theme.key_windowBackgroundWhiteInputFieldActivated), color(Theme.key_text_RedRegular));
        passwordField.setBackground(null);
        passwordField.setGravity(Gravity.CENTER);
        passwordField.setSingleLine(true);
        passwordField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passwordField.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        passwordField.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitPassword();
                return true;
            }
            return false;
        });
        addView(passwordField, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, Gravity.CENTER_HORIZONTAL, 40, 8, 40, 8));

        doneButton = new TextView(context);
        doneButton.setGravity(Gravity.CENTER);
        doneButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        doneButton.setTypeface(AndroidUtilities.bold());
        doneButton.setTextColor(color(Theme.key_featuredStickers_buttonText));
        doneButton.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(8), color(Theme.key_featuredStickers_addButton), Theme.multAlpha(color(Theme.key_featuredStickers_buttonText), .15f)));
        doneButton.setOnClickListener(v -> submitPassword());
        addView(doneButton, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, Gravity.CENTER_HORIZONTAL, 24, 8, 24, 8));

        // Above the keypad, so the PIN / password switch is never under the navigation bar or the keyboard.
        switchView = new TextView(context);
        switchView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        switchView.setTextColor(color(Theme.key_featuredStickers_addButton));
        switchView.setGravity(Gravity.CENTER);
        switchView.setPadding(dp(12), dp(10), dp(12), dp(10));
        switchView.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(8), 0, color(Theme.key_listSelector)));
        switchView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onSwitch();
            }
        });
        switchView.setVisibility(GONE);
        addView(switchView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 4));

        keypad = new LinearLayout(context);
        keypad.setOrientation(VERTICAL);
        String[] labels = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "<"};
        for (int row = 0; row < 4; row++) {
            LinearLayout line = new LinearLayout(context);
            line.setOrientation(HORIZONTAL);
            line.setGravity(Gravity.CENTER_HORIZONTAL);
            for (int col = 0; col < 3; col++) {
                String label = labels[row * 3 + col];
                View key;
                if ("*".equals(label)) {
                    fingerprintKey = new ImageView(context);
                    fingerprintKey.setImageResource(R.drawable.fingerprint);
                    fingerprintKey.setScaleType(ImageView.ScaleType.CENTER);
                    fingerprintKey.setColorFilter(new PorterDuffColorFilter(color(Theme.key_dialogTextBlack), PorterDuff.Mode.SRC_IN));
                    fingerprintKey.setBackground(Theme.createCircleSelectorDrawable(color(Theme.key_listSelector), 0, 0));
                    fingerprintKey.setContentDescription(LocaleController.getString(R.string.ChatLockFingerprint));
                    fingerprintKey.setOnClickListener(v -> {
                        if (listener != null && enabled) {
                            listener.onFingerprint();
                        }
                    });
                    fingerprintKey.setVisibility(INVISIBLE);
                    key = fingerprintKey;
                } else if ("<".equals(label)) {
                    ImageView back = new ImageView(context);
                    back.setImageResource(R.drawable.filled_clear);
                    back.setScaleType(ImageView.ScaleType.CENTER);
                    back.setColorFilter(new PorterDuffColorFilter(color(Theme.key_dialogTextBlack), PorterDuff.Mode.SRC_IN));
                    back.setBackground(Theme.createCircleSelectorDrawable(color(Theme.key_listSelector), 0, 0));
                    back.setContentDescription(LocaleController.getString(R.string.AccDescrBackspace));
                    back.setOnClickListener(v -> deleteDigit());
                    back.setOnLongClickListener(v -> {
                        digits.setLength(0);
                        dotsView.invalidate();
                        return true;
                    });
                    key = back;
                } else {
                    TextView digit = new TextView(context);
                    digit.setText(label);
                    digit.setGravity(Gravity.CENTER);
                    digit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 26);
                    digit.setTextColor(color(Theme.key_dialogTextBlack));
                    digit.setBackground(Theme.createCircleSelectorDrawable(color(Theme.key_listSelector), 0, 0));
                    digit.setOnClickListener(v -> addDigit(label));
                    key = digit;
                }
                ScaleStateListAnimator.apply(key, .12f, 1.6f);
                line.addView(key, LayoutHelper.createLinear(64, 64, Gravity.CENTER, 14, 2, 14, 2));
            }
            keypad.addView(line, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
        addView(keypad, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 4, 0, 0));

        setPinType(ChatLockState.PIN_TYPE_PIN);
    }

    private int color(int key) {
        return Theme.getColor(key, resourcesProvider);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setTitle(CharSequence title) {
        if (titleView.getText() != null && titleView.getText().length() > 0 && !TextUtils.equals(titleView.getText(), title)) {
            // A new step (create, then repeat): the title fades in.
            titleView.setAlpha(0f);
            titleView.animate().alpha(1f).setDuration(200).start();
        }
        titleView.setText(title);
    }

    public void setSubtitle(CharSequence subtitle) {
        subtitleText = subtitle;
        subtitleView.setTextColor(color(Theme.key_dialogTextGray3));
        subtitleView.setText(subtitle);
    }

    /** A wrong PIN, a mismatch, a wait: shown in red with a shake, the digits cleared. */
    public void showError(CharSequence error) {
        subtitleView.setTextColor(color(Theme.key_text_RedRegular));
        subtitleView.setText(error);
        clear();
        AndroidUtilities.shakeViewSpring(pinType == ChatLockState.PIN_TYPE_PIN ? dotsView : passwordField, 8);
        try {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
        } catch (Exception ignore) {
        }
    }

    public void restoreSubtitle() {
        setSubtitle(subtitleText);
    }

    public void setPinType(int type) {
        pinType = type;
        boolean pin = type == ChatLockState.PIN_TYPE_PIN;
        dotsView.setVisibility(pin ? VISIBLE : GONE);
        keypad.setVisibility(pin ? VISIBLE : GONE);
        passwordField.setVisibility(pin ? GONE : VISIBLE);
        doneButton.setVisibility(pin ? GONE : VISIBLE);
        clear();
    }

    public int getPinType() {
        return pinType;
    }

    public void setDoneText(CharSequence text) {
        doneButton.setText(text);
    }

    public void setFingerprintVisible(boolean visible) {
        if (fingerprintKey != null) {
            fingerprintKey.setVisibility(visible ? VISIBLE : INVISIBLE);
        }
    }

    public void setSwitchText(CharSequence text) {
        boolean appearing = text != null && switchView.getVisibility() != VISIBLE;
        switchView.setText(text);
        switchView.setVisibility(text == null ? GONE : VISIBLE);
        if (appearing) {
            switchView.setAlpha(0f);
            switchView.animate().alpha(1f).setDuration(220).start();
        }
    }

    public void setInputEnabled(boolean enabled) {
        this.enabled = enabled;
        passwordField.setEnabled(enabled);
        doneButton.setEnabled(enabled);
        doneButton.setAlpha(enabled ? 1f : .5f);
    }

    public EditTextBoldCursor getPasswordField() {
        return passwordField;
    }

    public void clear() {
        digits.setLength(0);
        passwordField.setText("");
        for (int i = 0; i < dotFill.length; i++) {
            if (dotFill[i] > 0) {
                animateDot(i, false);
            }
        }
        dotsView.invalidate();
    }

    private void animateDot(int index, boolean fill) {
        if (index < 0 || index >= dotFill.length) {
            return;
        }
        if (dotAnimators[index] != null) {
            dotAnimators[index].cancel();
        }
        ValueAnimator animator = ValueAnimator.ofFloat(dotFill[index], fill ? 1f : 0f);
        animator.addUpdateListener(a -> {
            dotFill[index] = (float) a.getAnimatedValue();
            dotsView.invalidate();
        });
        animator.setDuration(fill ? 260 : 160);
        animator.setInterpolator(fill ? CubicBezierInterpolator.EASE_OUT_BACK : CubicBezierInterpolator.EASE_OUT);
        dotAnimators[index] = animator;
        animator.start();
    }

    /** The popup appearing: the content rises and fades in, the lock pops. */
    public void animateIn() {
        setAlpha(0f);
        setTranslationY(dp(16));
        animate().alpha(1f).translationY(0).setStartDelay(40).setDuration(320).setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT).start();
        lock.setScaleX(.5f);
        lock.setScaleY(.5f);
        lock.animate().scaleX(1f).scaleY(1f).setStartDelay(100).setDuration(380).setInterpolator(CubicBezierInterpolator.EASE_OUT_BACK).start();
    }

    /** The right PIN: a short pulse of the dots and the lock before the popup goes. */
    public void animateSuccess(Runnable end) {
        View target = pinType == ChatLockState.PIN_TYPE_PIN ? dotsView : passwordField;
        target.animate().scaleX(1.12f).scaleY(1.12f).setDuration(110).setInterpolator(CubicBezierInterpolator.EASE_OUT).withEndAction(() ->
                target.animate().scaleX(1f).scaleY(1f).setDuration(140).setInterpolator(CubicBezierInterpolator.EASE_OUT_BACK).start()).start();
        lock.animate().scaleX(1.15f).scaleY(1.15f).setDuration(110).withEndAction(() ->
                lock.animate().scaleX(1f).scaleY(1f).setDuration(140).start()).start();
        postDelayed(end, 200);
    }

    private void addDigit(String digit) {
        if (!enabled || digits.length() >= ChatLockState.PIN_LENGTH) {
            return;
        }
        digits.append(digit);
        animateDot(digits.length() - 1, true);
        if (digits.length() == ChatLockState.PIN_LENGTH) {
            final String secret = digits.toString();
            // Let the fourth dot show before the answer.
            postDelayed(() -> {
                if (listener != null && digits.toString().equals(secret)) {
                    listener.onEntered(secret);
                }
            }, 120);
        }
    }

    private void deleteDigit() {
        if (!enabled || digits.length() == 0) {
            return;
        }
        digits.setLength(digits.length() - 1);
        animateDot(digits.length(), false);
    }

    private void submitPassword() {
        if (!enabled) {
            return;
        }
        String secret = passwordField.getText() == null ? "" : passwordField.getText().toString();
        if (secret.isEmpty()) {
            AndroidUtilities.shakeViewSpring(passwordField, 8);
            return;
        }
        if (listener != null) {
            listener.onEntered(secret);
        }
    }

    private class DotsView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);

        DotsView(Context context) {
            super(context);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(1.5f));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int c = color(Theme.key_dialogTextBlack);
            fill.setColor(c);
            stroke.setColor(Theme.multAlpha(c, .4f));
            float r = dp(7);
            float gap = dp(22);
            float total = (ChatLockState.PIN_LENGTH - 1) * gap;
            float x = (getWidth() - total) / 2f;
            float y = getHeight() / 2f;
            for (int i = 0; i < ChatLockState.PIN_LENGTH; i++) {
                float f = Math.max(0f, dotFill[i]);
                float cx = x + i * gap;
                // The ring stays; the filled dot grows out of it (a little past full, then settles).
                canvas.drawCircle(cx, y, r - stroke.getStrokeWidth() / 2f, stroke);
                if (f > 0) {
                    fill.setAlpha((int) (255 * Math.min(1f, f)));
                    canvas.drawCircle(cx, y, r * f, fill);
                }
            }
        }
    }
}
