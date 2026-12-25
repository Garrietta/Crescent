package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Places keys where the user's thumbs are comfortable.
 *
 * Energy minimised (by damped gradient descent):
 * <ul>
 *   <li>comfort: each key is pulled toward low strain for the thumb that types it,
 *       weighted by how often the key is used (frequent keys get the best spots);</li>
 *   <li>learned strain: the per-thumb strain map gathered while typing;</li>
 *   <li>shape springs between neighbouring keys, so it still reads as QWERTY;</li>
 *   <li>row smoothing, so rows bend into curves instead of zig-zagging;</li>
 *   <li>no-overlap and screen-bounds constraints.</li>
 * </ul>
 * It is taken from this long before it has come to rest, so asked again it answers differently:
 * it makes layouts, and {@link Moves} changes them.
 *
 *  * Keys are finally rotated to follow their row, so they face the thumb's arc.
 *
 * <p>Rows are parallel across keys by default: the same row on both halves shares one
 * axis angle (a straight shared axis, kind 4 below) and the rows converge only past the
 * innermost key edge. With {@code Params.convergingRows} the per-half curve family
 * (kind 1) is kept instead, so rows fan toward the thumb pivots inside the keys. Either
 * way the halves' row heights are coupled: each row's height is pooled across halves and
 * each half may deviate by at most {@link #BILATERAL_MAX_BIAS_MM} at the innermost key,
 * so matching rows stay within 0.15 key heights of each other. A light bilateral spring
 * in {@link Solver#run} and the {@link Solver#alignRows} post-pass hold that against the
 * comfort pull; the post-pass also keeps adjacent rows at least 96% of a key height apart
 * at the innermost key.
 *
 * <p>Every key, whatever its {@link KeySpec#h}, takes part in bends, row-axis fits and
 * rotation smoothing through the same generic path; its height flows through {@code hmm}
 * into the repel / clamp / spacing terms.
 *
 * <p>Rotation is capped at {@link #MAX_ROTATION_DEG} degrees in both the axis path and the
 * neighbour fallback of {@link Solver#updateRotations}.
 */
public final class LayoutSolver {

    public enum Mode { FULL, SPLIT, ONE_LEFT, ONE_RIGHT }

    public static final class Params {
        /** Size of one key unit, mm. */
        public double pitchX = 7.0, pitchY = 9.5;
        /** Usable keyboard area in display-frame mm. */
        public double xMin, xMax, yMin, yMax;
        /** 0 = plain straight grid, 1 = default ergonomic fit, up to 1.6 = strongly sculpted. */
        public double comfortWeight = 1.0;
        public double strainWeight = 1.0;
        /** Every row follows one smooth curve (and the rows of a half share a family of curves). */
        public boolean rowAxis = true;
        public int iterations = 600;
        /**
         * Settings switch (default off): false = the same row on both halves shares one
         * axis angle and rows stay parallel across the keys, converging only past the
         * innermost key edge; true = rows fan toward the thumb pivots inside the keys.
         */
        public boolean convergingRows = false;
        /**
         * Settings switch (default off): tall space keys on the split keyboard. The split
         * space slots ({@code Templates.SPACE_L} / {@code SPACE_R}) get {@code hmm} scaled
         * by {@link #VERTICAL_CENTER_SPACE_HEIGHT} and take part in every term like any
         * other key. Off, or in other modes, this changes nothing.
         */
        public boolean verticalCenterSpace = false;
    }

    public static final class Placed {
        public final String slot;
        public double x, y;      // centre, mm
        public double rot;       // radians, CCW (display frame is y-up)
        public final double w, h; // slot size, mm
        public final int cluster, row;
        public final double gx;

        public Placed(String slot, double x, double y, double rot, double w, double h, int cluster, int row, double gx) {
            this.slot = slot;
            this.x = x;
            this.y = y;
            this.rot = rot;
            this.w = w;
            this.h = h;
            this.cluster = cluster;
            this.row = row;
            this.gx = gx;
        }

        public Placed copy() {
            return new Placed(slot, x, y, rot, w, h, cluster, row, gx);
        }
    }

    private static final double K_COMFORT = 26.0;
    private static final double K_SPRING = 1.0;
    private static final double K_BEND = 0.45;
    private static final double K_REPEL = 4.0;
    private static final double K_ORDER = 3.0;
    private static final double K_AXIS = 0.9;
    /** Soft bilateral coupling between matching rows on the two halves. */
    private static final double K_BILATERAL = 0.25;
    /** Bumped when the solver's geometry changes, so stored layouts are solved again. */
    public static final int VERSION = 3;
    /** Exponent of the curve family: y = yF + b * sqrt(1 - t^AXIS_N), flat outside, bending down toward the middle. */
    public static final double AXIS_N = 3.0;
    /** Cap on the comfort pull per key, so comfort can bend the layout but never tangle it. */
    private static final double MAX_COMFORT_FORCE = 2.4;
    /** Key rotation cap, degrees. */
    public static final double MAX_ROTATION_DEG = 20.0;
    public static final double MAX_ROTATION_RAD = Math.toRadians(MAX_ROTATION_DEG);
    /**
     * Each half's row-height fit may deviate from the
     * pooled cross-half value by at most this much (mm) at the innermost key, so
     * the halves differ by at most 2 * 0.55 = 1.1 mm &lt; 0.15 key heights.
     */
    public static final double BILATERAL_MAX_BIAS_MM = 0.55;
    /** Minimum vertical centre distance between adjacent rows, as a fraction of key height. */
    public static final double MIN_INNER_ROW_SPACING_FRAC = 0.96;
    /**
     * After a re-fit for a split change: every row in which no key is new or changed halves keeps
     * its keys exactly where they were in {@code old} (learned places); rows that changed (on both
     * halves) take the re-fit's positions, making room for the letter that moved.
     */
    public static Placed[] keepUnchangedRows(Placed[] solved, Placed[] old) {
        java.util.Map<String, Placed> was = new java.util.HashMap<>();
        if (old != null) for (Placed q : old) was.put(q.slot, q);
        java.util.Set<Integer> changed = new java.util.HashSet<>();
        for (Placed q : solved) {
            Placed o = was.get(q.slot);
            if (o == null || o.cluster != q.cluster) changed.add(q.row);
        }
        if (old != null) {
            java.util.Set<String> now = new java.util.HashSet<>();
            for (Placed q : solved) now.add(q.slot);
            for (Placed o : old) if (!now.contains(o.slot)) changed.add(o.row);
        }
        Placed[] out = new Placed[solved.length];
        for (int i = 0; i < solved.length; i++) {
            Placed o = was.get(solved[i].slot);
            out[i] = (o != null && !changed.contains(solved[i].row) ? o : solved[i]).copy();
        }
        return out;
    }

    /**
     * A warm start for re-fitting a saved layout after the split changed (a letter moved to the
     * other half, or got a second key): each key of {@code fresh} (a fresh solve of the new keys)
     * starts where it was in {@code old} if it is still on the same half there, else where the
     * fresh solve put it. Keys that stay with their thumb keep their place and their learning.
     */
    public static Placed[] carryOver(Placed[] fresh, Placed[] old) {
        java.util.Map<String, Placed> was = new java.util.HashMap<>();
        if (old != null) for (Placed q : old) was.put(q.slot, q);
        Placed[] out = new Placed[fresh.length];
        for (int i = 0; i < fresh.length; i++) {
            Placed o = was.get(fresh[i].slot);
            out[i] = (o != null && o.cluster == fresh[i].cluster ? o : fresh[i]).copy();
        }
        return out;
    }

    /** Tall space key height, as a multiple of key height. */
    public static final double VERTICAL_CENTER_SPACE_HEIGHT = 1.45;

    private LayoutSolver() {}

    // ------------------------------------------------------------------ public API

    public static Placed[] solve(KeySpec[] keys, Mode mode, ThumbProfile left, ThumbProfile right,
                                 StrainField strainL, StrainField strainR, Params p,
                                 Placed[] start) {
        Solver s = new Solver(keys, mode, left, right, strainL, strainR, p);
        if (start != null) s.initFrom(start); else s.initFresh();
        int iters = start != null ? Math.max(120, p.iterations / 3) : p.iterations;
        s.run(iters, true);
        // Item 5 post-pass: pull matching rows on the two halves to a shared height
        // (capped shifts, so per-thumb bias survives) and enforce >= 96% key-height
        // row spacing at the innermost key, before the constraints-only tidy-up.
        s.alignRows();
        s.run(60, false); // final tidy-up: constraints only
        // The tidy-up's axis pull can drift rows apart again by a fraction of a key,
        // so align once more: the post-pass is the last word on row heights/spacing
        // before rotations are derived (it only shifts whole rows in y, and clamps).
        s.alignRows();
        s.updateRotations();
        Placed[] out = s.export();
        if (!finite(out)) {
            // Degenerate thumb data must never break typing: fall back to a plain grid.
            double w = p.xMax + p.xMin, h = Math.max(60, (p.yMax - p.yMin) * 2.2);
            Solver plain = new Solver(keys, mode, ThumbProfile.defaults(false, w, h), ThumbProfile.defaults(true, w, h),
                    null, null, plainParams(p));
            plain.initFresh();
            plain.run(80, false);
            plain.updateRotations();
            out = plain.export();
        }
        return inOrder(out, mode, p);
    }

    /** Keys put back in order stand this share of touching apart, as the solver's own springs aim for. */
    public static final double ROW_FLOOR = 0.92;
    /** Closer than this share of touching (or further than this over the edge, mm) and a row is put right. */
    private static final double ROW_BROKEN = 0.78, OVER_EDGE = 0.5;
    /** The first or last key of a row further than this share of its height off the row's line has left the row. */
    private static final double LINE_BROKEN = 0.6;

    /**
     * The last word on every row: its keys stand in reading order, on the screen, and never on top
     * of each other. Everything in the solver is a spring, and a thumb near the edge of a narrow
     * screen could push a wide key straight through its neighbour: in the one-thumb layouts M and
     * delete changed places, and M typed nothing. A row too long for the screen gets narrower keys,
     * all by the same share. A key at the end of a row that the thumb's corner pulled out of it,
     * onto the row above or below, comes back into line. A row that was fine is left exactly as it
     * is, and when all are, the same array comes back.
     */
    public static Placed[] inOrder(Placed[] all, Mode mode, Params p) {
        final Placed[] keys = inLine(all, mode, p);
        Placed[] out = keys == all ? null : keys;
        for (int g = 0; g < (mode == Mode.SPLIT ? 2 : 1); g++) {
            for (int r = 0; r < 4; r++) {
                List<Integer> row = new ArrayList<>();
                for (int i = 0; i < keys.length; i++) {
                    if (keys[i].row == r && (mode != Mode.SPLIT || keys[i].cluster == g)) row.add(i);
                }
                int m = row.size();
                if (m == 0) continue;
                row.sort(Comparator.comparingDouble(i -> keys[i].gx));
                double[] x = new double[m], need = new double[m], lo = new double[m], hi = new double[m];
                double f = 1;
                for (int pass = 0; pass < 2; pass++) {
                    double wide = 0, turned = 0; // what shrinks with the keys, and what their height adds
                    for (int k = 0; k < m; k++) {
                        Placed q = keys[row.get(k)];
                        double c = Math.abs(Math.cos(q.rot)), s = Math.abs(Math.sin(q.rot));
                        double ex = 0.5 * (f * q.w * c + q.h * s);
                        x[k] = q.x;
                        lo[k] = p.xMin + ex;
                        hi[k] = p.xMax - ex;
                        if (k == 0 || k == m - 1) {
                            wide += 0.5 * q.w * c * (m == 1 ? 2 : 1);
                            turned += 0.5 * q.h * s * (m == 1 ? 2 : 1);
                        }
                        if (k > 0) {
                            Placed o = keys[row.get(k - 1)];
                            double t = ROW_FLOOR * 0.5 * (q.w + o.w) * Math.cos(0.5 * (q.rot + o.rot));
                            need[k] = f * t;
                            wide += t;
                        }
                    }
                    double room = p.xMax - p.xMin - turned;
                    if (pass == 1 || wide <= room + 1e-6 || room <= 0) break;
                    f = room / wide;
                }
                boolean fine = true;
                for (int k = 0; k < m && fine; k++) {
                    fine = x[k] >= lo[k] - OVER_EDGE && x[k] <= hi[k] + OVER_EDGE
                            && (k == 0 || x[k] - x[k - 1] >= need[k] / f * ROW_BROKEN / ROW_FLOOR);
                }
                if (fine) continue;
                // pushed to the right first, and to the left first: half way between is just as good and favours neither end
                double[] a = x.clone(), b = x.clone();
                for (int k = 0; k < m; k++) a[k] = Math.max(Math.max(a[k], lo[k]), k == 0 ? lo[k] : a[k - 1] + need[k]);
                for (int k = m - 1; k >= 0; k--) a[k] = Math.min(Math.min(a[k], hi[k]), k == m - 1 ? hi[k] : a[k + 1] - need[k + 1]);
                for (int k = m - 1; k >= 0; k--) b[k] = Math.min(Math.min(b[k], hi[k]), k == m - 1 ? hi[k] : b[k + 1] - need[k + 1]);
                for (int k = 0; k < m; k++) b[k] = Math.max(Math.max(b[k], lo[k]), k == 0 ? lo[k] : b[k - 1] + need[k]);
                if (out == null) out = keys.clone();
                for (int k = 0; k < m; k++) {
                    Placed q = keys[row.get(k)];
                    double nx = 0.5 * (a[k] + b[k]);
                    double s = Math.abs(Math.sin(q.rot)), c = Math.abs(Math.cos(q.rot));
                    double ey = 0.5 * (f * q.w * s + q.h * c);
                    double ny = q.y + (nx - q.x) * Math.tan(q.rot); // along its row
                    if (p.yMin + ey <= p.yMax - ey) ny = Geo.clamp(ny, p.yMin + ey, p.yMax - ey);
                    out[row.get(k)] = new Placed(q.slot, nx, ny, q.rot, q.w * f, q.h, q.cluster, q.row, q.gx);
                }
            }
        }
        return out == null ? keys : out;
    }

    /** The first and last key of every row, where they have left it, back on the line through the four keys next to them. */
    private static Placed[] inLine(Placed[] keys, Mode mode, Params p) {
        Placed[] out = null;
        for (int g = 0; g < (mode == Mode.SPLIT ? 2 : 1); g++) {
            for (int r = 0; r < 4; r++) {
                List<Integer> row = new ArrayList<>();
                for (int i = 0; i < keys.length; i++) {
                    if (keys[i].row == r && (mode != Mode.SPLIT || keys[i].cluster == g)) row.add(i);
                }
                int m = row.size();
                if (m < 4) continue;
                row.sort(Comparator.comparingDouble(i -> keys[i].gx));
                for (int end = 0; end < 2; end++) {
                    int n = Math.min(4, m - 1);
                    double sx = 0, sy = 0, sxx = 0, sxy = 0;
                    for (int k = 1; k <= n; k++) {
                        Placed q = keys[row.get(end == 0 ? k : m - 1 - k)];
                        sx += q.x;
                        sy += q.y;
                        sxx += q.x * q.x;
                        sxy += q.x * q.y;
                    }
                    int i = row.get(end == 0 ? 0 : m - 1);
                    Placed q = keys[i];
                    double spread = sxx - sx * sx / n;
                    double slope = spread < 1 ? 0 : Geo.clamp((sxy - sx * sy / n) / spread, -Math.tan(MAX_ROTATION_RAD), Math.tan(MAX_ROTATION_RAD));
                    double y = sy / n + slope * (q.x - sx / n);
                    if (Math.abs(q.y - y) <= LINE_BROKEN * q.h) continue;
                    double ey = 0.5 * (q.w * Math.abs(Math.sin(q.rot)) + q.h * Math.abs(Math.cos(q.rot)));
                    if (p.yMin + ey <= p.yMax - ey) y = Geo.clamp(y, p.yMin + ey, p.yMax - ey);
                    if (out == null) out = keys.clone();
                    out[i] = q.copy();
                    out[i].y = y;
                }
            }
        }
        return out == null ? keys : out;
    }

    private static Params plainParams(Params p) {
        Params q = new Params();
        q.pitchX = p.pitchX; q.pitchY = p.pitchY;
        q.xMin = p.xMin; q.xMax = p.xMax; q.yMin = p.yMin; q.yMax = p.yMax;
        q.comfortWeight = 0;
        q.strainWeight = 0;
        q.rowAxis = p.rowAxis;
        q.iterations = 80;
        q.convergingRows = p.convergingRows;
        q.verticalCenterSpace = p.verticalCenterSpace;
        return q;
    }

    private static boolean finite(Placed[] keys) {
        for (Placed q : keys) {
            if (Double.isNaN(q.x) || Double.isNaN(q.y) || Double.isNaN(q.rot)
                    || Double.isInfinite(q.x) || Double.isInfinite(q.y)) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ solver

    private static final class Solver {
        final KeySpec[] keys;
        final Mode mode;
        final ThumbProfile L, R;
        final StrainField sL, sR;
        final Params p;
        final int n;
        final double[] x, y, rot, wmm, hmm, pr, freq;
        final int[] group;
        final List<int[]> springs = new ArrayList<>();   // i, j
        final List<double[]> restLen = new ArrayList<>(); // rest length
        final List<int[]> bends = new ArrayList<>();     // a, b, c (b in the middle)
        final List<int[]> rowPairs = new ArrayList<>();  // left, right neighbours in a row
        final List<int[]> colPairs = new ArrayList<>();  // upper, lower neighbours
        final List<int[]> rowNeighbours = new ArrayList<>(); // per key: left, right (or -1)
        final List<int[]> bilateralPairs = new ArrayList<>(); // same row, same rank from the inner edge, across halves
        final int[] above;
        /**
         * Smooth row axes. Per key: kind 1 = curve family of a half {1, xo, side, a, yF, b},
         * kind 2 = quadratic {2, c0, c1, c2}, kind 3 = slope only {3, slope},
         * kind 4 = shared straight axis {4, x0, y0, slope} — one angle per row
         * shared by both halves when convergingRows is false; null = none.
         */
        double[][] axis;
        /** Per-half curve-family geometry fitted by fitHalfFamily: {xo, side, a, yF}. */
        final double[][] halfGeom = new double[2][4];
        /** Each half's own fitted row-height parameter b_r, before bilateral coupling. NaN = row empty. */
        final double[][] ownB = new double[2][4];

        Solver(KeySpec[] keys, Mode mode, ThumbProfile left, ThumbProfile right,
               StrainField sl, StrainField sr, Params p) {
            this.keys = keys;
            this.mode = mode;
            this.L = left;
            this.R = right;
            this.sL = sl;
            this.sR = sr;
            this.p = p;
            n = keys.length;
            x = new double[n];
            y = new double[n];
            rot = new double[n];
            wmm = new double[n];
            hmm = new double[n];
            pr = new double[n];
            freq = new double[n];
            group = new int[n];
            above = new int[n];
            for (int g = 0; g < 2; g++) Arrays.fill(ownB[g], Double.NaN);
            double fsum = 0;
            for (int i = 0; i < n; i++) {
                KeySpec k = keys[i];
                wmm[i] = k.w * p.pitchX;
                hmm[i] = k.h * p.pitchY;
                // tall space keys: the split space slots grow to VERTICAL_CENTER_SPACE_HEIGHT
                // key height through the generic hmm path (no tall-key branch).
                if (p.verticalCenterSpace && mode == Mode.SPLIT
                        && (Templates.SPACE_L.equals(k.slot) || Templates.SPACE_R.equals(k.slot))) {
                    hmm[i] = VERTICAL_CENTER_SPACE_HEIGHT * p.pitchY;
                }
                group[i] = mode == Mode.SPLIT ? k.cluster : 0;
                pr[i] = mode == Mode.ONE_LEFT ? 0 : mode == Mode.ONE_RIGHT ? 1 : Geo.clamp(k.pRight, 0, 1);
                if (mode == Mode.SPLIT) pr[i] = k.cluster == 1 ? 1 : 0;
                fsum += k.freq;
            }
            double fmean = fsum / Math.max(1, n);
            for (int i = 0; i < n; i++) freq[i] = Geo.clamp(keys[i].freq / Math.max(1e-6, fmean), 0.25, 3.5);
            buildTopology();
        }

        private List<Integer> rowOf(int g, int r) {
            List<Integer> out = new ArrayList<>();
            for (int i = 0; i < n; i++) if (group[i] == g && keys[i].row == r) out.add(i);
            out.sort(Comparator.comparingDouble(i -> keys[i].gx));
            return out;
        }

        private void buildTopology() {
            for (int i = 0; i < n; i++) rowNeighbours.add(new int[]{-1, -1});
            Arrays.fill(above, -1);
            int groups = mode == Mode.SPLIT ? 2 : 1;
            for (int g = 0; g < groups; g++) {
                for (int r = 0; r < 4; r++) {
                    List<Integer> row = rowOf(g, r);
                    for (int k = 0; k < row.size(); k++) {
                        int i = row.get(k);
                        if (k > 0) rowNeighbours.get(i)[0] = row.get(k - 1);
                        if (k < row.size() - 1) rowNeighbours.get(i)[1] = row.get(k + 1);
                        if (k > 0) {
                            int j = row.get(k - 1);
                            addSpring(i, j, Math.abs(keys[i].gx - keys[j].gx) * p.pitchX);
                            rowPairs.add(new int[]{j, i});
                        }
                        // Item 8: no tall-key exclusion any more — every key bends its row.
                        if (k > 0 && k < row.size() - 1) {
                            bends.add(new int[]{row.get(k - 1), i, row.get(k + 1)});
                        }
                    }
                    if (r < 3) {
                        List<Integer> below = rowOf(g, r + 1);
                        for (int i : row) {
                            Integer[] cand = below.toArray(new Integer[0]);
                            final double gxi = keys[i].gx;
                            Arrays.sort(cand, Comparator.comparingDouble(j -> Math.abs(keys[j].gx - gxi)));
                            for (int c = 0; c < Math.min(2, cand.length); c++) {
                                int j = cand[c];
                                double dgx = keys[j].gx - gxi;
                                double reach = 0.55 * (keys[i].w + keys[j].w) + 0.3;
                                if (Math.abs(dgx) <= reach) {
                                    double dgy = keys[j].gy() - keys[i].gy();
                                    addSpring(i, j, Geo.hypot(dgx * p.pitchX, dgy * p.pitchY));
                                    colPairs.add(new int[]{i, j});
                                }
                            }
                        }
                        for (int j : below) {
                            int best = -1;
                            double bd = Double.MAX_VALUE;
                            for (int i : row) {
                                double d = Math.abs(keys[i].gx - keys[j].gx);
                                if (d < bd) { bd = d; best = i; }
                            }
                            above[j] = best;
                        }
                    }
                }
            }
            // Item 5: bilateral pairs — same row, same rank counted from the inner
            // edge (left row from its highest gx, right row from its lowest gx).
            if (mode == Mode.SPLIT) {
                for (int r = 0; r < 4; r++) {
                    List<Integer> leftRow = rowOf(0, r);
                    List<Integer> rightRow = rowOf(1, r);
                    int m = Math.min(leftRow.size(), rightRow.size());
                    for (int k = 0; k < m; k++) {
                        bilateralPairs.add(new int[]{
                                leftRow.get(leftRow.size() - 1 - k), rightRow.get(k)});
                    }
                }
            }
        }

        private void addSpring(int i, int j, double len) {
            springs.add(new int[]{i, j});
            restLen.add(new double[]{len});
        }

        // -------------------------------------------------------- initialisation

        void initFrom(Placed[] start) {
            Map<String, Placed> m = new HashMap<>();
            for (Placed q : start) m.put(q.slot, q);
            boolean missing = false;
            for (int i = 0; i < n; i++) {
                Placed q = m.get(keys[i].slot);
                if (q == null) { missing = true; break; }
                x[i] = q.x;
                y[i] = q.y;
                rot[i] = q.rot;
            }
            if (missing) initFresh();
        }

        void initFresh() {
            int groups = mode == Mode.SPLIT ? 2 : 1;
            for (int g = 0; g < groups; g++) {
                double cx = 0, cy = 0, area = 0;
                for (int i = 0; i < n; i++) {
                    if (group[i] != g) continue;
                    double a = keys[i].w;
                    cx += keys[i].gx * p.pitchX * a;
                    cy += -keys[i].gy() * p.pitchY * a;
                    area += a;
                }
                cx /= area;
                cy /= area;
                double ax, ay, tilt;
                if (mode == Mode.FULL) {
                    ax = 0.5 * (p.xMin + p.xMax);
                    ay = p.yMin + 2.05 * p.pitchY;
                    tilt = 0;
                } else {
                    ThumbProfile t = (mode == Mode.ONE_LEFT || (mode == Mode.SPLIT && g == 0)) ? L : R;
                    double[] rp = t.restPoint();
                    ax = rp[0];
                    ay = rp[1];
                    double world = t.worldAngle(t.restPhi);
                    tilt = Geo.clamp(0.45 * Geo.wrap(world - Math.PI / 2), -MAX_ROTATION_RAD, MAX_ROTATION_RAD);
                }
                double c = Math.cos(tilt), s = Math.sin(tilt);
                for (int i = 0; i < n; i++) {
                    if (group[i] != g) continue;
                    double lx = keys[i].gx * p.pitchX - cx;
                    double ly = -keys[i].gy() * p.pitchY - cy;
                    x[i] = ax + c * lx - s * ly;
                    y[i] = ay + s * lx + c * ly;
                    rot[i] = tilt;
                }
            }
            clampAll();
        }

        // -------------------------------------------------------- energy terms

        double cost(int i, double px, double py) {
            double c = 0;
            double a = 1 - pr[i], b = pr[i];
            if (a > 0) {
                c += a * L.comfortCost(px, py);
                if (sL != null && p.strainWeight > 0) {
                    double rel = sL.relative(L.localPhi(px, py), L.radius(px, py));
                    c += a * p.strainWeight * Geo.clamp(rel - 1, -0.5, 2.0);
                }
            }
            if (b > 0) {
                c += b * R.comfortCost(px, py);
                if (sR != null && p.strainWeight > 0) {
                    double rel = sR.relative(R.localPhi(px, py), R.radius(px, py));
                    c += b * p.strainWeight * Geo.clamp(rel - 1, -0.5, 2.0);
                }
            }
            return c;
        }

        void run(int iters, boolean withComfort) {
            double[] fx = new double[n], fy = new double[n];
            for (int it = 0; it < iters; it++) {
                Arrays.fill(fx, 0);
                Arrays.fill(fy, 0);
                if (it % 5 == 0) {
                    computeAxes();
                    updateRotations();
                }
                // every row is drawn onto its smooth curve
                if (axis != null) {
                    for (int i = 0; i < n; i++) {
                        double[] ax = axis[i];
                        if (ax == null || (ax[0] != 1 && ax[0] != 2 && ax[0] != 4)) continue;
                        fy[i] += K_AXIS * (axisY(ax, x[i]) - y[i]);
                    }
                }
                // soft bilateral coupling: matching rows across halves pull
                // toward a shared height (the axes are already coupled; this spring
                // holds the alignment against the per-thumb comfort pull).
                for (int[] pr2 : bilateralPairs) {
                    int i = pr2[0], j = pr2[1];
                    double f = K_BILATERAL * (y[j] - y[i]);
                    fy[i] += f;
                    fy[j] -= f;
                }
                double kc = K_COMFORT * p.comfortWeight;
                if (withComfort && kc > 0) {
                    final double h = 0.4;
                    for (int i = 0; i < n; i++) {
                        double gxp = cost(i, x[i] + h, y[i]), gxm = cost(i, x[i] - h, y[i]);
                        double gyp = cost(i, x[i], y[i] + h), gym = cost(i, x[i], y[i] - h);
                        double gx = (gxp - gxm) / (2 * h), gy = (gyp - gym) / (2 * h);
                        // area of the key matters too: a wide key's centre must sit well inside the band
                        double wgt = kc * freq[i];
                        double cfx = -wgt * gx, cfy = -wgt * gy;
                        double cm = Geo.hypot(cfx, cfy);
                        double cap = MAX_COMFORT_FORCE * Math.sqrt(freq[i]);
                        if (cm > cap) { cfx *= cap / cm; cfy *= cap / cm; }
                        fx[i] += cfx;
                        fy[i] += cfy;
                    }
                }
                // shape springs
                for (int e = 0; e < springs.size(); e++) {
                    int i = springs.get(e)[0], j = springs.get(e)[1];
                    double rl = restLen.get(e)[0];
                    double dx = x[j] - x[i], dy = y[j] - y[i];
                    double d = Math.max(1e-6, Geo.hypot(dx, dy));
                    double f = K_SPRING * (d - rl);
                    double ux = dx / d, uy = dy / d;
                    fx[i] += f * ux; fy[i] += f * uy;
                    fx[j] -= f * ux; fy[j] -= f * uy;
                }
                // row smoothing
                for (int[] t : bends) {
                    int a = t[0], b = t[1], c = t[2];
                    double mx = 0.5 * (x[a] + x[c]) - x[b], my = 0.5 * (y[a] + y[c]) - y[b];
                    fx[b] += K_BEND * mx; fy[b] += K_BEND * my;
                    fx[a] -= 0.5 * K_BEND * mx; fy[a] -= 0.5 * K_BEND * my;
                    fx[c] -= 0.5 * K_BEND * mx; fy[c] -= 0.5 * K_BEND * my;
                }
                // keep rows in order: the row above stays above, the next key stays to the right
                for (int[] pr2 : colPairs) {
                    int i = pr2[0], j = pr2[1];
                    double th = 0.5 * (rot[i] + rot[j]);
                    double ux = -Math.sin(th), uy = Math.cos(th);
                    double proj = (x[i] - x[j]) * ux + (y[i] - y[j]) * uy;
                    // Item 5: rows stay at least 95% of a key height apart (was 85%).
                    // The repel term below already enforces ~98.5% for touching keys;
                    // this floor is the ordering guard, now at the done-criterion level.
                    double minP = 0.95 * p.pitchY * (keys[j].gy() - keys[i].gy());
                    if (proj < minP) {
                        double f = K_ORDER * (minP - proj);
                        fx[i] += f * ux; fy[i] += f * uy;
                        fx[j] -= f * ux; fy[j] -= f * uy;
                    }
                }
                for (int[] pr2 : rowPairs) {
                    int i = pr2[0], j = pr2[1];
                    double th = 0.5 * (rot[i] + rot[j]);
                    double vx = Math.cos(th), vy = Math.sin(th);
                    double proj = (x[j] - x[i]) * vx + (y[j] - y[i]) * vy;
                    double minP = 0.92 * 0.5 * (wmm[i] + wmm[j]);
                    if (proj < minP) {
                        double f = K_ORDER * (minP - proj);
                        fx[j] += f * vx; fy[j] += f * vy;
                        fx[i] -= f * vx; fy[i] -= f * vy;
                    }
                }
                // no overlaps (separating-axis test in the pair's mean orientation)
                for (int i = 0; i < n; i++) {
                    for (int j = i + 1; j < n; j++) {
                        double dx = x[j] - x[i], dy = y[j] - y[i];
                        double reach = 0.5 * (Math.max(wmm[i], hmm[i]) + Math.max(wmm[j], hmm[j]));
                        if (Math.abs(dx) > reach || Math.abs(dy) > reach) continue;
                        double th = 0.5 * (rot[i] + rot[j]);
                        double c = Math.cos(th), s = Math.sin(th);
                        double lx = c * dx + s * dy, ly = -s * dx + c * dy;
                        double ox = 0.5 * (wmm[i] + wmm[j]) * 0.985 - Math.abs(lx);
                        double oy = 0.5 * (hmm[i] + hmm[j]) * 0.985 - Math.abs(ly);
                        if (ox <= 0 || oy <= 0) continue;
                        double px, py;
                        if (ox < oy) {
                            double sgn = lx >= 0 ? 1 : -1;
                            px = c * sgn * ox; py = s * sgn * ox;
                        } else {
                            double sgn = ly >= 0 ? 1 : -1;
                            px = -s * sgn * oy; py = c * sgn * oy;
                        }
                        fx[i] -= K_REPEL * px; fy[i] -= K_REPEL * py;
                        fx[j] += K_REPEL * px; fy[j] += K_REPEL * py;
                    }
                }
                double eta = 0.14 * (1.0 - 0.6 * it / (double) iters);
                for (int i = 0; i < n; i++) {
                    double sx = eta * fx[i], sy = eta * fy[i];
                    double m = Geo.hypot(sx, sy);
                    if (m > 0.6) { sx *= 0.6 / m; sy *= 0.6 / m; }
                    x[i] += sx;
                    y[i] += sy;
                }
                clampAll();
            }
        }

        /**
         * Row-alignment post-pass:
         * SPLIT only. For each row, shift both halves' rows toward their shared mean
         * height, at most 1.0 mm per half per pass (so a row is never yanked, and
         * per-thumb bias survives in small steps); and for each half, push adjacent
         * rows apart at the innermost key until their vertical centre distance is at
         * least {@link #MIN_INNER_ROW_SPACING_FRAC} of the pair's mean key height.
         * Ten passes: each pass closes at least half of any remaining gap even when
         * one side is pinned against a screen bound (the other side then moves the
         * full half-deficit), so the halves' row heights converge to within the
         * 0.15-key tolerance and the spacing floor is met to float precision.
         * Callers run the constraints-only tidy-up afterwards, which re-enforces
         * no-overlap and bounds.
         */
        void alignRows() {
            if (mode != Mode.SPLIT) return;
            for (int pass = 0; pass < 10; pass++) {
                for (int r = 0; r < 4; r++) {
                    List<Integer> leftRow = rowOf(0, r);
                    List<Integer> rightRow = rowOf(1, r);
                    if (leftRow.isEmpty() || rightRow.isEmpty()) continue;
                    // Couple on the INNERMOST key's height, not the row mean: the
                    // done criteria are measured at the innermost key, and on a tilted
                    // row the mean and the innermost height differ — coupling by mean
                    // fights the spacing pass, which works on innermost centres.
                    int il = innerKey(0, leftRow);
                    int ir = innerKey(1, rightRow);
                    double shared = 0.5 * (y[il] + y[ir]);
                    double dL = Geo.clamp(shared - y[il], -1.0, 1.0);
                    double dR = Geo.clamp(shared - y[ir], -1.0, 1.0);
                    for (int i : leftRow) y[i] += dL;
                    for (int i : rightRow) y[i] += dR;
                }
                // Row spacing at the innermost key: cascade, don't split. A symmetric
                // half-and-half push stalls in a chain — the pair above pushes a row
                // down while the pair below pushes it back up, and the top row is
                // pinned against yMax so its half of the push is lost to the clamp.
                // Top-down: push the lower row down by the FULL deficit (cascades:
                // the next pair then sees its own shrunken gap and pushes its lower
                // row too). Bottom-up: push the upper row up by any remaining deficit.
                // clampAll() runs between the sweeps: a top-down push that runs a
                // tall key into the bottom bound is undone by the clamp, and the
                // bottom-up sweep must see the clamped position, not the pushed one,
                // or it concludes the gap is satisfied and the pair stays short.
                clampAll();
                for (int g = 0; g < 2; g++) {
                    for (int r = 0; r < 3; r++) {
                        List<Integer> upper = rowOf(g, r);
                        List<Integer> lower = rowOf(g, r + 1);
                        if (upper.isEmpty() || lower.isEmpty()) continue;
                        int iu = innerKey(g, upper);
                        int il = innerKey(g, lower);
                        double minD = MIN_INNER_ROW_SPACING_FRAC * 0.5 * (hmm[iu] + hmm[il]);
                        double deficit = minD - (y[iu] - y[il]);
                        if (deficit <= 0) continue;
                        for (int i : lower) y[i] -= deficit;
                    }
                    clampAll();
                    for (int r = 2; r >= 0; r--) {
                        List<Integer> upper = rowOf(g, r);
                        List<Integer> lower = rowOf(g, r + 1);
                        if (upper.isEmpty() || lower.isEmpty()) continue;
                        int iu = innerKey(g, upper);
                        int il = innerKey(g, lower);
                        double minD = MIN_INNER_ROW_SPACING_FRAC * 0.5 * (hmm[iu] + hmm[il]);
                        double deficit = minD - (y[iu] - y[il]);
                        if (deficit <= 0) continue;
                        for (int i : upper) y[i] += deficit;
                    }
                    clampAll();
                }
            }
        }

        /** Innermost key of a row: highest gx on the left half, lowest gx on the right. */
        private int innerKey(int g, List<Integer> row) {
            int best = row.get(0);
            for (int i : row) {
                if (g == 0 ? keys[i].gx > keys[best].gx : keys[i].gx < keys[best].gx) best = i;
            }
            return best;
        }

        void clampAll() {
            for (int i = 0; i < n; i++) {
                double c = Math.abs(Math.cos(rot[i])), s = Math.abs(Math.sin(rot[i]));
                double ex = 0.5 * (wmm[i] * c + hmm[i] * s);
                double ey = 0.5 * (wmm[i] * s + hmm[i] * c);
                double loX = p.xMin + ex, hiX = p.xMax - ex;
                double loY = p.yMin + ey, hiY = p.yMax - ey;
                x[i] = loX > hiX ? 0.5 * (p.xMin + p.xMax) : Geo.clamp(x[i], loX, hiX);
                y[i] = loY > hiY ? 0.5 * (p.yMin + p.yMax) : Geo.clamp(y[i], loY, hiY);
            }
        }

        void updateRotations() {
            if (axis != null) {
                boolean ok = true;
                for (int i = 0; i < n; i++) if (axis[i] == null) { ok = false; break; }
                if (ok) {
                    for (int i = 0; i < n; i++) rot[i] = Geo.clamp(Math.atan(axisSlope(axis[i], x[i])), -MAX_ROTATION_RAD, MAX_ROTATION_RAD);
                    return;
                }
            }
            double[] r = new double[n];
            boolean[] has = new boolean[n];
            for (int i = 0; i < n; i++) {
                int l = rowNeighbours.get(i)[0], rr = rowNeighbours.get(i)[1];
                double dx, dy;
                if (l >= 0 && rr >= 0) { dx = x[rr] - x[l]; dy = y[rr] - y[l]; }
                else if (rr >= 0) { dx = x[rr] - x[i]; dy = y[rr] - y[i]; }
                else if (l >= 0) { dx = x[i] - x[l]; dy = y[i] - y[l]; }
                else continue;
                r[i] = Geo.clamp(Math.atan2(dy, dx), -MAX_ROTATION_RAD, MAX_ROTATION_RAD);
                has[i] = true;
            }
            for (int pass = 0; pass < 3; pass++) {
                for (int i = 0; i < n; i++) {
                    if (has[i]) continue;
                    if (above[i] >= 0 && has[above[i]]) { r[i] = r[above[i]]; has[i] = true; }
                }
            }
            double[] sm = r.clone();
            for (int i = 0; i < n; i++) {
                int l = rowNeighbours.get(i)[0], rr = rowNeighbours.get(i)[1];
                if (l >= 0 && rr >= 0) sm[i] = 0.5 * r[i] + 0.25 * (r[l] + r[rr]);
            }
            System.arraycopy(sm, 0, rot, 0, n);
        }

        // -------------------------------------------------------- row axes

        /**
         * Fits one smooth curve per row. A half (split or one-thumb) gets a family of curves
         * y = yF + b_r * sqrt(1 - t^N), t = distance from the outer screen edge / a: flat at the
         * outer edge and bending down toward the middle, all heading for the same point at the
         * bottom (the inner foot of the pad), each row with its own height b_r averaged from its
         * keys. A full-width keyboard gets one gentle quadratic per row, curvature shared.
         *
         * <p>Item 5: in SPLIT mode the two halves no longer fit b_r independently.
         * {@link #fitHalfFamily} fits each half's geometry (xo, side, a, yF) and its own
         * b_r; {@link #assignFamilyAxes} then pools each row's b across both halves and
         * clamps each half's b to the pooled value +/- {@link #BILATERAL_MAX_BIAS_MM}
         * at the innermost key (a shared baseline plus a capped per-thumb bias).
         * When {@code convergingRows} is false the assigned axis is a straight line
         * (kind 4) whose slope is the pooled slope of the two halves' fitted curves
         * at the row centre — one angle per row, shared by both halves, parallel
         * across the keys and converging only past the innermost edge. When true the
         * per-half curve family (kind 1) is kept, so rows fan toward the pivots
         * inside the keys; the convergence rate
         * ({@code (rowFromBottom - 1.5) * 0.055 deg/mm}) is the fan the family
         * realises — top rows fan one way, bottom rows the other — rather than a
         * separate parameter, because the real solver's fan lives in the per-row b_r
         * spread, not in a per-x angle function.
         */
        void computeAxes() {
            if (!p.rowAxis) { axis = null; return; }
            axis = new double[n][];
            int groups = mode == Mode.SPLIT ? 2 : 1;
            for (int g = 0; g < groups; g++) {
                if (mode == Mode.FULL) quadraticAxes(g); else fitHalfFamily(g);
            }
            if (mode != Mode.FULL) assignFamilyAxes();
            for (int i = 0; i < n; i++) if (axis[i] == null) axis[i] = new double[]{3, rot.length > i ? Math.tan(rot[i]) : 0};
        }

        /** Fits one half's curve-family geometry and its own (uncoupled) b_r per row. */
        private void fitHalfFamily(int g) {
            boolean leftSide = mode == Mode.ONE_LEFT || (mode == Mode.SPLIT && g == 0);
            double side = leftSide ? 1 : -1;
            double xo = leftSide ? p.xMin - 1.2 : p.xMax + 1.2;
            double yF = p.yMin;
            double maxTop = -Double.MAX_VALUE, maxDx = 0;
            for (int i = 0; i < n; i++) {
                if (group[i] != g) continue;
                maxTop = Math.max(maxTop, y[i] + hmm[i] / 2);
                maxDx = Math.max(maxDx, side * (x[i] - xo) + wmm[i] / 2);
            }
            if (maxTop <= yF) return;
            // the half's pad: from the outer edge (above the keys and the toolbar) down to the
            // bottom; its reach a is the smallest that keeps every key inside
            double B = (maxTop - yF) + p.pitchY;
            double m = 0.3 * p.pitchY;
            double a = maxDx + 0.5 * p.pitchX;
            for (int i = 0; i < n; i++) {
                if (group[i] != g) continue;
                for (int cx = -1; cx <= 1; cx += 2) {
                    double dx = side * (x[i] + cx * wmm[i] / 2 - xo) + m;
                    double q = Math.min(0.97, (y[i] + hmm[i] / 2 - yF + m) / B);
                    if (dx <= 0 || q <= 0) continue;
                    a = Math.max(a, dx / Math.cbrt(1 - q * q));
                }
            }
            halfGeom[g][0] = xo;
            halfGeom[g][1] = side;
            halfGeom[g][2] = a;
            halfGeom[g][3] = yF;
            for (int r = 0; r < 4; r++) {
                List<Integer> row = rowOf(g, r);
                double num = 0, den = 0;
                for (int i : row) {
                    double t = Geo.clamp(side * (x[i] - xo) / a, 0, 0.97);
                    double e = Math.sqrt(1 - Math.pow(t, AXIS_N));
                    num += wmm[i] * (y[i] - yF) / e;
                    den += wmm[i];
                }
                if (den <= 0) continue;
                ownB[g][r] = num / den;
            }
        }

        /**
         * Couples the halves' row heights and assigns the axes. For each row the
         * height parameter is pooled across both halves (single half for ONE_*),
         * each half's own fit is clamped to pooled +/- bias at the innermost key,
         * and the axis is assigned per {@link Params#convergingRows}.
         */
        private void assignFamilyAxes() {
            int groups = mode == Mode.SPLIT ? 2 : 1;
            double yF = p.yMin;
            for (int r = 0; r < 4; r++) {
                // Pooled b_r: every key of this row on either half, each measured
                // against its own half's curve (its own t/e).
                double num = 0, den = 0;
                for (int g = 0; g < groups; g++) {
                    double xo = halfGeom[g][0], side = halfGeom[g][1], a = halfGeom[g][2];
                    if (a == 0) continue;
                    for (int i : rowOf(g, r)) {
                        double t = Geo.clamp(side * (x[i] - xo) / a, 0, 0.97);
                        double e = Math.sqrt(1 - Math.pow(t, AXIS_N));
                        num += wmm[i] * (y[i] - yF) / e;
                        den += wmm[i];
                    }
                }
                if (den <= 0) continue;
                double bShared = num / den;
                // Shared slope for the parallel (non-converging) axis: pooled mean of
                // the halves' fitted curve slopes at their row centres, capped at 20 deg.
                double slopeNum = 0, slopeDen = 0;
                double[] bCoupled = new double[2];
                double[] anchorX = new double[2];
                double[] anchorY = new double[2];
                for (int g = 0; g < groups; g++) {
                    List<Integer> row = rowOf(g, r);
                    if (row.isEmpty()) continue;
                    double xo = halfGeom[g][0], side = halfGeom[g][1], a = halfGeom[g][2];
                    if (a == 0) continue; // fitHalfFamily bailed out (degenerate half); leave kind-3 fallback
                    double bOwn = ownB[g][r];
                    double b = Double.isNaN(bOwn) ? bShared : bOwn;
                    int inner = innerKey(g, row);
                    double tInner = a == 0 ? 0 : Geo.clamp(side * (x[inner] - xo) / a, 0, 0.97);
                    double eInner = Math.sqrt(1 - Math.pow(tInner, AXIS_N));
                    double deltaB = BILATERAL_MAX_BIAS_MM / Math.max(1e-3, eInner);
                    bCoupled[g] = Geo.clamp(b, bShared - deltaB, bShared + deltaB);
                    double xc = 0, wsum = 0;
                    for (int i : row) { xc += wmm[i] * x[i]; wsum += wmm[i]; }
                    xc /= wsum;
                    anchorX[g] = xc;
                    double[] probe = new double[]{1, xo, side, a, yF, bCoupled[g]};
                    anchorY[g] = axisY(probe, xc);
                    double s = axisSlope(probe, xc);
                    slopeNum += wsum * s;
                    slopeDen += wsum;
                }
                double sharedSlope = slopeDen == 0 ? 0
                        : Geo.clamp(slopeNum / slopeDen, -Math.tan(MAX_ROTATION_RAD), Math.tan(MAX_ROTATION_RAD));
                for (int g = 0; g < groups; g++) {
                    List<Integer> row = rowOf(g, r);
                    if (row.isEmpty()) continue;
                    double xo = halfGeom[g][0], side = halfGeom[g][1], a = halfGeom[g][2];
                    if (a == 0) continue;
                    for (int i : row) {
                        if (p.convergingRows) {
                            axis[i] = new double[]{1, xo, side, a, yF, bCoupled[g]};
                        } else {
                            // One straight axis per row, one angle shared by both halves.
                            axis[i] = new double[]{4, anchorX[g], anchorY[g], sharedSlope};
                        }
                    }
                }
            }
        }

        private void quadraticAxes(int g) {
            double[][] coef = new double[4][];
            double c2sum = 0;
            int c2n = 0;
            for (int r = 0; r < 4; r++) {
                List<Integer> row = rowOf(g, r);
                if (row.size() < 3) continue;
                coef[r] = fitQuadratic(row, Double.NaN);
                c2sum += coef[r][2];
                c2n++;
            }
            double c2mean = c2n == 0 ? 0 : c2sum / c2n;
            for (int r = 0; r < 4; r++) {
                List<Integer> row = rowOf(g, r);
                if (row.isEmpty()) continue;
                // rows share most of their curvature so they read as one family
                double c2 = coef[r] != null ? 0.4 * coef[r][2] + 0.6 * c2mean : c2mean;
                double[] c = fitQuadratic(row, c2);
                for (int i : row) axis[i] = new double[]{2, c[0], c[1], c[2]};
            }
        }

        /** Weighted least-squares y = c0 + c1 x + c2 x^2 (c2 fixed if not NaN). */
        private double[] fitQuadratic(List<Integer> row, double fixedC2) {
            double xm = 0, wsum = 0;
            for (int i : row) { xm += wmm[i] * x[i]; wsum += wmm[i]; }
            xm /= wsum;
            if (!Double.isNaN(fixedC2)) {
                // a line through (x, y - c2 x^2), in centred x
                double sx = 0, sy = 0, sxx = 0, sxy = 0;
                for (int i : row) {
                    double w = wmm[i], u = x[i] - xm, v = y[i] - fixedC2 * x[i] * x[i];
                    sx += w * u; sy += w * v; sxx += w * u * u; sxy += w * u * v;
                }
                double det = wsum * sxx - sx * sx;
                double c1 = Math.abs(det) < 1e-9 ? 0 : (wsum * sxy - sx * sy) / det;
                double c0u = (sy - c1 * sx) / wsum;
                return new double[]{c0u - c1 * xm, c1, fixedC2};
            }
            double[][] A = new double[3][4];
            for (int i : row) {
                double w = wmm[i], u = x[i] - xm, v = y[i];
                double[] f = {1, u, u * u};
                for (int a = 0; a < 3; a++) {
                    for (int b = 0; b < 3; b++) A[a][b] += w * f[a] * f[b];
                    A[a][3] += w * f[a] * v;
                }
            }
            double[] sol = solve3(A);
            if (sol == null) return new double[]{y[row.get(0)], 0, 0};
            // back to plain x: y = s0 + s1 (x - xm) + s2 (x - xm)^2
            double c2 = sol[2], c1 = sol[1] - 2 * sol[2] * xm, c0 = sol[0] - sol[1] * xm + sol[2] * xm * xm;
            return new double[]{c0, c1, c2};
        }

        private double[] solve3(double[][] A) {
            for (int c = 0; c < 3; c++) {
                int piv = c;
                for (int r = c + 1; r < 3; r++) if (Math.abs(A[r][c]) > Math.abs(A[piv][c])) piv = r;
                if (Math.abs(A[piv][c]) < 1e-9) return null;
                double[] t = A[c]; A[c] = A[piv]; A[piv] = t;
                for (int r = 0; r < 3; r++) {
                    if (r == c) continue;
                    double f = A[r][c] / A[c][c];
                    for (int k = c; k < 4; k++) A[r][k] -= f * A[c][k];
                }
            }
            return new double[]{A[0][3] / A[0][0], A[1][3] / A[1][1], A[2][3] / A[2][2]};
        }

        Placed[] export() {
            Placed[] out = new Placed[n];
            for (int i = 0; i < n; i++) {
                KeySpec k = keys[i];
                out[i] = new Placed(k.slot, x[i], y[i], rot[i], wmm[i], hmm[i], k.cluster, k.row, k.gx);
            }
            return out;
        }
    }

    // ------------------------------------------------------------------ helpers

    static double axisY(double[] ax, double x) {
        if (ax[0] == 1) {
            double xo = ax[1], side = ax[2], a = ax[3], yF = ax[4], b = ax[5];
            double t = Geo.clamp(side * (x - xo) / a, 0, 0.97);
            return yF + b * Math.sqrt(1 - Math.pow(t, AXIS_N));
        }
        if (ax[0] == 2) return ax[1] + ax[2] * x + ax[3] * x * x;
        if (ax[0] == 4) return ax[2] + ax[3] * (x - ax[1]);
        return Double.NaN;
    }

    static double axisSlope(double[] ax, double x) {
        if (ax[0] == 1) {
            double xo = ax[1], side = ax[2], a = ax[3], b = ax[5];
            double t = Geo.clamp(side * (x - xo) / a, 0, 0.97);
            double e = Math.sqrt(1 - Math.pow(t, AXIS_N));
            double dEdt = -AXIS_N * Math.pow(t, AXIS_N - 1) / (2 * Math.max(1e-3, e));
            return b * dEdt * side / a;
        }
        if (ax[0] == 2) return ax[2] + 2 * ax[3] * x;
        if (ax[0] == 3) return ax[1];
        if (ax[0] == 4) return ax[3];
        return 0;
    }
}
