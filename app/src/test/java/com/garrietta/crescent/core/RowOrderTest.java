package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import org.junit.Test;

/** Whatever the hand and the key size, a row reads left to right, on the screen, with no key on another. */
public final class RowOrderTest {
    private static final double COVER = 75.5, MAIN = 144.7;

    private static LayoutSolver.Params params(double w, double h, double size) {
        LayoutSolver.Params p = new LayoutSolver.Params();
        p.pitchX = size;
        p.pitchY = Math.min(size * (w < 100 ? 1.34 : 1.16), h * (h > w ? 0.40 : 0.50) / 4.35);
        p.xMin = 1.2;
        p.xMax = w - 1.2;
        p.yMin = 9.2;
        p.yMax = p.yMin + h * (h > w ? 0.40 : 0.50);
        return p;
    }

    private static ThumbProfile hand(boolean right, double w, double h, Random r) {
        ThumbProfile t = ThumbProfile.defaults(right, w, h);
        t.pivotX += r.nextGaussian() * 6;
        t.pivotY += r.nextGaussian() * 6;
        return t;
    }

    private static void check(String what, LayoutSolver.Placed[] keys, LayoutSolver.Mode mode, LayoutSolver.Params p) {
        for (int g = 0; g < 2; g++) for (int row = 0; row < 4; row++) {
            List<LayoutSolver.Placed> l = new ArrayList<>();
            for (LayoutSolver.Placed q : keys) if (q.row == row && (mode == LayoutSolver.Mode.SPLIT ? q.cluster == g : g == 0)) l.add(q);
            l.sort(Comparator.comparingDouble(q -> q.gx));
            for (int i = 0; i < l.size(); i++) {
                LayoutSolver.Placed q = l.get(i);
                double ex = 0.5 * (q.w * Math.abs(Math.cos(q.rot)) + q.h * Math.abs(Math.sin(q.rot)));
                assertTrue(what + ": " + q.slot + " is on the screen", q.x - ex >= p.xMin - 0.51 && q.x + ex <= p.xMax + 0.51);
                if (i == 0) continue;
                LayoutSolver.Placed o = l.get(i - 1);
                assertTrue(what + ": " + q.slot + " stands clear of " + o.slot, q.x - o.x >= 0.7 * 0.5 * (q.w + o.w));
            }
        }
    }

    @Test
    public void everyHandGetsRowsInOrder() {
        for (int seed = 0; seed < 25; seed++) {
            Random r = new Random(seed);
            boolean cover = seed % 2 == 0;
            double w = cover ? COVER : MAIN, h = cover ? 119.3 : 109.1;
            double size = (cover ? 6.2 : 7.2) + 2.0 * r.nextDouble();
            for (LayoutSolver.Mode mode : LayoutSolver.Mode.values()) {
                if (cover && mode == LayoutSolver.Mode.SPLIT) continue;
                LayoutSolver.Params p = params(w, h, size);
                LayoutSolver.Placed[] q = LayoutSolver.solve(Templates.forMode(mode), mode, hand(false, w, h, r), hand(true, w, h, r), null, null, p, null);
                check("hand " + seed + " " + mode, q, mode, p);
                assertSame("nothing left to put right", q, LayoutSolver.inOrder(q, mode, p));
            }
        }
    }

    /** A thumb far off the left edge pulled Q out of the top row and onto A: a touch on Q typed A. */
    @Test
    public void aKeyThatLeftItsRowComesBack() {
        LayoutSolver.Params p = params(MAIN, 109.1, 7.6);
        for (LayoutSolver.Mode mode : new LayoutSolver.Mode[]{LayoutSolver.Mode.ONE_LEFT, LayoutSolver.Mode.SPLIT}) {
            LayoutSolver.Placed[] q = LayoutSolver.solve(Templates.forMode(mode), mode, ThumbProfile.defaults(false, MAIN, 109.1), ThumbProfile.defaults(true, MAIN, 109.1), null, null, p, null);
            for (String slot : new String[]{"r0c0", "r2c0", "r3c0", "r0c9"}) {
                LayoutSolver.Placed[] bad = new LayoutSolver.Placed[q.length];
                int at = 0;
                for (int i = 0; i < q.length; i++) {
                    bad[i] = q[i].copy();
                    if (q[i].slot.equals(slot)) at = i;
                }
                bad[at].y += slot.equals("r3c0") ? 7 : -7;
                LayoutSolver.Placed[] good = LayoutSolver.inOrder(bad, mode, p);
                assertEquals(mode + " " + slot, q[at].y, good[at].y, 3);
                for (int i = 0; i < q.length; i++) if (i != at) assertSame("the others are left alone", bad[i], good[i]);
            }
        }
    }

    /** What a build before 46 could have saved: M under delete. */
    @Test
    public void aSavedRowWithTwoKeysSwappedIsPutRight() {
        LayoutSolver.Params p = params(COVER, 119.3, 6.8);
        LayoutSolver.Mode mode = LayoutSolver.Mode.ONE_RIGHT;
        LayoutSolver.Placed[] q = LayoutSolver.solve(Templates.forMode(mode), mode, ThumbProfile.defaults(false, COVER, 119.3), ThumbProfile.defaults(true, COVER, 119.3), null, null, p, null);
        LayoutSolver.Placed[] bad = new LayoutSolver.Placed[q.length];
        LayoutSolver.Placed m = null, del = null;
        for (int i = 0; i < q.length; i++) {
            bad[i] = q[i].copy();
            if (q[i].slot.equals("r2c7")) m = bad[i];
            if (q[i].slot.equals("r2c8")) del = bad[i];
        }
        m.x = del.x + 0.6;
        LayoutSolver.Placed[] good = LayoutSolver.inOrder(bad, mode, p);
        check("mended", good, mode, p);
        for (int i = 0; i < q.length; i++) if (q[i].row != 2) assertSame("the other rows are left alone", bad[i], good[i]);
    }

    /** More keys than the glass has room for: they get narrower together, and none is lost. */
    @Test
    public void aRowTooLongForTheScreenGetsNarrowerKeys() {
        LayoutSolver.Params p = params(COVER, 119.3, 6.8);
        LayoutSolver.Placed[] row = new LayoutSolver.Placed[10];
        for (int i = 0; i < 10; i++) row[i] = new LayoutSolver.Placed("r0c" + i, 5 + 6.0 * i, 40, 0, 9.5, 9, 0, 0, i);
        LayoutSolver.Placed[] fits = LayoutSolver.inOrder(row, LayoutSolver.Mode.FULL, p);
        check("ten wide keys", fits, LayoutSolver.Mode.FULL, p);
        for (LayoutSolver.Placed q : fits) assertEquals(fits[0].w, q.w, 1e-9);
        assertTrue(fits[0].w < 9.5);
    }
}
