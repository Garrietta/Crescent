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
 * Checks and balances on the typing test's labels (Garrett, Dec 9): far-off wrong keys are
 * slips, not aim evidence; Backspace only counts when it was an accident beside the key that
 * was due next; taps meant for a letter that land on the other half are reaches.
 */
public final class TapLabelerTest {
    private static final double P = 8.6;

    /** A split board: left half q w e r t / a s d f g / z x c, right y u i o p / h j k l / v b n m ⌫, spaces. */
    private static final Map<String, LayoutSolver.Placed> KEYS = new HashMap<>();
    private static final Map<Character, String> CHARS = new HashMap<>();
    static {
        String[] rows = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
        int[] split = {5, 5, 3};
        for (int r = 0; r < 3; r++) {
            for (int i = 0; i < rows[r].length(); i++) {
                boolean right = i >= split[r];
                double x = right ? 120 + (i - split[r]) * P + r * P / 2 : 10 + i * P + r * P / 2;
                double y = 40 - r * P * 1.16;
                String slot = "r" + r + "c" + (r == 2 ? i + 1 : i);
                KEYS.put(slot, new LayoutSolver.Placed(slot, x, y, 0, P, P * 1.16, right ? 1 : 0, r, i));
                CHARS.put(rows[r].charAt(i), slot);
            }
        }
        // Backspace right of m, spaces under each half
        LayoutSolver.Placed m = KEYS.get("r2c7");
        KEYS.put("r2c8", new LayoutSolver.Placed("r2c8", m.x + P * 1.1, m.y, 0, P * 1.25, P * 1.16, 1, 2, 9));
        KEYS.put(Templates.SPACE_L, new LayoutSolver.Placed(Templates.SPACE_L, 40, 40 - 3 * P * 1.16, 0, P * 1.85, P * 1.16, 0, 3, 4));
        KEYS.put(Templates.SPACE_R, new LayoutSolver.Placed(Templates.SPACE_R, 124, 40 - 3 * P * 1.16, 0, P * 1.85, P * 1.16, 1, 3, 1));
        KEYS.put("r3c4", new LayoutSolver.Placed("r3c4", 124 + 1.425 * P, 40 - 3 * P * 1.16, 0, P, P * 1.16, 1, 3, 2));
        CHARS.put('.', "r3c4");
    }

    private static TapLabeler labeler() {
        return new TapLabeler(KEYS, CHARS, new String[]{Templates.SPACE_L, Templates.SPACE_R}, P, true);
    }

    private static long clock = 1000;

    /** A tap on the key for c, offset (dx, dy) mm from its centre. */
    private static TapLabeler.Event tap(char c, double dx, double dy) {
        String slot = c == ' ' ? Templates.SPACE_R : CHARS.get(c);
        LayoutSolver.Placed k = KEYS.get(slot);
        clock += 200;
        return new TapLabeler.Event(TapLabeler.CHAR, slot, c, k.x + dx, k.y + dy, clock, 0, 0.5);
    }

    /** A tap that lands at a point that is on slot `on`, typing that key's character. */
    private static TapLabeler.Event tapOn(String on, char typed, double x, double y) {
        clock += 200;
        return new TapLabeler.Event(TapLabeler.CHAR, on, typed, x, y, clock, 0, 0.5);
    }

    private static TapLabeler.Event backspace(double dx, double dy) {
        LayoutSolver.Placed k = KEYS.get("r2c8");
        clock += 200;
        return new TapLabeler.Event(TapLabeler.DELETE, "r2c8", '\b', k.x + dx, k.y + dy, clock, 0, 0.5);
    }

    private static List<TapLabeler.Event> typed(String s) {
        List<TapLabeler.Event> out = new ArrayList<>();
        for (char c : s.toCharArray()) out.add(tap(c, 0, 0));
        return out;
    }

    @Test
    public void cleanTypingIsAllHits() {
        TapLabeler.Result r = labeler().label("let me know", typed("let me know"));
        assertEquals(11, r.hits);
        assertEquals(0, r.misses + r.slips + r.reaches);
        for (TapLabeler.Sample s : r.samples) assertTrue(s.aim());
    }

    @Test
    public void aNeighbourCloseByIsAMissForTheMeantKey() {
        // "are" typed as "afe": f is right under r, the tap near r's bottom edge
        LayoutSolver.Placed rKey = KEYS.get(CHARS.get('r')), fKey = KEYS.get(CHARS.get('f'));
        List<TapLabeler.Event> ev = new ArrayList<>();
        ev.add(tap('a', 0, 0));
        ev.add(tapOn(CHARS.get('f'), 'f', fKey.x - 1, rKey.y - rKey.h / 2 - 1.5));
        ev.add(tap('e', 0, 0));
        TapLabeler.Result r = labeler().label("are", ev);
        assertEquals(1, r.misses);
        TapLabeler.Sample miss = r.samples.stream().filter(s -> s.kind == TapLabeler.MISS).findFirst().get();
        assertEquals(CHARS.get('r'), miss.slot);
        assertTrue(miss.aim());
    }

    @Test
    public void aFarWrongKeyIsASlipNotEvidence() {
        // "free" typed as "frpe": p is nowhere near e
        List<TapLabeler.Event> ev = typed("fr");
        ev.add(tap('p', 0, 0));
        ev.add(tap('e', 0, 0));
        TapLabeler.Result r = labeler().label("free", ev);
        assertEquals(0, r.misses);
        assertTrue(r.slips + r.reaches >= 1);
        for (TapLabeler.Sample s : r.samples) if (s.tapped.equals(CHARS.get('p'))) assertFalse(s.aim());
    }

    @Test
    public void spaceLandingOnThePeriodIsAMissForTheSpaceOnThatHalf() {
        // "me.know": the right-thumb space landed on the period's left edge
        LayoutSolver.Placed per = KEYS.get("r3c4");
        List<TapLabeler.Event> ev = typed("me");
        ev.add(tapOn("r3c4", '.', per.x - per.w / 2 + 1.0, per.y));
        ev.addAll(typed("know"));
        TapLabeler.Result r = labeler().label("me know", ev);
        TapLabeler.Sample s = r.samples.stream().filter(x -> x.tapped.equals("r3c4")).findFirst().get();
        assertEquals(Templates.SPACE_R, s.slot);
        assertEquals(TapLabeler.MISS, s.kind);
    }

    @Test
    public void aLetterTypedOnTheOtherHalfIsAReach() {
        // v lives on the right half here; the left thumb went for it on the left (hit c)
        List<TapLabeler.Event> ev = typed("ha");
        ev.add(tap('c', 0, 0));
        ev.add(tap('e', 0, 0));
        TapLabeler.Result r = labeler().label("have", ev);
        assertEquals(1, r.reaches);
        TapLabeler.Sample s = r.samples.stream().filter(x -> x.kind == TapLabeler.REACH).findFirst().get();
        assertEquals(CHARS.get('v'), s.slot);
        assertFalse(s.aim());
    }

    @Test
    public void anOrdinaryBackspaceDoesNotCount() {
        // "afe" -> fix the f: backspace twice, then "re"
        LayoutSolver.Placed rKey = KEYS.get(CHARS.get('r')), fKey = KEYS.get(CHARS.get('f'));
        List<TapLabeler.Event> ev = new ArrayList<>();
        ev.add(tap('a', 0, 0));
        ev.add(tapOn(CHARS.get('f'), 'f', fKey.x, rKey.y - rKey.h / 2 - 1.5));
        ev.add(tap('e', 0, 0));
        ev.add(backspace(0, 0));
        ev.add(backspace(0, 0));
        ev.add(tap('r', 0, 0));
        ev.add(tap('e', 0, 0));
        TapLabeler.Result r = labeler().label("are", ev);
        assertEquals(0, r.accidentalBackspaces);
        assertEquals(2, r.ignoredBackspaces);
        for (TapLabeler.Sample s : r.samples) assertFalse(s.kind == TapLabeler.BACKSPACE);
        // the deleted f still teaches where the aim for r lands
        assertTrue(r.samples.stream().anyMatch(s -> s.kind == TapLabeler.MISS && s.slot.equals(CHARS.get('r'))));
    }

    @Test
    public void anAccidentalBackspaceBesideLIsAMissForL() {
        // "hello": after "hel" the thumb went for l but caught Backspace (it deleted the l),
        // then retyped l and went on
        LayoutSolver.Placed l = KEYS.get(CHARS.get('l')), bs = KEYS.get("r2c8");
        List<TapLabeler.Event> ev = typed("hel");
        ev.add(new TapLabeler.Event(TapLabeler.DELETE, "r2c8", '\b', bs.x - 1, bs.y + bs.h / 2 - 0.5, clock += 200, 0, 0.5));
        ev.addAll(typed("lo"));
        // the accident was reaching for the second l: phrase "hello"
        List<TapLabeler.Event> ev2 = typed("hel");
        ev2.add(new TapLabeler.Event(TapLabeler.DELETE, "r2c8", '\b', l.x + 1, l.y - l.h / 2 - 1.0, clock += 200, 0, 0.5));
        ev2.addAll(typed("llo"));
        TapLabeler.Result r = labeler().label("hello", ev2);
        assertEquals(1, r.accidentalBackspaces);
        TapLabeler.Sample s = r.samples.stream().filter(x -> x.kind == TapLabeler.BACKSPACE).findFirst().get();
        assertEquals(CHARS.get('l'), s.slot);
        assertTrue(s.aim());
    }

    @Test
    public void anAccidentalBackspaceFarFromTheNextKeyDoesNotCount() {
        // same accident, but the next letter is q (other half, far away): ignored
        LayoutSolver.Placed bs = KEYS.get("r2c8");
        List<TapLabeler.Event> ev = typed("ab");
        ev.add(new TapLabeler.Event(TapLabeler.DELETE, "r2c8", '\b', bs.x, bs.y, clock += 200, 0, 0.5));
        ev.addAll(typed("bq"));
        TapLabeler.Result r = labeler().label("abq", ev);
        assertEquals(0, r.accidentalBackspaces);
        assertEquals(1, r.ignoredBackspaces);
    }

    @Test
    public void rhythmPairsAreCleanLettersWithTheirHalves() {
        TapLabeler.Result r = labeler().label("the", typed("the"));
        assertEquals(2, r.pairs.size());
        // t left, h right, e left
        assertEquals(0, r.pairs.get(0).padA);
        assertEquals(1, r.pairs.get(0).padB);
        assertEquals(200, r.pairs.get(0).dt);
    }

    @Test
    public void outsideIsZeroInsideAndGrowsPastTheEdge() {
        LayoutSolver.Placed k = KEYS.get("r1c2");
        assertEquals(0, TapLabeler.outside(k, k.x + 1, k.y - 1), 1e-9);
        assertEquals(2.0, TapLabeler.outside(k, k.x + k.w / 2 + 2, k.y), 1e-9);
    }
}
