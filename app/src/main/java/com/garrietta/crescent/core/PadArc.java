package com.garrietta.crescent.core;

/**
 * The pad's valley-side edge as one smooth tangent arc (Build 17, Garrett's Dec 9 verdict video).
 *
 * The split pads used to be annular sectors around the thumb pivot: their valley-side edge
 * was the inner-key envelope (the Dec 8 hug), which stops at the top row and tapers to a
 * narrow hub tip at the bottom — so the screen's top corners (around the mic / clipboard
 * buttons) and the bottom-outer corners had no background at all. Garrett's fix: the edge
 * is a single smooth arc starting at the point where the keyboard touches the screen edge
 * (the top corner of the keyboard's top edge), running down tangent past the corner button
 * (mic on the right, clipboard on the left) and the inner key corners (T / G / space on
 * the left, Y / H / space on the right), then back down to the bottom edge, expanded by a
 * few pixels for padding. Everything under the umbrella of that curve has a background.
 *
 * A single circle cannot do this: the anchors are not concyclic — a least-squares circle
 * through them misses the corner button by ~15mm and stops ~6mm above the bottom edge
 * (measured on the real solved layout, all three profile variants). The arc is therefore
 * a centripetal Catmull-Rom spline through the anchors, offset outward by the padding
 * along each anchor's normal: it passes exactly through every anchor, starts exactly at
 * the screen-touch point, and ends exactly at the bottom edge below the space key.
 *
 * Pure geometry (no Android types), shared by the view and the JVM tests. All inputs are
 * in the caller's own units with y DOWN (view px on device; the mm tests convert with
 * yDown = viewTopMm - yMm), as long as every input to one call uses the same unit.
 */
public final class PadArc {
    private PadArc() {
    }

    /**
     * The wedge polygon (x, y pairs) for one half of the split keyboard: the region
     * between the tangent arc and the screen's outer / top / bottom edges, so the pad
     * has a background all the way into the corners. The caller unions it with the
     * pad path; where the arc runs inside the existing pad edge the union changes
     * nothing, where it runs outside (the top corner, the bottom-outer corner) the
     * pad grows to the arc.
     *
     * @param right    true for the right half (touch point at the top-right corner).
     * @param viewW    view width; viewH view height (y-down units).
     * @param padBelow how far below the view bottom the wedge extends.
     * @param ax       anchor x's: ax[0] / ay[0] is the touch point (screen corner),
     *                 then the corner button's valley-side top corner, then one
     *                 inner-key valley-side top corner per row, then the bottom
     *                 point below the space key (y == viewH).
     * @param ay       anchor y's, same order.
     * @param offset   padding between the arc and the anchors (same units).
     * @return the closed wedge polygon, or null when the anchors are degenerate.
     */
    public static double[] wedge(boolean right, double viewW, double viewH, double padBelow,
                                 double[] ax, double[] ay, double offset) {
        int n = ax.length;
        if (n < 3 || ay.length != n) return null;
        for (int i = 0; i < n; i++) {
            if (!Double.isFinite(ax[i]) || !Double.isFinite(ay[i])) return null;
        }
        // Offset every anchor outward (valley-ward) along its normal, so the arc
        // clears the keys and the button by the padding instead of touching them.
        double sign = right ? -1.0 : 1.0; // valley-ward x direction
        double[] ox = new double[n];
        double[] oy = new double[n];
        for (int i = 0; i < n; i++) {
            double tx, ty;
            if (i == 0) {
                tx = ax[1] - ax[0];
                ty = ay[1] - ay[0];
            } else if (i == n - 1) {
                tx = ax[n - 1] - ax[n - 2];
                ty = ay[n - 1] - ay[n - 2];
            } else {
                tx = ax[i + 1] - ax[i - 1];
                ty = ay[i + 1] - ay[i - 1];
            }
            double len = Math.hypot(tx, ty);
            if (len < 1e-9) return null;
            tx /= len;
            ty /= len;
            // Two normals; take the one pointing valley-ward (+x on the left half).
            double nx = -ty, ny = tx;
            if (nx * sign < 0) {
                nx = -nx;
                ny = -ny;
            }
            ox[i] = ax[i] + nx * offset;
            oy[i] = ay[i] + ny * offset;
        }
        // Centripetal Catmull-Rom through the offset anchors, 8 samples per segment.
        int per = 8;
        int segs = n - 1;
        double[] curve = new double[(segs * per + 1) * 2];
        int o = 0;
        for (int s = 0; s < segs; s++) {
            double[] p0 = pt(ox, oy, s - 1);
            double[] p1 = pt(ox, oy, s);
            double[] p2 = pt(ox, oy, s + 1);
            double[] p3 = pt(ox, oy, s + 2);
            for (int k = 0; k < per; k++) {
                double[] q = catmullRom(p0, p1, p2, p3, k / (double) per);
                curve[o++] = q[0];
                curve[o++] = q[1];
            }
        }
        curve[o++] = ox[n - 1];
        curve[o++] = oy[n - 1];
        // Close the wedge along the screen edges: from the arc's bottom point down
        // past the view bottom, across to the outer edge, and back up to the touch
        // point's height (the polygon closes to the touch point itself).
        double edgeX = right ? viewW : 0.0;
        double yBottom = viewH + padBelow;
        double[] poly = new double[curve.length + 8];
        poly[0] = ax[0];
        poly[1] = ay[0];
        System.arraycopy(curve, 0, poly, 2, curve.length);
        int p = 2 + curve.length;
        poly[p] = curve[curve.length - 2];
        poly[p + 1] = yBottom;
        poly[p + 2] = edgeX;
        poly[p + 3] = yBottom;
        poly[p + 4] = edgeX;
        poly[p + 5] = ay[0];
        // (poly closes back to ax[0], ay[0].)
        return poly;
    }

    /** Point i of the anchor list, clamping the ends (endpoint duplication). */
    private static double[] pt(double[] xs, double[] ys, int i) {
        int n = xs.length;
        int j = Math.max(0, Math.min(n - 1, i));
        return new double[]{xs[j], ys[j]};
    }

    /**
     * Centripetal Catmull-Rom point at parameter t in [0, 1] on the segment
     * p1 -> p2 (Barry-Goldman form). Centripetal parameterisation cannot loop
     * or cusp on these anchors, however unevenly spaced they are.
     */
    public static double[] catmullRom(double[] p0, double[] p1, double[] p2, double[] p3, double t) {
        double t0 = 0.0;
        double t1 = t0 + Math.pow(dist(p0, p1), 0.5);
        double t2 = t1 + Math.pow(dist(p1, p2), 0.5);
        double t3 = t2 + Math.pow(dist(p2, p3), 0.5);
        if (t1 - t0 < 1e-9 || t2 - t1 < 1e-9 || t3 - t2 < 1e-9) {
            return new double[]{p1[0] + (p2[0] - p1[0]) * t, p1[1] + (p2[1] - p1[1]) * t};
        }
        double u = t1 + (t2 - t1) * t;
        double[] a1 = lerp(p0, p1, (u - t0) / (t1 - t0));
        double[] a2 = lerp(p1, p2, (u - t1) / (t2 - t1));
        double[] a3 = lerp(p2, p3, (u - t2) / (t3 - t2));
        double[] b1 = lerp(a1, a2, (u - t0) / (t2 - t0));
        double[] b2 = lerp(a2, a3, (u - t1) / (t3 - t1));
        return lerp(b1, b2, (u - t1) / (t2 - t1));
    }

    private static double dist(double[] a, double[] b) {
        return Math.hypot(a[0] - b[0], a[1] - b[1]);
    }

    private static double[] lerp(double[] a, double[] b, double t) {
        return new double[]{a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t};
    }
}
