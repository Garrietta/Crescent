package com.garrietta.crescent.core;

/**
 * English letter trigram model, P(next letter | two previous letters), used to
 * settle taps that land between two keys. Built from word frequencies
 * (wordfreq, CC BY-SA 4.0) and stored as 27^3 quantised bytes:
 * value = round(-log2(p) * 8), alphabet a-z plus space.
 */
public final class LetterModel {
    public static final int N = 27;
    private final byte[] q;

    public LetterModel(byte[] data) {
        if (data == null || data.length != N * N * N) throw new IllegalArgumentException("bad model");
        q = data;
    }

    public static int index(char c) {
        char l = Character.toLowerCase(c);
        if (l >= 'a' && l <= 'z') return l - 'a';
        return 26;
    }

    /** Natural-log probability of {@code c3} following {@code c1 c2}. */
    public double logProb(char c1, char c2, char c3) {
        int i = (index(c1) * N + index(c2)) * N + index(c3);
        int v = q[i] & 0xFF;
        return -(v / 8.0) * Math.log(2);
    }

    /**
     * Chooses between candidate letters for one tap.
     *
     * @param letters   candidate letters
     * @param touchLogL log-likelihood of the touch for each candidate (from the key geometry)
     * @param prev1     character two before the cursor (space if none)
     * @param prev2     character just before the cursor (space if none)
     * @param weight    how much language context counts (0 = geometry only)
     * @return index of the best candidate
     */
    public int choose(char[] letters, double[] touchLogL, char prev1, char prev2, double weight) {
        int best = 0;
        double bestScore = -Double.MAX_VALUE;
        for (int i = 0; i < letters.length; i++) {
            double s = touchLogL[i] + weight * logProb(prev1, prev2, letters[i]);
            if (s > bestScore) {
                bestScore = s;
                best = i;
            }
        }
        return best;
    }
}
