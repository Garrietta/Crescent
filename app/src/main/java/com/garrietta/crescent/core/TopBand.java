package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The top edge of the keyboard: a toolbar band that rides on the top row of keys.
 *
 * The background ends just above the keys. Its top edge is a smoothed copy of the top row's own
 * top edge, lifted by the toolbar's height, so the keyboard's outline is the shape of its keys:
 * on the split keyboard each pad's top follows its own top row and rounds down at the inner end
 * into the pad's inner edge (the valley between the pads stays open); on the folded keyboard the
 * top follows the curve of the row. The toolbar buttons sit in the band at the height of the
 * keys under them, so everything in the toolbar is on the keyboard, never over the app.
 *
 * Pure geometry in view pixels (y down), shared by the view and the JVM tests.
 */
public final class TopBand {
    /** Samples of the smoothed key top at x0 + i * step. */
    public final float x0, step;
    public final float[] keyTop;
    /** Gap between the keys and the toolbar row, the row's height, and the margin above it. */
    public final float lift, height, margin;
    /** The band spans [xa, xb]; a rounded end bends down by {@link #corner}. */
    public final float xa, xb, corner;
    public final boolean roundStart, roundEnd;
    /**
     * Where a rounded end comes down onto a pad's edge instead: {x, y, tx, ty, shoulder} — the
     * point on the pad's edge, the edge's direction there (pointing down) and the width of the
     * shoulder. Null for a plain rounded end.
     */
    public final float[] landing;

    private TopBand(float x0, float step, float[] keyTop, float lift, float height, float margin,
                    float xa, float xb, float corner, boolean roundStart, boolean roundEnd) {
        this(x0, step, keyTop, lift, height, margin, xa, xb, corner, roundStart, roundEnd, null);
    }

    private TopBand(float x0, float step, float[] keyTop, float lift, float height, float margin,
                    float xa, float xb, float corner, boolean roundStart, boolean roundEnd, float[] landing) {
        this.landing = landing;
        this.x0 = x0;
        this.step = step;
        this.keyTop = keyTop;
        this.lift = lift;
        this.height = height;
        this.margin = margin;
        this.xa = xa;
        this.xb = xb;
        this.corner = corner;
        this.roundStart = roundStart;
        this.roundEnd = roundEnd;
    }

    /**
     * The band over a row of keys.
     *
     * @param keys   outlines of the keys whose tops the band follows (x, y pairs, view px)
     * @param xa     start of the band (off-screen on an outer side)
     * @param xb     end of the band
     * @param step   sampling step, px
     * @param reach  gaps narrower than about 2 * reach (between keys) are bridged, px
     * @param sigma  smoothing, px (about half a key width keeps the row's shape but not its steps)
     * @param corner radius of a rounded end, px
     */
    public static TopBand of(List<float[]> keys, float xa, float xb, float step, float reach, float sigma,
                             float lift, float height, float margin, float corner,
                             boolean roundStart, boolean roundEnd) {
        int n = Math.max(2, (int) Math.ceil((xb - xa) / step) + 1);
        float[] raw = contour(keys, xa, step, n);
        float[] top = smooth(raw, step, reach, sigma);
        float c = Math.max(0f, Math.min(corner, Math.min(height, (xb - xa) / 2.5f)));
        return new TopBand(xa, step, top, lift, height, margin, xa, xb, c, roundStart, roundEnd);
    }

    /** Highest point (smallest y) of the outlines at each x0 + i * step; NaN where there is none. */
    public static float[] contour(List<float[]> polys, float x0, float step, int n) {
        float[] c = new float[n];
        java.util.Arrays.fill(c, Float.NaN);
        for (float[] p : polys) {
            int m = p.length / 2;
            for (int i = 0; i < m; i++) {
                float ax = p[2 * i], ay = p[2 * i + 1];
                float bx = p[2 * ((i + 1) % m)], by = p[2 * ((i + 1) % m) + 1];
                float lo = Math.min(ax, bx), hi = Math.max(ax, bx);
                int j0 = Math.max(0, (int) Math.ceil((lo - x0) / step));
                int j1 = Math.min(n - 1, (int) Math.floor((hi - x0) / step));
                for (int j = j0; j <= j1; j++) {
                    float x = x0 + j * step;
                    float y = hi - lo < 1e-3f ? Math.min(ay, by) : ay + (by - ay) * ((x - ax) / (bx - ax));
                    if (Float.isNaN(c[j]) || y < c[j]) c[j] = y;
                }
            }
        }
        return c;
    }

    /**
     * Smooth top line through raw contour samples: gaps between keys bridged, steps between keys
     * smoothed away, ends continued flat, then moved up just enough that it never dips below the
     * top of a key.
     */
    public static float[] smooth(float[] raw, float step, float reach, float sigma) {
        int n = raw.length;
        int r = Math.max(0, Math.round(reach / step));
        float[] f = new float[n];
        int first = -1, last = -1;
        for (int i = 0; i < n; i++) {
            float m = Float.NaN;
            for (int j = Math.max(0, i - r); j <= Math.min(n - 1, i + r); j++) {
                if (!Float.isNaN(raw[j]) && (Float.isNaN(m) || raw[j] < m)) m = raw[j];
            }
            f[i] = m;
            if (!Float.isNaN(raw[i])) {
                if (first < 0) first = i;
                last = i;
            }
        }
        if (first < 0) return new float[n];
        // the ends continue from the first and last keys themselves (a window reaching only the
        // lower corner of a tilted end key would drag the line down)
        for (int i = 0; i < first; i++) f[i] = f[first];
        for (int i = last + 1; i < n; i++) f[i] = f[last];
        // interior holes (a wide gap between keys): straight across
        for (int i = first; i <= last; i++) {
            if (!Float.isNaN(f[i])) continue;
            int a = i - 1, b = i;
            while (b <= last && Float.isNaN(f[b])) b++;
            for (int k = i; k < b; k++) f[k] = f[a] + (f[b] - f[a]) * (k - a) / (float) (b - a);
            i = b;
        }
        float[] s = new float[n];
        if (sigma <= 0) {
            System.arraycopy(f, 0, s, 0, n);
        } else {
            int k = Math.max(1, Math.round(3 * sigma / step));
            float[] w = new float[k + 1];
            for (int d = 0; d <= k; d++) {
                float u = d * step / sigma;
                w[d] = (float) Math.exp(-0.5 * u * u);
            }
            for (int i = 0; i < n; i++) {
                float acc = 0, ws = 0;
                for (int d = -k; d <= k; d++) {
                    int j = Math.min(n - 1, Math.max(0, i + d));
                    acc += w[Math.abs(d)] * f[j];
                    ws += w[Math.abs(d)];
                }
                s[i] = acc / ws;
            }
        }
        float dip = 0;
        for (int i = 0; i < n; i++) if (!Float.isNaN(raw[i])) dip = Math.max(dip, s[i] - raw[i]);
        if (dip > 0) for (int i = 0; i < n; i++) s[i] -= dip;
        return s;
    }

    /**
     * The same band, with its rounded end (the inner end of a split half) brought down onto the
     * pad's edge at height y: one smooth curve from the top edge into the pad's inner side, with
     * no step where they meet. Returns this band unchanged if the pad has no edge at that height.
     *
     * @param pad   the pad's outline (x, y pairs)
     * @param y     where the shoulder meets the pad's edge
     * @param width how far in from that point the shoulder starts bending down
     */
    public TopBand landOn(float[] pad, float y, float width) {
        if (roundStart == roundEnd) return this;
        boolean end = roundEnd; // left half: the inner end is xb, the pad's right-hand edge
        float px = edgeX(pad, y, end);
        if (Float.isNaN(px)) return this;
        float d = Math.max(1f, step);
        float a = edgeX(pad, y - d, end), b = edgeX(pad, y + d, end);
        float slope = Float.isNaN(a) || Float.isNaN(b) ? 0f : (b - a) / (2 * d); // dx per dy, going down
        float len = (float) Math.hypot(slope, 1);
        float[] land = {px, y, slope / len, 1 / len, Math.max(step, width)};
        float nxa = end ? xa : px, nxb = end ? px : xb;
        return new TopBand(x0, step, keyTop, lift, height, margin, nxa, nxb, corner, roundStart, roundEnd, land);
    }

    /** Outermost point of the polygon's edge at height y: largest x if right, else smallest; NaN if none. */
    public static float edgeX(float[] poly, float y, boolean right) {
        float best = Float.NaN;
        int n = poly.length / 2;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            float xi = poly[2 * i], yi = poly[2 * i + 1], xj = poly[2 * j], yj = poly[2 * j + 1];
            if ((yi > y) == (yj > y)) continue;
            float x = xi + (xj - xi) * (y - yi) / (yj - yi);
            if (Float.isNaN(best) || (right ? x > best : x < best)) best = x;
        }
        return best;
    }

    /**
     * A closed outline drawn as quadratic curves through the midpoints of its points (the way
     * KeyGeometry draws a pad), sampled into a polygon with sub points per curve.
     */
    public static float[] smoothClosed(float[] pts, int sub) {
        int n = pts.length / 2;
        if (n < 3) return pts.clone();
        float[] out = new float[n * sub * 2];
        float sx = (pts[2 * (n - 1)] + pts[0]) / 2, sy = (pts[2 * (n - 1) + 1] + pts[1]) / 2;
        int o = 0;
        for (int i = 0; i < n; i++) {
            float cx = pts[2 * i], cy = pts[2 * i + 1];
            float mx = (cx + pts[2 * ((i + 1) % n)]) / 2, my = (cy + pts[2 * ((i + 1) % n) + 1]) / 2;
            for (int k = 0; k < sub; k++) {
                float t = k / (float) sub, u = 1 - t;
                out[o++] = u * u * sx + 2 * u * t * cx + t * t * mx;
                out[o++] = u * u * sy + 2 * u * t * cy + t * t * my;
            }
            sx = mx;
            sy = my;
        }
        return out;
    }

    /** Smoothed top of the keys at x (ends continue flat). */
    public float keyTopAt(float x) {
        float t = (x - x0) / step;
        if (t <= 0) return keyTop[0];
        int n = keyTop.length;
        if (t >= n - 1) return keyTop[n - 1];
        int i = (int) Math.floor(t);
        return keyTop[i] + (keyTop[i + 1] - keyTop[i]) * (t - i);
    }

    /** Top of the toolbar row at x. */
    public float rowTop(float x) {
        return keyTopAt(x) - lift - height;
    }

    /** Middle of the toolbar row at x: where buttons and suggestions sit. */
    public float centerY(float x) {
        return keyTopAt(x) - lift - height / 2;
    }

    /** The keyboard's top edge at x (ignoring the rounded ends). */
    public float edgeY(float x) {
        return rowTop(x) - margin;
    }

    /** The top edge from xa to xb, rounded ends (or the shoulder onto a pad) included (x, y pairs). */
    public float[] topLine() {
        List<float[]> pts = new ArrayList<>();
        float c = corner;
        boolean landStart = landing != null && roundStart, landEnd = landing != null && roundEnd;
        float sx = landStart ? landing[0] + landing[4] : roundStart ? xa + c : xa;
        float ex = landEnd ? landing[0] - landing[4] : roundEnd ? xb - c : xb;
        int steps = 10;
        if (landStart) {
            shoulder(pts, sx, false);
        } else if (roundStart) {
            float y0 = edgeY(sx);
            for (int i = 0; i < steps; i++) {
                double a = Math.PI / 2 * i / steps; // from straight down to straight up the side
                pts.add(new float[]{(float) (sx - c * Math.cos(a)), (float) (y0 + c - c * Math.sin(a))});
            }
        }
        int m = Math.max(1, (int) Math.ceil((ex - sx) / step));
        for (int i = 0; i <= m; i++) {
            float x = sx + (ex - sx) * i / m;
            pts.add(new float[]{x, edgeY(x)});
        }
        if (landEnd) {
            shoulder(pts, ex, true);
        } else if (roundEnd) {
            float y0 = edgeY(ex);
            for (int i = 1; i <= steps; i++) {
                double a = Math.PI / 2 * i / steps;
                pts.add(new float[]{(float) (ex + c * Math.sin(a)), (float) (y0 + c - c * Math.cos(a))});
            }
        }
        return flatten(pts);
    }

    /**
     * The shoulder: a cubic curve leaving the top edge at x along its direction and arriving at
     * the landing point along the pad's edge. Appended in left-to-right order.
     */
    private void shoulder(List<float[]> pts, float x, boolean atEnd) {
        float sy = edgeY(x);
        float slope = (edgeY(x + step) - edgeY(x - step)) / (2 * step);
        float sl = (float) Math.hypot(1, slope);
        float lx = landing[0], ly = landing[1], tx = landing[2], ty = landing[3];
        float k1 = 0.55f * landing[4], k2 = 0.55f * Math.max(step, ly - sy);
        float[] p0, p1, p2, p3;
        if (atEnd) { // top edge -> down onto the pad's right-hand edge
            p0 = new float[]{x, sy};
            p1 = new float[]{x + k1 / sl, sy + k1 * slope / sl};
            p2 = new float[]{lx - k2 * tx, ly - k2 * ty};
            p3 = new float[]{lx, ly};
        } else { // up from the pad's left-hand edge -> onto the top edge
            p0 = new float[]{lx, ly};
            p1 = new float[]{lx - k2 * tx, ly - k2 * ty};
            p2 = new float[]{x - k1 / sl, sy - k1 * slope / sl};
            p3 = new float[]{x, sy};
        }
        int steps = 16;
        for (int i = atEnd ? 1 : 0; i <= (atEnd ? steps : steps - 1); i++) {
            float t = i / (float) steps, u = 1 - t;
            pts.add(new float[]{
                    u * u * u * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t * t * t * p3[0],
                    u * u * u * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t * t * t * p3[1]});
        }
    }

    /**
     * Outline of the band's background: the top edge, then down to depth below the keys' top
     * and back along it (the keys are drawn over this part).
     */
    public float[] outline(float depth) {
        float[] top = topLine();
        List<float[]> pts = new ArrayList<>();
        for (int i = 0; i + 1 < top.length; i += 2) pts.add(new float[]{top[i], top[i + 1]});
        // with a shoulder, the bottom edge starts where the shoulder starts: the pad covers the rest
        float lx = landing != null && roundStart ? landing[0] + landing[4] : top[0];
        float rx = landing != null && roundEnd ? landing[0] - landing[4] : top[top.length - 2];
        int m = Math.max(1, (int) Math.ceil((rx - lx) / step));
        for (int i = m; i >= 0; i--) {
            float x = lx + (rx - lx) * i / m;
            pts.add(new float[]{x, keyTopAt(x) + depth});
        }
        return flatten(pts);
    }

    /**
     * Everything below the top edge, out to left / right and down to bottom: a pad is clipped to
     * this so nothing of it shows above the band. Past a rounded end the limit stays at the
     * height where the rounding ends.
     */
    public float[] below(float left, float right, float bottom) {
        float[] top = topLine();
        List<float[]> pts = new ArrayList<>();
        if (left < top[0]) pts.add(new float[]{left, top[1]});
        for (int i = 0; i + 1 < top.length; i += 2) pts.add(new float[]{top[i], top[i + 1]});
        if (right > top[top.length - 2]) pts.add(new float[]{right, top[top.length - 1]});
        pts.add(new float[]{Math.max(right, top[top.length - 2]), bottom});
        pts.add(new float[]{Math.min(left, top[0]), bottom});
        return flatten(pts);
    }

    /** Point-in-polygon (x, y pairs). */
    public static boolean inside(float[] poly, float x, float y) {
        boolean in = false;
        int n = poly.length / 2;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            float xi = poly[2 * i], yi = poly[2 * i + 1], xj = poly[2 * j], yj = poly[2 * j + 1];
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) in = !in;
        }
        return in;
    }

    private static float[] flatten(List<float[]> pts) {
        float[] out = new float[pts.size() * 2];
        for (int i = 0; i < pts.size(); i++) {
            out[2 * i] = pts.get(i)[0];
            out[2 * i + 1] = pts.get(i)[1];
        }
        return out;
    }
}
