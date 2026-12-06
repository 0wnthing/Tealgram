package org.telegram.ui.ChatLock;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.DialogsActivity;

import java.util.ArrayList;
import java.util.List;

/**
 * The Chat Lock page: long-press Passcode Lock in Privacy and Security. The PIN is created before it opens the first
 * time and asked every time after that.
 */
public class ChatLockSettingsActivity extends UniversalFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_CHANGE = 1;
    private static final int ID_FINGERPRINT = 2;
    private static final int ID_AUTOLOCK = 3;
    private static final int ID_HIDE = 4;
    private static final int ID_ADD = 5;
    private static final int ID_TURN_OFF = 6;

    /** Long press on Passcode Lock: the PIN first (created if there is none), then the page. */
    public static void open(BaseFragment from) {
        if (from == null || from.getParentActivity() == null) {
            return;
        }
        Runnable present = () -> from.presentFragment(new ChatLockSettingsActivity());
        if (ChatLock.hasPin()) {
            ChatLockSheet.verify(from.getParentActivity(), present, null);
        } else {
            ChatLockSheet.create(from.getParentActivity(), present, null);
        }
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
        return getString(R.string.ChatLock);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        ChatLockState s = ChatLock.state();
        boolean password = s.getPinType() == ChatLockState.PIN_TYPE_PASSWORD;
        items.add(UItem.asButton(ID_CHANGE, getString(password ? R.string.ChatLockChangePassword : R.string.ChatLockChangePin)));
        if (ChatLockSheet.isFingerprintAvailable()) {
            items.add(UItem.asCheck(ID_FINGERPRINT, getString(R.string.ChatLockFingerprint)).setChecked(s.isFingerprintEnabled()));
        }
        items.add(UItem.asShadow(null));

        items.add(UItem.asButton(ID_AUTOLOCK, getString(R.string.AutoLock), relockText(s.getRelock())));
        items.add(UItem.asShadow(getString(R.string.ChatLockAutoLockInfo)));

        items.add(UItem.asCheck(ID_HIDE, getString(R.string.ChatLockHidePreviews)).setChecked(s.isHidePreview()));
        items.add(UItem.asShadow(getString(R.string.ChatLockHidePreviewsInfo)));

        items.add(UItem.asHeader(getString(R.string.ChatLockLockedChats)));
        items.add(UItem.asButton(ID_ADD, R.drawable.msg_add, getString(R.string.ChatLockAddChats)).accent());
        List<Long> chats = ChatLock.getLockedChats(currentAccount);
        for (long dialogId : chats) {
            items.add(UItem.asFilterChat(true, dialogId));
        }
        items.add(UItem.asShadow(chats.isEmpty() ? getString(R.string.ChatLockNoChats) : null));

        items.add(UItem.asButton(ID_TURN_OFF, getString(R.string.ChatLockTurnOff)).red());
        items.add(UItem.asShadow(null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.viewType == UniversalAdapter.VIEW_TYPE_FILTER_CHAT) {
            confirmRemove(item.dialogId);
            return;
        }
        switch (item.id) {
            case ID_CHANGE: {
                Runnable change = () -> ChatLockSheet.create(getParentActivity(), () -> {
                    if (getParentActivity() != null) {
                        BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, getString(R.string.ChatLockPinSet)).show();
                    }
                }, null);
                // After "Forgot PIN?" the new PIN is asked once, not twice.
                ChatLockSheet.verify(getParentActivity(), change, null, change);
                break;
            }
            case ID_FINGERPRINT:
                ChatLock.setFingerprintEnabled(!ChatLock.state().isFingerprintEnabled());
                break;
            case ID_AUTOLOCK:
                showRelockPicker(this, ChatLock.state().getRelock(), false, ChatLock::setRelock);
                break;
            case ID_HIDE:
                ChatLock.setHidePreview(!ChatLock.state().isHidePreview());
                break;
            case ID_ADD:
                pickChat();
                break;
            case ID_TURN_OFF:
                confirmTurnOff();
                break;
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    private void pickChat() {
        Bundle args = new Bundle();
        args.putBoolean("onlySelect", true);
        args.putBoolean("checkCanWrite", false);
        args.putBoolean("allowGlobalSearch", false);
        args.putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_DEFAULT);
        DialogsActivity picker = new DialogsActivity(args);
        picker.setDelegate((fragment, dids, message, param, notify, scheduleDate, scheduleRepeatPeriod, topicsFragment) -> {
            for (MessagesStorage.TopicKey key : dids) {
                if (ChatLock.isSupported(key.dialogId)) {
                    ChatLock.setLocked(currentAccount, key.dialogId, true);
                }
            }
            fragment.finishFragment();
            return true;
        });
        presentFragment(picker);
    }

    private void confirmRemove(long dialogId) {
        String name = ChatLockSheet.dialogName(currentAccount, dialogId);
        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
        builder.setTitle(getString(R.string.ChatLockRemoveTitle));
        builder.setMessage(LocaleController.formatString(R.string.ChatLockRemoveText, name));
        builder.setPositiveButton(getString(R.string.ChatLockRemove), (dialog, which) -> ChatLock.setLocked(currentAccount, dialogId, false));
        builder.setNegativeButton(getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    private void confirmTurnOff() {
        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
        builder.setTitle(getString(R.string.ChatLockTurnOffTitle));
        builder.setMessage(getString(R.string.ChatLockTurnOffText));
        builder.setPositiveButton(getString(R.string.ChatLockTurnOffConfirm), (dialog, which) -> {
            Runnable off = () -> {
                ChatLock.turnOff();
                finishFragment();
            };
            // After "Forgot PIN?" there is no point in a new PIN first.
            ChatLockSheet.verify(getParentActivity(), off, null, off);
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.makeRed(DialogInterface.BUTTON_POSITIVE);
        showDialog(builder.create());
    }

    // ------------------------------------------------------------------ shared with a chat's own page

    public interface IntCallback {
        void run(int value);
    }

    public static String relockText(int seconds) {
        if (seconds <= 0) {
            return getString(R.string.ChatLockImmediately);
        }
        if (seconds < 60 * 60) {
            return LocaleController.formatPluralString("Minutes", seconds / 60);
        }
        return LocaleController.formatPluralString("Hours", seconds / (60 * 60));
    }

    /** The five Auto-lock choices; with {@code withDefault} a first "Default" choice (-1) that follows this page. */
    public static void showRelockPicker(BaseFragment fragment, int current, boolean withDefault, IntCallback onChosen) {
        if (fragment.getParentActivity() == null) {
            return;
        }
        int[] values = ChatLockState.RELOCK_CHOICES;
        int offset = withDefault ? 1 : 0;
        CharSequence[] labels = new CharSequence[values.length + offset];
        if (withDefault) {
            labels[0] = getString(R.string.ChatLockDefault);
        }
        for (int i = 0; i < values.length; i++) {
            labels[i + offset] = relockText(values[i]);
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(fragment.getParentActivity(), fragment.getResourceProvider());
        builder.setTitle(getString(R.string.AutoLock));
        builder.setItems(labels, (dialog, which) -> {
            int value = withDefault && which == 0 ? -1 : values[which - offset];
            onChosen.run(value);
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        fragment.showDialog(builder.create());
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
