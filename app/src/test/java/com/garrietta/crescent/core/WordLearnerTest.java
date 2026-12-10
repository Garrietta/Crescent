package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

/**
 * Everyday typing is labelled by the finished word: survivors are aim samples,
 * autocorrected letters are misses for the key meant, and anything the taps can't
 * account for teaches nothing.
 */
public final class WordLearnerTest {
    private long now = 1000;

    private WordLearner.Tap tap(char c) {
        now += 180;
        return new WordLearner.Tap("k_" + c, c, c, 0, 1.0, 0.5, now);
    }

    private List<WordLearner.Sample> type(WordLearner l, String w) {
        List<WordLearner.Sample> out = null;
        for (char c : w.toCharArray()) {
            List<WordLearner.Sample> s = l.letter(tap(c));
            if (out == null) out = s;
        }
        return out;
    }

    @Test
    public void aWordTypedRightTeachesEveryTap() {
        WordLearner l = new WordLearner();
        type(l, "hello");
        l.commit("hello", "hello", true);
        List<WordLearner.Sample> s = l.flush();
        assertEquals(5, s.size());
        for (WordLearner.Sample x : s) {
            assertFalse(x.miss);
            assertEquals(1.0, x.weight, 0);
            assertEquals(x.tap.ch, x.intended);
        }
    }

    @Test
    public void samplesWaitForTheNextWord() {
        WordLearner l = new WordLearner();
        type(l, "the");
        l.commit("the", "the", true);
        List<WordLearner.Sample> first = type(l, "c");
        assertEquals("the previous word is handed over when the next one starts", 3, first.size());
    }

    @Test
    public void autocorrectedLettersAreMissesForTheKeyMeant() {
        WordLearner l = new WordLearner();
        type(l, "wprld");
        l.commit("wprld", "world", true);
        List<WordLearner.Sample> s = l.flush();
        assertEquals(5, s.size());
        WordLearner.Sample p = s.get(1);
        assertTrue(p.miss);
        assertEquals('o', p.intended);
        assertEquals('p', p.tap.ch);
        assertEquals(WordLearner.MISS_WEIGHT, p.weight, 0);
        for (int i : new int[]{0, 2, 3, 4}) assertFalse(s.get(i).miss);
    }

    @Test
    public void swappedLettersTeachNothingAboutWhereKeysAre() {
        WordLearner l = new WordLearner();
        type(l, "teh");
        l.commit("teh", "the", true);
        List<WordLearner.Sample> s = l.flush();
        assertEquals("only the t is evidence", 1, s.size());
        assertEquals('t', s.get(0).intended);
    }

    @Test
    public void undoingTheAutocorrectTakesItsLessonsBack() {
        WordLearner l = new WordLearner();
        type(l, "gonna");
        l.commit("gonna", "going", true);
        l.revert();
        assertTrue(l.flush().isEmpty());
    }

    @Test
    public void aDeletedSlipRetypedIsAMissForTheNewLetter() {
        WordLearner l = new WordLearner();
        type(l, "ca");
        l.letter(tap('r'));
        l.delete(now + 100);
        now += 100;
        l.letter(tap('t'));
        l.commit("cat", "cat", true);
        List<WordLearner.Sample> s = l.flush();
        assertEquals(4, s.size());
        WordLearner.Sample miss = s.get(3);
        assertTrue(miss.miss);
        assertEquals('t', miss.intended);
        assertEquals('r', miss.tap.ch);
    }

    @Test
    public void aSlowRetypeIsAChangeOfMindNotASlip() {
        WordLearner l = new WordLearner();
        type(l, "ca");
        l.letter(tap('r'));
        l.delete(now + 100);
        now += 100 + WordLearner.RETYPE_MS + 1;
        l.letter(new WordLearner.Tap("k_t", 't', 0, 0, 1, 0.5, now));
        l.commit("cat", "cat", true);
        for (WordLearner.Sample x : l.flush()) assertFalse(x.miss);
    }

    @Test
    public void rewritingSeveralLettersIsNotASlip() {
        WordLearner l = new WordLearner();
        type(l, "teh");
        l.delete(now + 100);
        l.delete(now + 200);
        now += 200;
        type(l, "he");
        l.commit("the", "the", true);
        List<WordLearner.Sample> s = l.flush();
        assertEquals(3, s.size());
        for (WordLearner.Sample x : s) assertFalse(x.miss);
    }

    @Test
    public void tapsThatDontMatchTheTextAreDropped() {
        WordLearner l = new WordLearner();
        type(l, "lo");
        // the cursor went back into "hel" before these two letters were typed
        l.commit("hello", "hello", true);
        assertTrue(l.flush().isEmpty());
    }

    @Test
    public void unknownWordsCountLess() {
        WordLearner l = new WordLearner();
        type(l, "garrietta");
        l.commit("garrietta", "garrietta", false);
        List<WordLearner.Sample> s = l.flush();
        assertEquals(9, s.size());
        assertEquals(WordLearner.UNKNOWN_WEIGHT, s.get(0).weight, 0);
    }

    @Test
    public void aPickedCompletionConfirmsTheTypedLetters() {
        WordLearner l = new WordLearner();
        type(l, "keyb");
        l.commit("keyb", "keyboard", true);
        assertEquals(4, l.flush().size());
    }

    @Test
    public void aVeryDifferentCorrectionTeachesNothing() {
        WordLearner l = new WordLearner();
        type(l, "asdf");
        l.commit("asdf", "word", true);
        assertTrue(l.flush().isEmpty());
    }

    @Test
    public void capitalsAndApostrophesAreIgnoredWhenMatching() {
        WordLearner l = new WordLearner();
        type(l, "dont");
        l.commit("Dont", "Don't", true);
        assertEquals(4, l.flush().size());
    }
}
