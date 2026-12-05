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

import android.content.Context;
import androidx.collection.LongSparseArray;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.ShareAlert;

import java.io.File;
import java.util.ArrayList;

/**
 * The share sheet for the screenshot's images: pick chats (and topics), add a comment, send. The images go as one
 * album to each chat (one photo for one image), the comment as its caption; paid messages are confirmed first, as for
 * any share.
 */
public class ScreenshotShareAlert extends ShareAlert {

    private final ArrayList<File> files;
    private final Utilities.Callback<ArrayList<Long>> onSent;

    public ScreenshotShareAlert(Context context, ArrayList<File> files, Theme.ResourcesProvider resourcesProvider, Utilities.Callback<ArrayList<Long>> onSent) {
        super(context, null, null, false, null, false, resourcesProvider);
        this.files = files;
        this.onSent = onSent;
    }

    @Override
    protected int getSendingMessagesCount() {
        // the comment is the album's caption, not a message of its own (the price counts it as one)
        final int count = files == null ? 1 : files.size();
        return getCommentText() != null ? Math.max(0, count - 1) : count;
    }

    @Override
    protected void sendInternal(boolean withSound) {
        if (selectedDialogs.size() == 0 || files == null || files.isEmpty()) {
            return;
        }
        for (int a = 0; a < selectedDialogs.size(); a++) {
            if (AlertsCreator.checkSlowMode(getContext(), currentAccount, selectedDialogs.keyAt(a), false)) {
                return;
            }
        }
        final CharSequence comment = getCommentText();
        final MessagesController controller = MessagesController.getInstance(currentAccount);
        int paidMessages = 0;
        final ArrayList<Long> paidDialogIds = new ArrayList<>();
        for (int a = 0; a < selectedDialogs.size(); a++) {
            final long did = selectedDialogs.keyAt(a);
            long price = controller.getSendPaidMessagesStars(did);
            if (price <= 0) {
                price = DialogObject.getMessagesStarsPrice(controller.isUserContactBlocked(did));
            }
            if (price > 0) {
                paidMessages += files.size();
                if (!paidDialogIds.contains(did)) {
                    paidDialogIds.add(did);
                }
            }
        }
        final LongSparseArray<TLRPC.Dialog> dialogs = selectedDialogs.clone();
        AlertsCreator.ensurePaidMessagesMultiConfirmation(currentAccount, paidDialogIds, paidMessages, prices -> {
            final ArrayList<Long> sentTo = new ArrayList<>();
            for (int a = 0; a < dialogs.size(); a++) {
                final long did = dialogs.keyAt(a);
                final boolean isMonoForum = controller.isMonoForum(did);
                final Long price = prices == null ? (Long) 0L : prices.get(did);
                final TLRPC.TL_forumTopic topic = selectedDialogTopics.get(dialogs.valueAt(a));
                final long monoForumPeerId = topic != null && isMonoForum ? DialogObject.getPeerDialogId(topic.from_id) : 0;
                MessageObject replyTopMsg = null;
                if (topic != null && !isMonoForum && topic.topicStartMessage != null) {
                    replyTopMsg = new MessageObject(currentAccount, topic.topicStartMessage, false, false);
                    replyTopMsg.isTopicMainMessage = true;
                }
                final ArrayList<SendMessagesHelper.SendingMediaInfo> photos = new ArrayList<>();
                for (int i = 0; i < files.size(); i++) {
                    final SendMessagesHelper.SendingMediaInfo info = new SendMessagesHelper.SendingMediaInfo();
                    info.path = files.get(i).getAbsolutePath();
                    info.highQuality = true;
                    if (i == 0 && comment != null) {
                        final CharSequence[] text = new CharSequence[]{comment};
                        info.entities = MediaDataController.getInstance(currentAccount).getEntities(text, true);
                        info.caption = text[0] == null ? null : text[0].toString();
                    }
                    photos.add(info);
                }
                SendMessagesHelper.prepareSendingMedia(AccountInstance.getInstance(currentAccount), photos, did, replyTopMsg, replyTopMsg, null, null,
                    false, photos.size() > 1, null, withSound, 0, 0, 0, false, null, null, 0, false,
                    price == null ? 0 : price, monoForumPeerId, null);
                sentTo.add(did);
            }
            if (onSent != null) {
                onSent.run(sentTo);
            }
            dismiss();
        });
    }
}
