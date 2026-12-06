/*
 * Swipe to Unread Chats. Concept and original Telegram-iOS implementation by riveaux (https://t.me/riveaux),
 * https://github.com/riveauxmia/telegram-swipe-to-unread-chats. Ported to Telegram for Android; see README.md.
 *
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.SwipeToUnread;

import android.text.TextUtils;

import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import org.telegram.ui.ChatLock.ChatLock;

/**
 * Which chats the row offers: every unread chat of the list the current chat was opened from, of any type.
 * <ul>
 * <li>The list: the folder (chat list filter) the chat was opened from, otherwise the main list or the archive, as the
 * stock pull reads it ({@code ChatPullingDownDrawable.getNextUnreadDialog}). Unlike the stock pull it never jumps to
 * another folder: the row is the folder's own unread chats.</li>
 * <li>In a forum (a topic or the whole forum), the forum's other unread topics come first.</li>
 * <li>Left out: the current chat, folders, the promoted chat, chats with a restriction reason (as the stock pull),
 * communities and channel direct-message admin views (they open as lists of chats, not as a chat), Saved Messages,
 * secret chats that are not set up yet, and topics without their first message (they can't be opened as a topic).</li>
 * </ul>
 * Read from memory on the main thread: the lists are the chat list's own and are already loaded.
 */
public final class SwipeToUnreadSource {

    private SwipeToUnreadSource() {
    }

    public static ArrayList<SwipeToUnreadCandidate> load(int account, long currentDialogId, long currentTopicId, int folderId, int filterId, long preferredDialogId) {
        final ArrayList<SwipeToUnreadCandidate> raw = new ArrayList<>();
        try {
            final MessagesController controller = MessagesController.getInstance(account);
            addTopics(controller, raw, currentDialogId, currentTopicId);
            addDialogs(controller, account, raw, currentDialogId, folderId, filterId);
        } catch (Exception e) {
            FileLog.e(e);
        }

        final int n = raw.size();
        final boolean[] isTopic = new boolean[n];
        final int[] date = new int[n];
        final boolean[] muted = new boolean[n];
        int preferred = -1;
        for (int i = 0; i < n; i++) {
            final SwipeToUnreadCandidate c = raw.get(i);
            isTopic[i] = c.isTopic();
            date[i] = topicDate(c.topic);
            muted[i] = c.muted;
            if (!c.isTopic() && preferredDialogId != 0 && c.dialogId == preferredDialogId) {
                preferred = i;
            }
        }
        final int[] order = SwipeToUnreadOrder.order(isTopic, date, muted, preferred, SwipeToUnreadOrder.LIMIT);
        final ArrayList<SwipeToUnreadCandidate> result = new ArrayList<>(order.length);
        for (int index : order) {
            result.add(raw.get(index));
        }
        return result;
    }

    private static boolean hasSpoiler(TLRPC.Message message) {
        if (message == null || message.entities == null) {
            return false;
        }
        for (int i = 0; i < message.entities.size(); i++) {
            if (message.entities.get(i) instanceof TLRPC.TL_messageEntitySpoiler) {
                return true;
            }
        }
        return false;
    }

    private static int topicDate(TLRPC.TL_forumTopic topic) {
        if (topic == null) {
            return 0;
        }
        return topic.topMessage != null ? topic.topMessage.date : topic.date;
    }

    private static void addTopics(MessagesController controller, ArrayList<SwipeToUnreadCandidate> out, long currentDialogId, long currentTopicId) {
        if (currentDialogId >= 0) {
            return;
        }
        final TLRPC.Chat chat = controller.getChat(-currentDialogId);
        if (chat == null || !chat.forum || ChatObject.isMonoForum(chat)) {
            return;
        }
        final ArrayList<TLRPC.TL_forumTopic> topics = controller.getTopicsController().getTopics(chat.id);
        if (topics == null) {
            return;
        }
        for (int i = 0; i < topics.size(); i++) {
            final TLRPC.TL_forumTopic topic = topics.get(i);
            if (topic == null || topic.id == currentTopicId || topic.hidden || topic.unread_count <= 0 || topic.topicStartMessage == null) {
                continue;
            }
            final boolean muted = controller.isDialogMuted(currentDialogId, topic.id);
            final String text = topic.topMessage != null && !TextUtils.isEmpty(topic.topMessage.message) && !hasSpoiler(topic.topMessage) ? topic.topMessage.message : null;
            out.add(new SwipeToUnreadCandidate(currentDialogId, topic, null, chat, null, topic.unread_count, false, muted, topic.title, topic.title, text));
        }
    }

    private static void addDialogs(MessagesController controller, int account, ArrayList<SwipeToUnreadCandidate> out, long currentDialogId, int folderId, int filterId) {
        final ArrayList<TLRPC.Dialog> dialogs;
        if (filterId != 0) {
            final MessagesController.DialogFilter filter = controller.dialogFiltersById.get(filterId);
            dialogs = filter == null ? null : filter.dialogs;
        } else {
            dialogs = controller.getDialogs(folderId);
        }
        if (dialogs == null) {
            return;
        }
        final long selfId = UserConfig.getInstance(account).getClientUserId();
        for (int i = 0; i < dialogs.size(); i++) {
            final TLRPC.Dialog dialog = dialogs.get(i);
            if (dialog == null || dialog.isFolder || DialogObject.isFolderDialogId(dialog.id) || dialog.id == currentDialogId || dialog.id == selfId) {
                continue;
            }
            if (dialog.unread_count <= 0 && !dialog.unread_mark) {
                continue;
            }
            if (controller.isPromoDialog(dialog.id, false)) {
                continue;
            }
            if (ChatLock.needsUnlock(account, dialog.id)) {
                continue; // Chat Lock: the swipe would preview and open it without the PIN
            }
            final SwipeToUnreadCandidate candidate = candidate(controller, dialog);
            if (candidate != null) {
                out.add(candidate);
            }
        }
    }

    private static SwipeToUnreadCandidate candidate(MessagesController controller, TLRPC.Dialog dialog) {
        final long id = dialog.id;
        TLRPC.User user = null;
        TLRPC.Chat chat = null;
        TLRPC.EncryptedChat encryptedChat = null;
        if (DialogObject.isEncryptedDialog(id)) {
            encryptedChat = controller.getEncryptedChat(DialogObject.getEncryptedChatId(id));
            if (!(encryptedChat instanceof TLRPC.TL_encryptedChat)) {
                return null;
            }
            user = controller.getUser(encryptedChat.user_id);
            if (user == null) {
                return null;
            }
        } else if (DialogObject.isUserDialog(id)) {
            user = controller.getUser(id);
            if (user == null || controller.getRestrictionReason(user.restriction_reason) != null) {
                return null;
            }
        } else {
            chat = controller.getChat(-id);
            if (chat == null || ChatObject.isCommunity(chat) || ChatObject.isMonoForum(chat) || controller.getRestrictionReason(chat.restriction_reason) != null) {
                return null;
            }
        }
        final String title = user != null ? UserObject.getUserName(user) : chat.title;
        final String shortTitle = user != null ? UserObject.getFirstName(user) : chat.title;
        CharSequence snippet = null;
        final ArrayList<MessageObject> messages = encryptedChat != null ? null : controller.dialogMessage.get(id);
        // secret chats: no message text, only the count (as the card says). A text under a spoiler is not shown either:
        // the list draws it as plain text, with nothing to hide it
        if (messages != null && !messages.isEmpty() && messages.get(0) != null && !hasSpoiler(messages.get(0).messageOwner)) {
            snippet = messages.get(0).messageText;
        }
        final boolean muted = controller.isDialogMuted(id, 0);
        return new SwipeToUnreadCandidate(id, null, user, chat, encryptedChat, Math.max(0, dialog.unread_count), dialog.unread_mark, muted, title, shortTitle, snippet);
    }
}
