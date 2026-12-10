package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Autocorrect that knows the keyboard: a weighted edit distance where hitting a
 * neighbouring key, doubling a letter, swapping two letters or skipping an
 * apostrophe are cheap mistakes, combined with how common each word is.
 */
public final class Corrector {

    public static final class Candidate {
        public final String word;
        public final double cost;
        public final int freq;
        public final double score;

        Candidate(String word, double cost, int freq) {
            this.word = word;
            this.cost = cost;
            this.freq = freq;
            this.score = cost * 3.0 - freq / 100.0;
        }
    }

    /**
     * Which letters sit next to which, and how cheap a slip between them is. Built from
     * the keys actually on screen when there is a layout (a split keyboard's halves are
     * not neighbours, however close the letters are on a QWERTY grid), else a QWERTY grid.
     */
    public static final class Neighbours {
        /** Slip cost between two letters, a-z by a-z; 1 = not neighbours. */
        final double[] cost = new double[26 * 26];

        private Neighbours() {
        }

        boolean adjacent(char a, char b) {
            return slip(a, b) < 1.0;
        }

        double slip(char a, char b) {
            if (a < 'a' || a > 'z' || b < 'a' || b > 'z') return 1.0;
            return cost[(a - 'a') * 26 + (b - 'a')];
        }

        /** A plain QWERTY grid, staggered like a phone keyboard. */
        public static Neighbours qwerty() {
            String[] rows = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
            double[] indent = {0.5, 1.0, 2.0};
            double[] x = new double[26], y = new double[26];
            int[] half = new int[26];
            for (int r = 0; r < 3; r++) {
                for (int i = 0; i < rows[r].length(); i++) {
                    int c = rows[r].charAt(i) - 'a';
                    x[c] = indent[r] + i;
                    y[c] = r;
                    half[c] = -1;
                }
            }
            return build(x, y, half, 1.0);
        }

        /**
         * From key centres on screen.
         *
         * @param x,y   centre of each letter's key (a-z), NaN if it has none
         * @param half  which half of a split keyboard the key is on (0 / 1), -1 if not split
         * @param pitch distance between neighbouring key centres (same units as x, y)
         */
        public static Neighbours build(double[] x, double[] y, int[] half, double pitch) {
            char[] ls = new char[26];
            for (int i = 0; i < 26; i++) ls[i] = (char) ('a' + i);
            return build(ls, x, y, half, pitch);
        }

        /**
         * From every letter key on screen, one entry per key, so a letter on both halves of a
         * split keyboard neighbours the letters around either of its keys.
         */
        public static Neighbours build(char[] letters, double[] x, double[] y, int[] half, double pitch) {
            Neighbours n = new Neighbours();
            java.util.Arrays.fill(n.cost, 1.0);
            for (int a = 0; a < 26; a++) n.cost[a * 27] = 0;
            for (int i = 0; i < letters.length; i++) {
                int a = Character.toLowerCase(letters[i]) - 'a';
                if (a < 0 || a >= 26 || !Double.isFinite(x[i])) continue;
                for (int j = 0; j < letters.length; j++) {
                    int b = Character.toLowerCase(letters[j]) - 'a';
                    if (b < 0 || b >= 26 || a == b || !Double.isFinite(x[j]) || pitch <= 0) continue;
                    if (half[i] >= 0 && half[j] >= 0 && half[i] != half[j]) continue;
                    double d = Math.hypot(x[i] - x[j], y[i] - y[j]) / pitch;
                    // touching keys are the classic slip; a key further along the same row less so
                    double v = d <= 1.3 ? 0.55 : d <= 1.75 ? 0.8 : 1.0;
                    if (v < n.cost[a * 26 + b]) n.cost[a * 26 + b] = v;
                }
            }
            return n;
        }
    }

    private static final Neighbours QWERTY = Neighbours.qwerty();

    private static final java.util.Map<String, String> FIXED = new java.util.HashMap<>();

    static {
        String[] pairs = {
            "i", "I", "im", "I'm", "ive", "I've", "dont", "don't", "doesnt", "doesn't", "didnt", "didn't",
            "isnt", "isn't", "arent", "aren't", "wasnt", "wasn't", "werent", "weren't", "cant", "can't",
            "couldnt", "couldn't", "shouldnt", "shouldn't", "wouldnt", "wouldn't", "havent", "haven't",
            "hasnt", "hasn't", "hadnt", "hadn't", "wont", "won't", "youre", "you're", "youve", "you've",
            "youll", "you'll", "youd", "you'd", "theyre", "they're", "theyve", "they've", "theyll", "they'll",
            "thats", "that's", "whats", "what's", "wheres", "where's", "theres", "there's", "heres", "here's",
            "shes", "she's", "weve", "we've", "itll", "it'll", "aint", "ain't",
        };
        for (int i = 0; i < pairs.length; i += 2) FIXED.put(pairs[i], pairs[i + 1]);
    }

    private final WordDict dict;
    private volatile Neighbours keys = QWERTY;

    public Corrector(WordDict dict) {
        this.dict = dict;
    }

    /** Use the keyboard that's on screen to judge which slips are easy (null: QWERTY grid). */
    public void setNeighbours(Neighbours n) {
        keys = n == null ? QWERTY : n;
    }

    static double distance(String typed, String cand, double max) {
        return distance(typed, cand, max, QWERTY);
    }

    /** Weighted optimal-string-alignment distance; returns > max as soon as it can't be <= max. */
    static double distance(String typed, String cand, double max, Neighbours nb) {
        int n = typed.length(), m = cand.length();
        double[] prev2 = new double[m + 1], prev = new double[m + 1], cur = new double[m + 1];
        prev[0] = 0;
        for (int j = 1; j <= m; j++) prev[j] = prev[j - 1] + insCost(cand, j - 1);
        double prevMin = 0;
        for (int i = 1; i <= n; i++) {
            char t = typed.charAt(i - 1);
            cur[0] = prev[0] + delCost(typed, i - 1, nb);
            double rowMin = cur[0];
            for (int j = 1; j <= m; j++) {
                char c = cand.charAt(j - 1);
                double v = prev[j - 1] + (t == c ? 0 : nb.slip(t, c));
                v = Math.min(v, prev[j] + delCost(typed, i - 1, nb));
                v = Math.min(v, cur[j - 1] + insCost(cand, j - 1));
                if (i > 1 && j > 1 && t == cand.charAt(j - 2) && typed.charAt(i - 2) == c && t != c) {
                    v = Math.min(v, prev2[j - 2] + 0.6);
                }
                cur[j] = v;
                if (v < rowMin) rowMin = v;
            }
            // a swap can reach back two rows, so give up only when two rows in a row are over budget
            if (rowMin > max && prevMin > max) return max + 1;
            prevMin = rowMin;
            double[] tmp = prev2;
            prev2 = prev;
            prev = cur;
            cur = tmp;
        }
        return prev[m];
    }

    /** Cost of an extra character in what was typed. */
    private static double delCost(String typed, int i, Neighbours nb) {
        char c = typed.charAt(i);
        if (i > 0 && typed.charAt(i - 1) == c) return 0.4;                      // "helllo"
        if (i > 0 && nb.adjacent(typed.charAt(i - 1), c)) return 0.7;           // brushed a neighbour
        if (i + 1 < typed.length() && nb.adjacent(typed.charAt(i + 1), c)) return 0.7;
        return 1.0;
    }

    /** Cost of a character the user didn't type. */
    private static double insCost(String cand, int j) {
        char c = cand.charAt(j);
        if (c == '\'') return 0.2;                                               // "dont" -> "don't"
        if (j > 0 && cand.charAt(j - 1) == c) return 0.45;                      // "leter" -> "letter"
        return 1.0;
    }

    /** Best few dictionary words for what was typed, best first. */
    public List<Candidate> top(String typed, int n, double maxCost) {
        String t = typed.toLowerCase();
        List<Candidate> out = new ArrayList<>();
        int len = t.length();
        if (len == 0) return out;
        int spread = maxCost >= 1.5 ? 2 : 1;
        Neighbours nb = keys;
        for (int l = Math.max(1, len - spread); l <= len + spread; l++) {
            for (int idx : dict.ofLength(l)) {
                String w = dict.word(idx);
                char f = w.charAt(0), g = t.charAt(0);
                // first letter must match, be a neighbour, or be swapped with the second
                if (f != g && !nb.adjacent(f, g) && !(len > 1 && f == t.charAt(1))) continue;
                if (w.equals(t)) continue;
                double d = distance(t, w, maxCost, nb);
                if (d <= maxCost) out.add(new Candidate(w, d, dict.freqAt(idx)));
            }
        }
        Collections.sort(out, (a, b) -> Double.compare(a.score, b.score));
        return out.size() > n ? new ArrayList<>(out.subList(0, n)) : out;
    }

    public Candidate best(String typed, double maxCost) {
        List<Candidate> c = top(typed, 1, maxCost);
        return c.isEmpty() ? null : c.get(0);
    }

    /**
     * Should {@code typed} be replaced, and by what? Handles words the dictionary
     * doesn't know, plus common misspellings that do appear in it ("teh", "dont")
     * when a far more common word is one cheap slip away.
     */
    public Candidate autocorrect(String typed) {
        String t = typed.toLowerCase();
        String fixed = FIXED.get(t);
        if (fixed != null && !fixed.equals(typed)) return new Candidate(fixed, 0.1, 900);
        if (t.length() < 2) return null;
        int own = dict.frequency(t);
        if (own == 0) {
            Candidate b = best(t, maxCostFor(t.length()));
            return (b != null && b.freq >= 250) ? b : null;
        }
        if (own > 380) return null;
        Candidate b = best(t, 0.65);
        return (b != null && b.freq >= own + 200) ? b : null;
    }

    /** How far a typo may be from the real word, by word length. */
    public static double maxCostFor(int len) {
        if (len <= 2) return 0.45;
        if (len <= 3) return 0.65;
        if (len <= 5) return 1.15;
        if (len <= 8) return 1.6;
        return 2.0;
    }
}
