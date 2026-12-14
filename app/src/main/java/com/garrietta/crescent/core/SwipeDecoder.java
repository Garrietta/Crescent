package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Swipe (gesture) typing: turns a finger path across the letter keys into words.
 *
 * Candidates are dictionary words whose first and last letters sit near where the
 * path starts and ends. Each is scored by a cost model
 * (0.45 * shape + 0.30 * start + 0.25 * end, distances in key widths; a word
 * whose first or last key is more than 1.35 key widths from the path's ends is
 * rejected), with the path's letter-visit check kept as a rejection gate and
 * word frequency as a small tiebreak. Key positions come from the live layout,
 * so it works on any shape.
 *
 * <p>With a {@link SwipeMemory} it also learns the person's own way of swiping: a word's
 * personal templates compete with its ideal path for the shape cost (and can stand in for the
 * rejection gates when they match well), words with templates are considered even when the
 * swipe's ends are far from their first and last keys (and even when they are not in the
 * dictionary), words swiped often get a small bonus, and a word the person has corrected away
 * from loses to the word they wanted whenever both are in the running.
 */
public final class SwipeDecoder {
    private static final int N = 40;

    /**
     * Swipe cost model (all distances in key widths):
     * cost = 0.45 * shape + 0.30 * start + 0.25 * end, and a word's confidence
     * is exp(-1.6 * cost). A word is rejected when its first or last key sits
     * further than MAX_END_DIST key widths from the path's start or end.
     */
    public static final double W_SHAPE = 0.45;
    public static final double W_START = 0.30;
    public static final double W_END = 0.25;
    public static final double MAX_END_DIST = 1.35;
    public static final double CONFIDENCE_DECAY = 1.6;
    /**
     * Word frequency stays in the ranking, but only as a tiebreak: at the old
     * 0.45-per-Zipf weight it would swamp the new 0-1.46 cost range (a Zipf-7
     * word would gain -3.15), so it is scaled to 0.02 per Zipf unit (max -0.14).
     */
    public static final double FREQ_TIEBREAK = 0.02;

    /** Confidence of a word from its total cost: exp(-1.6 * cost). */
    public static double confidence(double totalCost) {
        return Math.exp(-CONFIDENCE_DECAY * totalCost);
    }

    private final WordDict dict;
    /** Letters-only form of each word (null when it has characters that are not keys). */
    private final String[] forms;
    /** Word indices by first and last letter. */
    private final Map<Integer, int[]> byEnds = new HashMap<>();
    /** Dictionary index of each swipeable word. */
    private final Map<String, Integer> indexOf = new HashMap<>();

    /** A personal template that matches this well (mean distance, key widths) vouches for the word on its own. */
    public static final double HABIT_MATCH = 0.6;
    /** Extra cost per time a word was corrected away from, when the word it lost to is also a candidate (max 4). */
    public static final double LOST_PENALTY = 0.07;

    public SwipeDecoder(WordDict dict) {
        this.dict = dict;
        int n = dict.size();
        forms = new String[n];
        Map<Integer, List<Integer>> tmp = new HashMap<>();
        for (int i = 0; i < n; i++) {
            String w = dict.word(i);
            StringBuilder b = new StringBuilder(w.length());
            boolean ok = true;
            for (int c = 0; c < w.length(); c++) {
                char ch = w.charAt(c);
                if (ch >= 'a' && ch <= 'z') b.append(ch);
                else if (ch != '\'' && ch != '-') { ok = false; break; }
            }
            if (!ok || b.length() < 2) continue;
            String f = b.toString();
            forms[i] = f;
            indexOf.put(w, i);
            int key = f.charAt(0) * 128 + f.charAt(f.length() - 1);
            tmp.computeIfAbsent(key, k -> new ArrayList<>()).add(i);
        }
        for (Map.Entry<Integer, List<Integer>> e : tmp.entrySet()) {
            List<Integer> l = e.getValue();
            int[] a = new int[l.size()];
            for (int i = 0; i < a.length; i++) a[i] = l.get(i);
            byEnds.put(e.getKey(), a);
        }
    }

    /**
     * @param path   x0, y0, x1, y1, ... in any unit (view pixels)
     * @param keys   letter -> {x, y} centre of its key, same unit
     * @param keyW   typical letter key width, same unit
     * @return best words first (lower case, as in the dictionary)
     */
    public List<String> decode(float[] path, Map<Character, float[]> keys, float keyW, int max) {
        return decode(path, keys, keyW, max, null);
    }

    /** A scored candidate: lower cost is better. */
    private static final class Cand {
        final String word;
        double cost;

        Cand(String word, double cost) {
            this.word = word;
            this.cost = cost;
        }
    }

    /**
     * As {@link #decode(float[], Map, float, int)}, using what {@code memory} has learned about
     * this person's swiping (null: the plain decoder, exactly as without it).
     */
    public List<String> decode(float[] path, Map<Character, float[]> keys, float keyW, int max, SwipeMemory memory) {
        List<String> out = new ArrayList<>();
        if (path.length < 4 || keys.isEmpty() || keyW <= 0) return out;
        float[] user = resample(path, N);
        float[] userM = memory != null ? resample(path, SwipeMemory.M) : null;
        double len = length(path);
        if (len < 0.45 * keyW) return out;
        float sx = path[0], sy = path[1], ex = path[path.length - 2], ey = path[path.length - 1];

        List<Character> starts = nearKeys(keys, sx, sy, keyW);
        List<Character> ends = nearKeys(keys, ex, ey, keyW);

        final List<Cand> scored = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (char s : starts) {
            for (char e : ends) {
                int[] idx = byEnds.get(s * 128 + e);
                if (idx == null) continue;
                for (int i : idx) {
                    String w = dict.word(i);
                    seen.add(w);
                    double sc = score(forms[i], w, dict.freqAt(i), user, userM, len, keys, keyW, sx, sy, ex, ey, memory);
                    if (!Double.isNaN(sc)) scored.add(new Cand(w, sc));
                }
            }
        }
        if (memory != null) {
            // words this person swipes their own way, or typed themselves (not in the dictionary)
            for (String w : memory.candidates(sx, sy, ex, ey, keys, keyW, 1.0)) {
                if (!seen.add(w)) continue;
                Integer i = indexOf.get(w);
                String f = i != null ? forms[i] : SwipeMemory.form(w);
                if (f == null) continue;
                double sc = score(f, w, i != null ? dict.freqAt(i) : 0, user, userM, len, keys, keyW, sx, sy, ex, ey, memory);
                if (!Double.isNaN(sc)) scored.add(new Cand(w, sc));
            }
            // a word the person corrected away from loses to the word they wanted, when both are in the running
            Set<String> inRunning = new HashSet<>();
            for (Cand c : scored) inRunning.add(c.word);
            for (Cand c : scored) {
                if (!memory.hasLosses(c.word)) continue;
                int worst = 0;
                for (String o : inRunning) if (!o.equals(c.word)) worst = Math.max(worst, memory.lostTo(c.word, o));
                if (worst > 0) c.cost += LOST_PENALTY * Math.min(worst, 4);
            }
        }
        Collections.sort(scored, (a, b) -> Double.compare(a.cost, b.cost));
        for (Cand r : scored) {
            if (!out.contains(r.word)) out.add(r.word);
            if (out.size() >= max) break;
        }
        return out;
    }

    /** Lower is better; NaN when the word is clearly not what was swiped. */
    private static double score(String form, String word, int freq, float[] user, float[] userM, double userLen,
                                Map<Character, float[]> keys, float keyW,
                                float startX, float startY, float endX, float endY, SwipeMemory memory) {
        // the keys the word passes through (a doubled letter is one stop)
        float[] poly = SwipeMemory.idealPoly(form, keys);
        if (poly == null) {
            // a letter without a key, or a word on one key (e.g. "ll"): can't be swiped
            return Double.NaN;
        }
        int m = poly.length / 2;
        // the person's own way of swiping this word, if learned
        double[] habit = memory != null ? memory.match(word, resample(poly, SwipeMemory.M), userM, keyW) : null;
        boolean vouched = habit != null && habit[0] < HABIT_MATCH;
        double idealLen = length(poly);
        if (!vouched && (idealLen > 2.4 * userLen + keyW || idealLen < 0.3 * userLen - keyW)) return Double.NaN;

        // 1. location: how far apart the two paths are, point for point
        float[] q = resample(poly, N);
        double loc = 0;
        for (int i = 0; i < N; i++) loc += Math.hypot(user[2 * i] - q[2 * i], user[2 * i + 1] - q[2 * i + 1]);
        loc /= N * keyW;
        if (loc > 1.6 && !vouched) return Double.NaN;

        // 2. every letter visited, in order: best monotonic match of letters to path points
        //    (dynamic programming; the first letter at the start, the last at the end)
        double[] prevRow = new double[N];
        double[] cur = new double[N];
        int[][] arg = new int[m][N];
        for (int i = 0; i < N; i++) {
            double dd = Math.hypot(user[2 * i] - poly[0], user[2 * i + 1] - poly[1]) / keyW;
            prevRow[i] = i == 0 ? dd * dd : Double.MAX_VALUE;
        }
        for (int j = 1; j < m; j++) {
            double bestPrev = Double.MAX_VALUE;
            int bestAt = 0;
            for (int i = 0; i < N; i++) {
                if (prevRow[i] < bestPrev) { bestPrev = prevRow[i]; bestAt = i; }
                double dd = Math.hypot(user[2 * i] - poly[2 * j], user[2 * i + 1] - poly[2 * j + 1]) / keyW;
                boolean allowed = j < m - 1 || i == N - 1;
                cur[i] = allowed && bestPrev < Double.MAX_VALUE ? bestPrev + dd * dd : Double.MAX_VALUE;
                arg[j][i] = bestAt;
            }
            double[] t = prevRow; prevRow = cur; cur = t;
        }
        // walk back to read each letter's distance from the path
        double miss = 0;
        int at = N - 1;
        for (int j = m - 1; j >= 0; j--) {
            double a = Math.hypot(user[2 * at] - poly[2 * j], user[2 * at + 1] - poly[2 * j + 1]) / keyW;
            if (a > 0.55) miss += (a - 0.55) * (a - 0.55);
            if (j > 0) at = arg[j][at];
        }
        if (miss > 1.2 && !vouched) return Double.NaN; // a letter the path never visits: not this word

        // 3. endpoints: how far the path starts/ends from the
        //    word's first/last keys, in key widths; too far away rejects the word
        float[] first = keys.get(form.charAt(0));
        float[] last = keys.get(form.charAt(form.length() - 1));
        double startDist = Math.hypot(startX - first[0], startY - first[1]) / keyW;
        double endDist = Math.hypot(endX - last[0], endY - last[1]) / keyW;
        double shape = loc;
        if (habit != null) {
            // a learned habit: the swipe is compared with how this person draws the word too
            shape = Math.min(loc, habit[0]);
            if (vouched) {
                startDist = Math.min(startDist, habit[1]);
                endDist = Math.min(endDist, habit[2]);
            }
        }
        if (startDist > MAX_END_DIST || endDist > MAX_END_DIST) return Double.NaN;

        // cost: 0.45 * shape + 0.30 * start + 0.25 * end. Ranking by
        // this cost ascending is ranking by confidence = exp(-1.6 * cost)
        // descending; word frequency stays only as a small tiebreak.
        double totalCost = W_SHAPE * shape + W_START * startDist + W_END * endDist;
        double zipf = freq / 100.0;
        double personal = memory != null ? memory.familiarity(word) : 0;
        return totalCost - FREQ_TIEBREAK * zipf + personal;
    }

    private static List<Character> nearKeys(Map<Character, float[]> keys, float x, float y, float keyW) {
        List<double[]> d = new ArrayList<>();
        for (Map.Entry<Character, float[]> e : keys.entrySet()) {
            double dist = Math.hypot(e.getValue()[0] - x, e.getValue()[1] - y);
            d.add(new double[]{dist, e.getKey()});
        }
        Collections.sort(d, (a, b) -> Double.compare(a[0], b[0]));
        List<Character> out = new ArrayList<>();
        double nearest = d.isEmpty() ? 0 : d.get(0)[0];
        for (double[] r : d) {
            if (out.size() >= 3) break;
            if (out.isEmpty() || r[0] < Math.max(0.85 * keyW, nearest + 0.4 * keyW)) out.add((char) r[1]);
        }
        return out;
    }

    private static double length(float[] p) {
        double l = 0;
        for (int i = 2; i + 1 < p.length; i += 2) l += Math.hypot(p[i] - p[i - 2], p[i + 1] - p[i - 1]);
        return l;
    }

    /** n points evenly spaced along the polyline. */
    static float[] resample(float[] p, int n) {
        float[] out = new float[2 * n];
        int pts = p.length / 2;
        double total = length(p);
        if (pts < 2 || total < 1e-6) {
            for (int i = 0; i < n; i++) { out[2 * i] = p[0]; out[2 * i + 1] = p[1]; }
            return out;
        }
        double step = total / (n - 1);
        int seg = 0;
        double segStart = 0;
        double segLen = Math.hypot(p[2] - p[0], p[3] - p[1]);
        for (int i = 0; i < n; i++) {
            double t = Math.min(total, i * step);
            while (seg < pts - 2 && segStart + segLen < t) {
                segStart += segLen;
                seg++;
                segLen = Math.hypot(p[2 * seg + 2] - p[2 * seg], p[2 * seg + 3] - p[2 * seg + 1]);
            }
            double f = segLen < 1e-9 ? 0 : Math.max(0, Math.min(1, (t - segStart) / segLen));
            out[2 * i] = (float) (p[2 * seg] + (p[2 * seg + 2] - p[2 * seg]) * f);
            out[2 * i + 1] = (float) (p[2 * seg + 1] + (p[2 * seg + 3] - p[2 * seg + 1]) * f);
        }
        return out;
    }
}
