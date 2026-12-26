package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.junit.Test;

/**
 * Key shapes fitted to the taps (Garrett, Dec 9): keys reshape only where the evidence says
 * so, a key grows over where its taps land and its neighbour gives way, the gaps stay even,
 * no key is ever squeezed out, and the outlines are smooth.
 */
public final class KeyFitTest {
    private static final double P = 8.6, H = 10.0, GAP = 0.476;

    /** A right-half bottom row: space (1.85 keys), period, Enter, plus a letter row above. */
    private static LayoutSolver.Placed[] row() {
        return new LayoutSolver.Placed[]{
                new LayoutSolver.Placed("sp", 100, 10, 0.05, 1.85 * P, H, 1, 3, 0.9),
                new LayoutSolver.Placed("per", 100 + 1.425 * P * Math.cos(0.05), 10 + 1.425 * P * Math.sin(0.05), 0.05, P, H, 1, 3, 2.3),
                new LayoutSolver.Placed("ent", 100 + 2.75 * P * Math.cos(0.05), 10 + 2.75 * P * Math.sin(0.05), 0.05, 1.65 * P, H, 1, 3, 3.7),
                new LayoutSolver.Placed("v", 96, 10 + H, 0.05, P, H, 1, 2, 0.5),
                new LayoutSolver.Placed("b", 96 + P, 10 + H, 0.05, P, H, 1, 2, 1.5),
                new LayoutSolver.Placed("n", 96 + 2 * P, 10 + H, 0.05, P, H, 1, 2, 2.5),
        };
    }

    private static Map<String, Double> freq() {
        Map<String, Double> f = new HashMap<>();
        f.put("sp", 2.2); f.put("per", 0.9); f.put("ent", 0.6); f.put("v", 0.6); f.put("b", 0.8); f.put("n", 2.0);
        return f;
    }

    /** n taps meant for `k`, around the point (u, v) of its own frame. */
    private static double[] cloud(int n, double u, double v, double sd, long seed) {
        Random r = new Random(seed);
        double[] out = new double[2 * n];
        for (int i = 0; i < n; i++) {
            out[2 * i] = u + sd * r.nextGaussian();
            out[2 * i + 1] = v + sd * r.nextGaussian();
        }
        return out;
    }

    private static boolean inside(double[] poly, double x, double y) {
        return TouchDecoder.depth(poly, x, y, 1) > 0;
    }

    @Test
    public void noTapsNoNewShapes() {
        assertTrue(KeyFit.fit(row(), new HashMap<>(), freq(), true, GAP, P).shapes.isEmpty());
        // taps right where every key already is: still nothing to reshape
        Map<String, double[]> s = new HashMap<>();
        for (LayoutSolver.Placed k : row()) s.put(k.slot, cloud(12, 0, 0, 1.2, k.slot.hashCode()));
        KeyFit.Result r = KeyFit.fit(row(), s, freq(), true, GAP, P);
        assertTrue("reshaped " + r.change, r.shapes.isEmpty());
        assertTrue(r.cells.isEmpty());
    }

    @Test
    public void spaceGrowsOverWhereItsTapsLandAndThePeriodGivesWay() {
        LayoutSolver.Placed[] keys = row();
        // right-thumb spaces landing on the period's left part (Garrett's "me.know")
        double onPeriod = 1.425 * P - 0.5 * P + 1.5;
        Map<String, double[]> s = new HashMap<>();
        s.put("sp", cloud(18, onPeriod, 0, 1.4, 3));
        KeyFit.Result r = KeyFit.fit(keys, s, freq(), true, GAP, P);
        assertTrue(r.shapes.containsKey("sp"));
        assertTrue(r.shapes.containsKey("per"));
        assertTrue("space grew " + r.change.get("sp"), r.change.get("sp") > 0.03);
        assertTrue("period shrank " + r.change.get("per"), r.change.get("per") < -0.03);
        // where those taps landed now belongs to the space
        double[] mid = KeyFit.toWorld(keys[0], onPeriod, 0);
        assertTrue(inside(r.shapes.get("sp"), mid[0], mid[1]));
        assertFalse(inside(r.shapes.get("per"), mid[0], mid[1]));
        // the period keeps its middle: its centre is still its own, with room for the label
        assertTrue(inside(r.shapes.get("per"), keys[1].x, keys[1].y));
        assertNotNull(r.anchors.get("per"));
        assertTrue(inside(r.shapes.get("per"), r.anchors.get("per")[0], r.anchors.get("per")[1]));
        // Enter and the letters keep their ground: drawn in the same style, but no bigger or smaller
        for (String k : new String[]{"ent", "b"}) {
            if (r.change.containsKey(k)) assertEquals(k + " changed", 0, r.change.get(k), 0.02);
        }
    }

    @Test
    public void reshapedNeighboursKeepAnEvenGapAndNeverOverlap() {
        LayoutSolver.Placed[] keys = row();
        Map<String, double[]> s = new HashMap<>();
        s.put("sp", cloud(18, 1.425 * P - 0.5 * P + 1.5, 0, 1.4, 3));
        KeyFit.Result r = KeyFit.fit(keys, s, freq(), true, GAP, P);
        double[] a = r.shapes.get("sp"), b = r.shapes.get("per");
        // no vertex of one inside the other
        for (int i = 0; i < a.length; i += 2) assertFalse(inside(b, a[i], a[i + 1]));
        for (int i = 0; i < b.length; i += 2) assertFalse(inside(a, b[i], b[i + 1]));
        // the gap between them is the usual two keycap gaps, give or take a raster cell
        double min = Double.MAX_VALUE;
        for (int i = 0; i < a.length; i += 2) {
            for (int j = 0; j < b.length; j += 2) {
                int jn = (j + 2) % b.length;
                min = Math.min(min, segDist(a[i], a[i + 1], b[j], b[j + 1], b[jn], b[jn + 1]));
            }
        }
        assertEquals(2 * GAP, min, 0.25);
    }

    @Test
    public void outlinesAreSmooth() {
        Map<String, double[]> s = new HashMap<>();
        s.put("sp", cloud(18, 1.425 * P - 0.5 * P + 1.5, 0, 1.4, 3));
        KeyFit.Result r = KeyFit.fit(row(), s, freq(), true, GAP, P);
        for (Map.Entry<String, double[]> e : r.shapes.entrySet()) {
            double[] p = e.getValue();
            int n = p.length / 2;
            assertTrue(n >= 12);
            double total = 0, worst = 0;
            for (int i = 0; i < n; i++) {
                int a = (i + n - 1) % n, c = (i + 1) % n;
                double h1 = Math.atan2(p[2 * i + 1] - p[2 * a + 1], p[2 * i] - p[2 * a]);
                double h2 = Math.atan2(p[2 * c + 1] - p[2 * i + 1], p[2 * c] - p[2 * i]);
                double t = h2 - h1;
                while (t > Math.PI) t -= 2 * Math.PI;
                while (t < -Math.PI) t += 2 * Math.PI;
                total += t;
                worst = Math.max(worst, Math.abs(t));
            }
            // one loop (turns once round) with no sharp kinks
            assertEquals(e.getKey(), 2 * Math.PI, Math.abs(total), 0.05);
            assertTrue(e.getKey() + " kink " + Math.toDegrees(worst), worst < Math.toRadians(50));
        }
    }

    @Test
    public void aFewTapsAreNotEnough() {
        Map<String, double[]> s = new HashMap<>();
        s.put("sp", cloud(2, 1.425 * P - 0.5 * P + 1.5, 0, 1.4, 3));
        assertTrue(KeyFit.fit(row(), s, freq(), true, GAP, P).shapes.isEmpty());
    }

    @Test
    public void localFrameRoundTrips() {
        LayoutSolver.Placed k = row()[1];
        double[] uv = KeyFit.toLocal(k, 130, 12);
        double[] xy = KeyFit.toWorld(k, uv[0], uv[1]);
        assertEquals(130, xy[0], 1e-9);
        assertEquals(12, xy[1], 1e-9);
    }

    private static double segDist(double px, double py, double ax, double ay, double bx, double by) {
        double ex = bx - ax, ey = by - ay, l2 = ex * ex + ey * ey;
        double t = l2 < 1e-12 ? 0 : Math.max(0, Math.min(1, ((px - ax) * ex + (py - ay) * ey) / l2));
        return Math.hypot(ax + t * ex - px, ay + t * ey - py);
    }

    @Test
    public void curvatureSmoothingIronsRipplesAndKeepsTheShape() {
        // a 4 mm circle with a fine ripple on it
        int n = 400;
        double[] wavy = new double[2 * n];
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n, r = 4 + 0.12 * Math.sin(24 * a);
            wavy[2 * i] = 50 + r * Math.cos(a);
            wavy[2 * i + 1] = 20 + r * Math.sin(a);
        }
        double[] sm = KeyFit.smoothCurvature(wavy, 0.1, KeyFit.CURVE_SMOOTH);
        double lo = Double.MAX_VALUE, hi = 0, cx = 0, cy = 0;
        int m = sm.length / 2;
        for (int i = 0; i < m; i++) { cx += sm[2 * i]; cy += sm[2 * i + 1]; }
        cx /= m; cy /= m;
        for (int i = 0; i < m; i++) {
            double r = Math.hypot(sm[2 * i] - 50, sm[2 * i + 1] - 20);
            lo = Math.min(lo, r);
            hi = Math.max(hi, r);
        }
        assertTrue("ripple left: " + (hi - lo), hi - lo < 0.08);
        assertEquals(50, cx, 0.05);
        assertEquals(20, cy, 0.05);
        assertEquals(KeyFit.area(wavy), KeyFit.area(sm), 0.02 * KeyFit.area(wavy));
        // a big lobe is shape, not ripple: it survives
        double[] lobe = new double[2 * n];
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n, r = 4 + 1.5 * Math.exp(-Math.pow((a - Math.PI) / 0.6, 2));
            lobe[2 * i] = r * Math.cos(a);
            lobe[2 * i + 1] = r * Math.sin(a);
        }
        double[] ls = KeyFit.smoothCurvature(lobe, 0.1, KeyFit.CURVE_SMOOTH);
        double minX = 0;
        for (int i = 0; i < ls.length; i += 2) minX = Math.min(minX, ls[i]);
        assertTrue("lobe reach " + minX, minX < -5.0);
    }

    @Test
    public void aWholeReshapedHalfNeverOverlapsAndLabelsFitInside() {
        // a 3 x 5 block of keys, every key with its own off-centre tap cloud
        java.util.List<LayoutSolver.Placed> ks = new java.util.ArrayList<>();
        Map<String, double[]> s = new HashMap<>();
        Map<String, Double> f = new HashMap<>();
        Random rnd = new Random(11);
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 5; c++) {
                String slot = "k" + r + c;
                ks.add(new LayoutSolver.Placed(slot, 20 + c * P + r * P / 2, 40 - r * H, 0.04 * c, P, H, 0, r, c));
                f.put(slot, 1.0);
                s.put(slot, cloud(40, rnd.nextGaussian() * 1.5, rnd.nextGaussian() * 1.2, 1.2 + rnd.nextDouble(), rnd.nextLong()));
            }
        }
        LayoutSolver.Placed[] keys = ks.toArray(new LayoutSolver.Placed[0]);
        KeyFit.Result r = KeyFit.fit(keys, s, f, false, GAP, P);
        assertTrue(r.shapes.size() >= 10);
        java.util.List<String> slots = new java.util.ArrayList<>(r.shapes.keySet());
        for (String a : slots) {
            double[] pa = r.shapes.get(a);
            double[] an = r.anchors.get(a);
            assertEquals("anchor carries its room", 3, an.length);
            assertTrue(an[2] > 1.0);
            assertTrue("label inside " + a, inside(pa, an[0], an[1]));
            for (String b : slots) {
                if (a.equals(b)) continue;
                double[] pb = r.shapes.get(b);
                for (int i = 0; i < pa.length; i += 2) assertFalse(a + " overlaps " + b, inside(pb, pa[i], pa[i + 1]));
            }
        }
    }

    /** A word typed on another layout, learned here by builds before 46: its taps are nowhere near the others. */
    @Test
    public void tapsFromAnotherLayoutDontShapeAKey() {
        LayoutSolver.Placed[] keys = row();
        double[] here = cloud(20, 0, 0, 0.9, 5), there = cloud(6, 1.6 * P, 0.4 * H, 0.9, 6);
        double[] both = java.util.Arrays.copyOf(here, here.length + there.length);
        System.arraycopy(there, 0, both, here.length, there.length);
        assertEquals("only the strays go", here.length, KeyFit.withoutStrays(both, P, H).length);
        Map<String, double[]> s = new HashMap<>();
        s.put("n", both);
        KeyFit.Result r = KeyFit.fit(keys, s, freq(), true, GAP, P);
        LayoutSolver.Placed n = keys[5], drawn = KeyFit.effective(keys, r, GAP)[5];
        assertTrue("it keeps its size: " + drawn.w / n.w, drawn.w < 1.12 * n.w);
        // two thumbs on one long space bar are not strays
        double[] left = cloud(12, -0.3 * 28, 0, 1, 7), right = cloud(9, 0.3 * 28, 0, 1, 8), bar = java.util.Arrays.copyOf(left, left.length + right.length);
        System.arraycopy(right, 0, bar, left.length, right.length);
        assertEquals(bar.length, KeyFit.withoutStrays(bar, 28, H).length);
    }

    @Test
    public void noKeyIsDrawnOutOfAllProportion() {
        LayoutSolver.Placed[] keys = row();
        Map<String, double[]> s = new HashMap<>();
        s.put("n", cloud(60, 0.8 * P, 0, 3.5, 9));
        LayoutSolver.Placed drawn = KeyFit.effective(keys, KeyFit.fit(keys, s, freq(), true, GAP, P), GAP)[5];
        assertTrue(drawn.w <= KeyFit.WIDEST * P + 1e-9);
        assertTrue(drawn.h <= KeyFit.TALLEST * H + 1e-9);
    }
}
