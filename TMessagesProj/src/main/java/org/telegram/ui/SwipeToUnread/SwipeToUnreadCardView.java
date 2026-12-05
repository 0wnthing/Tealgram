/*
 * Swipe to Unread Chats. Concept and original Telegram-iOS implementation by riveaux (https://t.me/riveaux),
 * https://github.com/riveauxmia/telegram-swipe-to-unread-chats. Ported to Telegram for Android; see README.md.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.SwipeToUnread;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.Forum.ForumUtilities;
import org.telegram.ui.Components.LayoutHelper;

/**
 * The card for a chat that has no live preview (yet): its avatar, name and what's new. Stands in while the live preview
 * is being built (so a flip never waits for it), and for good for secret chats (never previewed, as in the chat list)
 * and whole forums (opened as their list of topics).
 */
@SuppressLint("ViewConstructor")
final class SwipeToUnreadCardView extends FrameLayout {

    private final Theme.ResourcesProvider resourcesProvider;
    private final BackupImageView avatar;
    private final AvatarDrawable avatarDrawable = new AvatarDrawable();
    private final ImageView lock;
    private final TextView title;
    private final TextView subtitle;
    private final TextView hint;
    SwipeToUnreadCandidate candidate;

    SwipeToUnreadCardView(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));

        final LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        addView(column, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER, 24, 0, 24, 0));

        final FrameLayout avatarFrame = new FrameLayout(context);
        avatar = new BackupImageView(context);
        avatar.setRoundRadius(AndroidUtilities.dp(44));
        avatarFrame.addView(avatar, LayoutHelper.createFrame(88, 88, Gravity.CENTER));
        lock = new ImageView(context);
        lock.setScaleType(ImageView.ScaleType.CENTER);
        lock.setImageResource(R.drawable.msg_secret);
        lock.setColorFilter(Theme.getColor(Theme.key_chats_secretName, resourcesProvider));
        lock.setVisibility(GONE);
        avatarFrame.addView(lock, LayoutHelper.createFrame(28, 28, Gravity.RIGHT | Gravity.BOTTOM));
        column.addView(avatarFrame, LayoutHelper.createLinear(96, 96, Gravity.CENTER_HORIZONTAL));

        title = new TextView(context);
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
        title.setGravity(Gravity.CENTER);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        column.addView(title, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, Gravity.CENTER_HORIZONTAL, 0, 14, 0, 0));

        subtitle = new TextView(context);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        subtitle.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setMaxLines(3);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        column.addView(subtitle, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, Gravity.CENTER_HORIZONTAL, 0, 6, 0, 0));

        hint = new TextView(context);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        hint.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
        hint.setGravity(Gravity.CENTER);
        hint.setVisibility(GONE);
        column.addView(hint, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, Gravity.CENTER_HORIZONTAL, 0, 18, 0, 0));
    }

    void bind(SwipeToUnreadCandidate candidate) {
        this.candidate = candidate;
        if (candidate.topic != null) {
            ForumUtilities.setTopicIcon(avatar, candidate.topic);
        } else if (candidate.avatarObject() != null) {
            avatarDrawable.setInfo(candidate.user != null ? candidate.user : candidate.chat);
            avatar.setForUserOrChat(candidate.avatarObject(), avatarDrawable);
        }
        title.setText(candidate.title);
        title.setTextColor(Theme.getColor(candidate.isSecret() ? Theme.key_chats_secretName : Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
        subtitle.setText(describeUnread(candidate));
        lock.setVisibility(candidate.isSecret() ? VISIBLE : GONE);
        if (candidate.isSecret()) {
            hint.setText(LocaleController.getString(R.string.SwipeToUnreadSecret));
            hint.setVisibility(VISIBLE);
        } else if (candidate.isForum()) {
            hint.setText(LocaleController.getString(R.string.SwipeToUnreadTopics));
            hint.setVisibility(VISIBLE);
        } else {
            hint.setVisibility(GONE);
        }
        setContentDescription(candidate.title + ", " + describeUnread(candidate));
    }

    /** "3 new messages", or "Marked as unread"; secret chats show no message text, only the count. */
    static CharSequence describeUnread(SwipeToUnreadCandidate candidate) {
        if (candidate.unreadCount > 0) {
            return LocaleController.formatPluralString("SwipeToUnreadMessages", candidate.unreadCount);
        }
        return LocaleController.getString(R.string.SwipeToUnreadMarked);
    }
}
