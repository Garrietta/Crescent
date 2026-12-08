package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Key-slot templates. Slots are shared by every page:
 *
 * <pre>
 * r0:  c0 .. c9                  (q w e r t y u i o p)
 * r1:  c0 .. c8                  (a s d f g h j k l)
 * r2:  c0=shift  c1..c7  c8=del  (z x c v b n m)
 * r3:  c0=123  c1=mic  c2=,  c3=space  c4=.  c5=enter
 * </pre>
 *
 * In SPLIT mode the space bar becomes two slots, r3c3L and r3c3R, and a few
 * keys move to the right half the way an ergonomic split keyboard arranges them.
 */
public final class Templates {
    private Templates() {}

    public static final String SPACE = "r3c3";
    public static final String SPACE_L = "r3c3L";
    public static final String SPACE_R = "r3c3R";

    /** Relative usage of letter keys (English letter frequency, %). */
    private static final Map<Character, Double> LETTER_FREQ = new HashMap<>();
    static {
        String letters = "etaoinshrdlcumwfgypbvkjxqz";
        double[] f = {12.7, 9.1, 8.2, 7.5, 7.0, 6.7, 6.3, 6.1, 6.0, 4.3, 4.0, 2.8, 2.8, 2.4, 2.4, 2.2,
                2.0, 2.0, 1.9, 1.5, 1.0, 0.8, 0.15, 0.15, 0.1, 0.07};
        for (int i = 0; i < letters.length(); i++) LETTER_FREQ.put(letters.charAt(i), f[i]);
    }

    private static final String R0 = "qwertyuiop";
    private static final String R1 = "asdfghjkl";
    private static final String R2 = "zxcvbnm";

    /** Default usage weight for a slot (before personal statistics exist). */
    public static double defaultFreq(String slot) {
        int row = slot.charAt(1) - '0';
        String rest = slot.substring(3);
        if (slot.startsWith(SPACE)) return slot.length() > 4 ? 2.2 : 3.2;
        int col;
        try {
            col = Integer.parseInt(rest);
        } catch (NumberFormatException e) {
            return 0.6;
        }
        char letter = 0;
        if (row == 0 && col < R0.length()) letter = R0.charAt(col);
        else if (row == 1 && col < R1.length()) letter = R1.charAt(col);
        else if (row == 2 && col >= 1 && col <= 7) letter = R2.charAt(col - 1);
        if (letter != 0) {
            Double f = LETTER_FREQ.get(letter);
            return 0.35 + (f == null ? 0.5 : f) / 4.0;
        }
        if (row == 2 && col == 0) return 0.7;   // shift
        if (row == 2 && col == 8) return 1.6;   // delete
        if (row == 3 && col == 0) return 0.35;  // 123
        if (row == 3 && col == 1) return 0.5;   // mic
        if (row == 3 && col == 2) return 0.7;   // comma
        if (row == 3 && col == 4) return 0.9;   // period
        if (row == 3 && col == 5) return 0.6;   // enter
        return 0.5;
    }

    private static void add(List<KeySpec> out, String slot, int cluster, int row, double gx, double w, double pRight) {
        out.add(new KeySpec(slot, cluster, row, gx, w, defaultFreq(slot), pRight));
    }

    private static void addTall(List<KeySpec> out, String slot, int cluster, int row, double gx, double w, double pRight, double h) {
        out.add(new KeySpec(slot, cluster, row, gx, w, defaultFreq(slot), pRight, h));
    }

    /** Bumped whenever a template changes shape, so stored layouts for the old one are not reused. */
    public static final int VERSION = 2;
    /** Size of the split keyboard's thumb space key: key units wide, rows tall. */
    public static final double THUMB_W = 1.3, THUMB_H = 2.0;

    /** Classic split points: letters per row typed by the left thumb (t|y, g|h, b|n). */
    public static final int[] CLASSIC_SPLIT = {5, 5, 5};
    public static final int ROW0 = 10, ROW1 = 9, ROW2 = 7;

    private static double prior(int i, int leftCount) {
        if (i < leftCount - 1) return 0;
        if (i == leftCount - 1) return 0.25;
        if (i == leftCount) return 0.75;
        return 1;
    }

    /** Full-width keyboard (cover screen, one-thumb modes). */
    public static KeySpec[] full() {
        return full(CLASSIC_SPLIT);
    }

    /** @param split letters per row (top, home, bottom) that the left thumb usually types */
    public static KeySpec[] full(int[] split) {
        List<KeySpec> k = new ArrayList<>();
        for (int c = 0; c < ROW0; c++) {
            double pr = prior(c, split[0]);
            add(k, "r0c" + c, pr < 0.5 ? 0 : 1, 0, 0.5 + c, 1, pr);
        }
        for (int c = 0; c < ROW1; c++) {
            double pr = prior(c, split[1]);
            add(k, "r1c" + c, pr < 0.5 ? 0 : 1, 1, 1.0 + c, 1, pr);
        }
        add(k, "r2c0", 0, 2, 0.75, 1.5, 0);
        for (int c = 1; c <= ROW2; c++) {
            double pr = prior(c - 1, split[2]);
            add(k, "r2c" + c, pr < 0.5 ? 0 : 1, 2, 2.0 + (c - 1), 1, pr);
        }
        add(k, "r2c8", 1, 2, 9.25, 1.5, 1);
        add(k, "r3c0", 0, 3, 0.625, 1.25, 0);
        add(k, "r3c1", 0, 3, 1.875, 1.25, 0);
        add(k, "r3c2", 0, 3, 3.0, 1.0, 0);
        add(k, SPACE, 0, 3, 5.5, 4.0, 0.5);
        add(k, "r3c4", 1, 3, 8.0, 1.0, 1);
        add(k, "r3c5", 1, 3, 9.25, 1.5, 1);
        return k.toArray(new KeySpec[0]);
    }

    public static KeySpec[] split() {
        return split(CLASSIC_SPLIT);
    }

    /**
     * Ergonomic split keyboard (unfolded / landscape), shaped like a split desk
     * keyboard: each half keeps a real keyboard's stagger so muscle memory carries
     * over, and each half has a tall thumb space key on its inner side, reaching
     * from the bottom row up past the end of the row above. {@code split} says how
     * many letters of each row live on the left half.
     *
     * <pre>
     *  q w e r t            y u i o p ⌫
     *   a s d f g          h j k l ↵
     *  ⇧ z x c  ┃␣┃    ┃␣┃ v b n m
     *  123  ☺   ┃ ┃    ┃ ┃ , .
     * </pre>
     */
    public static KeySpec[] split(int[] split) {
        int s0 = (int) Geo.clamp(split[0], 2, ROW0 - 2);
        int s1 = (int) Geo.clamp(split[1], 2, ROW1 - 2);
        int s2 = (int) Geo.clamp(split[2], 1, ROW2 - 1);
        List<KeySpec> k = new ArrayList<>();
        // ---- left half: same x as a full keyboard
        for (int c = 0; c < s0; c++) add(k, "r0c" + c, 0, 0, 0.5 + c, 1, 0);
        for (int c = 0; c < s1; c++) add(k, "r1c" + c, 0, 1, 1.0 + c, 1, 0);
        add(k, "r2c0", 0, 2, 0.75, 1.5, 0);
        for (int c = 0; c < s2; c++) add(k, "r2c" + (c + 1), 0, 2, 2.0 + c, 1, 0);
        double row2End = 1.5 + s2;
        // bottom row up to the thumb key: 123 and emoji, plus punctuation when there is room
        double a = Math.max(2.5, row2End);
        boolean commaLeft = false, periodLeft = false;
        if (a < 4.6) {
            add(k, "r3c0", 0, 3, a / 4, a / 2, 0);
            add(k, "r3c1", 0, 3, a * 3 / 4, a / 2, 0);
        } else if (a < 6.1) {
            add(k, "r3c0", 0, 3, 0.625, 1.25, 0);
            add(k, "r3c1", 0, 3, 1.875, 1.25, 0);
            add(k, "r3c2", 0, 3, 2.5 + (a - 2.5) / 2, a - 2.5, 0);
            commaLeft = true;
        } else {
            double w = a / 4;
            add(k, "r3c0", 0, 3, w / 2, w, 0);
            add(k, "r3c1", 0, 3, w * 1.5, w, 0);
            add(k, "r3c2", 0, 3, w * 2.5, w, 0);
            add(k, "r3c4", 0, 3, w * 3.5, w, 0);
            commaLeft = periodLeft = true;
        }
        addTall(k, SPACE_L, 0, 3, a + 0.06 + THUMB_W / 2, THUMB_W, 0, THUMB_H);

        // ---- right half: full-keyboard x shifted so its inner edge starts near 0
        double origin = Math.min(s0, Math.min(0.5 + s1, 1.5 + s2));
        for (int c = s0; c < ROW0; c++) add(k, "r0c" + c, 1, 0, 0.5 + c - origin, 1, 1);
        add(k, "r2c8", 1, 0, 10.75 - origin, 1.5, 1);
        for (int c = s1; c < ROW1; c++) add(k, "r1c" + c, 1, 1, 1.0 + c - origin, 1, 1);
        add(k, "r3c5", 1, 1, 10.5 - origin, 2.0, 1);
        for (int c = s2; c < ROW2; c++) add(k, "r2c" + (c + 1), 1, 2, 2.0 + c - origin, 1, 1);
        double inner = 1.5 + s2 - origin;      // left edge of the right half's bottom letter row
        double outer = 1.5 + ROW2 - origin;    // its right edge
        addTall(k, SPACE_R, 1, 3, inner - 0.06 - THUMB_W / 2, THUMB_W, 1, THUMB_H);
        List<String> punct = new ArrayList<>();
        if (!commaLeft) punct.add("r3c2");
        if (!periodLeft) punct.add("r3c4");
        if (!punct.isEmpty()) {
            double w = Geo.clamp((outer - inner) / punct.size(), 1.0, 2.0);
            for (int i = 0; i < punct.size(); i++) add(k, punct.get(i), 1, 3, inner + w * (i + 0.5), w, 1);
        }
        return k.toArray(new KeySpec[0]);
    }

    public static KeySpec[] forMode(LayoutSolver.Mode mode) {
        return forMode(mode, CLASSIC_SPLIT);
    }

    public static KeySpec[] forMode(LayoutSolver.Mode mode, int[] split) {
        return mode == LayoutSolver.Mode.SPLIT ? split(split) : full(split);
    }
}
