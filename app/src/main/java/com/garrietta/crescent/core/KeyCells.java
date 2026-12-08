package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns placed keys into tiles that fill the keyboard: every key becomes a
 * quadrilateral (trapezoid / rhombus) whose edges sit halfway to its
 * neighbours, so there is no dead space between keys. Within a row, the cut
 * between two keys leans toward the less used one, so frequent keys get a
 * slightly larger share of the space.
 *
 * Output polygons are in display millimetres (y up), corners ordered
 * top-left, top-right, bottom-right, bottom-left in the key's own frame.
 */
public final class KeyCells {
    private KeyCells() {}

    /** Extra room given to keys on the outside of the keyboard (fraction of pitch). */
    private static final double OUTER_PAD = 0.12;
    /** Largest share a frequent key may take from a neighbour (fraction of the narrower key). */
    private static final double MAX_BIAS = 0.11;

    public static Map<String, double[]> build(LayoutSolver.Placed[] keys, Map<String, Double> freq,
                                              boolean split, double pitchX, double pitchY) {
        Map<String, double[]> out = new HashMap<>();
        // group rows
        Map<String, List<LayoutSolver.Placed>> rows = new HashMap<>();
        for (LayoutSolver.Placed k : keys) {
            int g = split ? k.cluster : 0;
            rows.computeIfAbsent(g + ":" + k.row, x -> new ArrayList<>()).add(k);
        }
        for (List<LayoutSolver.Placed> r : rows.values()) r.sort(Comparator.comparingDouble(k -> k.gx));

        // key corners and adjusted (vertically filled) corners
        Map<String, double[][]> corners = new HashMap<>();
        for (LayoutSolver.Placed k : keys) corners.put(k.slot, rawCorners(k));
        Map<String, double[][]> filled = new HashMap<>();
        for (LayoutSolver.Placed k : keys) {
            int g = split ? k.cluster : 0;
            List<LayoutSolver.Placed> above = rows.get(g + ":" + (k.row - 1));
            List<LayoutSolver.Placed> below = rows.get(g + ":" + (k.row + 1));
            double[][] c = corners.get(k.slot);
            double[] up = {-Math.sin(k.rot), Math.cos(k.rot)};
            double[][] f = new double[4][];
            // 0 TL, 1 TR -> meet the row above; 2 BR, 3 BL -> meet the row below
            f[0] = fill(c[0], up, edgePolyline(above, corners, false), pitchY, +1);
            f[1] = fill(c[1], up, edgePolyline(above, corners, false), pitchY, +1);
            f[2] = fill(c[2], up, edgePolyline(below, corners, true), pitchY, -1);
            f[3] = fill(c[3], up, edgePolyline(below, corners, true), pitchY, -1);
            filled.put(k.slot, f);
        }

        // horizontal cuts within each row
        for (List<LayoutSolver.Placed> r : rows.values()) {
            int n = r.size();
            double[][] leftTop = new double[n][], leftBot = new double[n][];
            double[][] rightTop = new double[n][], rightBot = new double[n][];
            for (int i = 0; i < n; i++) {
                LayoutSolver.Placed k = r.get(i);
                double[][] f = filled.get(k.slot);
                double[] along = {Math.cos(k.rot), Math.sin(k.rot)};
                if (i == 0) {
                    leftTop[i] = add(f[0], along, -OUTER_PAD * pitchX);
                    leftBot[i] = add(f[3], along, -OUTER_PAD * pitchX);
                }
                if (i == n - 1) {
                    rightTop[i] = add(f[1], along, OUTER_PAD * pitchX);
                    rightBot[i] = add(f[2], along, OUTER_PAD * pitchX);
                }
                if (i < n - 1) {
                    LayoutSolver.Placed b = r.get(i + 1);
                    double[][] fb = filled.get(b.slot);
                    double dx = b.x - k.x, dy = b.y - k.y, d = Math.max(1e-6, Math.hypot(dx, dy));
                    double[] dir = {dx / d, dy / d};
                    double fa = freq == null ? 1 : freq.getOrDefault(k.slot, 1.0);
                    double fbq = freq == null ? 1 : freq.getOrDefault(b.slot, 1.0);
                    double bias = Geo.clamp(0.06 * Math.log(Math.max(1e-3, fa) / Math.max(1e-3, fbq)), -MAX_BIAS, MAX_BIAS)
                            * Math.min(k.w, b.w);
                    double[] top = add(mid(f[1], fb[0]), dir, bias);
                    double[] bot = add(mid(f[2], fb[3]), dir, bias);
                    rightTop[i] = top;
                    rightBot[i] = bot;
                    leftTop[i + 1] = top;
                    leftBot[i + 1] = bot;
                }
            }
            for (int i = 0; i < n; i++) {
                out.put(r.get(i).slot, new double[]{
                        leftTop[i][0], leftTop[i][1], rightTop[i][0], rightTop[i][1],
                        rightBot[i][0], rightBot[i][1], leftBot[i][0], leftBot[i][1]});
            }
        }
        return out;
    }

    private static double[][] rawCorners(LayoutSolver.Placed k) {
        double c = Math.cos(k.rot), s = Math.sin(k.rot);
        double[] u = {c, s}, v = {-s, c};
        double hw = k.w / 2, hh = k.h / 2;
        return new double[][]{
                {k.x - u[0] * hw + v[0] * hh, k.y - u[1] * hw + v[1] * hh}, // TL
                {k.x + u[0] * hw + v[0] * hh, k.y + u[1] * hw + v[1] * hh}, // TR
                {k.x + u[0] * hw - v[0] * hh, k.y + u[1] * hw - v[1] * hh}, // BR
                {k.x - u[0] * hw - v[0] * hh, k.y - u[1] * hw - v[1] * hh}, // BL
        };
    }

    /** Bottom edges of a row (for the row above) or top edges (for the row below), as one polyline. */
    private static List<double[]> edgePolyline(List<LayoutSolver.Placed> row, Map<String, double[][]> corners, boolean top) {
        List<double[]> pts = new ArrayList<>();
        if (row == null) return pts;
        for (LayoutSolver.Placed k : row) {
            double[][] c = corners.get(k.slot);
            if (top) {
                pts.add(c[0]);
                pts.add(c[1]);
            } else {
                pts.add(c[3]);
                pts.add(c[2]);
            }
        }
        return pts;
    }

    /**
     * Moves a corner along the key's up/down axis halfway to the neighbouring
     * row's edge, or adds outer padding if there is no row there.
     */
    private static double[] fill(double[] p, double[] up, List<double[]> poly, double pitchY, int sign) {
        double[] q = closest(poly, p);
        if (q != null && Math.hypot(q[0] - p[0], q[1] - p[1]) < 0.6 * pitchY) {
            double dv = (q[0] - p[0]) * up[0] + (q[1] - p[1]) * up[1];
            return new double[]{p[0] + up[0] * dv / 2, p[1] + up[1] * dv / 2};
        }
        return new double[]{p[0] + up[0] * sign * OUTER_PAD * pitchY, p[1] + up[1] * sign * OUTER_PAD * pitchY};
    }

    private static double[] closest(List<double[]> poly, double[] p) {
        if (poly.isEmpty()) return null;
        double[] best = null;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i + 1 < poly.size(); i++) {
            double[] a = poly.get(i), b = poly.get(i + 1);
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

    private static double[] mid(double[] a, double[] b) {
        return new double[]{(a[0] + b[0]) / 2, (a[1] + b[1]) / 2};
    }

    private static double[] add(double[] p, double[] dir, double s) {
        return new double[]{p[0] + dir[0] * s, p[1] + dir[1] * s};
    }

    // ------------------------------------------------------------------ polygon helpers

    /** Shrinks a convex polygon (x,y pairs) by moving every edge inward by d. */
    public static double[] inset(double[] poly, double d) {
        int n = poly.length / 2;
        if (n < 3) return poly.clone();
        // orientation: positive area = counter-clockwise
        double area = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            area += poly[2 * i] * poly[2 * j + 1] - poly[2 * j] * poly[2 * i + 1];
        }
        double sgn = area >= 0 ? 1 : -1;
        double[][] lines = new double[n][]; // point + direction of each offset edge
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            double ex = poly[2 * j] - poly[2 * i], ey = poly[2 * j + 1] - poly[2 * i + 1];
            double l = Math.max(1e-9, Math.hypot(ex, ey));
            double nx = -ey / l * sgn, ny = ex / l * sgn; // inward normal
            lines[i] = new double[]{poly[2 * i] + nx * d, poly[2 * i + 1] + ny * d, ex, ey};
        }
        double[] out = new double[poly.length];
        for (int i = 0; i < n; i++) {
            double[] a = lines[(i + n - 1) % n], b = lines[i];
            double den = a[2] * b[3] - a[3] * b[2];
            if (Math.abs(den) < 1e-9) {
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
