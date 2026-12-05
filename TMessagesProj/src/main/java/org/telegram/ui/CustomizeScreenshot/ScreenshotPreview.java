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

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.GridLayoutManagerFixed;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatMessageSharedResources;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Cells.TextSelectionHelper;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;
import java.util.HashMap;

/**
 * The screenshot as it will be shared: the wallpaper, the date, the messages and the footer, in a rounded block that
 * scrolls when it is taller than the room it has. A message swiped to the left is hidden; text selected in a message
 * can be cut out (and put back).
 * <p>
 * Everything is laid out at once (the list is as tall as its messages, inside a scroll view), so the same views draw
 * the preview and, page by page, the images that are shared ({@link #drawPage}).
 */
@SuppressLint("ViewConstructor")
public class ScreenshotPreview extends FrameLayout {

    public interface Delegate {
        /** Whether a message (or album) swiped away may be hidden: not the last one. */
        boolean canHide(ScreenshotMessages.Unit unit);

        /** A message (or album) was hidden. */
        void onHidden(ScreenshotMessages.Unit unit);

        /** A cut was made or taken back ({@code true}), or the selected text can't be cut ({@code false}). */
        void onCutChanged(boolean changed);
    }

    /** The cell flags of the chat, copied from its cells: they decide names, avatars and the look of channel posts. */
    public static class ChatFlags {
        public boolean isChat, isBot, isMegagroup, isForum, isMonoForum, isForumGeneral, isThreadChat, hasDiscussion,
            isRepliesChat, isSavedChat, isBotForum;
        public long linkedChatId;

        public static ChatFlags of(ChatMessageCell cell) {
            final ChatFlags flags = new ChatFlags();
            if (cell != null) {
                flags.isChat = cell.isChat;
                flags.isBot = cell.isBot;
                flags.isMegagroup = cell.isMegagroup;
                flags.isForum = cell.isForum;
                flags.isMonoForum = cell.isMonoForum;
                flags.isForumGeneral = cell.isForumGeneral;
                flags.isThreadChat = cell.isThreadChat;
                flags.hasDiscussion = cell.hasDiscussion;
                flags.linkedChatId = cell.linkedChatId;
                flags.isRepliesChat = cell.isRepliesChat;
                flags.isSavedChat = cell.isSavedChat;
                flags.isBotForum = cell.isBotForum;
            }
            return flags;
        }

        void apply(ChatMessageCell cell) {
            cell.isChat = isChat;
            cell.isBot = isBot;
            cell.isMegagroup = isMegagroup;
            cell.isForum = isForum;
            cell.isMonoForum = isMonoForum;
            cell.isForumGeneral = isForumGeneral;
            cell.isThreadChat = isThreadChat;
            cell.hasDiscussion = hasDiscussion;
            cell.linkedChatId = linkedChatId;
            cell.isRepliesChat = isRepliesChat;
            cell.isSavedChat = isSavedChat;
            cell.isBotForum = isBotForum;
        }
    }

    public static final int HEADER_HEIGHT_DP = 44;
    public static final int FOOTER_HEIGHT_DP = 44;
    private static final int CORNER_DP = 16;

    private final int currentAccount;
    private final ScreenshotMessages messages;
    private final ScreenshotTheme.Switchable theme;
    private final ChatFlags chatFlags;
    private final Delegate delegate;
    private final ChatMessageSharedResources sharedResources;

    public final NestedScrollView scrollView;
    public final LinearLayout column;
    public final HeaderView header;
    public final ListView listView;
    public final FooterView footer;
    private final GridLayoutManagerFixed layoutManager;
    private final Adapter adapter;
    private final CutSelectionHelper selectionHelper;
    private final View selectionOverlay;

    private final Path clipPath = new Path();
    private final RectF rect = new RectF();
    private final Rect savedBounds = new Rect();
    private final Paint fadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private LinearGradient topFade, bottomFade;
    private int fadeHeight;
    private float fadeAlpha;
    private ValueAnimator fadeAnimator;
    private final Runnable hideFades = () -> animateFades(false);

    private int maxHeight;
    private int lastWidth;
    private float animatedHeight = -1;
    private ValueAnimator heightAnimator;

    private final HashMap<MessageObject, Long> stableIds = new HashMap<>();
    private long nextStableId = 1;

    public ScreenshotPreview(Context context, int currentAccount, ScreenshotMessages messages, ScreenshotTheme.Switchable theme, ChatFlags chatFlags, Delegate delegate) {
        super(context);
        this.currentAccount = currentAccount;
        this.messages = messages;
        this.theme = theme;
        this.chatFlags = chatFlags;
        this.delegate = delegate;
        this.sharedResources = new ChatMessageSharedResources(context);
        setWillNotDraw(false);
        setClipChildren(false);
        fadePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));

        scrollView = new NestedScrollView(context) {
            @Override
            protected void onScrollChanged(int l, int t, int oldl, int oldt) {
                super.onScrollChanged(l, t, oldl, oldt);
                if (t != oldt) {
                    onScrolled();
                }
            }
        };
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOverScrollMode(OVER_SCROLL_NEVER);
        scrollView.setClipChildren(false);
        addView(scrollView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        scrollView.addView(column, new FrameLayout.LayoutParams(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        header = new HeaderView(context);
        column.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, HEADER_HEIGHT_DP));

        selectionHelper = new CutSelectionHelper();

        listView = new ListView(context);
        listView.setItemAnimator(null);
        listView.setClipChildren(false);
        listView.setClipToPadding(false);
        listView.setNestedScrollingEnabled(false);
        listView.setVerticalScrollBarEnabled(false);
        listView.setOverScrollMode(OVER_SCROLL_NEVER);
        listView.setPadding(0, dp(2), 0, dp(2));
        layoutManager = new GridLayoutManagerFixed(context, 1000, LinearLayoutManager.VERTICAL, true) {
            @Override
            public boolean shouldLayoutChildFromOpositeSide(View child) {
                return false;
            }

            @Override
            protected boolean hasSiblingChild(int position) {
                if (position < 0 || position >= messages.items.size()) {
                    return false;
                }
                final MessageObject message = messages.items.get(position);
                final MessageObject.GroupedMessages group = messages.getGroup(message);
                if (group != null) {
                    final MessageObject.GroupedMessagePosition pos = group.getPosition(message);
                    if (pos == null || pos.minX == pos.maxX || pos.minY != pos.maxY || pos.minY == 0) {
                        return false;
                    }
                    for (int a = 0; a < group.posArray.size(); a++) {
                        final MessageObject.GroupedMessagePosition p = group.posArray.get(a);
                        if (p != pos && p.minY <= pos.minY && p.maxY >= pos.minY) {
                            return true;
                        }
                    }
                }
                return false;
            }

            @Override
            public void onLayoutChildren(RecyclerView.Recycler recycler, RecyclerView.State state) {
                try {
                    super.onLayoutChildren(recycler, state);
                } catch (Exception e) {
                    FileLog.e(e);
                }
            }
        };
        layoutManager.setCanScrollVertically(false);
        layoutManager.setSpanSizeLookup(new GridLayoutManagerFixed.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                if (position >= 0 && position < messages.items.size()) {
                    final MessageObject message = messages.items.get(position);
                    final MessageObject.GroupedMessages group = messages.getGroup(message);
                    if (group != null) {
                        final MessageObject.GroupedMessagePosition pos = group.getPosition(message);
                        if (pos != null) {
                            return pos.spanSize;
                        }
                    }
                }
                return 1000;
            }
        });
        listView.setLayoutManager(layoutManager);
        listView.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
                outRect.bottom = 0;
                if (view instanceof ChatMessageCell) {
                    final ChatMessageCell cell = (ChatMessageCell) view;
                    final MessageObject.GroupedMessages group = cell.getCurrentMessagesGroup();
                    if (group != null) {
                        final MessageObject.GroupedMessagePosition position = cell.getCurrentPosition();
                        if (position != null && position.siblingHeights != null) {
                            final float maxHeight = Math.max(AndroidUtilities.displaySize.x, AndroidUtilities.displaySize.y) * 0.5f;
                            int h = cell.getExtraInsetHeight();
                            for (int a = 0; a < position.siblingHeights.length; a++) {
                                h += (int) Math.ceil(maxHeight * position.siblingHeights[a]);
                            }
                            h += (position.maxY - position.minY) * Math.round(7 * AndroidUtilities.density);
                            for (int a = 0; a < group.posArray.size(); a++) {
                                final MessageObject.GroupedMessagePosition pos = group.posArray.get(a);
                                if (pos.minY != position.minY || pos.minX == position.minX && pos.maxX == position.maxX && pos.minY == position.minY && pos.maxY == position.maxY) {
                                    continue;
                                }
                                if (pos.minY == position.minY) {
                                    h -= (int) Math.ceil(maxHeight * pos.ph) - dp(4);
                                    break;
                                }
                            }
                            outRect.bottom = -h;
                        }
                    }
                }
            }
        });
        adapter = new Adapter();
        adapter.setHasStableIds(true);
        listView.setAdapter(adapter);
        column.addView(listView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        footer = new FooterView(context);
        column.addView(footer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, FOOTER_HEIGHT_DP));

        selectionHelper.setParentView(this);
        selectionHelper.setScrollingParent(scrollView);
        selectionOverlay = selectionHelper.getOverlayView(context);
        if (selectionOverlay.getParent() instanceof ViewGroup) {
            ((ViewGroup) selectionOverlay.getParent()).removeView(selectionOverlay);
        }
        addView(selectionOverlay, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
    }

    public TextSelectionHelper.ChatListTextSelectionHelper getSelectionHelper() {
        return selectionHelper;
    }

    /** The tallest the block may be: the rest of the sheet decides it. */
    public void setMaxHeight(int maxHeight) {
        if (this.maxHeight != maxHeight) {
            this.maxHeight = maxHeight;
            requestLayout();
        }
    }

    /** The messages changed: hidden, or their look. */
    public void update() {
        adapter.notifyDataSetChanged();
        header.invalidate();
        invalidate();
    }

    /** The theme changed: every cell draws again with its colors and bubbles. */
    public void onThemeChanged() {
        for (MessageObject message : messages.items) {
            message.forceUpdate = true;
        }
        adapter.notifyDataSetChanged();
        for (int i = 0; i < listView.getChildCount(); i++) {
            listView.getChildAt(i).invalidate();
        }
        header.invalidate();
        footer.invalidate();
        listView.invalidate();
        invalidate();
    }

    public void clearSelection() {
        if (selectionHelper.isInSelectionMode()) {
            selectionHelper.clear();
        }
    }

    // ---- size ----

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        if (width != lastWidth && width > 0) {
            lastWidth = width;
            for (ScreenshotMessages.Unit unit : messages.units) {
                for (MessageObject message : unit.messages) {
                    message.parentWidth = width;
                    messages.relayout(message);
                }
            }
            adapter.notifyDataSetChanged();
        }
        final int limit = Math.max(maxHeight > 0 ? maxHeight : MeasureSpec.getSize(heightMeasureSpec), dp(120));
        final int widthSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY);
        // as tall as its messages, up to the limit: past it, they scroll
        scrollView.measure(widthSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
        int height = scrollView.getMeasuredHeight();
        if (animatedHeight >= 0 && heightAnimator != null) {
            height = Math.round(animatedHeight);
            scrollView.measure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        } else {
            animatedHeight = height;
        }
        selectionOverlay.measure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        setMeasuredDimension(width, height);
    }

    /** Animates the block from its height now to the height of what it shows next. */
    private void animateHeightFrom(int fromHeight) {
        if (heightAnimator != null) {
            heightAnimator.cancel();
        }
        animatedHeight = fromHeight;
        heightAnimator = ValueAnimator.ofFloat(0, 1);
        final int[] target = {-1};
        heightAnimator.addUpdateListener(a -> {
            if (target[0] < 0) {
                target[0] = measureTargetHeight();
            }
            animatedHeight = AndroidUtilities.lerp(fromHeight, target[0], (float) a.getAnimatedValue());
            requestLayout();
        });
        heightAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (heightAnimator == animation) {
                    heightAnimator = null;
                    animatedHeight = -1;
                    requestLayout();
                }
            }
        });
        heightAnimator.setDuration(320);
        heightAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        heightAnimator.start();
    }

    private int measureTargetHeight() {
        final int limit = Math.max(maxHeight > 0 ? maxHeight : dp(400), dp(120));
        return Math.min(limit, column.getMeasuredHeight());
    }

    // ---- drawing: the wallpaper behind, the corners and the fades ----

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        clipPath.rewind();
        rect.set(0, 0, w, h);
        clipPath.addRoundRect(rect, dp(CORNER_DP), dp(CORNER_DP), Path.Direction.CW);
        fadeHeight = dp(40);
        topFade = new LinearGradient(0, 0, 0, fadeHeight, 0xff000000, 0x00000000, Shader.TileMode.CLAMP);
        bottomFade = new LinearGradient(0, h - fadeHeight, 0, h, 0x00000000, 0xff000000, Shader.TileMode.CLAMP);
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        final int w = getWidth(), h = getHeight();
        for (int i = 0; i < listView.getChildCount(); i++) {
            final View child = listView.getChildAt(i);
            if (child instanceof ChatMessageCell) {
                ((ChatMessageCell) child).setParentViewSize(w, getWallpaperHeight(w));
            }
        }
        canvas.save();
        canvas.clipPath(clipPath);
        drawWallpaper(canvas, w, h);
        final boolean top = fadeAlpha > 0 && scrollView.getScrollY() > 0;
        final boolean bottom = fadeAlpha > 0 && scrollView.canScrollVertically(1);
        if (top || bottom) {
            canvas.saveLayer(0, 0, w, h, null);
            drawChild(canvas, scrollView, getDrawingTime());
            fadePaint.setAlpha((int) (0xff * fadeAlpha));
            if (top) {
                fadePaint.setShader(topFade);
                canvas.drawRect(0, 0, w, fadeHeight, fadePaint);
            }
            if (bottom) {
                fadePaint.setShader(bottomFade);
                canvas.drawRect(0, h - fadeHeight, w, h, fadePaint);
            }
            canvas.restore();
        } else {
            drawChild(canvas, scrollView, getDrawingTime());
        }
        canvas.restore();
        // the handles of a selection may reach past the corners
        drawChild(canvas, selectionOverlay, getDrawingTime());
    }

    /** The wallpaper keeps the shape of the screen, scaled to the width of the screenshot. */
    public static int getWallpaperHeight(int width) {
        final int sw = Math.min(AndroidUtilities.displaySize.x, AndroidUtilities.displaySize.y);
        final int sh = Math.max(AndroidUtilities.displaySize.x, AndroidUtilities.displaySize.y);
        if (sw <= 0) {
            return width * 2;
        }
        return (int) ((long) sh * width / sw);
    }

    /** Draws the wallpaper over {@code width} x {@code height}, centered, cropped like the chat crops it. */
    public void drawWallpaper(Canvas canvas, int width, int height) {
        final ScreenshotTheme current = theme.get();
        final Drawable wallpaper = current != null ? current.getWallpaper() : null;
        if (wallpaper == null) {
            canvas.drawColor(Theme.getColor(Theme.key_chat_wallpaper, theme));
            return;
        }
        final int wh = Math.max(height, getWallpaperHeight(width));
        final int top = (height - wh) / 2;
        wallpaper.copyBounds(savedBounds);
        try {
            if (wallpaper instanceof BitmapDrawable && ((BitmapDrawable) wallpaper).getBitmap() != null) {
                final BitmapDrawable bitmapDrawable = (BitmapDrawable) wallpaper;
                final float bw = bitmapDrawable.getBitmap().getWidth(), bh = bitmapDrawable.getBitmap().getHeight();
                final float scale = Math.max(width / bw, wh / bh);
                final int dw = (int) Math.ceil(bw * scale), dh = (int) Math.ceil(bh * scale);
                final int x = (width - dw) / 2, y = top + (wh - dh) / 2;
                canvas.save();
                canvas.clipRect(0, 0, width, height);
                wallpaper.setBounds(x, y, x + dw, y + dh);
                wallpaper.draw(canvas);
                canvas.restore();
            } else {
                canvas.save();
                canvas.clipRect(0, 0, width, height);
                wallpaper.setBounds(0, top, width, top + wh);
                wallpaper.draw(canvas);
                canvas.restore();
            }
        } catch (Exception e) {
            FileLog.e(e);
        } finally {
            // the chat's own wallpaper is shared with the chat under the sheet
            wallpaper.setBounds(savedBounds);
        }
    }

    private void onScrolled() {
        selectionHelper.onParentScrolled();
        animateFades(true);
        AndroidUtilities.cancelRunOnUIThread(hideFades);
        AndroidUtilities.runOnUIThread(hideFades, 600);
        // the date's and the footer's pills show the wallpaper behind them, which moved
        header.invalidate();
        footer.invalidate();
        invalidate();
    }

    private void animateFades(boolean show) {
        final float to = show ? 1f : 0f;
        if (fadeTarget == to && (fadeAnimator != null && fadeAnimator.isRunning() || fadeAlpha == to)) {
            return;
        }
        if (fadeAnimator != null) {
            fadeAnimator.cancel();
        }
        fadeTarget = to;
        fadeAnimator = ValueAnimator.ofFloat(fadeAlpha, to);
        fadeAnimator.addUpdateListener(a -> {
            fadeAlpha = (float) a.getAnimatedValue();
            invalidate();
        });
        fadeAnimator.setDuration(show ? 150 : 320);
        fadeAnimator.start();
        if (!show) {
            selectionHelper.stopScrolling();
        }
    }

    private float fadeTarget;

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        AndroidUtilities.cancelRunOnUIThread(hideFades);
        selectionHelper.clear(true);
    }

    // ---- touches: a selection's handles first, as in the chat ----

    private boolean locked;

    /** While the images are made, the screenshot doesn't change. */
    public void setLocked(boolean locked) {
        this.locked = locked;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (locked) {
            return true;
        }
        if (selectionHelper.isInSelectionMode()) {
            final TextSelectionHelper.TextSelectionOverlay overlay = selectionHelper.getOverlayView(getContext());
            if (overlay.onTouchEvent(ev)) {
                return true;
            }
            if (overlay.checkOnTap(ev)) {
                ev.setAction(MotionEvent.ACTION_CANCEL);
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    // ---- hiding ----

    private ScreenshotMessages.Unit swipingUnit;

    /** Whether nothing moves now: a page drawn for sharing is drawn as it rests. */
    public boolean isIdle() {
        return heightAnimator == null && swipingUnit == null;
    }

    /**
     * Hides a unit, with the messages under it sliding up and the block shrinking with them, or shows it again (it
     * fades in, the others make room).
     */
    public void setUnitHidden(ScreenshotMessages.Unit unit, boolean hidden) {
        if (unit.hidden == hidden) {
            return;
        }
        final HashMap<MessageObject, Integer> oldTops = new HashMap<>();
        for (int i = 0; i < listView.getChildCount(); i++) {
            final View child = listView.getChildAt(i);
            if (child instanceof ChatMessageCell) {
                final MessageObject message = ((ChatMessageCell) child).getMessageObject();
                if (message != null) {
                    oldTops.put(message, child.getTop());
                }
            }
        }
        final int oldListTop = listView.getTop();
        final int oldFooterTop = footer.getTop();
        final int oldHeight = getHeight();

        clearSelection();
        unit.hidden = hidden;
        messages.update();
        adapter.notifyDataSetChanged();
        header.invalidate();
        animateHeightFrom(oldHeight);

        getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                getViewTreeObserver().removeOnPreDrawListener(this);
                final ArrayList<View> moved = new ArrayList<>();
                for (int i = 0; i < listView.getChildCount(); i++) {
                    final View child = listView.getChildAt(i);
                    if (child instanceof ChatMessageCell) {
                        final ChatMessageCell cell = (ChatMessageCell) child;
                        cell.setSlidingOffset(0);
                        final Integer oldTop = oldTops.get(cell.getMessageObject());
                        if (oldTop != null) {
                            final int dy = (oldListTop + oldTop) - (listView.getTop() + child.getTop());
                            if (dy != 0) {
                                child.setTranslationY(dy);
                                moved.add(child);
                            }
                        } else if (!hidden && messages.getUnit(cell.getMessageObject()) == unit) {
                            child.setAlpha(0f);
                            child.animate().alpha(1f).setDuration(220).setStartDelay(100).setUpdateListener(a -> {
                                listView.invalidate();
                                invalidate();
                            }).start();
                        }
                    }
                }
                final int footerDy = oldFooterTop - footer.getTop();
                if (footerDy != 0) {
                    footer.setTranslationY(footerDy);
                    moved.add(footer);
                }
                for (View view : moved) {
                    view.animate().translationY(0).setDuration(320).setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                        .setUpdateListener(a -> {
                            listView.invalidate();
                            invalidate();
                        }).start();
                }
                return true;
            }
        });
    }

    // ---- the list ----

    public class ListView extends RecyclerListView {

        private final ArrayList<MessageObject.GroupedMessages> drawingGroups = new ArrayList<>();
        private final int touchSlop;
        private float startX, startY;
        private boolean maybeSwipe, swiping, passedThreshold;
        private float swipeOffset;
        private VelocityTracker velocityTracker;
        private ValueAnimator releaseAnimator;
        private final Paint iconBackgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Drawable hideIcon;

        public ListView(Context context) {
            super(context, theme);
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            final Drawable icon = ContextCompat.getDrawable(context, R.drawable.menu_hide_gift);
            hideIcon = icon != null ? icon.mutate() : null;
        }

        @Override
        public boolean drawChild(Canvas canvas, View child, long drawingTime) {
            if (!(child instanceof ChatMessageCell)) {
                return super.drawChild(canvas, child, drawingTime);
            }
            final ChatMessageCell cell = (ChatMessageCell) child;
            final boolean r = super.drawChild(canvas, child, drawingTime);
            canvas.save();
            canvas.translate(cell.getX(), cell.getY());
            canvas.save();
            canvas.scale(cell.getScaleX(), cell.getScaleY(), cell.getPivotX(), cell.getPivotY());
            cell.drawContent(canvas, true);
            cell.layoutTextXY(true);
            cell.drawMessageText(canvas);
            final MessageObject.GroupedMessages group = cell.getCurrentMessagesGroup();
            final MessageObject.GroupedMessagePosition position = cell.getCurrentPosition();
            if (group == null || position != null && ((position.flags & cell.captionFlag()) != 0 && (position.flags & MessageObject.POSITION_FLAG_LEFT) != 0 || group.isDocuments)) {
                cell.drawCaptionLayout(canvas, false, cell.getAlpha());
                cell.drawReactionsLayout(canvas, cell.getAlpha(), null);
                cell.drawCommentLayout(canvas, cell.getAlpha());
            }
            if (group != null) {
                cell.drawNamesLayout(canvas, cell.getAlpha());
            }
            if (position == null || position.last) {
                cell.drawTime(canvas, cell.getAlpha(), true);
            }
            cell.drawOverlays(canvas);
            canvas.restore();
            cell.getTransitionParams().recordDrawingStatePreview();
            canvas.restore();
            return r;
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            drawGroupBackgrounds(canvas);
            super.dispatchDraw(canvas);
            drawAvatars(canvas);
            drawHideIcon(canvas);
        }

        private void drawGroupBackgrounds(Canvas canvas) {
            drawingGroups.clear();
            final int count = getChildCount();
            for (int i = 0; i < count; i++) {
                final View child = getChildAt(i);
                if (!(child instanceof ChatMessageCell)) {
                    continue;
                }
                final ChatMessageCell cell = (ChatMessageCell) child;
                final MessageObject.GroupedMessages group = cell.getCurrentMessagesGroup();
                if (group == null || group.messages.size() <= 1 || cell.getCurrentPosition() == null) {
                    continue;
                }
                if (!drawingGroups.contains(group)) {
                    group.transitionParams.left = 0;
                    group.transitionParams.top = 0;
                    group.transitionParams.right = 0;
                    group.transitionParams.bottom = 0;
                    group.transitionParams.pinnedBotton = false;
                    group.transitionParams.pinnedTop = false;
                    group.transitionParams.cell = cell;
                    drawingGroups.add(group);
                }
                group.transitionParams.pinnedTop = cell.isPinnedTop();
                group.transitionParams.pinnedBotton = cell.isPinnedBottom();
                final int left = cell.getLeft() + cell.getBackgroundDrawableLeft();
                final int right = cell.getLeft() + cell.getBackgroundDrawableRight();
                int top = cell.getTop() + cell.getPaddingTop() + cell.getBackgroundDrawableTop();
                int bottom = cell.getTop() + cell.getPaddingTop() + cell.getBackgroundDrawableBottom();
                if ((cell.getCurrentPosition().flags & MessageObject.POSITION_FLAG_TOP) == 0) {
                    top -= dp(10);
                }
                if ((cell.getCurrentPosition().flags & MessageObject.POSITION_FLAG_BOTTOM) == 0) {
                    bottom += dp(10);
                }
                if (group.transitionParams.top == 0 || top < group.transitionParams.top) {
                    group.transitionParams.top = top;
                }
                if (group.transitionParams.bottom == 0 || bottom > group.transitionParams.bottom) {
                    group.transitionParams.bottom = bottom;
                }
                if (group.transitionParams.left == 0 || left < group.transitionParams.left) {
                    group.transitionParams.left = left;
                }
                if (group.transitionParams.right == 0 || right > group.transitionParams.right) {
                    group.transitionParams.right = right;
                }
            }
            for (int i = 0; i < drawingGroups.size(); i++) {
                final MessageObject.GroupedMessages group = drawingGroups.get(i);
                final ChatMessageCell cell = group.transitionParams.cell;
                if (cell == null) {
                    continue;
                }
                final float x = cell.getNonAnimationTranslationX(true);
                final float l = group.transitionParams.left + x + group.transitionParams.offsetLeft;
                final float t = group.transitionParams.top + group.transitionParams.offsetTop + cell.getTranslationY();
                final float r = group.transitionParams.right + x + group.transitionParams.offsetRight;
                final float b = group.transitionParams.bottom + group.transitionParams.offsetBottom + cell.getTranslationY();
                cell.drawBackground(canvas, (int) l, (int) t, (int) r, (int) b, group.transitionParams.pinnedTop, group.transitionParams.pinnedBotton, false, 0);
                group.transitionParams.cell = null;
                group.transitionParams.drawCaptionLayout = group.hasCaption;
            }
        }

        /** Senders' photos in groups, at the bottom of each run of their messages, as the chat draws them. */
        private void drawAvatars(Canvas canvas) {
            for (int i = 0; i < getChildCount(); i++) {
                final View child = getChildAt(i);
                if (!(child instanceof ChatMessageCell)) {
                    continue;
                }
                final ChatMessageCell cell = (ChatMessageCell) child;
                if (!cell.isAvatarVisible || cell.drawPinnedBottom()) {
                    continue;
                }
                final ImageReceiver avatar = cell.getAvatarImage();
                if (avatar == null) {
                    continue;
                }
                int y = (int) (cell.getY() + cell.getPaddingTop() + cell.getLayoutHeight());
                final int cellBottom = (int) (cell.getY() + cell.getMeasuredHeight());
                if (y > cellBottom) {
                    y = cellBottom;
                }
                final int runTop = getRunTop(cell);
                if (y - dp(48) < runTop) {
                    y = runTop + dp(48);
                }
                canvas.save();
                final float tx = cell.getSlidingOffsetX();
                if (tx != 0) {
                    canvas.translate(tx, 0);
                }
                avatar.setImageY(y - dp(44));
                avatar.setVisible(true, false);
                avatar.setAlpha(cell.getAlpha());
                avatar.draw(canvas);
                canvas.restore();
            }
        }

        /** The top of the first message of the run of messages a cell ends. */
        private int getRunTop(ChatMessageCell cell) {
            int top = (int) cell.getY() + cell.getPaddingTop();
            ChatMessageCell current = cell;
            for (int guard = 0; guard < 50 && current.drawPinnedTop(); guard++) {
                final ScreenshotMessages.Unit unit = messages.getUnit(current.getMessageObject());
                final int unitIndex = unit != null ? messages.units.indexOf(unit) : -1;
                ScreenshotMessages.Unit older = null;
                for (int k = unitIndex - 1; k >= 0; k--) {
                    if (!messages.units.get(k).hidden) {
                        older = messages.units.get(k);
                        break;
                    }
                }
                if (older == null || current.getCurrentMessagesGroup() != null && (current.getCurrentPosition() == null || (current.getCurrentPosition().flags & MessageObject.POSITION_FLAG_TOP) == 0)) {
                    break;
                }
                final ChatMessageCell olderCell = findCell(older.messages.get(older.messages.size() - 1));
                if (olderCell == null) {
                    break;
                }
                top = (int) olderCell.getY() + olderCell.getPaddingTop();
                current = olderCell;
            }
            return top;
        }

        private ChatMessageCell findCell(MessageObject message) {
            for (int i = 0; i < getChildCount(); i++) {
                final View child = getChildAt(i);
                if (child instanceof ChatMessageCell && ((ChatMessageCell) child).getMessageObject() == message) {
                    return (ChatMessageCell) child;
                }
            }
            return null;
        }

        private void drawHideIcon(Canvas canvas) {
            if (swipingUnit == null) {
                return;
            }
            final float tx = swipeOffset;
            final float progress = Math.max(0, Math.min(1, (-tx - dp(20)) / dp(40)));
            if (progress <= 0) {
                return;
            }
            int top = Integer.MAX_VALUE, bottom = Integer.MIN_VALUE;
            for (int i = 0; i < getChildCount(); i++) {
                final View child = getChildAt(i);
                if (child instanceof ChatMessageCell && messages.getUnit(((ChatMessageCell) child).getMessageObject()) == swipingUnit) {
                    top = Math.min(top, (int) child.getY() + child.getPaddingTop());
                    bottom = Math.max(bottom, (int) (child.getY() + child.getMeasuredHeight()));
                }
            }
            if (top > bottom) {
                return;
            }
            final float cx = getMeasuredWidth() + tx * (swipingUnit.isOut() ? 0.5f : 1f);
            final float cy = (top + bottom) / 2f;
            final float scale = passedThreshold ? 1f + 0.1f * progress : 0.8f * progress;
            final float radius = dp(16) * scale;
            theme.applyServiceShaderMatrix(getMeasuredWidth(), getMeasuredHeight(), 0, cy - radius);
            final Paint background = Theme.getThemePaint(Theme.key_paint_chatActionBackground, theme);
            iconBackgroundPaint.set(background);
            iconBackgroundPaint.setAlpha((int) (background.getAlpha() * Math.min(1, progress * 1.5f)));
            canvas.drawCircle(cx, cy, radius, iconBackgroundPaint);
            if (theme.hasGradientService()) {
                final Paint darken = Theme.chat_actionBackgroundGradientDarkenPaint;
                if (darken != null) {
                    canvas.drawCircle(cx, cy, radius, darken);
                }
            }
            if (hideIcon != null) {
                final int size = (int) (dp(20) * scale);
                hideIcon.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_chat_serviceText, theme), PorterDuff.Mode.SRC_IN));
                hideIcon.setAlpha((int) (0xff * Math.min(1, progress * 1.5f)));
                hideIcon.setBounds((int) (cx - size / 2f), (int) (cy - size / 2f), (int) (cx + size / 2f), (int) (cy + size / 2f));
                hideIcon.draw(canvas);
            }
        }

        // swipe to hide

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            if (handleSwipe(e)) {
                return true;
            }
            return super.onInterceptTouchEvent(e);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent e) {
            final boolean handled = handleSwipe(e);
            if (swiping || handled) {
                return true;
            }
            super.onTouchEvent(e);
            // keep the touch: a drag to the left that starts between texts is still a swipe
            return e.getActionMasked() == MotionEvent.ACTION_DOWN ? findChildViewUnder(e.getX(), e.getY()) instanceof ChatMessageCell : maybeSwipe;
        }

        private boolean handleSwipe(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    if (releaseAnimator != null && releaseAnimator.isRunning()) {
                        maybeSwipe = false;
                        return false;
                    }
                    startX = e.getX();
                    startY = e.getY();
                    swiping = false;
                    passedThreshold = false;
                    final View child = findChildViewUnder(e.getX(), e.getY());
                    maybeSwipe = child instanceof ChatMessageCell && !selectionHelper.isInSelectionMode();
                    if (maybeSwipe) {
                        swipingUnit = messages.getUnit(((ChatMessageCell) child).getMessageObject());
                        maybeSwipe = swipingUnit != null;
                    }
                    if (velocityTracker != null) {
                        velocityTracker.recycle();
                    }
                    velocityTracker = VelocityTracker.obtain();
                    velocityTracker.addMovement(e);
                    return false;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (velocityTracker != null) {
                        velocityTracker.addMovement(e);
                    }
                    final float dx = e.getX() - startX, dy = e.getY() - startY;
                    if (!swiping) {
                        if (!maybeSwipe || selectionHelper.isInSelectionMode()) {
                            return false;
                        }
                        if (Math.abs(dy) > touchSlop && Math.abs(dy) > Math.abs(dx)) {
                            maybeSwipe = false;
                            return false;
                        }
                        if (dx < -touchSlop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                            swiping = true;
                            startX = e.getX();
                            selectionHelper.cancelTextSelectionRunnable();
                            getParent().requestDisallowInterceptTouchEvent(true);
                            scrollView.requestDisallowInterceptTouchEvent(true);
                            cancelCellTouches();
                        } else {
                            return false;
                        }
                    }
                    setSwipeOffset(Math.min(0, e.getX() - startX));
                    final boolean passed = -swipeOffset >= dp(60);
                    if (passed != passedThreshold) {
                        passedThreshold = passed;
                        if (passed) {
                            try {
                                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                            } catch (Exception ignore) {
                            }
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    final boolean wasSwiping = swiping;
                    float velocity = 0;
                    if (velocityTracker != null) {
                        velocityTracker.addMovement(e);
                        velocityTracker.computeCurrentVelocity(1000);
                        velocity = velocityTracker.getXVelocity();
                        velocityTracker.recycle();
                        velocityTracker = null;
                    }
                    swiping = false;
                    maybeSwipe = false;
                    if (wasSwiping) {
                        final boolean hide = e.getActionMasked() == MotionEvent.ACTION_UP && (passedThreshold || velocity < -dp(900) && -swipeOffset > dp(30));
                        release(hide);
                        return true;
                    }
                    swipingUnit = null;
                    return false;
                }
            }
            return false;
        }

        private void cancelCellTouches() {
            final MotionEvent cancel = MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0, 0, 0);
            for (int i = 0; i < getChildCount(); i++) {
                getChildAt(i).dispatchTouchEvent(cancel);
            }
            cancel.recycle();
        }

        private void setSwipeOffset(float offset) {
            swipeOffset = offset;
            for (int i = 0; i < getChildCount(); i++) {
                final View child = getChildAt(i);
                if (child instanceof ChatMessageCell && messages.getUnit(((ChatMessageCell) child).getMessageObject()) == swipingUnit) {
                    ((ChatMessageCell) child).setSlidingOffset(offset);
                }
            }
            invalidate();
        }

        private void release(boolean hide) {
            final ScreenshotMessages.Unit unit = swipingUnit;
            final boolean willHide = hide && unit != null && delegate.canHide(unit);
            final float from = swipeOffset;
            final float to = willHide ? -getMeasuredWidth() : 0;
            releaseAnimator = ValueAnimator.ofFloat(0, 1);
            releaseAnimator.addUpdateListener(a -> setSwipeOffset(AndroidUtilities.lerp(from, to, (float) a.getAnimatedValue())));
            releaseAnimator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    releaseAnimator = null;
                    if (willHide) {
                        setUnitHidden(unit, true);
                        delegate.onHidden(unit);
                    } else {
                        setSwipeOffset(0);
                    }
                    swipingUnit = null;
                    swipeOffset = 0;
                    passedThreshold = false;
                    invalidate();
                }
            });
            releaseAnimator.setDuration(willHide ? 220 : 260);
            releaseAnimator.setInterpolator(willHide ? CubicBezierInterpolator.EASE_IN : CubicBezierInterpolator.EASE_OUT_BACK);
            releaseAnimator.start();
        }
    }

    private class Adapter extends RecyclerListView.SelectionAdapter {

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return false;
        }

        @Override
        public int getItemCount() {
            return messages.items.size();
        }

        @Override
        public long getItemId(int position) {
            final MessageObject message = messages.items.get(position);
            Long id = stableIds.get(message);
            if (id == null) {
                id = nextStableId++;
                stableIds.put(message, id);
            }
            return id;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            final ChatMessageCell cell = new ChatMessageCell(parent.getContext(), currentAccount, false, sharedResources, theme) {
                @Override
                public void invalidate() {
                    super.invalidate();
                    listView.invalidate();
                    ScreenshotPreview.this.invalidate();
                }

                @Override
                public void invalidate(int l, int t, int r, int b) {
                    super.invalidate(l, t, r, b);
                    listView.invalidate();
                    ScreenshotPreview.this.invalidate();
                }
            };
            cell.setClipChildren(false);
            cell.setClipToPadding(false);
            cell.setDelegate(new ChatMessageCell.ChatMessageCellDelegate() {
                @Override
                public TextSelectionHelper.ChatListTextSelectionHelper getTextSelectionHelper() {
                    return selectionHelper;
                }

                @Override
                public boolean hasSelectedMessages() {
                    return true;
                }

                @Override
                public boolean isTextSelectionAlwaysOn() {
                    return true;
                }

                @Override
                public boolean canPerformActions() {
                    return false;
                }
            });
            return new RecyclerListView.Holder(cell);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            final ChatMessageCell cell = (ChatMessageCell) holder.itemView;
            final MessageObject message = messages.items.get(position);
            chatFlags.apply(cell);
            cell.setInvalidateSpoilersParent(true);
            cell.setParentViewSize(getWidth() > 0 ? getWidth() : lastWidth, getWallpaperHeight(getWidth() > 0 ? getWidth() : lastWidth));
            if (swipingUnit == null || messages.getUnit(message) != swipingUnit) {
                cell.setSlidingOffset(0);
            }
            cell.setTranslationY(0);
            cell.animate().cancel();
            cell.setAlpha(1f);
            cell.setMessageObject(message, messages.getGroup(message), messages.isPinnedBottom(message), messages.isPinnedTop(message), false);
        }

        @Override
        public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
            if (holder.itemView instanceof ChatMessageCell) {
                ((ChatMessageCell) holder.itemView).setSlidingOffset(0);
                holder.itemView.setTranslationY(0);
            }
        }
    }

    // ---- cutting text ----

    private class CutSelectionHelper extends TextSelectionHelper.ChatListTextSelectionHelper {

        CutSelectionHelper() {
            resourcesProvider = theme;
        }

        @Override
        protected Theme.ResourcesProvider getResourcesProvider() {
            return theme;
        }

        @Override
        protected boolean canCopy() {
            return false;
        }

        @Override
        protected boolean canShowQuote() {
            return true;
        }

        @Override
        public void invalidate() {
            super.invalidate();
            if (listView != null) {
                listView.invalidate();
            }
            ScreenshotPreview.this.invalidate();
        }

        @Override
        protected CharSequence getQuoteActionTitle() {
            final Target target = getTarget();
            final boolean cut = target != null && messages.isCut(target.message, target.which, selectionStart, selectionEnd);
            return LocaleController.getString(cut ? R.string.CustomizeScreenshotUncut : R.string.CustomizeScreenshotCut);
        }

        @Override
        protected void onQuoteClick(MessageObject messageObject, int start, int end, CharSequence text) {
            final Target target = getTarget();
            if (target == null) {
                delegate.onCutChanged(false);
                return;
            }
            final boolean changed = messages.toggleCut(target.message, target.which, start, end);
            if (changed) {
                final ScreenshotMessages.Unit unit = messages.getUnit(target.message);
                if (unit != null) {
                    for (MessageObject message : unit.messages) {
                        message.forceUpdate = true;
                    }
                }
                AndroidUtilities.runOnUIThread(() -> {
                    adapter.notifyDataSetChanged();
                    ScreenshotPreview.this.invalidate();
                });
            }
            delegate.onCutChanged(changed);
        }

        /** The copy whose text is selected, and which of its texts: null for texts that can't be cut. */
        private Target getTarget() {
            final ChatMessageCell cell = getSelectedCell();
            if (cell == null || cell.getMessageObject() == null) {
                return null;
            }
            final int type = getTextSelectionType(cell);
            final MessageObject message = cell.getMessageObject();
            if (type == TYPE_MESSAGE) {
                if (message.messageText == null || message.isVoiceTranscriptionOpen()) {
                    return null;
                }
                return new Target(message, ScreenshotMessages.TEXT_MESSAGE);
            } else if (type == TYPE_CAPTION) {
                if (message.isVoiceTranscriptionOpen() || cell.getCaptionLayout() == null) {
                    return null;
                }
                final CharSequence laidOut = cell.getCaptionLayout().text;
                if (ScreenshotMessages.isSameText(laidOut, message.caption)) {
                    return new Target(message, ScreenshotMessages.TEXT_CAPTION);
                }
                final MessageObject.GroupedMessages group = cell.getCurrentMessagesGroup();
                if (group != null) {
                    for (MessageObject m : group.messages) {
                        if (ScreenshotMessages.isSameText(laidOut, m.caption)) {
                            return new Target(m, ScreenshotMessages.TEXT_CAPTION);
                        }
                    }
                }
            }
            return null;
        }
    }

    private static class Target {
        final MessageObject message;
        final int which;

        Target(MessageObject message, int which) {
            this.message = message;
            this.which = which;
        }
    }

    // ---- the date at the top and "Telegram" at the bottom ----

    public class HeaderView extends View {

        private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF pill = new RectF();
        private String text;
        private StaticLayout layout;

        public HeaderView(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            drawHeader(canvas, getWidth(), getHeight(), getTop() - scrollView.getScrollY());
        }

        /** Draws the date pill in a {@code width} x {@code height} box; {@code offsetY} is the box's top in the block. */
        public void drawHeader(Canvas canvas, int width, int height, float offsetY) {
            final MessageObject first = messages.getFirstShown();
            if (first == null) {
                return;
            }
            final String date = LocaleController.formatDateChat(first.messageOwner.date);
            final Paint themePaint = Theme.getThemePaint(Theme.key_paint_chatActionText, theme);
            if (themePaint instanceof TextPaint) {
                textPaint.set((TextPaint) themePaint);
            } else {
                textPaint.setTextSize(dp(Math.max(16, org.telegram.messenger.SharedConfig.fontSize) - 2));
                textPaint.setTypeface(AndroidUtilities.bold());
            }
            textPaint.setColor(serviceTextColor());
            if (layout == null || !date.equals(text) || layout.getPaint().getTextSize() != textPaint.getTextSize()) {
                text = date;
                layout = new StaticLayout(date, textPaint, (int) Math.ceil(textPaint.measureText(date)) + 1, Layout.Alignment.ALIGN_NORMAL, 1f, 0f, false);
            }
            final float w = layout.getWidth() + dp(16);
            final float h = layout.getHeight() + dp(8);
            pill.set((width - w) / 2f, (height - h) / 2f + dp(2), (width + w) / 2f, (height + h) / 2f + dp(2));
            drawServicePill(canvas, pill, offsetY);
            canvas.save();
            canvas.translate(pill.left + dp(8), pill.top + dp(4));
            layout.draw(canvas);
            canvas.restore();
        }
    }

    public class FooterView extends View {

        private final Drawable plane;
        private final Drawable wordmark;

        public FooterView(Context context) {
            super(context);
            final Drawable p = ContextCompat.getDrawable(context, R.drawable.send_plane_24);
            final Drawable t = ContextCompat.getDrawable(context, R.drawable.telegram_logo);
            plane = p != null ? p.mutate() : null;
            wordmark = t != null ? t.mutate() : null;
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            drawFooter(canvas, getWidth(), getHeight(), getTop() - scrollView.getScrollY());
        }

        private final RectF footerPill = new RectF();

        /**
         * Draws the plane and "Telegram" on a service pill (like the date's), centered in {@code width} x
         * {@code height}: it reads on any wallpaper, in any theme. {@code offsetY} is where the footer sits on the
         * wallpaper, for the pill's blurred background.
         */
        public void drawFooter(Canvas canvas, int width, int height, float offsetY) {
            final int color = serviceTextColor();
            final PorterDuffColorFilter filter = new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN);
            final int planeSize = dp(16);
            final int wordHeight = dp(12);
            final int wordWidth = wordmark != null && wordmark.getIntrinsicHeight() > 0 ? wordmark.getIntrinsicWidth() * wordHeight / wordmark.getIntrinsicHeight() : 0;
            final int gap = dp(4);
            final int total = planeSize + gap + wordWidth;
            final float pillW = total + dp(20), pillH = dp(26);
            footerPill.set((width - pillW) / 2f, (height - pillH) / 2f, (width + pillW) / 2f, (height + pillH) / 2f);
            drawServicePill(canvas, footerPill, offsetY);
            int x = (width - total) / 2;
            final int cy = height / 2;
            if (plane != null) {
                plane.setColorFilter(filter);
                plane.setBounds(x, cy - planeSize / 2, x + planeSize, cy + planeSize / 2);
                plane.draw(canvas);
            }
            x += planeSize + gap;
            if (wordmark != null) {
                wordmark.setColorFilter(filter);
                // the wordmark's descender ("g") sits under the line: its box is lowered a little
                final int top = cy - wordHeight / 2 + dp(1);
                wordmark.setBounds(x, top, x + wordWidth, top + wordHeight);
                wordmark.draw(canvas);
            }
        }
    }

    /** The color of service text (dates, "Telegram") in the look chosen now: the one its service paint has. */
    private int serviceTextColor() {
        final Paint paint = Theme.getThemePaint(Theme.key_paint_chatActionText, theme);
        return paint != null ? paint.getColor() : Theme.getColor(Theme.key_chat_serviceText, theme);
    }

    /** A service pill (the date's background) in the look chosen now; {@code offsetY} is its place on the wallpaper. */
    private void drawServicePill(Canvas canvas, RectF pill, float offsetY) {
        final float r = pill.height() / 2f;
        theme.applyServiceShaderMatrix(getWidth(), getWallpaperHeight(getWidth()), 0, offsetY + pill.top);
        canvas.drawRoundRect(pill, r, r, Theme.getThemePaint(Theme.key_paint_chatActionBackground, theme));
        if (theme.hasGradientService()) {
            final Paint darken = Theme.getThemePaint(Theme.key_paint_chatActionBackgroundDarken, theme);
            if (darken != null) {
                canvas.drawRoundRect(pill, r, r, darken);
            }
        }
    }

    // ---- pages for sharing ----

    /**
     * The tops and bottoms of each unit shown, in the column (oldest first): pages are cut between them, never through
     * one.
     */
    public int[][] getUnitBounds() {
        final ArrayList<int[]> bounds = new ArrayList<>();
        final int listTop = listView.getTop();
        for (ScreenshotMessages.Unit unit : messages.units) {
            if (unit.hidden) {
                continue;
            }
            int top = Integer.MAX_VALUE, bottom = Integer.MIN_VALUE;
            for (int i = 0; i < listView.getChildCount(); i++) {
                final View child = listView.getChildAt(i);
                if (child instanceof ChatMessageCell && messages.getUnit(((ChatMessageCell) child).getMessageObject()) == unit) {
                    top = Math.min(top, listTop + child.getTop());
                    bottom = Math.max(bottom, listTop + child.getBottom());
                }
            }
            if (top <= bottom) {
                bounds.add(new int[]{top, bottom});
            }
        }
        final int[] tops = new int[bounds.size()], bottoms = new int[bounds.size()];
        for (int i = 0; i < bounds.size(); i++) {
            tops[i] = bounds.get(i)[0];
            bottoms[i] = bounds.get(i)[1];
        }
        return new int[][]{tops, bottoms};
    }

    /**
     * Draws one page of the screenshot: the wallpaper, the date, the messages from {@code fromY} to {@code toY} of the
     * column, and the footer, into {@code width} x {@code pageHeight}.
     */
    public void drawPage(Canvas canvas, int fromY, int toY, int pageHeight, boolean first, boolean last) {
        final int width = getWidth();
        drawWallpaper(canvas, width, pageHeight);
        final int headerHeight = header.getHeight();
        final int footerHeight = footer.getHeight();
        int y = 0;
        if (first) {
            header.drawHeader(canvas, width, headerHeight, 0);
            y += headerHeight;
        } else {
            y += dp(8);
        }
        canvas.save();
        canvas.translate(0, y - fromY);
        canvas.clipRect(0, fromY, width, toY);
        canvas.translate(listView.getLeft(), listView.getTop());
        listView.draw(canvas);
        canvas.restore();
        y += toY - fromY;
        if (last) {
            canvas.save();
            canvas.translate(0, y);
            footer.drawFooter(canvas, width, footerHeight, y);
            canvas.restore();
        }
    }
}
