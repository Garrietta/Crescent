package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Turns placed keys into tiles that fill the keyboard without gaps or overlaps.
 *
 * Neighbouring rows share ONE dividing line (built halfway between them), and
 * keys in a row are separated by cuts halfway between neighbours. Every tile is
 * bounded by those shared lines, so tiles always meet exactly: a wide key such
 * as the space bar bends with the row above it, and nothing can overlap. Cuts
 * lean toward the less-used key, so frequent keys get a slightly larger share.
 *
 * Coordinates: display millimetres, y up. Each tile polygon starts at its
 * top-left corner and runs clockwise on screen (top edge left to right, right
 * cut, bottom edge right to left, left cut).
 */
public final class KeyCells {
    private KeyCells() {}

    /** Extra room given to keys on the outside of the keyboard (fraction of pitch). */
    private static final double OUTER_PAD = 0.12;
    /** Largest share a frequent key may take from a neighbour (fraction of the narrower key). */
    private static final double MAX_BIAS = 0.11;

    public static final class Result {
        /** Tile outline per slot: x,y pairs. */
        public final Map<String, double[]> tiles = new HashMap<>();
        /** Visual centre of each tile, for the label. */
        public final Map<String, double[]> anchors = new HashMap<>();
        /** The tile's four corners: top-left, top-right, bottom-right, bottom-left. */
        public final Map<String, double[]> corners = new HashMap<>();
    }

    public static Map<String, double[]> build(LayoutSolver.Placed[] keys, Map<String, Double> freq,
                                              boolean split, double pitchX, double pitchY) {
        return compute(keys, freq, split, pitchX, pitchY).tiles;
    }

    public static Result compute(LayoutSolver.Placed[] keys, Map<String, Double> freq,
                                 boolean split, double pitchX, double pitchY) {
        Result res = new Result();
        Map<Integer, TreeMap<Integer, List<LayoutSolver.Placed>>> groups = new HashMap<>();
        for (LayoutSolver.Placed k : keys) {
            int g = split ? k.cluster : 0;
            groups.computeIfAbsent(g, x -> new TreeMap<>()).computeIfAbsent(k.row, x -> new ArrayList<>()).add(k);
        }
        for (TreeMap<Integer, List<LayoutSolver.Placed>> rowsMap : groups.values()) {
            // a key two rows tall (the thumb space key) takes part in both rows
            List<LayoutSolver.Placed> tall = new ArrayList<>();
            for (List<LayoutSolver.Placed> r : new ArrayList<>(rowsMap.values())) {
                for (LayoutSolver.Placed k : r) {
                    if (k.h > 1.5 * pitchY && rowsMap.containsKey(k.row - 1)) tall.add(k);
                }
            }
            for (LayoutSolver.Placed k : tall) rowsMap.get(k.row - 1).add(k);
            List<List<LayoutSolver.Placed>> rows = new ArrayList<>();
            for (List<LayoutSolver.Placed> r : rowsMap.values()) {
                r.sort(Comparator.comparingDouble(k -> k.gx));
                rows.add(r);
            }
            // one dividing line above each row, plus one below the last
            List<List<double[]>> lines = new ArrayList<>();
            lines.add(outerLine(rows.get(0), true, pitchX, pitchY));
            for (int i = 0; i + 1 < rows.size(); i++) {
                List<LayoutSolver.Placed> a = new ArrayList<>(rows.get(i)), b = new ArrayList<>(rows.get(i + 1));
                a.removeAll(tall);  // the line runs through the middle of a tall key: it is not a border
                b.removeAll(tall);
                if (a.isEmpty()) a = rows.get(i);
                if (b.isEmpty()) b = rows.get(i + 1);
                lines.add(sharedLine(a, b, pitchX, pitchY));
            }
            lines.add(outerLine(rows.get(rows.size() - 1), false, pitchX, pitchY));
            Map<String, Cell> upper = new HashMap<>();
            for (int i = 0; i < rows.size(); i++) {
                for (Cell c : tileRow(rows.get(i), lines.get(i), lines.get(i + 1), freq, pitchX)) {
                    if (tall.contains(c.k)) {
                        Cell up = upper.get(c.k.slot);
                        if (up == null) { upper.put(c.k.slot, c); continue; }
                        put(res, c.k, merge(up, c));
                    } else {
                        put(res, c.k, c);
                    }
                }
            }
        }
        return res;
    }

    /** One key's piece of a row: where its cuts cross the row's top and bottom lines ({param, x, y}). */
    private static final class Cell {
        LayoutSolver.Placed k;
        double[] tl, tr, br, bl;
        List<double[]> top, bot;
        /** Outline (x, y pairs), TL first; and its four corners. */
        double[] poly;
        double[] corners;
    }

    private static void put(Result res, LayoutSolver.Placed k, Cell c) {
        res.tiles.put(k.slot, c.poly);
        res.corners.put(k.slot, c.corners);
        double[] q = c.corners;
        res.anchors.put(k.slot, new double[]{(q[0] + q[2] + q[4] + q[6]) / 4, (q[1] + q[3] + q[5] + q[7]) / 4});
    }

    /** Vertices of the polyline strictly between parameters a and b, in order from a to b. */
    private static List<double[]> between(List<double[]> line, double a, double b) {
        List<double[]> out = new ArrayList<>();
        if (a < b) {
            for (int v = (int) Math.floor(a) + 1; v <= Math.floor(b) && v < line.size(); v++) {
                if (v > a && v < b) out.add(line.get(v).clone());
            }
        } else {
            for (int v = (int) Math.floor(a); v > b && v >= 0; v--) {
                if (v < a && v < line.size()) out.add(line.get(v).clone());
            }
        }
        return out;
    }

    private static double[] xy(double[] c) {
        return new double[]{c[1], c[2]};
    }

    private static double[] flatten(List<double[]> pts) {
        double[] flat = new double[pts.size() * 2];
        for (int i = 0; i < pts.size(); i++) {
            flat[2 * i] = pts.get(i)[0];
            flat[2 * i + 1] = pts.get(i)[1];
        }
        return flat;
    }

    /** A tall key's two pieces (upper row, lower row) joined along the line between them. */
    private static Cell merge(Cell u, Cell d) {
        List<double[]> p = new ArrayList<>();
        p.add(xy(u.tl));
        p.addAll(between(u.top, u.tl[0], u.tr[0]));
        p.add(xy(u.tr));
        p.add(xy(u.br));
        p.addAll(between(u.bot, u.br[0], d.tr[0]));
        p.add(xy(d.tr));
        p.add(xy(d.br));
        p.addAll(between(d.bot, d.br[0], d.bl[0]));
        p.add(xy(d.bl));
        p.add(xy(d.tl));
        p.addAll(between(d.top, d.tl[0], u.bl[0]));
        p.add(xy(u.bl));
        Cell m = new Cell();
        m.k = u.k;
        m.tl = u.tl; m.tr = u.tr; m.br = d.br; m.bl = d.bl;
        m.poly = flatten(p);
        m.corners = new double[]{u.tl[1], u.tl[2], u.tr[1], u.tr[2], d.br[1], d.br[2], d.bl[1], d.bl[2]};
        return m;
    }

    // ------------------------------------------------------------------ dividing lines

    private static double[] up(LayoutSolver.Placed k) {
        return new double[]{-Math.sin(k.rot), Math.cos(k.rot)};
    }

    private static double[] along(LayoutSolver.Placed k) {
        return new double[]{Math.cos(k.rot), Math.sin(k.rot)};
    }

    /** Point on the key's top (top=true) or bottom edge at along-offset s from its centre. */
    private static double[] edgePoint(LayoutSolver.Placed k, boolean top, double s) {
        double[] u = along(k), v = up(k);
        double hh = (top ? 1 : -1) * k.h / 2;
        return new double[]{k.x + u[0] * s + v[0] * hh, k.y + u[1] * s + v[1] * hh};
    }

    /** Samples along a row's top or bottom edge (corners and midpoints of every key). */
    private static List<double[]> edgeSamples(List<LayoutSolver.Placed> row, boolean top) {
        List<double[]> pts = new ArrayList<>();
        for (LayoutSolver.Placed k : row) {
            int n = Math.max(2, (int) Math.round(k.w / (k.h * 0.5)));
            for (int i = 0; i <= n; i++) pts.add(edgePoint(k, top, -k.w / 2 + k.w * i / n));
        }
        return pts;
    }

    private static double[] rowDirection(List<LayoutSolver.Placed> a, List<LayoutSolver.Placed> b) {
        double sx = 0, sy = 0;
        for (LayoutSolver.Placed k : a) { sx += Math.cos(k.rot); sy += Math.sin(k.rot); }
        if (b != null) for (LayoutSolver.Placed k : b) { sx += Math.cos(k.rot); sy += Math.sin(k.rot); }
        double l = Math.max(1e-9, Math.hypot(sx, sy));
        return new double[]{sx / l, sy / l};
    }

    private static List<double[]> outerLine(List<LayoutSolver.Placed> row, boolean top, double pitchX, double pitchY) {
        List<double[]> pts = new ArrayList<>();
        for (LayoutSolver.Placed k : row) {
            double[] v = up(k);
            double d = (top ? 1 : -1) * OUTER_PAD * pitchY;
            int n = Math.max(2, (int) Math.round(k.w / (k.h * 0.5)));
            for (int i = 0; i <= n; i++) {
                double[] p = edgePoint(k, top, -k.w / 2 + k.w * i / n);
                pts.add(new double[]{p[0] + v[0] * d, p[1] + v[1] * d});
            }
        }
        return finishLine(pts, rowDirection(row, null), pitchX);
    }

    /** The single line both rows will use as their shared edge: halfway between them. */
    private static List<double[]> sharedLine(List<LayoutSolver.Placed> above, List<LayoutSolver.Placed> below,
                                             double pitchX, double pitchY) {
        List<double[]> bot = edgeSamples(above, false);
        List<double[]> top = edgeSamples(below, true);
        List<double[]> pts = new ArrayList<>();
        double[] dir = rowDirection(above, below);
        double[] nrm = {-dir[1], dir[0]};
        for (double[] p : bot) {
            double[] q = closest(top, p);
            pts.add(meet(p, q, nrm, pitchY, -1));
        }
        for (double[] p : top) {
            double[] q = closest(bot, p);
            pts.add(meet(p, q, nrm, pitchY, +1));
        }
        return finishLine(pts, dir, pitchX);
    }

    /** Halfway (along the row normal) between p and its partner q, or a small pad if there is none nearby. */
    private static double[] meet(double[] p, double[] q, double[] nrm, double pitchY, int sideIfAlone) {
        if (q != null && Math.hypot(q[0] - p[0], q[1] - p[1]) < 0.75 * pitchY) {
            double dv = (q[0] - p[0]) * nrm[0] + (q[1] - p[1]) * nrm[1];
            return new double[]{p[0] + nrm[0] * dv / 2, p[1] + nrm[1] * dv / 2};
        }
        double d = sideIfAlone * OUTER_PAD * pitchY;
        return new double[]{p[0] + nrm[0] * d, p[1] + nrm[1] * d};
    }

    /** Sorts along the row, merges near-duplicates, smooths, and extends both ends. */
    private static List<double[]> finishLine(List<double[]> pts, double[] dir, double pitchX) {
        pts.sort(Comparator.comparingDouble(p -> p[0] * dir[0] + p[1] * dir[1]));
        List<double[]> merged = new ArrayList<>();
        double minGap = 0.18 * pitchX;
        for (double[] p : pts) {
            if (!merged.isEmpty()) {
                double[] last = merged.get(merged.size() - 1);
                double gap = (p[0] - last[0]) * dir[0] + (p[1] - last[1]) * dir[1];
                if (gap < minGap) {
                    last[0] = (last[0] + p[0]) / 2;
                    last[1] = (last[1] + p[1]) / 2;
                    continue;
                }
            }
            merged.add(new double[]{p[0], p[1]});
        }
        // light smoothing across the row (keeps it a clean curve)
        if (merged.size() >= 3) {
            List<double[]> sm = new ArrayList<>();
            sm.add(merged.get(0));
            for (int i = 1; i + 1 < merged.size(); i++) {
                double[] a = merged.get(i - 1), b = merged.get(i), c = merged.get(i + 1);
                sm.add(new double[]{0.25 * a[0] + 0.5 * b[0] + 0.25 * c[0], 0.25 * a[1] + 0.5 * b[1] + 0.25 * c[1]});
            }
            sm.add(merged.get(merged.size() - 1));
            merged = sm;
        }
        // extend both ends so every cut is sure to cross the line
        double ext = 2.5 * pitchX;
        if (merged.size() >= 2) {
            double[] a = merged.get(0), b = merged.get(1);
            double[] y = merged.get(merged.size() - 2), z = merged.get(merged.size() - 1);
            merged.add(0, extend(b, a, ext));
            merged.add(extend(y, z, ext));
        } else if (merged.size() == 1) {
            double[] a = merged.get(0);
            merged.add(0, new double[]{a[0] - dir[0] * ext, a[1] - dir[1] * ext});
            merged.add(new double[]{a[0] + dir[0] * ext, a[1] + dir[1] * ext});
        }
        return merged;
    }

    private static double[] extend(double[] from, double[] to, double by) {
        double dx = to[0] - from[0], dy = to[1] - from[1], l = Math.max(1e-9, Math.hypot(dx, dy));
        return new double[]{to[0] + dx / l * by, to[1] + dy / l * by};
    }

    private static double[] closest(List<double[]> pts, double[] p) {
        double[] best = null;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i + 1 < pts.size(); i++) {
            double[] a = pts.get(i), b = pts.get(i + 1);
            double ex = b[0] - a[0], ey = b[1] - a[1];
            double l2 = ex * ex + ey * ey;
            double t = l2 < 1e-12 ? 0 : Geo.clamp(((p[0] - a[0]) * ex + (p[1] - a[1]) * ey) / l2, 0, 1);
            double qx = a[0] + ex * t, qy = a[1] + ey * t;
            double d = Math.hypot(qx - p[0], qy - p[1]);
            if (d < bd) {
                bd = d;
                best = new double[]{qx, qy};
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ tiles

    /** Where the line through p with direction d crosses the polyline: {segment + t, x, y}. */
    private static double[] cross(List<double[]> line, double[] p, double[] d) {
        double[] best = null;
        double bestDist = Double.MAX_VALUE;
        for (int i = 0; i + 1 < line.size(); i++) {
            double[] a = line.get(i), b = line.get(i + 1);
            double ex = b[0] - a[0], ey = b[1] - a[1];
            double den = d[0] * ey - d[1] * ex;
            if (Math.abs(den) < 1e-12) continue;
            double t = ((a[0] - p[0]) * d[1] - (a[1] - p[1]) * d[0]) / den; // along segment
            if (t < -1e-9 || t > 1 + 1e-9) continue;
            double x = a[0] + ex * t, y = a[1] + ey * t;
            double dist = Math.abs((x - p[0]) * d[0] + (y - p[1]) * d[1]);
            if (dist < bestDist) {
                bestDist = dist;
                best = new double[]{i + Geo.clamp(t, 0, 1), x, y};
            }
        }
        if (best == null) {
            // parallel or missed: fall back to the closest vertex
            int bi = 0;
            double bd = Double.MAX_VALUE;
            for (int i = 0; i < line.size(); i++) {
                double[] a = line.get(i);
                double dd = Math.abs((a[0] - p[0]) * -d[1] + (a[1] - p[1]) * d[0]);
                if (dd < bd) { bd = dd; bi = i; }
            }
            double[] a = line.get(bi);
            best = new double[]{bi, a[0], a[1]};
        }
        return best;
    }

    private static List<Cell> tileRow(List<LayoutSolver.Placed> row, List<double[]> topLine, List<double[]> botLine,
                                      Map<String, Double> freq, double pitchX) {
        int n = row.size();
        // cut i separates key i-1 and key i (cut 0 = outer left side, cut n = outer right side)
        double[][] cutP = new double[n + 1][];
        double[][] cutD = new double[n + 1][];
        for (int i = 0; i <= n; i++) {
            if (i == 0 || i == n) {
                LayoutSolver.Placed k = row.get(i == 0 ? 0 : n - 1);
                double[] u = along(k);
                double s = (i == 0 ? -1 : 1) * (k.w / 2 + OUTER_PAD * pitchX);
                cutP[i] = new double[]{k.x + u[0] * s, k.y + u[1] * s};
                cutD[i] = up(k);
            } else {
                LayoutSolver.Placed a = row.get(i - 1), b = row.get(i);
                double[] ua = along(a), ub = along(b);
                double[] ra = {a.x + ua[0] * a.w / 2, a.y + ua[1] * a.w / 2};
                double[] lb = {b.x - ub[0] * b.w / 2, b.y - ub[1] * b.w / 2};
                double dx = b.x - a.x, dy = b.y - a.y, dl = Math.max(1e-9, Math.hypot(dx, dy));
                double fa = freq == null ? 1 : freq.getOrDefault(a.slot, 1.0);
                double fb = freq == null ? 1 : freq.getOrDefault(b.slot, 1.0);
                double bias = Geo.clamp(0.06 * Math.log(Math.max(1e-3, fa) / Math.max(1e-3, fb)), -MAX_BIAS, MAX_BIAS)
                        * Math.min(a.w, b.w);
                cutP[i] = new double[]{(ra[0] + lb[0]) / 2 + dx / dl * bias, (ra[1] + lb[1]) / 2 + dy / dl * bias};
                double[] va = up(a), vb = up(b);
                double vx = va[0] + vb[0], vy = va[1] + vb[1], vl = Math.max(1e-9, Math.hypot(vx, vy));
                cutD[i] = new double[]{vx / vl, vy / vl};
            }
        }
        double[][] top = new double[n + 1][], bot = new double[n + 1][];
        for (int i = 0; i <= n; i++) {
            top[i] = cross(topLine, cutP[i], cutD[i]);
            bot[i] = cross(botLine, cutP[i], cutD[i]);
        }
        List<Cell> out = new ArrayList<>();
        for (int j = 0; j < n; j++) {
            Cell c = new Cell();
            c.k = row.get(j);
            c.tl = top[j]; c.tr = top[j + 1]; c.br = bot[j + 1]; c.bl = bot[j];
            c.top = topLine; c.bot = botLine;
            List<double[]> poly = new ArrayList<>();
            poly.add(xy(c.tl));
            poly.addAll(between(topLine, c.tl[0], c.tr[0]));
            poly.add(xy(c.tr));
            poly.add(xy(c.br));
            poly.addAll(between(botLine, c.br[0], c.bl[0]));
            poly.add(xy(c.bl));
            c.poly = flatten(poly);
            c.corners = new double[]{c.tl[1], c.tl[2], c.tr[1], c.tr[2], c.br[1], c.br[2], c.bl[1], c.bl[2]};
            out.add(c);
        }
        return out;
    }

    // ------------------------------------------------------------------ polygon helpers

    /**
     * Moves every edge of a polygon (x,y pairs) inward by d (outward if d is
     * negative). Works for the gently bent tiles this class makes.
     */
    public static double[] inset(double[] poly, double d) {
        int n = poly.length / 2;
        if (n < 3) return poly.clone();
        double area = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            area += poly[2 * i] * poly[2 * j + 1] - poly[2 * j] * poly[2 * i + 1];
        }
        double sgn = area >= 0 ? 1 : -1;
        double[][] lines = new double[n][];
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            double ex = poly[2 * j] - poly[2 * i], ey = poly[2 * j + 1] - poly[2 * i + 1];
            double l = Math.max(1e-9, Math.hypot(ex, ey));
            double nx = -ey / l * sgn, ny = ex / l * sgn;
            lines[i] = new double[]{poly[2 * i] + nx * d, poly[2 * i + 1] + ny * d, ex, ey};
        }
        double[] out = new double[poly.length];
        for (int i = 0; i < n; i++) {
            double[] a = lines[(i + n - 1) % n], b = lines[i];
            double den = a[2] * b[3] - a[3] * b[2];
            double la = Math.hypot(a[2], a[3]), lb = Math.hypot(b[2], b[3]);
            if (Math.abs(den) < 1e-6 * la * lb) {
                out[2 * i] = b[0];
                out[2 * i + 1] = b[1];
                continue;
            }
            double t = ((b[0] - a[0]) * b[3] - (b[1] - a[1]) * b[2]) / den;
            out[2 * i] = a[0] + a[2] * t;
            out[2 * i + 1] = a[1] + a[3] * t;
        }
        return out;
    }

    public static boolean contains(double[] poly, double x, double y) {
        int n = poly.length / 2;
        boolean in = false;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            double xi = poly[2 * i], yi = poly[2 * i + 1], xj = poly[2 * j], yj = poly[2 * j + 1];
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) in = !in;
        }
        return in;
    }
}
