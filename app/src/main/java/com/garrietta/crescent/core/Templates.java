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
 * Both halves are balanced: the left bottom row is 123 / emoji / comma / space,
 * the right bottom row is space / period / Enter, and Backspace sits at the end
 * of the right half's bottom letter row, so neither half has an empty block
 * under its top rows. There is no tall thumb space key (removed in VERSION 3):
 * each half has an ordinary one-row space key on its inner side.
 */
public final class Templates {
    private Templates() {}

    public static final String SPACE = "r3c3";
    /**
     * Suffix of a letter's second key on the other half of the split keyboard, when the letter
     * at the split is typed by either thumb: "r0c5d" is a second y.
     */
    public static final String TWIN = "d";

    /** The slot a twin copies ("r0c5d" -> "r0c5"); any other slot unchanged. */
    public static String original(String slot) {
        return slot.endsWith(TWIN) ? slot.substring(0, slot.length() - TWIN.length()) : slot;
    }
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
        slot = original(slot);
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

    /** Bumped whenever a template changes shape, so stored layouts for the old one are not reused. */
    public static final int VERSION = 3;

    /** Classic split points: letters per row typed by the left thumb (t|y, g|h, v|b). */
    public static final int[] CLASSIC_SPLIT = {5, 5, 4};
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
     * over. The halves are balanced (VERSION 3): the left
     * bottom row is 123 / emoji / comma / space and the right bottom row is
     * space / period / Enter, and Backspace sits at the end of the right half's
     * bottom letter row, so no half has an empty block under its top rows.
     * There is no tall thumb space key: each half has an ordinary one-row space
     * key on its inner side. {@code split} says how many letters of each row
     * live on the left half.
     *
     * <pre>
     *  q w e r t            y u i o p
     *   a s d f g          h j k l
     *  ⇧ z x c v          b n m ⌫
     *  123 ☺ , ␣          ␣ . ↵
     * </pre>
     *
     * Row spans in key units with the classic split (5, 5, 4):
     * left r0 0-5, r1 0.5-5.5, r2 0-5.5, r3 0-5; right r0 0-5, r1 0.5-4.5,
     * r2 0.5-4.75, r3 0.5-5. The halves' widest rows differ by half a key.
     */
    public static KeySpec[] split(int[] split) {
        return split(split, null);
    }

    /**
     * As {@link #split(int[])}; where {@code shared[r]} is true, the last left letter of row r
     * is also on the right half, as the first key of that row (slot + {@link #TWIN}).
     */
    public static KeySpec[] split(int[] split, boolean[] shared) {
        int s0 = (int) Geo.clamp(split[0], 2, ROW0 - 2);
        int s1 = (int) Geo.clamp(split[1], 2, ROW1 - 2);
        int s2 = (int) Geo.clamp(split[2], 1, ROW2 - 1);
        // where each row's letters start on the right half
        int t0 = s0 - (shared != null && shared.length > 0 && shared[0] ? 1 : 0);
        int t1 = s1 - (shared != null && shared.length > 1 && shared[1] ? 1 : 0);
        int t2 = s2 - (shared != null && shared.length > 2 && shared[2] ? 1 : 0);
        List<KeySpec> k = new ArrayList<>();
        // ---- left half: same x as a full keyboard
        for (int c = 0; c < s0; c++) add(k, "r0c" + c, 0, 0, 0.5 + c, 1, 0);
        for (int c = 0; c < s1; c++) add(k, "r1c" + c, 0, 1, 1.0 + c, 1, 0);
        add(k, "r2c0", 0, 2, 0.75, 1.5, 0);
        for (int c = 0; c < s2; c++) add(k, "r2c" + (c + 1), 0, 2, 2.0 + c, 1, 0);
        // left bottom row (widths in key units): 123 1.15, emoji 1.0, comma 1.0, space 1.85
        add(k, "r3c0", 0, 3, 0.575, 1.15, 0);
        add(k, "r3c1", 0, 3, 1.65, 1.0, 0);
        add(k, "r3c2", 0, 3, 2.65, 1.0, 0);
        add(k, SPACE_L, 0, 3, 4.075, 1.85, 0);

        // ---- right half: full-keyboard x shifted so its inner edge starts near 0
        double origin = Math.min(t0, Math.min(0.5 + t1, 1.5 + t2));
        for (int c = t0; c < ROW0; c++) add(k, "r0c" + c + (c < s0 ? TWIN : ""), 1, 0, 0.5 + c - origin, 1, 1);
        for (int c = t1; c < ROW1; c++) add(k, "r1c" + c + (c < s1 ? TWIN : ""), 1, 1, 1.0 + c - origin, 1, 1);
        for (int c = t2; c < ROW2; c++) add(k, "r2c" + (c + 1) + (c < s2 ? TWIN : ""), 1, 2, 2.0 + c - origin, 1, 1);
        // Backspace at the end of the right half's bottom letter row (1.25 wide)
        double lastLetterRight = 2.0 + (ROW2 - 1) - origin + 0.5; // right edge of the last bottom-row letter
        add(k, "r2c8", 1, 2, lastLetterRight + 1.25 / 2, 1.25, 1);
        // right bottom row (widths in key units): space 1.85, period 1.0, Enter 1.65, from the inner edge
        double inner = 1.5 + t2 - origin;      // left edge of the right half's bottom letter row
        add(k, SPACE_R, 1, 3, inner + 0.925, 1.85, 1);
        add(k, "r3c4", 1, 3, inner + 1.85 + 0.5, 1.0, 1);
        add(k, "r3c5", 1, 3, inner + 2.85 + 0.825, 1.65, 1);
        return k.toArray(new KeySpec[0]);
    }

    public static KeySpec[] forMode(LayoutSolver.Mode mode) {
        return forMode(mode, CLASSIC_SPLIT);
    }

    public static KeySpec[] forMode(LayoutSolver.Mode mode, int[] split) {
        return forMode(mode, split, null);
    }

    /** {@code shared}: rows whose split letter is on both halves (split keyboard only). */
    public static KeySpec[] forMode(LayoutSolver.Mode mode, int[] split, boolean[] shared) {
        return mode == LayoutSolver.Mode.SPLIT ? split(split, shared) : full(split);
    }
}
