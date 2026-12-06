package org.telegram.ui.ChatLock;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Chat Lock's whole state, with no Android in it (unit-tested).
 *
 * <ul>
 * <li>Its own credential: a PIN (4 digits) or a password, kept only as a salted PBKDF2 hash. It is not Telegram's
 * passcode and the two never affect each other.</li>
 * <li>Per account (keyed by the account's user id, never its slot): the set of locked chats, and per chat an optional
 * "hide message previews" and "Auto-lock" that override the Chat Lock page's values.</li>
 * <li>Which locked chats are open right now. That is kept in memory only, so a restart always locks everything.</li>
 * </ul>
 *
 * A locked chat is open while it has a screen in a stack (the chat, its profile, its lock settings), however many
 * things are put above it: a photo, a permission dialog, the comments. When its last screen closes, or when the app
 * goes to the background, its Auto-lock starts counting; "Immediately" means as soon as that happens.
 *
 * Every method is synchronized: notifications ask from a background thread.
 */
public final class ChatLockState {

    public static final int PIN_TYPE_PIN = 0;
    public static final int PIN_TYPE_PASSWORD = 1;
    public static final int PIN_LENGTH = 4;

    public static final int RELOCK_IMMEDIATELY = 0;
    public static final int[] RELOCK_CHOICES = {0, 60, 5 * 60, 60 * 60, 5 * 60 * 60};
    public static final int DEFAULT_RELOCK = 60;
    /** How long a chat stays open after the PIN was entered for it and before its screen exists. */
    public static final long GRACE_MS = 5000;
    /** A trip to the camera or a picker longer than this (and than the chat's Auto-lock) locks like any other. */
    public static final long ACTIVITY_RESULT_MAX_MS = 10 * 60 * 1000L;

    public interface Storage {
        String get(String key);

        void put(String key, String value);

        void remove(String key);
    }

    public interface Clock {
        /** Monotonic, counting while the device sleeps (SystemClock.elapsedRealtime). */
        long elapsedMs();
    }

    public enum Verification {
        OK, WRONG, THROTTLED
    }

    private static final int PBKDF2_ITERATIONS = 20000;

    private static final String KEY_HASH = "pinHash";
    private static final String KEY_SALT = "pinSalt";
    private static final String KEY_TYPE = "pinType";
    private static final String KEY_FINGERPRINT = "fingerprint";
    private static final String KEY_RELOCK = "relock";
    private static final String KEY_HIDE = "hidePreview";
    private static final String KEY_TRIES = "badTries";
    private static final String KEY_RETRY = "retryLeftMs";
    private static final String KEY_ACCOUNTS = "accounts";
    private static final String KEY_CHATS = "chats_";
    private static final String KEY_SETTINGS = "settings_";

    private static final class ChatSettings {
        /** null: follows the Chat Lock page. */
        Boolean hidePreview;
        /** -1: follows the Chat Lock page. */
        int relock = -1;

        boolean isEmpty() {
            return hidePreview == null && relock < 0;
        }
    }

    private static final class Open {
        /** Screens of this chat in a stack right now. */
        int screens;
        boolean authorized;
        /** When the chat was last left (its last screen closed). */
        long leftAt;
        /** The PIN was entered, the chat's screen is about to be created. */
        long graceUntil;
    }

    private final Storage storage;
    private final Clock clock;

    private String pinHash;
    private String pinSalt;
    private int pinType;
    private boolean fingerprint;
    private int relock;
    private boolean hidePreview;
    private int badTries;
    /** Elapsed time until which no PIN is checked after too many wrong ones. */
    private long retryUntil;

    private final Map<Long, LinkedHashSet<Long>> locked = new HashMap<>();
    private final Map<Long, Map<Long, ChatSettings>> settings = new HashMap<>();
    private final Map<String, Open> open = new HashMap<>();
    private long backgroundAt = -1;

    public ChatLockState(Storage storage, Clock clock) {
        this.storage = storage;
        this.clock = clock;
        load();
    }

    // ------------------------------------------------------------------ persistence

    private void load() {
        pinHash = emptyToNull(storage.get(KEY_HASH));
        pinSalt = emptyToNull(storage.get(KEY_SALT));
        if (pinHash == null || pinSalt == null) {
            pinHash = null;
            pinSalt = null;
        }
        pinType = parseInt(storage.get(KEY_TYPE), PIN_TYPE_PIN) == PIN_TYPE_PASSWORD ? PIN_TYPE_PASSWORD : PIN_TYPE_PIN;
        fingerprint = "1".equals(storage.get(KEY_FINGERPRINT));
        relock = normalizeRelock(parseInt(storage.get(KEY_RELOCK), DEFAULT_RELOCK), DEFAULT_RELOCK);
        hidePreview = !"0".equals(storage.get(KEY_HIDE));
        badTries = Math.max(0, parseInt(storage.get(KEY_TRIES), 0));
        long retryLeft = Math.max(0, Math.min(maxRetryMs(), parseLong(storage.get(KEY_RETRY), 0)));
        retryUntil = retryLeft > 0 ? clock.elapsedMs() + retryLeft : 0;

        locked.clear();
        settings.clear();
        String accounts = storage.get(KEY_ACCOUNTS);
        if (accounts != null) {
            for (String a : accounts.split(",")) {
                long account = parseLong(a, 0);
                if (account == 0) {
                    continue;
                }
                LinkedHashSet<Long> ids = parseIds(storage.get(KEY_CHATS + account));
                if (!ids.isEmpty()) {
                    locked.put(account, ids);
                }
                Map<Long, ChatSettings> map = parseSettings(storage.get(KEY_SETTINGS + account));
                if (!map.isEmpty()) {
                    settings.put(account, map);
                }
            }
        }
        if (pinHash == null && (!locked.isEmpty() || !settings.isEmpty())) {
            // Nothing could ever unlock these: a chat must never be locked without a PIN.
            locked.clear();
            settings.clear();
            persistChats();
        }
    }

    private void persistPin() {
        if (pinHash == null) {
            storage.remove(KEY_HASH);
            storage.remove(KEY_SALT);
            storage.remove(KEY_TYPE);
            storage.remove(KEY_FINGERPRINT);
        } else {
            storage.put(KEY_HASH, pinHash);
            storage.put(KEY_SALT, pinSalt);
            storage.put(KEY_TYPE, Integer.toString(pinType));
            storage.put(KEY_FINGERPRINT, fingerprint ? "1" : "0");
        }
    }

    private void persistOptions() {
        storage.put(KEY_RELOCK, Integer.toString(relock));
        storage.put(KEY_HIDE, hidePreview ? "1" : "0");
    }

    private void persistTries() {
        storage.put(KEY_TRIES, Integer.toString(badTries));
        storage.put(KEY_RETRY, Long.toString(retryLeftMs()));
    }

    private void persistChats() {
        String old = storage.get(KEY_ACCOUNTS);
        LinkedHashSet<Long> accounts = new LinkedHashSet<>();
        accounts.addAll(locked.keySet());
        accounts.addAll(settings.keySet());
        StringBuilder list = new StringBuilder();
        for (long account : accounts) {
            if (list.length() > 0) {
                list.append(',');
            }
            list.append(account);
            LinkedHashSet<Long> ids = locked.get(account);
            if (ids == null || ids.isEmpty()) {
                storage.remove(KEY_CHATS + account);
            } else {
                storage.put(KEY_CHATS + account, joinIds(ids));
            }
            Map<Long, ChatSettings> map = settings.get(account);
            if (map == null || map.isEmpty()) {
                storage.remove(KEY_SETTINGS + account);
            } else {
                storage.put(KEY_SETTINGS + account, joinSettings(map));
            }
        }
        if (old != null) {
            for (String a : old.split(",")) {
                long account = parseLong(a, 0);
                if (account != 0 && !accounts.contains(account)) {
                    storage.remove(KEY_CHATS + account);
                    storage.remove(KEY_SETTINGS + account);
                }
            }
        }
        if (list.length() == 0) {
            storage.remove(KEY_ACCOUNTS);
        } else {
            storage.put(KEY_ACCOUNTS, list.toString());
        }
    }

    // ------------------------------------------------------------------ the PIN

    public synchronized boolean hasPin() {
        return pinHash != null;
    }

    public synchronized int getPinType() {
        return pinType;
    }

    /** Sets or changes the PIN. The caller has asked for the current one first when there is one. */
    public synchronized void setPin(int type, String secret) {
        if (secret == null || secret.isEmpty()) {
            throw new IllegalArgumentException("empty secret");
        }
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        pinSalt = toHex(salt);
        pinHash = toHex(hash(salt, secret));
        pinType = type == PIN_TYPE_PASSWORD ? PIN_TYPE_PASSWORD : PIN_TYPE_PIN;
        badTries = 0;
        retryUntil = 0;
        persistPin();
        persistTries();
    }

    /** Hashing takes a moment, so it runs outside the lock; only reading and recording the result hold it. */
    public Verification verify(String secret) {
        final String hash;
        final String salt;
        synchronized (this) {
            if (pinHash == null) {
                return Verification.WRONG;
            }
            if (retryLeftMs() > 0) {
                return Verification.THROTTLED;
            }
            hash = pinHash;
            salt = pinSalt;
        }
        boolean ok = secret != null && !secret.isEmpty() && constantTimeEquals(hash, toHex(hash(fromHex(salt), secret)));
        synchronized (this) {
            if (!hash.equals(pinHash)) {
                // The PIN changed or was turned off meanwhile.
                return Verification.WRONG;
            }
            if (ok) {
                badTries = 0;
                retryUntil = 0;
            } else {
                badTries++;
                if (badTries >= 5) {
                    // Same steps as Telegram's passcode: 5 s after the fifth wrong try, then 5 s more each time, at most 30 s.
                    retryUntil = clock.elapsedMs() + Math.min(maxRetryMs(), (badTries - 4) * 5000L);
                }
            }
            persistTries();
            return ok ? Verification.OK : Verification.WRONG;
        }
    }

    public synchronized long retryLeftMs() {
        if (retryUntil == 0) {
            return 0;
        }
        long left = retryUntil - clock.elapsedMs();
        if (left <= 0) {
            retryUntil = 0;
            return 0;
        }
        return left;
    }

    private static long maxRetryMs() {
        return 30000;
    }

    public synchronized boolean isFingerprintEnabled() {
        return pinHash != null && fingerprint;
    }

    public synchronized void setFingerprintEnabled(boolean enabled) {
        fingerprint = enabled;
        persistPin();
    }

    /** Turn Off Chat Lock: the PIN, every locked chat and every chat's settings go. */
    public synchronized void turnOff() {
        pinHash = null;
        pinSalt = null;
        pinType = PIN_TYPE_PIN;
        fingerprint = false;
        badTries = 0;
        retryUntil = 0;
        locked.clear();
        settings.clear();
        open.clear();
        relock = DEFAULT_RELOCK;
        hidePreview = true;
        persistPin();
        persistOptions();
        persistTries();
        persistChats();
    }

    // ------------------------------------------------------------------ page options

    public synchronized int getRelock() {
        return relock;
    }

    public synchronized void setRelock(int seconds) {
        relock = normalizeRelock(seconds, relock);
        persistOptions();
    }

    public synchronized boolean isHidePreview() {
        return hidePreview;
    }

    public synchronized void setHidePreview(boolean hide) {
        hidePreview = hide;
        persistOptions();
    }

    // ------------------------------------------------------------------ locked chats

    public synchronized boolean isLocked(long account, long dialogId) {
        if (pinHash == null || account == 0 || dialogId == 0) {
            return false;
        }
        Set<Long> ids = locked.get(account);
        return ids != null && ids.contains(dialogId);
    }

    public synchronized boolean hasAnyLocked() {
        if (pinHash == null) {
            return false;
        }
        for (Set<Long> ids : locked.values()) {
            if (!ids.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    public synchronized List<Long> getLocked(long account) {
        Set<Long> ids = locked.get(account);
        return ids == null || pinHash == null ? new ArrayList<>() : new ArrayList<>(ids);
    }

    public synchronized int countLocked(long account) {
        Set<Long> ids = locked.get(account);
        return ids == null || pinHash == null ? 0 : ids.size();
    }

    /**
     * Locks or unlocks a chat. Turning the lock on from inside the chat (its lock settings) keeps it open: the user
     * just entered the PIN, so the chat counts as unlocked until they leave it. A chat with no screen is locked at once.
     */
    public synchronized boolean setLocked(long account, long dialogId, boolean lock) {
        if (pinHash == null || account == 0 || dialogId == 0) {
            return false;
        }
        LinkedHashSet<Long> ids = locked.get(account);
        if (lock) {
            if (ids == null) {
                ids = new LinkedHashSet<>();
                locked.put(account, ids);
            }
            ids.add(dialogId);
            // Locked from inside the chat (its lock settings): the PIN was just entered, so it stays open until left.
            // Added from the Chat Lock page: it is locked at once.
            Open o = openOf(account, dialogId, false);
            if (o != null && o.screens > 0) {
                o.authorized = true;
                o.leftAt = clock.elapsedMs();
            } else if (o != null) {
                o.authorized = false;
                o.graceUntil = 0;
            }
        } else if (ids != null) {
            ids.remove(dialogId);
            if (ids.isEmpty()) {
                locked.remove(account);
            }
        }
        persistChats();
        return true;
    }

    // ------------------------------------------------------------------ a chat's own settings

    /** The chat's own value, or null when it follows the Chat Lock page. */
    public synchronized Boolean getChatHidePreview(long account, long dialogId) {
        ChatSettings s = settingsOf(account, dialogId, false);
        return s == null ? null : s.hidePreview;
    }

    public synchronized void setChatHidePreview(long account, long dialogId, Boolean hide) {
        ChatSettings s = settingsOf(account, dialogId, true);
        s.hidePreview = hide;
        cleanSettings(account, dialogId);
        persistChats();
    }

    /** The chat's own Auto-lock in seconds, or -1 when it follows the Chat Lock page. */
    public synchronized int getChatRelock(long account, long dialogId) {
        ChatSettings s = settingsOf(account, dialogId, false);
        return s == null ? -1 : s.relock;
    }

    public synchronized void setChatRelock(long account, long dialogId, int seconds) {
        ChatSettings s = settingsOf(account, dialogId, true);
        s.relock = seconds < 0 ? -1 : normalizeRelock(seconds, DEFAULT_RELOCK);
        cleanSettings(account, dialogId);
        persistChats();
    }

    public synchronized boolean effectiveHidePreview(long account, long dialogId) {
        Boolean own = getChatHidePreview(account, dialogId);
        return own != null ? own : hidePreview;
    }

    public synchronized int effectiveRelock(long account, long dialogId) {
        int own = getChatRelock(account, dialogId);
        return own >= 0 ? own : relock;
    }

    /** What every surface outside the opened chat asks: list rows, notifications, search, widgets. */
    public synchronized boolean shouldHidePreview(long account, long dialogId) {
        return isLocked(account, dialogId) && effectiveHidePreview(account, dialogId);
    }

    private ChatSettings settingsOf(long account, long dialogId, boolean create) {
        Map<Long, ChatSettings> map = settings.get(account);
        if (map == null) {
            if (!create) {
                return null;
            }
            map = new HashMap<>();
            settings.put(account, map);
        }
        ChatSettings s = map.get(dialogId);
        if (s == null && create) {
            s = new ChatSettings();
            map.put(dialogId, s);
        }
        return s;
    }

    private void cleanSettings(long account, long dialogId) {
        Map<Long, ChatSettings> map = settings.get(account);
        if (map == null) {
            return;
        }
        ChatSettings s = map.get(dialogId);
        if (s != null && s.isEmpty()) {
            map.remove(dialogId);
        }
        if (map.isEmpty()) {
            settings.remove(account);
        }
    }

    // ------------------------------------------------------------------ open or not

    /** True when the chat can be shown without asking: not locked, or the PIN was entered and Auto-lock has not run out. */
    public synchronized boolean isUnlocked(long account, long dialogId) {
        if (!isLocked(account, dialogId)) {
            return true;
        }
        Open o = openOf(account, dialogId, false);
        if (o == null || !o.authorized) {
            return false;
        }
        long now = clock.elapsedMs();
        if (o.screens > 0 || now < o.graceUntil) {
            return true;
        }
        int seconds = effectiveRelock(account, dialogId);
        if (seconds > 0 && now - o.leftAt < seconds * 1000L) {
            return true;
        }
        o.authorized = false;
        return false;
    }

    public synchronized boolean needsUnlock(long account, long dialogId) {
        return !isUnlocked(account, dialogId);
    }

    /** The PIN or fingerprint was just accepted for this chat. */
    public synchronized void unlock(long account, long dialogId) {
        Open o = openOf(account, dialogId, true);
        o.authorized = true;
        long now = clock.elapsedMs();
        o.graceUntil = now + GRACE_MS;
        o.leftAt = now;
    }

    /** Locks the chat now, whatever its Auto-lock. */
    public synchronized void lockNow(long account, long dialogId) {
        Open o = openOf(account, dialogId, false);
        if (o != null) {
            o.authorized = false;
            o.graceUntil = 0;
        }
    }

    public synchronized void screenOpened(long account, long dialogId) {
        if (account == 0 || dialogId == 0) {
            return;
        }
        Open o = openOf(account, dialogId, true);
        o.screens++;
    }

    public synchronized void screenClosed(long account, long dialogId) {
        Open o = openOf(account, dialogId, false);
        if (o == null || o.screens == 0) {
            return;
        }
        o.screens--;
        if (o.screens == 0) {
            long now = clock.elapsedMs();
            o.leftAt = Math.max(o.leftAt, now);
            o.graceUntil = 0;
        }
    }

    /** The app went to the background (the activity stopped, the screen went off). */
    public synchronized void appBackgrounded() {
        backgroundAt = clock.elapsedMs();
    }

    /**
     * The app is back. Every open chat whose Auto-lock ran out while it was away is locked; they are returned so the
     * screens showing them can be covered. A return from a picker or the camera (an activity result) is not counted
     * as leaving, unless it took longer than {@link #ACTIVITY_RESULT_MAX_MS} and the chat's Auto-lock.
     */
    public synchronized List<long[]> appForegrounded(boolean fromActivityResult) {
        List<long[]> lockedNow = new ArrayList<>();
        if (backgroundAt < 0) {
            return lockedNow;
        }
        long away = clock.elapsedMs() - backgroundAt;
        backgroundAt = -1;
        for (Iterator<Map.Entry<String, Open>> it = open.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Open> e = it.next();
            Open o = e.getValue();
            long[] key = parseKey(e.getKey());
            if (!isLocked(key[0], key[1])) {
                if (o.screens == 0) {
                    it.remove();
                }
                continue;
            }
            if (o.screens == 0) {
                // A chat already left keeps counting from when it was left.
                continue;
            }
            long limit = effectiveRelock(key[0], key[1]) * 1000L;
            if (fromActivityResult) {
                limit = Math.max(limit, ACTIVITY_RESULT_MAX_MS);
            }
            if (o.authorized && away >= limit) {
                o.authorized = false;
                o.graceUntil = 0;
                lockedNow.add(key);
            }
        }
        return lockedNow;
    }

    private Open openOf(long account, long dialogId, boolean create) {
        String k = account + ":" + dialogId;
        Open o = open.get(k);
        if (o == null && create) {
            o = new Open();
            open.put(k, o);
        }
        return o;
    }

    private static long[] parseKey(String k) {
        int i = k.indexOf(':');
        return new long[]{Long.parseLong(k.substring(0, i)), Long.parseLong(k.substring(i + 1))};
    }

    // ------------------------------------------------------------------ data lifecycle

    public synchronized void removeDialog(long account, long dialogId) {
        Set<Long> ids = locked.get(account);
        if (ids != null) {
            ids.remove(dialogId);
            if (ids.isEmpty()) {
                locked.remove(account);
            }
        }
        Map<Long, ChatSettings> map = settings.get(account);
        if (map != null) {
            map.remove(dialogId);
            if (map.isEmpty()) {
                settings.remove(account);
            }
        }
        open.remove(account + ":" + dialogId);
        persistChats();
    }

    /** A group became a supergroup: the lock, the settings and whether it is open follow it. */
    public synchronized void migrateDialog(long account, long from, long to) {
        boolean changed = false;
        Set<Long> ids = locked.get(account);
        if (ids != null && ids.remove(from)) {
            ids.add(to);
            changed = true;
        }
        Map<Long, ChatSettings> map = settings.get(account);
        if (map != null && map.containsKey(from)) {
            map.put(to, map.remove(from));
            changed = true;
        }
        Open o = open.remove(account + ":" + from);
        if (o != null) {
            Open target = openOf(account, to, true);
            target.screens += o.screens;
            target.authorized |= o.authorized;
            target.leftAt = Math.max(target.leftAt, o.leftAt);
            target.graceUntil = Math.max(target.graceUntil, o.graceUntil);
        }
        if (changed) {
            persistChats();
        }
    }

    /** The account logged out: its locked chats go with it. */
    public synchronized void removeAccount(long account) {
        Set<Long> removed = locked.get(account);
        boolean hadLocked = removed != null && !removed.isEmpty();
        if (locked.remove(account) != null | settings.remove(account) != null) {
            persistChats();
        }
        for (Iterator<String> it = open.keySet().iterator(); it.hasNext(); ) {
            if (it.next().startsWith(account + ":")) {
                it.remove();
            }
        }
        // Logging out is the way back for a forgotten PIN on an account with no cloud password: once no account has
        // a locked chat, the PIN guards nothing and goes too. Only when this account had some: a PIN just set, with
        // nothing locked yet, stays when another account logs out.
        if (hadLocked && pinHash != null && !hasAnyLocked()) {
            turnOff();
        }
    }

    // ------------------------------------------------------------------ helpers

    static byte[] hash(byte[] salt, String secret) {
        try {
            PBEKeySpec spec = new PBEKeySpec(secret.toCharArray(), salt, PBKDF2_ITERATIONS, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a.length() != b.length()) {
            return false;
        }
        int r = 0;
        for (int i = 0; i < a.length(); i++) {
            r |= a.charAt(i) ^ b.charAt(i);
        }
        return r == 0;
    }

    private static int normalizeRelock(int seconds, int fallback) {
        for (int c : RELOCK_CHOICES) {
            if (c == seconds) {
                return seconds;
            }
        }
        return fallback;
    }

    private static Map<Long, ChatSettings> parseSettings(String s) {
        Map<Long, ChatSettings> map = new HashMap<>();
        if (s == null || s.isEmpty()) {
            return map;
        }
        for (String record : s.split(";")) {
            String[] f = record.split(":", -1);
            if (f.length != 3) {
                continue;
            }
            long id = parseLong(f[0], 0);
            if (id == 0) {
                continue;
            }
            ChatSettings cs = new ChatSettings();
            if ("1".equals(f[1])) {
                cs.hidePreview = Boolean.TRUE;
            } else if ("0".equals(f[1])) {
                cs.hidePreview = Boolean.FALSE;
            }
            if (!f[2].isEmpty()) {
                cs.relock = normalizeRelock(parseInt(f[2], -1), -1);
            }
            if (!cs.isEmpty()) {
                map.put(id, cs);
            }
        }
        return map;
    }

    private static String joinSettings(Map<Long, ChatSettings> map) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Long, ChatSettings> e : map.entrySet()) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(e.getKey()).append(':');
            if (e.getValue().hidePreview != null) {
                sb.append(e.getValue().hidePreview ? '1' : '0');
            }
            sb.append(':');
            if (e.getValue().relock >= 0) {
                sb.append(e.getValue().relock);
            }
        }
        return sb.toString();
    }

    private static LinkedHashSet<Long> parseIds(String s) {
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        if (s == null || s.isEmpty()) {
            return ids;
        }
        for (String p : s.split(",")) {
            long id = parseLong(p, 0);
            if (id != 0) {
                ids.add(id);
            }
        }
        return ids;
    }

    private static String joinIds(Set<Long> ids) {
        StringBuilder sb = new StringBuilder();
        for (long id : ids) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id);
        }
        return sb.toString();
    }

    private static int parseInt(String s, int def) {
        try {
            return s == null ? def : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static long parseLong(String s, long def) {
        try {
            return s == null ? def : Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static String emptyToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    private static String toHex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) {
            sb.append(Character.forDigit((x >> 4) & 0xf, 16)).append(Character.forDigit(x & 0xf, 16));
        }
        return sb.toString();
    }

    private static byte[] fromHex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return b;
    }
}
