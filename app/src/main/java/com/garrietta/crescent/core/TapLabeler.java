package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Labels the typing test's taps with the key that was meant, and decides which of them are
 * honest evidence of where the thumb lands when it aims at that key.
 *
 * The test knows the phrase, so every tap can be matched to the letter it was for. But not
 * every wrong letter is an aim error. Garrett (Dec 9): "build in checks for just tapping the
 * wrong key on accident if the proximity to the key intended is not close at all, and a
 * backspace doesn't count towards the tap unless it was an accidental backspace and I was
 * trying to tap like an l". So:
 *
 * <ul>
 *   <li>A tap on the key that was meant is a <b>hit</b>.</li>
 *   <li>A tap that lands on a neighbour, close to the key that was meant, is a <b>miss</b>:
 *       real evidence that the aim for that key lands there.</li>
 *   <li>A tap far from the key that was meant is a <b>slip</b> (a wrong key, a skipped
 *       letter, a thinko): counted against accuracy, never used to fit.</li>
 *   <li>On the split keyboard, a tap on the other half for a letter is a <b>reach</b>: the
 *       other thumb went for it out of habit. Not fit evidence for the key, but the strongest
 *       evidence there is about which half that letter belongs on.</li>
 *   <li>Backspace presses are not taps, except an <b>accidental backspace</b>: it deleted a
 *       correct letter that was then typed again, and it landed close to the key that was
 *       due next (Backspace sits beside l and m). That press was a miss for that key.</li>
 * </ul>
 *
 * The alignment of what was typed with the phrase prefers substituting a neighbouring key
 * (a likely miss) over substituting a far one, so a mistyped letter is matched to the letter
 * it was really aimed at rather than wherever an edit distance happens to put it.
 *
 * Coordinates: display millimetres, y up (the frame of {@link LayoutSolver.Placed}).
 */
public final class TapLabeler {
    public static final int CHAR = 0;
    public static final int DELETE = 1;

    public static final int HIT = 0, MISS = 1, SLIP = 2, REACH = 3, BACKSPACE = 4;

    /** How far past the edge of the meant key a tap may land and still be aim evidence (× pitch). */
    public static final double NEAR = 0.5;

    public static final class Event {
        public final int type;
        /** The slot the tap landed on ("" for a delete without a key). */
        public final String slot;
        public final char ch;
        /** Tap position, mm; NaN when unknown. */
        public final double x, y;
        public final long time;
        public final double strain, pRight;

        public Event(int type, String slot, char ch, double x, double y, long time, double strain, double pRight) {
            this.type = type;
            this.slot = slot == null ? "" : slot;
            this.ch = ch;
            this.x = x;
            this.y = y;
            this.time = time;
            this.strain = strain;
            this.pRight = pRight;
        }
    }

    public static final class Sample {
        /** The slot that was meant. */
        public final String slot;
        /** The slot the tap landed on. */
        public final String tapped;
        public final char meant;
        public final double x, y;
        public final long time;
        public final int kind;
        public final double strain, pRight;

        Sample(String slot, String tapped, char meant, Event e, int kind) {
            this.slot = slot;
            this.tapped = tapped;
            this.meant = meant;
            this.x = e.x;
            this.y = e.y;
            this.time = e.time;
            this.kind = kind;
            this.strain = e.strain;
            this.pRight = e.pRight;
        }

        public boolean correct() {
            return kind == HIT;
        }

        /** Evidence of where the aim for {@link #slot} lands. */
        public boolean aim() {
            return kind == HIT || kind == MISS || kind == BACKSPACE;
        }
    }

    /** Two letters typed one after the other, both right first time: which halves, and how long between. */
    public static final class Pair {
        public final String a, b;
        public final int padA, padB;
        public final long dt;

        Pair(String a, String b, int padA, int padB, long dt) {
            this.a = a;
            this.b = b;
            this.padA = padA;
            this.padB = padB;
            this.dt = dt;
        }
    }

    public static final class Result {
        public final List<Sample> samples = new ArrayList<>();
        public final List<Pair> pairs = new ArrayList<>();
        public int hits, misses, slips, reaches, accidentalBackspaces, ignoredBackspaces;
    }

    private final Map<String, LayoutSolver.Placed> keys;
    private final Map<Character, String> charSlots;
    private final String[] spaceSlots;
    private final double pitch;
    private final boolean split;

    /**
     * @param keys       placed keys by slot
     * @param charSlots  the slot that types each letter / punctuation character
     * @param spaceSlots the space slots (one, or one per half on the split keyboard)
     * @param pitch      key pitch, mm
     * @param split      the split keyboard (halves are clusters 0 and 1)
     */
    public TapLabeler(Map<String, LayoutSolver.Placed> keys, Map<Character, String> charSlots,
                      String[] spaceSlots, double pitch, boolean split) {
        this.keys = keys;
        this.charSlots = charSlots;
        this.spaceSlots = spaceSlots;
        this.pitch = pitch;
        this.split = split;
    }

    /** The slot that types c for a tap that landed on {@code tapped} (the space on the same half). */
    public String slotFor(char c, String tapped) {
        char lc = Character.toLowerCase(c);
        if (lc == ' ') {
            if (spaceSlots.length == 1) return spaceSlots[0];
            LayoutSolver.Placed t = keys.get(tapped);
            for (String s : spaceSlots) {
                LayoutSolver.Placed q = keys.get(s);
                if (q != null && t != null && q.cluster == t.cluster) return s;
            }
            return spaceSlots.length > 0 ? spaceSlots[0] : null;
        }
        String s = charSlots.get(lc);
        // a letter on both halves of the split: the key on the half the tap landed on
        LayoutSolver.Placed twin = s == null ? null : keys.get(s + Templates.TWIN);
        if (twin != null) {
            LayoutSolver.Placed t = keys.get(tapped);
            if (t != null && t.cluster == twin.cluster) return s + Templates.TWIN;
        }
        return s;
    }

    /** How far the point lies outside the key's rectangle, mm (0 inside). */
    public static double outside(LayoutSolver.Placed k, double x, double y) {
        double c = Math.cos(k.rot), s = Math.sin(k.rot);
        double dx = x - k.x, dy = y - k.y;
        double u = dx * c + dy * s, v = -dx * s + dy * c;
        double ou = Math.max(0, Math.abs(u) - k.w / 2), ov = Math.max(0, Math.abs(v) - k.h / 2);
        return Math.hypot(ou, ov);
    }

    /** How a tap on {@code tapped} at (x, y) relates to the key that was meant. */
    int classify(String meant, String tapped, double x, double y) {
        LayoutSolver.Placed m = keys.get(meant);
        if (m == null) return SLIP;
        if (meant.equals(tapped)) return HIT;
        LayoutSolver.Placed t = keys.get(tapped);
        if (split && t != null && t.cluster != m.cluster) return REACH;
        if (!Double.isFinite(x) || !Double.isFinite(y)) return SLIP;
        return outside(m, x, y) <= NEAR * pitch ? MISS : SLIP;
    }

    /** Substitution cost for typing {@code tappedSlot} when {@code want} was meant. */
    private double subCost(char typed, String tappedSlot, char want) {
        if (Character.toLowerCase(typed) == Character.toLowerCase(want)) return 0;
        String meant = slotFor(want, tappedSlot);
        LayoutSolver.Placed m = meant == null ? null : keys.get(meant);
        LayoutSolver.Placed t = keys.get(tappedSlot);
        if (m == null || t == null) return 1.0;
        double d = Math.hypot(m.x - t.x, m.y - t.y);
        return d <= 1.35 * pitch ? 0.8 : 1.4;
    }

    /** Labels one phrase's events (in the order they happened) against the phrase that was shown. */
    public Result label(String target, List<Event> events) {
        Result res = new Result();
        String tgt = target.toLowerCase();
        // replay: what's left in the field, and what each Backspace took away
        List<Event> stack = new ArrayList<>();
        List<Object[]> deletes = new ArrayList<>(); // {position, deleted char event, backspace event, isolated}
        // consecutive clean letters, for timing (cleared by any Backspace)
        Event prev = null;
        List<Event[]> rawPairs = new ArrayList<>();
        for (int ix = 0; ix < events.size(); ix++) {
            Event e = events.get(ix);
            if (e.type == CHAR) {
                stack.add(e);
                if (prev != null) rawPairs.add(new Event[]{prev, e});
                prev = e;
            } else {
                prev = null;
                if (!stack.isEmpty()) {
                    Event d = stack.remove(stack.size() - 1);
                    // an accident is one lone Backspace right after a letter, with the same letter
                    // typed again straight after it (deleting back to an earlier mistake takes a run)
                    Event before = ix > 0 ? events.get(ix - 1) : null;
                    Event after = ix + 1 < events.size() ? events.get(ix + 1) : null;
                    boolean isolated = before != null && before.type == CHAR && before == d
                            && after != null && after.type == CHAR
                            && Character.toLowerCase(after.ch) == Character.toLowerCase(d.ch);
                    deletes.add(new Object[]{stack.size(), d, e, isolated});
                }
            }
        }
        int n = stack.size(), m = tgt.length();
        double[][] dist = new double[n + 1][m + 1];
        for (int i = 0; i <= n; i++) dist[i][0] = i;
        for (int j = 0; j <= m; j++) dist[0][j] = j;
        for (int i = 1; i <= n; i++) {
            for (int j = 1; j <= m; j++) {
                Event e = stack.get(i - 1);
                double sub = dist[i - 1][j - 1] + subCost(e.ch, e.slot, tgt.charAt(j - 1));
                dist[i][j] = Math.min(sub, Math.min(dist[i - 1][j] + 1, dist[i][j - 1] + 1));
            }
        }
        int[] map = new int[n];
        java.util.Arrays.fill(map, -1);
        int i = n, j = m;
        while (i > 0 && j > 0) {
            Event e = stack.get(i - 1);
            double sub = dist[i - 1][j - 1] + subCost(e.ch, e.slot, tgt.charAt(j - 1));
            if (Math.abs(dist[i][j] - sub) < 1e-9) {
                map[i - 1] = j - 1;
                i--;
                j--;
            } else if (Math.abs(dist[i][j] - (dist[i - 1][j] + 1)) < 1e-9) {
                i--;
            } else {
                j--;
            }
        }
        // what's left in the field
        for (int k = 0; k < n; k++) {
            if (map[k] < 0) continue;
            add(res, stack.get(k), tgt.charAt(map[k]));
        }
        for (Object[] d : deletes) {
            int pos = (Integer) d[0];
            Event gone = (Event) d[1];
            Event bs = (Event) d[2];
            int at = pos < n ? map[pos] : -1;
            // the deleted tap aimed at whatever ended up in its place
            if (at >= 0) add(res, gone, tgt.charAt(at));
            // the Backspace press itself: only an accident counts, and only as a miss for the
            // key that was due next, and only if it landed close to that key
            boolean accidental = (Boolean) d[3] && at >= 0 && Character.toLowerCase(gone.ch) == tgt.charAt(at)
                    && Character.toLowerCase(stack.get(pos).ch) == tgt.charAt(at);
            if (accidental && at + 1 < m && Double.isFinite(bs.x) && Double.isFinite(bs.y)) {
                char next = tgt.charAt(at + 1);
                String meant = slotFor(next, bs.slot);
                LayoutSolver.Placed mk = meant == null ? null : keys.get(meant);
                LayoutSolver.Placed bk = keys.get(bs.slot);
                boolean sameHalf = !split || mk == null || bk == null || mk.cluster == bk.cluster;
                if (mk != null && sameHalf && outside(mk, bs.x, bs.y) <= NEAR * pitch) {
                    res.samples.add(new Sample(meant, bs.slot, next, bs, BACKSPACE));
                    res.accidentalBackspaces++;
                    continue;
                }
            }
            res.ignoredBackspaces++;
        }
        // timing between letters typed right first time
        for (Event[] p : rawPairs) {
            Event a = p[0], b = p[1];
            if (!isCleanLetter(res, a) || !isCleanLetter(res, b)) continue;
            LayoutSolver.Placed ka = keys.get(a.slot), kb = keys.get(b.slot);
            if (ka == null || kb == null) continue;
            long dt = b.time - a.time;
            if (dt <= 0) continue;
            res.pairs.add(new Pair(a.slot, b.slot, ka.cluster, kb.cluster, dt));
        }
        return res;
    }

    private boolean isCleanLetter(Result res, Event e) {
        if (!Character.isLetter(e.ch)) return false;
        for (Sample s : res.samples) {
            if (s.time == e.time && s.tapped.equals(e.slot)) return s.kind == HIT;
        }
        return false;
    }

    private void add(Result res, Event e, char meantCh) {
        String meant = slotFor(meantCh, e.slot);
        if (meant == null || keys.get(meant) == null) return;
        int kind = classify(meant, e.slot, e.x, e.y);
        res.samples.add(new Sample(meant, e.slot, meantCh, e, kind));
        switch (kind) {
            case HIT: res.hits++; break;
            case MISS: res.misses++; break;
            case REACH: res.reaches++; break;
            default: res.slips++; break;
        }
    }
}
