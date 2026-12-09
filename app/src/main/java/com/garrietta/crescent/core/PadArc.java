package com.garrietta.crescent.core;

/**
 * The pad's valley-side edge: one smooth curve per half (Build 18, after Garrett's verdict on
 * Build 17, Dec 9 08:39: "nice clean radiuses or curvatures", not a shape that follows the keys).
 *
 * Build 17 passed a Catmull-Rom spline through one anchor per row, so the edge bent at every key
 * and read as rigid and jagged. Now the edge is a single curve that only has to clear the keys,
 * never pass through them: it starts at the top corner where the keyboard meets the screen edge,
 * runs out level along the top, turns down in one clean bend outside the keys, is widest a little
 * below the middle, curves back a little under the space key and meets the bottom of the screen
 * in the strip where the navigation bar is (the wedge carries on below the view by padBelow).
 *
 * The curve is part of one superellipse centred on the screen edge,
 *
 *     |u / a|^3 + |(v - vc) / b|^3 = 1,    b = vc - vT,
 *
 * u measured from the touch point toward the valley, v down the screen, vT the touch point's
 * height. Exponent 3 is the best fit to the two lines Garrett drew over his Build 17 screenshot:
 * a long, nearly level top, one rounded bend, a full side, and a gentle return. (2, an ellipse,
 * bulges too far before it comes back; 4 gives straight sides and an abrupt return.)
 *
 * Everything is taken from the anchors, so the curve moves with the keys:
 * - its top is the touch point: it starts exactly at the screen corner, level;
 * - its proportions are fixed by {@link #RETURN}: it meets the bottom at 0.8 of its widest
 *   reach, which puts the widest point about 56% of the way down — both as in his drawing;
 * - its width a is the smallest that keeps every key corner inside with at least the offset of
 *   clearance, plus the space key's bottom corner (one row pitch below its top corner). So the
 *   clearance is exactly the offset at the key that decides the width, and more at the others.
 *   Where it lands at the bottom follows from that: under the space key on the real layouts.
 *
 * Pure geometry (no Android types), shared by the view and the JVM tests. All inputs are in the
 * caller's own units with y DOWN (view px on device; the mm tests convert with
 * yDown = viewTopMm - yMm), as long as every input to one call uses the same unit.
 */
public final class PadArc {
    private PadArc() {
    }

    /** Superellipse exponent: 2 is an ellipse; 3 is the best fit to Garrett's drawn lines. */
    public static final double EXPONENT = 3.0;
    /** Points on the returned curve (evenly spaced along it). */
    public static final int SAMPLES = 120;
    /** Points used while fitting (about a pixel apart on device). */
    private static final int DENSE = 1600;
    /**
     * Where the curve meets the bottom, as a fraction of its widest reach ("curve back just a
     * little bit underneath the space bar"). This also sets how far down the widest point is:
     * about 56% of the way. His two lines came back to 0.70 and 0.88; this is their mean.
     */
    public static final double RETURN = 0.80;

    /**
     * The wedge polygon (x, y pairs) for one half of the split keyboard: the region between the
     * curve and the screen's outer / bottom edges — everything under the umbrella of the curve,
     * into the corners and down past the navigation bar.
     *
     * For the half's edge to be this curve and nothing else, the half's background must not reach
     * past it: clip the pad (and the toolbar band) to the wedge rather than only unioning them
     * with it. A union keeps every part of the old pad that lies outside the curve — its top
     * corner above the inner key and its edge hugging the inner keys — and the edge looks jagged
     * again.
     *
     * Layout: the curve's points from the touch point (ax[0], ay[0]) to its bottom end at
     * y == viewH, then (end x, viewH + padBelow), (edge x, viewH + padBelow), (edge x, ay[0]).
     *
     * @param right    true for the right half (touch point at the top-right corner).
     * @param viewW    view width; viewH view height (y-down units).
     * @param padBelow how far below the view bottom the wedge extends.
     * @param ax       anchor x's: ax[0] / ay[0] is the touch point (screen corner), then the
     *                 corner button's valley-side top corner, then one inner-key valley-side top
     *                 corner per row, then the bottom point below the space key (y == viewH).
     * @param ay       anchor y's, same order.
     * @param offset   clearance between the curve and the anchors (same units).
     * @return the closed wedge polygon, or null when the anchors are degenerate.
     */
    public static double[] wedge(boolean right, double viewW, double viewH, double padBelow,
                                 double[] ax, double[] ay, double offset) {
        double[] c = curve(right, viewW, viewH, ax, ay, offset);
        if (c == null) return null;
        double edgeX = right ? viewW : 0.0;
        double yBottom = viewH + Math.max(0.0, padBelow);
        int m = c.length;
        double[] poly = new double[m + 6];
        System.arraycopy(c, 0, poly, 0, m);
        poly[m] = c[m - 2];
        poly[m + 1] = yBottom;
        poly[m + 2] = edgeX;
        poly[m + 3] = yBottom;
        poly[m + 4] = edgeX;
        poly[m + 5] = ay[0];
        // (closes back to the touch point, the first point)
        return poly;
    }

    /**
     * The curve alone: SAMPLES points (x, y pairs), evenly spaced along it, from the touch point
     * to its end on the bottom of the view (y == viewH). Null when the anchors are degenerate.
     * Same parameters as {@link #wedge}.
     */
    public static double[] curve(boolean right, double viewW, double viewH,
                                 double[] ax, double[] ay, double offset) {
        int n = ax.length;
        if (n < 3 || ay.length != n) return null;
        if (!Double.isFinite(viewW) || !Double.isFinite(viewH) || !Double.isFinite(offset)) return null;
        for (int i = 0; i < n; i++) {
            if (!Double.isFinite(ax[i]) || !Double.isFinite(ay[i])) return null;
        }
        double edgeX = right ? viewW : 0.0;
        double s = right ? -1.0 : 1.0; // valley-ward x direction
        double clear = Math.max(0.0, offset);
        // u: distance in from the screen edge toward the valley; v: down the screen
        double u0 = s * (ax[0] - edgeX);
        double vT = ay[0];
        double vE = viewH;
        if (vE - vT < 1e-6) return null;
        // the points the curve must clear: the corner button, the inner key corners below the
        // top edge, and the bottom of the last row's key (the space key: one row pitch below its
        // top corner, which is how far the rows above are apart), whose corner isn't an anchor
        int k = 0;
        double[] ku = new double[n + 1];
        double[] kv = new double[n + 1];
        double[] kc = new double[n + 1];
        int lastRow = -1, prevRow = -1;
        for (int i = 1; i < n - 1; i++) {
            double v = ay[i];
            if (v <= vT || v >= vE) continue; // at or above the top edge, or below the screen: nothing to clear
            ku[k] = s * (ax[i] - edgeX);
            kv[k] = v;
            // A corner button's top corner sits right under the top edge, where the curve is still
            // nearly level: it only has to stay above that corner (it may dip at most the clearance
            // below it). Its visible icon is inset well inside the corner, so it stays clear; asking
            // for room sideways that close to the top would make the whole curve far too wide.
            // (marked negative)
            kc[k] = v - vT < 2 * clear ? -clear : clear;
            if (i >= 2) {
                prevRow = lastRow;
                lastRow = k;
            }
            k++;
        }
        if (lastRow >= 0 && prevRow >= 0) {
            double pitch = kv[lastRow] - kv[prevRow];
            double v = Math.min(kv[lastRow] + Math.max(0.0, pitch), vE - 1e-6);
            if (pitch > 0 && v > kv[lastRow]) {
                ku[k] = Math.max(ku[lastRow], s * (ax[n - 1] - edgeX));
                kv[k] = v;
                kc[k] = clear;
                k++;
            }
        }
        // The shape is fixed (RETURN sets where the widest point is and how far the curve comes
        // back at the bottom); its width is the smallest that clears every point above.
        double vc = centre(vT, vE, RETURN);
        double uBottom = s * (ax[n - 1] - edgeX);
        double lo = 0.0;
        double hi = Math.max((uBottom + clear - u0) / RETURN, 1e-3);
        for (int t = 0; t < 40 && !fitsWidth(u0, vT, vE, vc, hi, ku, kv, kc, k); t++) hi *= 1.5;
        if (k > 0) {
            for (int t = 0; t < 32; t++) {
                double mid = (lo + hi) / 2;
                if (fitsWidth(u0, vT, vE, vc, mid, ku, kv, kc, k)) hi = mid; else lo = mid;
            }
        }
        double a = hi;
        double[] dense = sample(u0, vT, vE, vc, a, DENSE);
        double[] even = resample(dense, SAMPLES);
        double[] out = new double[even.length];
        for (int i = 0; i < even.length; i += 2) {
            out[i] = edgeX + s * even[i];
            out[i + 1] = even[i + 1];
        }
        // exact ends
        out[0] = ax[0];
        out[1] = ay[0];
        out[out.length - 1] = vE;
        return out;
    }

    /**
     * Height of the widest point for a curve that meets the bottom at fraction r of its width:
     * there |(vE - vc) / b| = (1 - r^p)^(1/p), with b = vc - vT.
     */
    private static double centre(double vT, double vE, double r) {
        double t = Math.pow(1 - Math.pow(r, EXPONENT), 1 / EXPONENT);
        return (vE + t * vT) / (1 + t);
    }

    /** How far out the curve is at height v, as a fraction of its width (0 at the top, 1 at the widest). */
    private static double spread(double vT, double vc, double v) {
        double b = vc - vT;
        double t = Math.abs(v - vc) / b;
        if (t >= 1) return 0;
        return Math.pow(1 - Math.pow(t, EXPONENT), 1 / EXPONENT);
    }

    /** Every anchor inside the curve (centre height vc, width a) by at least its clearance. */
    private static boolean fitsWidth(double u0, double vT, double vE, double vc, double a,
                                     double[] ku, double[] kv, double[] kc, int k) {
        if (k == 0) return true;
        // inside: nearer the screen edge than the curve at the anchor's own height (a corner
        // button's corner, marked by a negative clearance, at the clearance below it)
        for (int i = 0; i < k; i++) {
            double v = kc[i] < 0 ? kv[i] - kc[i] : kv[i];
            if (ku[i] > u0 + a * spread(vT, vc, v)) return false;
        }
        // clear all round: at least the clearance from every segment of the curve
        double[] pts = resample(sample(u0, vT, vE, vc, a, 800), 320);
        for (int i = 0; i < k; i++) {
            if (kc[i] < 0) continue;
            double need = kc[i] * kc[i];
            for (int j = 0; j + 3 < pts.length; j += 2) {
                if (segDist2(ku[i], kv[i], pts[j], pts[j + 1], pts[j + 2], pts[j + 3]) < need) return false;
            }
        }
        return true;
    }

    /** Squared distance from (px, py) to the segment (x0, y0)-(x1, y1). */
    private static double segDist2(double px, double py, double x0, double y0, double x1, double y1) {
        double dx = x1 - x0, dy = y1 - y0;
        double l2 = dx * dx + dy * dy;
        double t = l2 < 1e-18 ? 0 : Math.max(0, Math.min(1, ((px - x0) * dx + (py - y0) * dy) / l2));
        double ex = x0 + t * dx - px, ey = y0 + t * dy - py;
        return ex * ex + ey * ey;
    }

    /**
     * The curve from the top (u0, vT) to height vEnd, as m points in u/v. Sampled by angle
     * around the superellipse, then (in {@link #resample}) evened out along its length.
     */
    private static double[] sample(double u0, double vT, double vEnd, double vc, double a, int m) {
        double b = vc - vT;
        double p = EXPONENT;
        // end angle where v reaches vEnd (past the widest point when vEnd > vc)
        double t = Math.max(-1.0, Math.min(1.0, (vEnd - vc) / b));
        double end = Math.signum(t) * Math.asin(Math.pow(Math.abs(t), p / 2));
        double start = -Math.PI / 2;
        double[] out = new double[m * 2];
        for (int i = 0; i < m; i++) {
            double ph = start + (end - start) * i / (m - 1);
            double c = Math.cos(ph), sn = Math.sin(ph);
            out[2 * i] = u0 + a * Math.pow(Math.abs(c), 2 / p);
            out[2 * i + 1] = vc + b * Math.signum(sn) * Math.pow(Math.abs(sn), 2 / p);
        }
        return out;
    }

    /** m points evenly spaced along a polyline (x, y pairs), both ends kept. */
    static double[] resample(double[] pts, int m) {
        int n = pts.length / 2;
        double[] len = new double[n];
        for (int i = 1; i < n; i++) {
            len[i] = len[i - 1] + Math.hypot(pts[2 * i] - pts[2 * i - 2], pts[2 * i + 1] - pts[2 * i - 1]);
        }
        double total = len[n - 1];
        double[] out = new double[m * 2];
        int j = 1;
        for (int i = 0; i < m; i++) {
            double want = total * i / (m - 1);
            while (j < n - 1 && len[j] < want) j++;
            double seg = len[j] - len[j - 1];
            double f = seg < 1e-12 ? 0 : (want - len[j - 1]) / seg;
            f = Math.max(0, Math.min(1, f));
            out[2 * i] = pts[2 * j - 2] + (pts[2 * j] - pts[2 * j - 2]) * f;
            out[2 * i + 1] = pts[2 * j - 1] + (pts[2 * j + 1] - pts[2 * j - 1]) * f;
        }
        return out;
    }
}
