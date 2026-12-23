package org.telegram.ui.WordBan;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where a chat's banned words are in a text: whole words in any letter case and, for a ban with Similar Words on,
 * the word stretched ("deeeadline"), in other forms ("deadlines", "дедлайнами") and its beginning stretched
 * ("deadliii"). Plain Java, no Android: unit-tested.
 */
public final class WordBanMatcher {

    private WordBanMatcher() {
    }

    /** One banned word as a text contains it: {@code [start, end)} in UTF-16 units. */
    public static final class Match {
        public final WordBanRule rule;
        public final int start;
        public final int end;

        Match(WordBanRule rule, int start, int end) {
            this.rule = rule;
            this.start = start;
            this.end = end;
        }

        boolean intersects(int s, int e) {
            return start < e && s < end;
        }
    }

    // ---- Words ----

    private static boolean isTrimmed(int codePoint) {
        if (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)) {
            return true;
        }
        switch (Character.getType(codePoint)) {
            case Character.CONNECTOR_PUNCTUATION:
            case Character.DASH_PUNCTUATION:
            case Character.START_PUNCTUATION:
            case Character.END_PUNCTUATION:
            case Character.INITIAL_QUOTE_PUNCTUATION:
            case Character.FINAL_QUOTE_PUNCTUATION:
            case Character.OTHER_PUNCTUATION:
            case Character.MATH_SYMBOL:
            case Character.CURRENCY_SYMBOL:
            case Character.MODIFIER_SYMBOL:
            case Character.OTHER_SYMBOL:
            case Character.CONTROL:
            case Character.FORMAT:
                return true;
        }
        return false;
    }

    /** A word as a ban stores it: the selection without the spaces, punctuation and symbols around it. */
    public static String normalize(CharSequence text) {
        if (text == null) {
            return "";
        }
        String s = text.toString();
        int start = 0;
        int end = s.length();
        while (start < end) {
            int cp = s.codePointAt(start);
            if (!isTrimmed(cp)) {
                break;
            }
            start += Character.charCount(cp);
        }
        while (end > start) {
            int cp = s.codePointBefore(end);
            if (!isTrimmed(cp)) {
                break;
            }
            end -= Character.charCount(cp);
        }
        return s.substring(start, end);
    }

    /** What two spellings of a word share when they differ only in letter case ("Deadline", "DEADLINE", "straße", "STRASSE"). */
    public static String key(CharSequence word) {
        return fold(normalize(word));
    }

    static String fold(String s) {
        return s.toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT);
    }

    /** Whether a selection can be banned: something besides spaces and punctuation, and not too long. */
    public static boolean isBannable(CharSequence selection) {
        String word = normalize(selection);
        if (word.isEmpty() || word.length() > 64) {
            return false;
        }
        for (int i = 0; i < word.length(); ) {
            int cp = word.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    static boolean isWordChar(int codePoint) {
        if (codePoint == '_') {
            return true;
        }
        if (Character.isLetterOrDigit(codePoint)) {
            return true;
        }
        int type = Character.getType(codePoint);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK;
    }

    private static boolean isApostrophe(char c) {
        return c == '\'' || c == '\u2019';
    }

    static final class Token {
        final int start;
        final int end;
        final String folded;

        Token(int start, int end, String folded) {
            this.start = start;
            this.end = end;
            this.folded = folded;
        }
    }

    /** The words of a text: runs of letters, digits and "_", with an apostrophe inside a word kept ("Leo's"). */
    static List<Token> tokens(String text) {
        ArrayList<Token> result = new ArrayList<>();
        int n = text.length();
        int i = 0;
        while (i < n) {
            int cp = text.codePointAt(i);
            if (!isWordChar(cp)) {
                i += Character.charCount(cp);
                continue;
            }
            int start = i;
            boolean hasLetterOrDigit = false;
            while (i < n) {
                cp = text.codePointAt(i);
                if (isWordChar(cp)) {
                    hasLetterOrDigit |= Character.isLetterOrDigit(cp);
                    i += Character.charCount(cp);
                } else if (isApostrophe(text.charAt(i)) && i + 1 < n && i > start && isWordChar(text.codePointAt(i + 1))) {
                    i += 1;
                } else {
                    break;
                }
            }
            if (hasLetterOrDigit) {
                result.add(new Token(start, i, fold(text.substring(start, i))));
            }
        }
        return result;
    }

    // ---- Similar words ----

    /** Endings a form can add to a stem, Russian and English ("дедлайнами", "deadlines"). */
    private static final Set<String> FORM_ENDINGS = new HashSet<>(Arrays.asList(
        "s", "es", "ed", "d", "ing", "er", "ers", "'s", "\u2019s",
        "а", "я", "ы", "и", "у", "ю", "е", "о", "ь", "й",
        "ом", "ем", "ём", "ой", "ей", "ам", "ям", "ах", "ях", "ов", "ев", "ёв", "ую", "юю", "ая", "яя", "ое", "ее", "ые", "ие", "ий", "ый",
        "ами", "ями", "ого", "его", "ому", "ему", "ыми", "ими", "ых", "их", "ым", "им", "ик", "ка", "ки", "ке", "ку", "кой", "чик"
    ));
    private static final String VOWELS = "aeiouyаеёиоуыэюя";

    private static boolean isVowel(int cp) {
        return VOWELS.indexOf(Character.toLowerCase(cp)) >= 0;
    }

    /** The word with each run of one repeated letter cut to one: "йоооу" → "йоу". */
    static String collapseRuns(String word) {
        StringBuilder sb = new StringBuilder(word.length());
        int previous = -1;
        for (int i = 0; i < word.length(); ) {
            int cp = word.codePointAt(i);
            if (cp != previous) {
                sb.appendCodePoint(cp);
            }
            previous = cp;
            i += Character.charCount(cp);
        }
        return sb.toString();
    }

    static int codePointLength(String s) {
        return s.codePointCount(0, s.length());
    }

    private static boolean endsInStretch(String word, int atLeast) {
        if (word.isEmpty()) {
            return false;
        }
        int last = word.codePointBefore(word.length());
        int count = 0;
        for (int i = word.length(); i > 0; ) {
            int cp = word.codePointBefore(i);
            if (cp != last) {
                break;
            }
            count++;
            i -= Character.charCount(cp);
        }
        return count >= atLeast;
    }

    /**
     * Whether {@code token} is {@code word}, as it is or stretched: the same letters in the same order, each as many
     * times as in the word or, stretched, at least three times. Twice is not a stretch: "good" isn't "god".
     */
    static boolean isStretched(String token, String word) {
        int i = 0;
        int j = 0;
        while (i < token.length() && j < word.length()) {
            int cp = word.codePointAt(j);
            if (token.codePointAt(i) != cp) {
                return false;
            }
            int inToken = 0;
            while (i < token.length() && token.codePointAt(i) == cp) {
                inToken++;
                i += Character.charCount(cp);
            }
            int inWord = 0;
            while (j < word.length() && word.codePointAt(j) == cp) {
                inWord++;
                j += Character.charCount(cp);
            }
            if (inToken != inWord && (inToken < 3 || inToken < inWord)) {
                return false;
            }
        }
        return i == token.length() && j == word.length();
    }

    /** Whether {@code token} is a form of {@code word}: it, or it without its last vowel, with a known ending. */
    private static boolean isForm(String token, String word, String stem) {
        for (String ending : FORM_ENDINGS) {
            if (token.length() <= ending.length() || !token.endsWith(ending)) {
                continue;
            }
            String base = token.substring(0, token.length() - ending.length());
            char first = ending.charAt(0);
            boolean latinVowel = first == 'e' || first == 'i';
            // "d" only after "e" ("baked"): "card" isn't a form of "car".
            if ((!ending.equals("d") || word.endsWith("e")) && isStretched(base, word)) {
                return true;
            }
            // "banned", "stopping": the last letter doubled before the ending.
            if (latinVowel && !ending.equals("es") && !isVowel(word.codePointBefore(word.length()))
                && isStretched(base, word + new String(Character.toChars(word.codePointBefore(word.length()))))) {
                return true;
            }
            // Without its last vowel, only before an ending that takes its place: "baking", not "cars" for "care".
            if (stem != null && (latinVowel || first > 0x7F && first != '\u2019') && isStretched(base, stem)) {
                return true;
            }
        }
        return false;
    }

    /** What a banned word matches with Similar Words on. */
    static final class SimilarPattern {
        final String key;
        final String collapsed;
        /** The word without its last vowel, "ь" or "й"; null when it has none or is short. */
        final String stem;
        final int collapsedLength;

        SimilarPattern(String word) {
            key = key(word);
            collapsed = collapseRuns(key);
            collapsedLength = codePointLength(collapsed);
            String s = null;
            if (collapsedLength >= 4) {
                int last = key.codePointBefore(key.length());
                if (isVowel(last) || last == 'ь' || last == 'й') {
                    s = key.substring(0, key.length() - Character.charCount(last));
                }
            }
            stem = s;
        }

        /** Whether a word of a message (folded) is the banned word, a form of it, or it stretched, cut short, or both. */
        boolean matches(String token) {
            if (key.isEmpty()) {
                return false;
            }
            // 1. The word, or its letters stretched: "deeeadline", "yooou".
            if (isStretched(token, key)) {
                return true;
            }
            // 2. Forms: a known ending ("deadlines", "дедлайнами"), its last letter stretched or not ("deadlinesss").
            if (isForm(token, key, stem)) {
                return true;
            }
            if (endsInStretch(token, 3)) {
                int last = token.codePointBefore(token.length());
                int end = token.length();
                while (end > 0 && token.codePointBefore(end) == last) {
                    end -= Character.charCount(last);
                }
                if (isForm(token.substring(0, end) + new String(Character.toChars(last)), key, stem)) {
                    return true;
                }
            }
            String collapsedToken = collapseRuns(token);
            // 3. The beginning, at least 2 letters and two thirds of the word, its last letter stretched: "deadliii".
            int minimum = Math.max(2, (int) Math.ceil(collapsedLength * 2.0 / 3.0));
            int tokenLength = codePointLength(collapsedToken);
            return tokenLength >= minimum && tokenLength < collapsedLength && collapsed.startsWith(collapsedToken) && endsInStretch(token, 3);
        }
    }

    // ---- Matching ----

    private static boolean wordCharBefore(String text, int index) {
        return index > 0 && isWordChar(text.codePointBefore(index));
    }

    private static boolean wordCharAfter(String text, int index) {
        return index < text.length() && isWordChar(text.codePointAt(index));
    }

    private static boolean overlaps(List<Match> matches, int start, int end) {
        for (int i = 0; i < matches.size(); i++) {
            if (matches.get(i).intersects(start, end)) {
                return true;
            }
        }
        return false;
    }

    /** The banned words in {@code text}, in text order; never overlapping. */
    public static List<Match> matches(CharSequence charSequence, List<WordBanRule> rules) {
        if (charSequence == null || charSequence.length() == 0 || rules == null || rules.isEmpty()) {
            return Collections.emptyList();
        }
        String text = charSequence.toString();
        ArrayList<Match> result = new ArrayList<>();
        List<Token> tokens = null;
        for (WordBanRule rule : rules) {
            if (!rule.similar) {
                continue;
            }
            if (tokens == null) {
                tokens = tokens(text);
            }
            SimilarPattern pattern = new SimilarPattern(rule.word);
            for (Token token : tokens) {
                if (pattern.matches(token.folded) && !overlaps(result, token.start, token.end)) {
                    result.add(new Match(rule, token.start, token.end));
                }
            }
        }
        for (WordBanRule rule : rules) {
            String word = normalize(rule.word);
            if (word.isEmpty()) {
                continue;
            }
            Matcher m = Pattern.compile(Pattern.quote(word), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text);
            int from = 0;
            while (from < text.length() && m.find(from)) {
                int start = m.start();
                int end = m.end();
                from = start + 1;
                if (end == start || wordCharBefore(text, start) || wordCharAfter(text, end)) {
                    continue;
                }
                if (!overlaps(result, start, end)) {
                    result.add(new Match(rule, start, end));
                }
            }
        }
        Collections.sort(result, (a, b) -> Integer.compare(a.start, b.start));
        return result;
    }

    /** The bans behind {@code matches}, each once, in text order. */
    public static List<WordBanRule> distinctRules(List<Match> matches) {
        ArrayList<WordBanRule> rules = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (Match match : matches) {
            if (seen.add(key(match.rule.word))) {
                rules.add(match.rule);
            }
        }
        return rules;
    }

    /** Examples of what Similar Words also catches, from the word as typed: {stretched, form, shortened}. */
    public static String[] similarExamples(String word) {
        int[] cps = word.codePoints().toArray();
        if (cps.length == 0) {
            return new String[] {"", "", ""};
        }
        // Stretched: the first vowel three times; without one, the last letter.
        StringBuilder stretched = new StringBuilder();
        int vowelIndex = -1;
        for (int i = 0; i < cps.length; i++) {
            // "y" only when there is no other vowel: "Yooo" for "Yo", not "YYYo".
            if (isVowel(cps[i]) && Character.toLowerCase(cps[i]) != 'y') {
                vowelIndex = i;
                break;
            }
        }
        for (int i = 0; vowelIndex < 0 && i < cps.length; i++) {
            if (isVowel(cps[i])) {
                vowelIndex = i;
            }
        }
        for (int i = 0; i < cps.length; i++) {
            stretched.appendCodePoint(cps[i]);
            if (i == vowelIndex) {
                stretched.appendCodePoint(cps[i]).appendCodePoint(cps[i]);
            }
        }
        if (vowelIndex < 0) {
            stretched.appendCodePoint(cps[cps.length - 1]).appendCodePoint(cps[cps.length - 1]);
        }
        // Form: a plural-like ending in the word's script.
        boolean cyrillic = false;
        for (int cp : cps) {
            if (cp >= 0x0400 && cp <= 0x04FF) {
                cyrillic = true;
                break;
            }
        }
        boolean upper = cps.length > 1 && word.equals(word.toUpperCase(Locale.ROOT));
        int last = Character.toLowerCase(cps[cps.length - 1]);
        String withoutLast = new String(cps, 0, cps.length - 1);
        String form;
        if (cyrillic) {
            if (last == 'а') {
                form = withoutLast + "ы";
            } else if (last == 'я' || last == 'ь' || last == 'й') {
                form = withoutLast + "и";
            } else if (last == 'о') {
                form = withoutLast + "а";
            } else if (last == 'е') {
                form = withoutLast + "я";
            } else if (isVowel(last)) {
                form = word + "ка";
            } else {
                form = word + "ы";
            }
        } else {
            form = (last == 's' || last == 'x' || last == 'z' || last == 'h') ? word + "es" : word + "s";
        }
        if (upper) {
            form = form.toUpperCase(Locale.ROOT);
        }
        // Shortened: the beginning, two thirds of the word, its last letter stretched.
        int[] collapsed = collapseRuns(word).codePoints().toArray();
        int length = Math.min(collapsed.length, Math.max(2, (int) Math.ceil(collapsed.length * 2.0 / 3.0)));
        if (length == collapsed.length && length > 2) {
            length--;
        }
        StringBuilder shortened = new StringBuilder(new String(collapsed, 0, length));
        int lastOfPrefix = collapsed[length - 1];
        shortened.appendCodePoint(lastOfPrefix).appendCodePoint(lastOfPrefix);
        return new String[] {stretched.toString(), form, shortened.toString()};
    }
}
