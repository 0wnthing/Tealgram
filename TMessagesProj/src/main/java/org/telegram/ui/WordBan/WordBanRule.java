package org.telegram.ui.WordBan;

/** One banned word in one chat. Plain Java, no Android. */
public final class WordBanRule {

    /** Covered with a strip, as a censor would. */
    public static final int MODE_CENSOR = 1;
    /** Shown as the user's own text or emoji. */
    public static final int MODE_REPLACE = 2;

    /** How long a ban lasts, in seconds, as the duration menu offers it; 0 is forever. */
    public static final int[] DURATIONS = {
        86400,      // 1 day
        604800,     // 1 week
        2592000,    // 1 month
        7776000,    // 3 months
        15552000,   // 6 months
        31536000,   // 1 year
        0           // forever
    };
    public static final int DEFAULT_DURATION = 604800;

    public final String word;
    public final int mode;
    /** MODE_REPLACE: what shows instead of the word. */
    public final String replacement;
    /** The duration picked, seconds; 0: forever. */
    public final int duration;
    /** Unix time (seconds) the ban ends; 0: never. */
    public final long expiresAt;
    /** Similar Words: also forms of the word, the word stretched, and its beginning stretched. */
    public final boolean similar;

    public WordBanRule(String word, int mode, String replacement, int duration, long expiresAt, boolean similar) {
        this.word = word;
        this.mode = mode;
        this.replacement = replacement == null ? "" : replacement;
        this.duration = duration;
        this.expiresAt = expiresAt;
        this.similar = similar;
    }

    public static WordBanRule create(String word, int mode, String replacement, int duration, boolean similar, long now) {
        return new WordBanRule(WordBanMatcher.normalize(word), mode, replacement, duration, duration == 0 ? 0 : now + duration, similar);
    }

    public boolean isActive(long now) {
        return expiresAt == 0 || expiresAt > now;
    }

    public String key() {
        return WordBanMatcher.key(word);
    }
}
