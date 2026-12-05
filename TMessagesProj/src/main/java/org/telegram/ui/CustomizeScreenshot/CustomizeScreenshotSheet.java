/*
 * Customize Screenshot: hide whole messages or cut out phrases before sharing a screenshot of a chat.
 *
 * Concept and original Telegram-iOS implementation by patso_o (https://t.me/patso_o),
 * https://github.com/patsoooo/Telegram-Customize-Screenshot. Ported to Telegram for Android; see README.md next to
 * this file.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.CustomizeScreenshot;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatPluralString;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatThemeController;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ResultCallback;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.EmojiThemes;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.ChatThemeBottomSheet;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RLottieDrawable;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ThemeSmallPreviewView;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;
import org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * "Share it beautifully": the screenshot as it will be shared, to hide messages from (swipe left) and cut text out of
 * (select it, "Cut from screenshot"), in the chat's look or one of Telegram's chat themes, by day or by night; then
 * "Share Screen" draws it into images (as many as it takes, each no taller than the screen) and opens the share sheet.
 */
public class CustomizeScreenshotSheet extends BottomSheet {

    private final BaseFragment fragment;
    private final ScreenshotMessages messages;
    private final Theme.ResourcesProvider chatProvider;
    private final Drawable chatWallpaper;
    private final boolean chatDark;
    private final ScreenshotTheme[] appThemes = new ScreenshotTheme[2];
    private final ScreenshotTheme.Switchable theme;

    private final FrameLayout root;
    private final TextView titleView;
    private final TextView subtitleView;
    private final RLottieDrawable dayNightDrawable;
    private final RLottieImageView dayNightView;
    private final ScreenshotPreview preview;
    private final ThemesAdapter themesAdapter;
    private final RecyclerListView themesList;
    private final ButtonWithCounterView button;

    private boolean dark;
    private int selectedTheme;
    private int pageCount = -1;
    private int messageCount = -1;
    private boolean sharing;
    private Bulletin hiddenBulletin;

    public CustomizeScreenshotSheet(BaseFragment fragment, ScreenshotMessages messages, ScreenshotPreview.ChatFlags chatFlags, Theme.ResourcesProvider chatProvider, Drawable chatWallpaper) {
        super(fragment.getParentActivity(), false, chatProvider);
        this.fragment = fragment;
        this.currentAccount = fragment.getCurrentAccount();
        this.messages = messages;
        this.chatProvider = chatProvider;
        this.chatWallpaper = chatWallpaper;
        this.chatDark = chatProvider != null ? chatProvider.isDark() : Theme.isCurrentThemeDark();
        this.dark = chatDark;
        this.theme = new ScreenshotTheme.Switchable(ScreenshotTheme.ofChat(chatProvider, chatWallpaper, chatDark));
        final Context context = getContext();

        setCanDismissWithSwipe(false);
        fixNavigationBar(getThemedColor(Theme.key_dialogBackground));

        root = new FrameLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int available = AndroidUtilities.displaySize.y - AndroidUtilities.statusBarHeight - AndroidUtilities.navigationBarHeight;
                if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED && MeasureSpec.getSize(heightMeasureSpec) > 0) {
                    available = Math.min(available, MeasureSpec.getSize(heightMeasureSpec));
                }
                // the header, the themes and the button take what they need; the screenshot gets the rest
                preview.setMaxHeight(Math.max(dp(160), available - dp(56 + 8 + 12 + 104 + 12 + 48 + 16) - dp(24)));
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        };

        final LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        root.addView(layout, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // header: close, title and subtitle, day or night

        final FrameLayout header = new FrameLayout(context);
        layout.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));

        final ImageView closeView = new ImageView(context);
        closeView.setScaleType(ImageView.ScaleType.CENTER);
        closeView.setImageResource(R.drawable.ic_close_white);
        closeView.setColorFilter(new PorterDuffColorFilter(getThemedColor(Theme.key_dialogTextBlack), PorterDuff.Mode.SRC_IN));
        closeView.setBackground(Theme.createSelectorDrawable(getThemedColor(Theme.key_listSelector), Theme.RIPPLE_MASK_CIRCLE_20DP));
        closeView.setContentDescription(getString(R.string.Close));
        closeView.setOnClickListener(v -> dismiss());
        header.addView(closeView, LayoutHelper.createFrame(44, 44, Gravity.LEFT | Gravity.CENTER_VERTICAL, 8, 0, 0, 0));

        final LinearLayout titles = new LinearLayout(context);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(Gravity.CENTER_HORIZONTAL);
        header.addView(titles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER, 60, 0, 60, 0));

        titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(getThemedColor(Theme.key_dialogTextBlack));
        titleView.setGravity(Gravity.CENTER);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setText(getString(R.string.CustomizeScreenshotTitle));
        titles.addView(titleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));

        subtitleView = new TextView(context);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        subtitleView.setTextColor(getThemedColor(Theme.key_dialogTextGray3));
        subtitleView.setGravity(Gravity.CENTER);
        subtitleView.setSingleLine(true);
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 1, 0, 0));

        dayNightDrawable = new RLottieDrawable(R.raw.sun_outline, dp(28), dp(28), false, null);
        dayNightDrawable.setPlayInDirectionOfCustomEndFrame(true);
        dayNightDrawable.setAllowDecodeSingleFrame(true);
        dayNightDrawable.setColorFilter(new PorterDuffColorFilter(getThemedColor(Theme.key_dialogTextBlack), PorterDuff.Mode.SRC_IN));
        final int startFrame = dark ? dayNightDrawable.getFramesCount() - 1 : 0;
        dayNightDrawable.setCurrentFrame(startFrame, false, true);
        dayNightDrawable.setCustomEndFrame(startFrame);
        dayNightView = new RLottieImageView(context) {
            @Override
            public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(info);
                info.setText(getString(dark ? R.string.AccDescrSwitchToDayTheme : R.string.AccDescrSwitchToNightTheme));
            }
        };
        dayNightView.setAnimation(dayNightDrawable);
        dayNightView.setScaleType(ImageView.ScaleType.CENTER);
        dayNightView.setBackground(Theme.createSelectorDrawable(getThemedColor(Theme.key_listSelector), Theme.RIPPLE_MASK_CIRCLE_20DP));
        dayNightView.setOnClickListener(v -> {
            if (!sharing) {
                setDark(!dark);
            }
        });
        header.addView(dayNightView, LayoutHelper.createFrame(44, 44, Gravity.RIGHT | Gravity.CENTER_VERTICAL, 0, 0, 8, 0));

        // the screenshot

        preview = new ScreenshotPreview(context, currentAccount, messages, theme, chatFlags, new ScreenshotPreview.Delegate() {
            @Override
            public boolean canHide(ScreenshotMessages.Unit unit) {
                if (messages.getShownUnitCount() <= 1) {
                    BulletinFactory.of(root, resourcesProvider).createSimpleBulletin(R.raw.info, getString(R.string.CustomizeScreenshotLastMessage)).show();
                    return false;
                }
                return true;
            }

            @Override
            public void onHidden(ScreenshotMessages.Unit unit) {
                updateCounts();
                if (hiddenBulletin != null) {
                    hiddenBulletin.hide(false, 0);
                }
                hiddenBulletin = BulletinFactory.of(root, resourcesProvider).createSimpleBulletin(R.raw.chats_hide, getString(R.string.CustomizeScreenshotHidden), getString(R.string.Undo), () -> {
                    preview.setUnitHidden(unit, false);
                    updateCounts();
                });
                hiddenBulletin.show();
            }

            @Override
            public void onCutChanged(boolean changed) {
                if (!changed) {
                    BulletinFactory.of(root, resourcesProvider).createSimpleBulletin(R.raw.info, getString(R.string.CustomizeScreenshotCantCut)).show();
                }
            }
        });
        layout.addView(preview, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 8, 16, 0));
        preview.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                updateCounts();
            }
        });

        // themes

        themesAdapter = new ThemesAdapter();
        themesList = new RecyclerListView(context, resourcesProvider);
        themesList.setAdapter(themesAdapter);
        themesList.setDrawSelection(false);
        themesList.setClipChildren(false);
        themesList.setClipToPadding(false);
        themesList.setItemAnimator(null);
        themesList.setNestedScrollingEnabled(false);
        themesList.setHorizontalScrollBarEnabled(false);
        themesList.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false));
        themesList.setPadding(dp(12), 0, dp(12), 0);
        themesList.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
                outRect.left = dp(4);
                outRect.right = dp(4);
            }
        });
        themesList.setOnItemClickListener((view, position) -> {
            if (!sharing) {
                selectTheme(position);
            }
        });
        layout.addView(themesList, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 104, 0, 12, 0, 0));

        // share

        button = new ButtonWithCounterView(context, resourcesProvider).setRound();
        button.setOnClickListener(v -> share());
        layout.addView(button, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 16, 12, 16, 16));

        setCustomView(root);

        loadThemes();
        updateCounts();
    }

    private void updateCounts() {
        final int shown = messages.getShownCount();
        final int pages = Math.max(1, computePages().length);
        if (pages == pageCount && shown == messageCount) {
            return;
        }
        final boolean animated = pageCount >= 0;
        pageCount = pages;
        messageCount = shown;
        subtitleView.setText(formatString(R.string.CustomizeScreenshotSubtitle,
            formatPluralString("CustomizeScreenshotScreenshots", pages),
            formatPluralString("CustomizeScreenshotMessages", shown)));
        button.setText(formatPluralString("CustomizeScreenshotShare", pages), animated);
    }

    // ---- day and night, themes ----

    private void setDark(boolean dark) {
        if (this.dark == dark) {
            return;
        }
        this.dark = dark;
        dayNightDrawable.setCustomEndFrame(dark ? dayNightDrawable.getFramesCount() : 0);
        dayNightView.playAnimation();
        for (ChatThemeBottomSheet.ChatThemeItem item : themesAdapter.items) {
            item.themeIndex = dark ? 1 : 0;
        }
        themesAdapter.notifyDataSetChanged();
        applyTheme();
    }

    private void selectTheme(int position) {
        if (position < 0 || position >= themesAdapter.items.size() || position == selectedTheme) {
            return;
        }
        selectedTheme = position;
        for (int i = 0; i < themesList.getChildCount(); i++) {
            final View child = themesList.getChildAt(i);
            if (child instanceof ThemeSmallPreviewView) {
                final int p = themesList.getChildAdapterPosition(child);
                ((ThemeSmallPreviewView) child).setSelected(p == selectedTheme, true);
            }
        }
        applyTheme();
    }

    private void applyTheme() {
        ScreenshotTheme next = null;
        final ChatThemeBottomSheet.ChatThemeItem item = selectedTheme >= 0 && selectedTheme < themesAdapter.items.size() ? themesAdapter.items.get(selectedTheme) : null;
        if (item != null && item.chatTheme != null && !item.chatTheme.showAsDefaultStub) {
            next = ScreenshotTheme.ofEmojiTheme(currentAccount, item.chatTheme, dark, chatProvider);
        } else if (dark != chatDark) {
            // built once for each mode: its wallpaper is decoded from disk
            final int index = dark ? 1 : 0;
            if (appThemes[index] == null) {
                appThemes[index] = ScreenshotTheme.ofApp(dark, chatProvider);
            }
            next = appThemes[index];
        }
        if (next == null) {
            next = ScreenshotTheme.ofChat(chatProvider, chatWallpaper, dark);
        }
        if (next.ownsResources() && next.getWallpaper() instanceof MotionBackgroundDrawable) {
            // its pattern arrives later: the screenshot draws again then
            ((MotionBackgroundDrawable) next.getWallpaper()).setParentView(preview);
        }
        theme.set(next);
        preview.onThemeChanged();
    }

    private void loadThemes() {
        final EmojiThemes original = EmojiThemes.createChatThemesDefault(currentAccount);
        final ChatThemeBottomSheet.ChatThemeItem originalItem = new ChatThemeBottomSheet.ChatThemeItem(original);
        originalItem.themeIndex = dark ? 1 : 0;
        themesAdapter.items.add(originalItem);
        themesAdapter.notifyDataSetChanged();
        try {
            ChatThemeController.getInstance(currentAccount).requestAllChatThemes(new ResultCallback<List<EmojiThemes>>() {
                @Override
                public void onComplete(List<EmojiThemes> result) {
                    onThemesLoaded(result);
                }

                @Override
                public void onError(TLRPC.TL_error error) {
                }
            }, false);
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    /** The themes arrived (from the cache first, then maybe again from the server): the selection stays on its theme. */
    private void onThemesLoaded(List<EmojiThemes> result) {
        if (result == null || !isShowing() && themesAdapter.items.size() > 1) {
            return;
        }
        final ChatThemeBottomSheet.ChatThemeItem selected = selectedTheme >= 0 && selectedTheme < themesAdapter.items.size() ? themesAdapter.items.get(selectedTheme) : null;
        final String selectedEmoticon = selected != null && selected.chatTheme != null && !selected.chatTheme.showAsDefaultStub ? selected.chatTheme.getEmoticon() : null;
        final ChatThemeBottomSheet.ChatThemeItem originalItem = themesAdapter.items.get(0);
        themesAdapter.items.clear();
        themesAdapter.items.add(originalItem);
        int newSelected = 0;
        for (EmojiThemes chatTheme : result) {
            if (chatTheme == null || chatTheme.showAsDefaultStub || chatTheme.getEmoticon() == null) {
                continue;
            }
            final ChatThemeBottomSheet.ChatThemeItem item = new ChatThemeBottomSheet.ChatThemeItem(chatTheme);
            item.themeIndex = dark ? 1 : 0;
            if (selectedEmoticon != null && selectedEmoticon.equals(chatTheme.getEmoticon())) {
                newSelected = themesAdapter.items.size();
            }
            themesAdapter.items.add(item);
        }
        selectedTheme = newSelected;
        themesAdapter.notifyDataSetChanged();
    }

    private class ThemesAdapter extends RecyclerListView.SelectionAdapter {

        final ArrayList<ChatThemeBottomSheet.ChatThemeItem> items = new ArrayList<>();

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return true;
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            final ThemeSmallPreviewView view = new ThemeSmallPreviewView(parent.getContext(), currentAccount, resourcesProvider, ThemeSmallPreviewView.TYPE_DEFAULT) {
                @Override
                protected String noThemeString() {
                    return getString(R.string.CustomizeScreenshotOriginal);
                }
            };
            return new RecyclerListView.Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            final ThemeSmallPreviewView view = (ThemeSmallPreviewView) holder.itemView;
            final ChatThemeBottomSheet.ChatThemeItem item = items.get(position);
            final boolean animated = view.chatThemeItem == item;
            view.setFocusable(true);
            view.setEnabled(true);
            view.setItem(item, animated);
            view.setSelected(position == selectedTheme, animated);
        }
    }

    // ---- sharing ----

    private int[] lastTops, lastBottoms;

    /** Where the screenshot is cut into images: the index of the first unit of each, and the units' bounds. */
    private int[] computePages() {
        if (preview.getWidth() <= 0) {
            lastTops = lastBottoms = null;
            return new int[]{0};
        }
        final int[][] bounds = preview.getUnitBounds();
        lastTops = bounds[0];
        lastBottoms = bounds[1];
        return ScreenshotPages.split(lastTops, lastBottoms, getPageContentLimit());
    }

    /** The messages an image can hold: a screen's height, scaled to the screenshot's width, less the date and footer. */
    private int getPageContentLimit() {
        final int width = preview.getWidth();
        return ScreenshotPreview.getWallpaperHeight(width) - preview.header.getHeight() - preview.footer.getHeight() - dp(8);
    }

    private void share() {
        if (sharing) {
            return;
        }
        preview.clearSelection();
        if (!preview.isIdle()) {
            AndroidUtilities.runOnUIThread(this::share, 120);
            return;
        }
        final int[] starts = computePages();
        final int[] tops = lastTops, bottoms = lastBottoms;
        if (tops == null || tops.length == 0 || starts.length == 0) {
            return;
        }
        sharing = true;
        preview.setLocked(true);
        button.setLoading(true);
        final ArrayList<File> files = new ArrayList<>();
        final long time = System.currentTimeMillis();
        // the button shows it is working before the first page is drawn
        AndroidUtilities.runOnUIThread(() -> drawNextPage(starts, tops, bottoms, 0, time, files), 50);
    }

    /**
     * Draws page {@code page} (views draw on this thread), saves it on a background thread, then goes on with the next:
     * one image in memory at a time.
     */
    private void drawNextPage(int[] starts, int[] tops, int[] bottoms, int page, long time, ArrayList<File> files) {
        if (!isShowing()) {
            sharing = false;
            preview.setLocked(false);
            return;
        }
        if (page >= starts.length) {
            openShareAlert(files);
            return;
        }
        final Bitmap bitmap;
        try {
            final int width = preview.getWidth();
            final int first = starts[page];
            final int last = first + ScreenshotPages.itemsOnPage(starts, tops.length, page) - 1;
            final boolean isFirst = page == 0, isLast = page == starts.length - 1;
            final int fromY = isFirst ? preview.listView.getTop() : tops[first] - dp(2);
            final int toY = isLast ? preview.listView.getBottom() : bottoms[last] + dp(2);
            final int height = (isFirst ? preview.header.getHeight() : dp(8)) + (toY - fromY) + (isLast ? preview.footer.getHeight() : dp(8));
            final float scale = Math.max(1f, Math.min(2f, Math.min(1440f / width, 2560f / Math.max(height, ScreenshotPreview.getWallpaperHeight(width)))));
            bitmap = Bitmap.createBitmap(Math.round(width * scale), Math.round(height * scale), Bitmap.Config.ARGB_8888);
            final Canvas canvas = new Canvas(bitmap);
            canvas.scale(scale, scale);
            preview.drawPage(canvas, fromY, toY, height, isFirst, isLast);
        } catch (Throwable e) {
            FileLog.e(e);
            onShareFailed();
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            final File file = new File(AndroidUtilities.getCacheDir(), "screenshot_" + time + "_" + (page + 1) + ".jpg");
            boolean ok;
            try (FileOutputStream stream = new FileOutputStream(file)) {
                ok = bitmap.compress(Bitmap.CompressFormat.JPEG, 95, stream);
            } catch (Throwable e) {
                FileLog.e(e);
                ok = false;
            }
            bitmap.recycle();
            final boolean saved = ok;
            AndroidUtilities.runOnUIThread(() -> {
                if (!saved) {
                    onShareFailed();
                    return;
                }
                files.add(file);
                drawNextPage(starts, tops, bottoms, page + 1, time, files);
            });
        });
    }

    private void onShareFailed() {
        sharing = false;
        preview.setLocked(false);
        button.setLoading(false);
        BulletinFactory.of(root, resourcesProvider).createSimpleBulletin(R.raw.error, getString(R.string.CustomizeScreenshotFailed)).show();
    }

    private void openShareAlert(ArrayList<File> files) {
        sharing = false;
        preview.setLocked(false);
        button.setLoading(false);
        if (!isShowing()) {
            return;
        }
        final ScreenshotShareAlert alert = new ScreenshotShareAlert(getContext(), files, chatProvider, sentTo -> {
            dismiss();
            showSentBulletin(sentTo, files.size());
        });
        alert.show();
    }

    private void showSentBulletin(ArrayList<Long> sentTo, int count) {
        if (sentTo == null || sentTo.isEmpty() || fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        final String name = getDialogName(sentTo.get(0));
        final CharSequence text;
        if (sentTo.size() == 1) {
            text = AndroidUtilities.replaceTags(formatString(count == 1 ? R.string.CustomizeScreenshotSentOne : R.string.CustomizeScreenshotSentMany, name));
        } else {
            text = AndroidUtilities.replaceTags(formatPluralString("CustomizeScreenshotSentOthers", sentTo.size() - 1, name));
        }
        AndroidUtilities.runOnUIThread(() -> BulletinFactory.of(fragment).createSimpleBulletin(R.raw.forward, text).show(), 250);
    }

    private String getDialogName(long did) {
        final MessagesController controller = MessagesController.getInstance(currentAccount);
        if (did == UserConfig.getInstance(currentAccount).getClientUserId()) {
            return getString(R.string.SavedMessages);
        }
        if (DialogObject.isUserDialog(did)) {
            final TLRPC.User user = controller.getUser(did);
            return user != null ? UserObject.getFirstName(user) : "";
        }
        final TLRPC.Chat chat = controller.getChat(-did);
        return chat != null && chat.title != null ? chat.title : "";
    }

    @Override
    public void dismiss() {
        preview.clearSelection();
        super.dismiss();
    }

    @Override
    protected boolean canDismissWithSwipe() {
        return false;
    }

    @Override
    public void onBackPressed() {
        if (preview.getSelectionHelper().isInSelectionMode()) {
            preview.clearSelection();
            return;
        }
        super.onBackPressed();
    }
}
