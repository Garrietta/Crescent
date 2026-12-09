package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The dictation bar on the split keyboard: one curved bar from the left half's toolbar, across
 * the valley, to the right half's toolbar, like the folded keyboard's bar riding its curved top.
 *
 * Its middle line is each half's toolbar row (the band's centre, which follows that half's top
 * row of keys), joined across the valley by a cubic that leaves the left half and enters the
 * right half along their own slope, so the whole line is one smooth smile with no kink. While
 * the bar shows, a strap of keyboard background runs under it and joins the two halves into one
 * shape; where the strap meets a half's edge the concave corner is rounded off (a fillet), so the
 * opening left in the valley under the bar is an arch with soft corners and the top edge flows
 * from one half into the strap into the other.
 *
 * Pure geometry in view pixels (y down), shared by the view and the JVM tests.
 */
public final class DictBridge {
    /** Samples of the middle line at x0 + i * step. */
    public final float x0, step;
    public final float[] mid;

    private DictBridge(float x0, float step, float[] mid) {
        this.x0 = x0;
        this.step = step;
        this.mid = mid;
    }

    /**
     * The middle line of the bar.
     *
     * @param left       the left half's band
     * @param leftEnd    x where the left half's top row ends (its inner key's valley side)
     * @param right      the right half's band
     * @param rightStart x where the right half's top row starts (its inner key's valley side)
     * @param from       first x to sample (off-screen on the left)
     * @param to         last x to sample (off-screen on the right)
     * @param step       sampling step, px
     */
    public static DictBridge line(TopBand left, float leftEnd, TopBand right, float rightStart,
                                  float from, float to, float step) {
        int n = Math.max(2, (int) Math.ceil((to - from) / step) + 1);
        float[] m = new float[n];
        double gap = rightStart - leftEnd;
        double yl = left.centerY(leftEnd), yr = right.centerY(rightStart);
        double d = Math.max(step, 0.1 * Math.max(gap, 0));
        double sl = clampSlope((yl - left.centerY((float) (leftEnd - d))) / d);
        double sr = clampSlope((right.centerY((float) (rightStart + d)) - yr) / d);
        for (int i = 0; i < n; i++) {
            float x = from + i * step;
            double y;
            if (gap < step) {
                // halves touching or overlapping: whichever band is higher, so nothing dips
                y = Math.min(left.centerY(x), right.centerY(x));
            } else if (x <= leftEnd) {
                y = left.centerY(x);
            } else if (x >= rightStart) {
                y = right.centerY(x);
            } else {
                double t = (x - leftEnd) / gap, t2 = t * t, t3 = t2 * t;
                y = (2 * t3 - 3 * t2 + 1) * yl + (t3 - 2 * t2 + t) * gap * sl
                        + (-2 * t3 + 3 * t2) * yr + (t3 - t2) * gap * sr;
            }
            m[i] = (float) y;
        }
        return new DictBridge(from, step, m);
    }

    private static double clampSlope(double s) {
        return Double.isFinite(s) ? Math.max(-0.6, Math.min(0.6, s)) : 0.0;
    }

    /** The middle line at x (continued flat past the ends). */
    public float midAt(float x) {
        float t = (x - x0) / step;
        if (t <= 0) return mid[0];
        int n = mid.length;
        if (t >= n - 1) return mid[n - 1];
        int i = (int) Math.floor(t);
        return mid[i] + (mid[i + 1] - mid[i]) * (t - i);
    }

    /** The middle line from a to b as x, y pairs (for the bar's outline and its words). */
    public float[] path(float a, float b) {
        int n = Math.max(2, (int) Math.ceil(Math.abs(b - a) / step) + 1);
        float[] out = new float[2 * n];
        for (int i = 0; i < n; i++) {
            float x = a + (b - a) * i / (n - 1);
            out[2 * i] = x;
            out[2 * i + 1] = midAt(x);
        }
        return out;
    }

    /** The strap under the bar: above the middle line by `above`, below it by `below`. */
    public float[] strap(float above, float below) {
        int n = mid.length;
        float[] out = new float[4 * n];
        for (int i = 0; i < n; i++) {
            out[2 * i] = x0 + i * step;
            out[2 * i + 1] = mid[i] - above;
            int j = 2 * n - 1 - i;
            out[2 * j] = x0 + i * step;
            out[2 * j + 1] = mid[i] + below;
        }
        return out;
    }

    // ------------------------------------------------------------------ fillets

    /**
     * Patches that round off the concave corners where the outlines of two overlapping shapes
     * cross (the union of a and b has a corner pointing into the empty space at every crossing).
     * Each patch is the sliver between the corner and a circular arc of the given radius tangent
     * to both outlines; adding the patches to the union rounds every such corner. Crossings with
     * x outside [minX, maxX] (off the screen) are skipped. A corner too tight for the radius is
     * tried with half and a quarter of it; one that is already almost straight is left alone.
     */
    public static List<float[]> fillets(float[] a, float[] b, float radius, float minX, float maxX) {
        List<float[]> out = new ArrayList<>();
        if (a == null || b == null || a.length < 6 || b.length < 6 || !(radius > 0)) return out;
        int na = a.length / 2, nb = b.length / 2;
        for (int i = 0; i < na; i++) {
            double ax = a[2 * i], ay = a[2 * i + 1];
            double bx = a[2 * ((i + 1) % na)], by = a[2 * ((i + 1) % na) + 1];
            double minAx = Math.min(ax, bx), maxAx = Math.max(ax, bx);
            double minAy = Math.min(ay, by), maxAy = Math.max(ay, by);
            for (int j = 0; j < nb; j++) {
                double cx = b[2 * j], cy = b[2 * j + 1];
                double dx = b[2 * ((j + 1) % nb)], dy = b[2 * ((j + 1) % nb) + 1];
                if (Math.max(cx, dx) < minAx || Math.min(cx, dx) > maxAx
                        || Math.max(cy, dy) < minAy || Math.min(cy, dy) > maxAy) continue;
                double[] hit = cross(ax, ay, bx, by, cx, cy, dx, dy);
                if (hit == null) continue;
                if (hit[0] < minX || hit[0] > maxX) continue;
                float[] patch = null;
                for (double r = radius; r >= radius / 4 - 1e-9 && patch == null; r /= 2) {
                    patch = fillet(a, i, hit[2], b, j, hit[3], hit[0], hit[1], r);
                }
                if (patch != null) out.add(patch);
            }
        }
        return out;
    }

    /** Intersection of segments p1p2 and p3p4: {x, y, t on p1p2, u on p3p4}, or null. */
    private static double[] cross(double x1, double y1, double x2, double y2,
                                  double x3, double y3, double x4, double y4) {
        double rx = x2 - x1, ry = y2 - y1, sx = x4 - x3, sy = y4 - y3;
        double den = rx * sy - ry * sx;
        if (Math.abs(den) < 1e-12) return null;
        double qx = x3 - x1, qy = y3 - y1;
        double t = (qx * sy - qy * sx) / den;
        double u = (qx * ry - qy * rx) / den;
        if (t < 0 || t >= 1 || u < 0 || u >= 1) return null;
        return new double[]{x1 + t * rx, y1 + t * ry, t, u};
    }

    /**
     * One fillet at the crossing (x, y) of a's edge i (at t) and b's edge j (at u), or null if it
     * doesn't fit or isn't needed.
     */
    private static float[] fillet(float[] a, int i, double t, float[] b, int j, double u,
                                  double x, double y, double r) {
        double len = 10 * r;
        // each outline runs on from the corner along the side that is outside the other shape
        double[] armA = arm(a, i, t, x, y, b, len);
        double[] armB = arm(b, j, u, x, y, a, len);
        if (armA == null || armB == null) return null;
        double[] ta = dir(armA, Math.min(r, len / 4)), tb = dir(armB, Math.min(r, len / 4));
        double cos = ta[0] * tb[0] + ta[1] * tb[1];
        double phi = Math.acos(Math.max(-1, Math.min(1, cos)));
        if (phi > Math.toRadians(176) || phi < Math.toRadians(4)) return null;
        double bxv = ta[0] + tb[0], byv = ta[1] + tb[1], bl = Math.hypot(bxv, byv);
        double k = r / Math.sin(phi / 2);
        double cx = x + bxv / bl * k, cy = y + byv / bl * k;
        double[] pa = null, pb = null;
        for (int it = 0; it < 12; it++) {
            pa = closest(armA, cx, cy);
            pb = closest(armB, cx, cy);
            double nax = cx - pa[0], nay = cy - pa[1], nal = Math.hypot(nax, nay);
            double nbx = cx - pb[0], nby = cy - pb[1], nbl = Math.hypot(nbx, nby);
            if (nal < 1e-9 || nbl < 1e-9) return null;
            nax /= nal; nay /= nal; nbx /= nbl; nby /= nbl;
            double ca = nax * pa[0] + nay * pa[1] + r, cb = nbx * pb[0] + nby * pb[1] + r;
            double det = nax * nby - nay * nbx;
            if (Math.abs(det) < 1e-9) return null;
            double ncx = (ca * nby - cb * nay) / det, ncy = (nax * cb - nbx * ca) / det;
            double moved = Math.hypot(ncx - cx, ncy - cy);
            cx = ncx;
            cy = ncy;
            if (moved < 1e-4) break;
        }
        pa = closest(armA, cx, cy);
        pb = closest(armB, cx, cy);
        // the tangent points must land on the arms, clear of their far ends
        double total = armLength(armA), totalB = armLength(armB);
        if (pa[2] <= 1e-6 || pb[2] <= 1e-6 || pa[2] > total - r || pb[2] > totalB - r) return null;
        if (Math.abs(Math.hypot(cx - pa[0], cy - pa[1]) - r) > 0.05 * r + 0.5) return null;
        if (Math.abs(Math.hypot(cx - pb[0], cy - pb[1]) - r) > 0.05 * r + 0.5) return null;
        // patch: corner -> along a to its tangent point -> arc -> along b back to the corner
        List<double[]> pts = new ArrayList<>();
        pts.add(new double[]{x, y});
        appendUntil(pts, armA, pa[2]);
        pts.add(new double[]{pa[0], pa[1]});
        double a0 = Math.atan2(pa[1] - cy, pa[0] - cx), a1 = Math.atan2(pb[1] - cy, pb[0] - cx);
        double sweep = a1 - a0;
        while (sweep > Math.PI) sweep -= 2 * Math.PI;
        while (sweep < -Math.PI) sweep += 2 * Math.PI;
        // the short way round faces the corner
        double midA = a0 + sweep / 2;
        double mx = cx + r * Math.cos(midA), my = cy + r * Math.sin(midA);
        double ox = cx - r * Math.cos(midA), oy = cy - r * Math.sin(midA);
        if (Math.hypot(mx - x, my - y) > Math.hypot(ox - x, oy - y)) sweep -= Math.signum(sweep) * 2 * Math.PI;
        int steps = Math.max(4, (int) Math.ceil(Math.abs(sweep) / Math.toRadians(8)));
        for (int s = 1; s < steps; s++) {
            double an = a0 + sweep * s / steps;
            pts.add(new double[]{cx + r * Math.cos(an), cy + r * Math.sin(an)});
        }
        pts.add(new double[]{pb[0], pb[1]});
        List<double[]> back = new ArrayList<>();
        appendUntil(back, armB, pb[2]);
        for (int s = back.size() - 1; s >= 0; s--) pts.add(back.get(s));
        float[] out = new float[pts.size() * 2];
        for (int s = 0; s < pts.size(); s++) {
            out[2 * s] = (float) pts.get(s)[0];
            out[2 * s + 1] = (float) pts.get(s)[1];
        }
        return out;
    }

    /**
     * The outline p from the crossing (x, y) on its edge e (at t), running len px in whichever
     * direction leaves the other shape: x, y pairs starting at the crossing; null if neither does.
     */
    private static double[] arm(float[] p, int e, double t, double x, double y, float[] other, double len) {
        int n = p.length / 2;
        for (int dirn = 1; dirn >= -1; dirn -= 2) {
            List<double[]> pts = new ArrayList<>();
            pts.add(new double[]{x, y});
            double acc = 0, px = x, py = y;
            int v = dirn > 0 ? (e + 1) % n : e;
            for (int guard = 0; guard < n && acc < len; guard++) {
                double vx = p[2 * v], vy = p[2 * v + 1];
                double sl = Math.hypot(vx - px, vy - py);
                if (sl < 1e-9) { v = (v + dirn + n) % n; continue; }
                if (acc + sl >= len) {
                    double f = (len - acc) / sl;
                    pts.add(new double[]{px + (vx - px) * f, py + (vy - py) * f});
                    acc = len;
                    break;
                }
                pts.add(new double[]{vx, vy});
                acc += sl;
                px = vx;
                py = vy;
                v = (v + dirn + n) % n;
            }
            if (pts.size() < 2) continue;
            // the side that leaves the other shape: test a little way along
            double[] probe = along(pts, Math.min(1.5, acc / 2));
            if (!insidePoly(other, probe[0], probe[1])) {
                double[] flat = new double[pts.size() * 2];
                for (int s = 0; s < pts.size(); s++) {
                    flat[2 * s] = pts.get(s)[0];
                    flat[2 * s + 1] = pts.get(s)[1];
                }
                return flat;
            }
        }
        return null;
    }

    private static double[] along(List<double[]> pts, double d) {
        double acc = 0;
        for (int s = 1; s < pts.size(); s++) {
            double[] p = pts.get(s - 1), q = pts.get(s);
            double sl = Math.hypot(q[0] - p[0], q[1] - p[1]);
            if (acc + sl >= d && sl > 0) {
                double f = (d - acc) / sl;
                return new double[]{p[0] + (q[0] - p[0]) * f, p[1] + (q[1] - p[1]) * f};
            }
            acc += sl;
        }
        return pts.get(pts.size() - 1);
    }

    /** Unit direction from the start of the arm to the point d along it. */
    private static double[] dir(double[] arm, double d) {
        List<double[]> pts = new ArrayList<>();
        for (int s = 0; s < arm.length; s += 2) pts.add(new double[]{arm[s], arm[s + 1]});
        double[] q = along(pts, d);
        double dx = q[0] - arm[0], dy = q[1] - arm[1], l = Math.hypot(dx, dy);
        return l < 1e-12 ? new double[]{1, 0} : new double[]{dx / l, dy / l};
    }

    /** Closest point on the arm polyline to (x, y): {x, y, distance along the arm}. */
    private static double[] closest(double[] arm, double x, double y) {
        double best = Double.MAX_VALUE, bx = arm[0], by = arm[1], bs = 0, acc = 0;
        for (int s = 2; s < arm.length; s += 2) {
            double px = arm[s - 2], py = arm[s - 1], qx = arm[s], qy = arm[s + 1];
            double vx = qx - px, vy = qy - py, l2 = vx * vx + vy * vy;
            double f = l2 < 1e-12 ? 0 : Math.max(0, Math.min(1, ((x - px) * vx + (y - py) * vy) / l2));
            double cx = px + f * vx, cy = py + f * vy;
            double dd = (cx - x) * (cx - x) + (cy - y) * (cy - y);
            double sl = Math.sqrt(l2);
            if (dd < best) {
                best = dd;
                bx = cx;
                by = cy;
                bs = acc + f * sl;
            }
            acc += sl;
        }
        return new double[]{bx, by, bs};
    }

    private static double armLength(double[] arm) {
        double acc = 0;
        for (int s = 2; s < arm.length; s += 2) acc += Math.hypot(arm[s] - arm[s - 2], arm[s + 1] - arm[s - 1]);
        return acc;
    }

    /** Arm vertices strictly before distance d along it (the start point excluded). */
    private static void appendUntil(List<double[]> out, double[] arm, double d) {
        double acc = 0;
        for (int s = 2; s < arm.length; s += 2) {
            acc += Math.hypot(arm[s] - arm[s - 2], arm[s + 1] - arm[s - 1]);
            if (acc >= d) break;
            out.add(new double[]{arm[s], arm[s + 1]});
        }
    }

    /** Point-in-polygon (x, y pairs), even-odd. */
    public static boolean insidePoly(float[] poly, double x, double y) {
        boolean in = false;
        int n = poly.length / 2;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            double xi = poly[2 * i], yi = poly[2 * i + 1], xj = poly[2 * j], yj = poly[2 * j + 1];
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) in = !in;
        }
        return in;
    }
}
