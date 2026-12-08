package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Swipe (gesture) typing: turns a finger path across the letter keys into words.
 *
 * Candidates are dictionary words whose first and last letters sit near where the
 * path starts and ends. Each is scored by the Gemini Build 15 cost model
 * (0.45 * shape + 0.30 * start + 0.25 * end, distances in key widths; a word
 * whose first or last key is more than 1.35 key widths from the path's ends is
 * rejected), with the path's letter-visit check kept as a rejection gate and
 * word frequency as a small tiebreak. Key positions come from the live layout,
 * so it works on any shape.
 */
public final class SwipeDecoder {
    private static final int N = 40;

    /**
     * Gemini Build 15 swipe cost model (all distances in key widths):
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
        List<String> out = new ArrayList<>();
        if (path.length < 4 || keys.isEmpty() || keyW <= 0) return out;
        float[] user = resample(path, N);
        double len = length(path);
        if (len < 0.45 * keyW) return out;

        List<Character> starts = nearKeys(keys, path[0], path[1], keyW);
        List<Character> ends = nearKeys(keys, path[path.length - 2], path[path.length - 1], keyW);

        final List<double[]> scored = new ArrayList<>(); // {score, index}
        for (char s : starts) {
            for (char e : ends) {
                int[] idx = byEnds.get(s * 128 + e);
                if (idx == null) continue;
                for (int i : idx) {
                    double sc = score(forms[i], dict.freqAt(i), user, len, keys, keyW,
                            path[0], path[1], path[path.length - 2], path[path.length - 1]);
                    if (!Double.isNaN(sc)) scored.add(new double[]{sc, i});
                }
            }
        }
        Collections.sort(scored, (a, b) -> Double.compare(a[0], b[0]));
        for (double[] r : scored) {
            String w = dict.word((int) r[1]);
            if (!out.contains(w)) out.add(w);
            if (out.size() >= max) break;
        }
        return out;
    }

    /** Lower is better; NaN when the word is clearly not what was swiped. */
    private static double score(String form, int freq, float[] user, double userLen,
                                Map<Character, float[]> keys, float keyW,
                                float startX, float startY, float endX, float endY) {
        // the keys the word passes through (a doubled letter is one stop)
        float[] ideal = new float[form.length() * 2];
        int m = 0;
        char prev = 0;
        for (int c = 0; c < form.length(); c++) {
            char ch = form.charAt(c);
            if (ch == prev) continue;
            float[] k = keys.get(ch);
            if (k == null) return Double.NaN;
            ideal[2 * m] = k[0];
            ideal[2 * m + 1] = k[1];
            m++;
            prev = ch;
        }
        if (m < 2) {
            // a word on one key (e.g. "ll") can't be swiped
            return Double.NaN;
        }
        float[] poly = new float[2 * m];
        System.arraycopy(ideal, 0, poly, 0, 2 * m);
        double idealLen = length(poly);
        if (idealLen > 2.4 * userLen + keyW || idealLen < 0.3 * userLen - keyW) return Double.NaN;

        // 1. location: how far apart the two paths are, point for point
        float[] q = resample(poly, N);
        double loc = 0;
        for (int i = 0; i < N; i++) loc += Math.hypot(user[2 * i] - q[2 * i], user[2 * i + 1] - q[2 * i + 1]);
        loc /= N * keyW;
        if (loc > 1.6) return Double.NaN;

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
        if (miss > 1.2) return Double.NaN; // a letter the path never visits: not this word

        // 3. endpoints (Gemini Build 15): how far the path starts/ends from the
        //    word's first/last keys, in key widths; too far away rejects the word
        float[] first = keys.get(form.charAt(0));
        float[] last = keys.get(form.charAt(form.length() - 1));
        double startDist = Math.hypot(startX - first[0], startY - first[1]) / keyW;
        double endDist = Math.hypot(endX - last[0], endY - last[1]) / keyW;
        if (startDist > MAX_END_DIST || endDist > MAX_END_DIST) return Double.NaN;

        // Gemini cost model: 0.45 * shape + 0.30 * start + 0.25 * end. Ranking by
        // this cost ascending is ranking by confidence = exp(-1.6 * cost)
        // descending; word frequency stays only as a small tiebreak.
        double totalCost = W_SHAPE * loc + W_START * startDist + W_END * endDist;
        double zipf = freq / 100.0;
        return totalCost - FREQ_TIEBREAK * zipf;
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
