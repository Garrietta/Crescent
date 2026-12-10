package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * Deliberate pad choices for the letters at the split (Garrett, Dec 9: "moving the v to the
 * left or right pad where needed"): moves only on clear evidence, with a reason either way.
 */
public final class PadChoiceTest {
    private static final int[] GARRETT = {5, 5, 3}; // y on the right, v on the right

    private static List<Long> times(long ms, int n) {
        List<Long> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(ms + (i % 5) - 2);
        return out;
    }

    private static PadChoice.Evidence evidence(Map<Character, Integer> reaches, long same, long cross, int pairs) {
        Map<Character, int[]> pm = new HashMap<>();
        for (char c = 'a'; c <= 'z'; c++) pm.put(c, new int[]{10, 0});
        return new PadChoice.Evidence(reaches, pm, times(same, pairs), times(cross, pairs));
    }

    private static PadChoice.Verdict row(List<PadChoice.Verdict> vs, int r) {
        for (PadChoice.Verdict v : vs) if (v.row == r) return v;
        return null;
    }

    @Test
    public void bigramTableLooksLikeEnglish() {
        assertTrue(PadChoice.bigram('t', 'h') > PadChoice.bigram('t', 'q'));
        assertTrue(PadChoice.unigram('e') > PadChoice.unigram('z'));
        assertEquals(0, PadChoice.bigram('#', 'a'));
        assertEquals(0, PadChoice.padOf('v', new int[]{5, 5, 4}));
        assertEquals(1, PadChoice.padOf('v', GARRETT));
    }

    @Test
    public void nothingMovesWithoutEvidence() {
        List<PadChoice.Verdict> vs = PadChoice.decide(GARRETT, evidence(new HashMap<>(), 0, 0, 0));
        for (PadChoice.Verdict v : vs) assertFalse(v.why, v.moves());
    }

    @Test
    public void reachingForVOnTheLeftMovesItLeft() {
        Map<Character, Integer> reaches = new HashMap<>();
        reaches.put('v', 12);
        // rhythm neutral: same and opposite halves equally quick; v almost always typed from the left
        PadChoice.Evidence ev = evidence(reaches, 200, 200, 40);
        ev.pressesAndMisses.put('v', new int[]{1, 0});
        List<PadChoice.Verdict> vs = PadChoice.decide(GARRETT, ev);
        PadChoice.Verdict v = row(vs, 2);
        assertTrue(v.why, v.moves());
        assertEquals('v', v.letter);
        assertEquals(0, v.to);
        assertEquals(4, v.newSplit);
        assertTrue(v.why.contains("reached"));
    }

    @Test
    public void fasterAlternationKeepsVOppositeTheVowelsItPairsWith() {
        // alternating is quicker: v pairs mostly with e and a (left), so it belongs on the right
        List<PadChoice.Verdict> vs = PadChoice.decide(GARRETT, evidence(new HashMap<>(), 260, 180, 40));
        PadChoice.Verdict v = row(vs, 2);
        assertFalse(v.why, v.moves());
        // and the reason says so
        assertTrue(v.why, v.why.contains("faster"));
    }

    @Test
    public void oneMovePerRowAndSplitsStayInRange() {
        Map<Character, Integer> reaches = new HashMap<>();
        reaches.put('v', 5);
        reaches.put('b', 5);
        List<PadChoice.Verdict> vs = PadChoice.decide(GARRETT, evidence(reaches, 200, 200, 40));
        int movesRow2 = 0;
        for (PadChoice.Verdict v : vs) {
            if (v.row == 2 && v.moves()) movesRow2++;
            assertTrue(v.newSplit >= PadChoice.MIN_LEFT[v.row] && v.newSplit <= PadChoice.MAX_LEFT[v.row]);
        }
        assertTrue(movesRow2 <= 1);
    }

    @Test
    public void aLetterTypedByBothThumbsGoesOnBothPads() {
        // y is on the right; the right thumb typed it 9 times and the left thumb went for it 5 times
        Map<Character, int[]> sides = new HashMap<>();
        sides.put('y', new int[]{5, 9});
        Map<Character, Integer> reaches = new HashMap<>();
        reaches.put('y', 5);
        PadChoice.Evidence base = evidence(reaches, 200, 200, 40);
        PadChoice.Evidence ev = new PadChoice.Evidence(base.reaches, base.pressesAndMisses, base.same, base.cross, sides);
        PadChoice.Verdict v = row(PadChoice.decide(GARRETT, ev), 0);
        assertEquals(v.why, PadChoice.BOTH, v.to);
        assertEquals('y', v.letter);
        // y becomes the last left letter, shared: the split moves past it
        assertEquals(6, v.newSplit);
        assertTrue(v.newShared);
        assertTrue(v.why, v.why.contains("both pads"));
    }

    @Test
    public void aRareReachIsNotEnoughToShare() {
        Map<Character, int[]> sides = new HashMap<>();
        sides.put('y', new int[]{1, 20});
        Map<Character, Integer> reaches = new HashMap<>();
        reaches.put('y', 1);
        PadChoice.Evidence base = evidence(reaches, 200, 200, 40);
        PadChoice.Evidence ev = new PadChoice.Evidence(base.reaches, base.pressesAndMisses, base.same, base.cross, sides);
        PadChoice.Verdict v = row(PadChoice.decide(GARRETT, ev), 0);
        assertFalse(v.why, v.newShared);
    }

    @Test
    public void aSharedLetterKeepsBothKeysWhileBothAreUsed() {
        int[] split = {6, 5, 3};
        boolean[] shared = {true, false, false};
        Map<Character, int[]> sides = new HashMap<>();
        sides.put('y', new int[]{8, 11});
        PadChoice.Evidence base = evidence(new HashMap<>(), 200, 200, 40);
        PadChoice.Evidence ev = new PadChoice.Evidence(base.reaches, base.pressesAndMisses, base.same, base.cross, sides);
        PadChoice.Verdict v = row(PadChoice.decide(split, shared, ev), 0);
        assertFalse(v.why, v.moves());
        assertTrue(v.newShared);
        assertEquals(6, v.newSplit);
    }

    @Test
    public void aSharedLetterWhoseOtherKeyIsIgnoredGoesBackToOneHalf() {
        int[] split = {6, 5, 3};
        boolean[] shared = {true, false, false};
        Map<Character, int[]> sides = new HashMap<>();
        sides.put('y', new int[]{0, 25}); // the left y was never used
        PadChoice.Evidence base = evidence(new HashMap<>(), 200, 200, 40);
        PadChoice.Evidence ev = new PadChoice.Evidence(base.reaches, base.pressesAndMisses, base.same, base.cross, sides);
        PadChoice.Verdict v = row(PadChoice.decide(split, shared, ev), 0);
        assertTrue(v.why, v.moves());
        assertEquals(PadChoice.RIGHT, v.to);
        assertFalse(v.newShared);
        assertEquals(5, v.newSplit);
    }
}
