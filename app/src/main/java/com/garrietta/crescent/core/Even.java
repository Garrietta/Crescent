package com.garrietta.crescent.core;

import com.garrietta.crescent.core.LayoutSolver.Mode;
import com.garrietta.crescent.core.LayoutSolver.Params;
import com.garrietta.crescent.core.LayoutSolver.Placed;

/**
 * The standard every fitted keyboard is drawn to.
 *
 * <p>A fit is made key by key: each one goes where its thumb wants it, and after a few typing tests
 * each has a place, a turn and a gap of its own. That types well and looks like an accident. What
 * a person's thumbs ask for as a whole is much less than that: where the keyboard stands, how large
 * its keys are, and how far its rows bend. This keeps exactly that, and draws the rest by rule:
 *
 * <ul>
 *   <li><b>One curve.</b> All rows are arcs round the same centre, so the room between two rows is
 *       the same all the way along. A row bends so that it can be seen, or it is straight.</li>
 *   <li><b>One key.</b> Every letter has the same size, and every gap in every row is the same.
 *       Shift, Backspace, 123 and Enter are one and a half letters, Space is a whole number of
 *       them: so all rows but the middle one end on the same line, and keys stand in columns.</li>
 *   <li><b>One turn.</b> A key stands square on its row. Nothing else turns it.</li>
 *   <li><b>One mirror.</b> The curved keyboard is the same on both sides of the middle of the
 *       screen. The halves of the split one mirror each other, at one height.</li>
 * </ul>
 *
 * <p>What a single key has left over, where this person's taps for it really land, belongs to its
 * touch area ({@link AdaptiveModel#hitOffset}, {@link KeyFit}), which nobody sees.
 *
 * <p>Asked about its own answer it changes nothing.
 */
public final class Even {
    private Even() {}

    /** The most the last key of a row may lean, radians: on the curved keyboard, and where rows fan round one thumb. */
    private static final double LEAN = Math.toRadians(14), FAN = Math.toRadians(18);
    /** Rows that would lean less than this at their ends look crooked rather than curved, so they are straight. */
    private static final double SEEN = Math.toRadians(0.75);
    /** What a key's turn says about the curve, next to its place: one radian counts as this many mm. */
    private static final double TURN = 4;
    /** Keys that aren't letters are hit anywhere on their width, so where they are says less. */
    private static final double OTHER = 0.3;
    /** Letters keep this share of the size the settings ask for, whatever the fit says. */
    private static final double LEAST = 0.8, MOST = 1.2;
    /** Nearest the two halves may come to each other, mm. */
    private static final double APART = 4;
    /** Shift, Backspace, 123 and Enter; half a space bar; a whole one: in letters. */
    private static final double FUNCTION = 1.5, HALF_SPACE = 2, SPACE = 4;
    /** A keyboard nearer than this to the standard, mm, is already there. */
    private static final double SAME = 0.004;

    /** Where a key belongs: counted in letters along its row, from the outer edge of its half or the left end. */
    private static final class Seat {
        int i;
        double along, wide, up, tall, weight;
        double x, y, turn;
        boolean mirrored;
    }

    private static final int X = 0, Y = 1, TILT = 2, BEND = 3, WIDE = 4, TALL = 5;

    /** The same keys, drawn to the standard. Returns {@code keys} itself when they already are. */
    public static Placed[] of(Placed[] keys, Mode mode, Params p) {
        if (keys.length == 0) return keys;
        boolean split = mode == Mode.SPLIT, whole = mode == Mode.FULL;
        double middle = 0.5 * (p.xMin + p.xMax);
        Seat[] seats = seats(keys, split, p);
        double longest = 0;
        for (Seat s : seats) longest = Math.max(longest, s.along + s.wide / 2);
        for (Seat s : seats) s.along -= longest / 2; // counted from the middle of the longest row

        double[] v = {whole ? middle : 0, 0, 0, 0, p.pitchX, p.pitchY};
        double all = 0;
        for (Seat s : seats) {
            if (!whole) v[X] += s.weight * (s.x - s.along * p.pitchX);
            v[Y] += s.weight * (s.y - s.up * p.pitchY);
            all += s.weight;
        }
        if (!whole) v[X] /= all;
        v[Y] /= all;

        boolean fan = !whole && p.convergingRows;
        boolean[] free = {!whole, true, fan, whole || fan, true, true};
        solve(seats, v, free);
        // the size stays near what the settings ask for
        if (hold(v, WIDE, p.pitchX, free) | hold(v, TALL, p.pitchY, free)) solve(seats, v, free);
        // no row leans too far, and none by next to nothing
        double most = whole ? LEAN : FAN, lean = Math.abs(v[TILT]) + Math.abs(v[BEND]) * longest / 2 * v[WIDE];
        if (lean > most || (lean > 0 && lean < SEEN)) {
            double share = lean > most ? most / lean : 0;
            v[TILT] *= share;
            v[BEND] *= share;
            free[TILT] = free[BEND] = false;
            solve(seats, v, free);
        }
        within(seats, v, mode, p, middle);

        Placed[] out = new Placed[keys.length];
        double off = 0;
        double[] at = new double[3];
        for (Seat s : seats) {
            Placed q = keys[s.i];
            place(s, v, at);
            double x = s.mirrored ? p.xMin + p.xMax - at[0] : at[0], turn = s.mirrored ? -at[2] : at[2];
            double w = s.wide * v[WIDE], h = s.tall * v[TALL];
            out[s.i] = new Placed(q.slot, x, at[1], turn, w, h, q.cluster, q.row, q.gx);
            off = Math.max(off, Math.max(Math.abs(x - q.x), Math.abs(at[1] - q.y)));
            off = Math.max(off, Math.max(0.5 * w * Math.abs(turn - q.rot), Math.max(Math.abs(w - q.w), Math.abs(h - q.h))));
        }
        return off < SAME ? keys : out;
    }

    // ------------------------------------------------------------------ who stands where

    private static Seat[] seats(Placed[] keys, boolean split, Params p) {
        // the outer edge of the right half, and where its letters over the space key begin, in the template's own count
        double edge = 0, inner = 1e9, tallest = 0;
        for (Placed q : keys) {
            if (letter(q.slot)) tallest = Math.max(tallest, q.h);
            if (!split || q.cluster != 1 || !letter(q.slot)) continue;
            edge = Math.max(edge, q.gx + 0.5);
            if (q.row == 2) inner = Math.min(inner, q.gx - 0.5);
        }
        Seat[] out = new Seat[keys.length];
        for (int i = 0; i < keys.length; i++) {
            Placed q = keys[i];
            Seat s = out[i] = new Seat();
            s.i = i;
            s.mirrored = split && q.cluster == 1;
            s.along = s.mirrored ? edge - q.gx : q.gx;
            s.wide = 1;
            s.tall = Math.max(1, Math.round(q.h / tallest * 20) / 20.0);
            s.weight = letter(q.slot) ? 1 : OTHER;
            if (!letter(q.slot)) stand(s, q.slot, split, edge - inner);
            // a key taller than its row is level with it at the top, and stands out below
            s.up = 1.5 - q.row - (s.tall - 1) / 2;
            s.x = s.mirrored ? p.xMin + p.xMax - q.x : q.x;
            s.y = q.y;
            s.turn = s.mirrored ? -q.rot : q.rot;
        }
        return out;
    }

    private static boolean letter(String slot) {
        return slot.charAt(1) < '2' || (slot.charAt(1) == '2' && !slot.equals("r2c0") && !slot.equals("r2c8"));
    }

    /**
     * The keys that aren't letters, in whole columns under the letters. {@code over} is how far the
     * right half's bottom letters reach in from its outer edge: usually as far as Enter, the period
     * and Space together. Where they reach further, Enter fills up the row at the outside, so
     * that Space stays under the thumb.
     */
    private static void stand(Seat s, String slot, boolean split, double over) {
        double enter = split ? Geo.clamp(over - 1 - HALF_SPACE, FUNCTION, FUNCTION + 1) : FUNCTION;
        double from, wide;
        switch (slot) {
            case "r2c0": case "r3c0": from = 0; wide = FUNCTION; break;       // Shift, 123
            case "r3c1": from = FUNCTION; wide = 1; break;                    // emoji
            case "r3c2": from = FUNCTION + 1; wide = 1; break;                // comma
            case Templates.SPACE: from = FUNCTION + 2; wide = SPACE; break;
            case Templates.SPACE_L: from = FUNCTION + 2; wide = HALF_SPACE; break;
            // on the right half, counted from its outer edge
            case Templates.SPACE_R: from = enter + 1; wide = HALF_SPACE; break;
            case "r3c4": from = split ? enter : FUNCTION + 2 + SPACE; wide = 1; break;              // period
            case "r3c5": from = split ? 0 : FUNCTION + 3 + SPACE; wide = enter; break;              // Enter
            case "r2c8": from = split ? 0 : FUNCTION + 3 + SPACE; wide = FUNCTION; break;           // Backspace
            default: return;
        }
        s.along = from + wide / 2;
        s.wide = wide;
    }

    // ------------------------------------------------------------------ the arcs

    /** Where a seat is on the family of arcs {@code v}: x, y and turn. */
    private static void place(Seat s, double[] v, double[] at) {
        double along = s.along * v[WIDE], up = s.up * v[TALL];
        double a = v[BEND] * along / (1 - v[BEND] * up); // how far round the arc of its own row
        double across, rise;
        if (Math.abs(a) < 1e-4) {
            across = along * (1 - a * a / 6);
            rise = along * (a / 2 - a * a * a / 24);
        } else {
            across = along * Math.sin(a) / a;
            rise = along * (1 - Math.cos(a)) / a;
        }
        double c = Math.cos(v[TILT]), n = Math.sin(v[TILT]);
        at[0] = v[X] + across * c - (up + rise) * n;
        at[1] = v[Y] + across * n + (up + rise) * c;
        at[2] = v[TILT] + a;
    }

    /** The family of arcs nearest to the keys (weighted least squares), changing only what is {@code free}. */
    private static void solve(Seat[] seats, double[] v, boolean[] free) {
        int n = 0;
        int[] which = new int[6];
        for (int k = 0; k < 6; k++) if (free[k]) which[n++] = k;
        double[] step = {1e-3, 1e-3, 1e-5, 1e-7, 1e-4, 1e-4}, at = new double[3], to = new double[3];
        for (int round = 0; round < 12; round++) {
            double[][] a = new double[n][n], d = new double[n][3];
            double[] b = new double[n];
            for (Seat s : seats) {
                place(s, v, at);
                for (int k = 0; k < n; k++) {
                    double was = v[which[k]];
                    v[which[k]] = was + step[which[k]];
                    place(s, v, to);
                    v[which[k]] = was;
                    for (int j = 0; j < 3; j++) d[k][j] = (to[j] - at[j]) / step[which[k]];
                    d[k][2] *= TURN;
                }
                double[] miss = {s.x - at[0], s.y - at[1], TURN * (s.turn - at[2])};
                for (int k = 0; k < n; k++) {
                    for (int j = 0; j < 3; j++) {
                        b[k] += s.weight * d[k][j] * miss[j];
                        for (int l = 0; l < n; l++) a[k][l] += s.weight * d[k][j] * d[l][j];
                    }
                }
            }
            // millimetres and radians are brought to one scale first
            double[] scale = new double[n];
            for (int k = 0; k < n; k++) scale[k] = Math.sqrt(Math.max(1e-30, a[k][k]));
            for (int k = 0; k < n; k++) {
                b[k] /= scale[k];
                for (int l = 0; l < n; l++) a[k][l] /= scale[k] * scale[l];
            }
            double[] go = Geo.solve(a, b);
            if (go == null) return;
            double most = 0;
            for (int k = 0; k < n; k++) {
                if (Double.isNaN(go[k]) || Double.isInfinite(go[k])) return;
                v[which[k]] += go[k] / scale[k];
                most = Math.max(most, Math.abs(go[k]));
            }
            if (most < 1e-9) return;
        }
    }

    /** Keeps a size near the one that was asked for, and fixed if it had to be brought back. */
    private static boolean hold(double[] v, int k, double asked, boolean[] free) {
        double to = Geo.clamp(v[k], LEAST * asked, MOST * asked);
        if (to == v[k]) return false;
        v[k] = to;
        free[k] = false;
        return true;
    }

    /** Smaller, and further in, until every key is on the screen and the halves are apart. */
    private static void within(Seat[] seats, double[] v, Mode mode, Params p, double middle) {
        double right = mode == Mode.SPLIT ? middle - APART / 2 : p.xMax;
        double[] at = new double[3];
        for (int round = 0; round < 12; round++) {
            double x0 = 1e9, x1 = -1e9, y0 = 1e9, y1 = -1e9;
            for (Seat s : seats) {
                place(s, v, at);
                double c = Math.abs(Math.cos(at[2])), n = Math.abs(Math.sin(at[2]));
                double ex = 0.5 * (s.wide * v[WIDE] * c + s.tall * v[TALL] * n), ey = 0.5 * (s.wide * v[WIDE] * n + s.tall * v[TALL] * c);
                x0 = Math.min(x0, at[0] - ex);
                x1 = Math.max(x1, at[0] + ex);
                y0 = Math.min(y0, at[1] - ey);
                y1 = Math.max(y1, at[1] + ey);
            }
            double wide = right - p.xMin, tall = p.yMax - p.yMin;
            if (x1 - x0 <= wide + 1e-6 && y1 - y0 <= tall + 1e-6) {
                if (mode != Mode.FULL) v[X] += Math.max(0, p.xMin - x0) - Math.max(0, x1 - right);
                v[Y] += Math.max(0, p.yMin - y0) - Math.max(0, y1 - p.yMax);
                return;
            }
            if (x1 - x0 > wide) v[WIDE] *= wide / (x1 - x0);
            if (y1 - y0 > tall) v[TALL] *= tall / (y1 - y0);
        }
    }
}
