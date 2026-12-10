package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Turns everyday typing into labelled taps, one finished word at a time.
 *
 * A raw tap only says which key was hit, not which key was meant. Once a word is
 * finished, the word that ends up in the text (after autocorrect, or a suggestion
 * the person picked) says what each tap was for:
 * - letters that survived are aim samples for the key that was hit;
 * - letters autocorrect replaced are misses: the tap was meant for the replacement's key;
 * - a letter deleted and retyped as a different one was a miss for the new letter;
 * - taps deleted for good, and words the text no longer matches, teach nothing.
 *
 * Samples are held back one word, so undoing an autocorrect can still take back
 * the misses it implied. Pure logic: the caller supplies the taps and the words.
 */
public final class WordLearner {

    /** A deleted letter followed this quickly by a different one was probably a slip. */
    public static final long RETYPE_MS = 3000;
    /** Weight of a miss sample (where a key was aimed at but not hit). */
    public static final double MISS_WEIGHT = 0.7;
    /** Weight of taps in a word the dictionary doesn't know (a name, slang - or a typo). */
    public static final double UNKNOWN_WEIGHT = 0.35;

    public static final class Tap {
        public final String slot;
        public final char ch;
        public final double x, y, strain, pRight;
        public final long time;
        /** The letter deleted just before this one was typed in its place, if any. */
        Tap replaced;

        public Tap(String slot, char ch, double x, double y, double strain, double pRight, long time) {
            this.slot = slot;
            this.ch = Character.toLowerCase(ch);
            this.x = x;
            this.y = y;
            this.strain = strain;
            this.pRight = pRight;
            this.time = time;
        }
    }

    /** One labelled tap: {@code tap} was aimed at the key for {@code intended}. */
    public static final class Sample {
        public final char intended;
        public final Tap tap;
        public final double weight;
        /** True when the tap landed on a different key than the one meant. */
        public final boolean miss;

        Sample(char intended, Tap tap, double weight, boolean miss) {
            this.intended = intended;
            this.tap = tap;
            this.weight = weight;
            this.miss = miss;
        }
    }

    private final ArrayList<Tap> word = new ArrayList<>();
    private Tap deleted;
    private long deletedAt;
    /** Backspaces since the last letter: only a single one is a slip being fixed. */
    private int deletesInRow;
    private List<Sample> pending = Collections.emptyList();

    /**
     * A letter was typed. Returns the previous word's samples, now safe to learn from
     * (empty if there are none).
     */
    public List<Sample> letter(Tap t) {
        if (deleted != null && deletesInRow == 1 && t.time - deletedAt <= RETYPE_MS && deleted.ch != t.ch) t.replaced = deleted;
        deleted = null;
        deletesInRow = 0;
        word.add(t);
        return flush();
    }

    /** Backspace: the last letter of the word is gone. */
    public void delete(long time) {
        deletesInRow++;
        if (word.isEmpty()) {
            deleted = null;
            return;
        }
        deleted = word.remove(word.size() - 1);
        deletedAt = time;
    }

    /** The text changed in a way taps can't account for (cursor moved, swipe, paste). */
    public void breakWord() {
        word.clear();
        deleted = null;
        deletesInRow = 0;
    }

    /** The last word's autocorrect was undone: what it implied was wrong. */
    public void revert() {
        pending = Collections.emptyList();
    }

    /** Samples waiting for the next word, handed over now (end of a typing session). */
    public List<Sample> flush() {
        List<Sample> out = pending;
        pending = Collections.emptyList();
        return out;
    }

    /** Letters typed in the current word so far, for tests and checks. */
    public String typed() {
        StringBuilder b = new StringBuilder(word.size());
        for (Tap t : word) b.append(t.ch);
        return b.toString();
    }

    /**
     * The current word is finished.
     *
     * @param typed  the word as typed, read from the text before any correction
     * @param result the word now in the text (the correction or picked suggestion, or {@code typed})
     * @param known  whether {@code result} is a real word (dictionary or personal)
     */
    public void commit(String typed, String result, boolean known) {
        if (word.isEmpty()) {
            deleted = null;
            return;
        }
        List<Tap> taps = new ArrayList<>(word);
        word.clear();
        deleted = null;
        String s = letters(typed);
        String f = letters(result);
        StringBuilder mine = new StringBuilder(taps.size());
        for (Tap t : taps) if (Character.isLetter(t.ch)) mine.append(t.ch);
        // the taps must be exactly this word, or something else edited the text
        if (s.isEmpty() || !s.contentEquals(mine) || taps.size() != s.length()) return;

        List<Sample> out = new ArrayList<>();
        if (f.equals(s) || (f.startsWith(s) && known)) {
            double w = known ? 1.0 : UNKNOWN_WEIGHT;
            for (Tap t : taps) {
                out.add(new Sample(t.ch, t, w, false));
                if (t.replaced != null && known) out.add(new Sample(t.ch, t.replaced, MISS_WEIGHT, true));
            }
        } else if (known) {
            if (table(s, f)[s.length()][f.length()] > Math.max(1, s.length() / 3)) return; // too different to tell what was meant
            int[][] ops = align(s, f);
            for (int[] op : ops) {
                Tap t = taps.get(op[1]);
                if (op[0] == MATCH) {
                    out.add(new Sample(t.ch, t, 1.0, false));
                    if (t.replaced != null) out.add(new Sample(t.ch, t.replaced, MISS_WEIGHT, true));
                } else if (op[0] == SUB) {
                    out.add(new Sample(f.charAt(op[2]), t, MISS_WEIGHT, true));
                }
                // swapped, extra and missing letters say nothing about where a key is
            }
        }
        pending = out;
    }

    private static String letters(String w) {
        if (w == null) return "";
        StringBuilder b = new StringBuilder(w.length());
        for (int i = 0; i < w.length(); i++) {
            char c = Character.toLowerCase(w.charAt(i));
            if (Character.isLetter(c)) b.append(c);
        }
        return b.toString();
    }

    static final int MATCH = 0, SUB = 1, OTHER = 2;

    /**
     * Optimal alignment of typed letters s to result f. Returns, for each letter of s,
     * {op, index in s, index in f}; letters of f with no tap are left out.
     */
    static int[][] align(String s, String f) {
        int n = s.length(), m = f.length();
        int[][] d = table(s, f);
        ArrayList<int[]> ops = new ArrayList<>();
        int i = n, j = m;
        while (i > 0) {
            if (j > 0) {
                int c = s.charAt(i - 1) == f.charAt(j - 1) ? 0 : 1;
                if (d[i][j] == d[i - 1][j - 1] + c) {
                    ops.add(new int[]{c == 0 ? MATCH : SUB, i - 1, j - 1});
                    i--;
                    j--;
                    continue;
                }
                if (i > 1 && j > 1 && s.charAt(i - 1) == f.charAt(j - 2) && s.charAt(i - 2) == f.charAt(j - 1)
                        && d[i][j] == d[i - 2][j - 2] + 1) {
                    ops.add(new int[]{OTHER, i - 1, j - 2});
                    ops.add(new int[]{OTHER, i - 2, j - 1});
                    i -= 2;
                    j -= 2;
                    continue;
                }
                if (d[i][j] == d[i][j - 1] + 1) {
                    j--; // a letter of the result nobody typed
                    continue;
                }
            }
            ops.add(new int[]{OTHER, i - 1, -1}); // a typed letter the result dropped
            i--;
        }
        Collections.reverse(ops);
        return ops.toArray(new int[0][]);
    }

    /** Edit-distance table (substitution, insertion, deletion, adjacent swap all cost 1). */
    static int[][] table(String s, String f) {
        int n = s.length(), m = f.length();
        int[][] d = new int[n + 1][m + 1];
        for (int i = 0; i <= n; i++) d[i][0] = i;
        for (int j = 0; j <= m; j++) d[0][j] = j;
        for (int i = 1; i <= n; i++) {
            for (int j = 1; j <= m; j++) {
                int c = s.charAt(i - 1) == f.charAt(j - 1) ? 0 : 1;
                int v = Math.min(d[i - 1][j - 1] + c, Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1));
                if (i > 1 && j > 1 && s.charAt(i - 1) == f.charAt(j - 2) && s.charAt(i - 2) == f.charAt(j - 1)) {
                    v = Math.min(v, d[i - 2][j - 2] + 1);
                }
                d[i][j] = v;
            }
        }
        return d;
    }
}
