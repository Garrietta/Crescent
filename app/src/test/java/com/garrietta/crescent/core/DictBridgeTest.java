package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.garrietta.crescent.KeyGeometry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * The split keyboard's dictation bar (Garrett, Dec 9 10:05: "the one on the folded version is
 * nice because it follows the curvature"): one curved bar from the left half's toolbar row,
 * across the valley, into the right half's, on a strap of keyboard that joins the halves, with
 * the corners where the strap meets a half rounded off.
 */
public final class DictBridgeTest {
    private static final float DP = 2.625f;
    private static final double PPM = 16.5; // px per mm, about the Fold 8's inner screen
    private static final double BOARD_W = 132.0;
    private static final double BOARD_H = 116.0;
    private static final float STRIP_H = 46 * DP;
    private static final float BAND_H = STRIP_H - 6 * DP;
    private static final float RAD = BAND_H / 2 - 2 * DP;
    private static final float PAD = 11 * DP * 3 + 6 * DP;

    // ------------------------------------------------------------------ synthetic bands

    /** A row of five keys, 140px wide, whose tops fall by `fall` px per key towards x1. */
    private static List<float[]> row(float x0, float x1, float top, float fall) {
        List<float[]> keys = new ArrayList<>();
        float w = (x1 - x0) / 5f;
        boolean towardsRight = x1 > x0;
        for (int i = 0; i < 5; i++) {
            float a = x0 + i * w, b = a + w * 0.92f;
            float ya = top + i * fall, yb = ya + fall * 0.9f;
            float lo = Math.min(a, b), hi = Math.max(a, b);
            float yl = towardsRight ? ya : yb, yr = towardsRight ? yb : ya;
            keys.add(new float[]{lo, yl, hi, yr, hi, yr + 140, lo, yl + 140});
        }
        return keys;
    }

    private static TopBand band(List<float[]> keys, float xa, float xb, boolean right) {
        return TopBand.of(keys, xa, xb, 3 * DP, 0.35f * 140, 0.6f * 140, 3 * DP, BAND_H, 2 * DP,
                BAND_H * 0.75f, right, !right);
    }

    private static final float W = 2448f;
    private static final float LEFT_END = 880f, RIGHT_START = 1570f;

    private static TopBand leftBand() {
        return band(row(100f, LEFT_END + 20f, 980f, 12f), -PAD, LEFT_END + 26f, false);
    }

    private static TopBand rightBand() {
        return band(row(W - 100f, RIGHT_START - 20f, 980f, 12f), RIGHT_START - 26f, W + PAD, true);
    }

    @Test
    public void lineIsEachHalfsToolbarRowOutsideTheValley() {
        TopBand l = leftBand(), r = rightBand();
        float le = 0, rs = 0;
        for (float[] k : row(100f, LEFT_END + 20f, 980f, 12f)) for (int i = 0; i < k.length; i += 2) le = Math.max(le, k[i]);
        rs = W;
        for (float[] k : row(W - 100f, RIGHT_START - 20f, 980f, 12f)) for (int i = 0; i < k.length; i += 2) rs = Math.min(rs, k[i]);
        DictBridge line = DictBridge.line(l, le, r, rs, -PAD, W + PAD, 3 * DP);
        for (float x = 0; x <= le; x += 5) assertEquals("left at " + x, l.centerY(x), line.midAt(x), 0.3f);
        for (float x = rs; x <= W; x += 5) assertEquals("right at " + x, r.centerY(x), line.midAt(x), 0.3f);
    }

    @Test
    public void lineIsOneSmoothSmileAcrossTheValley() {
        TopBand l = leftBand(), r = rightBand();
        DictBridge line = DictBridge.line(l, LEFT_END, r, RIGHT_START, -PAD, W + PAD, 3 * DP);
        // no kink where the valley part takes over: the slope runs on across each join
        for (float j : new float[]{LEFT_END, RIGHT_START}) {
            float h = 3 * DP;
            float before = (line.midAt(j) - line.midAt(j - h)) / h;
            float after = (line.midAt(j + h) - line.midAt(j)) / h;
            assertEquals("slope across the join at " + j, before, after, 0.03f);
        }
        // and it keeps bending gently: no step anywhere
        float prev = Float.NaN;
        for (float x = 0; x <= W; x += 3 * DP) {
            float y = line.midAt(x);
            if (!Float.isNaN(prev)) assertTrue("step at " + x, Math.abs(y - prev) < 0.4f * 3 * DP);
            prev = y;
        }
        // both rows fall into the valley, so the bar sags there: lowest in the valley, below both joins
        float lowX = 0, low = -Float.MAX_VALUE;
        for (float x = 0; x <= W; x += 2) {
            if (line.midAt(x) > low) { low = line.midAt(x); lowX = x; }
        }
        assertTrue("lowest point " + lowX + " is in the valley", lowX > LEFT_END && lowX < RIGHT_START);
        assertTrue(low > line.midAt(LEFT_END) && low > line.midAt(RIGHT_START));
    }

    @Test
    public void strapRunsAboveAndBelowTheBar() {
        DictBridge line = DictBridge.line(leftBand(), LEFT_END, rightBand(), RIGHT_START, -PAD, W + PAD, 3 * DP);
        float[] s = line.strap(RAD + 3 * DP, RAD + 9 * DP);
        int n = s.length / 4;
        assertEquals(line.mid.length, n);
        for (int i = 0; i < n; i++) {
            float x = s[2 * i];
            int j = 2 * n - 1 - i;
            assertEquals(x, s[2 * j], 1e-3f);
            assertEquals(line.midAt(x) - RAD - 3 * DP, s[2 * i + 1], 0.01f);
            assertEquals(line.midAt(x) + RAD + 9 * DP, s[2 * j + 1], 0.01f);
        }
    }

    @Test
    public void halvesTouchingStillGiveALine() {
        DictBridge line = DictBridge.line(leftBand(), 1200f, rightBand(), 1200f, -PAD, W + PAD, 3 * DP);
        for (float x = 0; x <= W; x += 10) assertTrue(Float.isFinite(line.midAt(x)));
    }

    // ------------------------------------------------------------------ fillets

    private static double area(float[] p) {
        double a = 0;
        int n = p.length / 2;
        for (int i = 0, j = n - 1; i < n; j = i++) a += (double) p[2 * j] * p[2 * i + 1] - (double) p[2 * i] * p[2 * j + 1];
        return Math.abs(a) / 2;
    }

    @Test
    public void filletRoundsARightAngleWithTheGivenRadius() {
        float[] square = {0, 0, 100, 0, 100, 100, 0, 100};
        float[] strap = {50, 40, 300, 40, 300, 60, 50, 60};
        float r = 10f;
        List<float[]> ps = DictBridge.fillets(square, strap, r, -1e9f, 1e9f);
        assertEquals(2, ps.size());
        double want = r * r * (1 - Math.PI / 4);
        for (float[] p : ps) {
            assertEquals(want, area(p), want * 0.04);
            // the corner first, then the arc, which stays r from the centre
            float cx = p[0], cy = p[1];
            assertEquals(100f, cx, 1e-3f);
            assertTrue(cy == 40f || cy == 60f);
            double ox = 100 + r, oy = cy == 40f ? 40 - r : 60 + r;
            int onArc = 0;
            for (int i = 2; i < p.length; i += 2) {
                double d = Math.hypot(p[i] - ox, p[i + 1] - oy);
                if (Math.abs(d - r) < 0.05) onArc++;
                assertTrue("inside the circle at " + p[i] + "," + p[i + 1], d >= r - 0.05);
            }
            assertTrue(onArc >= 4);
        }
    }

    @Test
    public void noFilletWhereNothingMeetsOrTheJoinIsAlmostStraight() {
        float[] a = {0, 0, 100, 0, 100, 100, 0, 100};
        float[] apart = {200, 0, 300, 0, 300, 100, 200, 100};
        assertTrue(DictBridge.fillets(a, apart, 10f, -1e9f, 1e9f).isEmpty());
        // b's top edge crosses a's top edge at under 2 degrees
        float[] shallow = {50, 1.5f, 400, -10.7f, 400, 60, 50, 60};
        for (float[] p : DictBridge.fillets(a, shallow, 10f, -1e9f, 1e9f)) {
            assertFalse("a patch at the shallow top crossing", p[1] < 5f);
        }
        assertTrue(DictBridge.fillets(null, a, 10f, 0, 1).isEmpty());
        assertTrue(DictBridge.fillets(a, a, 0f, 0, 1).isEmpty());
    }

    @Test
    public void filletsOffTheScreenAreSkipped() {
        float[] square = {0, 0, 100, 0, 100, 100, 0, 100};
        float[] strap = {50, 40, 300, 40, 300, 60, 50, 60};
        assertTrue(DictBridge.fillets(square, strap, 10f, 0f, 99f).isEmpty());
    }

    // ------------------------------------------------------------------ the real split layout

    private static LayoutSolver.Params params() {
        LayoutSolver.Params p = new LayoutSolver.Params();
        p.pitchX = 8.6;
        p.pitchY = 8.6 * 1.16;
        p.xMin = 1.2;
        p.xMax = BOARD_W - 1.2;
        p.yMin = 2.0;
        p.yMax = 2.0 + BOARD_H * 0.5;
        p.comfortWeight = 1.0;
        p.strainWeight = 1.0;
        p.convergingRows = false;
        p.verticalCenterSpace = false;
        return p;
    }

    private static LayoutSolver.Placed[] solve(int variant) {
        ThumbProfile left = ThumbProfile.defaults(false, BOARD_W, BOARD_H);
        ThumbProfile right = ThumbProfile.defaults(true, BOARD_W, BOARD_H);
        double shift = variant == 1 ? 4.0 : variant == 2 ? -4.0 : 0.0;
        double scale = variant == 1 ? 0.9 : variant == 2 ? 1.1 : 1.0;
        left.pivotX += shift;
        right.pivotX -= shift;
        for (int i = 0; i < ThumbProfile.BINS; i++) {
            left.rOut[i] *= scale;
            right.rOut[i] *= scale;
        }
        return LayoutSolver.solve(Templates.split(), LayoutSolver.Mode.SPLIT,
                left, right, null, null, params(), null, null);
    }

    /** Everything the view builds for the split keyboard, in view px (y down). */
    private static final class Board {
        final float w, h;
        final Map<Integer, List<float[]>> quads = new HashMap<>(); // cluster -> key outlines
        final TopBand[] bands = new TopBand[2];
        final float[] rowEnd = new float[2];
        final float[][] wedges = new float[2][];
        DictBridge line;

        Board(LayoutSolver.Placed[] solved) {
            double topMm = -Double.MAX_VALUE;
            for (LayoutSolver.Placed q : solved) topMm = Math.max(topMm, q.y + q.h / 2);
            final double viewTop = topMm + (STRIP_H + 14 * DP) / PPM;
            w = (float) (BOARD_W * PPM);
            h = (float) (viewTop * PPM);
            Map<Integer, Integer> topRow = new HashMap<>();
            Map<Integer, Map<Integer, float[]>> innerByRow = new HashMap<>();
            for (LayoutSolver.Placed q : solved) {
                topRow.merge(q.cluster, q.row, Math::min);
            }
            List<float[]> all = new ArrayList<>();
            for (LayoutSolver.Placed q : solved) {
                List<double[]> c = KeyGeometry.Companion.capQuadMm(q); // BL / BR / TR / TL
                float[] p = new float[8];
                for (int i = 0; i < 4; i++) {
                    p[2 * i] = (float) (c.get(i)[0] * PPM);
                    p[2 * i + 1] = (float) ((viewTop - c.get(i)[1]) * PPM);
                }
                all.add(p);
                if (q.row == topRow.get(q.cluster)) quads.computeIfAbsent(q.cluster, k -> new ArrayList<>()).add(p);
                boolean right = q.cluster == 1;
                float[] corner = right ? new float[]{p[6], p[7]} : new float[]{p[4], p[5]}; // TL / TR
                Map<Integer, float[]> rows = innerByRow.computeIfAbsent(q.cluster, k -> new HashMap<>());
                float[] cur = rows.get(q.row);
                if (cur == null || (right ? corner[0] < cur[0] : corner[0] > cur[0])) rows.put(q.row, corner);
            }
            allKeys = all;
            float inner = (float) (1.6 * PPM);
            for (int g = 0; g < 2; g++) {
                List<float[]> polys = quads.get(g);
                float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
                float[] widths = new float[polys.size()];
                int wi = 0;
                for (float[] p : polys) {
                    float a = Float.MAX_VALUE, b = -Float.MAX_VALUE;
                    for (int i = 0; i < p.length; i += 2) { a = Math.min(a, p[i]); b = Math.max(b, p[i]); }
                    lo = Math.min(lo, a);
                    hi = Math.max(hi, b);
                    widths[wi++] = b - a;
                }
                Arrays.sort(widths);
                float kw = widths[widths.length / 2];
                boolean right = g == 1;
                bands[g] = TopBand.of(polys, right ? lo - inner : -PAD, right ? w + PAD : hi + inner,
                        3 * DP, 0.35f * kw, 0.6f * kw, 3 * DP, BAND_H, 2 * DP, BAND_H * 0.75f, right, !right);
                rowEnd[g] = right ? lo : hi;
                // the pad curve, anchored as the view anchors it
                float outer = right ? w : 0f;
                float bw = BAND_H * 1.05f;
                float bx0 = right ? w - 2 * DP - 3 * bw : 2 * DP + bw;
                float bcy = bands[g].centerY(bx0 + bw / 2);
                List<Double> ax = new ArrayList<>(), ay = new ArrayList<>();
                ax.add((double) outer);
                ay.add((double) bands[g].edgeY(outer));
                ax.add((double) (right ? bx0 : bx0 + bw));
                ay.add((double) (bcy - BAND_H / 2));
                List<Integer> rows = new ArrayList<>(innerByRow.get(g).keySet());
                rows.sort(Integer::compareTo);
                for (int row : rows) {
                    float[] c = innerByRow.get(g).get(row);
                    ax.add((double) c[0]);
                    ay.add((double) c[1]);
                }
                ax.add(ax.get(ax.size() - 1));
                ay.add((double) h);
                double[] axa = new double[ax.size()], aya = new double[ay.size()];
                for (int i = 0; i < axa.length; i++) { axa[i] = ax.get(i); aya[i] = ay.get(i); }
                double[] wd = PadArc.wedge(right, w, h, PAD, axa, aya, 2.5 * DP);
                assertNotNull(wd);
                wedges[g] = new float[wd.length];
                for (int i = 0; i < wd.length; i++) wedges[g][i] = (float) wd[i];
            }
            line = DictBridge.line(bands[0], rowEnd[0], bands[1], rowEnd[1], -PAD, w + PAD, 3 * DP);
        }

        List<float[]> allKeys;
    }

    @Test
    public void realLayoutBarClearsEveryKey() {
        for (int v = 0; v < 3; v++) {
            Board b = new Board(solve(v));
            float l = 10 * DP, r = b.w - 2 * DP - 3 * BAND_H * 1.05f - 8 * DP;
            for (float[] k : b.allKeys) {
                for (int i = 0; i < k.length; i += 2) {
                    float x = k[i];
                    if (x < l || x > r) continue;
                    float bottom = b.line.midAt(x) + RAD;
                    assertTrue("variant " + v + ": the bar reaches a key at " + x + " (" + bottom + " vs " + k[i + 1] + ")",
                            bottom <= k[i + 1] - 3 * DP);
                }
            }
        }
    }

    @Test
    public void realLayoutBarSitsInBothToolbarRowsAndCrossesTheValleySmoothly() {
        for (int v = 0; v < 3; v++) {
            Board b = new Board(solve(v));
            // at the corner buttons' places the bar is exactly on the toolbar row
            float bw = BAND_H * 1.05f;
            float xr = b.w - 2 * DP - 2.5f * bw; // the ✕ button's centre
            assertEquals(b.bands[1].centerY(xr), b.line.midAt(xr), 0.5f);
            assertEquals(b.bands[0].centerY(10 * DP), b.line.midAt(10 * DP), 0.5f);
            // across the valley it stays between its two ends, give or take what the end slopes allow
            float le = b.rowEnd[0], rs = b.rowEnd[1], gap = rs - le;
            float yl = b.line.midAt(le), yr = b.line.midAt(rs);
            float slack = 0.6f * gap / 4 + 1;
            float h = 3 * DP;
            for (float x = le; x <= rs; x += h) {
                float y = b.line.midAt(x);
                assertTrue("variant " + v + " at " + x, y >= Math.min(yl, yr) - slack && y <= Math.max(yl, yr) + slack);
                // and bends gently (no corner): the slope changes little from one step to the next
                float d2 = b.line.midAt(x + h) - 2 * y + b.line.midAt(x - h);
                assertTrue("variant " + v + ": a corner at " + x, Math.abs(d2) < 0.05f * h);
            }
        }
    }

    @Test
    public void realLayoutStrapStartsInsideBothHalvesAndTheArchIsRounded() {
        for (int v = 0; v < 3; v++) {
            Board b = new Board(solve(v));
            float[] strap = b.line.strap(RAD + 3 * DP, RAD + 9 * DP);
            // at each screen edge the strap's top is inside the half: it never pokes above the keyboard there
            for (int g = 0; g < 2; g++) {
                float x = g == 0 ? 2f : b.w - 2f;
                float top = b.line.midAt(x) - RAD - 3 * DP;
                assertTrue("variant " + v + " half " + g, DictBridge.insidePoly(b.wedges[g], x, top + 0.5f));
            }
            for (int g = 0; g < 2; g++) {
                List<float[]> ps = DictBridge.fillets(b.wedges[g], strap, 24 * DP, 1f, b.w - 1f);
                int arches = 0;
                for (float[] p : ps) {
                    // every patch fills empty space: its middle is outside the half and the strap
                    double cx = 0, cy = 0;
                    for (int i = 0; i < p.length; i += 2) { cx += p[i]; cy += p[i + 1]; }
                    cx /= p.length / 2.0;
                    cy /= p.length / 2.0;
                    assertFalse(DictBridge.insidePoly(b.wedges[g], cx, cy));
                    assertFalse(DictBridge.insidePoly(strap, cx, cy));
                    // the arch's corner: under the bar, in the valley
                    boolean valley = g == 0 ? p[0] > b.rowEnd[0] : p[0] < b.rowEnd[1];
                    if (valley && p[1] > b.line.midAt(p[0])) {
                        arches++;
                        assertTrue("variant " + v + ": a real rounding", area(p) > 20 * DP * DP);
                    }
                }
                assertEquals("variant " + v + " half " + g + ": one rounded corner under the bar", 1, arches);
            }
        }
    }
}
