package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.Test;

/**
 * Typing tests build on each other, and a split letter stays with the thumb that types it
 * (Garrett, Dec 14: "I'm not getting this back and forth where the T key jumps from one side to
 * the other ... I rarely type a T on the right side").
 */
public final class PadChoiceHistoryTest {
    private static final int[] T_LEFT = {5, 5, 4};
    private static final int[] T_RIGHT = {4, 5, 4};

    private static List<Long> times(long ms, int n) {
        List<Long> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(ms + (i % 5) - 2);
        return out;
    }

    private static PadChoice.Evidence evidence(long same, long cross, Map<Character, int[]> sides) {
        Map<Character, int[]> pm = new HashMap<>();
        for (char c = 'a'; c <= 'z'; c++) pm.put(c, new int[]{10, 0});
        return new PadChoice.Evidence(new HashMap<>(), pm, times(same, 40), times(cross, 40), sides);
    }

    private static PadChoice.Verdict row0(List<PadChoice.Verdict> vs) {
        for (PadChoice.Verdict v : vs) if (v.row == 0) return v;
        throw new AssertionError("no verdict for the top row");
    }

    @Test
    public void habitKeepsTWithTheLeftThumbWhateverTheRhythm() {
        // staying on one half is clearly quicker (which alone would put t beside h, i and o on
        // the right), but the left thumb types t 40 times out of 41
        Map<Character, int[]> none = new HashMap<>();
        none.put('t', new int[]{0, 0});
        PadChoice.Verdict rhythmOnly = row0(PadChoice.decide(T_LEFT, evidence(170, 240, none)));
        assertTrue("without a habit this timing would move t right: " + rhythmOnly.why,
                rhythmOnly.moves() && rhythmOnly.letter == 't' && rhythmOnly.to == PadChoice.RIGHT);
        Map<Character, int[]> sides = new HashMap<>();
        sides.put('t', new int[]{40, 1});
        PadChoice.Verdict v = row0(PadChoice.decide(T_LEFT, evidence(170, 240, sides)));
        assertFalse(v.why, v.moves());
    }

    @Test
    public void reachesBringTBackToTheThumbThatTypesIt() {
        // t sits on the right, but the left thumb keeps going for it
        Map<Character, int[]> sides = new HashMap<>();
        sides.put('t', new int[]{30, 3});
        PadChoice.Evidence ev = evidence(200, 200, sides);
        ev.recentlyLeft.put('t', PadChoice.LEFT); // it just came off the left: going back still wins on habit
        PadChoice.Verdict v = row0(PadChoice.decide(T_RIGHT, ev));
        assertTrue(v.why, v.moves());
        assertEquals('t', v.letter);
        assertEquals(PadChoice.LEFT, v.to);
        assertEquals(5, v.newSplit);
    }

    @Test
    public void aTimingDifferenceWithinTheNoiseDoesNotCount() {
        // 20 ms apart on average, but taps vary by +-80 ms: no real difference
        Random rnd = new Random(7);
        List<Long> same = new ArrayList<>(), cross = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            same.add(Math.round(190 + rnd.nextGaussian() * 80));
            cross.add(Math.round(210 + rnd.nextGaussian() * 80));
        }
        Map<Character, int[]> pm = new HashMap<>();
        for (char c = 'a'; c <= 'z'; c++) pm.put(c, new int[]{10, 0});
        Map<Character, int[]> sides = new HashMap<>();
        sides.put('t', new int[]{0, 0});
        PadChoice.Evidence ev = new PadChoice.Evidence(new HashMap<>(), pm, same, cross, sides);
        PadChoice.Verdict v = row0(PadChoice.decide(T_LEFT, ev));
        assertFalse(v.why, v.moves());
        assertTrue(v.why, v.why.contains("about as fast"));
    }

    @Test
    public void aLetterThatJustCameOffAHalfNeedsClearEvidenceToGoBack() {
        Map<Character, int[]> sides = new HashMap<>();
        sides.put('t', new int[]{0, 0});
        // alternating is a little quicker: on its own, enough to move t (back) to the left
        PadChoice.Verdict free = row0(PadChoice.decide(T_RIGHT, evidence(220, 180, sides)));
        assertTrue(free.why, free.moves());
        assertEquals(PadChoice.LEFT, free.to);
        // but it only just came off the left: a small timing edge doesn't send it straight back
        PadChoice.Evidence ev = evidence(220, 180, sides);
        ev.recentlyLeft.put('t', PadChoice.LEFT);
        PadChoice.Verdict held = row0(PadChoice.decide(T_RIGHT, ev));
        assertFalse(held.why, held.moves());
        assertTrue(held.why, held.why.contains("recently"));
    }

    // ------------------------------------------------------------------ the history

    private static TestHistory.Tap tap(char meant, String slot, int kind, int half, double x, double kx) {
        TestHistory.Tap p = new TestHistory.Tap();
        p.meant = meant;
        p.slot = slot;
        p.tapped = slot;
        p.kind = kind;
        p.half = half;
        p.x = x;
        p.y = 20;
        p.kx = kx;
        p.ky = 20;
        return p;
    }

    private static TestHistory.Test test(int[] split, char letter, int half, int presses) {
        TestHistory.Test t = new TestHistory.Test();
        t.mode = "SPLIT";
        t.split = split.clone();
        for (int i = 0; i < presses; i++) t.taps.add(tap(letter, "r0c4", TapLabeler.HIT, half, 50, 50));
        for (int i = 0; i < 20; i++) {
            t.pairs.add(new long[]{0, 0, 200 + (i % 3)});
            t.pairs.add(new long[]{0, 1, 200 + (i % 3)});
        }
        return t;
    }

    @Test
    public void evidenceComesFromTheRecentTestsTogether() {
        List<TestHistory.Test> tests = new ArrayList<>();
        tests.add(test(T_LEFT, 't', 1, 10)); // older than the window: not counted
        tests.add(test(T_LEFT, 't', 1, 10));
        for (int i = 0; i < TestHistory.WINDOW; i++) tests.add(test(T_LEFT, 't', 0, 5));
        TestHistory.Test full = new TestHistory.Test();
        full.mode = "FULL"; // another keyboard mode: not counted
        full.taps.add(tap('t', "r0c4", TapLabeler.HIT, 1, 50, 50));
        tests.add(full);
        PadChoice.Evidence ev = TestHistory.padEvidence(tests, TestHistory.WINDOW, T_LEFT);
        assertTrue(Arrays.equals(new int[]{5 * TestHistory.WINDOW, 0}, ev.sides.get('t')));
        assertEquals(40 * TestHistory.WINDOW, ev.same.size() + ev.cross.size());
        assertTrue(ev.recentlyLeft.isEmpty());
    }

    @Test
    public void recentMovesNameTheHalfALetterCameOff() {
        Map<Character, Integer> once = TestHistory.recentMoves(Arrays.asList(T_LEFT, T_RIGHT), 3);
        assertEquals(Integer.valueOf(PadChoice.LEFT), once.get('t'));
        Map<Character, Integer> back = TestHistory.recentMoves(Arrays.asList(T_LEFT, T_RIGHT, T_RIGHT, T_LEFT), 3);
        assertEquals(Integer.valueOf(PadChoice.RIGHT), back.get('t'));
        assertTrue(TestHistory.recentMoves(Arrays.asList(T_LEFT, T_LEFT), 3).isEmpty());
        // older than the lookback: forgotten
        Map<Character, Integer> old = TestHistory.recentMoves(Arrays.asList(
                new int[]{5, 6, 4}, new int[]{5, 5, 4}, new int[]{5, 5, 3}, new int[]{5, 5, 4}, new int[]{5, 5, 5}), 3);
        assertFalse(old.containsKey('h'));
        assertTrue(old.containsKey('v') && old.containsKey('b'));
    }

    @Test
    public void aimIsMeasuredFromWhereTheKeyWasAtTheTime() {
        TestHistory.Test a = new TestHistory.Test();
        a.mode = "SPLIT";
        a.taps.add(tap('t', "r0c4", TapLabeler.HIT, 0, 51.5, 50));
        a.taps.add(tap('t', "r0c4", TapLabeler.HIT, 0, 51.5, 50));
        TestHistory.Test b = new TestHistory.Test();
        b.mode = "SPLIT";
        // the key moved 1 mm right after the first test; taps still land 0.5 mm right of it
        b.taps.add(tap('t', "r0c4", TapLabeler.HIT, 0, 51.5, 51));
        TestHistory.Tap miss = tap('t', "r0c4", TapLabeler.MISS, 0, 46, 51);
        miss.tapped = "r0c3";
        b.taps.add(miss);
        TestHistory.Aim m = TestHistory.aims(Arrays.asList(a, b), "SPLIT", TestHistory.WINDOW).get("r0c4");
        assertEquals(4, m.n);
        assertEquals(4, m.presses);
        assertEquals(1, m.misses);
        assertEquals("r0c3", m.missedTo);
        assertEquals((1.5 + 1.5 + 0.5 - 5) / 4, m.dx, 1e-9);
    }

    /**
     * Eight tests in a row, the left thumb always typing t, timing noisy from test to test
     * (sometimes staying on one half looks quicker, sometimes alternating): t never moves.
     */
    @Test
    public void aSeriesOfNoisyTestsNeverFlipsT() {
        Random rnd = new Random(3);
        int[] split = T_LEFT.clone();
        List<TestHistory.Test> tests = new ArrayList<>();
        for (int round = 0; round < 8; round++) {
            TestHistory.Test t = new TestHistory.Test();
            t.mode = "SPLIT";
            t.split = split.clone();
            int tHalf = PadChoice.padOf('t', split);
            for (char c : "thetattoostatetrust".toCharArray()) {
                if (c == 't') {
                    // the left thumb goes for it: a hit on the left, a reach when t sits on the right
                    t.taps.add(tap('t', "r0c4", tHalf == 0 ? TapLabeler.HIT : TapLabeler.REACH, 0, 50, 50));
                } else {
                    t.taps.add(tap(c, "x", TapLabeler.HIT, PadChoice.padOf(c, split), 50, 50));
                }
            }
            long bias = rnd.nextBoolean() ? 40 : -40;
            for (int i = 0; i < 15; i++) {
                t.pairs.add(new long[]{0, 0, Math.round(200 + bias + rnd.nextGaussian() * 30)});
                t.pairs.add(new long[]{0, 1, Math.round(200 - bias + rnd.nextGaussian() * 30)});
            }
            tests.add(t);
            PadChoice.Evidence ev = TestHistory.padEvidence(tests, TestHistory.WINDOW, split);
            for (PadChoice.Verdict v : PadChoice.decide(split, ev)) {
                if (v.moves()) split[v.row] = v.newSplit;
            }
            assertEquals("round " + round + ": t stays on the left", 0, PadChoice.padOf('t', split));
        }
    }
}
