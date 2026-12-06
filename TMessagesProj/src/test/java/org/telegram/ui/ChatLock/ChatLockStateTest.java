package org.telegram.ui.ChatLock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Chat Lock's state: the PIN, locked chats, a chat's own settings, and when a chat is open. */
public class ChatLockStateTest {

    private static final long ACC = 1001;
    private static final long OTHER_ACC = 2002;
    private static final long CHAT = 777;
    private static final long GROUP = -555;

    private final Map<String, String> prefs = new HashMap<>();
    private long now = 1_000_000;
    private ChatLockState state;

    private final ChatLockState.Storage storage = new ChatLockState.Storage() {
        @Override
        public String get(String key) {
            return prefs.get(key);
        }

        @Override
        public void put(String key, String value) {
            prefs.put(key, value);
        }

        @Override
        public void remove(String key) {
            prefs.remove(key);
        }
    };

    @Before
    public void setUp() {
        state = new ChatLockState(storage, () -> now);
    }

    private ChatLockState reload() {
        return new ChatLockState(storage, () -> now);
    }

    private void withPinAndLockedChat() {
        state.setPin(ChatLockState.PIN_TYPE_PIN, "1234");
        state.setLocked(ACC, CHAT, true);
        state.lockNow(ACC, CHAT);
    }

    // ------------------------------------------------------------------ the PIN

    @Test
    public void noPinMeansNothingIsLocked() {
        assertFalse(state.hasPin());
        assertFalse(state.setLocked(ACC, CHAT, true));
        assertFalse(state.isLocked(ACC, CHAT));
        assertTrue(state.isUnlocked(ACC, CHAT));
    }

    @Test
    public void thePinIsCheckedAndNeverStoredAsIs() {
        state.setPin(ChatLockState.PIN_TYPE_PIN, "1234");
        assertTrue(state.hasPin());
        assertEquals(ChatLockState.Verification.OK, state.verify("1234"));
        assertEquals(ChatLockState.Verification.WRONG, state.verify("4321"));
        assertFalse(prefs.containsValue("1234"));
        assertEquals(ChatLockState.Verification.OK, reload().verify("1234"));
    }

    @Test
    public void aPasswordIsAPinType() {
        state.setPin(ChatLockState.PIN_TYPE_PASSWORD, "hunter2");
        assertEquals(ChatLockState.PIN_TYPE_PASSWORD, reload().getPinType());
        assertEquals(ChatLockState.Verification.OK, state.verify("hunter2"));
    }

    @Test
    public void fiveWrongTriesWaitAndTheWaitGrowsToThirtySeconds() {
        state.setPin(ChatLockState.PIN_TYPE_PIN, "1234");
        for (int i = 0; i < 4; i++) {
            assertEquals(ChatLockState.Verification.WRONG, state.verify("0000"));
        }
        assertEquals(0, state.retryLeftMs());
        assertEquals(ChatLockState.Verification.WRONG, state.verify("0000"));
        assertEquals(5000, state.retryLeftMs());
        assertEquals(ChatLockState.Verification.THROTTLED, state.verify("1234"));
        now += 5000;
        assertEquals(ChatLockState.Verification.WRONG, state.verify("0000"));
        assertEquals(10000, state.retryLeftMs());
        for (int i = 0; i < 10; i++) {
            now += 60000;
            state.verify("0000");
        }
        assertEquals(30000, state.retryLeftMs());
        // The wait survives a restart.
        assertEquals(30000, reload().retryLeftMs());
        now += 30000;
        assertEquals(ChatLockState.Verification.OK, state.verify("1234"));
        now += 60000;
        assertEquals(ChatLockState.Verification.WRONG, state.verify("0000"));
        assertEquals(0, state.retryLeftMs());
    }

    @Test
    public void turnOffClearsEverything() {
        withPinAndLockedChat();
        state.setChatRelock(ACC, CHAT, 3600);
        state.setFingerprintEnabled(true);
        state.turnOff();
        assertFalse(state.hasPin());
        assertFalse(state.isLocked(ACC, CHAT));
        assertFalse(state.isFingerprintEnabled());
        assertEquals(-1, state.getChatRelock(ACC, CHAT));
        ChatLockState again = reload();
        assertFalse(again.hasPin());
        assertTrue(again.getLocked(ACC).isEmpty());
    }

    @Test
    public void lockedChatsWithoutAPinAreDroppedOnLoad() {
        prefs.put("accounts", "1001");
        prefs.put("chats_1001", "777");
        ChatLockState s = reload();
        assertFalse(s.isLocked(ACC, CHAT));
        assertFalse(prefs.containsKey("chats_1001"));
    }

    // ------------------------------------------------------------------ locked chats

    @Test
    public void lockedChatsArePerAccountAndSurviveARestart() {
        state.setPin(ChatLockState.PIN_TYPE_PIN, "1234");
        state.setLocked(ACC, CHAT, true);
        state.setLocked(OTHER_ACC, GROUP, true);
        ChatLockState s = reload();
        assertTrue(s.isLocked(ACC, CHAT));
        assertFalse(s.isLocked(ACC, GROUP));
        assertTrue(s.isLocked(OTHER_ACC, GROUP));
        assertEquals(1, s.countLocked(ACC));
    }

    @Test
    public void aRestartLocksEverything() {
        state.setPin(ChatLockState.PIN_TYPE_PIN, "1234");
        state.setLocked(ACC, CHAT, true);
        state.unlock(ACC, CHAT);
        state.screenOpened(ACC, CHAT);
        assertTrue(state.isUnlocked(ACC, CHAT));
        assertTrue(reload().needsUnlock(ACC, CHAT));
    }

    @Test
    public void unlockingAChatRemovesItButKeepsItsSettings() {
        withPinAndLockedChat();
        state.setChatHidePreview(ACC, CHAT, Boolean.FALSE);
        state.setLocked(ACC, CHAT, false);
        assertFalse(state.isLocked(ACC, CHAT));
        assertFalse(state.shouldHidePreview(ACC, CHAT));
        assertEquals(Boolean.FALSE, state.getChatHidePreview(ACC, CHAT));
    }

    @Test
    public void accountRemovalAndDialogLifecycle() {
        withPinAndLockedChat();
        state.setLocked(ACC, GROUP, true);
        state.migrateDialog(ACC, GROUP, -999);
        assertTrue(state.isLocked(ACC, -999));
        assertFalse(state.isLocked(ACC, GROUP));
        state.removeDialog(ACC, -999);
        assertFalse(state.isLocked(ACC, -999));
        state.removeAccount(ACC);
        assertFalse(state.isLocked(ACC, CHAT));
        assertTrue(reload().getLocked(ACC).isEmpty());
    }

    @Test
    public void logoutOfTheLastAccountWithLockedChatsClearsThePin() {
        withPinAndLockedChat();
        state.setLocked(ACC + 1, GROUP, true);
        state.removeAccount(ACC);
        assertTrue(state.hasPin());
        state.removeAccount(ACC + 1);
        assertFalse(state.hasPin());
        assertFalse(reload().hasPin());
    }

    @Test
    public void logoutOfAnAccountWithoutLockedChatsKeepsThePin() {
        state.setPin(ChatLockState.PIN_TYPE_PIN, "1234");
        state.removeAccount(ACC);
        assertTrue(state.hasPin());
    }

    // ------------------------------------------------------------------ previews and a chat's own settings

    @Test
    public void previewsFollowThePageUnlessTheChatHasItsOwn() {
        withPinAndLockedChat();
        assertTrue(state.shouldHidePreview(ACC, CHAT));
        state.setHidePreview(false);
        assertFalse(state.shouldHidePreview(ACC, CHAT));
        state.setChatHidePreview(ACC, CHAT, Boolean.TRUE);
        assertTrue(state.shouldHidePreview(ACC, CHAT));
        state.setChatHidePreview(ACC, CHAT, null);
        assertFalse(state.shouldHidePreview(ACC, CHAT));
        assertNull(reload().getChatHidePreview(ACC, CHAT));
    }

    @Test
    public void aChatsOwnAutoLockWinsAndSurvivesARestart() {
        withPinAndLockedChat();
        assertEquals(60, state.effectiveRelock(ACC, CHAT));
        state.setChatRelock(ACC, CHAT, 3600);
        assertEquals(3600, reload().effectiveRelock(ACC, CHAT));
        state.setChatRelock(ACC, CHAT, 42);
        assertEquals(60, state.getChatRelock(ACC, CHAT));
        state.setChatRelock(ACC, CHAT, -1);
        assertEquals(-1, state.getChatRelock(ACC, CHAT));
    }

    // ------------------------------------------------------------------ open or not

    @Test
    public void aLockedChatAsksUntilUnlockedAndStaysOpenWhileItHasAScreen() {
        withPinAndLockedChat();
        assertTrue(state.needsUnlock(ACC, CHAT));
        state.unlock(ACC, CHAT);
        state.screenOpened(ACC, CHAT);
        now += 10 * 60 * 60 * 1000L;
        assertTrue(state.isUnlocked(ACC, CHAT));
    }

    @Test
    public void autoLockCountsFromLeavingTheChat() {
        withPinAndLockedChat();
        state.unlock(ACC, CHAT);
        state.screenOpened(ACC, CHAT);
        now += 10 * 60 * 1000L;
        state.screenClosed(ACC, CHAT);
        now += 59_000;
        assertTrue(state.isUnlocked(ACC, CHAT));
        now += 1_000;
        assertTrue(state.needsUnlock(ACC, CHAT));
    }

    @Test
    public void immediatelyLocksAsSoonAsTheChatIsLeft() {
        withPinAndLockedChat();
        state.setRelock(ChatLockState.RELOCK_IMMEDIATELY);
        state.unlock(ACC, CHAT);
        state.screenOpened(ACC, CHAT);
        state.screenOpened(ACC, CHAT); // its profile
        state.screenClosed(ACC, CHAT);
        assertTrue(state.isUnlocked(ACC, CHAT));
        state.screenClosed(ACC, CHAT);
        assertTrue(state.needsUnlock(ACC, CHAT));
    }

    @Test
    public void theGraceCoversTheTimeBetweenThePinAndTheScreen() {
        withPinAndLockedChat();
        state.setRelock(ChatLockState.RELOCK_IMMEDIATELY);
        state.unlock(ACC, CHAT);
        now += ChatLockState.GRACE_MS - 1;
        assertTrue(state.isUnlocked(ACC, CHAT));
        now += 1;
        assertTrue(state.needsUnlock(ACC, CHAT));
    }

    @Test
    public void lockNowLocksAnOpenChat() {
        withPinAndLockedChat();
        state.unlock(ACC, CHAT);
        state.screenOpened(ACC, CHAT);
        state.lockNow(ACC, CHAT);
        assertTrue(state.needsUnlock(ACC, CHAT));
    }

    @Test
    public void lockingFromInsideTheChatKeepsItOpen() {
        state.setPin(ChatLockState.PIN_TYPE_PIN, "1234");
        state.screenOpened(ACC, CHAT);
        state.setLocked(ACC, CHAT, true);
        now += 60 * 60 * 1000L;
        assertTrue(state.isUnlocked(ACC, CHAT));
        state.screenClosed(ACC, CHAT);
        now += 61_000;
        assertTrue(state.needsUnlock(ACC, CHAT));
    }

    @Test
    public void theBackgroundLocksOpenChatsWhoseAutoLockRanOut() {
        withPinAndLockedChat();
        state.unlock(ACC, CHAT);
        state.screenOpened(ACC, CHAT);
        state.appBackgrounded();
        now += 30_000;
        assertTrue(state.appForegrounded(false).isEmpty());
        assertTrue(state.isUnlocked(ACC, CHAT));
        state.appBackgrounded();
        now += 60_000;
        List<long[]> lockedNow = state.appForegrounded(false);
        assertEquals(1, lockedNow.size());
        assertEquals(ACC, lockedNow.get(0)[0]);
        assertEquals(CHAT, lockedNow.get(0)[1]);
        assertTrue(state.needsUnlock(ACC, CHAT));
    }

    @Test
    public void immediatelyLocksOnAnyBackgroundButNotOnAPickerResult() {
        withPinAndLockedChat();
        state.setRelock(ChatLockState.RELOCK_IMMEDIATELY);
        state.unlock(ACC, CHAT);
        state.screenOpened(ACC, CHAT);
        state.appBackgrounded();
        now += 20_000;
        assertTrue(state.appForegrounded(true).isEmpty());
        assertTrue(state.isUnlocked(ACC, CHAT));
        state.appBackgrounded();
        now += 1;
        assertEquals(1, state.appForegrounded(false).size());
    }

    @Test
    public void aForegroundWithoutABackgroundDoesNothing() {
        withPinAndLockedChat();
        state.unlock(ACC, CHAT);
        state.screenOpened(ACC, CHAT);
        assertTrue(state.appForegrounded(false).isEmpty());
        assertTrue(state.isUnlocked(ACC, CHAT));
    }

    @Test
    public void unlockedChatsAreNeverAskedFor() {
        state.setPin(ChatLockState.PIN_TYPE_PIN, "1234");
        state.screenOpened(ACC, CHAT);
        state.appBackgrounded();
        now += 10 * 60 * 60 * 1000L;
        assertTrue(state.appForegrounded(false).isEmpty());
        assertTrue(state.isUnlocked(ACC, CHAT));
    }

    @Test
    public void aChatAddedFromThePageIsLockedAtOnce() {
        state.setPin(ChatLockState.PIN_TYPE_PIN, "1234");
        state.unlock(ACC, CHAT);
        state.setLocked(ACC, CHAT, true);
        assertTrue(state.needsUnlock(ACC, CHAT));
        state.setLocked(ACC, GROUP, true);
        assertTrue(state.needsUnlock(ACC, GROUP));
    }

    @Test
    public void aLongTripToThePickerLocksLikeAnyBackground() {
        withPinAndLockedChat();
        state.unlock(ACC, CHAT);
        state.screenOpened(ACC, CHAT);
        state.appBackgrounded();
        now += ChatLockState.ACTIVITY_RESULT_MAX_MS - 1;
        assertTrue(state.appForegrounded(true).isEmpty());
        state.appBackgrounded();
        now += ChatLockState.ACTIVITY_RESULT_MAX_MS;
        assertEquals(1, state.appForegrounded(true).size());
        assertTrue(state.needsUnlock(ACC, CHAT));
    }

    @Test
    public void anOpenGroupThatBecomesASupergroupStaysOpen() {
        state.setPin(ChatLockState.PIN_TYPE_PIN, "1234");
        state.setRelock(ChatLockState.RELOCK_IMMEDIATELY);
        state.screenOpened(ACC, GROUP);
        state.setLocked(ACC, GROUP, true);
        state.migrateDialog(ACC, GROUP, -999);
        assertTrue(state.isUnlocked(ACC, -999));
        state.screenClosed(ACC, -999);
        assertTrue(state.needsUnlock(ACC, -999));
    }

    @Test
    public void verifyFailsIfThePinWasTurnedOff() {
        state.setPin(ChatLockState.PIN_TYPE_PIN, "1234");
        state.turnOff();
        assertEquals(ChatLockState.Verification.WRONG, state.verify("1234"));
    }
}
