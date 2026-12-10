package com.garrietta.crescent.core;

/**
 * How likely each letter is to come next, given the part of the word typed so far.
 *
 * Two sources are blended: the dictionary (every word that starts with the prefix,
 * weighted by how common it is) and letter trigrams, which still know something
 * when the prefix matches no word (a name, a typo already made, slang).
 */
public final class NextLetter {
    /** Letters a-z, then index 26 for the apostrophe. */
    public static final int N = 27;
    /** Share of the dictionary's opinion when the prefix matches at least one word. */
    static final double WORD_SHARE = 0.75;
    /** Smallest probability any letter gets, so no tap is ever impossible. */
    static final double FLOOR = 1e-4;
    /** Words scanned at most per prefix; only one- or two-letter prefixes come close. */
    private static final int SCAN_LIMIT = 9000;

    private final WordDict dict;
    private final LetterModel letters;
    private final double[] weight;
    /** Next-letter mass for the empty prefix and for each single letter. */
    private final double[][] head = new double[N + 1][];

    private String cachedPrefix;
    private double[] cachedMass;

    public NextLetter(WordDict dict, LetterModel letters) {
        this.dict = dict;
        this.letters = letters;
        int n = dict == null ? 0 : dict.size();
        weight = new double[n];
        // frequencies are zipf x100: ten times as common for every 100
        for (int i = 0; i < n; i++) weight[i] = Math.pow(10, (dict.freqAt(i) - 300) / 100.0);
        for (int i = 0; i <= N; i++) head[i] = new double[N];
        for (int i = 0; i < n; i++) {
            String w = dict.word(i);
            int c0 = index(w.charAt(0));
            if (c0 < 0) continue;
            head[N][c0] += weight[i];
            if (w.length() > 1) {
                int c1 = index(w.charAt(1));
                if (c1 >= 0) head[c0][c1] += weight[i];
            }
        }
    }

    /** a-z -> 0..25, apostrophe -> 26, anything else -> -1. */
    public static int index(char c) {
        char l = Character.toLowerCase(c);
        if (l >= 'a' && l <= 'z') return l - 'a';
        if (l == '\'' || l == '’') return 26;
        return -1;
    }

    /**
     * Natural-log probabilities of each next letter (a-z, apostrophe).
     *
     * @param prefix the word so far (letters and apostrophes; may be empty)
     * @param c1     character two before the cursor (space if none)
     * @param c2     character just before the cursor (space if none)
     */
    public double[] logProbs(String prefix, char c1, char c2) {
        double[] p = probs(prefix, c1, c2);
        double[] out = new double[N];
        for (int i = 0; i < N; i++) out[i] = Math.log(p[i]);
        return out;
    }

    /** Probabilities of each next letter (a-z, apostrophe); they sum to 1. */
    public double[] probs(String prefix, char c1, char c2) {
        String p = clean(prefix);
        double[] mass = mass(p);
        double total = 0;
        for (double m : mass) total += m;

        double[] tri = new double[N];
        double triTotal = 0;
        if (letters != null) {
            for (int i = 0; i < 26; i++) {
                tri[i] = Math.exp(letters.logProb(c1, c2, (char) ('a' + i)));
                triTotal += tri[i];
            }
        }
        double[] out = new double[N];
        double share = total > 0 ? WORD_SHARE : 0;
        if (triTotal <= 0) share = total > 0 ? 1 : 0;
        double sum = 0;
        for (int i = 0; i < N; i++) {
            double w = total > 0 ? mass[i] / total : 0;
            double t = triTotal > 0 ? tri[i] / triTotal : 0;
            double v = share * w + (1 - share) * t;
            if (share == 0 && triTotal <= 0) v = 1.0 / N;
            out[i] = Math.max(FLOOR, v);
            sum += out[i];
        }
        for (int i = 0; i < N; i++) out[i] /= sum;
        return out;
    }

    private static String clean(String prefix) {
        if (prefix == null) return "";
        StringBuilder b = new StringBuilder(prefix.length());
        for (int i = 0; i < prefix.length(); i++) {
            char c = Character.toLowerCase(prefix.charAt(i));
            if (c >= 'a' && c <= 'z') b.append(c);
            else if (c == '\'' || c == '’') b.append('\'');
        }
        return b.toString();
    }

    /** Unnormalised weight of each next letter over dictionary words starting with p. */
    private double[] mass(String p) {
        if (p.isEmpty()) return head[N];
        if (p.length() == 1) {
            int c = index(p.charAt(0));
            return c >= 0 && c < 26 ? head[c] : new double[N];
        }
        if (p.equals(cachedPrefix)) return cachedMass;
        double[] m = new double[N];
        if (dict != null) {
            int lo = firstAtLeast(p);
            int len = p.length();
            for (int i = lo, s = 0; i < dict.size() && s < SCAN_LIMIT; i++, s++) {
                String w = dict.word(i);
                if (!w.startsWith(p)) break;
                if (w.length() == len) continue;
                int c = index(w.charAt(len));
                if (c >= 0) m[c] += weight[i];
            }
        }
        cachedPrefix = p;
        cachedMass = m;
        return m;
    }

    private int firstAtLeast(String p) {
        int lo = 0, hi = dict.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (dict.word(mid).compareTo(p) < 0) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    /** For tests: the most likely next letter. */
    char best(String prefix, char c1, char c2) {
        double[] p = probs(prefix, c1, c2);
        int b = 0;
        for (int i = 1; i < N; i++) if (p[i] > p[b]) b = i;
        return b == 26 ? '\'' : (char) ('a' + b);
    }
}
