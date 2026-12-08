package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Sorted English word list with frequencies (zipf x100) for word completion. */
public final class WordDict {
    private final String[] words;
    private final int[] freq;
    /** Word indices grouped by length, for fast fuzzy matching. */
    private final int[][] byLength;

    private WordDict(String[] words, int[] freq) {
        this.words = words;
        this.freq = freq;
        int maxLen = 0;
        for (String w : words) maxLen = Math.max(maxLen, w.length());
        int[] counts = new int[maxLen + 1];
        for (String w : words) counts[w.length()]++;
        byLength = new int[maxLen + 1][];
        for (int l = 0; l <= maxLen; l++) byLength[l] = new int[counts[l]];
        int[] fill = new int[maxLen + 1];
        for (int i = 0; i < words.length; i++) {
            int l = words[i].length();
            byLength[l][fill[l]++] = i;
        }
    }

    public String word(int i) {
        return words[i];
    }

    public int freqAt(int i) {
        return freq[i];
    }

    /** Indices of words with exactly this length (empty if none). */
    public int[] ofLength(int len) {
        if (len < 0 || len >= byLength.length) return new int[0];
        return byLength[len];
    }

    /** Parses "word\tfreq" lines that are already sorted alphabetically. */
    public static WordDict parse(String text) {
        String[] lines = text.split("\n");
        ArrayList<String> w = new ArrayList<>(lines.length);
        int[] f = new int[lines.length];
        int n = 0;
        for (String line : lines) {
            int t = line.indexOf('\t');
            if (t <= 0) continue;
            w.add(line.substring(0, t));
            try {
                f[n] = Integer.parseInt(line.substring(t + 1).trim());
            } catch (NumberFormatException e) {
                f[n] = 0;
            }
            n++;
        }
        return new WordDict(w.toArray(new String[0]), Arrays.copyOf(f, n));
    }

    public int size() {
        return words.length;
    }

    public int frequency(String word) {
        int i = Arrays.binarySearch(words, word.toLowerCase());
        return i >= 0 ? freq[i] : 0;
    }

    public boolean contains(String word) {
        return Arrays.binarySearch(words, word.toLowerCase()) >= 0;
    }

    /** Most frequent words starting with {@code prefix} (longer than it), best first. */
    public List<String> complete(String prefix, int max) {
        List<String> out = new ArrayList<>();
        String p = prefix.toLowerCase();
        if (p.isEmpty()) return out;
        int lo = Arrays.binarySearch(words, p);
        if (lo < 0) lo = -lo - 1;
        int[] bestIdx = new int[max];
        Arrays.fill(bestIdx, -1);
        int scanned = 0;
        for (int i = lo; i < words.length && words[i].startsWith(p) && scanned < 6000; i++, scanned++) {
            if (words[i].length() == p.length()) continue;
            for (int k = 0; k < max; k++) {
                if (bestIdx[k] < 0 || freq[i] > freq[bestIdx[k]]) {
                    System.arraycopy(bestIdx, k, bestIdx, k + 1, max - k - 1);
                    bestIdx[k] = i;
                    break;
                }
            }
        }
        for (int k = 0; k < max; k++) if (bestIdx[k] >= 0) out.add(words[bestIdx[k]]);
        return out;
    }
}
