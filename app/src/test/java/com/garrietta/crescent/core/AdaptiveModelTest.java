package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** What the touch decoder reads from everyday learning: where taps centre and how they spread. */
public final class AdaptiveModelTest {
    private static final double P = 8.6;
    private final ThumbProfile left = ThumbProfile.defaults(false, 180, 116);
    private final ThumbProfile right = ThumbProfile.defaults(true, 180, 116);

    private AdaptiveModel feed(double kx, double ky, double[][] offsets) {
        AdaptiveModel m = new AdaptiveModel(left, right);
        for (double[] o : offsets) {
            m.recordTap("r0c3", kx + o[0], ky + o[1], kx, ky, P, P * 1.16, Double.NaN, 0.2, left, right);
        }
        return m;
    }

    @Test
    public void spreadIsMeasuredAroundTheLearnedCentre() {
        double[][] taps = new double[40][];
        for (int i = 0; i < taps.length; i++) taps[i] = new double[]{-1.5 + (i % 2 == 0 ? 1 : -1), 0.5};
        AdaptiveModel m = feed(50, 40, taps);
        double[] t = m.touchModel("r0c3", P, P * 1.16);
        assertTrue("offset points left", t[0] < -1.0);
        assertEquals(1.0, t[2], 1e-9); // taps sit 1 mm either side of -1.5
        assertEquals(0.0, t[3], 1e-9);
        assertEquals(40, t[5], 1e-9);
    }

    @Test
    public void tooFewTapsGiveNoSpread() {
        AdaptiveModel m = feed(50, 40, new double[][]{{1, 0}, {1, 0}});
        assertTrue(Double.isNaN(m.touchModel("r0c3", P, P * 1.16)[2]));
    }

    @Test
    public void movingTheKeyKeepsTheSpread() {
        double[][] taps = new double[30][];
        for (int i = 0; i < taps.length; i++) taps[i] = new double[]{(i % 3) - 1.0, 0};
        AdaptiveModel m = feed(50, 40, taps);
        double before = m.touchModel("r0c3", P, P * 1.16)[2];
        LayoutSolver.Placed o = new LayoutSolver.Placed("r0c3", 50, 40, 0, P, P * 1.16, 0, 0, 3);
        LayoutSolver.Placed moved = new LayoutSolver.Placed("r0c3", 50.6, 40, 0, P, P * 1.16, 0, 0, 3);
        m.commit(new LayoutSolver.Placed[]{o}, new LayoutSolver.Placed[]{moved}, P);
        double after = m.touchModel("r0c3", P, P * 1.16)[2];
        assertEquals("the key moved, the taps' spread didn't", before, after, 1e-9);
    }

    @Test
    public void storedStatsWithoutSpreadStillLoad() {
        AdaptiveModel.KeyStat k = AdaptiveModel.KeyStat.fromArray(new double[]{10, -5, 2, 1, 1, 3, 7, 10});
        assertEquals(10, k.n, 0);
        assertEquals(0, k.vn, 0);
        AdaptiveModel.KeyStat r = AdaptiveModel.KeyStat.fromArray(k.toArray());
        assertEquals(12, k.toArray().length);
        assertEquals(k.sx, r.sx, 0);
    }
}
