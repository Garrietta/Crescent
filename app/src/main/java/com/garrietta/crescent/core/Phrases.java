package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Next-word predictions, phrases and shortcuts for the suggestion row.
 *
 * Two kinds of knowledge are blended:
 * - what this person types: every finished word is counted after the one or two words before
 *   it (on the phone, never sent anywhere), so their own habits and phrases come first;
 * - a built-in table of common English continuations (assets/phrases.tsv), so predictions
 *   work from the first day.
 *
 * A phrase is offered when this person's own typing makes a two-word continuation clear (they
 * usually follow "let" with "me know", say). Shortcuts expand a typed word into a phrase
 * ("omw" -> "on my way"), as imported from Gboard's personal dictionary or added in Settings.
 *
 * Words are lowercase letters and apostrophes; "^" stands for the start of a sentence.
 */
public final class Phrases {

    /** The start of a sentence, as a context word. */
    public static final String START = "^";
    /** Learned counts kept at most; beyond it the rarest are dropped. */
    static final int MAX_LEARNED = 40000;
    /** Times a two-word continuation must have been typed before it is offered as a phrase. */
    static final double PHRASE_MIN = 3;
    /** Share of the continuations it must have, each step. */
    static final double PHRASE_SHARE = 0.5;

    private final HashMap<String, HashMap<String, Double>> seed = new HashMap<>();
    private final HashMap<String, HashMap<String, Double>> learned = new HashMap<>();
    private final HashMap<String, String> shortcuts = new HashMap<>();
    private int learnedCount;

    /** Loads the built-in table: "context TAB next TAB weight" lines, # comments. */
    public void loadSeed(String text) {
        for (String line : text.split("\n")) {
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] f = line.split("\t");
            if (f.length < 3) continue;
            try {
                double w = Math.pow(10, Double.parseDouble(f[2].trim()) / 100.0);
                seed.computeIfAbsent(f[0], k -> new HashMap<>()).merge(f[1], w, Double::sum);
            } catch (NumberFormatException ignored) {
            }
        }
    }

    /** Normalises a word: lowercase letters and apostrophes only (empty if nothing is left). */
    public static String norm(String w) {
        if (w == null) return "";
        StringBuilder b = new StringBuilder(w.length());
        for (int i = 0; i < w.length(); i++) {
            char c = Character.toLowerCase(w.charAt(i));
            if (Character.isLetter(c)) b.append(c);
            else if (c == '\'' || c == '’') b.append('\'');
        }
        return b.toString();
    }

    /**
     * The one or two words before the cursor, as context: {prev2, prev1}. A sentence end in
     * between makes the context the start of a sentence.
     */
    public static String[] context(String before) {
        String s = before == null ? "" : before;
        int i = s.length();
        List<String> words = new ArrayList<>();
        boolean atStart = false;
        while (words.size() < 2) {
            boolean newline = false;
            while (i > 0 && Character.isWhitespace(s.charAt(i - 1))) {
                if (s.charAt(i - 1) == '\n') newline = true;
                i--;
            }
            if (newline || i == 0) {
                atStart = true;
                break;
            }
            char last = s.charAt(i - 1);
            if (last == '.' || last == '!' || last == '?') {
                atStart = true;
                break;
            }
            int end = i;
            while (i > 0 && !Character.isWhitespace(s.charAt(i - 1))) i--;
            String token = s.substring(i, end);
            String w = norm(token);
            if (w.isEmpty()) break;
            words.add(w);
            char tail = token.charAt(token.length() - 1);
            if (tail == ',' || tail == ';' || tail == ':') break; // a pause: one word of context
        }
        if (words.isEmpty()) return new String[]{"", START};
        return new String[]{words.size() > 1 ? words.get(1) : (atStart ? START : ""), words.get(0)};
    }

    /** Counts a finished word after its context (prev1 may be {@link #START}). */
    public void learn(String prev2, String prev1, String word, double weight) {
        String w = norm(word);
        if (w.isEmpty() || weight <= 0) return;
        String p1 = START.equals(prev1) ? START : norm(prev1);
        if (p1.isEmpty()) p1 = START;
        add(p1, w, weight);
        String p2 = START.equals(prev2) ? START : norm(prev2);
        if (!p2.isEmpty() && !START.equals(p1)) add(p2 + " " + p1, w, weight);
        if (learnedCount > MAX_LEARNED) prune();
    }

    private void add(String ctx, String w, double weight) {
        HashMap<String, Double> m = learned.computeIfAbsent(ctx, k -> new HashMap<>());
        if (!m.containsKey(w)) learnedCount++;
        m.merge(w, weight, Double::sum);
    }

    /** Learns a whole phrase (an imported one, say) as if typed {@code times} times. */
    public void learnPhrase(String phrase, double times) {
        String[] ws = phrase.trim().split("\\s+");
        String p2 = "", p1 = START;
        for (String w : ws) {
            String n = norm(w);
            if (n.isEmpty()) continue;
            learn(p2, p1, n, times);
            p2 = p1;
            p1 = n;
        }
    }

    /** Drops the rarest learned continuations, halving the rest's weight to keep recent habits on top. */
    private void prune() {
        List<Double> all = new ArrayList<>(learnedCount);
        for (HashMap<String, Double> m : learned.values()) all.addAll(m.values());
        all.sort(null);
        double cut = all.get(all.size() / 3);
        learnedCount = 0;
        for (java.util.Iterator<Map.Entry<String, HashMap<String, Double>>> it = learned.entrySet().iterator(); it.hasNext(); ) {
            HashMap<String, Double> m = it.next().getValue();
            m.values().removeIf(v -> v <= cut);
            m.replaceAll((k, v) -> v * 0.5);
            if (m.isEmpty()) it.remove();
            else learnedCount += m.size();
        }
    }

    /**
     * The likeliest next words, best first.
     *
     * @param prefix letters already typed of the next word ("" right after a space)
     */
    public List<String> predict(String prev2, String prev1, String prefix, int n) {
        String p1 = START.equals(prev1) ? START : norm(prev1);
        if (p1.isEmpty()) p1 = START;
        String p2 = START.equals(prev2) ? START : norm(prev2);
        String pre = norm(prefix);
        HashMap<String, Double> score = new HashMap<>();
        // own habits count most, the longer context most of all
        if (!p2.isEmpty() && !START.equals(p1)) blend(score, learned.get(p2 + " " + p1), 4.0, pre);
        blend(score, learned.get(p1), 2.0, pre);
        if (!p2.isEmpty() && !START.equals(p1)) blend(score, seed.get(p2 + " " + p1), 1.0, pre);
        blend(score, seed.get(p1), 0.6, pre);
        List<Map.Entry<String, Double>> es = new ArrayList<>(score.entrySet());
        es.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Double> e : es) {
            if (out.size() >= n) break;
            out.add(e.getKey());
        }
        return out;
    }

    /**
     * How well {@code word} follows, 0..1: its share of what this person types there, or (worth less)
     * of what people in general do. 0 when nothing is known.
     */
    public double fit(String prev2, String prev1, String word) {
        String p1 = START.equals(prev1) ? START : norm(prev1);
        if (p1.isEmpty()) p1 = START;
        String p2 = START.equals(prev2) ? START : norm(prev2);
        String w = norm(word);
        double best = 0;
        if (!p2.isEmpty() && !START.equals(p1)) {
            best = Math.max(best, share(learned.get(p2 + " " + p1), w));
            best = Math.max(best, 0.8 * share(seed.get(p2 + " " + p1), w));
        }
        best = Math.max(best, 0.9 * share(learned.get(p1), w));
        return Math.max(best, 0.6 * share(seed.get(p1), w));
    }

    /** A word's weight against the strongest one there, damped while little has been seen. */
    private static double share(HashMap<String, Double> m, String w) {
        if (m == null) return 0;
        Double v = m.get(w);
        if (v == null) return 0;
        double top = 0, total = 0;
        for (double x : m.values()) {
            top = Math.max(top, x);
            total += x;
        }
        return top <= 0 ? 0 : Math.sqrt(v / top) * total / (total + 2);
    }

    private static void blend(HashMap<String, Double> score, HashMap<String, Double> m, double weight, String prefix) {
        if (m == null || m.isEmpty()) return;
        double total = 0;
        for (Map.Entry<String, Double> e : m.entrySet()) if (e.getKey().startsWith(prefix)) total += e.getValue();
        if (total <= 0) return;
        // a context seen only once or twice says less than one seen often
        double sure = total / (total + 2);
        for (Map.Entry<String, Double> e : m.entrySet()) {
            if (!e.getKey().startsWith(prefix)) continue;
            score.merge(e.getKey(), weight * sure * e.getValue() / total, Double::sum);
        }
    }

    /**
     * A two-word continuation this person clearly types after this context ("me know" after
     * "let"), or null.
     */
    public String phrase(String prev2, String prev1) {
        String p1 = START.equals(prev1) ? START : norm(prev1);
        if (p1.isEmpty()) return null;
        String p2 = START.equals(prev2) ? START : norm(prev2);
        HashMap<String, Double> first = !p2.isEmpty() && !START.equals(p1) ? learned.get(p2 + " " + p1) : null;
        if (first == null || first.isEmpty()) first = learned.get(p1);
        String w1 = clear(first);
        if (w1 == null) return null;
        HashMap<String, Double> second = START.equals(p1) ? learned.get(w1) : learned.get(p1 + " " + w1);
        String w2 = clear(second);
        return w2 == null ? null : w1 + " " + w2;
    }

    private static String clear(HashMap<String, Double> m) {
        if (m == null || m.isEmpty()) return null;
        double total = 0, best = 0;
        String bestW = null;
        for (Map.Entry<String, Double> e : m.entrySet()) {
            total += e.getValue();
            if (e.getValue() > best) {
                best = e.getValue();
                bestW = e.getKey();
            }
        }
        return best >= PHRASE_MIN && best >= PHRASE_SHARE * total ? bestW : null;
    }

    // ------------------------------------------------------------------ shortcuts

    public void putShortcut(String shortcut, String expansion) {
        String s = shortcut == null ? "" : shortcut.trim().toLowerCase();
        if (s.isEmpty() || expansion == null || expansion.trim().isEmpty()) return;
        shortcuts.put(s, expansion.trim());
    }

    /** The phrase a typed word stands for, or null. */
    public String expand(String typed) {
        return typed == null ? null : shortcuts.get(typed.trim().toLowerCase());
    }

    public int shortcutCount() {
        return shortcuts.size();
    }

    // ------------------------------------------------------------------ Gboard's personal dictionary

    /** What an imported dictionary held. */
    public static final class Imported {
        public final List<String> words = new ArrayList<>();
        public final Map<String, String> shortcuts = new HashMap<>();
        public final List<String> phrases = new ArrayList<>();
    }

    /**
     * Parses Gboard's exported dictionary.txt: "shortcut TAB word TAB language TAB part-of-speech"
     * lines, # comments. A word with a shortcut is a shortcut; a multi-word entry without one is a
     * phrase; the rest are words.
     */
    public static Imported parseGboard(String text) {
        Imported out = new Imported();
        for (String raw : text.split("\n")) {
            String line = raw.replace("\r", "");
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] f = line.split("\t", -1);
            String shortcut = f.length > 1 ? f[0].trim() : "";
            String word = f.length > 1 ? f[1].trim() : f[0].trim();
            if (word.isEmpty()) continue;
            if (!shortcut.isEmpty()) out.shortcuts.put(shortcut, word);
            else if (word.contains(" ")) out.phrases.add(word);
            else out.words.add(word);
        }
        return out;
    }

    // ------------------------------------------------------------------ saving

    /** Learned counts and shortcuts as text: "L TAB context TAB word TAB weight", "S TAB shortcut TAB phrase". */
    public String save() {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, HashMap<String, Double>> c : learned.entrySet()) {
            for (Map.Entry<String, Double> e : c.getValue().entrySet()) {
                b.append("L\t").append(c.getKey()).append('\t').append(e.getKey()).append('\t')
                    .append(String.format(java.util.Locale.US, "%.3f", e.getValue())).append('\n');
            }
        }
        for (Map.Entry<String, String> e : shortcuts.entrySet()) {
            b.append("S\t").append(e.getKey()).append('\t').append(e.getValue().replace('\t', ' ').replace('\n', ' ')).append('\n');
        }
        return b.toString();
    }

    public void load(String text) {
        learned.clear();
        shortcuts.clear();
        learnedCount = 0;
        if (text == null) return;
        for (String line : text.split("\n")) {
            String[] f = line.split("\t");
            try {
                if (f.length == 4 && f[0].equals("L")) add(f[1], f[2], Double.parseDouble(f[3]));
                else if (f.length == 3 && f[0].equals("S")) shortcuts.put(f[1], f[2]);
            } catch (NumberFormatException ignored) {
            }
        }
    }

    /** Forgets everything learned from typing (the built-in table and shortcuts stay). */
    public void forgetLearned() {
        learned.clear();
        learnedCount = 0;
    }
}
