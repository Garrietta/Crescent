package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * Build 18: the pad's valley-side edge is ONE smooth curve per half, not a shape that
 * follows the keys. Build 17 passed a Catmull-Rom spline through one anchor per row, so
 * the edge bent at every key and read on device as rigid and jagged (Garrett, Dec 9 08:39).
 * Now the edge is a single superellipse (exponent 3, RETURN 0.80) that only has to clear
 * the keys: it starts at the touch point, runs out level along the top, turns down in one
 * clean bend outside the keys, is widest a little below the middle, curves back a little
 * under the space key and meets the bottom of the screen in the navigation-bar strip.
 *
 * Bounds are measured on the real solved layout (all three thumb-profile variants):
 * the curve is 120 points, first point exactly the touch point, last point exactly at
 * y == viewH; max turn 2.34–2.56 degrees per step with no sign change; the smallest
 * inner-key clearance is 0.393–0.396mm against the 0.397mm offset; the widest point sits
 * 57.0–57.6% of the way down and the bottom end is 0.80 of the widest reach; the wedge
 * reaches the bottom corners and leaves the valley centre uncovered.
 *
 * The corner button is the one deliberate exception to "inside the wedge": it sits right
 * under the top edge where the curve is still nearly level, so the curve only has to pass
 * within the offset of its corner's height — just inside it on the left, at most the
 * offset below it on the right (measured 0.13–0.28mm away) — asking for room sideways
 * that close to the top would make the whole curve far too wide. Its corner is therefore
 * NOT asserted to be inside the wedge (on the right half it sits ~0.4mm outside it, by
 * design); the button itself is drawn by the view on top of the band.
 */
public final class PadArcTest {
    private static final double BOARD_W = 132.0;
    private static final double BOARD_H = 116.0;
    private static final double PX_PER_MM = 6.3;
    private static final double OFFSET_MM = 2.5 / PX_PER_MM; // 2.5dp, ~0.4mm
    private static final double PAD_BELOW_MM = 39.0 / PX_PER_MM;
    /** 0.25px at 6.3px/mm, the tolerance on "the smallest clearance is the offset". */
    private static final double CLEARANCE_TOL_MM = 0.25 / PX_PER_MM;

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
            List<double[]> quad = capQuad(q); // BL / BR / TR / TL
            double[] corner = rightHalf ? quad.get(3) : quad.get(2); // TL / TR
            out.add(new double[]{corner[0], corner[1]});
            spaceEdgeX = corner[0];
        }
        out.add(new double[]{spaceEdgeX, 0.0});
        return out.toArray(new double[0][]);
    }

    /** Anchor arrays in the y-down units PadArc takes, for one half, plus the view height. */
    private static double[][] anchorsDown(boolean rightHalf, LayoutSolver.Placed[] solved, double topEdge) {
        double viewTopMm = topEdge + (46.0 + 14.0) / PX_PER_MM;
        double[][] a = anchors(rightHalf, solved, topEdge);
        double[] ax = new double[a.length];
        double[] ay = new double[a.length];
        for (int i = 0; i < a.length; i++) {
            ax[i] = a[i][0];
            ay[i] = viewTopMm - a[i][1];
        }
        return new double[][]{ax, ay, {viewTopMm}};
    }

    /** The curve for one half, converted back to mm, y-up. */
    private static double[][] curveMm(boolean rightHalf, LayoutSolver.Placed[] solved, double topEdge) {
        double[][] d = anchorsDown(rightHalf, solved, topEdge);
        double viewTopMm = d[2][0];
        double[] c = PadArc.curve(rightHalf, BOARD_W, viewTopMm, d[0], d[1], OFFSET_MM);
        assertNotNull("curve must not be null", c);
        double[][] pts = new double[c.length / 2][2];
        for (int i = 0; i < pts.length; i++) {
            pts[i][0] = c[2 * i];
            pts[i][1] = viewTopMm - c[2 * i + 1];
        }
        return pts;
    }

    /** The wedge polygon for one half, converted back to mm, y-up. */
    private static double[][] wedgeMm(boolean rightHalf, LayoutSolver.Placed[] solved, double topEdge) {
        double[][] d = anchorsDown(rightHalf, solved, topEdge);
        double viewTopMm = d[2][0];
        double[] w = PadArc.wedge(rightHalf, BOARD_W, viewTopMm, PAD_BELOW_MM, d[0], d[1], OFFSET_MM);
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

    /** Squared distance from (px, py) to the segment (x0, y0)-(x1, y1). */
    private static double segDist2(double px, double py, double x0, double y0, double x1, double y1) {
        double dx = x1 - x0, dy = y1 - y0;
        double l2 = dx * dx + dy * dy;
        double t = l2 < 1e-18 ? 0 : Math.max(0, Math.min(1, ((px - x0) * dx + (py - y0) * dy) / l2));
        double ex = x0 + t * dx - px, ey = y0 + t * dy - py;
        return ex * ex + ey * ey;
    }

    /** Smallest distance from (x, y) to the curve polyline, and the y of the nearest point. */
    private static double[] nearestOnCurve(double[][] curve, double x, double y) {
        double best = Double.POSITIVE_INFINITY;
        double bestY = Double.NaN;
        for (int i = 0; i + 1 < curve.length; i++) {
            double x0 = curve[i][0], y0 = curve[i][1];
            double x1 = curve[i + 1][0], y1 = curve[i + 1][1];
            double dx = x1 - x0, dy = y1 - y0;
            double l2 = dx * dx + dy * dy;
            double t = l2 < 1e-18 ? 0 : Math.max(0, Math.min(1, ((x - x0) * dx + (y - y0) * dy) / l2));
            double ex = x0 + t * dx - x, ey = y0 + t * dy - y;
            double d2 = ex * ex + ey * ey;
            if (d2 < best) {
                best = d2;
                bestY = y0 + t * dy;
            }
        }
        return new double[]{Math.sqrt(best), bestY};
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
    public void wedgeContainsInnerKeyAnchors() {
        for (int variant = 0; variant < 3; variant++) {
            LayoutSolver.Placed[] solved = solve(variant);
            double topEdge = LayoutSolver.topEdge(solved);
            for (boolean rightHalf : new boolean[]{false, true}) {
                double[][] a = anchors(rightHalf, solved, topEdge);
                double[][] w = wedgeMm(rightHalf, solved, topEdge);
                // Indices 2..n-2 are the inner-key corners. The touch point (0) is a
                // polygon vertex (covered by the inset check above); the button (1) is
                // deliberately only cleared from below; the bottom point (n-1) is the
                // wedge's bottom vertex (covered by the ends test below).
                for (int i = 2; i < a.length - 1; i++) {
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
    public void curveEndsAtTouchAndBottom() {
        assertEquals(3.0, PadArc.EXPONENT, 0.0);
        assertEquals(120, PadArc.SAMPLES);
        assertEquals(0.80, PadArc.RETURN, 0.0);
        for (int variant = 0; variant < 3; variant++) {
            LayoutSolver.Placed[] solved = solve(variant);
            double topEdge = LayoutSolver.topEdge(solved);
            double viewTopMm = topEdge + (46.0 + 14.0) / PX_PER_MM;
            for (boolean rightHalf : new boolean[]{false, true}) {
                double[][] d = anchorsDown(rightHalf, solved, topEdge);
                double[] c = PadArc.curve(rightHalf, BOARD_W, viewTopMm, d[0], d[1], OFFSET_MM);
                assertNotNull(c);
                assertEquals("v" + variant + " half " + rightHalf + ": SAMPLES points",
                        PadArc.SAMPLES, c.length / 2);
                // First point is exactly the touch point.
                assertEquals("v" + variant + " half " + rightHalf + ": first x",
                        d[0][0], c[0], 0.0);
                assertEquals("v" + variant + " half " + rightHalf + ": first y",
                        d[1][0], c[1], 0.0);
                // Last point is exactly on the bottom of the view.
                assertEquals("v" + variant + " half " + rightHalf + ": last y == viewH",
                        viewTopMm, c[c.length - 1], 0.0);
                // The wedge carries on padBelow below the view.
                double[][] w = wedgeMm(rightHalf, solved, topEdge);
                double minY = Double.POSITIVE_INFINITY;
                for (double[] p : w) minY = Math.min(minY, p[1]);
                assertEquals("v" + variant + " half " + rightHalf + ": wedge reaches viewH + padBelow",
                        -PAD_BELOW_MM, minY, 1e-9);
            }
        }
    }

    /** The curve's y at x, on its first (top) branch — the curve leaves the touch point. */
    private static double curveYAtX(double[][] curve, double x) {
        for (int i = 0; i + 1 < curve.length; i++) {
            double x0 = curve[i][0], y0 = curve[i][1];
            double x1 = curve[i + 1][0], y1 = curve[i + 1][1];
            if ((x0 <= x && x <= x1) || (x1 <= x && x <= x0)) {
                if (Math.abs(x1 - x0) < 1e-12) return y0;
                double f = (x - x0) / (x1 - x0);
                return y0 + f * (y1 - y0);
            }
        }
        return Double.NaN;
    }

    @Test
    public void curveIsOneSmoothCurve() {
        for (int variant = 0; variant < 3; variant++) {
            LayoutSolver.Placed[] solved = solve(variant);
            double topEdge = LayoutSolver.topEdge(solved);
            for (boolean rightHalf : new boolean[]{false, true}) {
                double[][] c = curveMm(rightHalf, solved, topEdge);
                double maxTurn = 0;
                int signChanges = 0;
                double prevCross = 0;
                for (int i = 1; i < c.length - 1; i++) {
                    double dx1 = c[i][0] - c[i - 1][0], dy1 = c[i][1] - c[i - 1][1];
                    double dx2 = c[i + 1][0] - c[i][0], dy2 = c[i + 1][1] - c[i][1];
                    double cross = dx1 * dy2 - dy1 * dx2;
                    double dot = dx1 * dx2 + dy1 * dy2;
                    double ang = Math.toDegrees(Math.atan2(Math.abs(cross), dot));
                    maxTurn = Math.max(maxTurn, ang);
                    if (prevCross != 0 && cross != 0 && Math.signum(cross) != Math.signum(prevCross)) {
                        signChanges++;
                    }
                    if (cross != 0) prevCross = cross;
                }
                assertTrue("v" + variant + " half " + rightHalf + ": max turn " + maxTurn + " deg",
                        maxTurn <= 3.0);
                assertEquals("v" + variant + " half " + rightHalf + ": turning never changes sign",
                        0, signChanges);
            }
        }
    }

    @Test
    public void curveClearsInnerKeysByTheOffset() {
        for (int variant = 0; variant < 3; variant++) {
            LayoutSolver.Placed[] solved = solve(variant);
            double topEdge = LayoutSolver.topEdge(solved);
            for (boolean rightHalf : new boolean[]{false, true}) {
                double[][] a = anchors(rightHalf, solved, topEdge);
                double[][] c = curveMm(rightHalf, solved, topEdge);
                double minInner = Double.POSITIVE_INFINITY;
                for (int i = 2; i < a.length - 1; i++) {
                    double[] near = nearestOnCurve(c, a[i][0], a[i][1]);
                    assertTrue("v" + variant + " half " + rightHalf + " anchor " + i
                            + ": clearance " + near[0] + "mm below the offset " + OFFSET_MM + "mm",
                            near[0] >= OFFSET_MM - CLEARANCE_TOL_MM);
                    minInner = Math.min(minInner, near[0]);
                }
                // The smallest clearance is the offset (within 0.25px): the curve's
                // width is set by the key that decides it, and it is more elsewhere.
                assertTrue("v" + variant + " half " + rightHalf + ": smallest clearance "
                        + minInner + "mm, expected ~" + OFFSET_MM + "mm",
                        Math.abs(minInner - OFFSET_MM) <= CLEARANCE_TOL_MM);
                // The corner button only needs the curve to pass within the offset
                // of its corner's height: just inside it on the left (the curve
                // crosses the corner's x a hair above it), at most the offset below
                // it on the right (measured 0.34mm). The nearest point of the curve
                // is within the offset either way.
                double[] nearButton = nearestOnCurve(c, a[1][0], a[1][1]);
                assertTrue("v" + variant + " half " + rightHalf + ": button clearance "
                        + nearButton[0] + "mm, expected <= " + OFFSET_MM + "mm",
                        nearButton[0] <= OFFSET_MM + CLEARANCE_TOL_MM);
                double yAtButtonX = curveYAtX(c, a[1][0]);
                assertFalse("v" + variant + " half " + rightHalf + ": curve never reaches the button's x",
                        Double.isNaN(yAtButtonX));
                assertTrue("v" + variant + " half " + rightHalf + ": curve passes the button corner at y "
                        + yAtButtonX + ", corner at " + a[1][1],
                        Math.abs(yAtButtonX - a[1][1]) <= OFFSET_MM + CLEARANCE_TOL_MM);
            }
        }
    }

    @Test
    public void curveCurvesBackUnderTheSpaceKey() {
        for (int variant = 0; variant < 3; variant++) {
            LayoutSolver.Placed[] solved = solve(variant);
            double topEdge = LayoutSolver.topEdge(solved);
            double viewTopMm = topEdge + (46.0 + 14.0) / PX_PER_MM;
            for (boolean rightHalf : new boolean[]{false, true}) {
                double[][] d = anchorsDown(rightHalf, solved, topEdge);
                double[] c = PadArc.curve(rightHalf, BOARD_W, viewTopMm, d[0], d[1], OFFSET_MM);
                assertNotNull(c);
                double edgeX = rightHalf ? BOARD_W : 0.0;
                double s = rightHalf ? -1.0 : 1.0;
                double maxU = -1, widestY = -1;
                for (int i = 0; i < c.length / 2; i++) {
                    double u = s * (c[2 * i] - edgeX);
                    if (u > maxU) {
                        maxU = u;
                        widestY = c[2 * i + 1];
                    }
                }
                double endU = s * (c[c.length - 2] - edgeX);
                // Widest a little below the middle, above the bottom.
                double frac = widestY / viewTopMm;
                assertTrue("v" + variant + " half " + rightHalf + ": widest at " + frac,
                        frac >= 0.45 && frac <= 0.65);
                // The bottom end comes back toward the screen edge (RETURN of the width).
                assertTrue("v" + variant + " half " + rightHalf + ": end " + endU + " vs widest " + maxU,
                        endU < maxU && endU / maxU >= 0.7 && endU / maxU <= 0.9);
            }
        }
    }

    @Test
    public void curveTracksTheLayout() {
        LayoutSolver.Placed[] solved = solve(0);
        double topEdge = LayoutSolver.topEdge(solved);
        double viewTopMm = topEdge + (46.0 + 14.0) / PX_PER_MM;
        for (boolean rightHalf : new boolean[]{false, true}) {
            double[][] d = anchorsDown(rightHalf, solved, topEdge);
            double[] c0 = PadArc.curve(rightHalf, BOARD_W, viewTopMm, d[0], d[1], OFFSET_MM);
            assertNotNull(c0);
            // A vertical shift of the whole layout translates the curve exactly.
            double[] ayShift = d[1].clone();
            for (int i = 0; i < ayShift.length; i++) ayShift[i] += 5.0;
            double[] cShift = PadArc.curve(rightHalf, BOARD_W, viewTopMm + 5.0, d[0], ayShift, OFFSET_MM);
            assertNotNull(cShift);
            assertEquals(c0.length, cShift.length);
            for (int i = 0; i < c0.length; i++) {
                double want = c0[i] + (i % 2 == 1 ? 5.0 : 0.0);
                assertEquals("half " + rightHalf + " point " + i, want, cShift[i], 1e-9);
            }
            // Moving the inner keys outward widens the curve.
            double dir = rightHalf ? -1.0 : 1.0;
            double[] axOut = d[0].clone();
            for (int i = 2; i < axOut.length - 1; i++) axOut[i] += dir * 3.0;
            double[] cOut = PadArc.curve(rightHalf, BOARD_W, viewTopMm, axOut, d[1], OFFSET_MM);
            assertNotNull(cOut);
            double edgeX = rightHalf ? BOARD_W : 0.0;
            double s = rightHalf ? -1.0 : 1.0;
            double maxU0 = 0, maxUOut = 0;
            for (int i = 0; i < c0.length / 2; i++) maxU0 = Math.max(maxU0, s * (c0[2 * i] - edgeX));
            for (int i = 0; i < cOut.length / 2; i++) maxUOut = Math.max(maxUOut, s * (cOut[2 * i] - edgeX));
            assertTrue("half " + rightHalf + ": widest " + maxU0 + " -> " + maxUOut, maxUOut > maxU0);
        }
    }

    @Test
    public void wedgeReachesTheBottomCorners() {
        for (int variant = 0; variant < 3; variant++) {
            LayoutSolver.Placed[] solved = solve(variant);
            double topEdge = LayoutSolver.topEdge(solved);
            double[][] wl = wedgeMm(false, solved, topEdge);
            double[][] wr = wedgeMm(true, solved, topEdge);
            // Build 17 measured 43.9–44.0mm (left) / 88.7–90.9mm (right) at y = 2mm.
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
        assertNull(PadArc.curve(false, 132.0, 66.0,
                new double[]{0.0, 10.0}, new double[]{0.0, 10.0}, 0.4));
        assertNull(PadArc.curve(false, 132.0, 66.0,
                new double[]{0.0, 10.0, 20.0, 30.0},
                new double[]{Double.NaN, 10.0, 20.0, 30.0}, 0.4));
        // Touch point at or below the bottom of the view: no curve fits.
        assertNull(PadArc.curve(false, 132.0, 66.0,
                new double[]{0.0, 10.0, 20.0, 30.0},
                new double[]{66.0, 10.0, 20.0, 30.0}, 0.4));
        assertNull(PadArc.curve(false, 132.0, 66.0,
                new double[]{0.0, 10.0, 20.0, 30.0},
                new double[]{70.0, 10.0, 20.0, 30.0}, 0.4));
        assertNull(PadArc.wedge(false, 132.0, 66.0, 6.0,
                new double[]{0.0, 10.0, 20.0, 30.0},
                new double[]{66.0, 10.0, 20.0, 30.0}, 0.4));
    }

    /** A key's drawn rectangle: its slot less the gap round it, turned with it (BL / BR / TR / TL). */
    private static List<double[]> capQuad(LayoutSolver.Placed q) {
        double gap = Math.min(3.0 * 25.4 / 160.0, 0.06 * q.h);
        double hw = q.w / 2 - gap, hh = q.h / 2 - gap, c = Math.cos(q.rot), s = Math.sin(q.rot);
        double[][] at = {{-hw, -hh}, {hw, -hh}, {hw, hh}, {-hw, hh}};
        List<double[]> out = new java.util.ArrayList<>();
        for (double[] p : at) out.add(new double[]{q.x + p[0] * c - p[1] * s, q.y + p[0] * s + p[1] * c});
        return out;
    }
}
