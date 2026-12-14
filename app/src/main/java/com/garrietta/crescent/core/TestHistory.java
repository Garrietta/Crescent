package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every typing test, kept, so each one builds on the ones before (Garrett, Dec 14: "the
 * cumulative typing experience or typing test that I've done on the keyboard should be run one
 * on top of another ... an improvement based on the history of typing over time").
 *
 * <p>A {@link Test} keeps each labelled tap (the key meant, the key hit, where it landed, where
 * that key was at the time, which half it landed on), the timing pairs, and what the test
 * changed. Decisions read the recent tests together: which half each split letter belongs on
 * ({@link #padEvidence}), and per-key aim for the AI review ({@link #aims}). Pure Java; the app
 * stores the tests as JSON per screen.
 */
public final class TestHistory {
    private TestHistory() {}

    /** Tests that count for a decision (the most recent ones of that keyboard mode). */
    public static final int WINDOW = 8;
    /** Tests kept per screen. */
    public static final int KEEP = 30;
    /** Split changes looked back over to tell which letters recently changed halves. */
    public static final int MOVE_LOOKBACK = 3;

    public static final class Tap {
        public char meant;
        /** The key meant, and the key the tap landed on. */
        public String slot = "", tapped = "";
        /** {@link TapLabeler#HIT}, MISS, SLIP, REACH or BACKSPACE. */
        public int kind;
        /** Where the tap landed, and where the meant key's centre was then (mm, y up). */
        public double x = Double.NaN, y = Double.NaN, kx = Double.NaN, ky = Double.NaN;
        /** The half the tap landed on (split keyboard): 0 left, 1 right, -1 unknown. */
        public int half = -1;
        /** ms since the test started. */
        public long t;

        public boolean aim() {
            return kind == TapLabeler.HIT || kind == TapLabeler.MISS || kind == TapLabeler.BACKSPACE;
        }
    }

    public static final class Test {
        public long time;
        public String mode = "";
        /** Letters per row on the left half, and shared split letters, during the test. */
        public int[] split = {5, 5, 4};
        public boolean[] shared = new boolean[3];
        public double wpm = Double.NaN, accuracy = Double.NaN;
        public int hits, misses, slips, reaches;
        public final List<Tap> taps = new ArrayList<>();
        /** {pad of the first key, pad of the second, ms between them}. */
        public final List<long[]> pairs = new ArrayList<>();
        public boolean applied;
        /** What applying it changed (plain language). */
        public String outcome = "";
    }

    /** The most recent {@code window} tests of a keyboard mode, oldest first. */
    public static List<Test> recent(List<Test> tests, String mode, int window) {
        List<Test> out = new ArrayList<>();
        for (int i = tests.size() - 1; i >= 0 && out.size() < window; i--) {
            Test t = tests.get(i);
            if (mode == null || mode.equals(t.mode)) out.add(0, t);
        }
        return out;
    }

    /**
     * What the recent split-keyboard tests together say about which half each split letter
     * belongs on: where presses landed, reaches, misses and timing from the last {@code window}
     * of them, and which letters recently changed halves (from the split of each test, then
     * {@code currentSplit}).
     */
    public static PadChoice.Evidence padEvidence(List<Test> tests, int window, int[] currentSplit) {
        List<Test> use = recent(tests, "SPLIT", window);
        Map<Character, Integer> reaches = new HashMap<>();
        Map<Character, int[]> pm = new HashMap<>();
        Map<Character, int[]> sides = new HashMap<>();
        List<Long> same = new ArrayList<>(), cross = new ArrayList<>();
        for (Test t : use) {
            for (Tap p : t.taps) {
                char c = Character.toLowerCase(p.meant);
                if (c < 'a' || c > 'z') continue;
                if ((p.kind == TapLabeler.HIT || p.kind == TapLabeler.MISS || p.kind == TapLabeler.REACH) && p.half >= 0 && p.half <= 1) {
                    sides.computeIfAbsent(c, k -> new int[2])[p.half]++;
                }
                switch (p.kind) {
                    case TapLabeler.REACH:
                        reaches.merge(c, 1, Integer::sum);
                        break;
                    case TapLabeler.HIT:
                        pm.computeIfAbsent(c, k -> new int[2])[0]++;
                        break;
                    case TapLabeler.MISS:
                    case TapLabeler.BACKSPACE: {
                        int[] a = pm.computeIfAbsent(c, k -> new int[2]);
                        a[0]++;
                        a[1]++;
                        break;
                    }
                    default:
                        break;
                }
            }
            for (long[] pr : t.pairs) (pr[0] == pr[1] ? same : cross).add(pr[2]);
        }
        PadChoice.Evidence ev = new PadChoice.Evidence(reaches, pm, same, cross, sides);
        List<int[]> splits = new ArrayList<>();
        for (Test t : use) splits.add(t.split);
        if (currentSplit != null) splits.add(currentSplit);
        ev.recentlyLeft.putAll(recentMoves(splits, MOVE_LOOKBACK));
        return ev;
    }

    /**
     * Letters that changed halves over the last {@code lookback} changes in a sequence of split
     * points (oldest first): letter -> the half it came off. A later move of a letter wins.
     */
    public static Map<Character, Integer> recentMoves(List<int[]> splits, int lookback) {
        Map<Character, Integer> out = new HashMap<>();
        int changes = 0;
        // walk back from the newest change, then apply oldest first so the latest wins
        List<int[][]> steps = new ArrayList<>();
        for (int i = splits.size() - 1; i > 0 && changes < lookback; i--) {
            int[] a = splits.get(i - 1), b = splits.get(i);
            if (a == null || b == null || a.length < 3 || b.length < 3) continue;
            if (a[0] == b[0] && a[1] == b[1] && a[2] == b[2]) continue;
            steps.add(0, new int[][]{a, b});
            changes++;
        }
        for (int[][] st : steps) {
            int[] a = st[0], b = st[1];
            for (int r = 0; r < 3; r++) {
                String row = PadChoice.ROWS[r];
                if (b[r] > a[r]) {
                    for (int i = a[r]; i < b[r] && i < row.length(); i++) out.put(row.charAt(i), PadChoice.RIGHT);
                } else if (b[r] < a[r]) {
                    for (int i = b[r]; i < a[r] && i < row.length(); i++) out.put(row.charAt(i), PadChoice.LEFT);
                }
            }
        }
        return out;
    }

    /** Where the tests' taps landed for one key, relative to where the key was at the time. */
    public static final class Aim {
        /** Aimed taps (hits and near misses), every press meant for the key, and those that missed it. */
        public int n, presses, misses;
        public double dx, dy, spread;
        /** Mean position of the aimed taps (mm): with the key's position now, the offset that is left. */
        public double tx = Double.NaN, ty = Double.NaN;
        /** The key its misses landed on most, and how many did. */
        public String missedTo;
        public int missedToN;
    }

    /** Per meant key over the recent tests of a mode: aimed taps' mean offset, spread, misses. */
    public static Map<String, Aim> aims(List<Test> tests, String mode, int window) {
        Map<String, double[]> acc = new LinkedHashMap<>(); // n, sx, sy, sxx, syy, misses, presses, tap x, tap y
        Map<String, Map<String, Integer>> to = new HashMap<>();
        for (Test t : recent(tests, mode, window)) {
            for (Tap p : t.taps) {
                if (p.slot.isEmpty()) continue;
                boolean miss = p.kind == TapLabeler.MISS || p.kind == TapLabeler.BACKSPACE || p.kind == TapLabeler.SLIP;
                if (miss && !p.tapped.isEmpty() && !p.tapped.equals(p.slot)) {
                    to.computeIfAbsent(p.slot, k -> new HashMap<>()).merge(p.tapped, 1, Integer::sum);
                }
                double[] a = acc.computeIfAbsent(p.slot, k -> new double[9]);
                if (p.kind != TapLabeler.REACH) a[6]++;
                if (miss) a[5]++;
                if (!p.aim() || Double.isNaN(p.x) || Double.isNaN(p.kx)) continue;
                double dx = p.x - p.kx, dy = p.y - p.ky;
                a[0]++;
                a[1] += dx;
                a[2] += dy;
                a[3] += dx * dx;
                a[4] += dy * dy;
                a[7] += p.x;
                a[8] += p.y;
            }
        }
        Map<String, Aim> out = new LinkedHashMap<>();
        for (Map.Entry<String, double[]> e : acc.entrySet()) {
            double[] a = e.getValue();
            Aim m = new Aim();
            m.n = (int) a[0];
            m.misses = (int) a[5];
            m.presses = (int) a[6];
            if (a[0] > 0) {
                m.dx = a[1] / a[0];
                m.dy = a[2] / a[0];
                m.spread = Math.sqrt(Math.max(0, a[3] / a[0] - m.dx * m.dx + a[4] / a[0] - m.dy * m.dy));
                m.tx = a[7] / a[0];
                m.ty = a[8] / a[0];
            }
            Map<String, Integer> t = to.get(e.getKey());
            if (t != null) {
                for (Map.Entry<String, Integer> x : t.entrySet()) {
                    if (x.getValue() > m.missedToN) { m.missedTo = x.getKey(); m.missedToN = x.getValue(); }
                }
            }
            out.put(e.getKey(), m);
        }
        return out;
    }

    /** One line per recent test of a mode, oldest first (how many days ago), for the AI review. */
    public static List<String> summaries(List<Test> tests, String mode, int window, long now) {
        List<String> out = new ArrayList<>();
        for (Test t : recent(tests, mode, window)) {
            long days = Math.max(0, (now - t.time) / 86_400_000L);
            out.add(String.format(java.util.Locale.US,
                    "%dd ago: %.0f wpm, accuracy %s, hits %d, misses %d, slips %d, reaches %d, split %d/%d/%d%s",
                    days, Double.isNaN(t.wpm) ? 0 : t.wpm,
                    Double.isNaN(t.accuracy) ? "-" : String.format(java.util.Locale.US, "%.1f%%", t.accuracy),
                    t.hits, t.misses, t.slips, t.reaches, t.split[0], t.split[1], t.split[2],
                    t.applied ? ", applied" : ""));
        }
        return out;
    }
}
