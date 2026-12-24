package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.garrietta.crescent.core.LayoutSolver.Mode;
import com.garrietta.crescent.core.LayoutSolver.Placed;

import org.junit.Test;

/**
 * A saved layout opened at another key size starts from its keys scaled about each half. This step
 * once wrote to the final width and height of a key, which compiled but failed on the phone: the
 * layout button crashed the keyboard after a typing test had changed the key size.
 */
public class LayoutRescaleTest {

    private static Placed[] solved(Mode m, double w, double h) {
        LayoutSolver.Params p = new LayoutSolver.Params();
        p.pitchX = 7;
        p.pitchY = 9.4;
        p.xMin = 1.2;
        p.xMax = w - 1.2;
        p.yMin = 2;
        p.yMax = 2 + 0.45 * h;
        return LayoutSolver.solve(Templates.forMode(m), m, ThumbProfile.defaults(false, w, h),
                ThumbProfile.defaults(true, w, h), null, null, p, null, null);
    }

    private static double[] middle(Placed[] keys, int half) {
        double x = 0, y = 0;
        int n = 0;
        for (Placed q : keys) {
            if (q.cluster != half) continue;
            x += q.x;
            y += q.y;
            n++;
        }
        return new double[]{x / n, y / n};
    }

    @Test
    public void everyLayoutRescalesInPlace() {
        for (Mode m : Mode.values()) {
            double w = m == Mode.SPLIT ? 144.7 : 75.5, h = m == Mode.SPLIT ? 109.1 : 119.3;
            Placed[] was = solved(m, w, h);
            double w0 = was[0].w, h0 = was[0].h, x0 = was[0].x;
            Placed[] now = LayoutSolver.scaledAboutHalves(was, 1.1, 0.9);
            assertEquals(was.length, now.length);
            for (int i = 0; i < was.length; i++) {
                assertTrue(was[i] != now[i]);
                assertEquals(was[i].slot, now[i].slot);
                assertEquals(was[i].cluster, now[i].cluster);
                assertEquals(was[i].rot, now[i].rot, 1e-9);
                assertEquals(was[i].w * 1.1, now[i].w, 1e-9);
                assertEquals(was[i].h * 0.9, now[i].h, 1e-9);
                assertTrue(Double.isFinite(now[i].x) && Double.isFinite(now[i].y));
            }
            for (int half = 0; half < 2; half++) {
                double[] a = middle(was, half), b = middle(now, half);
                assertEquals(m + " half " + half, a[0], b[0], 1e-6);
                assertEquals(m + " half " + half, a[1], b[1], 1e-6);
            }
            assertEquals("the saved keys are left alone", w0, was[0].w, 0);
            assertEquals(h0, was[0].h, 0);
            assertEquals(x0, was[0].x, 0);
        }
    }

    @Test
    public void aRescaledLayoutIsAValidStart() {
        Placed[] was = solved(Mode.ONE_RIGHT, 75.5, 119.3);
        LayoutSolver.Params p = new LayoutSolver.Params();
        p.pitchX = 7.6;
        p.pitchY = 10;
        p.xMin = 1.2;
        p.xMax = 74.3;
        p.yMin = 2;
        p.yMax = 56;
        Placed[] start = LayoutSolver.scaledAboutHalves(was, 7.6 / 7, 10 / 9.4);
        Placed[] now = LayoutSolver.solve(Templates.forMode(Mode.ONE_RIGHT), Mode.ONE_RIGHT,
                ThumbProfile.defaults(false, 75.5, 119.3), ThumbProfile.defaults(true, 75.5, 119.3), null, null, p, start, null);
        assertEquals(was.length, now.length);
        for (Placed q : now) assertTrue(q.slot, Double.isFinite(q.x) && Double.isFinite(q.y) && Double.isFinite(q.rot));
    }
}
