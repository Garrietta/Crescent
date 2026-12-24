package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * The emoji set by category, and search over each emoji's words (its name, short names and
 * tags, from assets/emoji.tsv). Pure Java so it can be tested on the JVM.
 *
 * <p>A search matches when every word of the query starts one of the emoji's words (or, for
 * three letters or more, appears inside one). The emoji's own name counts most, then a whole
 * word over the start of one, then where it falls in the usual order.
 */
public final class EmojiSearch {

    public static final String[] CATEGORY_NAMES = {
            "Smileys & emotion", "People & body", "Animals & nature", "Food & drink",
            "Travel & places", "Activities", "Objects", "Symbols", "Flags",
    };
    public static final String[] CATEGORY_ICONS = {"😀", "👋", "🐶", "🍔", "🚗", "⚽", "💡", "🔣", "🏳️"};

    public static final class Entry {
        public final String emoji;
        public final int category;
        /** Lower case; the first is the name. */
        public final String[] words;

        Entry(String emoji, int category, String[] words) {
            this.emoji = emoji;
            this.category = category;
            this.words = words;
        }
    }

    private final List<Entry> entries;

    private EmojiSearch(List<Entry> entries) {
        this.entries = entries;
    }

    /** Parses the asset ("emoji TAB category TAB word,word,..."), keeping only what [shows] can draw. */
    public static EmojiSearch parse(String tsv, Predicate<String> shows) {
        List<Entry> out = new ArrayList<>();
        for (String line : tsv.split("\n")) {
            if (line.isEmpty() || line.charAt(0) == '#') continue;
            String[] f = line.split("\t");
            if (f.length < 3) continue;
            int c;
            try {
                c = Integer.parseInt(f[1].trim());
            } catch (NumberFormatException e) {
                continue;
            }
            if (c < 0 || c >= CATEGORY_NAMES.length) continue;
            if (shows != null && !shows.test(f[0])) continue;
            out.add(new Entry(f[0], c, f[2].trim().toLowerCase(Locale.ROOT).split(",")));
        }
        return new EmojiSearch(out);
    }

    public int size() {
        return entries.size();
    }

    public List<Entry> entries() {
        return entries;
    }

    /** Every emoji in [category], in the usual order. */
    public List<String> category(int category) {
        List<String> out = new ArrayList<>();
        for (Entry e : entries) if (e.category == category) out.add(e.emoji);
        return out;
    }

    /** The categories that have any emoji, in order. */
    public int[] categories() {
        boolean[] has = new boolean[CATEGORY_NAMES.length];
        for (Entry e : entries) has[e.category] = true;
        int n = 0;
        for (boolean b : has) if (b) n++;
        int[] out = new int[n];
        int i = 0;
        for (int c = 0; c < has.length; c++) if (has[c]) out[i++] = c;
        return out;
    }

    /** The name of [emoji] ("grinning face"), or null. */
    public String name(String emoji) {
        for (Entry e : entries) if (e.emoji.equals(emoji)) return e.words[0];
        return null;
    }

    /** Query split into lower-case words of letters and digits. */
    public static String[] terms(String query) {
        String q = query == null ? "" : query.toLowerCase(Locale.ROOT);
        List<String> t = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < q.length(); i++) {
            char ch = q.charAt(i);
            if (Character.isLetterOrDigit(ch) || ch == '\'') {
                sb.append(ch);
            } else if (sb.length() > 0) {
                t.add(sb.toString());
                sb.setLength(0);
            }
        }
        if (sb.length() > 0) t.add(sb.toString());
        return t.toArray(new String[0]);
    }

    /** The best matches for [query], best first, at most [max]. */
    public List<String> search(String query, int max) {
        String[] terms = terms(query);
        if (terms.length == 0 || max <= 0) return Collections.emptyList();
        int n = entries.size();
        double[] score = new double[n];
        Integer[] order = new Integer[n];
        int hits = 0;
        for (int i = 0; i < n; i++) {
            double s = score(entries.get(i), terms);
            if (s <= 0) continue;
            score[i] = s - i * 1e-6; // ties keep the usual order
            order[hits++] = i;
        }
        Integer[] found = Arrays.copyOf(order, hits);
        Arrays.sort(found, (a, b) -> Double.compare(score[b], score[a]));
        List<String> out = new ArrayList<>();
        for (int k = 0; k < found.length && out.size() < max; k++) out.add(entries.get(found[k]).emoji);
        return out;
    }

    /** 0 unless every term matches one of the entry's words. */
    static double score(Entry e, String[] terms) {
        double total = 0;
        for (String t : terms) {
            double best = 0;
            for (int w = 0; w < e.words.length; w++) {
                double s = match(e.words[w], t);
                if (s <= 0) continue;
                if (w == 0) s *= 1.6; // its own name
                best = Math.max(best, s);
            }
            if (best <= 0) return 0;
            total += best;
        }
        return total;
    }

    /** How well [term] matches [word] (which may be several words, "face with tears of joy"). */
    static double match(String word, String term) {
        if (word.equals(term)) return 4;
        int from = 0;
        double best = 0;
        while (from <= word.length() - term.length()) {
            int at = word.indexOf(term, from);
            if (at < 0) break;
            boolean starts = at == 0 || !Character.isLetterOrDigit(word.charAt(at - 1));
            int end = at + term.length();
            boolean whole = starts && (end == word.length() || !Character.isLetterOrDigit(word.charAt(end)));
            double s;
            if (whole) s = at == 0 ? 3.5 : 3;
            else if (starts) s = at == 0 ? 2.2 : 2;
            else s = term.length() >= 3 ? 0.8 : 0;
            best = Math.max(best, s);
            from = at + 1;
        }
        return best;
    }
}
