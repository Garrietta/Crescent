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

    /** What a sure next word is worth against frequency (zipf units). */
    static final double CONTEXT = 1.4;
    /** Both halves of two run-together words must be at least this common (zipf x100). */
    static final int SPLIT_FREQ = 560;

    public static final class Candidate {
        public final String word;
        public final double cost;
        public final int freq;
        public final double score;

        Candidate(String word, double cost, int freq) {
            this(word, cost, freq, 0);
        }

        /** {@code fit}: how well it follows the words before it (0..1). A likely next word outweighs a ten times commoner one. */
        Candidate(String word, double cost, int freq, double fit) {
            this.word = word;
            this.cost = cost;
            this.freq = freq;
            this.score = cost * 3.0 - freq / 100.0 - CONTEXT * fit;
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
            "shes", "she's", "weve", "we've", "itll", "it'll", "aint", "ain't", "hes", "he's", "youd", "you'd",
            "thatll", "that'll", "whos", "who's", "couldve", "could've", "shouldve", "should've", "wouldve", "would've",
            // the word list comes from the web, where these are common enough to look like words
            "definately", "definitely", "definatly", "definitely", "seperate", "separate",
            "seperated", "separated", "seperately", "separately", "recieve", "receive", "recieved", "received", "recieving", "receiving",
            "occured", "occurred", "occuring", "occurring", "untill", "until", "wich", "which", "thier", "their", "teh", "the",
            "happend", "happened", "wether", "whether", "ofthe", "of the", "alot", "a lot", "aswell", "as well", "infact", "in fact",
            "atleast", "at least", "eachother", "each other", "noone", "no one", "incase", "in case", "becuase", "because",
            "tommorow", "tomorrow", "tommorrow", "tomorrow", "goverment", "government", "enviroment", "environment",
            "neccessary", "necessary", "necesary", "necessary", "accomodate", "accommodate", "occassion", "occasion",
            "embarass", "embarrass", "embarassing", "embarrassing", "independant", "independent", "begining", "beginning",
            "beleive", "believe", "freind", "friend", "freinds", "friends", "wierd", "weird", "truely", "truly",
            "publically", "publicly", "greatful", "grateful", "calender", "calendar", "cemetary", "cemetery",
            "dissapoint", "disappoint", "dissapointed", "disappointed", "foriegn", "foreign", "immediatly", "immediately",
            "maintainance", "maintenance", "noticable", "noticeable", "occurence", "occurrence", "prefered", "preferred",
            "priviledge", "privilege", "probaly", "probably", "reccomend", "recommend", "recomend", "recommend",
            "refered", "referred", "remeber", "remember", "succesful", "successful", "successfull", "successful", "suprise", "surprise",
            "suprised", "surprised", "tounge", "tongue", "writting", "writing", "arguement", "argument", "existance", "existence",
            "knowlege", "knowledge", "libary", "library", "realy", "really", "restaraunt", "restaurant", "shedule", "schedule",
            "sincerly", "sincerely", "vaccum", "vacuum", "whereever", "wherever", "gaurd", "guard", "excercise", "exercise",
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

    /**
     * What each tap of the typed word could have meant, from where it landed: cheaper than a
     * neighbour's usual price when the tap was close to that key.
     */
    public interface Taps {
        /** Cost (0.2 - 1) of letter {@code i} of the typed word having been meant for {@code c}; 1 when unknown. */
        double slip(int i, char c);
    }

    /** How well a word follows the words before it, 0 (no idea) to 1. */
    public interface Context {
        double fit(String word);
    }

    /** Rows of the distance table, reused so checking thousands of words allocates nothing. */
    private static final class Rows {
        double[] a = new double[32], b = new double[32], c = new double[32];

        void fit(int n) {
            if (a.length > n) return;
            a = new double[n + 16];
            b = new double[n + 16];
            c = new double[n + 16];
        }
    }

    private static final ThreadLocal<Rows> ROWS = ThreadLocal.withInitial(Rows::new);

    static double distance(String typed, String cand, double max) {
        return distance(typed, cand, max, QWERTY, null, ROWS.get());
    }

    static double distance(String typed, String cand, double max, Neighbours nb) {
        return distance(typed, cand, max, nb, null, ROWS.get());
    }

    /** Weighted optimal-string-alignment distance; returns > max as soon as it can't be <= max. */
    private static double distance(String typed, String cand, double max, Neighbours nb, Taps taps, Rows rows) {
        int n = typed.length(), m = cand.length();
        rows.fit(m + 1);
        double[] prev2 = rows.a, prev = rows.b, cur = rows.c;
        prev[0] = 0;
        for (int j = 1; j <= m; j++) prev[j] = prev[j - 1] + insCost(cand, j - 1);
        double prevMin = 0;
        for (int i = 1; i <= n; i++) {
            char t = typed.charAt(i - 1);
            double del = delCost(typed, i - 1, nb);
            cur[0] = prev[0] + del;
            double rowMin = cur[0];
            for (int j = 1; j <= m; j++) {
                char c = cand.charAt(j - 1);
                double sub = 0;
                if (t != c) {
                    sub = nb.slip(t, c);
                    if (taps != null && sub < 1) sub = Math.min(sub, taps.slip(i - 1, c));
                }
                double v = prev[j - 1] + sub;
                v = Math.min(v, prev[j] + del);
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
        return top(typed, n, maxCost, null, null);
    }

    /** As {@link #top(String, int, double)}, using where the taps landed and what usually comes next (either may be null). */
    public List<Candidate> top(String typed, int n, double maxCost, Taps taps, Context ctx) {
        String t = typed.toLowerCase();
        List<Candidate> out = new ArrayList<>();
        int len = t.length();
        if (len == 0) return out;
        int spread = maxCost >= 1.5 ? 2 : 1;
        Neighbours nb = keys;
        Rows rows = ROWS.get();
        for (int l = Math.max(1, len - spread); l <= len + spread; l++) {
            for (int idx : dict.ofLength(l)) {
                String w = dict.word(idx);
                char f = w.charAt(0), g = t.charAt(0);
                // first letter must match, be a neighbour, or be swapped with the second
                if (f != g && !nb.adjacent(f, g) && !(len > 1 && f == t.charAt(1))) continue;
                if (w.equals(t)) continue;
                double d = distance(t, w, maxCost, nb, taps, rows);
                if (d <= maxCost) out.add(new Candidate(w, d, dict.freqAt(idx), ctx == null ? 0 : ctx.fit(w)));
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
        return autocorrect(typed, null, null);
    }

    /**
     * As {@link #autocorrect(String)}, with where each tap landed and which words usually follow
     * the ones before (either may be null). Two common words typed without the space between them
     * ("inthe") come back as two words.
     */
    public Candidate autocorrect(String typed, Taps taps, Context ctx) {
        String t = typed.toLowerCase();
        String fixed = FIXED.get(t);
        if (fixed != null && !fixed.equals(typed)) return new Candidate(fixed, 0.1, 900);
        if (t.length() < 2) return null;
        int own = dict.frequency(t);
        if (own == 0) {
            List<Candidate> all = top(t, 1, maxCostFor(t.length()), taps, ctx);
            Candidate b = all.isEmpty() || all.get(0).freq < 250 ? null : all.get(0);
            Candidate early = b == null || b.cost > UNFINISHED ? unfinished(t) : null;
            if (early != null) return early;
            if (b == null || b.cost > 0.9) {
                String two = split(t);
                if (two != null) return new Candidate(two, 0.9, SPLIT_FREQ);
            }
            return b;
        }
        if (own > 380) return null;
        if (own < 295) {
            // "inthe" is common enough on the web to be listed as a word
            String two = split(t);
            if (two != null && Math.min(dict.frequency(two.substring(0, two.indexOf(' '))), dict.frequency(two.substring(two.indexOf(' ') + 1))) > 640)
                return new Candidate(two, 0.9, SPLIT_FREQ);
        }
        List<Candidate> all = top(t, 1, 0.65, taps, ctx);
        Candidate b = all.isEmpty() ? null : all.get(0);
        return (b != null && b.freq >= own + 200) ? b : null;
    }

    /** What leaving the end off a word costs. */
    private static final double UNFINISHED = 0.55;

    /**
     * A common word left off a little early ("tomorr", "someth"): most of it is there, exactly, and
     * nothing else it could be the start of is nearly as common. Null if that isn't what it is.
     */
    private Candidate unfinished(String t) {
        if (t.length() < 5) return null;
        List<String> ends = dict.complete(t, 4);
        if (ends.isEmpty()) return null;
        String w = ends.get(0);
        int f = dict.frequency(w);
        if (f < 440 || w.length() - t.length() > Math.min(3, t.length() / 2)) return null;
        for (String other : ends) {
            // "restaurants" doesn't speak against "restaurant", but "definition" does against "definitely"
            if (!other.startsWith(w) && dict.frequency(other) > f - 60) return null;
        }
        return new Candidate(w, UNFINISHED, f);
    }

    /** Two very common words run together, with the space put back; null if that isn't what it is. */
    public String split(String t) {
        String best = null;
        int bestF = SPLIT_FREQ;
        for (int i = 1; i < t.length(); i++) {
            String a = t.substring(0, i), b = t.substring(i);
            // on its own, only "a" and "i" are words of one letter, and "i" only in front
            if (a.length() == 1 && !a.equals("a") && !a.equals("i")) continue;
            if (b.length() == 1 && !b.equals("a")) continue;
            int f = Math.min(dict.frequency(a), dict.frequency(b));
            if (f > bestF) {
                bestF = f;
                best = (a.equals("i") ? "I" : a) + " " + b;
            }
        }
        return best;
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
