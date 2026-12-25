package com.garrietta.crescent.core;

import com.garrietta.crescent.core.LayoutSolver.Mode;
import com.garrietta.crescent.core.LayoutSolver.Params;
import com.garrietta.crescent.core.LayoutSolver.Placed;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Moving keys that somebody already knows.
 *
 * <p>{@link LayoutSolver} makes a layout. It is no good at changing one: every force in it pulls at
 * every key, and a layout is taken from it long before it has come to rest. Asked to move one key
 * up by half a millimetre, it went on settling the whole keyboard, and that key, its neighbours
 * and even the other half went where that took them. Here a key goes where it is sent. What stands
 * in the way (the edge of the screen, another key) is met with the smallest change that will do.
 */
public final class Moves {
    private Moves() {}

    /** Two keys nearer than this share of touching are pushed apart again: along a row, and row to row. */
    private static final double ROW = 0.92, COLUMN = 0.95;
    /** A key sent somewhere by itself may come this near to one that stays (their stones then get a little smaller). */
    private static final double NEAR_ROW = 0.86, NEAR_COLUMN = 0.88;
    /** At an edge of the screen a half is drawn in by up to this share of its width or height. */
    private static final double DRAWN_IN = 0.04;
    /** How far apart in height matching rows of the two halves may be, mm. */
    private static final double LEVEL = 2 * LayoutSolver.BILATERAL_MAX_BIAS_MM;

    /**
     * Every key moved by its own part of one smooth change, {@code by[i]} = {dx, dy} mm: a thumb's
     * shift, reach or turn. Rows turn with their keys. A half that would leave the screen draws in
     * a little, evenly, and then stops at the edge; the halves' rows stay about level, and keys that
     * would touch are pushed apart. A half that isn't sent anywhere stays exactly where it is.
     */
    public static Placed[] field(Placed[] keys, Mode mode, Params p, double[][] by) {
        return field(keys, keys, mode, p, by);
    }

    /** {@code was} is what the person knows; {@code keys} are the same ones at their new size, already as far apart as that asks. */
    private static Placed[] field(Placed[] was, Placed[] keys, Mode mode, Params p, double[][] by) {
        int n = keys.length;
        double[] x = new double[n], y = new double[n], rot = new double[n];
        for (int i = 0; i < n; i++) {
            x[i] = keys[i].x + by[i][0];
            y[i] = keys[i].y + by[i][1];
        }
        List<List<Integer>> rows = rows(keys, mode);
        turn(was, rows, x, y, rot);
        if (mode == Mode.SPLIT) level(was, x, y);
        for (int g = 0; g < 2; g++) keepOn(was, keys, mode, g, p, x, y, rot);
        apart(keys, mode, rows, p, x, y, rot);
        Placed[] out = new Placed[n];
        for (int i = 0; i < n; i++) {
            Placed q = keys[i];
            out[i] = new Placed(q.slot, x[i], y[i], rot[i], q.w, q.h, q.cluster, q.row, q.gx);
        }
        return LayoutSolver.inOrder(out, mode, p);
    }

    /** How far one thumb would have a key at (x, y) go: {dx, dy} mm. */
    public interface Way {
        double[] from(double x, double y);
    }

    /** Nobody goes anywhere. */
    public static final Way STAY = (x, y) -> new double[2];

    /**
     * Keys grow or shrink (sx, sy), the room between them with them, and each thumb takes its keys
     * along: a shift, a turn, a bend. How wide a thumb's own way spreads its keys is left out, since
     * that is what the size is for; so a row stays evenly spaced, and a keyboard in one piece stays
     * in one piece also where its two thumbs disagree.
     *
     * @param standing what stands at an edge of the screen stays there while it grows or shrinks
     *                 (a size somebody chose); else the middle stays where it is (one that was measured)
     */
    public static Placed[] reach(Placed[] keys, Mode mode, Params p, double sx, double sy, Way left, Way right, boolean standing) {
        int n = keys.length;
        double[][] by = new double[n][2];
        Placed[] sized = new Placed[n];
        double middle = 0;
        for (Placed q : keys) middle += q.x / n;
        Way[] ways = {left, right};
        double[][] shape = new double[2][]; // middle and own spread of each thumb's keys, per direction
        for (int t = 0; t < 2; t++) shape[t] = spread(keys, mode, t, middle, ways[t]);
        for (int g = 0; g < 2; g++) {
            double x0 = 1e9, x1 = -1e9, y0 = 1e9, y1 = -1e9, mx = 0, my = 0;
            int m = 0;
            for (Placed q : keys) {
                if (half(q, mode) != g) continue;
                x0 = Math.min(x0, q.x - wide(q) / 2);
                x1 = Math.max(x1, q.x + wide(q) / 2);
                y0 = Math.min(y0, q.y - tall(q) / 2);
                y1 = Math.max(y1, q.y + tall(q) / 2);
                mx += q.x;
                my += q.y;
                m++;
            }
            if (m == 0) continue;
            mx = standing ? still(mx / m, x0, x1, p.xMin, p.xMax) : mx / m;
            my = standing ? still(my / m, y0, y1, p.yMin, p.yMax) : my / m;
            for (int i = 0; i < n; i++) {
                Placed q = keys[i];
                if (half(q, mode) != g) continue;
                double r = mode == Mode.SPLIT ? q.cluster : mode == Mode.ONE_LEFT ? 0 : mode == Mode.ONE_RIGHT ? 1
                        : Geo.clamp((q.x - middle) / (OVERLAP * p.pitchX) + 0.5, 0, 1);
                r = r * r * (3 - 2 * r);
                for (int t = 0; t < 2; t++) {
                    double w = t == 1 ? r : 1 - r;
                    if (w == 0) continue;
                    double[] go = ways[t].from(q.x, q.y);
                    by[i][0] += w * (go[0] - shape[t][2] * (q.x - shape[t][0]));
                    by[i][1] += w * (go[1] - shape[t][3] * (q.y - shape[t][1]));
                }
                sized[i] = new Placed(q.slot, mx + sx * (q.x - mx), my + sy * (q.y - my), q.rot, q.w * sx, q.h * sy, q.cluster, q.row, q.gx);
            }
        }
        return field(keys, sized, mode, p, by);
    }

    /** On a keyboard in one piece, one thumb's way passes into the other's over this many keys. */
    private static final double OVERLAP = 5;
    /** What is this near to an edge of the screen (mm) stands at it, and from here on not at all. */
    private static final double AT_EDGE = 0.5, OFF_EDGE = 3;

    /** The point that doesn't move when something from lo to hi grows or shrinks between two edges: its middle, or the edge it stands at. */
    private static double still(double middle, double lo, double hi, double from, double to) {
        double low = Geo.clamp((OFF_EDGE - (lo - from)) / (OFF_EDGE - AT_EDGE), 0, 1);
        double high = Geo.clamp((OFF_EDGE - (to - hi)) / (OFF_EDGE - AT_EDGE), 0, 1);
        return middle + low * (1 - high) * (lo - middle) + high * (1 - low) * (hi - middle);
    }

    /** How evenly thumb t's way pulls its own keys apart: their middle (x, y) and the share of the distance from it, sideways and up. */
    private static double[] spread(Placed[] keys, Mode mode, int t, double middle, Way way) {
        List<Placed> own = new ArrayList<>();
        for (Placed q : keys) {
            boolean mine = mode == Mode.SPLIT ? q.cluster == t : mode == Mode.ONE_LEFT ? t == 0 : mode == Mode.ONE_RIGHT ? t == 1 : (q.x > middle) == (t == 1);
            if (mine) own.add(q);
        }
        double mx = 0, my = 0;
        for (Placed q : own) {
            mx += q.x / own.size();
            my += q.y / own.size();
        }
        double[][] a = new double[3][3];
        double[] bx = new double[3], by = new double[3];
        for (Placed q : own) {
            double[] u = {1, q.x - mx, q.y - my}, go = way.from(q.x, q.y);
            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 3; c++) a[r][c] += u[r] * u[c];
                bx[r] += u[r] * go[0];
                by[r] += u[r] * go[1];
            }
        }
        double[] fx = own.size() < 4 ? null : Geo.solve(a, bx), fy = own.size() < 4 ? null : Geo.solve(a, by);
        return new double[]{mx, my, fx == null ? 0 : fx[1], fy == null ? 0 : fy[2]};
    }

    /**
     * Single keys, each sent to a place of its own ({@code to}: slot, {x, y} mm). They go there, or
     * as near as their neighbours leave room for, and no other key moves at all.
     */
    public static Placed[] some(Placed[] keys, Mode mode, Params p, Map<String, double[]> to) {
        int n = keys.length;
        Placed[] out = new Placed[n];
        for (int i = 0; i < n; i++) out[i] = keys[i].copy();
        for (int pass = 0; pass < 12; pass++) {
            boolean any = false;
            for (int i = 0; i < n; i++) {
                double[] t = to.get(keys[i].slot);
                if (t == null) continue;
                // straight there; else as far as one direction alone goes
                any |= step(keys, out, mode, p, i, t[0] - out[i].x, t[1] - out[i].y);
                any |= step(keys, out, mode, p, i, t[0] - out[i].x, 0);
                any |= step(keys, out, mode, p, i, 0, t[1] - out[i].y);
            }
            if (!any) break;
        }
        return out;
    }

    /**
     * The same layout with the letters shared out differently between the thumbs. A letter that goes
     * to the other half, or gets a second key there, joins the inner end of its row, one key
     * further along the line of that row. Every key that stays with its thumb stays where it is.
     * Null if a half has nothing in that row to join.
     */
    public static Placed[] joined(Placed[] was, KeySpec[] specs, Mode mode) {
        Map<String, Placed> old = new HashMap<>(), now = new HashMap<>();
        for (Placed q : was) old.put(q.slot, q);
        Map<String, KeySpec> spec = new HashMap<>();
        List<KeySpec> come = new ArrayList<>();
        for (KeySpec k : specs) {
            spec.put(k.slot, k);
            Placed o = old.get(k.slot);
            if (o == null || (mode == Mode.SPLIT && o.cluster != k.cluster)) come.add(k);
            else now.put(k.slot, new Placed(k.slot, o.x, o.y, o.rot, o.w, o.h, k.cluster, k.row, k.gx));
        }
        while (!come.isEmpty()) {
            // the one that belongs nearest to a key that is there, and the key after that for the line
            KeySpec k = null;
            Placed next = null;
            for (KeySpec c : come) {
                Placed q = nearest(now, c, c.gx, 0, null);
                if (q != null && (k == null || Math.abs(q.gx - c.gx) < Math.abs(next.gx - k.gx))) {
                    k = c;
                    next = q;
                }
            }
            if (k == null) return null;
            double way = Math.signum(k.gx - next.gx), units = Math.abs(k.gx - next.gx);
            Placed far = nearest(now, k, next.gx, -way, next.slot);
            double ux = way * Math.cos(next.rot), uy = way * Math.sin(next.rot), unit = next.w / spec.get(next.slot).w;
            if (far != null) {
                double d = Geo.hypot(next.x - far.x, next.y - far.y);
                ux = (next.x - far.x) / d;
                uy = (next.y - far.y) / d;
                unit = d / Math.abs(next.gx - far.gx);
            }
            KeySpec n = spec.get(next.slot);
            now.put(k.slot, new Placed(k.slot, next.x + ux * unit * units, next.y + uy * unit * units, next.rot,
                    next.w * k.w / n.w, next.h * k.h / n.h, k.cluster, k.row, k.gx));
            come.remove(k);
        }
        Placed[] out = new Placed[specs.length];
        for (int i = 0; i < specs.length; i++) out[i] = now.get(specs[i].slot);
        return out;
    }

    /** The key of k's row and half nearest to gx: on either side of it (0), or only to the left (-1) or right (1). */
    private static Placed nearest(Map<String, Placed> keys, KeySpec k, double gx, double side, String not) {
        Placed best = null;
        for (Placed q : keys.values()) {
            if (q.row != k.row || q.cluster != k.cluster || q.slot.equals(not) || side * (q.gx - gx) < 0) continue;
            if (best == null || Math.abs(q.gx - gx) < Math.abs(best.gx - gx)) best = q;
        }
        return best;
    }

    /**
     * A key at (x, y) mm belongs to a thumb that turns out to reach differently: it goes to the same
     * place in the new reach that it had in the old one, as far between near and far and as far
     * along the arc. Returns the way there, {dx, dy} mm.
     */
    public static double[] follow(ThumbProfile was, ThumbProfile now, double x, double y) {
        double phi = was.localPhi(x, y), r = was.radius(x, y);
        double along = (phi - was.phiLo) / (was.phiHi - was.phiLo);
        double turned = now.phiLo + along * (now.phiHi - now.phiLo);
        double in = was.bandIn(phi), out = was.bandOut(phi);
        double share = (r - in) / Math.max(1, out - in);
        double[] to = now.pointAt(turned, now.bandIn(turned) + share * (now.bandOut(turned) - now.bandIn(turned)));
        double dx = to[0] - x, dy = to[1] - y;
        return Double.isNaN(dx + dy) || Double.isInfinite(dx + dy) ? new double[2] : new double[]{dx, dy};
    }

    // ------------------------------------------------------------------ one key

    private static boolean step(Placed[] was, Placed[] now, Mode mode, Params p, int i, double dx, double dy) {
        if (Geo.hypot(dx, dy) < 0.01) return false;
        double x = now[i].x, y = now[i].y;
        for (double f = 1; f > 0.05; f *= 0.5) {
            now[i].x = x + dx * f;
            now[i].y = y + dy * f;
            if (fits(was, now, mode, p, i)) return true;
        }
        now[i].x = x;
        now[i].y = y;
        return false;
    }

    private static boolean fits(Placed[] was, Placed[] now, Mode mode, Params p, int i) {
        Placed q = now[i];
        double ex = 0.5 * wide(q), ey = 0.5 * tall(q);
        // a key that hung over an edge before may stay there, but go no further
        if (q.x - ex < Math.min(p.xMin, was[i].x - ex) - 1e-9 || q.x + ex > Math.max(p.xMax, was[i].x + ex) + 1e-9
                || q.y - ey < Math.min(p.yMin, was[i].y - ey) - 1e-9 || q.y + ey > Math.max(p.yMax, was[i].y + ey) + 1e-9) return false;
        for (int j = 0; j < now.length; j++) {
            if (j == i || (mode == Mode.SPLIT && now[j].cluster != q.cluster)) continue;
            double room = room(q, now[j]);
            if (room < 1 && room < room(was[i], was[j]) - 1e-9) return false;
        }
        return true;
    }

    /** How far apart two keys are, as a share of the nearest they may come. */
    private static double room(Placed a, Placed b) {
        double th = 0.5 * (a.rot + b.rot), c = Math.cos(th), s = Math.sin(th);
        double dx = b.x - a.x, dy = b.y - a.y;
        double along = Math.abs(c * dx + s * dy) / (0.5 * (a.w + b.w) * NEAR_ROW);
        double across = Math.abs(-s * dx + c * dy) / (0.5 * (a.h + b.h) * NEAR_COLUMN);
        return Math.max(along, across);
    }

    private static double wide(Placed q) {
        return q.w * Math.abs(Math.cos(q.rot)) + q.h * Math.abs(Math.sin(q.rot));
    }

    private static double tall(Placed q) {
        return q.w * Math.abs(Math.sin(q.rot)) + q.h * Math.abs(Math.cos(q.rot));
    }

    // ------------------------------------------------------------------ all of them

    private static int half(Placed q, Mode mode) {
        return mode == Mode.SPLIT ? q.cluster : 0;
    }

    private static List<List<Integer>> rows(Placed[] keys, Mode mode) {
        List<List<Integer>> out = new ArrayList<>();
        for (int g = 0; g < 2; g++) {
            for (int r = 0; r < 4; r++) {
                List<Integer> row = new ArrayList<>();
                for (int i = 0; i < keys.length; i++) if (keys[i].row == r && half(keys[i], mode) == g) row.add(i);
                row.sort(Comparator.comparingDouble(i -> keys[i].gx));
                if (!row.isEmpty()) out.add(row);
            }
        }
        return out;
    }

    /** Each key turns as much as the line between its two neighbours does. */
    private static void turn(Placed[] keys, List<List<Integer>> rows, double[] x, double[] y, double[] rot) {
        for (int i = 0; i < keys.length; i++) rot[i] = keys[i].rot;
        for (List<Integer> row : rows) {
            int m = row.size();
            if (m < 2) continue;
            for (int k = 0; k < m; k++) {
                int i = row.get(k), a = row.get(Math.max(0, k - 1)), b = row.get(Math.min(m - 1, k + 1));
                double before = Math.atan2(keys[b].y - keys[a].y, keys[b].x - keys[a].x);
                double after = Math.atan2(y[b] - y[a], x[b] - x[a]);
                double most = Math.max(LayoutSolver.MAX_ROTATION_RAD, Math.abs(keys[i].rot));
                rot[i] = Geo.clamp(keys[i].rot + Geo.wrap(after - before), -most, most);
            }
        }
    }

    /**
     * Matching rows of the two halves stay within {@link #LEVEL} of one height at the middle. What
     * is too much comes off the halves in proportion to how far each was going up or down, so one
     * that wasn't going anywhere stays.
     */
    private static void level(Placed[] keys, double[] x, double[] y) {
        double was = 0, now = 0;
        int rows = 0;
        for (int r = 0; r < 4; r++) {
            int l = -1, q = -1;
            for (int i = 0; i < keys.length; i++) {
                if (keys[i].row != r) continue;
                if (keys[i].cluster == 0 && (l < 0 || keys[i].gx > keys[l].gx)) l = i;
                if (keys[i].cluster == 1 && (q < 0 || keys[i].gx < keys[q].gx)) q = i;
            }
            if (l < 0 || q < 0) continue;
            was += keys[q].y - keys[l].y;
            now += y[q] - y[l];
            rows++;
        }
        if (rows == 0) return;
        was /= rows;
        now /= rows;
        double over = Math.abs(now) - Math.max(LEVEL, Math.abs(was));
        if (over <= 0) return;
        double[] up = new double[2], count = new double[2];
        for (int i = 0; i < keys.length; i++) {
            up[keys[i].cluster] += y[i] - keys[i].y;
            count[keys[i].cluster]++;
        }
        double l = Math.abs(up[0] / Math.max(1, count[0])), q = Math.abs(up[1] / Math.max(1, count[1]));
        double share = l + q < 1e-9 ? 0.5 : q / (l + q); // of the right half
        double sign = Math.signum(now);
        for (int i = 0; i < keys.length; i++) y[i] += keys[i].cluster == 1 ? -sign * over * share : sign * over * (1 - share);
    }

    /**
     * A half that would hang over an edge further than it did comes back by that much at the edge.
     * Up to {@link #DRAWN_IN} of its width or height it does so by drawing in evenly, so its far side
     * still gets where it was going; the rest it goes back as a whole.
     */
    private static void keepOn(Placed[] was, Placed[] keys, Mode mode, int g, Params p, double[] x, double[] y, double[] rot) {
        double left = 0, right = 0, low = 0, high = 0, l0 = 0, r0 = 0, b0 = 0, t0 = 0;
        boolean any = false;
        for (int i = 0; i < keys.length; i++) {
            Placed q = was[i];
            if (half(q, mode) != g) continue;
            any = true;
            l0 = Math.max(l0, p.xMin - (q.x - wide(q) / 2));
            r0 = Math.max(r0, q.x + wide(q) / 2 - p.xMax);
            b0 = Math.max(b0, p.yMin - (q.y - tall(q) / 2));
            t0 = Math.max(t0, q.y + tall(q) / 2 - p.yMax);
            Placed n = new Placed(q.slot, x[i], y[i], rot[i], keys[i].w, keys[i].h, q.cluster, q.row, q.gx);
            left = Math.max(left, p.xMin - (n.x - wide(n) / 2));
            right = Math.max(right, n.x + wide(n) / 2 - p.xMax);
            low = Math.max(low, p.yMin - (n.y - tall(n) / 2));
            high = Math.max(high, n.y + tall(n) / 2 - p.yMax);
        }
        if (!any) return;
        back(keys, mode, g, x, Math.max(0, left - l0), Math.max(0, right - r0));
        back(keys, mode, g, y, Math.max(0, low - b0), Math.max(0, high - t0));
    }

    /** One half's places along one direction, over the near edge by {@code near} mm or over the far one by {@code far}. */
    private static void back(Placed[] keys, Mode mode, int g, double[] at, double near, double far) {
        if (near == 0 && far == 0) return;
        double lo = 1e9, hi = -1e9;
        for (int i = 0; i < at.length; i++) {
            if (half(keys[i], mode) != g) continue;
            lo = Math.min(lo, at[i]);
            hi = Math.max(hi, at[i]);
        }
        double span = hi - lo;
        // over both edges at once: half way between
        double drawn = near > 0 && far > 0 || span < 1 ? 0 : Math.min(near + far, DRAWN_IN * span);
        double whole = near > 0 && far > 0 ? (near - far) / 2 : near > 0 ? near - drawn : drawn - far;
        for (int i = 0; i < at.length; i++) {
            if (half(keys[i], mode) != g) continue;
            double share = drawn == 0 ? 0 : near > 0 ? (hi - at[i]) / span : (lo - at[i]) / span;
            at[i] += whole + drawn * share;
        }
    }

    /** Pushes keys apart that came too near, both by the same, until none is. Ones that were nearer before may stay so. */
    private static void apart(Placed[] keys, Mode mode, List<List<Integer>> rows, Params p, double[] x, double[] y, double[] rot) {
        List<int[]> pairs = new ArrayList<>(); // a, b, 0 along the row or 1 row over row
        List<Double> need = new ArrayList<>();
        for (List<Integer> row : rows) {
            for (int k = 1; k < row.size(); k++) {
                int a = row.get(k - 1), b = row.get(k);
                pairs.add(new int[]{a, b, 0});
                need.add(Math.min(ROW * 0.5 * (keys[a].w + keys[b].w), gap(keys[a], keys[b], 0)));
            }
        }
        for (int a = 0; a < keys.length; a++) {
            for (int b = 0; b < keys.length; b++) {
                Placed up = keys[a], low = keys[b];
                if (low.row != up.row + 1 || half(up, mode) != half(low, mode)) continue;
                if (Math.abs(gap(up, low, 2)) > 0.42 * (up.w + low.w)) continue; // not one over the other
                pairs.add(new int[]{a, b, 1});
                need.add(Math.min(COLUMN * 0.5 * (up.h + low.h), gap(up, low, 1)));
            }
        }
        for (int round = 0; round < 200; round++) {
            double worst = 0;
            for (int e = 0; e < pairs.size(); e++) {
                int a = pairs.get(e)[0], b = pairs.get(e)[1];
                double th = 0.5 * (rot[a] + rot[b]), c = Math.cos(th), s = Math.sin(th);
                boolean along = pairs.get(e)[2] == 0;
                double ux = along ? c : s, uy = along ? s : -c; // from a to b
                double missing = need.get(e) - ((x[b] - x[a]) * ux + (y[b] - y[a]) * uy);
                if (missing <= 0) continue;
                worst = Math.max(worst, missing);
                x[a] -= ux * missing / 2;
                y[a] -= uy * missing / 2;
                x[b] += ux * missing / 2;
                y[b] += uy * missing / 2;
            }
            if (worst < 0.004) return;
            for (int i = 0; i < keys.length; i++) {
                Placed q = keys[i];
                double ex = 0.5 * wide(q), ey = 0.5 * tall(q);
                double lx = Math.min(p.xMin + ex, q.x), hx = Math.max(p.xMax - ex, q.x);
                double ly = Math.min(p.yMin + ey, q.y), hy = Math.max(p.yMax - ey, q.y);
                x[i] = Geo.clamp(x[i], lx, hx);
                y[i] = Geo.clamp(y[i], ly, hy);
            }
        }
    }

    /** From a to b: 0 along their row, 1 down across it, 2 along it, either way. */
    private static double gap(Placed a, Placed b, int how) {
        double th = 0.5 * (a.rot + b.rot), c = Math.cos(th), s = Math.sin(th);
        double dx = b.x - a.x, dy = b.y - a.y;
        return how == 1 ? s * dx - c * dy : c * dx + s * dy;
    }
}
