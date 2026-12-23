package org.telegram.ui.WordBan;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.Theme;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;

/**
 * Word Ban: words the user doesn't want to read in one chat. Incoming messages still arrive; on this device the
 * banned word is covered with a strip or shown as the user's own text or emoji. The stored message never changes, and
 * the sender and the server know nothing about it.
 * <p>
 * Bans are kept per account (by user id) and per chat in the app's private {@code word_ban} preferences. Reads are
 * thread-safe: messages are laid out off the main thread.
 */
public final class WordBan {

    private static final String PREFS = "word_ban";
    /** How long the strips of a ban just made are pressed on. */
    public static final long PRESS_DURATION = 520;

    private static final Object lock = new Object();
    /** user id → dialog id → bans. */
    private static final HashMap<Long, HashMap<Long, ArrayList<WordBanRule>>> rules = new HashMap<>();
    /** "account:dialog:message" of messages whose banned words the user chose to show; this run of the app only. */
    private static final HashSet<String> revealed = new HashSet<>();
    /** "account:dialog:key" → uptime of a ban just made: its strips are pressed on with the motion. */
    private static final HashMap<String, Long> justBanned = new HashMap<>();
    /** Until when a strip is still being pressed on somewhere; message cells keep redrawing until then. */
    public static volatile long animatingUntil;

    private WordBan() {
    }

    // ---- Storage ----

    private static long userId(int account) {
        return UserConfig.getInstance(account).getClientUserId();
    }

    private static long now() {
        return System.currentTimeMillis() / 1000L;
    }

    private static HashMap<Long, ArrayList<WordBanRule>> load(long userId) {
        HashMap<Long, ArrayList<WordBanRule>> map = rules.get(userId);
        if (map != null) {
            return map;
        }
        map = new HashMap<>();
        rules.put(userId, map);
        try {
            SharedPreferences prefs = ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String json = prefs.getString("rules_" + userId, null);
            if (json != null) {
                JSONObject root = new JSONObject(json);
                Iterator<String> keys = root.keys();
                while (keys.hasNext()) {
                    String dialog = keys.next();
                    JSONArray array = root.getJSONArray(dialog);
                    ArrayList<WordBanRule> list = new ArrayList<>();
                    for (int i = 0; i < array.length(); i++) {
                        JSONObject o = array.getJSONObject(i);
                        list.add(new WordBanRule(
                            o.getString("w"),
                            o.optInt("m", WordBanRule.MODE_CENSOR),
                            o.optString("r", ""),
                            o.optInt("d", 0),
                            o.optLong("e", 0),
                            o.optBoolean("s", false)
                        ));
                    }
                    if (!list.isEmpty()) {
                        map.put(Long.parseLong(dialog), list);
                    }
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return map;
    }

    private static void save(long userId) {
        HashMap<Long, ArrayList<WordBanRule>> map = rules.get(userId);
        try {
            JSONObject root = new JSONObject();
            long now = now();
            if (map != null) {
                for (HashMap.Entry<Long, ArrayList<WordBanRule>> entry : map.entrySet()) {
                    JSONArray array = new JSONArray();
                    for (WordBanRule rule : entry.getValue()) {
                        if (!rule.isActive(now)) {
                            continue;
                        }
                        JSONObject o = new JSONObject();
                        o.put("w", rule.word);
                        o.put("m", rule.mode);
                        if (!TextUtils.isEmpty(rule.replacement)) {
                            o.put("r", rule.replacement);
                        }
                        o.put("d", rule.duration);
                        if (rule.expiresAt != 0) {
                            o.put("e", rule.expiresAt);
                        }
                        o.put("s", rule.similar);
                        array.put(o);
                    }
                    if (array.length() > 0) {
                        root.put(String.valueOf(entry.getKey()), array);
                    }
                }
            }
            SharedPreferences.Editor editor = ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
            if (root.length() == 0) {
                editor.remove("rules_" + userId);
            } else {
                editor.putString("rules_" + userId, root.toString());
            }
            editor.apply();
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    /** The chat's bans that haven't ended. */
    public static List<WordBanRule> getRules(int account, long dialogId) {
        if (dialogId == 0) {
            return Collections.emptyList();
        }
        long userId = userId(account);
        if (userId == 0) {
            return Collections.emptyList();
        }
        synchronized (lock) {
            ArrayList<WordBanRule> list = load(userId).get(dialogId);
            if (list == null || list.isEmpty()) {
                return Collections.emptyList();
            }
            long now = now();
            ArrayList<WordBanRule> active = new ArrayList<>(list.size());
            for (WordBanRule rule : list) {
                if (rule.isActive(now)) {
                    active.add(rule);
                }
            }
            return active;
        }
    }

    public static WordBanRule getRule(int account, long dialogId, String word) {
        String key = WordBanMatcher.key(word);
        for (WordBanRule rule : getRules(account, dialogId)) {
            if (rule.key().equals(key)) {
                return rule;
            }
        }
        return null;
    }

    /** Bans a word in the chat, or changes its ban. */
    public static void setRule(int account, long dialogId, WordBanRule rule) {
        long userId = userId(account);
        if (userId == 0 || dialogId == 0) {
            return;
        }
        String key = rule.key();
        synchronized (lock) {
            HashMap<Long, ArrayList<WordBanRule>> map = load(userId);
            ArrayList<WordBanRule> list = map.get(dialogId);
            if (list == null) {
                list = new ArrayList<>();
                map.put(dialogId, list);
            }
            for (int i = list.size() - 1; i >= 0; i--) {
                if (list.get(i).key().equals(key)) {
                    list.remove(i);
                }
            }
            list.add(rule);
            justBanned.put(account + ":" + dialogId + ":" + key, SystemClock.uptimeMillis());
            // A new ban hides its word everywhere, also in messages whose earlier words the user chose to show.
            final String prefix = account + ":" + dialogId + ":";
            for (Iterator<String> it = revealed.iterator(); it.hasNext(); ) {
                if (it.next().startsWith(prefix)) {
                    it.remove();
                }
            }
            save(userId);
        }
        notifyChanged(account, dialogId, key);
    }

    public static void removeRule(int account, long dialogId, String word) {
        long userId = userId(account);
        if (userId == 0) {
            return;
        }
        String key = WordBanMatcher.key(word);
        synchronized (lock) {
            HashMap<Long, ArrayList<WordBanRule>> map = load(userId);
            ArrayList<WordBanRule> list = map.get(dialogId);
            if (list != null) {
                for (int i = list.size() - 1; i >= 0; i--) {
                    if (list.get(i).key().equals(key)) {
                        list.remove(i);
                    }
                }
                if (list.isEmpty()) {
                    map.remove(dialogId);
                }
            }
            save(userId);
        }
        notifyChanged(account, dialogId, null);
    }

    private static void notifyChanged(int account, long dialogId, String key) {
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.wordBanUpdated, dialogId, key);
            // The chat list's preview of the chat.
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.updateInterfaces, org.telegram.messenger.MessagesController.UPDATE_MASK_MESSAGE_TEXT);
        });
    }

    // ---- Show Word / Hide Word ----

    private static String messageKey(MessageObject messageObject) {
        return messageObject.currentAccount + ":" + messageObject.getDialogId() + ":" + messageObject.getId();
    }

    public static boolean isRevealed(MessageObject messageObject) {
        synchronized (lock) {
            return revealed.contains(messageKey(messageObject));
        }
    }

    public static void setRevealed(MessageObject messageObject, boolean reveal) {
        synchronized (lock) {
            if (reveal) {
                revealed.add(messageKey(messageObject));
            } else {
                revealed.remove(messageKey(messageObject));
            }
        }
    }

    // ---- Messages ----

    /** Whether the message's text is filtered: incoming messages only, as the user reads them in the chat. */
    public static boolean appliesTo(MessageObject messageObject) {
        return messageObject != null && messageObject.messageOwner != null && messageObject.messageOwner.peer_id != null
            && !messageObject.isOut() && !messageObject.isSponsored() && messageObject.getDialogId() != 0
            && !messageObject.scheduled && messageObject.messageOwner.action == null;
    }

    /** Marks a text the chat's bans were applied to, so a second layout of the same text doesn't apply them again. */
    private static final class AppliedMark implements android.text.NoCopySpan {
    }

    /** What the bans did to one text of a message (its text or its caption). */
    public static final class Result {
        /** The bans the text contains, each once, in text order; also when the user chose to show the words. */
        public final List<WordBanRule> rules;
        /** Whether the words are hidden (covered or replaced); false after Show Word. */
        public final boolean hidden;
        /** The replaced words: {start in the shown text, end in it, start in the text before, end in it}, in text order. */
        final ArrayList<int[]> replaced = new ArrayList<>();
        /** The text before the bans, when they changed it. */
        CharSequence original;

        Result(List<WordBanRule> rules, boolean hidden) {
            this.rules = rules;
            this.hidden = hidden;
        }

        /**
         * An offset in the shown text as an offset in the text before the bans, as a quote takes it from the message:
         * inside a replacement, the start of the word for a start and its end for an end.
         */
        public int toOriginalOffset(int offset, boolean isEnd) {
            int delta = 0;
            for (int[] r : replaced) {
                if (offset <= r[0]) {
                    break;
                }
                if (offset < r[1]) {
                    return isEnd ? r[3] : r[2];
                }
                delta = r[3] - r[1];
            }
            return offset + delta;
        }

        public boolean hasReplacements() {
            return !replaced.isEmpty();
        }
    }

    /**
     * Applies the chat's bans to a text of the message about to be laid out: replaced words are swapped for the
     * replacement, censored words get a {@link WordBanSpan}. Returns the text to lay out, and stores what was found
     * in {@code messageObject.wordBanText} or {@code wordBanCaption}.
     */
    public static CharSequence apply(MessageObject messageObject, CharSequence text, boolean caption) {
        if (text == null || text.length() == 0) {
            return text;
        }
        if (text instanceof Spanned && ((Spanned) text).getSpans(0, text.length(), AppliedMark.class).length > 0) {
            return text;
        }
        Result result = null;
        try {
            if (appliesTo(messageObject)) {
                List<WordBanRule> chatRules = getRules(messageObject.currentAccount, messageObject.getDialogId());
                if (!chatRules.isEmpty()) {
                    List<WordBanMatcher.Match> matches = WordBanMatcher.matches(text, chatRules);
                    if (!matches.isEmpty()) {
                        boolean hidden = !isRevealed(messageObject);
                        result = new Result(WordBanMatcher.distinctRules(matches), hidden);
                        if (hidden) {
                            result.original = text;
                            text = hide(messageObject, text, matches, result);
                        }
                    }
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        if (caption) {
            messageObject.wordBanCaption = result;
        } else {
            messageObject.wordBanText = result;
        }
        return text;
    }

    /**
     * Puts the message's text back as it was before the bans, when it is about to be laid out again (another width or
     * text size): the message's entities are placed by their offsets in it, and the bans are then applied anew.
     */
    public static void restore(MessageObject messageObject) {
        final Result result = messageObject.wordBanText;
        final CharSequence text = messageObject.messageText;
        if (result != null && result.original != null && text instanceof Spanned
            && ((Spanned) text).getSpans(0, text.length(), AppliedMark.class).length > 0) {
            messageObject.messageText = result.original;
        }
    }

    /**
     * The message's text or caption before the bans, for a preview of it outside the bubble: styles are placed by
     * their offsets in it, and {@link #hideIn} then applies the bans once, as they are now.
     */
    public static CharSequence unfiltered(MessageObject messageObject, boolean caption) {
        final Result result = caption ? messageObject.wordBanCaption : messageObject.wordBanText;
        if (result != null && result.original != null) {
            return result.original;
        }
        return caption ? messageObject.caption : messageObject.messageText;
    }

    private static CharSequence hide(MessageObject messageObject, CharSequence text, List<WordBanMatcher.Match> matches, Result result) {
        // A copy: the caller may still use its text for something else.
        SpannableStringBuilder sb = new SpannableStringBuilder(text);
        long uptime = SystemClock.uptimeMillis();
        TextPaint paint = Theme.chat_msgTextPaint;
        // From the end, so the ranges before stay where they are while later words change length.
        ArrayList<int[]> replaced = new ArrayList<>();
        for (int i = matches.size() - 1; i >= 0; i--) {
            WordBanMatcher.Match match = matches.get(i);
            if (match.rule.mode == WordBanRule.MODE_REPLACE) {
                CharSequence replacement = match.rule.replacement;
                if (paint != null) {
                    replacement = Emoji.replaceEmoji(replacement, paint.getFontMetricsInt(), false);
                }
                // Spans only on the word: its style (bold, italic) goes to the replacement; a link or an emoji of the
                // word goes with it. Spans around the word stay around the replacement.
                Object[] spans = sb.getSpans(match.start, match.end, Object.class);
                ArrayList<Object> styles = new ArrayList<>();
                ArrayList<Integer> styleFlags = new ArrayList<>();
                for (Object span : spans) {
                    if (sb.getSpanStart(span) >= match.start && sb.getSpanEnd(span) <= match.end) {
                        if (span instanceof android.text.style.CharacterStyle && !(span instanceof android.text.style.ClickableSpan) && !(span instanceof android.text.style.ReplacementSpan)) {
                            styles.add(span);
                            styleFlags.add(sb.getSpanFlags(span));
                        }
                        sb.removeSpan(span);
                    }
                }
                sb.replace(match.start, match.end, replacement);
                if (replacement.length() > 0) {
                    for (int j = 0; j < styles.size(); j++) {
                        sb.setSpan(styles.get(j), match.start, match.start + replacement.length(), styleFlags.get(j));
                    }
                }
                replaced.add(0, new int[] {match.start, match.start + replacement.length(), match.start, match.end});
            } else if (sb.getSpans(match.start, match.end, WordBanSpan.class).length > 0) {
                continue;
            } else {
                long start = uptime;
                Long banned;
                synchronized (lock) {
                    banned = justBanned.get(messageObject.currentAccount + ":" + messageObject.getDialogId() + ":" + match.rule.key());
                }
                boolean press = banned != null && uptime - banned < 1500;
                if (press) {
                    animatingUntil = Math.max(animatingUntil, uptime + PRESS_DURATION + 50);
                }
                sb.setSpan(new WordBanSpan(press ? start : 0, match.start), match.start, match.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        // The replaced ranges, moved by the replacements before them.
        int delta = 0;
        for (int[] r : replaced) {
            int originalLength = r[3] - r[2];
            int shownLength = r[1] - r[0];
            r[0] += delta;
            r[1] += delta;
            delta += shownLength - originalLength;
            result.replaced.add(r);
        }
        sb.setSpan(new AppliedMark(), 0, sb.length(), Spannable.SPAN_INCLUSIVE_INCLUSIVE);
        return sb;
    }

    /**
     * The bans applied to a text shown outside the bubble (the chat list's preview, a reply's quote, the pinned
     * message): replaced words swapped, censored ones covered with the strip. The text itself when the message has
     * none, or after Show Word.
     */
    public static CharSequence hideIn(MessageObject messageObject, CharSequence text) {
        if (text == null || text.length() == 0 || !appliesTo(messageObject)) {
            return text;
        }
        try {
            List<WordBanRule> chatRules = getRules(messageObject.currentAccount, messageObject.getDialogId());
            if (chatRules.isEmpty() || isRevealed(messageObject)) {
                return text;
            }
            List<WordBanMatcher.Match> matches = WordBanMatcher.matches(text, chatRules);
            if (matches.isEmpty()) {
                return text;
            }
            return hide(messageObject, text, matches, new Result(Collections.emptyList(), true));
        } catch (Exception e) {
            FileLog.e(e);
            return text;
        }
    }

    /**
     * The bans applied to plain text (a notification): replaced words swapped, censored ones shown as blocks.
     * Only the part of {@code text} that is the message's own text is changed when it can be found, so a sender's
     * or chat's name stays as it is.
     */
    public static String hidePlain(MessageObject messageObject, String text) {
        if (TextUtils.isEmpty(text) || !appliesTo(messageObject)) {
            return text;
        }
        try {
            List<WordBanRule> chatRules = getRules(messageObject.currentAccount, messageObject.getDialogId());
            if (chatRules.isEmpty() || isRevealed(messageObject)) {
                return text;
            }
            int from = 0;
            int to = text.length();
            String own = messageObject.messageOwner.message;
            if (!TextUtils.isEmpty(own)) {
                int index = text.indexOf(own);
                if (index < 0 && own.length() > 20) {
                    // A notification may cut the text: look for its beginning.
                    index = text.indexOf(own.substring(0, 20));
                    if (index >= 0) {
                        to = text.length();
                    }
                } else if (index >= 0) {
                    to = index + own.length();
                }
                if (index >= 0) {
                    from = index;
                }
            }
            String part = text.substring(from, to);
            List<WordBanMatcher.Match> matches = WordBanMatcher.matches(part, chatRules);
            if (matches.isEmpty()) {
                return text;
            }
            StringBuilder sb = new StringBuilder(part);
            for (int i = matches.size() - 1; i >= 0; i--) {
                WordBanMatcher.Match match = matches.get(i);
                String with;
                if (match.rule.mode == WordBanRule.MODE_REPLACE) {
                    with = match.rule.replacement;
                } else {
                    int length = Math.max(2, Math.min(10, match.end - match.start));
                    StringBuilder blocks = new StringBuilder(length);
                    for (int j = 0; j < length; j++) {
                        blocks.append('\u2588');
                    }
                    with = blocks.toString();
                }
                sb.replace(match.start, match.end, with);
            }
            return text.substring(0, from) + sb + text.substring(to);
        } catch (Exception e) {
            FileLog.e(e);
            return text;
        }
    }

    /** Whether a ban of the chat could be in the message's text or caption as shown now (before laying it out again). */
    public static boolean mayMatch(MessageObject messageObject) {
        if (!appliesTo(messageObject)) {
            return false;
        }
        List<WordBanRule> chatRules = getRules(messageObject.currentAccount, messageObject.getDialogId());
        if (chatRules.isEmpty()) {
            return false;
        }
        return !WordBanMatcher.matches(messageObject.messageText, chatRules).isEmpty()
            || !WordBanMatcher.matches(messageObject.caption, chatRules).isEmpty();
    }

    /** Whether the message shows a banned word hidden (the time says "banned word"). */
    public static int hiddenCount(MessageObject messageObject) {
        if (messageObject == null) {
            return 0;
        }
        int count = 0;
        if (messageObject.wordBanText != null && messageObject.wordBanText.hidden) {
            count += messageObject.wordBanText.rules.size();
        }
        if (messageObject.wordBanCaption != null && messageObject.wordBanCaption.hidden) {
            count += messageObject.wordBanCaption.rules.size();
        }
        return count;
    }

    /** The bans in the message's text and caption, each once. */
    public static List<WordBanRule> rulesIn(MessageObject messageObject) {
        ArrayList<WordBanRule> list = new ArrayList<>();
        if (messageObject == null) {
            return list;
        }
        HashSet<String> seen = new HashSet<>();
        for (Result r : new Result[] {messageObject.wordBanText, messageObject.wordBanCaption}) {
            if (r == null) {
                continue;
            }
            for (WordBanRule rule : r.rules) {
                if (seen.add(rule.key())) {
                    list.add(rule);
                }
            }
        }
        return list;
    }

    public static boolean isHidden(MessageObject messageObject) {
        return messageObject != null && (messageObject.wordBanText != null && messageObject.wordBanText.hidden || messageObject.wordBanCaption != null && messageObject.wordBanCaption.hidden);
    }
}
