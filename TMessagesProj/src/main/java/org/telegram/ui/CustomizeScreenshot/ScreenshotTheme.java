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

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.TextPaint;
import android.util.SparseIntArray;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.EmojiThemes;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.MessageDrawable;
import org.telegram.ui.Stories.recorder.PreviewView;
import org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable;

import java.util.HashMap;
import java.util.Map;

/**
 * The look of the screenshot: the colors, bubbles and service paints its messages are drawn with, and the wallpaper
 * behind them.
 * <ul>
 * <li>{@link #ofChat}: the chat exactly as it looks now (its own resources and wallpaper, shared, not copied);</li>
 * <li>{@link #ofEmojiTheme}: one of Telegram's chat themes, in its day or night variant;</li>
 * <li>{@link #ofApp}: the app's own day or night theme, for the chat's look in the other mode.</li>
 * </ul>
 * The last two own their resources, built the way a chat builds them for a chat theme
 * ({@code ChatActivity.ThemeDelegate}), so nothing global changes and the chat under the editor is never touched.
 */
public class ScreenshotTheme implements Theme.ResourcesProvider {

    private final Theme.ResourcesProvider chatProvider;
    private final boolean ownResources;
    private final boolean dark;

    private final SparseIntArray colors;
    private final HashMap<String, Drawable> drawables = new HashMap<>();
    private final HashMap<String, Paint> paints = new HashMap<>();
    private Drawable wallpaper;

    private Bitmap serviceBitmap;
    private BitmapShader serviceShader;
    private final Matrix serviceMatrix = new Matrix();
    private boolean drawServiceGradient;

    private ScreenshotTheme(Theme.ResourcesProvider chatProvider, SparseIntArray colors, Drawable wallpaper, boolean dark, boolean ownResources) {
        this.chatProvider = chatProvider;
        this.colors = colors;
        this.wallpaper = wallpaper;
        this.dark = dark;
        this.ownResources = ownResources;
        if (ownResources) {
            initDrawables();
            initPaints();
            initServiceColors();
        }
    }

    /** The chat as it is now: its own resources provider and the wallpaper on screen behind it. */
    public static ScreenshotTheme ofChat(Theme.ResourcesProvider chatProvider, Drawable chatWallpaper, boolean dark) {
        return new ScreenshotTheme(chatProvider, null, chatWallpaper, dark, false);
    }

    /** A Telegram chat theme in its day or night variant. {@code onWallpaperLoaded} runs when its pattern arrives. */
    public static ScreenshotTheme ofEmojiTheme(int account, EmojiThemes theme, boolean dark, Theme.ResourcesProvider chatProvider) {
        final int index = dark ? 1 : 0;
        SparseIntArray colors;
        try {
            colors = theme.createColors(account, index);
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        }
        Drawable wallpaper = null;
        try {
            wallpaper = PreviewView.getBackgroundDrawableFromTheme(account, theme, 0, dark);
        } catch (Exception e) {
            FileLog.e(e);
        }
        if (wallpaper == null) {
            wallpaper = gradientFrom(colors, dark);
        }
        return new ScreenshotTheme(chatProvider, colors, wallpaper, dark, true);
    }

    /**
     * The app's own theme for day or night, the one the app switches to (as a chat with no theme of its own does when
     * its mode is forced), with that theme's own wallpaper: the user's, or the theme's default one.
     */
    public static ScreenshotTheme ofApp(boolean dark, Theme.ResourcesProvider chatProvider) {
        final SparseIntArray colors;
        final Theme.ThemeInfo themeInfo;
        try {
            themeInfo = EmojiThemes.getDefaultThemeInfo(dark);
            colors = EmojiThemes.getPreviewColors(themeInfo);
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        }
        final SparseIntArray fallbackKeys = Theme.getFallbackKeys();
        for (int i = 0; i < fallbackKeys.size(); i++) {
            final int key = fallbackKeys.keyAt(i);
            final int fallback = fallbackKeys.valueAt(i);
            if (colors.indexOfKey(key) < 0) {
                final int index = colors.indexOfKey(fallback);
                if (index >= 0) {
                    colors.put(key, colors.valueAt(index));
                }
            }
        }
        final int[] defaults = Theme.getDefaultColors();
        for (int i = 0; i < defaults.length; i++) {
            if (colors.indexOfKey(i) < 0) {
                colors.put(i, defaults[i]);
            }
        }
        Drawable wallpaper = themeWallpaper(themeInfo, colors);
        if (wallpaper == null) {
            wallpaper = gradientFrom(colors, dark);
        }
        return new ScreenshotTheme(chatProvider, colors, wallpaper, dark, true);
    }

    /**
     * The wallpaper of an app theme that may not be the one in use: the wallpaper the user chose for it, else its
     * accent's pattern and colors, else Telegram's default one. Built without touching the wallpaper in use.
     */
    private static Drawable themeWallpaper(Theme.ThemeInfo themeInfo, SparseIntArray colors) {
        try {
            final Theme.ThemeAccent accent = themeInfo.getAccent(false);
            final Theme.OverrideWallpaperInfo override = accent != null && accent.overrideWallpaper != null ? accent.overrideWallpaper : themeInfo.overrideWallpaper;
            final boolean defaultTheme = themeInfo.firstAccentIsDefault && themeInfo.currentAccentId == Theme.DEFALT_THEME_ACCENT_ID;
            final int intensity = override != null
                ? (int) (override.intensity * 100)
                : (int) (accent != null ? accent.patternIntensity * 100 : themeInfo.patternIntensity);
            final Theme.BackgroundDrawableSettings settings = Theme.createBackgroundDrawable(
                themeInfo, override, colors,
                accent != null ? accent.patternSlug : null,
                null, -1, intensity, 0, defaultTheme,
                false, false, accent != null && accent.patternMotion,
                null, true
            );
            return settings != null ? settings.wallpaper : null;
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        }
    }

    private static Drawable gradientFrom(SparseIntArray colors, boolean dark) {
        final int c1 = colors.get(Theme.key_chat_wallpaper, 0);
        if (c1 != 0) {
            final int c2 = colors.get(Theme.key_chat_wallpaper_gradient_to1, 0);
            final int c3 = colors.get(Theme.key_chat_wallpaper_gradient_to2, 0);
            final int c4 = colors.get(Theme.key_chat_wallpaper_gradient_to3, 0);
            if (c2 != 0 || c3 != 0) {
                return new MotionBackgroundDrawable(c1, c2, c3, c4, false);
            }
            return new MotionBackgroundDrawable(c1, c1, c1, c1, false);
        }
        if (dark) {
            return new MotionBackgroundDrawable(0xff1b2836, 0xff121a22, 0xff1b3437, 0xff112127, false);
        }
        return new MotionBackgroundDrawable(0xffdbddbb, 0xff6ba587, 0xffd5d88d, 0xff88b884, false);
    }

    public Drawable getWallpaper() {
        return wallpaper;
    }

    public boolean ownsResources() {
        return ownResources;
    }

    // ---- resources, built as ChatActivity.ThemeDelegate builds them for a chat theme ----

    private void initDrawables() {
        if (ApplicationLoader.applicationContext != null) {
            Theme.createChatResources(ApplicationLoader.applicationContext, false);
        }
        final Map<String, Drawable> map = Theme.getThemeDrawablesMap();
        for (Map.Entry<String, Drawable> entry : map.entrySet()) {
            Drawable drawable;
            switch (entry.getKey()) {
                case Theme.key_drawable_msgIn:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_TEXT, false, false, this);
                    break;
                case Theme.key_drawable_msgInSelected:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_TEXT, false, true, this);
                    break;
                case Theme.key_drawable_msgInMedia:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_MEDIA, false, false, this);
                    break;
                case Theme.key_drawable_msgInMediaSelected:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_MEDIA, false, true, this);
                    break;
                case Theme.key_drawable_msgOut:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_TEXT, true, false, this);
                    break;
                case Theme.key_drawable_msgOutSelected:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_TEXT, true, true, this);
                    break;
                case Theme.key_drawable_msgOutMedia:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_MEDIA, true, false, this);
                    break;
                case Theme.key_drawable_msgOutMediaSelected:
                    drawable = new MessageDrawable(MessageDrawable.TYPE_MEDIA, true, true, this);
                    break;
                default:
                    drawable = entry.getValue();
                    final Drawable.ConstantState state = drawable == null ? null : drawable.getConstantState();
                    drawable = state != null ? state.newDrawable().mutate() : null;
                    if (drawable != null) {
                        final int colorKey = Theme.getThemeDrawableColorKey(entry.getKey());
                        if (colorKey >= 0) {
                            Theme.setDrawableColor(drawable, getColor(colorKey));
                        }
                    }
            }
            if (drawable != null) {
                drawables.put(entry.getKey(), drawable);
            }
        }
    }

    private void initPaints() {
        final Map<String, Paint> map = Theme.getThemePaintsMap();
        for (Map.Entry<String, Paint> entry : map.entrySet()) {
            final Paint oldPaint = entry.getValue();
            final Paint newPaint;
            if (oldPaint instanceof TextPaint) {
                newPaint = new TextPaint();
                newPaint.setTextSize(oldPaint.getTextSize());
                newPaint.setTypeface(oldPaint.getTypeface());
            } else {
                newPaint = new Paint();
            }
            if ((oldPaint.getFlags() & Paint.ANTI_ALIAS_FLAG) != 0) {
                newPaint.setFlags(Paint.ANTI_ALIAS_FLAG);
            }
            final int colorKey = Theme.getThemePaintColorKey(entry.getKey());
            if (colorKey >= 0 && !Theme.key_paint_chatActionBackgroundDarken.equals(entry.getKey())) {
                newPaint.setColor(getColor(colorKey));
            }
            paints.put(entry.getKey(), newPaint);
        }
    }

    private void initServiceColors() {
        final Paint actionBackground = paints.get(Theme.key_paint_chatActionBackground);
        final Paint actionBackgroundSelected = paints.get(Theme.key_paint_chatActionBackgroundSelected);
        Paint darken = paints.get(Theme.key_paint_chatActionBackgroundDarken);
        if (darken == null) {
            paints.put(Theme.key_paint_chatActionBackgroundDarken, darken = new Paint(Paint.ANTI_ALIAS_FLAG));
            darken.setColor(0);
        }
        final int[] average = AndroidUtilities.calcDrawableColor(wallpaper);
        int serviceColor = colors.get(Theme.key_chat_serviceBackground, 0);
        if (serviceColor == 0) {
            serviceColor = average[0];
        }

        final Drawable background = wallpaper;
        drawServiceGradient = (background instanceof MotionBackgroundDrawable || background instanceof BitmapDrawable) && SharedConfig.getDevicePerformanceClass() != SharedConfig.PERFORMANCE_CLASS_LOW;
        if (drawServiceGradient) {
            try {
                final Bitmap source = background instanceof MotionBackgroundDrawable ? ((MotionBackgroundDrawable) background).getBitmap() : ((BitmapDrawable) background).getBitmap();
                if (source == null) {
                    drawServiceGradient = false;
                } else {
                    int w, h;
                    if (source.getWidth() > source.getHeight()) {
                        w = 40;
                        h = Math.max(1, (int) ((float) w / source.getWidth() * source.getHeight()));
                    } else {
                        h = 40;
                        w = Math.max(1, (int) ((float) h / source.getHeight() * source.getWidth()));
                    }
                    serviceBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    final Canvas c = new Canvas(serviceBitmap);
                    c.drawBitmap(source, new Rect(0, 0, source.getWidth(), source.getHeight()), new Rect(0, 0, w, h), new Paint(Paint.FILTER_BITMAP_FLAG));
                    if (background instanceof BitmapDrawable) {
                        Utilities.blurBitmap(serviceBitmap, 3);
                    }
                    serviceShader = new BitmapShader(serviceBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    if (Build.VERSION.SDK_INT >= 33) {
                        serviceShader.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
                    }
                }
            } catch (Throwable e) {
                FileLog.e(e);
                drawServiceGradient = false;
                serviceBitmap = null;
                serviceShader = null;
            }
        }

        if (actionBackground != null && actionBackgroundSelected != null) {
            if (drawServiceGradient) {
                final ColorMatrix matrix = new ColorMatrix();
                if (background instanceof MotionBackgroundDrawable) {
                    if (((MotionBackgroundDrawable) background).getIntensity() >= 0) {
                        matrix.setSaturation(1.6f);
                        AndroidUtilities.multiplyBrightnessColorMatrix(matrix, dark ? .97f : .92f);
                        AndroidUtilities.adjustBrightnessColorMatrix(matrix, dark ? +.12f : -.06f);
                    } else {
                        matrix.setSaturation(1.1f);
                        AndroidUtilities.multiplyBrightnessColorMatrix(matrix, dark ? .4f : .8f);
                        AndroidUtilities.adjustBrightnessColorMatrix(matrix, dark ? +.08f : -.06f);
                    }
                } else {
                    matrix.setSaturation(1.6f);
                    AndroidUtilities.multiplyBrightnessColorMatrix(matrix, dark ? .9f : .84f);
                    AndroidUtilities.adjustBrightnessColorMatrix(matrix, dark ? +.04f : +.06f);
                }
                actionBackground.setAlpha(0xff);
                actionBackground.setColorFilter(new ColorMatrixColorFilter(matrix));
                actionBackground.setShader(serviceShader);
                actionBackground.setFilterBitmap(true);

                final ColorMatrix selected = new ColorMatrix(matrix);
                AndroidUtilities.adjustSaturationColorMatrix(selected, +.26f);
                AndroidUtilities.multiplyBrightnessColorMatrix(selected, .92f);
                actionBackgroundSelected.setAlpha(0xff);
                actionBackgroundSelected.setColorFilter(new ColorMatrixColorFilter(selected));
                actionBackgroundSelected.setShader(serviceShader);
                actionBackgroundSelected.setFilterBitmap(true);
                darken.setAlpha(0);
            } else {
                actionBackground.setColorFilter(null);
                actionBackground.setShader(null);
                actionBackground.setColor(serviceColor);
                actionBackgroundSelected.setColorFilter(null);
                actionBackgroundSelected.setShader(null);
                actionBackgroundSelected.setColor(serviceColor);
                darken.setAlpha(0x15);
            }
        }

        final int textColor = drawServiceGradient ? 0xffffffff : getColor(Theme.key_chat_serviceText);
        final int linkColor = drawServiceGradient ? 0xffffffff : getColor(Theme.key_chat_serviceLink);
        final int iconColor = drawServiceGradient ? 0xffffffff : getColor(Theme.key_chat_serviceIcon);
        final Paint actionText = paints.get(Theme.key_paint_chatActionText);
        if (actionText instanceof TextPaint) {
            ((TextPaint) actionText).linkColor = linkColor;
            actionText.setColor(textColor);
        }
        final Paint actionText2 = paints.get(Theme.key_paint_chatActionText2);
        if (actionText2 != null) {
            actionText2.setColor(textColor);
        }
        final Paint botButton = paints.get(Theme.key_paint_chatBotButton);
        if (botButton != null) {
            botButton.setColor(linkColor);
        }
        final String[] stickerKeys = {
            Theme.key_drawable_msgStickerCheck, Theme.key_drawable_msgStickerClock, Theme.key_drawable_msgStickerHalfCheck,
            Theme.key_drawable_msgStickerPinned, Theme.key_drawable_msgStickerReplies, Theme.key_drawable_msgStickerViews
        };
        for (String key : stickerKeys) {
            final Drawable d = drawables.get(key);
            if (d != null) {
                Theme.setDrawableColor(d, textColor);
            }
        }
        final String[] iconKeys = {
            Theme.key_drawable_botInline, Theme.key_drawable_botLink, Theme.key_drawable_botLock, Theme.key_drawable_botInvite,
            Theme.key_drawable_commentSticker, Theme.key_drawable_goIcon, Theme.key_drawable_replyIcon, Theme.key_drawable_shareIcon
        };
        for (String key : iconKeys) {
            final Drawable d = drawables.get(key);
            if (d != null) {
                Theme.setDrawableColor(d, iconColor);
            }
        }
    }

    // ---- Theme.ResourcesProvider ----

    @Override
    public int getColor(int key) {
        if (!ownResources) {
            return chatProvider != null ? chatProvider.getColor(key) : Theme.getColor(key);
        }
        int index = colors.indexOfKey(key);
        if (index >= 0) {
            return colors.valueAt(index);
        }
        final int fallbackKey = Theme.getFallbackKey(key);
        if (fallbackKey >= 0) {
            index = colors.indexOfKey(fallbackKey);
            if (index >= 0) {
                return colors.valueAt(index);
            }
        }
        return Theme.getColor(key);
    }

    @Override
    public int getColorOrDefault(int key) {
        if (!ownResources && chatProvider != null) {
            return chatProvider.getColorOrDefault(key);
        }
        return getColor(key);
    }

    @Override
    public int getCurrentColor(int key) {
        if (!ownResources && chatProvider != null) {
            return chatProvider.getCurrentColor(key);
        }
        return getColor(key);
    }

    @Override
    public Drawable getDrawable(String drawableKey) {
        if (!ownResources) {
            return chatProvider != null ? chatProvider.getDrawable(drawableKey) : null;
        }
        return drawables.get(drawableKey);
    }

    @Override
    public Paint getPaint(String paintKey) {
        if (!ownResources) {
            return chatProvider != null ? chatProvider.getPaint(paintKey) : Theme.getThemePaint(paintKey);
        }
        final Paint paint = paints.get(paintKey);
        return paint != null ? paint : Theme.getThemePaint(paintKey);
    }

    @Override
    public boolean hasGradientService() {
        if (!ownResources) {
            return chatProvider != null ? chatProvider.hasGradientService() : Theme.hasGradientService();
        }
        return drawServiceGradient && serviceShader != null;
    }

    @Override
    public void applyServiceShaderMatrix(int w, int h, float translationX, float translationY) {
        if (!ownResources) {
            if (chatProvider != null) {
                chatProvider.applyServiceShaderMatrix(w, h, translationX, translationY);
            } else {
                Theme.applyServiceShaderMatrix(w, h, translationX, translationY);
            }
            return;
        }
        if (serviceShader != null && serviceBitmap != null) {
            Theme.applyServiceShaderMatrix(serviceBitmap, serviceShader, serviceMatrix, w, h, translationX, translationY);
        }
    }

    @Override
    public boolean isDark() {
        if (!ownResources && chatProvider != null) {
            return chatProvider.isDark();
        }
        return dark;
    }

    @Override
    public ColorFilter getAnimatedEmojiColorFilter() {
        if (!ownResources && chatProvider != null) {
            return chatProvider.getAnimatedEmojiColorFilter();
        }
        return Theme.ResourcesProvider.super.getAnimatedEmojiColorFilter();
    }

    @Override
    public boolean isCompactMode() {
        // the screenshot is drawn as the chat is: compact or with bubbles
        return chatProvider != null ? chatProvider.isCompactMode() : SharedConfig.compactMode;
    }

    /**
     * The provider the editor's cells keep for their whole life: it answers with whatever look is chosen now, so a new
     * look needs no new cells.
     */
    public static class Switchable implements Theme.ResourcesProvider {

        private ScreenshotTheme current;

        public Switchable(ScreenshotTheme initial) {
            current = initial;
        }

        public void set(ScreenshotTheme theme) {
            if (theme != null) {
                current = theme;
            }
        }

        public ScreenshotTheme get() {
            return current;
        }

        @Override
        public int getColor(int key) {
            return current.getColor(key);
        }

        @Override
        public int getColorOrDefault(int key) {
            return current.getColorOrDefault(key);
        }

        @Override
        public int getCurrentColor(int key) {
            return current.getCurrentColor(key);
        }

        @Override
        public Drawable getDrawable(String drawableKey) {
            return current.getDrawable(drawableKey);
        }

        @Override
        public Paint getPaint(String paintKey) {
            return current.getPaint(paintKey);
        }

        @Override
        public boolean hasGradientService() {
            return current.hasGradientService();
        }

        @Override
        public void applyServiceShaderMatrix(int w, int h, float translationX, float translationY) {
            current.applyServiceShaderMatrix(w, h, translationX, translationY);
        }

        @Override
        public boolean isDark() {
            return current.isDark();
        }

        @Override
        public ColorFilter getAnimatedEmojiColorFilter() {
            return current.getAnimatedEmojiColorFilter();
        }

        @Override
        public boolean isCompactMode() {
            return current.isCompactMode();
        }
    }
}
