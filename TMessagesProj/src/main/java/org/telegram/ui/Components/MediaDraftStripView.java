package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;

import java.util.ArrayList;

/**
 * Media drafts: the photos and videos kept with a chat, over its input field. A tap on one opens them in the
 * attach menu again (to change them, add more or send); its cross takes it out of the draft.
 */
@SuppressLint("ViewConstructor")
public class MediaDraftStripView extends FrameLayout {

    public static final int HEIGHT_DP = 80;
    private static final int TILE_DP = 64;

    public interface Delegate {
        void onOpen(int index);
        void onRemove(int index);
    }

    private final HorizontalScrollView scrollView;
    private final LinearLayout row;
    private Delegate delegate;

    public MediaDraftStripView(Context context) {
        super(context);
        scrollView = new HorizontalScrollView(context);
        scrollView.setHorizontalScrollBarEnabled(false);
        scrollView.setClipToPadding(false);
        scrollView.setPadding(dp(8), 0, dp(8), 0);
        row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        scrollView.addView(row, new HorizontalScrollView.LayoutParams(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT));
        addView(scrollView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.TOP, 0, 8, 0, 8));
    }

    public void setDelegate(Delegate delegate) {
        this.delegate = delegate;
    }

    public void setEntries(ArrayList<MediaController.PhotoEntry> entries) {
        row.removeAllViews();
        if (entries == null) {
            return;
        }
        for (int i = 0; i < entries.size(); i++) {
            row.addView(createTile(entries.get(i), i), LayoutHelper.createLinear(TILE_DP, TILE_DP, 0, 0, i == entries.size() - 1 ? 0 : 6, 0));
        }
    }

    private View createTile(MediaController.PhotoEntry entry, int index) {
        final Context context = getContext();
        final FrameLayout tile = new FrameLayout(context);

        final BackupImageView image = new BackupImageView(context);
        image.setRoundRadius(dp(10));
        if (entry.coverPath != null) {
            image.setImage(entry.coverPath, null, Theme.chat_attachEmptyDrawable);
        } else if (entry.thumbPath != null) {
            image.setImage(entry.thumbPath, null, Theme.chat_attachEmptyDrawable);
        } else if (entry.path != null) {
            if (entry.isVideo && !entry.isLivePhoto()) {
                image.setOrientation(0, true);
                image.setImage("vthumb://" + entry.imageId + ":" + entry.path, null, Theme.chat_attachEmptyDrawable);
            } else {
                image.setOrientation(entry.orientation, entry.invert, true);
                image.setImage("thumb://" + entry.imageId + ":" + entry.path, null, Theme.chat_attachEmptyDrawable);
            }
        } else {
            image.setImageDrawable(Theme.chat_attachEmptyDrawable);
        }
        tile.addView(image, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        if (entry.isVideo && !entry.isLivePhoto()) {
            final LinearLayout info = new LinearLayout(context);
            info.setOrientation(LinearLayout.HORIZONTAL);
            info.setGravity(Gravity.CENTER_VERTICAL);
            info.setPadding(dp(4), 0, dp(5), 0);
            final GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(4));
            bg.setColor(0x7f000000);
            info.setBackground(bg);
            final ImageView play = new ImageView(context);
            play.setImageResource(R.drawable.play_mini_video);
            info.addView(play, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
            final TextView duration = new TextView(context);
            duration.setTextColor(0xffffffff);
            duration.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
            duration.setTypeface(AndroidUtilities.bold());
            duration.setText(AndroidUtilities.formatShortDuration(entry.duration));
            info.addView(duration, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 3, 0, 0, 0));
            tile.addView(info, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 17, Gravity.LEFT | Gravity.BOTTOM, 4, 0, 0, 4));
        }

        final RemoveButton remove = new RemoveButton(context);
        remove.setContentDescription(LocaleController.getString(R.string.Delete));
        remove.setOnClickListener(v -> {
            if (delegate != null) {
                delegate.onRemove(index);
            }
        });
        tile.addView(remove, LayoutHelper.createFrame(28, 28, Gravity.RIGHT | Gravity.TOP));

        tile.setContentDescription(LocaleController.getString(entry.isVideo ? R.string.AttachVideo : R.string.AttachPhoto));
        tile.setOnClickListener(v -> {
            if (delegate != null) {
                delegate.onOpen(index);
            }
        });
        return tile;
    }

    /** A small cross in a dark circle, in the tile's corner; its touch area is larger than the circle. */
    private static class RemoveButton extends View {
        private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint crossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        RemoveButton(Context context) {
            super(context);
            circlePaint.setColor(0x99000000);
            crossPaint.setColor(0xffffffff);
            crossPaint.setStyle(Paint.Style.STROKE);
            crossPaint.setStrokeCap(Paint.Cap.ROUND);
            crossPaint.setStrokeWidth(dp(1.5f));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final float cx = getWidth() - dp(11);
            final float cy = dp(11);
            canvas.drawCircle(cx, cy, dp(8), circlePaint);
            final float h = dp(3);
            canvas.drawLine(cx - h, cy - h, cx + h, cy + h, crossPaint);
            canvas.drawLine(cx + h, cy - h, cx - h, cy + h, crossPaint);
        }
    }
}
