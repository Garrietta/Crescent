package com.garrietta.crescent.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.garrietta.crescent.core.LayoutSolver.Mode;
import com.garrietta.crescent.core.LayoutSolver.Placed;

import org.junit.Test;

import java.util.Random;

/** Keys come to meet the thumb where that helps, and come back where it doesn't. */
public class PlaceTest {
    private static final double PITCH = 6.6;

    /** Weeks of typing by a thumb that lands (ax, ay) from the keys; {@code along} of any move is lost, because it goes with them. */
    private static double[] type(Place p, double ax, double ay, double along, int looks, Random r) {
        double furthest = 0;
        for (int i = 0; i < looks; i++) {
            for (int t = 0; t < 150; t++) {
                p.landed(ax - (1 - along) * p.goneX() + r.nextGaussian() * 1.2, ay - (1 - along) * p.goneY() + r.nextGaussian() * 1.2, 1);
            }
            double[] go = p.look(PITCH);
            assertTrue("one step is small", Geo.hypot(go[0], go[1]) <= Place.STEP * PITCH + 1e-9);
            p.went(go[0], go[1]);
            furthest = Math.max(furthest, Geo.hypot(p.goneX(), p.goneY()));
        }
        return new double[]{p.goneX(), p.goneY(), furthest};
    }

    @Test
    public void theKeysComeToAThumbThatGoesToAPlace() {
        for (int seed = 0; seed < 20; seed++) {
            double[] end = type(new Place(), 1.5, -0.8, 0, 40, new Random(seed));
            assertEquals("seed " + seed, 1.5, end[0], 0.35);
            assertEquals("seed " + seed, -0.8, end[1], 0.35);
        }
    }

    @Test
    public void theyDontRunAfterOneThatAimsBesideWhatItSees() {
        double left = 0, most = 0;
        for (int seed = 0; seed < 20; seed++) {
            double[] end = type(new Place(), 1.5, -0.8, 1, 200, new Random(seed));
            left += Geo.hypot(end[0], end[1]) / 20;
            most = Math.max(most, end[2]);
        }
        assertTrue("on average they end " + left + " mm away", left < 0.7);
        assertTrue("and were never further than " + most, most < 2);
    }

    @Test
    public void neverFurtherThanItMay() {
        Place p = new Place();
        double[] end = type(p, 40, 0, 0, 300, new Random(1));
        assertTrue("" + end[2], end[2] <= Place.FAR * PITCH + 1e-6);
    }

    @Test
    public void aFewTapsSayNothing() {
        Place p = new Place();
        for (int i = 0; i < Place.ENOUGH - 1; i++) p.landed(2, 2, 1);
        assertNull(p.look(PITCH));
        p.landed(2, 2, 1);
        assertTrue(p.look(PITCH)[0] > 0);
    }

    @Test
    public void whatWasLearnedAboutThePersonOutlivesATypingTest() {
        Place p = new Place();
        type(p, 1.5, 1.5, 1, 30, new Random(2));
        double helps = p.helps(0);
        assertTrue("" + helps, helps < 0.3);
        p.settle();
        assertEquals(helps, p.helps(0), 1e-9);
        assertEquals(0, p.goneX(), 0);
        Place q = Place.fromArray(p.toArray());
        assertArrayEquals(p.toArray(), q.toArray(), 0);
        assertArrayEquals(new Place().toArray(), Place.fromArray(new double[]{1, 2}).toArray(), 0);
        assertArrayEquals(new Place().toArray(), Place.fromArray(null).toArray(), 0);
    }

    /** Far keys that all fall short draw in; the other half, typed where its keys are, stays. */
    @Test
    public void theShapeFollowsToo() {
        double w = 144.7, h = 109.1;
        LayoutSolver.Params prm = new LayoutSolver.Params();
        prm.pitchX = PITCH;
        prm.pitchY = 8.6;
        prm.xMin = 1.2;
        prm.xMax = w - 1.2;
        prm.yMin = 8;
        prm.yMax = 60;
        ThumbProfile l = ThumbProfile.defaults(false, w, h), r = ThumbProfile.defaults(true, w, h);
        Placed[] first = LayoutSolver.solve(Templates.forMode(Mode.SPLIT), Mode.SPLIT, l, r, null, null, prm, null), now = first;
        double mx = 0;
        int n = 0;
        for (Placed q : first) if (q.cluster == 0) { mx += q.x; n++; }
        mx /= n;
        AdaptiveModel model = new AdaptiveModel(l, r);
        Random rnd = new Random(4);
        for (int session = 0; session < 25; session++) {
            for (Placed q : now) {
                Placed home = null;
                for (Placed o : first) if (o.slot.equals(q.slot)) home = o;
                // the left thumb goes to keys 4% nearer to each other
                double tx = q.cluster == 0 ? mx + 0.96 * (home.x - mx) : home.x, ty = home.y;
                for (int t = 0; t < 8; t++) {
                    double x = tx + rnd.nextGaussian(), y = ty + rnd.nextGaussian();
                    model.recordTap(q.slot, x, y, q.x, q.y, PITCH, 8.6, 0.3, q.cluster, l, r);
                    model.places[q.cluster].landed(x - q.x, y - q.y, 1);
                }
            }
            double[][] by = model.creep(now, first, Mode.SPLIT, PITCH);
            Placed[] to = by == null ? now : Moves.field(now, Mode.SPLIT, prm, by);
            to = model.commit(now, to, PITCH);
            for (int g = 0; g < 2; g++) {
                double gx = 0, gy = 0;
                int m = 0;
                for (int i = 0; i < to.length; i++) if (to[i].cluster == g) { gx += to[i].x - now[i].x; gy += to[i].y - now[i].y; m++; }
                model.places[g].went(gx / m, gy / m);
            }
            now = to;
        }
        double before = 0, after = 0, other = 0;
        int a = 0, b = 0;
        for (int i = 0; i < now.length; i++) {
            if (first[i].cluster == 0) {
                double want = mx + 0.96 * (first[i].x - mx);
                before += Math.abs(first[i].x - want);
                after += Math.abs(now[i].x - want);
                a++;
            } else {
                other += Geo.hypot(now[i].x - first[i].x, now[i].y - first[i].y);
                b++;
            }
        }
        assertTrue("before " + before / a + ", after " + after / a, after < 0.75 * before);
        assertTrue("the other half: " + other / b, other / b < 0.35);
    }
}
