package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.junit.Test;

/** Autocorrect judges slips by the keyboard actually on screen. */
public final class CorrectorTest {
    private static final double P = 8.6;

    /** Garrett's split: q w e r t / a s d f g / z x c on the left, the rest on the right. */
    private static Corrector.Neighbours split() {
        String[] rows = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
        int[] split = {5, 5, 3};
        double[] x = new double[26], y = new double[26];
        int[] half = new int[26];
        Arrays.fill(x, Double.NaN);
        for (int r = 0; r < 3; r++) {
            for (int i = 0; i < rows[r].length(); i++) {
                boolean right = i >= split[r];
                int c = rows[r].charAt(i) - 'a';
                // the halves are pushed together here on purpose: distance alone would call t and y neighbours
                x[c] = (right ? 5 * P + (i - split[r]) * P : i * P) + r * P / 2;
                y[c] = -r * P * 1.16;
                half[c] = right ? 1 : 0;
            }
        }
        return Corrector.Neighbours.build(x, y, half, P);
    }

    @Test
    public void lettersOnDifferentHalvesAreNotNeighbours() {
        Corrector.Neighbours q = Corrector.Neighbours.qwerty();
        Corrector.Neighbours s = split();
        assertTrue("on a QWERTY grid t and y touch", q.adjacent('t', 'y'));
        assertTrue("on the split they're on different thumbs", !s.adjacent('t', 'y'));
        assertTrue(s.adjacent('r', 't'));
        assertTrue(s.adjacent('y', 'u'));
    }

    @Test
    public void aSlipAcrossTheSplitCostsMore() {
        double grid = Corrector.distance("thpe", "type", 2, Corrector.Neighbours.qwerty());
        double mine = Corrector.distance("thpe", "type", 2, split());
        // h for y: neighbours on a grid, on the same half here too (both right) - same cost
        assertEquals(grid, mine, 1e-9);
        double gridTy = Corrector.distance("ttpe", "type", 2, Corrector.Neighbours.qwerty());
        double mineTy = Corrector.distance("ttpe", "type", 2, split());
        assertTrue("t for y is cheap on a grid, not across the split", mineTy > gridTy);
    }

    @Test
    public void correctsWithTheScreensNeighbours() {
        WordDict d = WordDict.parse(String.join("\n", "hello\t600", "help\t600", "world\t600", "would\t650"));
        Corrector c = new Corrector(d);
        c.setNeighbours(split());
        Corrector.Candidate best = c.autocorrect("wprld");
        assertEquals("world", best.word);
        assertNull("a known word stays", c.autocorrect("world"));
    }

    @Test
    public void neighbourCostsAreSymmetric() {
        Corrector.Neighbours s = split();
        for (char a = 'a'; a <= 'z'; a++) {
            for (char b = 'a'; b <= 'z'; b++) assertEquals(s.slip(a, b), s.slip(b, a), 0);
        }
    }

    @Test
    public void aCommonWordLeftOffEarlyIsFinished() throws Exception {
        Corrector c = new Corrector(WordDict.parse(new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("src/main/assets/words.txt")), "UTF-8")));
        String[][] cases = {{"tomorr", "tomorrow"}, {"someth", "something"}, {"probabl", "probably"}, {"beautif", "beautiful"}, {"becaus", "because"}, {"restaur", "restaurant"}, {"governm", "government"}};
        for (String[] p : cases) assertEquals(p[0], p[1], c.autocorrect(p[0]).word);
        // a slip is still a slip, and what could be the start of several words isn't guessed at
        assertEquals("would", c.autocorrect("wouls").word);
        assertTrue(!"definition".equals(c.autocorrect("definit").word));
        assertNull("a word is a word", c.autocorrect("person"));
    }
}
