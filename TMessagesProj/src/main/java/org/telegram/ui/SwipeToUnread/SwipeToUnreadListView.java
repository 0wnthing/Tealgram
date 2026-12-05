/*
 * Swipe to Unread Chats. Concept and original Telegram-iOS implementation by riveaux (https://t.me/riveaux),
 * https://github.com/riveauxmia/telegram-swipe-to-unread-chats. Ported to Telegram for Android; see README.md.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.SwipeToUnread;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.Forum.ForumUtilities;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;

/**
 * The card's content when the first item of the row ("All unread") is selected: every chat of the row as a list, as in
 * the chat list. Tapping a row opens that chat.
 */
@SuppressLint("ViewConstructor")
final class SwipeToUnreadListView extends FrameLayout {

    private final Theme.ResourcesProvider resourcesProvider;
    private final ArrayList<SwipeToUnreadCandidate> candidates;
    final RecyclerListView listView;

    SwipeToUnreadListView(Context context, ArrayList<SwipeToUnreadCandidate> candidates, Theme.ResourcesProvider resourcesProvider, Utilities.Callback<SwipeToUnreadCandidate> onOpen) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        this.candidates = candidates;
        setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));

        final TextView header = new TextView(context);
        header.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        header.setTypeface(AndroidUtilities.bold());
        header.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
        header.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        header.setText(LocaleController.getString(R.string.SwipeToUnreadAll));
        addView(header, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 52, Gravity.TOP, 18, 0, 18, 0));

        final TextView count = new TextView(context);
        count.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        count.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
        count.setGravity((LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL);
        count.setText(LocaleController.formatPluralString("SwipeToUnreadChats", candidates.size()));
        addView(count, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 52, Gravity.TOP, 18, 0, 18, 0));

        listView = new RecyclerListView(context, resourcesProvider);
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        listView.setVerticalScrollBarEnabled(false);
        listView.setAdapter(new RecyclerListView.SelectionAdapter() {
            @Override
            public boolean isEnabled(RecyclerView.ViewHolder holder) {
                return true;
            }

            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
                final RowView row = new RowView(parent.getContext());
                row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(72)));
                return new RecyclerListView.Holder(row);
            }

            @Override
            public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
                ((RowView) holder.itemView).bind(SwipeToUnreadListView.this.candidates.get(position));
            }

            @Override
            public int getItemCount() {
                return SwipeToUnreadListView.this.candidates.size();
            }
        });
        listView.setOnItemClickListener((view, position) -> {
            if (position >= 0 && position < this.candidates.size()) {
                onOpen.run(this.candidates.get(position));
            }
        });
        addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.TOP, 0, 52, 0, 0));
    }

    /** A chat list row: avatar 52, name, the last message, the unread badge (grey when muted). */
    private final class RowView extends FrameLayout {

        private final BackupImageView avatar;
        private final AvatarDrawable avatarDrawable = new AvatarDrawable();
        private final TextView name;
        private final TextView snippet;
        private final TextPaint badgeText = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF badgeRect = new RectF();
        private String badge;
        private boolean muted;

        RowView(Context context) {
            super(context);
            setWillNotDraw(false);
            setBackground(Theme.getSelectorDrawable(false, resourcesProvider));
            final boolean rtl = LocaleController.isRTL;
            avatar = new BackupImageView(context);
            avatar.setRoundRadius(AndroidUtilities.dp(26));
            addView(avatar, LayoutHelper.createFrame(52, 52, (rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL, 12, 0, 12, 0));

            name = new TextView(context);
            name.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            name.setTypeface(AndroidUtilities.bold());
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            addView(name, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, rtl ? 60 : 76, 13, rtl ? 76 : 60, 0));

            snippet = new TextView(context);
            snippet.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            snippet.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
            snippet.setSingleLine(true);
            snippet.setEllipsize(TextUtils.TruncateAt.END);
            snippet.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
            addView(snippet, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, rtl ? 60 : 76, 38, rtl ? 76 : 60, 0));

            badgeText.setTextSize(AndroidUtilities.dp(13));
            badgeText.setTypeface(AndroidUtilities.bold());
        }

        void bind(SwipeToUnreadCandidate candidate) {
            if (candidate.topic != null) {
                ForumUtilities.setTopicIcon(avatar, candidate.topic);
            } else if (candidate.avatarObject() != null) {
                avatarDrawable.setInfo(candidate.avatarObject());
                avatar.setForUserOrChat(candidate.avatarObject(), avatarDrawable);
            }
            name.setText(candidate.title);
            name.setTextColor(Theme.getColor(candidate.isSecret() ? Theme.key_chats_secretName : Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            CharSequence text = candidate.snippet;
            if (TextUtils.isEmpty(text)) {
                text = SwipeToUnreadCardView.describeUnread(candidate);
            } else {
                text = Emoji.replaceEmoji(AndroidUtilities.replaceNewLines(text), snippet.getPaint().getFontMetricsInt(), false);
            }
            snippet.setText(text);
            muted = candidate.muted;
            badge = candidate.unreadCount > 0 ? String.valueOf(candidate.unreadCount) : "";
            setContentDescription(candidate.title + ", " + SwipeToUnreadCardView.describeUnread(candidate));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (badge == null) {
                return;
            }
            badgePaint.setColor(Theme.getColor(muted ? Theme.key_chats_unreadCounterMuted : Theme.key_chats_unreadCounter, resourcesProvider));
            badgeText.setColor(Theme.getColor(Theme.key_chats_unreadCounterText, resourcesProvider));
            final float h = AndroidUtilities.dp(22);
            final float textWidth = badge.isEmpty() ? 0 : badgeText.measureText(badge);
            final float w = badge.isEmpty() ? AndroidUtilities.dp(12) : Math.max(h, textWidth + AndroidUtilities.dp(14));
            final float hh = badge.isEmpty() ? AndroidUtilities.dp(12) : h;
            final float cy = getHeight() / 2f;
            final float margin = AndroidUtilities.dp(16);
            final float left = LocaleController.isRTL ? margin : getWidth() - margin - w;
            badgeRect.set(left, cy - hh / 2f, left + w, cy + hh / 2f);
            canvas.drawRoundRect(badgeRect, hh / 2f, hh / 2f, badgePaint);
            if (!badge.isEmpty()) {
                canvas.drawText(badge, badgeRect.centerX() - textWidth / 2f, cy - (badgeText.descent() + badgeText.ascent()) / 2f, badgeText);
            }
        }
    }
}
