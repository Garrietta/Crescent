package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The AI layout review: what an AI model (Gemini or a Groq / OpenAI-compatible model) is told
 * about this person's typing, and how its answer is read.
 *
 * <p>The model only ever sees layout geometry and per-key statistics (where taps land relative
 * to each key, how spread out they are, how often a key is missed and onto which neighbour,
 * swipe outcome rates). Never text, never words.
 *
 * <p>It answers in a strict line protocol ({@code SUMMARY}, {@code MOVE}, {@code SET},
 * {@code SPLIT}). Every line is validated: unknown keys, keys without enough evidence, and
 * out-of-range values are dropped or clamped, so a confused or adversarial reply can only ever
 * nudge keys by a small, undoable amount. Pure Java, no Android types.
 */
public final class TuneAdvisor {
    private TuneAdvisor() {}

    /** Keys need this many recent taps before the model may move them. */
    public static final double MIN_TAPS = 12;
    /** At most this many key moves per review. */
    public static final int MAX_MOVES = 10;
    /** Largest move per key per review, mm (also capped at 15% of the key pitch). */
    public static final double MAX_MOVE_MM = 1.2;
    /** Largest whole-half shift per review, mm (also capped at 0.75 of the key pitch). */
    public static final double MAX_SHIFT_MM = 5.0;
    /** Largest change per review of keyScale / keyHeight, and of sculpt. */
    public static final double MAX_SCALE_STEP = 0.10, MAX_SCULPT_STEP = 0.30;

    /** One key as the model sees it (display mm, x right, y up). */
    public static final class KeyInfo {
        public String slot;
        public char label;
        /** 0 left thumb, 1 right thumb, -1 either (full-width / one-thumb). */
        public int half = -1;
        public double x, y, w, h, rotDeg;
        public double taps;
        /** Mean offset of taps from the key centre, mm. */
        public double aimDx, aimDy;
        /** Root-mean-square distance of taps from their own mean, mm. */
        public double spread;
        /** Strain at this key relative to the thumb's average (1 = average; NaN unknown). */
        public double strain = Double.NaN;
        public double missRate;
        public String missedMostTo;
        public double missedMostRate;
        /** From the recent typing tests on this screen: aimed taps, their mean offset and spread
         *  from where the key was at the time, mm, the share that missed, and what they hit instead. */
        public double testTaps, testDx, testDy, testSpread, testMissRate;
        public String testMissedTo;
        /** Split keyboard: presses for this letter in the tests that landed on the left / right half. */
        public int habitL, habitR;
    }

    /** Everything the model is shown for one posture and layout. */
    public static final class Snapshot {
        public String posture = "";
        public String mode = "";
        public double pitchX, pitchY, keyScale = 1, keyHeight = 1, keyWidth = 1, sculpt = 1;
        /** The keyboard is drawn to one standard ({@link Even}), so no key can be moved by itself. */
        public boolean even;
        /** Letters per row typed by the left thumb (split only), else null. */
        public int[] splitRows;
        public double letters, accuracy = Double.NaN, swipes, swipeAccuracy = Double.NaN;
        public final List<KeyInfo> keys = new ArrayList<>();
        /** One line per recent typing test on this screen, oldest first. */
        public final List<String> tests = new ArrayList<>();
        /** Mean test offset of each half's letter taps from their keys {dx, dy, taps} ([0] left, [1] right;
         *  one-thumb and full-width layouts use [0] for the whole keyboard), or null. */
        public final double[][] halfOffset = new double[2][];

        public KeyInfo letter(char c) {
            for (KeyInfo k : keys) if (Character.toLowerCase(k.label) == Character.toLowerCase(c)) return k;
            return null;
        }

        public KeyInfo key(String slot) {
            for (KeyInfo k : keys) if (k.slot.equals(slot)) return k;
            return null;
        }
    }

    /** What the review decided, after validation. */
    public static final class Advice {
        public String summary = "";
        /** slot -> {dx, dy} mm, already clamped. */
        public final Map<String, double[]> moves = new LinkedHashMap<>();
        /** "keyScale" / "keyHeight" / "sculpt" -> new value, already clamped. */
        public final Map<String, Double> settings = new LinkedHashMap<>();
        /** New letters-per-row for the left thumb (split), or null. */
        public int[] splitRows;
        /** Whole-half shifts {dx, dy} mm, already clamped: 0 left thumb's keys, 1 right thumb's. */
        public final Map<Integer, double[]> shifts = new LinkedHashMap<>();
        /** Lines that were not understood or not allowed (for the log). */
        public final List<String> dropped = new ArrayList<>();

        public boolean isEmpty() {
            return moves.isEmpty() && settings.isEmpty() && splitRows == null && shifts.isEmpty();
        }
    }

    // ------------------------------------------------------------------ prompt

    public static String systemPrompt() {
        return "You are the layout tuner of Crescent, an ergonomic thumb keyboard whose keys are fitted to the "
                + "person's thumbs and keep adapting as they type. You get one layout's geometry and recent "
                + "per-key typing statistics (no text is ever included). Decide small, well-justified "
                + "adjustments that make typing more accurate and comfortable.\n"
                + "Units: millimetres; x grows to the right, y grows upward. aim_dx/aim_dy is where taps land "
                + "on average relative to the key centre; spread is how scattered they are; miss% is how often "
                + "a tap meant for the key landed elsewhere, and most_missed_to names the key it landed on "
                + "instead; strain above 1 means the spot is harder than average for that thumb.\n"
                + "The test_* columns come from the person's typing tests on this screen (they type known phrases, "
                + "so every tap's intended key is known - the most reliable evidence): test_taps, test_dx/test_dy "
                + "(mean offset of the test taps from where the key is now - moves since the tests are already "
                + "taken off), test_spread, test_miss%, test_missed_to. habit_L/habit_R count the presses for a "
                + "split letter that landed on each half: that is "
                + "the thumb the person types it with.\n"
                + "The 'test offset by half' line is the mean offset of all of a half's letter taps from their keys. "
                + "When most keys of a half share an offset (more than about 1.5 mm), the half sits in the wrong place: "
                + "SHIFT that half by most of the offset instead of moving keys one by one, and use MOVE only for what "
                + "still differs per key after the shift.\n"
                + "Guidance: move a key toward a consistent aim offset; move it away from a neighbour it is "
                + "often confused with; leave keys with few taps or small offsets alone; prefer moving few keys. "
                + "Only suggest a size or shape setting when the whole layout clearly needs it. Never move a split "
                + "letter to the half whose thumb rarely types it.\n"
                + "Reply with lines in exactly this format and nothing else:\n"
                + "SUMMARY <one or two plain sentences for the person>\n"
                + "MOVE <slot> <dx_mm> <dy_mm>   (at most " + MAX_MOVES + " lines; |move| <= "
                + MAX_MOVE_MM + " mm; only keys with at least " + (int) MIN_TAPS + " taps or test_taps)\n"
                + "SHIFT <L|R|ALL> <dx_mm> <dy_mm>   (optional; moves a whole half - L or R on a split keyboard - or ALL keys; "
                + "|shift| <= " + MAX_SHIFT_MM + " mm)\n"
                + "SET keyScale <0.80-1.30>   (optional; changes key size)\n"
                + "SET keyHeight <0.85-1.25>  (optional; changes row height)\n"
                + "SET keyWidth <0.85-1.25>   (optional; changes key width only)\n"
                + "SET sculpt <0.00-1.60>     (optional; 0 = plain grid, higher = keys fanned around the thumb)\n"
                + "SPLIT <top> <home> <bottom> (optional, split layouts only; letters per row typed by the left thumb)\n"
                + "If nothing should change, reply with only a SUMMARY line.";
    }

    /** The statistics table sent as the user message. */
    public static String payload(Snapshot s) {
        StringBuilder b = new StringBuilder();
        b.append("posture=").append(s.posture).append(" mode=").append(s.mode)
                .append(String.format(Locale.US, " pitch=%.2fx%.2f keyScale=%.2f keyHeight=%.2f keyWidth=%.2f sculpt=%.2f",
                        s.pitchX, s.pitchY, s.keyScale, s.keyHeight, s.keyWidth, s.sculpt));
        if (s.splitRows != null && s.splitRows.length == 3) {
            b.append(" splitRows=").append(s.splitRows[0]).append(',').append(s.splitRows[1]).append(',').append(s.splitRows[2]);
        }
        b.append('\n');
        if (s.even) {
            b.append("keys are kept evenly spaced, one size and ")
                    .append("SPLIT".equals(s.mode) ? "with mirrored halves: no MOVE; a SHIFT of one half is shared by both"
                            : "FULL".equals(s.mode) ? "centred on the screen: no MOVE, and SHIFT only up or down" : "in line: no MOVE")
                    .append(" (each key's touch area follows its taps by itself)\n");
        }
        b.append(String.format(Locale.US, "recent letters=%.0f accuracy=%s swipes=%.0f swipe_first_choice=%s%n",
                s.letters, pct(s.accuracy), s.swipes, pct(s.swipeAccuracy)));
        boolean split = "SPLIT".equals(s.mode);
        if (s.halfOffset[0] != null || s.halfOffset[1] != null) {
            b.append("test offset by half:");
            for (int h = 0; h < 2; h++) {
                double[] o = s.halfOffset[h];
                if (o == null) continue;
                b.append(String.format(Locale.US, " %s dx=%+.2f dy=%+.2f (n=%.0f);", split ? (h == 0 ? "L" : "R") : "ALL", o[0], o[1], o[2]));
            }
            b.append('\n');
        }
        if (!s.tests.isEmpty()) {
            b.append("typing tests on this screen (oldest first):\n");
            for (String t : s.tests) b.append("  ").append(t).append('\n');
        }
        b.append("slot label half x y w h rot taps aim_dx aim_dy spread miss% most_missed_to strain "
                + "test_taps test_dx test_dy test_spread test_miss% test_missed_to habit_L habit_R\n");
        for (KeyInfo k : s.keys) {
            String half = k.half == 0 ? "L" : k.half == 1 ? "R" : "-";
            String to = k.missedMostTo == null ? "-"
                    : String.format(Locale.US, "%s(%.0f%%)", k.missedMostTo, 100 * k.missedMostRate);
            b.append(String.format(Locale.US, "%s %c %s %.1f %.1f %.1f %.1f %.0f %.0f %+.2f %+.2f %.2f %.1f %s %s",
                    k.slot, k.label == 0 ? '?' : k.label, half, k.x, k.y, k.w, k.h, k.rotDeg, k.taps,
                    k.aimDx, k.aimDy, k.spread, 100 * k.missRate, to,
                    Double.isNaN(k.strain) ? "-" : String.format(Locale.US, "%.2f", k.strain)));
            if (k.testTaps > 0) {
                b.append(String.format(Locale.US, " %.0f %+.2f %+.2f %.2f %.1f %s", k.testTaps, k.testDx, k.testDy,
                        k.testSpread, 100 * k.testMissRate, k.testMissedTo == null ? "-" : k.testMissedTo));
            } else {
                b.append(" 0 - - - - -");
            }
            if (k.habitL + k.habitR > 0) b.append(' ').append(k.habitL).append(' ').append(k.habitR);
            else b.append(" - -");
            b.append('\n');
        }
        return b.toString();
    }

    /** Habit evidence needed before a split change can be refused for it. */
    public static final int HABIT_MIN = 10;
    /** A letter needs at least this share of its presses on a half to be moved there. */
    public static final double HABIT_SHARE = 0.25;

    /** Whether moving row r's split from {@code from} to {@code to} puts a letter on the half its thumb rarely uses. */
    static boolean againstHabit(Snapshot s, int r, int from, int to) {
        String row = PadChoice.ROWS[r];
        int lo = Math.min(from, to), hi = Math.max(from, to);
        int dest = to > from ? 0 : 1; // the split moving right brings letters to the left half
        for (int i = lo; i < hi && i < row.length(); i++) {
            KeyInfo k = s.letter(row.charAt(i));
            if (k == null) continue;
            int n = k.habitL + k.habitR;
            if (n < HABIT_MIN) continue;
            double share = (dest == 0 ? k.habitL : k.habitR) / (double) n;
            if (share < HABIT_SHARE) return true;
        }
        return false;
    }

    private static String pct(double v) {
        return Double.isNaN(v) ? "-" : String.format(Locale.US, "%.1f%%", 100 * v);
    }

    // ------------------------------------------------------------------ reading the answer

    /** Reads and validates a reply against the snapshot it answers. */
    public static Advice parse(String reply, Snapshot s) {
        Advice a = new Advice();
        if (reply == null) return a;
        double maxMove = Math.min(MAX_MOVE_MM, s.pitchX > 0 ? 0.15 * s.pitchX : MAX_MOVE_MM);
        for (String raw : reply.split("\n")) {
            String line = clean(raw);
            if (line.isEmpty()) continue;
            String[] p = line.split("\\s+");
            String kw = p[0].toUpperCase(Locale.US);
            if (kw.equals("SET")) p = line.replace('=', ' ').replace(':', ' ').trim().split("\\s+"); // "SET keyScale=1.05"
            try {
                switch (kw) {
                    case "SUMMARY":
                        if (a.summary.isEmpty()) a.summary = line.substring(p[0].length()).trim();
                        break;
                    case "MOVE": {
                        if (s.even || p.length < 4) { a.dropped.add(line); break; }
                        KeyInfo k = resolve(s, p[1]);
                        double dx = num(p[2]), dy = num(p[3]);
                        if (k == null || Math.max(k.taps, k.testTaps) < MIN_TAPS || Double.isNaN(dx) || Double.isNaN(dy)
                                || a.moves.containsKey(k.slot) || a.moves.size() >= MAX_MOVES) {
                            a.dropped.add(line);
                            break;
                        }
                        double m = Math.hypot(dx, dy);
                        if (m < 0.05) break; // nothing worth moving
                        if (m > maxMove) { dx *= maxMove / m; dy *= maxMove / m; }
                        a.moves.put(k.slot, new double[]{dx, dy});
                        break;
                    }
                    case "SET": {
                        if (p.length < 3) { a.dropped.add(line); break; }
                        String name = settingName(p[1]);
                        double v = num(p[2]);
                        if (name == null || Double.isNaN(v)) { a.dropped.add(line); break; }
                        double cur, lo, hi, step;
                        switch (name) {
                            case "keyScale": cur = s.keyScale; lo = 0.80; hi = 1.30; step = MAX_SCALE_STEP; break;
                            case "keyHeight": cur = s.keyHeight; lo = 0.85; hi = 1.25; step = MAX_SCALE_STEP; break;
                            case "keyWidth": cur = s.keyWidth; lo = 0.85; hi = 1.25; step = MAX_SCALE_STEP; break;
                            default: cur = s.sculpt; lo = 0.0; hi = 1.60; step = MAX_SCULPT_STEP; break;
                        }
                        double nv = Math.max(lo, Math.min(hi, Math.max(cur - step, Math.min(cur + step, v))));
                        nv = Math.round(nv * 100) / 100.0;
                        if (Math.abs(nv - cur) >= 0.01) a.settings.put(name, nv);
                        break;
                    }
                    case "SHIFT": {
                        if (p.length < 4) { a.dropped.add(line); break; }
                        String which = p[1].toUpperCase(Locale.US);
                        double dx = num(p[2]), dy = num(p[3]);
                        boolean split = "SPLIT".equals(s.mode);
                        int[] halves = which.equals("L") && split ? new int[]{0}
                                : which.equals("R") && split ? new int[]{1}
                                : which.equals("ALL") ? new int[]{0, 1} : null;
                        if (halves == null || Double.isNaN(dx) || Double.isNaN(dy)) { a.dropped.add(line); break; }
                        double cap = Math.min(MAX_SHIFT_MM, s.pitchX > 0 ? 0.75 * s.pitchX : MAX_SHIFT_MM);
                        double m = Math.hypot(dx, dy);
                        if (m < 0.1) break;
                        if (m > cap) { dx *= cap / m; dy *= cap / m; }
                        for (int h : halves) if (!a.shifts.containsKey(h)) a.shifts.put(h, new double[]{dx, dy});
                        break;
                    }
                    case "SPLIT": {
                        if (p.length < 4 || s.splitRows == null || s.splitRows.length != 3) { a.dropped.add(line); break; }
                        int[] rows = {(int) Math.round(num(p[1])), (int) Math.round(num(p[2])), (int) Math.round(num(p[3]))};
                        int[] lo = {2, 2, 1}, hi = {8, 7, 6};
                        boolean changed = false;
                        for (int i = 0; i < 3; i++) {
                            int cur = s.splitRows[i];
                            int v = Math.max(lo[i], Math.min(hi[i], Math.max(cur - 1, Math.min(cur + 1, rows[i]))));
                            // never against habit: a letter whose presses rarely land on its new half stays
                            if (v != cur && againstHabit(s, i, cur, v)) {
                                a.dropped.add(line + " (row " + (i + 1) + ": against the thumb that types it)");
                                v = cur;
                            }
                            rows[i] = v;
                            if (v != cur) changed = true;
                        }
                        if (changed) a.splitRows = rows;
                        break;
                    }
                    default:
                        a.dropped.add(line);
                }
            } catch (RuntimeException e) {
                a.dropped.add(line);
            }
        }
        if (a.summary.length() > 280) a.summary = a.summary.substring(0, 277) + "...";
        return a;
    }

    /** A key named by slot ("r0c2"), slot/letter ("r0c2/e", "r0c2(e)") or a letter on one key only ("e"). */
    static KeyInfo resolve(Snapshot s, String name) {
        String t = name.trim();
        int cut = t.length();
        for (char c : new char[]{'/', '('}) {
            int i = t.indexOf(c);
            if (i > 0) cut = Math.min(cut, i);
        }
        KeyInfo k = s.key(t.substring(0, cut));
        if (k != null) return k;
        if (t.length() == 1 && Character.isLetter(t.charAt(0))) {
            char c = Character.toLowerCase(t.charAt(0));
            KeyInfo only = null;
            for (KeyInfo x : s.keys) {
                if (x.label != c) continue;
                if (only != null) return null; // on both halves: ambiguous
                only = x;
            }
            return only;
        }
        return null;
    }

    /** Strips list markers, code fences and stray punctuation models like to add. */
    private static String clean(String raw) {
        String t = raw.trim();
        if (t.startsWith("```")) return "";
        while (!t.isEmpty() && (t.charAt(0) == '-' || t.charAt(0) == '*' || t.charAt(0) == '`' || t.charAt(0) == '>')) {
            t = t.substring(1).trim();
        }
        while (t.endsWith("`")) t = t.substring(0, t.length() - 1).trim();
        // "SUMMARY:" / "MOVE:" -> keyword then a space
        int sp = t.indexOf(' ');
        String head = sp < 0 ? t : t.substring(0, sp);
        if (head.endsWith(":")) t = head.substring(0, head.length() - 1) + (sp < 0 ? "" : t.substring(sp));
        return t;
    }

    private static String settingName(String s) {
        String t = s.replace(":", "").replace("=", "").toLowerCase(Locale.US);
        switch (t) {
            case "keyscale": return "keyScale";
            case "keyheight": return "keyHeight";
            case "keywidth": return "keyWidth";
            case "sculpt": return "sculpt";
            default: return null;
        }
    }

    /** "+0.4", "-0.3mm", "0,5" -> double; NaN when it is not a number. */
    static double num(String s) {
        String t = s.trim().toLowerCase(Locale.US).replace("mm", "").replace(",", ".").replace("+", "");
        if (t.endsWith(";") || t.endsWith(".")) t = t.substring(0, t.length() - 1);
        try {
            double v = Double.parseDouble(t);
            return Double.isInfinite(v) ? Double.NaN : v;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
