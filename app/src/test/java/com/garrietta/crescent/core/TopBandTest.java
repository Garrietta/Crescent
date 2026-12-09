package com.garrietta.crescent.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/**
 * Build 16: the keyboard's top edge is a toolbar band riding on the top row of keys (TopBand,
 * used by KeyboardView). Layouts are solved with the real solver for the unfolded split board and
 * the folded board, and the keys turned into keycap outlines in view pixels the way the view does.
 */
public class TopBandTest {

    // view constants (KeyboardView): stripH 46dp, band = stripH - 6dp, lift 3dp, margin 2dp
    private static final float DENSITY = 2.6f;
    private static final float BAND = 40 * DENSITY, LIFT = 3 * DENSITY, MARGIN = 2 * DENSITY, STEP = 3 * DENSITY;

    private static final class Board {
        final List<float[]> polys = new ArrayList<>();
        final List<LayoutSolver.Placed> keys = new ArrayList<>();
        float width;
    }

    private static Board board(boolean split) {
        double w = split ? 150 : 65, h = split ? 116 : 152, ppm = split ? 14.6 : 16.6;
        LayoutSolver.Mode mode = split ? LayoutSolver.Mode.SPLIT : LayoutSolver.Mode.FULL;
        double px = split ? Math.min(8.6, (w - 2.4 - 12) / 13.0) : Math.min(7.4, (w - 2.4) / 10.15);
        double py = Math.min(px * (split ? 1.16 : 1.34), h * (h > w ? 0.40 : 0.50) / 4.35);
        LayoutSolver.Params p = new LayoutSolver.Params();
        p.pitchX = px;
        p.pitchY = py;
        p.xMin = 1.2;
        p.xMax = w - 1.2;
        p.yMin = 4;
        p.yMax = 4 + h * (h > w ? 0.40 : 0.50);
        LayoutSolver.Placed[] lay = LayoutSolver.solve(Templates.forMode(mode), mode,
                ThumbProfile.defaults(false, w, h), ThumbProfile.defaults(true, w, h), null, null, p, null, null);
        double viewH = 60 * DENSITY + LayoutSolver.topEdge(lay) * ppm;
        Board b = new Board();
        b.width = (float) (w * ppm);
        for (LayoutSolver.Placed q : lay) {
            double g = Math.min(3 * DENSITY, 0.06 * q.h * ppm);
            double hw = q.w * ppm / 2 - g, hh = q.h * ppm / 2 - g;
            double cx = q.x * ppm, cy = viewH - q.y * ppm;
            double c = Math.cos(-q.rot), s = Math.sin(-q.rot);
            double[][] loc = {{-hw, -hh}, {hw, -hh}, {hw, hh}, {-hw, hh}};
            float[] poly = new float[8];
            for (int i = 0; i < 4; i++) {
                poly[2 * i] = (float) (cx + loc[i][0] * c - loc[i][1] * s);
                poly[2 * i + 1] = (float) (cy + loc[i][0] * s + loc[i][1] * c);
            }
            b.polys.add(poly);
            b.keys.add(q);
        }
        return b;
    }

    private static List<float[]> topRow(Board b, int cluster) {
        List<float[]> out = new ArrayList<>();
        for (int i = 0; i < b.keys.size(); i++) {
            LayoutSolver.Placed q = b.keys.get(i);
            if (q.row == 0 && (cluster < 0 || q.cluster == cluster)) out.add(b.polys.get(i));
        }
        return out;
    }

    private static float keyWidth(List<float[]> row) {
        return Math.abs(row.get(0)[2] - row.get(0)[0]);
    }

    private static float[] span(List<float[]> polys) {
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (float[] p : polys) for (int i = 0; i < p.length; i += 2) {
            lo = Math.min(lo, p[i]);
            hi = Math.max(hi, p[i]);
        }
        return new float[]{lo, hi};
    }

    private static TopBand band(List<float[]> row, float xa, float xb, boolean start, boolean end) {
        float kw = keyWidth(row);
        return TopBand.of(row, xa, xb, STEP, 0.35f * kw, 0.6f * kw, LIFT, BAND, MARGIN, BAND * 0.75f, start, end);
    }

    private static List<TopBand> bands(Board b, boolean split) {
        List<TopBand> out = new ArrayList<>();
        float pad = 39 * DENSITY;
        if (!split) {
            out.add(band(topRow(b, -1), -pad, b.width + pad, false, false));
        } else {
            List<float[]> l = topRow(b, 0), r = topRow(b, 1);
            out.add(band(l, -pad, span(l)[1] + 23, false, true));
            out.add(band(r, span(r)[0] - 23, b.width + pad, true, false));
        }
        return out;
    }

    /** The band sits on the keys: never into them, and never floating far above them. */
    @Test
    public void bandFollowsTheTopRowWithoutTouchingIt() {
        for (boolean split : new boolean[]{true, false}) {
            Board b = board(split);
            List<TopBand> bs = bands(b, split);
            for (int g = 0; g < bs.size(); g++) {
                TopBand t = bs.get(g);
                List<float[]> row = topRow(b, split ? g : -1);
                float kh = Math.abs(row.get(0)[7] - row.get(0)[1]);
                float[] sp = span(row);
                int n = (int) ((sp[1] - sp[0]) / STEP);
                float[] raw = TopBand.contour(row, sp[0], STEP, n + 1);
                for (int i = 0; i <= n; i++) {
                    if (Float.isNaN(raw[i])) continue;
                    float x = sp[0] + i * STEP, k = t.keyTopAt(x);
                    // (between its own samples the line is straight, so allow it a pixel at a key's corner)
                    assertTrue("band dips into a key at x=" + x + " split=" + split, k <= raw[i] + 1f);
                    // the top of the keys around x (a sample can land right on a key's side)
                    float near = raw[i];
                    for (int j = Math.max(0, i - 2); j <= Math.min(n, i + 2); j++) if (!Float.isNaN(raw[j])) near = Math.min(near, raw[j]);
                    assertTrue("band floats " + (near - k) + "px above the keys at x=" + x, near - k < 0.25f * kh);
                }
            }
        }
    }

    /** Smooth: no kinks along the top edge, rounded ends included. */
    @Test
    public void topEdgeHasNoKinks() {
        for (boolean split : new boolean[]{true, false}) {
            for (TopBand t : bands(board(split), split)) {
                float[] p = t.topLine();
                double worst = 0;
                for (int i = 2; i + 3 < p.length; i += 2) {
                    double a1 = Math.atan2(p[i + 1] - p[i - 1], p[i] - p[i - 2]);
                    double a2 = Math.atan2(p[i + 3] - p[i + 1], p[i + 2] - p[i]);
                    double d = Math.abs(Math.atan2(Math.sin(a2 - a1), Math.cos(a2 - a1)));
                    worst = Math.max(worst, Math.toDegrees(d));
                }
                assertTrue("top edge turns " + worst + " deg in one step", worst <= 15);
            }
        }
    }

    /** Folded: the whole keyboard is under the top edge, and the toolbar row is above every key. */
    @Test
    public void foldedTopCoversEveryKey() {
        Board b = board(false);
        TopBand t = bands(b, false).get(0);
        float[] body = t.below(-100, b.width + 100, 10_000);
        assertFalse(selfIntersects(body));
        for (float[] k : b.polys) {
            for (int i = 0; i < k.length; i += 2) {
                assertTrue("key corner outside the background", TopBand.inside(body, k[i], k[i + 1] - 0.5f));
                assertTrue("toolbar row overlaps a key", t.rowTop(k[i]) + BAND <= k[i + 1] + 0.01f);
            }
        }
    }

    /** Split: the band's inner end comes down onto the pad's edge, in place and in direction. */
    @Test
    public void shoulderLandsOnThePadEdge() {
        Board b = board(true);
        List<float[]> row = topRow(b, 0);
        float[] sp = span(row);
        TopBand t = band(row, -100, sp[1] + 23, false, true);
        float kh = Math.abs(row.get(0)[7] - row.get(0)[1]);
        float y = t.keyTopAt(sp[1]) + 0.35f * kh;
        // a pad whose inner edge wanders, like the real one hugging staggered rows
        List<float[]> pts = new ArrayList<>();
        pts.add(new float[]{-50, 3000});
        pts.add(new float[]{-50, t.edgeY(0) - 200});
        for (float yy = t.edgeY(0) - 200; yy <= 3000; yy += 6) {
            pts.add(new float[]{(float) (sp[1] + 20 + 9 * Math.sin(yy / 23.0)), yy});
        }
        float[] pad = new float[pts.size() * 2];
        for (int i = 0; i < pts.size(); i++) {
            pad[2 * i] = pts.get(i)[0];
            pad[2 * i + 1] = pts.get(i)[1];
        }
        TopBand landed = t.landOn(pad, y, 0.55f * (y - t.edgeY(sp[1])));
        assertTrue(landed.landing != null);
        float[] top = landed.topLine();
        float ex = top[top.length - 2], ey = top[top.length - 1];
        assertTrue("shoulder ends off the pad edge", Math.abs(ex - TopBand.edgeX(pad, y, true)) < 0.01f && Math.abs(ey - y) < 0.01f);
        // arriving along the pad's edge
        double arrive = Math.atan2(ey - top[top.length - 3], ex - top[top.length - 4]);
        double edge = Math.atan2(1, (TopBand.edgeX(pad, y + 1, true) - TopBand.edgeX(pad, y - 1, true)) / 2);
        assertTrue("shoulder meets the pad edge at an angle", Math.toDegrees(Math.abs(arrive - edge)) < 6);
        assertFalse(selfIntersects(landed.outline(4 * DENSITY)));
        assertFalse(selfIntersects(landed.below(-100, b.width + 100, 10_000)));
    }

    private static boolean selfIntersects(float[] p) {
        int n = p.length / 2;
        for (int i = 0; i < n; i++) {
            for (int j = i + 2; j < n; j++) {
                if (i == 0 && j == n - 1) continue;
                if (cross(p, i, (i + 1) % n, j, (j + 1) % n)) return true;
            }
        }
        return false;
    }

    private static boolean cross(float[] p, int a, int b, int c, int d) {
        double d1 = o(p, c, d, a), d2 = o(p, c, d, b), d3 = o(p, a, b, c), d4 = o(p, a, b, d);
        return ((d1 > 1e-6 && d2 < -1e-6) || (d1 < -1e-6 && d2 > 1e-6)) && ((d3 > 1e-6 && d4 < -1e-6) || (d3 < -1e-6 && d4 > 1e-6));
    }

    private static double o(float[] p, int a, int b, int c) {
        return (p[2 * b] - p[2 * a]) * (double) (p[2 * c + 1] - p[2 * a + 1]) - (p[2 * b + 1] - p[2 * a + 1]) * (double) (p[2 * c] - p[2 * a]);
    }
}
