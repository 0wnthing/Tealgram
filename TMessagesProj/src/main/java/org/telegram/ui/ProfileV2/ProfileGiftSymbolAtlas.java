package org.telegram.ui.ProfileV2;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.util.LongSparseArray;
import android.view.View;

import org.telegram.messenger.ImageReceiver;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.AnimatedEmojiDrawable;

/**
 * The gift's symbol for its drop's stars: the pattern's first frame, as an alpha atlas of 64, 32 and 16 px levels in a
 * row, 2 px apart (118 × 64), what the shaders' {@code stars} sample (Telegram-iOS {@code ProfileGiftSymbolAtlas}). Made
 * once per pattern and kept.
 */
final class ProfileGiftSymbolAtlas {

    static final int WIDTH = 118;
    static final int HEIGHT = 64;

    private static final LongSparseArray<Bitmap> atlases = new LongSparseArray<>();

    private final long documentId;
    private AnimatedEmojiDrawable drawable;
    private View host;
    private Bitmap atlas;

    ProfileGiftSymbolAtlas(int account, TLRPC.Document pattern) {
        documentId = pattern.id;
        atlas = atlases.get(documentId);
        if (atlas == null) {
            drawable = AnimatedEmojiDrawable.make(account, AnimatedEmojiDrawable.CACHE_TYPE_ALERT_PREVIEW_STATIC, pattern);
        }
    }

    void attach(View view) {
        if (drawable != null && host != view) {
            detach();
            host = view;
            drawable.addView(view);
        }
    }

    void detach() {
        if (drawable != null && host != null) {
            drawable.removeView(host);
        }
        host = null;
    }

    /** The atlas once the pattern's frame is loaded; null until then. */
    Bitmap get() {
        if (atlas != null) {
            return atlas;
        }
        if (drawable == null) {
            return null;
        }
        final ImageReceiver receiver = drawable.getImageReceiver();
        if (receiver == null || !receiver.hasImageLoaded()) {
            return null;
        }
        final Bitmap bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(bitmap);
        // White silhouettes: only the alpha is read.
        final ColorMatrix white = new ColorMatrix(new float[] {
            0, 0, 0, 0, 255,
            0, 0, 0, 0, 255,
            0, 0, 0, 0, 255,
            0, 0, 0, 1, 0
        });
        drawable.setColorFilter(new ColorMatrixColorFilter(white));
        final int[][] levels = {{0, 64}, {66, 32}, {100, 16}};
        for (int[] level : levels) {
            drawable.setBounds(level[0], 0, level[0] + level[1], level[1]);
            drawable.setAlpha(255);
            drawable.draw(canvas);
        }
        drawable.setColorFilter(null);
        atlas = bitmap;
        atlases.put(documentId, bitmap);
        detach();
        drawable = null;
        return atlas;
    }
}
