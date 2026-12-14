package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * What the keyboard has learned about how this person swipes.
 *
 * <p>Every swipe that ends up as a word teaches it: a swipe kept as typed, an alternative picked
 * from the suggestion row, or a swiped word deleted and replaced (swiped again or typed letter by
 * letter). For each word it keeps up to {@link #MAX_TEMPLATES} personal "templates": the path as
 * the person really draws it, stored as deviations from the word's ideal path (key centre to key
 * centre) in key widths, so a template survives the keys moving a little and works on any layout
 * shape. The decoder ({@link SwipeDecoder}) compares a new swipe with a word's templates as well
 * as its ideal path, so habits (cutting corners, overshooting, starting low) stop costing
 * accuracy, and words outside the dictionary (names, slang) become swipeable once typed.
 *
 * <p>It also remembers which word lost to which ("three" offered, "there" wanted), and how often
 * each word was swiped, both as small biases in the ranking.
 *
 * <p>Pure Java, no Android types. Not thread-safe by itself; methods are synchronized so the
 * keyboard can read and learn from different threads.
 */
public final class SwipeMemory {
    /** Points per template. */
    public static final int M = 24;
    /** Words remembered (the least recently swiped are forgotten first). */
    public static final int MAX_WORDS = 1500;
    /** Templates per word (different ways of drawing the same word). */
    public static final int MAX_TEMPLATES = 3;
    /** A path this close to a template (mean distance, key widths) is the same habit: averaged in. */
    static final double MERGE_DIST = 0.45;
    /** A "correction" further than this from the word's own ideal path is a change of mind, not a swipe habit. */
    static final double MAX_LEARN_DIST = 1.7;
    /** Deviations are stored as signed bytes at this many steps per key width (range +-2.6). */
    private static final float Q = 48f;

    private static final class Template {
        final float[] dev;
        double weight;

        Template(float[] dev, double weight) {
            this.dev = dev;
            this.weight = weight;
        }
    }

    private static final class Entry {
        final List<Template> templates = new ArrayList<>();
        /** Swipes of this word kept as typed. */
        double accepted;
        /** Times the person corrected a swipe to this word (picked it, or deleted and retyped). */
        double chosen;
        /** Words this one was offered instead of: the person wanted the other word. */
        final Map<String, Integer> lostTo = new HashMap<>();
        long last;
    }

    private final Map<String, Entry> words = new HashMap<>();

    // ------------------------------------------------------------------ learning

    /**
     * Learns that {@code path} (view px, x0, y0, x1, y1, ...) was meant as {@code word}.
     *
     * @param keys     letter -> key centre, same unit as the path
     * @param keyW     typical letter key width, same unit
     * @param rejected the word the decoder offered instead (null if it got it right)
     * @param strong   true for a correction (picked from the row, or deleted and replaced)
     * @return true when a template was stored or updated
     */
    public synchronized boolean learn(String word, float[] path, Map<Character, float[]> keys, float keyW,
                                      String rejected, boolean strong, long now) {
        String w = word == null ? null : word.toLowerCase();
        String f = form(w);
        if (f == null || path == null || path.length < 4 || keyW <= 0) return false;
        float[] ideal = ideal(f, keys, M);
        if (ideal == null) return false;
        float[] user = SwipeDecoder.resample(path, M);
        float[] dev = new float[2 * M];
        double mean = 0;
        for (int i = 0; i < 2 * M; i++) {
            dev[i] = clampDev((user[i] - ideal[i]) / keyW);
        }
        for (int i = 0; i < M; i++) mean += Math.hypot(dev[2 * i], dev[2 * i + 1]);
        mean /= M;
        if (mean > MAX_LEARN_DIST) return false; // not a way of swiping this word: a change of mind

        Entry e = words.get(w);
        if (e == null) {
            e = new Entry();
            words.put(w, e);
        }
        e.last = now;
        if (strong) e.chosen += 1; else e.accepted += 1;
        if (rejected != null) {
            String r = rejected.toLowerCase();
            if (!r.equals(w)) {
                Entry re = words.get(r);
                if (re == null) {
                    re = new Entry();
                    words.put(r, re);
                }
                re.last = Math.max(re.last, now);
                Integer n = re.lostTo.get(w);
                re.lostTo.put(w, n == null ? 1 : Math.min(50, n + 1));
            }
        }
        double add = strong ? 2.0 : 1.0;
        Template best = null;
        double bestD = Double.MAX_VALUE;
        for (Template t : e.templates) {
            double d = devDistance(t.dev, dev);
            if (d < bestD) { bestD = d; best = t; }
        }
        if (best != null && bestD < MERGE_DIST) {
            // the same habit: a weighted average (recent paths count more once it is well known)
            double wOld = Math.min(best.weight, 12.0);
            for (int i = 0; i < 2 * M; i++) best.dev[i] = (float) ((best.dev[i] * wOld + dev[i] * add) / (wOld + add));
            best.weight += add;
        } else {
            e.templates.add(new Template(dev, add));
            if (e.templates.size() > MAX_TEMPLATES) {
                Template weakest = e.templates.get(0);
                for (Template t : e.templates) if (t.weight < weakest.weight) weakest = t;
                e.templates.remove(weakest);
            }
        }
        prune();
        return true;
    }

    /** Remembers that {@code rejected} was offered when the person wanted {@code wanted}, without a path. */
    public synchronized void lost(String rejected, String wanted, long now) {
        if (rejected == null || wanted == null) return;
        String r = rejected.toLowerCase();
        String w = wanted.toLowerCase();
        if (r.equals(w) || form(r) == null || form(w) == null) return;
        Entry re = words.get(r);
        if (re == null) {
            re = new Entry();
            words.put(r, re);
        }
        re.last = Math.max(re.last, now);
        Integer n = re.lostTo.get(w);
        re.lostTo.put(w, n == null ? 1 : Math.min(50, n + 1));
        prune();
    }

    private void prune() {
        while (words.size() > MAX_WORDS) {
            String oldest = null;
            long t = Long.MAX_VALUE;
            for (Map.Entry<String, Entry> me : words.entrySet()) {
                if (me.getValue().last < t) { t = me.getValue().last; oldest = me.getKey(); }
            }
            if (oldest == null) break;
            words.remove(oldest);
        }
    }

    // ------------------------------------------------------------------ what the decoder asks

    /** Words remembered, with or without templates. */
    public synchronized int size() {
        return words.size();
    }

    /** Words with at least one personal template. */
    public synchronized int templateWords() {
        int n = 0;
        for (Entry e : words.values()) if (!e.templates.isEmpty()) n++;
        return n;
    }

    public synchronized boolean knows(String word) {
        Entry e = word == null ? null : words.get(word.toLowerCase());
        return e != null && !e.templates.isEmpty();
    }

    /**
     * The best personal template of {@code word} against a swipe, as
     * {mean point distance, start distance, end distance} in key widths, or null when the word
     * has no templates.
     *
     * @param ideal the word's ideal path resampled to {@link #M} points (see {@link #ideal})
     * @param user  the swipe resampled to {@link #M} points
     */
    public synchronized double[] match(String word, float[] ideal, float[] user, float keyW) {
        Entry e = words.get(word);
        if (e == null || e.templates.isEmpty() || ideal == null || user == null) return null;
        double[] best = null;
        for (Template t : e.templates) {
            double sum = 0;
            for (int i = 0; i < M; i++) {
                double tx = ideal[2 * i] + t.dev[2 * i] * keyW;
                double ty = ideal[2 * i + 1] + t.dev[2 * i + 1] * keyW;
                sum += Math.hypot(user[2 * i] - tx, user[2 * i + 1] - ty);
            }
            double loc = sum / (M * keyW);
            if (best == null || loc < best[0]) {
                double sx = ideal[0] + t.dev[0] * keyW, sy = ideal[1] + t.dev[1] * keyW;
                double ex = ideal[2 * M - 2] + t.dev[2 * M - 2] * keyW, ey = ideal[2 * M - 1] + t.dev[2 * M - 1] * keyW;
                best = new double[]{loc,
                        Math.hypot(user[0] - sx, user[1] - sy) / keyW,
                        Math.hypot(user[2 * M - 2] - ex, user[2 * M - 1] - ey) / keyW};
            }
        }
        return best;
    }

    /**
     * Words whose personal templates start and end near this swipe's ends (within
     * {@code reach} key widths), so habits and personal words are considered even when the
     * swipe's ends are far from the words' first and last keys.
     */
    public synchronized List<String> candidates(float sx, float sy, float ex, float ey,
                                                Map<Character, float[]> keys, float keyW, double reach) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Entry> me : words.entrySet()) {
            Entry e = me.getValue();
            if (e.templates.isEmpty()) continue;
            String f = form(me.getKey());
            if (f == null) continue;
            float[] a = keys.get(f.charAt(0));
            float[] b = keys.get(f.charAt(f.length() - 1));
            if (a == null || b == null) continue;
            for (Template t : e.templates) {
                double ds = Math.hypot(sx - (a[0] + t.dev[0] * keyW), sy - (a[1] + t.dev[1] * keyW)) / keyW;
                double de = Math.hypot(ex - (b[0] + t.dev[2 * M - 2] * keyW), ey - (b[1] + t.dev[2 * M - 1] * keyW)) / keyW;
                if (ds <= reach && de <= reach) {
                    out.add(me.getKey());
                    break;
                }
            }
        }
        return out;
    }

    /** A small cost reduction (<= 0) for words this person swipes often or corrected to. */
    public synchronized double familiarity(String word) {
        Entry e = words.get(word);
        if (e == null) return 0;
        double uses = e.accepted + 2 * e.chosen;
        return -Math.min(0.12, 0.03 * Math.log1p(uses));
    }

    /** How many times {@code word} was offered when the person wanted {@code other}. */
    public synchronized int lostTo(String word, String other) {
        Entry e = words.get(word);
        if (e == null) return 0;
        Integer n = e.lostTo.get(other);
        return n == null ? 0 : n;
    }

    /** Whether {@code word} ever lost to anything (a quick check before the pairwise pass). */
    public synchronized boolean hasLosses(String word) {
        Entry e = words.get(word);
        return e != null && !e.lostTo.isEmpty();
    }

    public synchronized void clear() {
        words.clear();
    }

    // ------------------------------------------------------------------ geometry helpers

    /** Letters-only lower-case form of a word (apostrophes and hyphens dropped), or null. */
    public static String form(String word) {
        if (word == null) return null;
        StringBuilder b = new StringBuilder(word.length());
        for (int c = 0; c < word.length(); c++) {
            char ch = Character.toLowerCase(word.charAt(c));
            if (ch >= 'a' && ch <= 'z') b.append(ch);
            else if (ch != '\'' && ch != '-') return null;
        }
        return b.length() >= 2 ? b.toString() : null;
    }

    /**
     * The word's ideal path (key centre to key centre, a doubled letter is one stop) resampled to
     * {@code n} points, or null when a letter has no key or the word sits on one key.
     */
    public static float[] ideal(String form, Map<Character, float[]> keys, int n) {
        float[] poly = idealPoly(form, keys);
        return poly == null ? null : SwipeDecoder.resample(poly, n);
    }

    static float[] idealPoly(String form, Map<Character, float[]> keys) {
        if (form == null) return null;
        float[] pts = new float[form.length() * 2];
        int m = 0;
        char prev = 0;
        for (int c = 0; c < form.length(); c++) {
            char ch = form.charAt(c);
            if (ch == prev) continue;
            float[] k = keys.get(ch);
            if (k == null) return null;
            pts[2 * m] = k[0];
            pts[2 * m + 1] = k[1];
            m++;
            prev = ch;
        }
        if (m < 2) return null;
        float[] poly = new float[2 * m];
        System.arraycopy(pts, 0, poly, 0, 2 * m);
        return poly;
    }

    private static double devDistance(float[] a, float[] b) {
        double s = 0;
        for (int i = 0; i < M; i++) s += Math.hypot(a[2 * i] - b[2 * i], a[2 * i + 1] - b[2 * i + 1]);
        return s / M;
    }

    private static float clampDev(float v) {
        float lim = 127f / Q;
        return Math.max(-lim, Math.min(lim, v));
    }

    // ------------------------------------------------------------------ storage

    /**
     * Text form: a header line, then one line per word:
     * {@code word \t accepted \t chosen \t last \t lostTo(a:n,b:n) \t templates(weight:base64;...)}.
     */
    public synchronized String save() {
        StringBuilder sb = new StringBuilder("swipememory\t1\n");
        for (Map.Entry<String, Entry> me : words.entrySet()) {
            Entry e = me.getValue();
            sb.append(me.getKey()).append('\t')
                    .append(round(e.accepted)).append('\t')
                    .append(round(e.chosen)).append('\t')
                    .append(e.last).append('\t');
            boolean first = true;
            for (Map.Entry<String, Integer> l : e.lostTo.entrySet()) {
                if (!first) sb.append(',');
                sb.append(l.getKey()).append(':').append(l.getValue());
                first = false;
            }
            sb.append('\t');
            first = true;
            for (Template t : e.templates) {
                if (!first) sb.append(';');
                byte[] q = new byte[2 * M];
                for (int i = 0; i < 2 * M; i++) q[i] = (byte) Math.round(clampDev(t.dev[i]) * Q);
                sb.append(round(t.weight)).append(':').append(Base64.getEncoder().encodeToString(q));
                first = false;
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /** Reads {@link #save()} output; unreadable lines are skipped. */
    public static SwipeMemory load(String text) {
        SwipeMemory m = new SwipeMemory();
        if (text == null) return m;
        String[] lines = text.split("\n");
        for (int li = 1; li < lines.length; li++) {
            try {
                String[] p = lines[li].split("\t", -1);
                if (p.length < 6 || form(p[0]) == null) continue;
                Entry e = new Entry();
                e.accepted = Double.parseDouble(p[1]);
                e.chosen = Double.parseDouble(p[2]);
                e.last = Long.parseLong(p[3]);
                if (!p[4].isEmpty()) {
                    for (String l : p[4].split(",")) {
                        int c = l.lastIndexOf(':');
                        if (c > 0) e.lostTo.put(l.substring(0, c), Integer.parseInt(l.substring(c + 1)));
                    }
                }
                if (!p[5].isEmpty()) {
                    for (String ts : p[5].split(";")) {
                        int c = ts.indexOf(':');
                        if (c <= 0) continue;
                        byte[] q = Base64.getDecoder().decode(ts.substring(c + 1));
                        if (q.length != 2 * M) continue;
                        float[] dev = new float[2 * M];
                        for (int i = 0; i < 2 * M; i++) dev[i] = q[i] / Q;
                        e.templates.add(new Template(dev, Double.parseDouble(ts.substring(0, c))));
                    }
                }
                m.words.put(p[0], e);
            } catch (RuntimeException ignored) {
                // one bad line never costs the rest
            }
        }
        m.prune();
        return m;
    }

    private static String round(double v) {
        return String.valueOf(Math.round(v * 100) / 100.0);
    }

    /** For tests and the settings summary: the remembered words, most recent first. */
    public synchronized List<String> recentWords(int max) {
        List<Map.Entry<String, Entry>> l = new ArrayList<>(words.entrySet());
        l.sort((a, b) -> Long.compare(b.getValue().last, a.getValue().last));
        List<String> out = new ArrayList<>();
        for (Iterator<Map.Entry<String, Entry>> it = l.iterator(); it.hasNext() && out.size() < max; ) {
            Map.Entry<String, Entry> me = it.next();
            if (!me.getValue().templates.isEmpty()) out.add(me.getKey());
        }
        return out;
    }
}
