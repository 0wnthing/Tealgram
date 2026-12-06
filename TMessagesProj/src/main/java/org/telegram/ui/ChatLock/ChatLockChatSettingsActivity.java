package org.telegram.ui.ChatLock;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.os.Bundle;
import android.view.View;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;

/**
 * One chat's lock settings: long-press the chat's picture at the top of the chat. Chat Lock on or off (asks for the
 * PIN), and the chat's own Hide Message Previews and Auto-lock ("Default" follows the Chat Lock page).
 *
 * The screen counts as part of its chat ({@link ChatLockGate#dialogOf}): it is opened from inside the chat, and it is
 * covered and asks like the chat when the chat locks.
 */
public class ChatLockChatSettingsActivity extends UniversalFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_LOCK = 1;
    private static final int ID_HIDE = 2;
    private static final int ID_AUTOLOCK = 3;

    private final long dialogId;

    /** Long press on the chat's picture. False when the chat can't be locked (nothing happens, nothing is consumed). */
    public static boolean openFrom(BaseFragment chat) {
        if (chat == null || chat.getParentActivity() == null) {
            return false;
        }
        long dialogId = ChatLockGate.dialogOf(chat);
        if (!ChatLock.isSupported(dialogId)) {
            return false;
        }
        Runnable present = () -> chat.presentFragment(new ChatLockChatSettingsActivity(chat.getCurrentAccount(), dialogId));
        if (ChatLock.hasPin()) {
            present.run();
        } else {
            ChatLockSheet.create(chat.getParentActivity(), present, null);
        }
        return true;
    }

    public ChatLockChatSettingsActivity(int account, long dialogId) {
        super();
        this.currentAccount = account;
        this.dialogId = dialogId;
        Bundle args = new Bundle();
        args.putLong("dialog_id", dialogId);
        arguments = args;
    }

    public long getDialogId() {
        return dialogId;
    }

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.chatLockChanged);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.chatLockChanged);
        super.onFragmentDestroy();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.chatLockChanged && listView != null) {
            if (!ChatLock.hasPin()) {
                finishFragment();
                return;
            }
            listView.adapter.update(true);
        }
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        super.createView(context);
        listView.setSections();
        listView.setSectionsDrawBackground(true);
        return fragmentView;
    }

    @Override
    protected CharSequence getTitle() {
        String name = ChatLockSheet.dialogName(currentAccount, dialogId);
        return name.isEmpty() ? getString(R.string.ChatLockSettings) : name;
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        ChatLockState s = ChatLock.state();
        long key = ChatLock.accountKey(currentAccount);
        items.add(UItem.asCheck(ID_LOCK, getString(R.string.ChatLock)).setChecked(ChatLock.isLocked(currentAccount, dialogId)));
        items.add(UItem.asShadow(getString(R.string.ChatLockChatInfo)));

        Boolean hide = s.getChatHidePreview(key, dialogId);
        String hideText = hide == null
                ? LocaleController.formatString(R.string.ChatLockDefaultValue, getString(s.isHidePreview() ? R.string.ChatLockOn : R.string.ChatLockOff))
                : getString(hide ? R.string.ChatLockOn : R.string.ChatLockOff);
        items.add(UItem.asButton(ID_HIDE, getString(R.string.ChatLockHidePreviews), hideText));

        int relock = s.getChatRelock(key, dialogId);
        String relockText = relock < 0
                ? LocaleController.formatString(R.string.ChatLockDefaultValue, ChatLockSettingsActivity.relockText(s.getRelock()))
                : ChatLockSettingsActivity.relockText(relock);
        items.add(UItem.asButton(ID_AUTOLOCK, getString(R.string.AutoLock), relockText));
        items.add(UItem.asShadow(null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        switch (item.id) {
            case ID_LOCK: {
                boolean lock = !ChatLock.isLocked(currentAccount, dialogId);
                // Both ways ask for the PIN, as Telegram asks for the passcode before changing it.
                ChatLockSheet.verify(getParentActivity(), () -> ChatLock.setLocked(currentAccount, dialogId, lock), null);
                break;
            }
            case ID_HIDE:
                showHidePicker();
                break;
            case ID_AUTOLOCK:
                ChatLockSettingsActivity.showRelockPicker(this, ChatLock.state().getChatRelock(ChatLock.accountKey(currentAccount), dialogId), true,
                        value -> ChatLock.setChatRelock(currentAccount, dialogId, value));
                break;
        }
    }

    private void showHidePicker() {
        if (getParentActivity() == null) {
            return;
        }
        CharSequence[] labels = {
                LocaleController.formatString(R.string.ChatLockDefaultValue, getString(ChatLock.state().isHidePreview() ? R.string.ChatLockOn : R.string.ChatLockOff)),
                getString(R.string.ChatLockOn),
                getString(R.string.ChatLockOff)
        };
        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
        builder.setTitle(getString(R.string.ChatLockHidePreviews));
        builder.setItems(labels, (dialog, which) -> ChatLock.setChatHidePreview(currentAccount, dialogId, which == 0 ? null : which == 1));
        builder.setNegativeButton(getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }
}
