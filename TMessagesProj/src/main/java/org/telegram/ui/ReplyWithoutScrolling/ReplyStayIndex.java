/*
 * Reply Without Scrolling, after riveaux's concept (https://github.com/riveauxmia/telegram-reply-without-scrolling).
 * This file is part of Telegram for Android and is distributed under the GNU GPL v2 (see LICENSE at the root).
 */
package org.telegram.ui.ReplyWithoutScrolling;

import android.util.SparseArray;

import android.util.LongSparseArray;

import org.telegram.messenger.ChatObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;

import java.util.ArrayList;

/**
 * A local, in-memory index "my replies to message X" for one account. Only the author sees it: the original message gets
 * a "Your reply" plate under its bubble, nothing is sent to the server and the message does not change for anyone else.
 * Plates are lost when the app restarts, as in the concept.
 * <p>
 * The index follows what happens to the originals and the replies, from the account's notifications: the local id of a
 * reply becomes its cloud id on delivery ({@code messageReceivedByServer}), a reply that fails shows "Not sent"
 * ({@code messageSendError}), an edited reply updates the preview ({@code replaceMessagesObjects}), a deleted reply
 * leaves the plate and the plate goes away with the last one, and a deleted original drops its entry
 * ({@code messagesDeleted}). Everything runs on the UI thread.
 */
public final class ReplyStayIndex implements NotificationCenter.NotificationCenterDelegate {

    /** Told when a plate appears, changes or goes away, so the chat redraws the original. */
    public interface Listener {
        void onReplyStayPlateChanged(long dialogId, int sourceId);
    }

    public static final class Reply {
        public MessageObject message;
        /** The reply's id: local while it is sent, then the cloud one. */
        public int id;
        public final long groupId;

        /** The id to go to: the delivered message's id once the message itself has it. */
        public int currentId() {
            final int messageId = message.getId();
            return id < 0 && messageId > 0 ? messageId : id;
        }

        Reply(MessageObject message) {
            this.message = message;
            this.id = message.getId();
            this.groupId = message.getGroupId();
        }
    }

    public static final class Plate {
        public final long dialogId;
        public final int sourceId;
        /** In the order they were sent, oldest first. */
        public final ArrayList<Reply> replies = new ArrayList<>();
        /** Changes with every change of the plate: a message cell lays itself out again when it differs. */
        public int version;

        Plate(long dialogId, int sourceId) {
            this.dialogId = dialogId;
            this.sourceId = sourceId;
        }

        /** An album sent as a reply counts as one reply. */
        public int count() {
            final long[] groups = new long[replies.size()];
            for (int i = 0; i < groups.length; i++) {
                groups[i] = replies.get(i).groupId;
            }
            return ReplyStayMath.countReplies(groups, groups.length);
        }

        /** The reply the plate shows: the last one that failed, otherwise the latest one. */
        public Reply shown() {
            for (int i = replies.size() - 1; i >= 0; i--) {
                if (replies.get(i).message.isSendError()) {
                    return replies.get(i);
                }
            }
            return replies.isEmpty() ? null : replies.get(replies.size() - 1);
        }

        public boolean hasFailed() {
            final Reply shown = shown();
            return shown != null && shown.message.isSendError();
        }

        /** The reply a tap on the plate goes to: the first one. */
        public Reply first() {
            return replies.isEmpty() ? null : replies.get(0);
        }
    }

    private static final ReplyStayIndex[] instances = new ReplyStayIndex[UserConfig.MAX_ACCOUNT_COUNT];
    private static int versions;

    public static ReplyStayIndex getInstance(int account) {
        ReplyStayIndex index = instances[account];
        if (index == null) {
            instances[account] = index = new ReplyStayIndex(account);
        }
        return index;
    }

    private final int account;
    private final LongSparseArray<SparseArray<Plate>> plates = new LongSparseArray<>();
    private final ArrayList<Listener> listeners = new ArrayList<>();
    private boolean observing;

    private ReplyStayIndex(int account) {
        this.account = account;
    }

    public Plate get(long dialogId, int sourceId) {
        final SparseArray<Plate> dialog = plates.get(dialogId);
        final Plate plate = dialog == null ? null : dialog.get(sourceId);
        return plate == null || plate.replies.isEmpty() ? null : plate;
    }

    /** 0 when the message has no plate. */
    public int version(long dialogId, int sourceId) {
        final Plate plate = get(dialogId, sourceId);
        return plate == null ? 0 : plate.version;
    }

    public boolean isEmpty() {
        return plates.size() == 0;
    }

    public void addListener(Listener listener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    /** {@code reply} answers message {@code sourceId} of {@code dialogId}, which is far from the end of the chat. */
    public void register(long dialogId, int sourceId, MessageObject reply) {
        if (reply == null || sourceId == 0) {
            return;
        }
        SparseArray<Plate> dialog = plates.get(dialogId);
        if (dialog == null) {
            plates.put(dialogId, dialog = new SparseArray<>());
        }
        Plate plate = dialog.get(sourceId);
        if (plate == null) {
            dialog.put(sourceId, plate = new Plate(dialogId, sourceId));
        }
        for (int i = 0; i < plate.replies.size(); i++) {
            if (plate.replies.get(i).id == reply.getId()) {
                plate.replies.get(i).message = reply;
                changed(plate);
                return;
            }
        }
        plate.replies.add(new Reply(reply));
        setObserving(true);
        changed(plate);
    }

    /** The plate's state may have changed outside the notifications (a retry of a failed reply): redraw it. */
    public void touch(long dialogId, int sourceId) {
        final Plate plate = get(dialogId, sourceId);
        if (plate != null) {
            changed(plate);
        }
    }

    private void changed(Plate plate) {
        plate.version = ++versions;
        if (plate.version == 0) {
            plate.version = versions = 1;
        }
        notifyListeners(plate.dialogId, plate.sourceId);
    }

    private void notifyListeners(long dialogId, int sourceId) {
        for (int i = listeners.size() - 1; i >= 0; i--) {
            if (i < listeners.size()) {
                listeners.get(i).onReplyStayPlateChanged(dialogId, sourceId);
            }
        }
    }

    private void removePlate(SparseArray<Plate> dialog, long dialogId, int sourceId) {
        dialog.remove(sourceId);
        if (dialog.size() == 0) {
            plates.remove(dialogId);
        }
        if (isEmpty()) {
            setObserving(false);
        }
        notifyListeners(dialogId, sourceId);
    }

    private void setObserving(boolean observe) {
        if (observing == observe) {
            return;
        }
        observing = observe;
        final NotificationCenter center = NotificationCenter.getInstance(account);
        if (observe) {
            center.addObserver(this, NotificationCenter.messageReceivedByServer);
            center.addObserver(this, NotificationCenter.messageSendError);
            center.addObserver(this, NotificationCenter.messagesDeleted);
            center.addObserver(this, NotificationCenter.replaceMessagesObjects);
        } else {
            center.removeObserver(this, NotificationCenter.messageReceivedByServer);
            center.removeObserver(this, NotificationCenter.messageSendError);
            center.removeObserver(this, NotificationCenter.messagesDeleted);
            center.removeObserver(this, NotificationCenter.replaceMessagesObjects);
        }
    }

    @SuppressWarnings("unchecked")
    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.messageReceivedByServer) {
            if (args.length > 6 && args[6] instanceof Boolean && (Boolean) args[6]) {
                return; // a scheduled message
            }
            final int oldId = (Integer) args[0];
            final int newId = (Integer) args[1];
            // local ids are unique within the account, so every chat's plates are looked through
            for (int d = 0; d < plates.size(); d++) {
                final SparseArray<Plate> dialog = plates.valueAt(d);
                for (int i = 0; i < dialog.size(); i++) {
                    final Plate plate = dialog.valueAt(i);
                    for (int j = 0; j < plate.replies.size(); j++) {
                        final Reply reply = plate.replies.get(j);
                        if (reply.id == oldId) {
                            reply.id = newId;
                            changed(plate);
                            return;
                        }
                    }
                }
            }
        } else if (id == NotificationCenter.messageSendError) {
            final int messageId = (Integer) args[0];
            for (int d = 0; d < plates.size(); d++) {
                final SparseArray<Plate> dialog = plates.valueAt(d);
                for (int i = 0; i < dialog.size(); i++) {
                    final Plate plate = dialog.valueAt(i);
                    for (int j = 0; j < plate.replies.size(); j++) {
                        if (plate.replies.get(j).id == messageId) {
                            changed(plate);
                            return;
                        }
                    }
                }
            }
        } else if (id == NotificationCenter.replaceMessagesObjects) {
            final long dialogId = (Long) args[0];
            final ArrayList<MessageObject> objects = (ArrayList<MessageObject>) args[1];
            final SparseArray<Plate> dialog = plates.get(dialogId);
            if (dialog == null || objects == null) {
                return;
            }
            for (int i = 0; i < dialog.size(); i++) {
                final Plate plate = dialog.valueAt(i);
                boolean replaced = false;
                for (int j = 0; j < plate.replies.size(); j++) {
                    final Reply reply = plate.replies.get(j);
                    for (int k = 0; k < objects.size(); k++) {
                        final MessageObject object = objects.get(k);
                        if (object != null && object.getId() == reply.id) {
                            reply.message = object;
                            replaced = true;
                        }
                    }
                }
                if (replaced) {
                    changed(plate);
                }
            }
        } else if (id == NotificationCenter.messagesDeleted) {
            if (args.length > 2 && args[2] instanceof Boolean && (Boolean) args[2]) {
                return; // scheduled messages
            }
            final ArrayList<Integer> ids = (ArrayList<Integer>) args[0];
            final long channelId = (Long) args[1];
            if (ids == null || ids.isEmpty()) {
                return;
            }
            for (int d = plates.size() - 1; d >= 0; d--) {
                final long dialogId = plates.keyAt(d);
                if (!deletionApplies(dialogId, channelId)) {
                    continue;
                }
                final SparseArray<Plate> dialog = plates.valueAt(d);
                for (int i = dialog.size() - 1; i >= 0; i--) {
                    final Plate plate = dialog.valueAt(i);
                    if (ids.contains(plate.sourceId)) {
                        removePlate(dialog, dialogId, plate.sourceId);
                        continue;
                    }
                    boolean removed = false;
                    for (int j = plate.replies.size() - 1; j >= 0; j--) {
                        if (ids.contains(plate.replies.get(j).id)) {
                            plate.replies.remove(j);
                            removed = true;
                        }
                    }
                    if (plate.replies.isEmpty()) {
                        removePlate(dialog, dialogId, plate.sourceId);
                    } else if (removed) {
                        changed(plate);
                    }
                }
            }
        }
    }

    /** Deletions name a channel, or none for the ids shared by private chats and basic groups. */
    private boolean deletionApplies(long dialogId, long channelId) {
        if (channelId != 0) {
            return dialogId == -channelId;
        }
        return dialogId >= 0 || !ChatObject.isChannel(-dialogId, account);
    }
}
