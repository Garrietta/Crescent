package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Behaviour tracking for one keyboard layout: how often each key is hit as meant, which keys get
 * hit instead of which (from letters deleted and retyped), and how swipes turn out. Counts fade
 * with every layout tune ({@link #fade}) so the picture follows current habits.
 *
 * <p>Only counts per key and per swipe outcome are kept: never text, never words. This is what the
 * settings page shows as typing insights and what the AI layout review is given.
 *
 * <p>Pure Java, no Android types; not thread-safe (the keyboard uses it from the main thread).
 */
public final class TypingStats {

    /** One key's record. */
    public static final class KeyRecord {
        /** Taps that landed on this key and were meant for it. */
        public double hits;
        /** Taps meant for this key that landed on another. */
        public double misses;
        /** Where this key's misses landed: slot -> count. */
        public final Map<String, Double> missedTo = new HashMap<>();

        public double missRate() {
            double n = hits + misses;
            return n > 0 ? misses / n : 0;
        }
    }

    public final Map<String, KeyRecord> keys = new HashMap<>();
    /** Swipes that became words and stayed as offered / were swapped for another suggestion / were deleted. */
    public double swipesKept, swipesPicked, swipesRedone;

    public KeyRecord key(String slot) {
        KeyRecord k = keys.get(slot);
        if (k == null) {
            k = new KeyRecord();
            keys.put(slot, k);
        }
        return k;
    }

    public void hit(String slot) {
        if (slot != null) key(slot).hits += 1;
    }

    /** A tap meant for {@code meant} that landed on {@code landed}. */
    public void miss(String meant, String landed) {
        if (meant == null) return;
        KeyRecord k = key(meant);
        k.misses += 1;
        if (landed != null && !landed.equals(meant)) {
            Double n = k.missedTo.get(landed);
            k.missedTo.put(landed, (n == null ? 0 : n) + 1);
        }
    }

    public static final int SWIPE_KEPT = 0, SWIPE_PICKED = 1, SWIPE_REDONE = 2;

    public void swipe(int outcome) {
        switch (outcome) {
            case SWIPE_KEPT: swipesKept += 1; break;
            case SWIPE_PICKED: swipesPicked += 1; break;
            case SWIPE_REDONE: swipesRedone += 1; break;
            default: break;
        }
    }

    /** Lets old evidence fade (called whenever the layout is tuned). */
    public void fade(double f) {
        for (KeyRecord k : keys.values()) {
            k.hits *= f;
            k.misses *= f;
            for (Map.Entry<String, Double> e : k.missedTo.entrySet()) e.setValue(e.getValue() * f);
        }
        swipesKept *= f;
        swipesPicked *= f;
        swipesRedone *= f;
    }

    public double letters() {
        double n = 0;
        for (KeyRecord k : keys.values()) n += k.hits + k.misses;
        return n;
    }

    /** Share of letter taps that landed on the key they were meant for (NaN before any). */
    public double accuracy() {
        double hits = 0, all = 0;
        for (KeyRecord k : keys.values()) {
            hits += k.hits;
            all += k.hits + k.misses;
        }
        return all > 0 ? hits / all : Double.NaN;
    }

    public double swipes() {
        return swipesKept + swipesPicked + swipesRedone;
    }

    /** Share of swipes kept as first offered (NaN before any). */
    public double swipeAccuracy() {
        double n = swipes();
        return n > 0 ? swipesKept / n : Double.NaN;
    }

    /** A miss pattern: taps meant for {@code meant} landing on {@code landed}. */
    public static final class Confusion {
        public final String meant, landed;
        public final double count, rate;

        Confusion(String meant, String landed, double count, double rate) {
            this.meant = meant;
            this.landed = landed;
            this.count = count;
            this.rate = rate;
        }
    }

    /** The most frequent miss patterns with at least {@code minCount} occurrences, worst first. */
    public List<Confusion> topConfusions(int max, double minCount) {
        List<Confusion> all = new ArrayList<>();
        for (Map.Entry<String, KeyRecord> e : keys.entrySet()) {
            KeyRecord k = e.getValue();
            double n = k.hits + k.misses;
            if (n <= 0) continue;
            for (Map.Entry<String, Double> m : k.missedTo.entrySet()) {
                if (m.getValue() >= minCount) all.add(new Confusion(e.getKey(), m.getKey(), m.getValue(), m.getValue() / n));
            }
        }
        all.sort((a, b) -> Double.compare(b.count, a.count));
        return all.size() > max ? new ArrayList<>(all.subList(0, max)) : all;
    }

    /** Keys with at least {@code minTaps} taps, highest miss rate first. */
    public List<String> worstKeys(int max, double minTaps) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, KeyRecord> e : keys.entrySet()) {
            KeyRecord k = e.getValue();
            if (k.hits + k.misses >= minTaps && k.misses > 0) out.add(e.getKey());
        }
        out.sort((a, b) -> Double.compare(keys.get(b).missRate(), keys.get(a).missRate()));
        return out.size() > max ? new ArrayList<>(out.subList(0, max)) : out;
    }

    // ------------------------------------------------------------------ storage

    /** One line per key ({@code slot hits misses landed:n,landed:n}), then a swipe line. */
    public String save() {
        StringBuilder sb = new StringBuilder("typingstats\t1\n");
        sb.append("swipes\t").append(r(swipesKept)).append('\t').append(r(swipesPicked)).append('\t').append(r(swipesRedone)).append('\n');
        for (Map.Entry<String, KeyRecord> e : keys.entrySet()) {
            KeyRecord k = e.getValue();
            sb.append("k\t").append(e.getKey()).append('\t').append(r(k.hits)).append('\t').append(r(k.misses)).append('\t');
            boolean first = true;
            for (Map.Entry<String, Double> m : k.missedTo.entrySet()) {
                if (m.getValue() < 0.05) continue;
                if (!first) sb.append(',');
                sb.append(m.getKey()).append(':').append(r(m.getValue()));
                first = false;
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    public static TypingStats load(String text) {
        TypingStats s = new TypingStats();
        if (text == null) return s;
        for (String line : text.split("\n")) {
            try {
                String[] p = line.split("\t", -1);
                if (p[0].equals("swipes") && p.length >= 4) {
                    s.swipesKept = Double.parseDouble(p[1]);
                    s.swipesPicked = Double.parseDouble(p[2]);
                    s.swipesRedone = Double.parseDouble(p[3]);
                } else if (p[0].equals("k") && p.length >= 5) {
                    KeyRecord k = s.key(p[1]);
                    k.hits = Double.parseDouble(p[2]);
                    k.misses = Double.parseDouble(p[3]);
                    if (!p[4].isEmpty()) {
                        for (String m : p[4].split(",")) {
                            int c = m.lastIndexOf(':');
                            if (c > 0) k.missedTo.put(m.substring(0, c), Double.parseDouble(m.substring(c + 1)));
                        }
                    }
                }
            } catch (RuntimeException ignored) {
                // skip a bad line
            }
        }
        return s;
    }

    private static String r(double v) {
        return String.valueOf(Math.round(v * 100) / 100.0);
    }
}
