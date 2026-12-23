package org.telegram.ui.WordBan;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class WordBanMatcherTest {

    private static WordBanRule rule(String word, boolean similar) {
        return new WordBanRule(word, WordBanRule.MODE_CENSOR, null, 0, 0, similar);
    }

    private static List<String> found(String text, WordBanRule... rules) {
        List<String> words = new ArrayList<>();
        List<WordBanRule> list = new ArrayList<>();
        Collections.addAll(list, rules);
        for (WordBanMatcher.Match m : WordBanMatcher.matches(text, list)) {
            words.add(text.substring(m.start, m.end));
        }
        return words;
    }

    private static List<String> list(String... s) {
        List<String> l = new ArrayList<>();
        Collections.addAll(l, s);
        return l;
    }

    @Test
    public void normalizeTrimsPunctuationAndSpaces() {
        assertEquals("deadline", WordBanMatcher.normalize("  «deadline!», "));
        assertEquals("Leo's", WordBanMatcher.normalize("Leo's"));
        assertEquals("", WordBanMatcher.normalize(" ?! "));
        assertFalse(WordBanMatcher.isBannable(" ... "));
        assertTrue(WordBanMatcher.isBannable("deadline,"));
    }

    @Test
    public void keyIgnoresCase() {
        assertEquals(WordBanMatcher.key("deadline"), WordBanMatcher.key("DeAdLiNe"));
        assertEquals(WordBanMatcher.key("straße"), WordBanMatcher.key("STRASSE"));
        assertEquals(WordBanMatcher.key("Дедлайн"), WordBanMatcher.key("ДЕДЛАЙН"));
    }

    @Test
    public void exactMatchesWholeWordsInAnyCase() {
        assertEquals(list("Deadline", "DEADLINE", "deadline"),
            found("Deadline moved. DEADLINE! deadlines? deadline_x xdeadline, deadline.", rule("deadline", false)));
    }

    @Test
    public void phrasesMatch() {
        assertEquals(list("Good Morning"), found("Good Morning, team", rule("good morning", false)));
    }

    @Test
    public void similarCatchesStretchedFormsAndShortened() {
        WordBanRule r = rule("deadline", true);
        assertEquals(list("deeeadline", "deadlines", "Deadliiine", "deadliii"),
            found("deeeadline, deadlines and Deadliiine, deadliii", r));
        // Not a word that only starts the same way without a stretch.
        assertEquals(list(), found("dead deadl", r));
    }

    @Test
    public void similarLeavesOtherWordsAlone() {
        assertEquals(list(), found("a good card, too", rule("god", true), rule("car", true), rule("tom", true)));
        assertEquals(list(), found("god bless", rule("good", true)));
        assertEquals(list(), found("two cars", rule("care", true)));
    }

    @Test
    public void similarEnglishForms() {
        assertEquals(list("gods", "GOOOOD"), found("gods GOOOOD", rule("god", true), rule("good", true)));
        assertEquals(list("banned", "banning", "bans"), found("banned banning bans band", rule("ban", true)));
        assertEquals(list("baked", "baking", "bakes"), found("baked baking bakes", rule("bake", true)));
        assertEquals(list("deadlinesss"), found("deadlinesss", rule("deadline", true)));
    }

    @Test
    public void similarRussian() {
        WordBanRule r = rule("дедлайн", true);
        assertEquals(list("дедлайнами", "Дедлайны", "дедлааайн"), found("дедлайнами! Дедлайны, дедлааайн", r));
        WordBanRule work = rule("работа", true);
        assertEquals(list("работы", "работой"), found("нет работы, с работой", work));
        WordBanRule yo = rule("Йоу", true);
        assertEquals(list("Йоооу", "Йооо"), found("Йоооу Йооо Йо", yo));
    }

    @Test
    public void matchesDoNotOverlap() {
        List<WordBanMatcher.Match> m = WordBanMatcher.matches("deadline deadline", list2(rule("deadline", true), rule("deadline", false)));
        assertEquals(2, m.size());
        assertTrue(m.get(0).end <= m.get(1).start);
    }

    private static List<WordBanRule> list2(WordBanRule... r) {
        List<WordBanRule> l = new ArrayList<>();
        Collections.addAll(l, r);
        return l;
    }

    @Test
    public void examples() {
        assertArrayEquals(new String[] {"deeeadline", "deadlines", "deadliii"}, WordBanMatcher.similarExamples("deadline"));
        String[] ru = WordBanMatcher.similarExamples("работа");
        assertEquals("работы", ru[1]);
        String[] yo = WordBanMatcher.similarExamples("Yo");
        assertEquals("Yooo", yo[0]);
        assertEquals("Yos", yo[1]);
        assertEquals("Yooo", yo[2]);
    }

    @Test
    public void expiry() {
        WordBanRule r = WordBanRule.create(" deadline! ", WordBanRule.MODE_REPLACE, "fun", 86400, false, 1000);
        assertEquals("deadline", r.word);
        assertTrue(r.isActive(1000 + 86399));
        assertFalse(r.isActive(1000 + 86400));
        assertTrue(WordBanRule.create("x", WordBanRule.MODE_CENSOR, null, 0, false, 1000).isActive(Long.MAX_VALUE));
    }
}
