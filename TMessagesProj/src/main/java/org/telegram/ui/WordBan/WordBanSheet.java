package org.telegram.ui.WordBan;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

/**
 * The Ban a Word sheet: the word, large, previewing the choice; Visible / Censored / Replace; the replacement; Similar
 * Words; and Ban Word with how long the ban lasts. For a word already banned it opens on its ban, with Save, and
 * Visible lifts the ban.
 */
@SuppressLint("ViewConstructor")
public class WordBanSheet extends BottomSheet {

    private static final int MODE_VISIBLE = 0;

    private final BaseFragment fragment;
    private final int account;
    private final long dialogId;
    private final String word;
    private final WordBanRule existing;

    private int mode;
    private int duration;
    private boolean similar;

    /** When the keyboard was last asked for (elapsed time). */
    private long keyboardShownTime;
    /** The menu is about to open, once the keyboard is closed. */
    private boolean durationsOpening;
    private ItemOptions durationsMenu;

    private final ScrollView scroll;
    private final WordBanPreviewView preview;
    private final TabsView tabs;
    private final TextView info;
    private final FrameLayout fieldContainer;
    private final EditTextBoldCursor field;
    private final LinearLayout similarContainer;
    private final TextCheckCell similarCell;
    private final LinearLayout buttons;
    private final ButtonWithCounterView button;
    private final TextView durationButton;

    /** Opens the sheet for {@code selection}, a word picked in a message of the chat. */
    public static void show(BaseFragment fragment, int account, long dialogId, CharSequence selection) {
        if (fragment == null || fragment.getParentActivity() == null || !WordBanMatcher.isBannable(selection)) {
            return;
        }
        String word = WordBanMatcher.normalize(selection);
        WordBanRule rule = WordBan.getRule(account, dialogId, word);
        if (rule == null) {
            // The selection may be a replacement on screen: open the ban it stands for.
            String key = WordBanMatcher.key(word);
            for (WordBanRule r : WordBan.getRules(account, dialogId)) {
                if (r.mode == WordBanRule.MODE_REPLACE && WordBanMatcher.key(r.replacement).equals(key)) {
                    rule = r;
                    break;
                }
            }
        }
        if (rule != null) {
            word = rule.word;
        }
        new WordBanSheet(fragment, account, dialogId, word, rule).show();
    }

    private WordBanSheet(BaseFragment fragment, int account, long dialogId, String word, WordBanRule existing) {
        super(fragment.getParentActivity(), true, fragment.getResourceProvider());
        this.fragment = fragment;
        this.account = account;
        this.dialogId = dialogId;
        this.word = word;
        this.existing = existing;
        this.mode = existing != null ? existing.mode : MODE_VISIBLE;
        this.duration = existing != null ? existing.duration : WordBanRule.DEFAULT_DURATION;
        this.similar = existing == null || existing.similar;

        final Context context = getContext();
        fixNavigationBar(getThemedColor(Theme.key_dialogBackground));
        setApplyBottomPadding(false);
        // The sheet moves with the keyboard and with its own height (setMode) in one motion.
        smoothKeyboardAnimationEnabled = true;

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);

        // Title, with a close button on the left.
        FrameLayout header = new FrameLayout(context);
        ImageView close = new ImageView(context);
        close.setScaleType(ImageView.ScaleType.CENTER);
        close.setImageResource(R.drawable.ic_close_white);
        close.setColorFilter(new PorterDuffColorFilter(getThemedColor(Theme.key_dialogTextGray2), PorterDuff.Mode.MULTIPLY));
        close.setBackground(Theme.createSelectorDrawable(getThemedColor(Theme.key_listSelector)));
        close.setOnClickListener(v -> dismiss());
        header.addView(close, LayoutHelper.createFrame(40, 40, Gravity.LEFT | Gravity.CENTER_VERTICAL, 12, 0, 0, 0));
        TextView title = new TextView(context);
        title.setText(LocaleController.getString(R.string.WordBanTitle));
        title.setTextColor(getThemedColor(Theme.key_dialogTextBlack));
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        title.setTypeface(AndroidUtilities.bold());
        title.setGravity(Gravity.CENTER);
        header.addView(title, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER, 60, 0, 60, 0));
        layout.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56, 0, 6, 0, 0));

        preview = new WordBanPreviewView(context, word, resourcesProvider);
        layout.addView(preview, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        tabs = new TabsView(context);
        tabs.setOnSelect(this::setMode);
        layout.addView(tabs, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36, Gravity.CENTER_HORIZONTAL, 0, 8, 0, 0));

        info = new TextView(context);
        info.setTextColor(getThemedColor(Theme.key_dialogTextGray2));
        info.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        info.setGravity(Gravity.CENTER);
        info.setLineSpacing(AndroidUtilities.dp(2), 1f);
        layout.addView(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 28, 12, 28, 0));

        // The replacement.
        fieldContainer = new FrameLayout(context);
        fieldContainer.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(12), getThemedColor(Theme.key_dialogBackgroundGray)));
        field = new EditTextBoldCursor(context);
        field.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        field.setTextColor(getThemedColor(Theme.key_dialogTextBlack));
        field.setHintTextColor(getThemedColor(Theme.key_dialogTextHint));
        field.setHint(LocaleController.getString(R.string.WordBanReplacePlaceholder));
        field.setCursorColor(getThemedColor(Theme.key_dialogTextBlack));
        field.setCursorSize(AndroidUtilities.dp(20));
        field.setCursorWidth(1.5f);
        field.setBackground(null);
        field.setSingleLine(true);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(64)});
        field.setPadding(AndroidUtilities.dp(16), 0, AndroidUtilities.dp(44), 0);
        field.setGravity(Gravity.CENTER_VERTICAL);
        fieldContainer.addView(field, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 50));
        ImageView clear = new ImageView(context);
        clear.setScaleType(ImageView.ScaleType.CENTER);
        clear.setImageResource(R.drawable.input_clear);
        clear.setColorFilter(new PorterDuffColorFilter(getThemedColor(Theme.key_dialogSearchIcon), PorterDuff.Mode.MULTIPLY));
        clear.setOnClickListener(v -> field.setText(""));
        clear.setVisibility(View.GONE);
        fieldContainer.addView(clear, LayoutHelper.createFrame(44, 50, Gravity.RIGHT | Gravity.CENTER_VERTICAL));
        if (existing != null && existing.mode == WordBanRule.MODE_REPLACE) {
            field.setText(existing.replacement);
            clear.setVisibility(TextUtils.isEmpty(existing.replacement) ? View.GONE : View.VISIBLE);
        }
        field.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                clear.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                preview.set(mode, s, true);
                updateButton(true);
            }
        });
        field.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                AndroidUtilities.hideKeyboard(field);
                field.clearFocus();
                return true;
            }
            return false;
        });
        layout.addView(fieldContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50, 16, 16, 16, 0));

        // Similar Words, with examples made from the word.
        similarContainer = new LinearLayout(context);
        similarContainer.setOrientation(LinearLayout.VERTICAL);
        similarCell = new TextCheckCell(context, resourcesProvider);
        similarCell.setTextAndCheck(LocaleController.getString(R.string.WordBanSimilarTitle), similar, false);
        similarCell.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(12), getThemedColor(Theme.key_dialogBackgroundGray)));
        similarCell.setOnClickListener(v -> {
            similar = !similar;
            similarCell.setChecked(similar);
            updateButton(true);
        });
        similarContainer.addView(similarCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50));
        String[] examples = WordBanMatcher.similarExamples(word);
        TextView similarInfo = new TextView(context);
        similarInfo.setText(AndroidUtilities.replaceTags(LocaleController.formatString(R.string.WordBanSimilarInfo, examples[0], examples[1], examples[2])));
        similarInfo.setTextColor(getThemedColor(Theme.key_dialogTextGray3));
        similarInfo.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        similarInfo.setLineSpacing(AndroidUtilities.dp(1.5f), 1f);
        similarInfo.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(8), AndroidUtilities.dp(16), 0);
        similarContainer.addView(similarInfo, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        layout.addView(similarContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 16, 16, 0));

        // Ban Word (Save, Unban Word) and how long.
        buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        button = new ButtonWithCounterView(context, resourcesProvider);
        button.setOnClickListener(v -> onButton());
        buttons.addView(button, LayoutHelper.createLinear(0, 48, 1f));
        durationButton = new TextView(context);
        durationButton.setTextColor(getThemedColor(Theme.key_dialogTextBlack));
        durationButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        durationButton.setTypeface(AndroidUtilities.bold());
        durationButton.setGravity(Gravity.CENTER);
        durationButton.setPadding(AndroidUtilities.dp(16), 0, AndroidUtilities.dp(12), 0);
        durationButton.setCompoundDrawablePadding(AndroidUtilities.dp(4));
        Drawable arrows = ContextCompat.getDrawable(context, R.drawable.arrows_select);
        if (arrows != null) {
            arrows = arrows.mutate();
            arrows.setColorFilter(new PorterDuffColorFilter(getThemedColor(Theme.key_dialogTextGray2), PorterDuff.Mode.SRC_IN));
            durationButton.setCompoundDrawablesWithIntrinsicBounds(null, null, arrows, null);
        }
        durationButton.setBackground(Theme.createSimpleSelectorRoundRectDrawable(AndroidUtilities.dp(10), getThemedColor(Theme.key_dialogBackgroundGray), Theme.multAlpha(getThemedColor(Theme.key_dialogTextBlack), 0.1f)));
        durationButton.setOnClickListener(v -> showDurations());
        durationButton.setSingleLine(true);
        durationButton.setEllipsize(TextUtils.TruncateAt.END);
        // As wide as its longest text, whatever is picked: the buttons stay in place, also under the menu that closes.
        float durationWidth = 0;
        for (int d : WordBanRule.DURATIONS) {
            durationWidth = Math.max(durationWidth, durationButton.getPaint().measureText(durationText(d)));
        }
        LinearLayout.LayoutParams durationParams = LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 48, 10, 0, 0, 0);
        durationParams.width = Math.min(
            (int) Math.ceil(durationWidth) + durationButton.getCompoundPaddingLeft() + durationButton.getCompoundPaddingRight(),
            AndroidUtilities.dp(180)
        );
        buttons.addView(durationButton, durationParams);

        scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(layout, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        // The buttons stay below the scrolling part, so the keyboard never covers them.
        LinearLayout root = new LinearLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                // The scrolling part takes its own height, or what the buttons leave of the space above the keyboard.
                int available = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(heightMeasureSpec);
                // And below the status bar, however tall the keyboard is.
                int taken = AndroidUtilities.dp(16) + AndroidUtilities.statusBarHeight;
                if (buttons.getVisibility() != View.GONE) {
                    taken += AndroidUtilities.dp(12 + 48);
                }
                scroll.measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                scroll.getLayoutParams().height = Math.max(0, Math.min(scroll.getMeasuredHeight(), available - taken));
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, AndroidUtilities.dp(16));
        root.addView(scroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(buttons, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 16, 12, 16, 0));
        setCustomView(root);

        tabs.setSelected(mode, false);
        applyMode(false);
    }

    private void setMode(int mode) {
        if (this.mode == mode) {
            return;
        }
        if (this.mode == WordBanRule.MODE_REPLACE) {
            // Before the field is gone: a view that is gone has no focus, and the keyboard would stay.
            AndroidUtilities.hideKeyboard(field);
            field.clearFocus();
        }
        this.mode = mode;
        smoothContainerViewLayout();
        applyMode(true);
        if (mode == WordBanRule.MODE_REPLACE) {
            appear(fieldContainer);
            // Once the field is laid out: the keyboard may ignore a view that has no size yet.
            field.post(() -> {
                if (this.mode == WordBanRule.MODE_REPLACE && !isDismissed()) {
                    field.requestFocus();
                    AndroidUtilities.showKeyboard(field);
                    keyboardShownTime = SystemClock.elapsedRealtime();
                }
            });
        }
    }

    private static void appear(View view) {
        view.animate().cancel();
        view.setAlpha(0f);
        view.animate().alpha(1f).setDuration(220).start();
    }

    /** A swipe down scrolls the sheet's content back to its top first, and only then closes the sheet. */
    @Override
    protected boolean canDismissWithSwipe() {
        return super.canDismissWithSwipe() && (scroll == null || !scroll.canScrollVertically(-1));
    }

    private void applyMode(boolean animated) {
        preview.set(mode, field.getText(), animated);
        switch (mode) {
            case WordBanRule.MODE_CENSOR:
                info.setText(LocaleController.getString(R.string.WordBanInfoCensored));
                break;
            case WordBanRule.MODE_REPLACE:
                info.setText(LocaleController.getString(R.string.WordBanInfoReplace));
                break;
            default:
                info.setText(LocaleController.getString(R.string.WordBanInfoVisible));
                break;
        }
        fieldContainer.setVisibility(mode == WordBanRule.MODE_REPLACE ? View.VISIBLE : View.GONE);
        similarContainer.setVisibility(mode != MODE_VISIBLE ? View.VISIBLE : View.GONE);
        updateButton(animated);
    }

    private boolean replacementMissing() {
        return mode == WordBanRule.MODE_REPLACE && TextUtils.isEmpty(field.getText().toString().trim());
    }

    private void updateButton(boolean animated) {
        if (mode == MODE_VISIBLE) {
            // Visible: nothing to ban; for a banned word, the button lifts the ban.
            buttons.setVisibility(existing != null ? View.VISIBLE : View.GONE);
            durationButton.setVisibility(View.GONE);
            button.setText(LocaleController.getString(R.string.WordBanUnban), animated);
            button.setEnabled(true);
        } else {
            buttons.setVisibility(View.VISIBLE);
            durationButton.setVisibility(View.VISIBLE);
            durationButton.setText(durationText(duration));
            button.setText(LocaleController.getString(existing != null ? R.string.WordBanSave : R.string.WordBanBan), animated);
            button.setEnabled(!replacementMissing());
        }
    }

    private static String durationText(int duration) {
        switch (duration) {
            case 86400:
                return LocaleController.getString(R.string.WordBanDurationDay);
            case 604800:
                return LocaleController.getString(R.string.WordBanDurationWeek);
            case 2592000:
                return LocaleController.getString(R.string.WordBanDurationMonth);
            case 7776000:
                return LocaleController.getString(R.string.WordBanDuration3Months);
            case 15552000:
                return LocaleController.getString(R.string.WordBanDuration6Months);
            case 31536000:
                return LocaleController.getString(R.string.WordBanDurationYear);
            default:
                return LocaleController.getString(R.string.WordBanDurationForever);
        }
    }

    private void showDurations() {
        if (durationsOpening || durationsMenu != null && durationsMenu.isShown()) {
            return;
        }
        // Just asked for, the keyboard isn't visible yet, but it is on its way.
        boolean keyboard = isKeyboardVisible() || field.hasFocus() && SystemClock.elapsedRealtime() - keyboardShownTime < 600;
        if (field.hasFocus()) {
            // Without the focus, the field doesn't open the keyboard again when the menu closes.
            AndroidUtilities.hideKeyboard(field);
            field.clearFocus();
        }
        if (keyboard) {
            // The sheet moves with the keyboard: the menu opens once it is in its place.
            durationsOpening = true;
            openDurationsMenuAfterKeyboard(350, 5);
        } else {
            showDurationsMenu();
        }
    }

    private void openDurationsMenuAfterKeyboard(long delay, int triesLeft) {
        AndroidUtilities.runOnUIThread(() -> {
            if (isKeyboardVisible() && triesLeft > 0 && !isDismissed()) {
                // A slow keyboard.
                openDurationsMenuAfterKeyboard(100, triesLeft - 1);
                return;
            }
            durationsOpening = false;
            if (!isDismissed() && mode != MODE_VISIBLE && !field.hasFocus()) {
                showDurationsMenu();
            }
        }, delay);
    }

    private void showDurationsMenu() {
        // In the container, not in the sheet itself: the menu's full-size dim would stretch the sheet to the whole screen.
        ItemOptions options = ItemOptions.makeOptions(container, resourcesProvider, durationButton);
        for (int d : WordBanRule.DURATIONS) {
            final int value = d;
            options.add(0, durationText(d), () -> {
                duration = value;
                updateButton(true);
            });
            if (d == duration) {
                options.putCheck();
            }
        }
        durationsMenu = options;
        options.setGravity(Gravity.RIGHT).show();
    }

    private void onButton() {
        final WordBanRule before = existing;
        if (mode == MODE_VISIBLE) {
            if (before != null) {
                WordBan.removeRule(account, dialogId, word);
                dismiss();
                BulletinFactory.of(fragment).createUndoBulletin(
                    LocaleController.formatString(R.string.WordBanToastUnbanned, word),
                    () -> WordBan.setRule(account, dialogId, before),
                    null
                ).show();
            }
            return;
        }
        if (replacementMissing()) {
            AndroidUtilities.shakeViewSpring(fieldContainer, 4);
            return;
        }
        String replacement = mode == WordBanRule.MODE_REPLACE ? field.getText().toString().trim() : null;
        WordBanRule rule = WordBanRule.create(word, mode, replacement, duration, similar, System.currentTimeMillis() / 1000L);
        WordBan.setRule(account, dialogId, rule);
        dismiss();
        BulletinFactory.of(fragment).createUndoBulletin(
            LocaleController.formatString(R.string.WordBanToastBanned, word),
            () -> {
                if (before != null) {
                    WordBan.setRule(account, dialogId, before);
                } else {
                    WordBan.removeRule(account, dialogId, word);
                }
            },
            null
        ).show();
    }

    @Override
    public void dismiss() {
        if (field != null && field.hasFocus()) {
            AndroidUtilities.hideKeyboard(field);
            field.clearFocus();
        }
        super.dismiss();
    }

    /** Visible / Censored / Replace, with a pill behind the one picked that slides to the next. */
    private class TabsView extends View {

        private final int[] modes = {MODE_VISIBLE, WordBanRule.MODE_CENSOR, WordBanRule.MODE_REPLACE};
        private final String[] titles = {
            LocaleController.getString(R.string.WordBanModeVisible),
            LocaleController.getString(R.string.WordBanModeCensored),
            LocaleController.getString(R.string.WordBanModeReplace)
        };
        private final float[] widths = new float[3];
        private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final int padding = AndroidUtilities.dp(14);
        private float position;
        private int selected;
        private ValueAnimator animator;
        private Utilities_Callback onSelect;

        TabsView(Context context) {
            super(context);
            textPaint.setTextSize(AndroidUtilities.dp(15));
            textPaint.setTypeface(AndroidUtilities.bold());
            for (int i = 0; i < 3; i++) {
                widths[i] = textPaint.measureText(titles[i]) + padding * 2;
            }
        }

        void setOnSelect(Utilities_Callback callback) {
            onSelect = callback;
        }

        void setSelected(int mode, boolean animated) {
            int index = 0;
            for (int i = 0; i < 3; i++) {
                if (modes[i] == mode) {
                    index = i;
                }
            }
            selected = index;
            if (animator != null) {
                animator.cancel();
            }
            if (!animated) {
                position = index;
                invalidate();
                return;
            }
            animator = ValueAnimator.ofFloat(position, index);
            animator.addUpdateListener(a -> {
                position = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.setDuration(280);
            animator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            animator.start();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            float total = widths[0] + widths[1] + widths[2] + AndroidUtilities.dp(8);
            setMeasuredDimension((int) Math.ceil(total), MeasureSpec.getSize(heightMeasureSpec));
        }

        private float left(int index) {
            float x = AndroidUtilities.dp(2);
            for (int i = 0; i < index; i++) {
                x += widths[i] + AndroidUtilities.dp(2);
            }
            return x;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            // The slide can end a hair past the first or the last tab.
            float position = Math.max(0f, Math.min(2f, this.position));
            int lower = (int) Math.floor(position);
            int upper = Math.min(2, lower + 1);
            float f = position - lower;
            float l = AndroidUtilities.lerp(left(lower), left(upper), f);
            float w = AndroidUtilities.lerp(widths[lower], widths[upper], f);
            pillPaint.setColor(getThemedColor(Theme.key_dialogBackgroundGray));
            rect.set(l, 0, l + w, getHeight());
            canvas.drawRoundRect(rect, getHeight() / 2f, getHeight() / 2f, pillPaint);
            int active = getThemedColor(Theme.key_dialogTextBlack);
            int inactive = getThemedColor(Theme.key_dialogTextGray2);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float baseline = getHeight() / 2f - (fm.ascent + fm.descent) / 2f;
            for (int i = 0; i < 3; i++) {
                float selectedness = Math.max(0f, 1f - Math.abs(position - i));
                textPaint.setColor(androidx.core.graphics.ColorUtils.blendARGB(inactive, active, selectedness));
                canvas.drawText(titles[i], left(i) + padding, baseline, textPaint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                return true;
            }
            if (event.getAction() == MotionEvent.ACTION_UP) {
                for (int i = 0; i < 3; i++) {
                    float l = left(i);
                    if (event.getX() >= l - AndroidUtilities.dp(1) && event.getX() <= l + widths[i] + AndroidUtilities.dp(1)) {
                        if (i != selected) {
                            setSelected(modes[i], true);
                            if (onSelect != null) {
                                onSelect.run(modes[i]);
                            }
                        }
                        break;
                    }
                }
            }
            return true;
        }
    }

    private interface Utilities_Callback {
        void run(int mode);
    }
}
