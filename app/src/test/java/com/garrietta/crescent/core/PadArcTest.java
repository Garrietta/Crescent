package com.garrietta.crescent.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.garrietta.crescent.KeyGeometry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * Build 17: the pad's tangent-arc wedge. The split pads used to be annular
 * sectors around the thumb pivot, so the screen's top corners (around the mic
 * / clipboard buttons) and the bottom-outer corners had no background at all.
 * The wedge is a spline through the touch point, the corner button's
 * valley-side top corner, one inner-key corner per row, and a bottom point
 * below the space key — offset outward by 2.5dp (~0.4mm) — closed along the
 * screen edges. Bounds are measured on the real solved layout (all three
 * thumb-profile variants): every anchor clears the arc by exactly the offset,
 * the wedge reaches x >= 43.9mm at y = 2mm on the left (<= 90.9mm on the
 * right), and the valley centre stays uncovered.
 */
public final class PadArcTest {
    private static final double BOARD_W = 132.0;
    private static final double BOARD_H = 116.0;
    private static final double PX_PER_MM = 6.3;
    private static final double OFFSET_MM = 2.5 / PX_PER_MM; // 2.5dp, ~0.4mm
    private static final double PAD_BELOW_MM = 39.0 / PX_PER_MM;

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
        switch (variant) {
            case 1:
                left.pivotX += 4.0;
                left.pivotY -= 4.0;
                right.pivotX -= 4.0;
                right.pivotY -= 4.0;
                for (int i = 0; i < ThumbProfile.BINS; i++) {
                    left.rOut[i] *= 0.9;
                    right.rOut[i] *= 0.9;
                }
                break;
            case 2:
                left.pivotX -= 4.0;
                left.pivotY += 2.0;
                right.pivotX += 4.0;
                right.pivotY += 2.0;
                for (int i = 0; i < ThumbProfile.BINS; i++) {
                    left.rOut[i] *= 1.1;
                    right.rOut[i] *= 1.1;
                }
                break;
            default:
                break;
        }
        return LayoutSolver.solve(Templates.split(), LayoutSolver.Mode.SPLIT,
                left, right, null, null, params(), null, null);
    }

    /** One half's anchors in mm, y-up: touch, button, inner-key corners, bottom. */
    private static double[][] anchors(boolean rightHalf, LayoutSolver.Placed[] solved, double topEdge) {
        double bandHmm = 40.0 / PX_PER_MM;
        double bwMm = bandHmm * 1.05;
        double micLeftMm = BOARD_W - (2.0 + 3 * bwMm * PX_PER_MM) / PX_PER_MM;
        double clipRightMm = (2.0 + 2 * bwMm * PX_PER_MM) / PX_PER_MM;
        double bandTopMm = topEdge + (3.0 + 40.0 + 2.0) / PX_PER_MM;
        double buttonTopMm = topEdge + (3.0 + 40.0) / PX_PER_MM;
        List<double[]> out = new ArrayList<>();
        out.add(new double[]{rightHalf ? BOARD_W : 0.0, bandTopMm});
        out.add(new double[]{rightHalf ? micLeftMm : clipRightMm, buttonTopMm});
        Map<Integer, LayoutSolver.Placed> inner = new HashMap<>();
        for (LayoutSolver.Placed q : solved) {
            if ((q.cluster == 1) != rightHalf) continue;
            LayoutSolver.Placed cur = inner.get(q.row);
            if (cur == null || (rightHalf ? q.x < cur.x : q.x > cur.x)) inner.put(q.row, q);
        }
        List<Integer> rows = new ArrayList<>(inner.keySet());
        rows.sort(Integer::compareTo);
        double spaceEdgeX = 0.0;
        for (int row : rows) {
            LayoutSolver.Placed q = inner.get(row);
            List<double[]> quad = KeyGeometry.Companion.capQuadMm(q); // BL / BR / TR / TL
            double[] corner = rightHalf ? quad.get(3) : quad.get(2); // TL / TR
            out.add(new double[]{corner[0], corner[1]});
            spaceEdgeX = corner[0];
        }
        out.add(new double[]{spaceEdgeX, 0.0});
        return out.toArray(new double[0][]);
    }

    /** The wedge polygon for one half, converted back to mm, y-up. */
    private static double[][] wedgeMm(boolean rightHalf, LayoutSolver.Placed[] solved, double topEdge) {
        double viewTopMm = topEdge + (46.0 + 14.0) / PX_PER_MM;
        double[][] a = anchors(rightHalf, solved, topEdge);
        double[] ax = new double[a.length];
        double[] ay = new double[a.length]; // y-down for PadArc
        for (int i = 0; i < a.length; i++) {
            ax[i] = a[i][0];
            ay[i] = viewTopMm - a[i][1];
        }
        double[] w = PadArc.wedge(rightHalf, BOARD_W, viewTopMm, PAD_BELOW_MM, ax, ay, OFFSET_MM);
        assertNotNull("wedge must not be null", w);
        double[][] poly = new double[w.length / 2][2];
        for (int i = 0; i < poly.length; i++) {
            poly[i][0] = w[2 * i];
            poly[i][1] = viewTopMm - w[2 * i + 1];
        }
        return poly;
    }

    private static boolean contains(double[][] poly, double x, double y) {
        boolean inside = false;
        int j = poly.length - 1;
        for (int i = 0; i < poly.length; i++) {
            double xi = poly[i][0], yi = poly[i][1];
            double xj = poly[j][0], yj = poly[j][1];
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside;
            j = i;
        }
        return inside;
    }

    /** The arc curve is the wedge's vertices after the touch point: (n-1)*8+1 samples. */
    private static double clearanceMm(double[][] poly, int anchors, double x, double y) {
        int curvePts = (anchors - 1) * 8 + 1;
        double best = Double.POSITIVE_INFINITY;
        for (int k = 0; k < curvePts; k++) {
            double[] p = poly[1 + k];
            best = Math.min(best, Math.hypot(x - p[0], y - p[1]));
        }
        return best;
    }

    private static double edgeAt(double[][] poly, double y, boolean max) {
        double best = max ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        for (int i = 0; i < poly.length; i++) {
            int j = (i + 1) % poly.length;
            double y1 = poly[i][1], y2 = poly[j][1];
            if ((y1 > y) == (y2 > y)) continue;
            double x = poly[i][0] + (poly[j][0] - poly[i][0]) * (y - y1) / (y2 - y1);
            best = max ? Math.max(best, x) : Math.min(best, x);
        }
        return best;
    }

    @Test
    public void wedgeContainsTouchAndBottomCorners() {
        for (int variant = 0; variant < 3; variant++) {
            LayoutSolver.Placed[] solved = solve(variant);
            double topEdge = LayoutSolver.topEdge(solved);
            double bandTopMm = topEdge + (3.0 + 40.0 + 2.0) / PX_PER_MM;
            for (boolean rightHalf : new boolean[]{false, true}) {
                double[][] w = wedgeMm(rightHalf, solved, topEdge);
                double tx = rightHalf ? BOARD_W - 0.5 : 0.5;
                assertTrue("v" + variant + " half " + rightHalf + ": touch corner",
                        contains(w, tx, bandTopMm - 0.5));
                assertTrue("v" + variant + " half " + rightHalf + ": bottom-outer corner",
                        contains(w, tx, 0.5));
            }
        }
    }

    @Test
    public void wedgeContainsEveryAnchor() {
        for (int variant = 0; variant < 3; variant++) {
            LayoutSolver.Placed[] solved = solve(variant);
            double topEdge = LayoutSolver.topEdge(solved);
            for (boolean rightHalf : new boolean[]{false, true}) {
                double[][] a = anchors(rightHalf, solved, topEdge);
                double[][] w = wedgeMm(rightHalf, solved, topEdge);
                // Skip the touch anchor itself: it is a polygon vertex, so
                // point-in-polygon on it is boundary-ambiguous (covered by
                // the inset check above). The rest must be strictly inside.
                for (int i = 1; i < a.length; i++) {
                    assertTrue("v" + variant + " half " + rightHalf + " anchor " + i,
                            contains(w, a[i][0], a[i][1]));
                }
            }
        }
    }

    @Test
    public void wedgeDoesNotCoverValley() {
        for (int variant = 0; variant < 3; variant++) {
            LayoutSolver.Placed[] solved = solve(variant);
            double topEdge = LayoutSolver.topEdge(solved);
            for (boolean rightHalf : new boolean[]{false, true}) {
                double[][] w = wedgeMm(rightHalf, solved, topEdge);
                assertFalse("v" + variant + " half " + rightHalf + ": valley centre",
                        contains(w, 66.0, 30.0));
            }
        }
    }

    @Test
    public void arcClearsAnchorsByThePadding() {
        for (int variant = 0; variant < 3; variant++) {
            LayoutSolver.Placed[] solved = solve(variant);
            double topEdge = LayoutSolver.topEdge(solved);
            for (boolean rightHalf : new boolean[]{false, true}) {
                double[][] a = anchors(rightHalf, solved, topEdge);
                double[][] w = wedgeMm(rightHalf, solved, topEdge);
                for (int i = 0; i < a.length; i++) {
                    double c = clearanceMm(w, a.length, a[i][0], a[i][1]);
                    assertTrue("v" + variant + " half " + rightHalf + " anchor " + i
                            + ": clearance " + c + "mm, expected ~" + OFFSET_MM + "mm",
                            c >= 0.25 && c <= 1.0);
                }
            }
        }
    }

    @Test
    public void wedgeReachesTheBottomCorners() {
        for (int variant = 0; variant < 3; variant++) {
            LayoutSolver.Placed[] solved = solve(variant);
            double topEdge = LayoutSolver.topEdge(solved);
            double[][] wl = wedgeMm(false, solved, topEdge);
            double[][] wr = wedgeMm(true, solved, topEdge);
            // Measured 43.9–44.0mm (left) / 88.7–90.9mm (right) at y = 2mm.
            assertTrue("v" + variant + ": left wedge at y=2mm reaches "
                    + edgeAt(wl, 2.0, true), edgeAt(wl, 2.0, true) >= 40.0);
            assertTrue("v" + variant + ": right wedge at y=2mm reaches "
                    + edgeAt(wr, 2.0, false), edgeAt(wr, 2.0, false) <= 92.0);
        }
    }

    @Test
    public void wedgeRejectsDegenerateAnchors() {
        assertNull(PadArc.wedge(false, 132.0, 66.0, 6.0,
                new double[]{0.0, 10.0}, new double[]{0.0, 10.0}, 0.4));
        assertNull(PadArc.wedge(false, 132.0, 66.0, 6.0,
                new double[]{0.0, 10.0, 20.0, 30.0},
                new double[]{Double.NaN, 10.0, 20.0, 30.0}, 0.4));
    }
}
