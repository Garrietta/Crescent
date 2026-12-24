package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Key shapes fitted to where the thumbs actually land (Garrett, Dec 9: "the shapes should fit
 * my typing patterns, not so much some rigid geometrical definition like 4 sides ... still make
 * it look good").
 *
 * Every spot on a half goes to the key a tap there was most likely meant for. Each key's
 * likelihood is a blend of its own rectangle (a flat-topped bump that fills the rectangle and
 * falls off fast past its edges) and a Gaussian fitted to the typing test's taps for that key,
 * weighted by how many taps there are (a few taps barely move it; many taps take over), and
 * each key's share is weighted by how often it is used. With no taps, every key keeps exactly
 * its own rectangle. With taps, a key takes over the part of a neighbour where its taps land
 * (Garrett's right-thumb spaces landing on the period: the space key grows over that part
 * and the period gives it up), so a key can end up with any number of sides and curved edges.
 *
 * The visible keycap is the key's share where its rectangle or its tap cloud is (it never
 * spreads into empty space just because nothing else claims it), pulled in by the usual gap
 * from every edge, with its corners rounded by the usual radius (an opening: erode by gap +
 * radius, grow back by radius), so fitted keys keep the even gaps and soft corners of the
 * rest. The middle of every key (its core) always stays its own, so no key is ever squeezed
 * to nothing and its label always has room.
 *
 * A half where no key's share really changed keeps its rectangles. On a half where anything
 * changed, every key gets an outline from the same smoothing (so the half looks like one family
 * of shapes) and a hit cell (its share near it), so a tap in a gap goes to the key it was most
 * likely meant for, consistent with the drawn shapes.
 *
 * Pure geometry on a raster (0.2 mm) in display millimetres, y up; outlines come from marching
 * squares on exact distance fields, so they are smooth, not stair-stepped.
 */
public final class KeyFit {
    private KeyFit() {}

    /** Raster resolution, mm. */
    public static final double RES = 0.2;
    /** Pseudo-taps of the key's own rectangle: how much evidence it takes to reshape a key. */
    public static final double KAPPA = 5.0;
    /** Fewest taps for a key's tap cloud to count at all. */
    public static final int MIN_TAPS = 3;
    /** The middle of each key (fraction of its half-size) always stays its own. */
    public static final double CORE = 0.42;
    /** A key may grow over its tap cloud out to this many standard deviations. */
    public static final double CLOUD = 1.8;
    /** A shape that differs from the rectangle by less than this (fraction of its area) is left alone. */
    public static final double CHANGE = 0.02;
    /** The most a key may be drawn wider and taller than its place, however far its taps spread. */
    public static final double WIDEST = 1.5, TALLEST = 1.3;
    /** Usage weighting: share ∝ frequency^this (mild, so no key bullies its neighbours). */
    public static final double PRIOR_POWER = 0.5;
    /**
     * How far the shapes are smoothed, mm: each spot goes to the key that owns most of the
     * spots around it (Gaussian-weighted), so notches and lumps smaller than about this
     * disappear while the overall shape stays. Neighbours share the same smoothed borders,
     * so smoothing never makes keys overlap.
     */
    public static final double SMOOTH = 1.3;
    /**
     * Final polish of each outline, mm: the line's curvature at every point is averaged with
     * its nearest neighbours along the line over about this length, and the outline rebuilt
     * from it, so small ripples go and the shape's own curves stay.
     */
    public static final double CURVE_SMOOTH = 1.2;

    public static final class Result {
        /** Fitted keycap outline (mm, y up) for each reshaped key. */
        public final Map<String, double[]> shapes = new HashMap<>();
        /** Where a touch goes to each key (mm, y up), for every key on a reshaped half. */
        public final Map<String, double[]> cells = new HashMap<>();
        /** Label point for each reshaped key (mm). */
        public final Map<String, double[]> anchors = new HashMap<>();
        /** Area change of each reshaped key's keycap, as a fraction of its rectangle (+ grew, − shrank). */
        public final Map<String, Double> change = new HashMap<>();
    }

    /**
     * The taps without the few that landed nowhere near the others: slips, and what builds before
     * 46 taught a key from a word typed on another layout. Four taps can't say what the others do.
     */
    static double[] withoutStrays(double[] uv, double w, double h) {
        int m = uv == null ? 0 : uv.length / 2;
        if (m < 5) return uv;
        double[] mid = new double[2], far = new double[2];
        double[] v = new double[m];
        for (int a = 0; a < 2; a++) {
            for (int i = 0; i < m; i++) v[i] = uv[2 * i + a];
            java.util.Arrays.sort(v);
            mid[a] = v[m / 2];
            for (int i = 0; i < m; i++) v[i] = Math.abs(uv[2 * i + a] - mid[a]);
            java.util.Arrays.sort(v);
            // two thumbs share a space bar, each on its own end of it
            far[a] = Math.max(3 * 1.4826 * v[m / 2], a == 1 ? 0.6 * h : (w > 1.5 * h ? 0.8 : 0.6) * w);
        }
        double[] out = new double[uv.length];
        int n = 0;
        for (int i = 0; i < m; i++) {
            if (Math.abs(uv[2 * i] - mid[0]) > far[0] || Math.abs(uv[2 * i + 1] - mid[1]) > far[1]) continue;
            out[2 * n] = uv[2 * i];
            out[2 * n + 1] = uv[2 * i + 1];
            n++;
        }
        return n == m ? uv : java.util.Arrays.copyOf(out, 2 * n);
    }

    /** One key's likelihood model, in its own frame (u along the row, v up). */
    static final class Model {
        final LayoutSolver.Placed k;
        final double c, s, hw, hh, n, mu, mv, ia, ib, ic, gNorm, bNorm, prior;
        final int taps;

        Model(LayoutSolver.Placed k, double[] uv, double freq) {
            this.k = k;
            c = Math.cos(k.rot);
            s = Math.sin(k.rot);
            hw = k.w / 2;
            hh = k.h / 2;
            int m = uv == null ? 0 : uv.length / 2;
            taps = m;
            double s0u = k.w / 4, s0v = k.h / 4;
            double au = s0u * s0u, av = s0v * s0v, auv = 0, mu0 = 0, mv0 = 0;
            if (m >= MIN_TAPS) {
                double su = 0, sv = 0;
                for (int i = 0; i < m; i++) { su += uv[2 * i]; sv += uv[2 * i + 1]; }
                double mu1 = su / m, mv1 = sv / m;
                double cuu = 0, cvv = 0, cuv = 0;
                for (int i = 0; i < m; i++) {
                    double du = uv[2 * i] - mu1, dv = uv[2 * i + 1] - mv1;
                    cuu += du * du; cvv += dv * dv; cuv += du * dv;
                }
                cuu /= m; cvv /= m; cuv /= m;
                double w = m / (m + KAPPA);
                mu0 = w * mu1;
                mv0 = w * mv1;
                au = (KAPPA * au + m * cuu) / (m + KAPPA);
                av = (KAPPA * av + m * cvv) / (m + KAPPA);
                auv = m * cuv / (m + KAPPA);
                // keep the cloud sane: no thinner than 0.5 mm, no wider than twice the key
                au = Geo.clamp(au, 0.25, k.w * k.w);
                av = Geo.clamp(av, 0.25, k.h * k.h);
                double lim = 0.9 * Math.sqrt(au * av);
                auv = Geo.clamp(auv, -lim, lim);
            }
            n = m >= MIN_TAPS ? m : 0;
            mu = mu0;
            mv = mv0;
            double det = au * av - auv * auv;
            ia = av / det;
            ib = -auv / det;
            ic = au / det;
            gNorm = 1.0 / (2 * Math.PI * Math.sqrt(det));
            bNorm = 1.0 / (k.w * k.h);
            prior = Math.pow(Math.max(1e-3, freq), PRIOR_POWER);
        }

        double u(double x, double y) { return (x - k.x) * c + (y - k.y) * s; }
        double v(double x, double y) { return -(x - k.x) * s + (y - k.y) * c; }

        /** Squared Mahalanobis distance of the tap cloud at (u, v). */
        double q(double u, double v) {
            double du = u - mu, dv = v - mv;
            return ia * du * du + 2 * ib * du * dv + ic * dv * dv;
        }

        double score(double x, double y) {
            double u = u(x, y), v = v(x, y);
            double a = Math.abs(u) / hw, b = Math.abs(v) / hh;
            double a2 = a * a, b2 = b * b, a4 = a2 * a2, b4 = b2 * b2;
            double a8 = a4 * a4, b8 = b4 * b4;
            // exponent 24: flat across the rectangle and gone just past it, so without taps the
            // shares meet exactly at the rectangles' edges whatever the usage weighting
            double box = Math.exp(-(a8 * a8 * a8) - (b8 * b8 * b8)) * bNorm;
            double p = KAPPA * box;
            if (n > 0) p += n * gNorm * Math.exp(-0.5 * q(u, v));
            return prior * p / (KAPPA + n);
        }

        /** The rectangle part alone (no taps), with the usage weighting. */
        double boxScore(double x, double y) {
            double u = u(x, y), v = v(x, y);
            double a = Math.abs(u) / hw, b = Math.abs(v) / hh;
            double a2 = a * a, b2 = b * b, a4 = a2 * a2, b4 = b2 * b2, a8 = a4 * a4, b8 = b4 * b4;
            return prior * Math.exp(-(a8 * a8 * a8) - (b8 * b8 * b8)) * bNorm;
        }

        boolean inRect(double x, double y) {
            return Math.abs(u(x, y)) <= hw && Math.abs(v(x, y)) <= hh;
        }

        boolean inCore(double x, double y) {
            return Math.abs(u(x, y)) <= CORE * hw && Math.abs(v(x, y)) <= CORE * hh;
        }

        boolean inCloud(double x, double y, double r) {
            return n > 0 && q(u(x, y), v(x, y)) <= r * r;
        }
    }

    /**
     * @param layout  placed keys
     * @param samples typing-test taps per slot, in the key's own frame: u along the row, v up, mm
     * @param freq    relative usage per slot (missing = 1)
     * @param split   halves are fitted separately (clusters 0 and 1)
     * @param gapMm   keycap gap from every edge, mm (the drawn caps' inset)
     * @param pitch   key pitch, mm (how far a hit cell may reach past its key)
     */
    public static Result fit(LayoutSolver.Placed[] layout, Map<String, double[]> samples,
                             Map<String, Double> freq, boolean split, double gapMm, double pitch) {
        Result res = new Result();
        if (layout == null || layout.length == 0 || samples == null || samples.isEmpty()) return res;
        Map<Integer, List<LayoutSolver.Placed>> halves = new HashMap<>();
        for (LayoutSolver.Placed k : layout) halves.computeIfAbsent(split ? k.cluster : 0, x -> new ArrayList<>()).add(k);
        for (List<LayoutSolver.Placed> half : halves.values()) {
            boolean any = false;
            for (LayoutSolver.Placed k : half) {
                double[] uv = samples.get(k.slot);
                if (uv != null && uv.length / 2 >= MIN_TAPS) any = true;
            }
            if (any) fitHalf(half, samples, freq, gapMm, pitch, res);
        }
        return res;
    }

    private static void fitHalf(List<LayoutSolver.Placed> half, Map<String, double[]> samples,
                                Map<String, Double> freq, double gap, double pitch, Result res) {
        int nk = half.size();
        Model[] ms = new Model[nk];
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        double margin = 0.6 * pitch + 2;
        for (int i = 0; i < nk; i++) {
            LayoutSolver.Placed k = half.get(i);
            ms[i] = new Model(k, withoutStrays(samples.get(k.slot), k.w, k.h), freq == null ? 1.0 : freq.getOrDefault(k.slot, 1.0));
            double r = Math.hypot(k.w, k.h) / 2 + margin;
            minX = Math.min(minX, k.x - r); maxX = Math.max(maxX, k.x + r);
            minY = Math.min(minY, k.y - r); maxY = Math.max(maxY, k.y + r);
        }
        int W = (int) Math.ceil((maxX - minX) / RES) + 1, H = (int) Math.ceil((maxY - minY) / RES) + 1;
        int[] label = new int[W * H];
        // reach of each key's score (its rectangle and tap cloud, plus margin), to skip far keys
        double[] reach = new double[nk];
        for (int i = 0; i < nk; i++) {
            Model m = ms[i];
            double r = Math.hypot(m.hw, m.hh) + margin;
            if (m.n > 0) r = Math.max(r, Math.hypot(m.mu, m.mv) + 3.5 * Math.sqrt(Math.max(1 / m.ia, 1 / m.ic)) + 1);
            reach[i] = r;
        }
        // two owners per spot: with the taps (fitted) and without them (baseline). A key is
        // reshaped only where the two differ, so quirks of the layout itself (rectangles that
        // touch or overlap a little) never count as a change.
        int[] base = new int[W * H];
        for (int py = 0; py < H; py++) {
            double y = minY + py * RES;
            for (int px = 0; px < W; px++) {
                double x = minX + px * RES;
                int best = -1, best0 = -1;
                double bs = 1e-12, bs0 = 1e-12;
                for (int i = 0; i < nk; i++) {
                    Model m = ms[i];
                    double dx = x - m.k.x, dy = y - m.k.y;
                    if (dx * dx + dy * dy > reach[i] * reach[i]) continue;
                    if (m.inCore(x, y)) { best = i; best0 = i; bs = bs0 = Double.MAX_VALUE; break; }
                    double sc = m.score(x, y), sc0 = m.boxScore(x, y);
                    if (sc > bs) { bs = sc; best = i; }
                    if (sc0 > bs0) { bs0 = sc0; best0 = i; }
                }
                label[py * W + px] = best;
                base[py * W + px] = best0;
            }
        }
        // who shows each spot: the winner where its rectangle or tap cloud is; elsewhere the key
        // whose rectangle it is (so nothing a key wins but wouldn't show turns into gap)
        int[] own = shownOwner(label, ms, reach, W, H, minX, minY, true);
        int[] own0 = shownOwner(base, ms, reach, W, H, minX, minY, false);
        boolean changedAny = false;
        List<Object[]> pending = new ArrayList<>();
        double slop = 0.45 * pitch;
        for (int i = 0; i < nk; i++) {
            Model m = ms[i];
            int cx = (int) Math.round((m.k.x - minX) / RES), cy = (int) Math.round((m.k.y - minY) / RES);
            if (cx < 0 || cy < 0 || cx >= W || cy >= H || own[cy * W + cx] != i) continue;
            // this key's window: everything its score can reach
            int rr = (int) Math.ceil(reach[i] / RES) + 2;
            int x0 = Math.max(0, cx - rr), y0 = Math.max(0, cy - rr);
            int x1 = Math.min(W - 1, cx + rr), y1 = Math.min(H - 1, cy + rr);
            int ww = x1 - x0 + 1, wh = y1 - y0 + 1;
            double ox = minX + x0 * RES, oy = minY + y0 * RES;
            boolean[] comp = component(label, W, x0, y0, ww, wh, cx - x0, cy - y0, i);
            boolean[] hit = new boolean[ww * wh];
            int rectArea = 0, capArea = 0, diff = 0;
            for (int py = 0; py < wh; py++) {
                double y = oy + py * RES;
                for (int px = 0; px < ww; px++) {
                    double x = ox + px * RES;
                    int p = py * ww + px;
                    int gp = (y0 + py) * W + (x0 + px);
                    double u = m.u(x, y), v = m.v(x, y);
                    double au = Math.abs(u), av = Math.abs(v);
                    if (au <= m.hw && av <= m.hh) rectArea++;
                    if ((own[gp] == i) != (own0[gp] == i)) diff++;
                    hit[p] = comp[p] && ((au <= m.hw + slop && av <= m.hh + slop) || m.inCloud(x, y, 2.5));
                }
            }
            double[] cell = contour(maskField(hit), ww, wh, 0.5, ox, oy);
            if (cell != null) res.cells.put(m.k.slot, cell);
            if (rectArea == 0) continue;
            if (diff >= CHANGE * rectArea) changedAny = true;
            // second pass below: a neighbour that gains what a reshaped key gives up must be
            // redrawn too, even when its own change is small
            pending.add(new Object[]{i, x0, y0, ww, wh, diff / (double) rectArea, rectArea});
        }
        if (changedAny) {
            // every key on a reshaped half gets its outline from the same smoothing, so the half
            // reads as one family of shapes rather than pebbles among plain rectangles
            boolean[] redraw = new boolean[nk];
            for (Object[] pd : pending) redraw[(Integer) pd[0]] = true;
            int[] shown = smoothOwners(own, W, H, redraw, nk, minX, minY, ms);
            for (Object[] pd : pending) {
                int i = (Integer) pd[0];
                if (!redraw[i]) continue;
                Model m = ms[i];
                int x0 = (Integer) pd[1], y0 = (Integer) pd[2], ww = (Integer) pd[3], wh = (Integer) pd[4];
                double ox = minX + x0 * RES, oy = minY + y0 * RES;
                int cx = (int) Math.round((m.k.x - minX) / RES), cy = (int) Math.round((m.k.y - minY) / RES);
                if (shown[cy * W + cx] != i) continue;
                boolean[] cap = component(shown, W, x0, y0, ww, wh, cx - x0, cy - y0, i);
                // how much it grew or shrank is measured before smoothing, so rounder corners
                // never read as a key giving up ground
                int capArea = 0;
                if (own[cy * W + cx] == i) {
                    for (boolean b : component(own, W, x0, y0, ww, wh, cx - x0, cy - y0, i)) if (b) capArea++;
                }
                double hwIn = Math.max(0.5, m.hw - gap), hhIn = Math.max(0.5, m.hh - gap);
                double radius = Math.min(8.0 * 25.4 / 160.0, 0.36 * Math.min(hwIn, hhIn));
                double[] shape = rounded(cap, ww, wh, gap, radius, ox, oy);
                if (shape == null) continue;
                res.shapes.put(m.k.slot, shape);
                int rectArea = (Integer) pd[6];
                res.change.put(m.k.slot, (capArea - rectArea) / (double) rectArea);
                res.anchors.put(m.k.slot, anchor(cap, ww, wh, gap, ox, oy));
            }
        }
        if (!changedAny) {
            // nothing on this half really changed shape: leave its hit cells alone too
            for (LayoutSolver.Placed k : half) res.cells.remove(k.slot);
        }
    }

    /**
     * Who shows each spot: the key that won it, where that key's rectangle (or, with taps, its
     * tap cloud) is; elsewhere the key whose rectangle covers it (-1 if none).
     */
    private static int[] shownOwner(int[] label, Model[] ms, double[] reach, int W, int H, double minX, double minY, boolean clouds) {
        int[] out = new int[W * H];
        for (int py = 0; py < H; py++) {
            double y = minY + py * RES;
            for (int px = 0; px < W; px++) {
                int p = py * W + px;
                double x = minX + px * RES;
                int li = label[p];
                if (li >= 0 && (ms[li].inRect(x, y) || (clouds && ms[li].inCloud(x, y, CLOUD)))) {
                    out[p] = li;
                    continue;
                }
                int owner = -1;
                double bestBox = 0;
                for (int i = 0; i < ms.length; i++) {
                    double dx = x - ms[i].k.x, dy = y - ms[i].k.y;
                    if (dx * dx + dy * dy > ms[i].hw * ms[i].hw + ms[i].hh * ms[i].hh) continue;
                    if (!ms[i].inRect(x, y)) continue;
                    double b = ms[i].boxScore(x, y);
                    if (owner < 0 || b > bestBox) { owner = i; bestBox = b; }
                }
                out[p] = owner;
            }
        }
        return out;
    }

    /** Within a window of the raster: the 4-connected region of `label == id` containing (sx, sy). */
    private static boolean[] component(int[] label, int W, int x0, int y0, int ww, int wh, int sx, int sy, int id) {
        boolean[] out = new boolean[ww * wh];
        int[] stack = new int[ww * wh];
        int sp = 0;
        stack[sp++] = sy * ww + sx;
        out[sy * ww + sx] = true;
        while (sp > 0) {
            int p = stack[--sp];
            int x = p % ww, y = p / ww;
            for (int d = 0; d < 4; d++) {
                int nx = x + (d == 0 ? -1 : d == 1 ? 1 : 0), ny = y + (d == 2 ? -1 : d == 3 ? 1 : 0);
                if (nx < 0 || ny < 0 || nx >= ww || ny >= wh) continue;
                int q = ny * ww + nx;
                if (!out[q] && label[(y0 + ny) * W + (x0 + nx)] == id) {
                    out[q] = true;
                    stack[sp++] = q;
                }
            }
        }
        return out;
    }

    /**
     * Where the label goes, and how much room it has: {x, y, r}. Among the spots with nearly
     * the most room (at least 85% of the largest circle that fits in the keycap), the one
     * nearest the keycap's middle, so the label looks centred and never sits in a narrow part.
     * r is that spot's distance to the keycap's edge, mm.
     */
    private static double[] anchor(boolean[] cap, int W, int H, double gap, double minX, double minY) {
        double[] inside = edt(cap, W, H, true);
        double best = 0, sx = 0, sy = 0;
        int n = 0;
        for (int p = 0; p < W * H; p++) {
            if (!cap[p]) continue;
            best = Math.max(best, inside[p]);
            sx += p % W;
            sy += p / W;
            n++;
        }
        if (n == 0) return new double[]{minX, minY, 0};
        double gx = sx / n, gy = sy / n;
        int pick = -1;
        double pickD = Double.MAX_VALUE;
        for (int p = 0; p < W * H; p++) {
            if (!cap[p] || inside[p] < 0.85 * best) continue;
            double dx = p % W - gx, dy = p / W - gy, d = dx * dx + dy * dy;
            if (d < pickD) { pickD = d; pick = p; }
        }
        double room = Math.max(0.3, inside[pick] * RES - RES / 2 - gap);
        return new double[]{minX + (pick % W) * RES, minY + (pick / W) * RES, room};
    }

    /**
     * The shown owners, smoothed: each spot goes to whichever of the redrawn keys (or "anything
     * else") owns most of the spots around it, Gaussian-weighted over {@link #SMOOTH} mm. Keys
     * that keep their rectangles keep every spot they had and gain none, so they never overlap
     * a smoothed neighbour; every key keeps its core.
     */
    static int[] smoothOwners(int[] own, int W, int H, boolean[] redraw, int nk, double minX, double minY, Model[] ms) {
        double sig = SMOOTH / RES;
        int rad = (int) Math.ceil(2.5 * sig);
        float[] ker = new float[2 * rad + 1];
        double ks = 0;
        for (int i = -rad; i <= rad; i++) ks += Math.exp(-0.5 * i * i / (sig * sig));
        for (int i = -rad; i <= rad; i++) ker[i + rad] = (float) (Math.exp(-0.5 * i * i / (sig * sig)) / ks);
        // each redrawn key's indicator, blurred, within its bounding box grown by the kernel
        float[][] blur = new float[nk][];
        int[][] box = new int[nk][];
        for (int c = 0; c < nk; c++) {
            if (!redraw[c]) continue;
            int bx0 = W, by0 = H, bx1 = -1, by1 = -1;
            for (int p = 0; p < W * H; p++) {
                if (own[p] != c) continue;
                int x = p % W, y = p / W;
                if (x < bx0) bx0 = x;
                if (x > bx1) bx1 = x;
                if (y < by0) by0 = y;
                if (y > by1) by1 = y;
            }
            if (bx1 < 0) continue;
            bx0 = Math.max(0, bx0 - rad); by0 = Math.max(0, by0 - rad);
            bx1 = Math.min(W - 1, bx1 + rad); by1 = Math.min(H - 1, by1 + rad);
            int bw = bx1 - bx0 + 1, bh = by1 - by0 + 1;
            float[] a = new float[bw * bh], t = new float[bw * bh];
            for (int y = 0; y < bh; y++) {
                for (int x = 0; x < bw; x++) a[y * bw + x] = own[(by0 + y) * W + bx0 + x] == c ? 1f : 0f;
            }
            for (int y = 0; y < bh; y++) {
                for (int x = 0; x < bw; x++) {
                    float v = 0;
                    for (int k = -rad; k <= rad; k++) {
                        int xx = x + k;
                        if (xx >= 0 && xx < bw) v += ker[k + rad] * a[y * bw + xx];
                    }
                    t[y * bw + x] = v;
                }
            }
            for (int y = 0; y < bh; y++) {
                for (int x = 0; x < bw; x++) {
                    float v = 0;
                    for (int k = -rad; k <= rad; k++) {
                        int yy = y + k;
                        if (yy >= 0 && yy < bh) v += ker[k + rad] * t[yy * bw + x];
                    }
                    a[y * bw + x] = v;
                }
            }
            blur[c] = a;
            box[c] = new int[]{bx0, by0, bw, bh};
        }
        int[] out = own.clone();
        for (int p = 0; p < W * H; p++) {
            int x = p % W, y = p / W;
            int best = -2;
            float sum = 0, bestV = -1;
            for (int c = 0; c < nk; c++) {
                int[] b = box[c];
                if (b == null || x < b[0] || y < b[1] || x >= b[0] + b[2] || y >= b[1] + b[3]) continue;
                float v = blur[c][(y - b[1]) * b[2] + (x - b[0])];
                sum += v;
                if (v > bestV) { bestV = v; best = c; }
            }
            if (best == -2) continue; // no redrawn key anywhere near: unchanged
            int orig = own[p];
            if (orig >= 0 && !redraw[orig]) continue; // a fixed rectangle keeps what it had
            if (orig >= 0 && ms[orig].inCore(minX + x * RES, minY + y * RES)) continue;
            out[p] = (1 - sum) > bestV ? -1 : best;
        }
        return out;
    }

    /** Keycap outline: the region pulled in by `gap`, convex corners rounded by `radius`. */
    private static double[] rounded(boolean[] region, int W, int H, double gap, double radius, double minX, double minY) {
        // distance (mm) from each inside cell centre to the region's edge (half a cell past the last cell)
        double[] in = edt(region, W, H, true);
        boolean[] core = new boolean[W * H];
        boolean any = false;
        for (int p = 0; p < W * H; p++) {
            if (region[p] && in[p] * RES - RES / 2 >= gap + radius) {
                core[p] = true;
                any = true;
            }
        }
        if (!any) return null;
        double[] out = edt(core, W, H, false);
        double[] f = new double[W * H];
        for (int p = 0; p < W * H; p++) f[p] = core[p] ? -1 : out[p] * RES;
        double[] line = contour(f, W, H, radius + RES / 2, minX, minY);
        return line == null ? null : smoothCurvature(line, 0.1, CURVE_SMOOTH);
    }

    /**
     * Smooths a closed outline by its curvature: the outline is resampled every {@code step} mm,
     * each point's turn is replaced by the Gaussian-weighted average of its neighbours' turns
     * (over {@code sigma} mm along the line), and the outline is rebuilt from those turns, closed
     * up, and matched back onto the original (same centre, area and orientation). Ripples
     * shorter than about sigma vanish; the shape's corners and lobes stay where they were.
     */
    static double[] smoothCurvature(double[] poly, double step, double sigma) {
        double[] r = resample(poly, step);
        int n = r.length / 2;
        if (n < 12) return poly;
        double h = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            h += Math.hypot(r[2 * j] - r[2 * i], r[2 * j + 1] - r[2 * i + 1]);
        }
        h /= n;
        double[] head = new double[n];
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            head[i] = Math.atan2(r[2 * j + 1] - r[2 * i + 1], r[2 * j] - r[2 * i]);
        }
        double[] turn = new double[n];
        for (int i = 0; i < n; i++) {
            double d = head[i] - head[(i + n - 1) % n];
            while (d > Math.PI) d -= 2 * Math.PI;
            while (d < -Math.PI) d += 2 * Math.PI;
            turn[i] = d;
        }
        double sg = Math.max(1, sigma / h);
        int rad = (int) Math.ceil(3 * sg);
        if (2 * rad + 1 > n) rad = (n - 1) / 2;
        double[] ker = new double[2 * rad + 1];
        double ks = 0;
        for (int k = -rad; k <= rad; k++) ks += ker[k + rad] = Math.exp(-0.5 * k * k / (sg * sg));
        double[] st = new double[n];
        for (int i = 0; i < n; i++) {
            double v = 0;
            for (int k = -rad; k <= rad; k++) v += ker[k + rad] * turn[((i + k) % n + n) % n];
            st[i] = v / ks;
        }
        // rebuild from the smoothed turns, starting where the original starts
        double[] out = new double[2 * n];
        double ang = head[(n - 1)];
        out[0] = r[0];
        out[1] = r[1];
        for (int i = 1; i < n; i++) {
            ang += st[i - 1];
            out[2 * i] = out[2 * i - 2] + h * Math.cos(ang);
            out[2 * i + 1] = out[2 * i - 1] + h * Math.sin(ang);
        }
        ang += st[n - 1];
        double ex = out[2 * n - 2] + h * Math.cos(ang) - out[0], ey = out[2 * n - 1] + h * Math.sin(ang) - out[1];
        for (int i = 0; i < n; i++) {
            out[2 * i] -= ex * i / n;
            out[2 * i + 1] -= ey * i / n;
        }
        // match it back onto the original: centre, rotation, then area
        double ax = 0, ay = 0, bx = 0, by = 0;
        for (int i = 0; i < n; i++) { ax += r[2 * i]; ay += r[2 * i + 1]; bx += out[2 * i]; by += out[2 * i + 1]; }
        ax /= n; ay /= n; bx /= n; by /= n;
        double sxx = 0, sxy = 0;
        for (int i = 0; i < n; i++) {
            double px = out[2 * i] - bx, py = out[2 * i + 1] - by, qx = r[2 * i] - ax, qy = r[2 * i + 1] - ay;
            sxx += px * qx + py * qy;
            sxy += px * qy - py * qx;
        }
        double rot = Math.atan2(sxy, sxx), c = Math.cos(rot), sn = Math.sin(rot);
        for (int i = 0; i < n; i++) {
            double px = out[2 * i] - bx, py = out[2 * i + 1] - by;
            out[2 * i] = px * c - py * sn;
            out[2 * i + 1] = px * sn + py * c;
        }
        double k = Math.sqrt(area(r) / Math.max(1e-9, area(out)));
        if (!Double.isFinite(k) || k < 0.8 || k > 1.25) return poly; // something went wrong: keep the original
        for (int i = 0; i < n; i++) {
            out[2 * i] = ax + out[2 * i] * k;
            out[2 * i + 1] = ay + out[2 * i + 1] * k;
        }
        List<double[]> pts = new ArrayList<>(n);
        for (int i = 0; i < n; i++) pts.add(new double[]{out[2 * i], out[2 * i + 1]});
        List<double[]> simple = simplify(pts, 0.01);
        double[] res = new double[simple.size() * 2];
        for (int i = 0; i < simple.size(); i++) {
            res[2 * i] = simple.get(i)[0];
            res[2 * i + 1] = simple.get(i)[1];
        }
        return res;
    }

    /** A closed outline resampled at even spacing along its length. */
    static double[] resample(double[] poly, double step) {
        int n = poly.length / 2;
        double len = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            len += Math.hypot(poly[2 * j] - poly[2 * i], poly[2 * j + 1] - poly[2 * i + 1]);
        }
        int m = Math.max(3, (int) Math.round(len / step));
        double h = len / m;
        double[] out = new double[2 * m];
        int seg = 0;
        double segStart = 0;
        double segLen = Math.hypot(poly[2] - poly[0], poly[3] - poly[1]);
        for (int k = 0; k < m; k++) {
            double t = k * h;
            while (t > segStart + segLen && seg < n - 1) {
                segStart += segLen;
                seg++;
                int j = (seg + 1) % n;
                segLen = Math.hypot(poly[2 * j] - poly[2 * seg], poly[2 * j + 1] - poly[2 * seg + 1]);
            }
            int j = (seg + 1) % n;
            double f = segLen <= 1e-12 ? 0 : Geo.clamp((t - segStart) / segLen, 0, 1);
            out[2 * k] = poly[2 * seg] + (poly[2 * j] - poly[2 * seg]) * f;
            out[2 * k + 1] = poly[2 * seg + 1] + (poly[2 * j + 1] - poly[2 * seg + 1]) * f;
        }
        return out;
    }

    private static double[] maskField(boolean[] m) {
        double[] f = new double[m.length];
        for (int p = 0; p < m.length; p++) f[p] = m[p] ? 0 : 1;
        return f;
    }

    // ------------------------------------------------------------------ distance transform

    /**
     * Exact Euclidean distance transform (Felzenszwalb & Huttenlocher), in cells.
     * inside=true: for cells of the region, the distance to the nearest cell outside it
     * (cells outside get 0). inside=false: for every cell, the distance to the nearest cell
     * of the region (region cells get 0).
     */
    static double[] edt(boolean[] region, int W, int H, boolean inside) {
        final double INF = 1e20;
        double[] g = new double[W * H];
        for (int p = 0; p < W * H; p++) {
            boolean feature = inside ? !region[p] : region[p];
            g[p] = feature ? 0 : INF;
        }
        double[] f = new double[Math.max(W, H)];
        double[] d = new double[Math.max(W, H)];
        int[] v = new int[Math.max(W, H)];
        double[] z = new double[Math.max(W, H) + 1];
        for (int x = 0; x < W; x++) {
            for (int y = 0; y < H; y++) f[y] = g[y * W + x];
            dt1(f, H, d, v, z);
            for (int y = 0; y < H; y++) g[y * W + x] = d[y];
        }
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) f[x] = g[y * W + x];
            dt1(f, W, d, v, z);
            for (int x = 0; x < W; x++) g[y * W + x] = d[x];
        }
        for (int p = 0; p < W * H; p++) g[p] = g[p] >= INF / 2 ? 1e9 : Math.sqrt(g[p]);
        return g;
    }

    private static void dt1(double[] f, int n, double[] d, int[] v, double[] z) {
        int k = 0;
        v[0] = 0;
        z[0] = -Double.MAX_VALUE;
        z[1] = Double.MAX_VALUE;
        for (int q = 1; q < n; q++) {
            double s;
            while (true) {
                int r = v[k];
                s = ((f[q] + (double) q * q) - (f[r] + (double) r * r)) / (2.0 * q - 2.0 * r);
                if (s <= z[k] && k > 0) k--;
                else break;
            }
            if (s <= z[k]) {
                // k == 0 and the new parabola is below everywhere left of z[0]
                v[0] = q;
                z[0] = -Double.MAX_VALUE;
                z[1] = Double.MAX_VALUE;
                k = 0;
                continue;
            }
            k++;
            v[k] = q;
            z[k] = s;
            z[k + 1] = Double.MAX_VALUE;
        }
        k = 0;
        for (int q = 0; q < n; q++) {
            while (z[k + 1] < q) k++;
            double dq = q - v[k];
            d[q] = dq * dq + f[v[k]];
        }
    }

    // ------------------------------------------------------------------ marching squares

    /**
     * The longest closed outline where the field crosses `level` (the region below it inside),
     * in mm, y up. Cells off the raster count as above the level, so outlines always close.
     */
    static double[] contour(double[] field, int W, int H, double level, double minX, double minY) {
        // padded accessor: outside the raster is "outside"
        int PW = W + 2, PH = H + 2;
        double big = level + 1e6;
        double[] g = new double[PW * PH];
        for (int y = 0; y < PH; y++) {
            for (int x = 0; x < PW; x++) {
                int sx = x - 1, sy = y - 1;
                g[y * PW + x] = (sx < 0 || sy < 0 || sx >= W || sy >= H) ? big : field[sy * W + sx];
            }
        }
        // segments keyed by edge ids; each cell edge crossing is a point
        Map<Long, double[]> pts = new HashMap<>();
        Map<Long, List<Long>> adj = new HashMap<>();
        for (int y = 0; y + 1 < PH; y++) {
            for (int x = 0; x + 1 < PW; x++) {
                double a = g[y * PW + x], b = g[y * PW + x + 1], c = g[(y + 1) * PW + x + 1], d = g[(y + 1) * PW + x];
                int idx = (a < level ? 1 : 0) | (b < level ? 2 : 0) | (c < level ? 4 : 0) | (d < level ? 8 : 0);
                if (idx == 0 || idx == 15) continue;
                // edges: 0 bottom (a-b), 1 right (b-c), 2 top (c-d), 3 left (d-a) in raster order
                long e0 = edgeId(x, y, 0, PW), e1 = edgeId(x + 1, y, 1, PW), e2 = edgeId(x, y + 1, 0, PW), e3 = edgeId(x, y, 1, PW);
                long[][] segs;
                switch (idx) {
                    case 1: case 14: segs = new long[][]{{e3, e0}}; break;
                    case 2: case 13: segs = new long[][]{{e0, e1}}; break;
                    case 3: case 12: segs = new long[][]{{e3, e1}}; break;
                    case 4: case 11: segs = new long[][]{{e1, e2}}; break;
                    case 6: case 9: segs = new long[][]{{e0, e2}}; break;
                    case 7: case 8: segs = new long[][]{{e3, e2}}; break;
                    case 5: case 10: {
                        double mid = (a + b + c + d) / 4;
                        boolean centreIn = mid < level;
                        if ((idx == 5) == centreIn) segs = new long[][]{{e3, e2}, {e0, e1}};
                        else segs = new long[][]{{e3, e0}, {e1, e2}};
                        break;
                    }
                    default: continue;
                }
                for (long[] sgm : segs) {
                    for (long e : sgm) pts.computeIfAbsent(e, k -> point(k, g, PW, level, minX, minY));
                    adj.computeIfAbsent(sgm[0], k -> new ArrayList<>()).add(sgm[1]);
                    adj.computeIfAbsent(sgm[1], k -> new ArrayList<>()).add(sgm[0]);
                }
            }
        }
        // walk loops, keep the longest
        java.util.Set<Long> seen = new java.util.HashSet<>();
        List<double[]> best = null;
        for (Long start : adj.keySet()) {
            if (seen.contains(start)) continue;
            List<double[]> loop = new ArrayList<>();
            Long prev = null, cur = start;
            while (cur != null && !seen.contains(cur)) {
                seen.add(cur);
                loop.add(pts.get(cur));
                Long next = null;
                for (Long nb : adj.get(cur)) {
                    if (!nb.equals(prev) && !seen.contains(nb)) { next = nb; break; }
                }
                prev = cur;
                cur = next;
            }
            if (best == null || loop.size() > best.size()) best = loop;
        }
        if (best == null || best.size() < 4) return null;
        List<double[]> simple = simplify(smooth(best), 0.02);
        double[] out = new double[simple.size() * 2];
        for (int i = 0; i < simple.size(); i++) {
            out[2 * i] = simple.get(i)[0];
            out[2 * i + 1] = simple.get(i)[1];
        }
        return out;
    }

    /** Edge id: cell corner (x, y) and direction (0 horizontal to x+1, 1 vertical to y+1). */
    private static long edgeId(int x, int y, int dir, int PW) {
        return (((long) y * PW + x) << 1) | dir;
    }

    private static double[] point(long id, double[] g, int PW, double level, double minX, double minY) {
        int dir = (int) (id & 1);
        long cell = id >> 1;
        int x = (int) (cell % PW), y = (int) (cell / PW);
        double a = g[y * PW + x];
        double b = dir == 0 ? g[y * PW + x + 1] : g[(y + 1) * PW + x];
        double t = Math.abs(b - a) < 1e-12 ? 0.5 : Geo.clamp((level - a) / (b - a), 0, 1);
        double px = x + (dir == 0 ? t : 0), py = y + (dir == 1 ? t : 0);
        // padded raster: cell (1, 1) is raster (0, 0)
        return new double[]{minX + (px - 1) * RES, minY + (py - 1) * RES};
    }

    /** Two passes of a light neighbour average along the closed outline (irons out raster steps). */
    private static List<double[]> smooth(List<double[]> pts) {
        List<double[]> cur = pts;
        for (int pass = 0; pass < 2; pass++) {
            int n = cur.size();
            List<double[]> nx = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                double[] a = cur.get((i + n - 1) % n), b = cur.get(i), c = cur.get((i + 1) % n);
                nx.add(new double[]{0.25 * a[0] + 0.5 * b[0] + 0.25 * c[0], 0.25 * a[1] + 0.5 * b[1] + 0.25 * c[1]});
            }
            cur = nx;
        }
        return cur;
    }

    /** Douglas–Peucker on a closed outline. */
    private static List<double[]> simplify(List<double[]> pts, double tol) {
        int n = pts.size();
        if (n < 8) return pts;
        // split at the two farthest-apart points so the closed loop becomes two open runs
        int far = 0;
        double fd = -1;
        for (int i = 1; i < n; i++) {
            double d = Math.hypot(pts.get(i)[0] - pts.get(0)[0], pts.get(i)[1] - pts.get(0)[1]);
            if (d > fd) { fd = d; far = i; }
        }
        boolean[] keep = new boolean[n];
        keep[0] = true;
        keep[far] = true;
        dp(pts, 0, far, tol, keep);
        dp(pts, far, n, tol, keep);
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) if (keep[i]) out.add(pts.get(i));
        return out;
    }

    private static void dp(List<double[]> pts, int a, int b, double tol, boolean[] keep) {
        int n = pts.size();
        if (b - a < 2) return;
        double[] p = pts.get(a), q = pts.get(b % n);
        double ex = q[0] - p[0], ey = q[1] - p[1], l = Math.max(1e-12, Math.hypot(ex, ey));
        int idx = -1;
        double md = tol;
        for (int i = a + 1; i < b; i++) {
            double[] r = pts.get(i);
            double d = Math.abs((r[0] - p[0]) * ey - (r[1] - p[1]) * ex) / l;
            if (d > md) { md = d; idx = i; }
        }
        if (idx < 0) return;
        keep[idx] = true;
        dp(pts, a, idx, tol, keep);
        dp(pts, idx, b, tol, keep);
    }

    // ------------------------------------------------------------------ helpers for callers

    /**
     * The layout as the fitted shapes have it: each reshaped key moved to its shape's centre
     * and resized to the rectangle with the same spread along and across its row (plus the
     * keycap gap on each side), so tiles built from it take the shapes' widths and positions.
     * Keys without a fitted shape are returned as they are; rows, order and angles never change.
     */
    public static LayoutSolver.Placed[] effective(LayoutSolver.Placed[] layout, Result fit, double gapMm) {
        if (fit == null || fit.shapes.isEmpty()) return layout;
        LayoutSolver.Placed[] out = new LayoutSolver.Placed[layout.length];
        for (int i = 0; i < layout.length; i++) {
            LayoutSolver.Placed k = layout[i];
            double[] shape = fit.shapes.get(k.slot);
            out[i] = k;
            if (shape == null || shape.length < 6) continue;
            int n = shape.length / 2;
            double[] uv = new double[shape.length];
            for (int j = 0; j < n; j++) {
                double[] l = toLocal(k, shape[2 * j], shape[2 * j + 1]);
                uv[2 * j] = l[0];
                uv[2 * j + 1] = l[1];
            }
            double a = 0, cu = 0, cv = 0, iuu = 0, ivv = 0;
            for (int j = 0; j < n; j++) {
                int q = (j + 1) % n;
                double u0 = uv[2 * j], v0 = uv[2 * j + 1], u1 = uv[2 * q], v1 = uv[2 * q + 1];
                double cr = u0 * v1 - u1 * v0;
                a += cr;
                cu += (u0 + u1) * cr;
                cv += (v0 + v1) * cr;
                iuu += (u0 * u0 + u0 * u1 + u1 * u1) * cr;
                ivv += (v0 * v0 + v0 * v1 + v1 * v1) * cr;
            }
            a /= 2;
            if (Math.abs(a) < 1e-6) continue;
            cu /= 6 * a;
            cv /= 6 * a;
            double varU = iuu / (12 * a) - cu * cu, varV = ivv / (12 * a) - cv * cv;
            if (!(varU > 0) || !(varV > 0)) continue;
            double w = Geo.clamp(Math.sqrt(12 * varU) + 2 * gapMm, 0.6 * k.w, WIDEST * k.w);
            double h = Geo.clamp(Math.sqrt(12 * varV) + 2 * gapMm, 0.7 * k.h, TALLEST * k.h);
            double[] c = toWorld(k, cu, cv);
            out[i] = new LayoutSolver.Placed(k.slot, c[0], c[1], k.rot, w, h, k.cluster, k.row, k.gx);
        }
        return out;
    }


    /** A tap (mm) in the key's own frame: {u along the row, v up}. */
    public static double[] toLocal(LayoutSolver.Placed k, double x, double y) {
        double c = Math.cos(k.rot), s = Math.sin(k.rot);
        double dx = x - k.x, dy = y - k.y;
        return new double[]{dx * c + dy * s, -dx * s + dy * c};
    }

    /** A point in the key's own frame back to mm. */
    public static double[] toWorld(LayoutSolver.Placed k, double u, double v) {
        double c = Math.cos(k.rot), s = Math.sin(k.rot);
        return new double[]{k.x + u * c - v * s, k.y + u * s + v * c};
    }

    /** Polygon area (x, y pairs), unsigned. */
    public static double area(double[] p) {
        double a = 0;
        int n = p.length / 2;
        for (int i = 0, j = n - 1; i < n; j = i++) a += p[2 * j] * p[2 * i + 1] - p[2 * i] * p[2 * j + 1];
        return Math.abs(a) / 2;
    }
}
