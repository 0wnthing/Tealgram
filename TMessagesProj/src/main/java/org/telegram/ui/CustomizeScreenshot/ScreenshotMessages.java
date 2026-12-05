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

import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.TextStyleSpan;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;

/**
 * The messages of a screenshot: copies of the chat's messages (the chat's own are never changed), in units (one
 * message, or one album), oldest first, each with its pinned edges and whether it is hidden, and the cuts made in
 * their texts.
 * <p>
 * A cut is a spoiler on the copy's displayed text ({@link MessageObject#messageText} or {@link MessageObject#caption}):
 * the bubble keeps its size, the words under it are never drawn (a spoiler's text is drawn transparent and its custom
 * emoji are skipped), and the dust is drawn in their place.
 */
public class ScreenshotMessages {

    /** A message or an album of the screenshot. */
    public static class Unit {
        /** The copies, in the order of the chat's own group (for an album) or the one message. */
        public final ArrayList<MessageObject> messages = new ArrayList<>();
        /** The album's group of copies, or null. */
        public MessageObject.GroupedMessages group;
        /** The pinned edges the chat drew for it: joined to the message above it, or below it, in the chat. */
        public boolean chatPinnedTop, chatPinnedBottom;
        public boolean hidden;
        /** Its edges now, among the messages that are left. */
        public boolean pinnedTop, pinnedBottom;

        public int getDate() {
            return messages.isEmpty() ? 0 : messages.get(0).messageOwner.date;
        }

        public boolean isOut() {
            return !messages.isEmpty() && messages.get(0).isOutOwner();
        }
    }

    /** The spoiler of a cut: told apart from the message's own spoilers, which are never removed. */
    public static class CutSpan extends TextStyleSpan {
        public CutSpan() {
            super(cutRun());
        }

        private static TextStyleRun cutRun() {
            final TextStyleRun run = new TextStyleRun();
            run.flags |= FLAG_STYLE_SPOILER;
            return run;
        }
    }

    public static final int TEXT_MESSAGE = 0;
    public static final int TEXT_CAPTION = 1;

    /** Oldest first. */
    public final ArrayList<Unit> units = new ArrayList<>();
    /** The messages of the units that are shown, newest first, as the list lays them out (bottom up). */
    public final ArrayList<MessageObject> items = new ArrayList<>();

    private final HashMap<MessageObject, Unit> unitOf = new HashMap<>();
    private final HashMap<MessageObject, int[]> textCuts = new HashMap<>();
    private final HashMap<MessageObject, int[]> captionCuts = new HashMap<>();

    /**
     * The chat's messages for the screenshot.
     *
     * @param originals    the messages, any order; an album's messages all present
     * @param chatOrder    the chat's own messages, newest first: the screenshot keeps their order
     * @param groupOf      the chat's group of a message, or null
     * @param pinnedTop    whether the chat drew the message joined to the one above it (by message), or null if unknown
     * @param pinnedBottom the same, to the one below it
     */
    public static ScreenshotMessages create(int account, List<MessageObject> originals, List<MessageObject> chatOrder, GroupResolver groupOf, HashMap<MessageObject, Boolean> pinnedTop, HashMap<MessageObject, Boolean> pinnedBottom) {
        final ScreenshotMessages result = new ScreenshotMessages();
        final ArrayList<MessageObject> sorted = new ArrayList<>(originals);
        final HashMap<MessageObject, Integer> index = new HashMap<>();
        for (int i = 0; i < chatOrder.size(); i++) {
            index.put(chatOrder.get(i), i);
        }
        // oldest first: the chat's list is newest first; anything not found there goes by date and id
        java.util.Collections.sort(sorted, (a, b) -> {
            final Integer ia = index.get(a), ib = index.get(b);
            if (ia != null && ib != null) {
                return Integer.compare(ib, ia);
            }
            if (a.messageOwner.date != b.messageOwner.date) {
                return Integer.compare(a.messageOwner.date, b.messageOwner.date);
            }
            return Integer.compare(a.getId(), b.getId());
        });

        final HashMap<MessageObject.GroupedMessages, Unit> groupUnits = new HashMap<>();
        final HashMap<MessageObject, MessageObject> copyOf = new HashMap<>();
        for (MessageObject original : sorted) {
            final MessageObject copy = copy(account, original);
            if (copy == null) {
                continue;
            }
            copyOf.put(original, copy);
            final MessageObject.GroupedMessages group = groupOf.get(original);
            Unit unit = group != null ? groupUnits.get(group) : null;
            if (unit == null) {
                unit = new Unit();
                result.units.add(unit);
                if (group != null) {
                    groupUnits.put(group, unit);
                }
            }
            result.unitOf.put(copy, unit);
            final Boolean top = pinnedTop.get(original), bottom = pinnedBottom.get(original);
            if (group == null) {
                unit.messages.add(copy);
                unit.chatPinnedTop = top != null && top;
                unit.chatPinnedBottom = bottom != null && bottom;
            } else {
                final MessageObject.GroupedMessagePosition position = group.getPosition(original);
                if (position != null) {
                    if ((position.flags & MessageObject.POSITION_FLAG_TOP) != 0 && top != null && top) {
                        unit.chatPinnedTop = true;
                    }
                    if ((position.flags & MessageObject.POSITION_FLAG_BOTTOM) != 0 && bottom != null && bottom) {
                        unit.chatPinnedBottom = true;
                    }
                }
            }
        }
        // albums: their copies in the chat's group order, laid out again as the chat did
        for (java.util.Map.Entry<MessageObject.GroupedMessages, Unit> entry : groupUnits.entrySet()) {
            final MessageObject.GroupedMessages group = entry.getKey();
            final Unit unit = entry.getValue();
            final MessageObject.GroupedMessages copyGroup = new MessageObject.GroupedMessages();
            copyGroup.groupId = group.groupId;
            copyGroup.reversed = group.reversed;
            for (MessageObject original : group.messages) {
                final MessageObject copy = copyOf.get(original);
                if (copy != null) {
                    copyGroup.messages.add(copy);
                    unit.messages.add(copy);
                }
            }
            copyGroup.calculate();
            if (copyGroup.messages.size() > 1 && !copyGroup.posArray.isEmpty()) {
                unit.group = copyGroup;
            }
        }
        // a unit made of a lone message of an album the chat only had part of is a plain message
        for (int i = result.units.size() - 1; i >= 0; i--) {
            if (result.units.get(i).messages.isEmpty()) {
                result.units.remove(i);
            }
        }
        result.update();
        return result;
    }

    public interface GroupResolver {
        MessageObject.GroupedMessages get(MessageObject message);
    }

    /** A copy of the chat's message that can be laid out, cut and drawn without touching the chat's own. */
    static MessageObject copy(int account, MessageObject original) {
        TLRPC.Message message = null;
        try {
            message = TLObject.deepCopy(original.messageOwner, TLRPC.Message::TLdeserialize);
        } catch (Throwable e) {
            FileLog.e(e);
        }
        if (message == null) {
            // the chat's own message, read only: a copy that can't be made shares it, its text is still the copy's own
            message = original.messageOwner;
        } else {
            final TLRPC.Message src = original.messageOwner;
            message.dialog_id = src.dialog_id;
            message.send_state = src.send_state;
            message.attachPath = src.attachPath;
            message.params = src.params;
            message.random_id = src.random_id;
            message.local_id = src.local_id;
            message.ttl = src.ttl;
            message.replyMessage = src.replyMessage;
            message.replyStory = src.replyStory;
            message.isThreadMessage = src.isThreadMessage;
            message.voiceTranscription = src.voiceTranscription;
            message.voiceTranscriptionOpen = src.voiceTranscriptionOpen;
            message.voiceTranscriptionFinal = src.voiceTranscriptionFinal;
            message.voiceTranscriptionRated = src.voiceTranscriptionRated;
            message.voiceTranscriptionForce = src.voiceTranscriptionForce;
            message.voiceTranscriptionId = src.voiceTranscriptionId;
            message.voiceTranscriptionLocal = src.voiceTranscriptionLocal;
            message.voiceTranscriptionWords = src.voiceTranscriptionWords;
            message.originalLanguage = src.originalLanguage;
            message.translatedToLanguage = src.translatedToLanguage;
            message.translatedText = src.translatedText;
            message.translatedRichMessage = src.translatedRichMessage;
            message.translatedVoiceTranscription = src.translatedVoiceTranscription;
            message.translatedPoll = src.translatedPoll;
            message.summarizedOpen = src.summarizedOpen;
            message.summaryText = src.summaryText;
            message.translatedSummaryLanguage = src.translatedSummaryLanguage;
            message.translatedSummaryText = src.translatedSummaryText;
            message.stickerVerified = src.stickerVerified;
        }
        message.premiumEffectWasPlayed = true;
        try {
            final MessageObject copy = new MessageObject(account, message, original.replyMessageObject, true, true);
            copy.preview = true;
            copy.isSpoilersRevealed = false;
            return copy;
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        }
    }

    public Unit getUnit(MessageObject message) {
        return unitOf.get(message);
    }

    public MessageObject.GroupedMessages getGroup(MessageObject message) {
        final Unit unit = unitOf.get(message);
        return unit != null ? unit.group : null;
    }

    public int getShownCount() {
        int count = 0;
        for (Unit unit : units) {
            if (!unit.hidden) {
                count += unit.messages.size();
            }
        }
        return count;
    }

    public int getShownUnitCount() {
        int count = 0;
        for (Unit unit : units) {
            if (!unit.hidden) {
                count++;
            }
        }
        return count;
    }

    /** The oldest message shown: its date goes on the pill at the top. */
    public MessageObject getFirstShown() {
        for (Unit unit : units) {
            if (!unit.hidden && !unit.messages.isEmpty()) {
                return unit.messages.get(0);
            }
        }
        return null;
    }

    /** Lays out the shown units again: the list's items, and each unit's edges among its new neighbours. */
    public void update() {
        items.clear();
        Unit older = null;
        int olderIndex = -1;
        for (int i = 0; i < units.size(); i++) {
            final Unit unit = units.get(i);
            if (unit.hidden) {
                continue;
            }
            unit.pinnedTop = older != null && joined(olderIndex, i);
            unit.pinnedBottom = false;
            if (older != null) {
                older.pinnedBottom = unit.pinnedTop;
            }
            older = unit;
            olderIndex = i;
        }
        for (int i = units.size() - 1; i >= 0; i--) {
            final Unit unit = units.get(i);
            if (unit.hidden) {
                continue;
            }
            if (unit.group != null) {
                // the chat's list holds an album's messages in reverse of the group's order, unless it is reversed
                if (unit.group.reversed) {
                    items.addAll(unit.group.messages);
                } else {
                    for (int k = unit.group.messages.size() - 1; k >= 0; k--) {
                        items.add(unit.group.messages.get(k));
                    }
                }
            } else {
                items.addAll(unit.messages);
            }
        }
    }

    /**
     * Whether the shown units at {@code olderIndex} and {@code newerIndex} are drawn joined: the chat joined each of
     * them to the next all the way, through any hidden in between, and they are close enough in time to be joined on
     * their own.
     */
    private boolean joined(int olderIndex, int newerIndex) {
        if (!units.get(olderIndex).chatPinnedBottom || !units.get(newerIndex).chatPinnedTop) {
            return false;
        }
        for (int k = olderIndex + 1; k < newerIndex; k++) {
            final Unit between = units.get(k);
            if (!between.chatPinnedTop || !between.chatPinnedBottom) {
                return false;
            }
        }
        final int a = units.get(olderIndex).getDate(), b = units.get(newerIndex).getDate();
        return Math.abs(a - b) <= 5 * 60 && sameDay(a, b);
    }

    private static boolean sameDay(int a, int b) {
        final Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(a * 1000L);
        final int dayA = calendar.get(Calendar.DAY_OF_YEAR), yearA = calendar.get(Calendar.YEAR);
        calendar.setTimeInMillis(b * 1000L);
        return dayA == calendar.get(Calendar.DAY_OF_YEAR) && yearA == calendar.get(Calendar.YEAR);
    }

    /** The edges a message's cell is drawn with: an album's inner edges stay joined. */
    public boolean isPinnedTop(MessageObject message) {
        final Unit unit = unitOf.get(message);
        if (unit == null) {
            return false;
        }
        if (unit.group != null) {
            final MessageObject.GroupedMessagePosition position = unit.group.getPosition(message);
            if (position != null && (position.flags & MessageObject.POSITION_FLAG_TOP) == 0) {
                return true;
            }
        }
        return unit.pinnedTop;
    }

    public boolean isPinnedBottom(MessageObject message) {
        final Unit unit = unitOf.get(message);
        if (unit == null) {
            return false;
        }
        if (unit.group != null) {
            final MessageObject.GroupedMessagePosition position = unit.group.getPosition(message);
            if (position != null && (position.flags & MessageObject.POSITION_FLAG_BOTTOM) == 0) {
                return true;
            }
        }
        return unit.pinnedBottom;
    }

    // ---- cuts ----

    /**
     * Cuts the text from {@code start} to {@code end} of a message's text or caption, or puts it back if all of it is
     * already cut. Returns false if nothing changed.
     */
    public boolean toggleCut(MessageObject message, int which, int start, int end) {
        final CharSequence text = which == TEXT_CAPTION ? message.caption : message.messageText;
        if (text == null || start < 0 || end > text.length() || start >= end) {
            return false;
        }
        final HashMap<MessageObject, int[]> map = which == TEXT_CAPTION ? captionCuts : textCuts;
        int[] ranges = map.get(message);
        if (ranges == null) {
            ranges = ScreenshotCuts.EMPTY;
        }
        // whitespace at the ends of a selection is left as it is: the dust covers words, not the gaps around them
        while (start < end && Character.isWhitespace(text.charAt(start))) {
            start++;
        }
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        if (start >= end) {
            return false;
        }
        final int[] newRanges = ScreenshotCuts.clamp(ScreenshotCuts.toggle(ranges, start, end), text.length());
        if (java.util.Arrays.equals(newRanges, ranges)) {
            return false;
        }
        map.put(message, newRanges);
        applyCuts(message, which);
        return true;
    }

    public boolean isCut(MessageObject message, int which, int start, int end) {
        final int[] ranges = (which == TEXT_CAPTION ? captionCuts : textCuts).get(message);
        return ranges != null && ScreenshotCuts.covers(ranges, start, end);
    }

    public boolean hasCuts() {
        for (int[] ranges : textCuts.values()) {
            if (!ScreenshotCuts.isEmpty(ranges)) return true;
        }
        for (int[] ranges : captionCuts.values()) {
            if (!ScreenshotCuts.isEmpty(ranges)) return true;
        }
        return false;
    }

    /** Puts the cuts back on a message's text after its text was made again (a new layout drops nothing, a caption does). */
    public void reapplyCuts(MessageObject message) {
        if (captionCuts.containsKey(message)) {
            applyCuts(message, TEXT_CAPTION);
        }
        if (textCuts.containsKey(message)) {
            applyCuts(message, TEXT_MESSAGE);
        }
    }

    private void applyCuts(MessageObject message, int which) {
        final int[] ranges = (which == TEXT_CAPTION ? captionCuts : textCuts).get(message);
        CharSequence text = which == TEXT_CAPTION ? message.caption : message.messageText;
        if (text == null) {
            return;
        }
        final Spannable spannable;
        if (text instanceof Spannable) {
            spannable = (Spannable) text;
        } else {
            spannable = new SpannableStringBuilder(text);
        }
        final CutSpan[] old = spannable.getSpans(0, spannable.length(), CutSpan.class);
        for (CutSpan span : old) {
            spannable.removeSpan(span);
        }
        if (ranges != null) {
            final int[] clamped = ScreenshotCuts.clamp(ranges, spannable.length());
            for (int i = 0; i + 1 < clamped.length; i += 2) {
                spannable.setSpan(new CutSpan(), clamped[i], clamped[i + 1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        if (which == TEXT_CAPTION) {
            message.caption = spannable;
        } else {
            message.messageText = spannable;
            relayout(message);
        }
        message.forceUpdate = true;
    }

    /**
     * Lays a message's text out again, now: a text message's caption is made again with it, and gets its cuts back
     * (a layout made later by the cell would drop them).
     */
    public void relayout(MessageObject message) {
        message.resetLayout();
        try {
            message.checkLayout();
        } catch (Exception e) {
            FileLog.e(e);
        }
        if (captionCuts.containsKey(message)) {
            applyCuts(message, TEXT_CAPTION);
        }
        message.forceUpdate = true;
    }

    /** Whether {@code text} (a cell's laid out text) is the text of a message's text or caption. */
    public static boolean isSameText(CharSequence laidOut, CharSequence text) {
        return laidOut != null && text != null && TextUtils.equals(laidOut.toString(), text.toString());
    }
}
