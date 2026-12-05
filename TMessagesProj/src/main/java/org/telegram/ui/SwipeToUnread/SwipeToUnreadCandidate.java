/*
 * Swipe to Unread Chats. Concept and original Telegram-iOS implementation by riveaux (https://t.me/riveaux),
 * https://github.com/riveauxmia/telegram-swipe-to-unread-chats. Ported to Telegram for Android; see README.md.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.SwipeToUnread;

import androidx.annotation.Nullable;

import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;

/** One chat (or forum topic) of the row: what it shows and what opening it needs. */
public final class SwipeToUnreadCandidate {

    /** The chat's dialog id; for a topic, the forum's. */
    public final long dialogId;
    /** Set for a topic of the forum the current chat belongs to. */
    @Nullable
    public final TLRPC.TL_forumTopic topic;
    /** Private chats, bots and secret chats. */
    @Nullable
    public final TLRPC.User user;
    /** Groups, channels and forums (also the forum of a topic). */
    @Nullable
    public final TLRPC.Chat chat;
    /** Secret chats: never previewed live, as in the chat list. */
    @Nullable
    public final TLRPC.EncryptedChat encryptedChat;
    public final int unreadCount;
    /** Marked as unread by hand, possibly with no unread messages. */
    public final boolean unreadMark;
    public final boolean muted;
    public final String title;
    /** Under the selected avatar: a first name or the title. */
    public final String shortTitle;
    @Nullable
    public final CharSequence snippet;

    SwipeToUnreadCandidate(long dialogId, @Nullable TLRPC.TL_forumTopic topic, @Nullable TLRPC.User user, @Nullable TLRPC.Chat chat,
                           @Nullable TLRPC.EncryptedChat encryptedChat, int unreadCount, boolean unreadMark, boolean muted,
                           String title, String shortTitle, @Nullable CharSequence snippet) {
        this.dialogId = dialogId;
        this.topic = topic;
        this.user = user;
        this.chat = chat;
        this.encryptedChat = encryptedChat;
        this.unreadCount = unreadCount;
        this.unreadMark = unreadMark;
        this.muted = muted;
        this.title = title == null ? "" : title;
        this.shortTitle = shortTitle == null ? this.title : shortTitle;
        this.snippet = snippet;
    }

    public boolean isSecret() {
        return encryptedChat != null;
    }

    public boolean isTopic() {
        return topic != null;
    }

    /** A whole forum (not one of its topics): opened as the chat list would open it. */
    public boolean isForum() {
        return topic == null && chat != null && chat.forum;
    }

    /** Previewed live (a real chat screen in preview mode); otherwise a static card stands in. */
    public boolean hasLivePreview() {
        return !isSecret() && !isForum();
    }

    /** The user or chat whose avatar the row shows (a topic shows its own icon instead). */
    @Nullable
    public TLObject avatarObject() {
        return user != null ? user : chat;
    }

    public long topicId() {
        return topic == null ? 0 : topic.id;
    }

    public boolean same(@Nullable SwipeToUnreadCandidate other) {
        return other != null && other.dialogId == dialogId && other.topicId() == topicId();
    }
}
