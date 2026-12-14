package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Which half each letter at a split point belongs on (Garrett, Dec 9: "make deliberate key
 * change choices like moving the v to the left or right pad where needed").
 *
 * Only the letters at the split of each row can move (t|y, g|h, c|v|b|n): moving one shifts the
 * split point by one, the way the split setting does. For each, the cost of having it on each
 * half is weighed from what the typing test measured, in milliseconds per million letters:
 *
 * <ul>
 *   <li><b>Reaches:</b> taps aimed at the letter that landed on the other half (the other
 *       thumb went for it out of habit). Each is a typo to fix; the strongest evidence.</li>
 *   <li><b>Rhythm:</b> how long this person takes between two letters on the same half and
 *       between letters on opposite halves, applied to how often the letter sits next to each
 *       other letter in English (from the app's word list). Most thumb typists alternate faster,
 *       which favours putting a letter opposite the letters it pairs with.</li>
 *   <li><b>Accuracy:</b> how often taps miss at the inner end of that row on each half.</li>
 * </ul>
 *
 * A letter moves only when the evidence is clear: enough measured pairs, and the other half
 * winning by a real margin. The verdicts, moves or not, carry a plain-language reason.
 *
 * <p>Garrett (Dec 14): "I'm not getting this back and forth where the T key jumps from one side
 * to the other ... I rarely type a T on the right side." So:
 * <ul>
 *   <li>The evidence is the typing tests taken together (the caller passes the recent ones),
 *       not one test.</li>
 *   <li><b>Habit</b> counts both ways: the presses that land on the other half from where a
 *       letter would sit are typos to fix, whether that is the half it is on now (reaches) or
 *       the half it would move to (where the thumb that types it now would keep going). So a
 *       letter never moves away from the thumb that types it on rhythm alone.</li>
 *   <li><b>Rhythm</b> counts only when same-half and cross-half timing clearly differ (beyond
 *       twice their standard error); otherwise both are taken as equal.</li>
 *   <li>A letter that recently came off a half needs much clearer evidence
 *       ({@link #RETURN_MARGIN}) to go straight back.</li>
 * </ul>
 *
 * <p>A letter typed by either thumb (Garrett, Dec 10: "I might prefer to type the Y key on both
 * sides") goes on both halves: when the test sees it pressed on its own half and reached for on
 * the other often enough that neither is a fluke, a second key for it is added on the other half,
 * so both habits type it. A shared letter goes back to one half when one of its keys is hardly
 * ever used.
 */
public final class PadChoice {
    private PadChoice() {}

    public static final String[] ROWS = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
    public static final int[] MIN_LEFT = {2, 2, 1};
    public static final int[] MAX_LEFT = {8, 7, 6};
    /** Measured same-half and cross-half pairs each needed before rhythm counts. */
    public static final int MIN_PAIRS = 12;
    /** Fewest reaches that count as a habit. */
    public static final int MIN_REACHES = 2;
    /** The other half must win by this fraction of the letter's typing time. */
    public static final double MARGIN = 0.04;
    /** ...and by this much to go back to a half it recently came off. */
    public static final double RETURN_MARGIN = 0.30;
    /** Same-half and cross-half timing must differ by this many standard errors to count. */
    public static final double RHYTHM_SE = 2.0;
    /** Share of a letter's presses that must go to each half before it is put on both. */
    public static final double SHARE_LO = 0.15;
    /** Presses of a shared letter needed before one of its keys can be judged unused. */
    public static final int MIN_SHARED_PRESSES = 12;
    /** A shared letter's key used less than this share of the time is taken away. */
    public static final double UNSHARE = 0.08;
    /** Verdict halves: left, right, or both. */
    public static final int LEFT = 0, RIGHT = 1, BOTH = 2;

    /** English letter pairs (a-z, then space at 26), per million pairs: [first * 27 + second]. */
    static final int[] BIGRAMS = {18,1398,2687,2344,73,555,1273,166,2008,70,1046,6554,2088,12937,27,1143,15,6915,5596,8772,858,1716,434,102,2163,131,6093,1301,82,26,10,4029,2,1,6,718,52,1,1264,20,5,1554,4,1,758,225,61,1520,22,4,0,1009,0,308,3431,9,402,14,3438,4,5,3387,1338,1,1398,941,8,9,4455,7,19,905,131,2186,792,1,1,0,198,3,881,1295,20,29,299,4207,21,152,21,2554,20,6,187,91,55,1523,12,5,610,798,12,731,115,50,0,389,1,16596,5235,239,2549,6435,2859,828,630,144,1012,16,182,3310,1993,7871,674,1005,193,12180,7254,2940,145,1762,878,1109,1080,32,35807,1032,8,9,2,1478,904,6,0,1812,0,1,356,4,1,3519,1,0,1466,31,577,720,0,4,1,48,0,6263,1029,12,1,14,2619,7,174,1691,941,0,2,335,29,353,1493,6,0,1113,374,73,588,0,4,0,135,1,6562,6777,29,10,33,18385,8,0,9,5351,0,1,73,52,140,3626,6,5,512,94,1033,382,2,24,0,323,2,4619,1471,428,3650,1915,2113,1363,1769,6,52,10,663,3006,1842,16183,3606,520,45,1928,7140,7189,63,1569,4,128,2,274,2793,216,0,0,1,246,1,0,0,32,1,1,0,0,0,450,2,0,7,1,0,799,0,0,0,0,0,34,131,6,2,7,2257,16,16,16,1077,1,3,77,8,457,50,8,0,22,477,8,23,0,12,0,71,0,2410,3103,61,65,1756,5208,314,29,7,4034,0,216,4531,160,22,2694,193,0,90,969,643,690,164,128,0,2588,1,6026,3473,563,31,6,5536,28,6,3,1926,1,1,19,556,56,2192,1208,0,117,460,9,688,3,5,1,892,0,2912,1936,31,1988,8488,4728,316,7499,46,1974,87,688,422,139,639,3214,25,16,42,2483,5532,461,274,30,11,818,18,15445,417,553,842,1234,244,5625,492,164,694,56,703,2132,3694,10052,1967,1586,1,8165,1711,3095,7997,1258,2644,95,263,20,9298,1870,9,19,27,2854,8,12,430,835,0,5,1886,77,6,1919,892,0,2358,338,464,624,2,3,0,97,0,1660,3,2,1,0,0,0,0,0,3,0,0,1,0,0,0,0,0,0,0,0,660,0,0,0,0,0,21,3604,124,598,1168,11234,195,546,62,4070,2,711,575,806,943,4345,190,4,736,2554,2211,812,368,85,3,1665,2,11334,1459,47,815,44,5509,77,20,2210,3065,1,288,350,315,70,3049,1077,46,38,2155,7160,1604,5,182,0,282,0,21526,3143,55,315,17,6861,46,12,22256,6552,1,2,593,159,70,7854,37,1,2363,1966,1200,1292,37,498,3,1165,14,18621,663,456,1076,533,809,106,862,13,575,2,55,1957,716,2502,36,1112,1,3570,3227,3181,3,13,1,17,162,17,2018,594,0,1,5,5775,1,1,1,1621,0,0,3,1,0,372,4,0,4,17,2,8,1,1,0,35,0,99,3041,10,7,24,2570,12,1,2676,2910,1,12,69,5,555,1681,3,0,208,262,30,3,0,6,0,20,0,2131,132,3,129,1,102,5,0,18,153,0,0,2,1,0,9,328,1,0,1,268,30,2,1,5,15,0,322,111,92,55,35,908,11,8,2,309,0,1,97,117,59,2951,111,0,42,687,168,14,1,51,0,0,7,11080,91,1,0,0,245,0,1,3,93,0,0,7,0,0,48,0,0,1,1,0,8,1,0,0,34,27,57,21607,8744,8657,5386,4074,7791,4039,8158,14026,1472,1172,4943,7810,4366,11691,6915,336,4793,12442,28315,2170,1229,11186,54,3466,71,0};

    static int idx(char c) {
        char l = Character.toLowerCase(c);
        if (l == ' ') return 26;
        if (l < 'a' || l > 'z') return -1;
        return l - 'a';
    }

    /** How often a then b, per million pairs. */
    public static int bigram(char a, char b) {
        int i = idx(a), j = idx(b);
        return i < 0 || j < 0 ? 0 : BIGRAMS[i * 27 + j];
    }

    /** How often the letter occurs, per million (pairs starting with it). */
    public static int unigram(char a) {
        int i = idx(a);
        if (i < 0) return 0;
        int s = 0;
        for (int j = 0; j < 27; j++) s += BIGRAMS[i * 27 + j];
        return s;
    }

    /** The half (0 left, 1 right) a letter is on for these split points; -1 if not a letter. */
    public static int padOf(char c, int[] split) {
        char l = Character.toLowerCase(c);
        for (int r = 0; r < 3; r++) {
            int i = ROWS[r].indexOf(l);
            if (i >= 0) return i < split[r] ? 0 : 1;
        }
        return -1;
    }

    public static final class Verdict {
        public final int row;
        public final char letter;
        /** The half it is on now, and the half it should be on ({@link #LEFT}, {@link #RIGHT}, {@link #BOTH}). */
        public final int from, to;
        /** Split points after this verdict. */
        public final int newSplit;
        /** Whether the row's split letter is on both halves after this verdict. */
        public final boolean newShared;
        /** Estimated time saved, ms per 100 times the letter is typed (0 when it stays). */
        public final double savedMsPer100;
        public final String why;

        Verdict(int row, char letter, int from, int to, int newSplit, double saved, String why) {
            this(row, letter, from, to, newSplit, false, saved, why);
        }

        Verdict(int row, char letter, int from, int to, int newSplit, boolean newShared, double saved, String why) {
            this.row = row;
            this.letter = letter;
            this.from = from;
            this.to = to;
            this.newSplit = newSplit;
            this.newShared = newShared;
            this.savedMsPer100 = saved;
            this.why = why;
        }

        public boolean moves() {
            return from != to;
        }
    }

    /** What the test measured. */
    public static final class Evidence {
        /** Taps meant for each letter that landed on the other half. */
        public final Map<Character, Integer> reaches;
        /** Presses meant for each letter, and how many missed (hit a neighbour), per letter. */
        public final Map<Character, int[]> pressesAndMisses;
        /** Time between letters, ms: same half and opposite halves. */
        public final List<Long> same, cross;
        /** Presses meant for each letter that landed on the left and on the right half. */
        public final Map<Character, int[]> sides;
        /** Letters that recently changed halves: letter -> the half it came off ({@link #LEFT} / {@link #RIGHT}). */
        public final Map<Character, Integer> recentlyLeft = new java.util.HashMap<>();

        public Evidence(Map<Character, Integer> reaches, Map<Character, int[]> pressesAndMisses,
                        List<Long> same, List<Long> cross) {
            this(reaches, pressesAndMisses, same, cross, new java.util.HashMap<>());
        }

        public Evidence(Map<Character, Integer> reaches, Map<Character, int[]> pressesAndMisses,
                        List<Long> same, List<Long> cross, Map<Character, int[]> sides) {
            this.reaches = reaches;
            this.pressesAndMisses = pressesAndMisses;
            this.same = same;
            this.cross = cross;
            this.sides = sides;
        }

        /** Presses for c on {left, right}: measured per half, or (older evidence) own half + reaches. */
        int[] sidesOf(char c, int pad) {
            int[] sd = sides.get(c);
            if (sd != null) return sd;
            int[] pm = pressesAndMisses.get(c);
            int own = pm == null ? 0 : pm[0], away = reaches.getOrDefault(c, 0);
            return pad == 0 ? new int[]{own, away} : new int[]{away, own};
        }
    }

    static double median(List<Long> xs) {
        return medianSe(xs)[0];
    }

    /** {median, standard error of the median} of the plausible intervals (40..1500 ms). */
    static double[] medianSe(List<Long> xs) {
        List<Long> s = new ArrayList<>(xs);
        s.removeIf(v -> v < 40 || v > 1500);
        if (s.isEmpty()) return new double[]{Double.NaN, Double.POSITIVE_INFINITY};
        s.sort(Long::compare);
        int n = s.size();
        double med = n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2.0;
        if (n < 2) return new double[]{med, Double.POSITIVE_INFINITY};
        double[] dev = new double[n];
        for (int i = 0; i < n; i++) dev[i] = Math.abs(s.get(i) - med);
        java.util.Arrays.sort(dev);
        double mad = n % 2 == 1 ? dev[n / 2] : (dev[n / 2 - 1] + dev[n / 2]) / 2.0;
        // robust sigma from the MAD; the median's standard error is about 1.25 sigma / sqrt(n)
        double sigma = Math.max(1.4826 * mad, 1.0);
        return new double[]{med, 1.2533 * sigma / Math.sqrt(n)};
    }

    /** Miss rate of a letter (taps that hit a neighbour), shrunk toward the typical rate. */
    static double missRate(Evidence ev, char c, double typical) {
        int[] pm = ev.pressesAndMisses.get(c);
        double n = pm == null ? 0 : pm[0], m = pm == null ? 0 : pm[1];
        return (m + 4 * typical) / (n + 4);
    }

    /**
     * Verdicts for each row: a move when the letter on one side of the split clearly belongs on
     * the other half, otherwise the closer of the two calls, staying put, with its reason.
     *
     * @param split current split points (letters of each row on the left half)
     */
    public static List<Verdict> decide(int[] split, Evidence ev) {
        return decide(split, null, ev);
    }

    /**
     * As above, for split points where {@code shared[r]} puts row r's split letter (the last
     * one on the left) on both halves.
     */
    public static List<Verdict> decide(int[] split, boolean[] shared, Evidence ev) {
        List<Verdict> out = new ArrayList<>();
        split = split.clone();
        double[] ms = medianSe(ev.same), mc = medianSe(ev.cross);
        double tSame = ms[0], tCross = mc[0];
        long nSame = ev.same.stream().filter(v -> v >= 40 && v <= 1500).count();
        long nCross = ev.cross.stream().filter(v -> v >= 40 && v <= 1500).count();
        boolean rhythm = nSame >= MIN_PAIRS && nCross >= MIN_PAIRS && Double.isFinite(tSame) && Double.isFinite(tCross);
        double tMean = rhythm ? (tSame + tCross) / 2 : 250;
        // a timing difference within the noise is no difference
        boolean rhythmDiffers = rhythm && Math.abs(tSame - tCross) > RHYTHM_SE * Math.hypot(ms[1], mc[1]);
        if (rhythm && !rhythmDiffers) {
            tSame = tMean;
            tCross = tMean;
        }
        // a typo costs the wrong letter, a Backspace and the right letter
        double fix = 3 * tMean;
        int presses = 0, misses = 0;
        for (int[] pm : ev.pressesAndMisses.values()) { presses += pm[0]; misses += pm[1]; }
        double typical = presses > 0 ? (double) misses / presses : 0.05;
        for (int r = 0; r < 3; r++) {
            String row = ROWS[r];
            int s = split[r];
            if (shared != null && r < shared.length && shared[r]) {
                out.add(sharedVerdict(r, s, ev));
                continue;
            }
            Verdict best = null, share = null;
            double bestGain = -Double.MAX_VALUE, shareBest = -Double.MAX_VALUE;
            for (int side = 0; side < 2; side++) {
                int i = side == 0 ? s - 1 : s;               // last letter on the left / first on the right
                int ns = side == 0 ? s - 1 : s + 1;
                if (i < 0 || i >= row.length() || ns < MIN_LEFT[r] || ns > MAX_LEFT[r]) continue;
                char c = row.charAt(i);
                // its new neighbour on the other half: the letter it would sit beside there
                char there = side == 0 ? row.charAt(s) : row.charAt(s - 1);
                int from = side, to = 1 - side;
                int[] after = split.clone();
                after[r] = ns;
                double hereRate = missRate(ev, c, typical), thereRate = missRate(ev, there, typical);
                double costNow = cost(c, split, from, from, hereRate, ev, rhythm, tSame, tCross, fix);
                double costThen = cost(c, after, to, from, thereRate, ev, rhythm, tSame, tCross, fix);
                double use = unigram(c) * tMean;
                int reach = ev.reaches.getOrDefault(c, 0);
                boolean evidence = rhythm || reach >= MIN_REACHES;
                // straight back to a half it recently came off: only on clear evidence
                Integer cameOff = ev.recentlyLeft.get(c);
                boolean returning = cameOff != null && cameOff == to;
                double margin = returning ? RETURN_MARGIN : MARGIN;
                boolean moves = evidence && costThen < costNow - margin * use;
                boolean held = !moves && returning && evidence && costThen < costNow - MARGIN * use;
                double gain = use > 0 ? (costNow - costThen) / use : 0;
                double savedPer100 = moves ? (costNow - costThen) / unigram(c) * 100 : 0;
                int[] habit = ev.sidesOf(c, from);
                String why = reason(c, from, to, moves, reach, rhythm, rhythmDiffers, tSame, tCross, split, after, habit, held);
                Verdict v = new Verdict(r, c, from, moves ? to : from, moves ? ns : s, savedPer100, why);
                if (moves && (best == null || !best.moves() || gain > bestGain)) {
                    best = v;
                    bestGain = gain;
                } else if (!moves && (best == null || (!best.moves() && gain > bestGain))) {
                    best = v;
                    bestGain = gain;
                }
                // typed by both thumbs: a key on each half may beat either single place
                int[] sd = ev.sidesOf(c, from);
                int ownPresses = sd[from], away = sd[to], n = ownPresses + away;
                int nsShared = side == 0 ? s : s + 1;
                // (when both thumbs really are used, moving it would just turn one habit into typos)
                if (ownPresses >= MIN_REACHES && away >= MIN_REACHES && n > 0
                        && away >= SHARE_LO * n && ownPresses >= SHARE_LO * n
                        && nsShared >= MIN_LEFT[r] && nsShared <= MAX_LEFT[r]) {
                    double costBoth = costShared(c, split, (hereRate + thereRate) / 2, rhythm, tSame, tCross, fix);
                    double shareGain = use > 0 ? (costNow - costBoth) / use : 0;
                    if (costBoth < costNow - MARGIN * use && shareGain > shareBest) {
                        String whyBoth = c + " goes on both pads: you typed it with your " + (from == 0 ? "left" : "right")
                                + " thumb " + ownPresses + (ownPresses == 1 ? " time" : " times") + " and reached for it with your "
                                + (from == 0 ? "right" : "left") + " " + away + (away == 1 ? " time" : " times")
                                + ", so either thumb gets its own key";
                        share = new Verdict(r, c, from, BOTH, nsShared, true, (costNow - costBoth) / unigram(c) * 100, whyBoth);
                        shareBest = shareGain;
                    }
                }
            }
            if (share != null) best = share;
            if (best != null) {
                out.add(best);
                if (best.moves()) split[r] = best.newSplit; // later rows see this move
            }
        }
        return out;
    }

    /** A row whose split letter is on both halves: keep it there, or take away the key hardly used. */
    static Verdict sharedVerdict(int r, int s, Evidence ev) {
        char c = ROWS[r].charAt(s - 1);
        int[] sd = ev.sides.getOrDefault(c, new int[2]);
        int n = sd[0] + sd[1];
        if (n >= MIN_SHARED_PRESSES) {
            int keep = sd[0] >= sd[1] ? LEFT : RIGHT;
            int rare = sd[1 - keep];
            int ns = keep == LEFT ? s : s - 1;
            if (rare < UNSHARE * n && ns >= MIN_LEFT[r]) {
                String why = c + " goes back to the " + (keep == LEFT ? "left" : "right") + " pad only: you typed it there "
                        + sd[keep] + " of " + n + " times";
                return new Verdict(r, c, BOTH, keep, ns, false, 0, why);
            }
        }
        String why = n == 0 ? c + " stays on both pads: not enough presses yet"
                : c + " stays on both pads: left thumb " + sd[0] + (sd[0] == 1 ? " time" : " times")
                + ", right thumb " + sd[1] + (sd[1] == 1 ? " time" : " times");
        return new Verdict(r, c, BOTH, BOTH, s, true, 0, why);
    }

    /** Cost (ms per million letters) of a letter on both halves: each pair typed by whichever thumb is quicker. */
    static double costShared(char c, int[] split, double missRate, boolean rhythm, double tSame, double tCross, double fix) {
        double total = 0;
        if (rhythm) {
            double quick = Math.min(tSame, tCross);
            for (int j = 0; j < 26; j++) {
                char o = (char) ('a' + j);
                int f = bigram(c, o) + bigram(o, c);
                if (f == 0 || padOf(o, split) < 0) continue;
                total += f * quick;
            }
        }
        return total + unigram(c) * missRate * fix;
    }

    /**
     * Cost (ms per million letters) of letter c sitting on half `pad` under split points `split`.
     * testPad is the half it was on during the test (its reaches went to the other one);
     * missRate is how often taps miss at the spot it would have on `pad`.
     */
    static double cost(char c, int[] split, int pad, int testPad, double missRate, Evidence ev,
                       boolean rhythm, double tSame, double tCross, double fix) {
        double total = 0;
        if (rhythm) {
            for (int j = 0; j < 26; j++) {
                char o = (char) ('a' + j);
                int f = bigram(c, o) + bigram(o, c);
                if (f == 0) continue;
                int po = o == c ? pad : padOf(o, split);
                if (po < 0) continue;
                total += f * (po == pad ? tSame : tCross);
            }
        }
        int u = unigram(c);
        // habit: presses for it that land on the other half from `pad` are typos to fix, for as
        // long as it sits there - whether that is where it is now (reaches) or where it would
        // move to (where the thumb that types it now keeps going). One press each way as a prior.
        int[] sd = ev.sidesOf(c, testPad);
        double n = sd[0] + sd[1];
        total += u * ((sd[1 - pad] + 1.0) / (n + 2.0)) * fix;
        total += u * missRate * fix;
        return total;
    }

    private static String reason(char c, int from, int to, boolean moves, int reach, boolean rhythm, boolean rhythmDiffers,
                                 double tSame, double tCross, int[] split, int[] after, int[] habit, boolean held) {
        String half = to == 0 ? "left" : "right";
        String now = from == 0 ? "left" : "right";
        StringBuilder sb = new StringBuilder();
        if (moves) sb.append(c).append(" moves to the ").append(half).append(" pad: ");
        else sb.append(c).append(" stays on the ").append(now).append(" pad: ");
        List<String> bits = new ArrayList<>();
        int own = habit[from], away = habit[to];
        if (own + away > 0) {
            bits.add("your " + (from == 0 ? "left" : "right") + " thumb typed it " + own + " of " + (own + away) + " times");
        }
        if (reach > 0) bits.add("you reached for it on the other pad " + reach + (reach == 1 ? " time" : " times"));
        if (held) bits.add("it came off the " + half + " pad recently, so going back needs clearer evidence");
        if (rhythm && !rhythmDiffers) {
            bits.add("you alternate thumbs about as fast as you stay on one");
        } else if (rhythm) {
            double d = tSame - tCross;
            if (Math.abs(d) >= 5) {
                bits.add(String.format(java.util.Locale.US, "you alternate thumbs %.0f ms %s than you stay on one", Math.abs(d),
                        d > 0 ? "faster" : "slower"));
            }
            // its main partners on each side
            String partners = partners(c, moves ? after : split, moves ? to : from);
            if (!partners.isEmpty()) bits.add("it pairs most with " + partners);
        } else {
            bits.add("not enough rhythm data yet");
        }
        sb.append(String.join("; ", bits));
        return sb.toString();
    }

    /** The two letters c pairs with most, and which half they are on. */
    private static String partners(char c, int[] split, int pad) {
        int b1 = -1, b2 = -1;
        int f1 = 0, f2 = 0;
        for (int j = 0; j < 26; j++) {
            if (j == idx(c)) continue;
            int f = bigram(c, (char) ('a' + j)) + bigram((char) ('a' + j), c);
            if (f > f1) { b2 = b1; f2 = f1; b1 = j; f1 = f; }
            else if (f > f2) { b2 = j; f2 = f; }
        }
        if (b1 < 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int j : new int[]{b1, b2}) {
            if (j < 0) continue;
            char o = (char) ('a' + j);
            int po = padOf(o, split);
            if (sb.length() > 0) sb.append(" and ");
            sb.append(o).append(po == pad ? " (same pad)" : " (other pad)");
        }
        return sb.toString();
    }
}
