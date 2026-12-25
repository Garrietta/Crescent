package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.garrietta.crescent.core.LayoutSolver.Mode;
import com.garrietta.crescent.core.LayoutSolver.Params;
import com.garrietta.crescent.core.LayoutSolver.Placed;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/** "It works okay but doesn't look very good": the standard a fitted keyboard is drawn to. */
public class EvenTest {
    private static final double COVER_W = 75.5, COVER_H = 119.3, MAIN_W = 144.7, MAIN_H = 109.1;

    /**
     * A folded keyboard after several typing tests, measured from a screenshot of it on Dec 25:
     * slot, middle in px of a 1248 x 1972 screen, and its turn, degrees clockwise.
     */
    private static final String SEEN = "r0c0 109 1208 13, r0c1 221 1213 3, r0c2 331 1210 -3, r0c3 444 1218 0, r0c4 559 1224 2, "
            + "r0c5 674 1234 4, r0c6 783 1243 1, r0c7 892 1240 -5, r0c8 1006 1222 -13, r0c9 1115 1216 -17, "
            + "r1c0 155 1355 -2, r1c1 275 1369 -1, r1c2 390 1371 0, r1c3 506 1378 3, r1c4 620 1381 4, r1c5 733 1391 4, "
            + "r1c6 846 1390 1, r1c7 957 1378 -6, r1c8 1069 1370 -12, "
            + "r2c0 176 1508 7, r2c1 318 1514 5, r2c2 424 1521 5, r2c3 533 1532 4, r2c4 635 1530 3, r2c5 743 1544 2, "
            + "r2c6 861 1537 -1, r2c7 970 1526 -7, r2c8 1115 1517 -13, "
            + "r3c0 169 1661 13, r3c1 312 1658 8, r3c2 439 1666 3, r3c3 705 1689 -1, r3c4 985 1674 -4, r3c5 1128 1669 -9";

    private static double w(boolean cover) { return cover ? COVER_W : MAIN_W; }

    private static double h(boolean cover) { return cover ? COVER_H : MAIN_H; }

    private static Params params(Mode m, boolean cover) {
        Params p = new Params();
        double w = w(cover), h = h(cover);
        p.pitchX = m == Mode.FULL ? Math.min(7.4, (w - 2.4) / 10.15) : m == Mode.SPLIT ? 8.6 : cover ? 6.8 : 7.6;
        p.pitchY = p.pitchX * (cover ? 1.34 : 1.16);
        p.xMin = 1.2;
        p.xMax = w - 1.2;
        p.yMin = 9.1;
        p.yMax = 9.1 + h * (cover ? 0.40 : 0.50);
        return p;
    }

    private static Placed[] seen(Params p) {
        Map<String, KeySpec> spec = new HashMap<>();
        for (KeySpec k : Templates.full()) spec.put(k.slot, k);
        String[] keys = SEEN.split(", ");
        Placed[] out = new Placed[keys.length];
        double perMm = 420 / 25.4;
        for (int i = 0; i < keys.length; i++) {
            String[] f = keys[i].split(" ");
            KeySpec k = spec.get(f[0]);
            out[i] = new Placed(k.slot, Double.parseDouble(f[1]) / perMm, (1972 - Double.parseDouble(f[2])) / perMm,
                    -Math.toRadians(Double.parseDouble(f[3])), k.w * p.pitchX, k.h * p.pitchY, k.cluster, k.row, k.gx);
        }
        return out;
    }

    /** Fitted to somebody, and then pushed about key by key as typing tests used to. */
    private static Placed[] fitted(Mode m, Params p, boolean cover, int[] split, boolean[] shared, Random r) {
        ThumbProfile l = ThumbProfile.defaults(false, w(cover), h(cover)), q = ThumbProfile.defaults(true, w(cover), h(cover));
        l.pivotX += r.nextGaussian() * 4;
        q.pivotX += r.nextGaussian() * 4;
        l.pivotY += r.nextGaussian() * 4;
        q.pivotY += r.nextGaussian() * 4;
        Placed[] keys = LayoutSolver.solve(Templates.forMode(m, split, shared), m, l, q, null, null, p);
        for (Placed k : keys) {
            k.x += r.nextGaussian() * 0.7;
            k.y += r.nextGaussian() * 0.7;
            k.rot += r.nextGaussian() * 0.06;
        }
        return LayoutSolver.inOrder(keys, m, p);
    }

    private static Placed[] fitted(Mode m, Params p, boolean cover, Random r) {
        return fitted(m, p, cover, Templates.CLASSIC_SPLIT, null, r);
    }

    private static Placed key(Placed[] keys, String slot) {
        for (Placed q : keys) if (q.slot.equals(slot)) return q;
        throw new AssertionError(slot);
    }

    private static boolean letter(Placed q) {
        return q.row < 2 || q.row == 2 && !q.slot.equals("r2c0") && !q.slot.equals("r2c8");
    }

    /** Letters all one size, every gap in every row the same, and every row one smooth line. */
    private static void assertRegular(String name, Placed[] keys, Mode m) {
        Placed q0 = key(keys, "r0c0");
        for (Placed a : keys) {
            if (letter(a)) {
                assertEquals(name + ": " + a.slot + " is as wide as the others", q0.w, a.w, 1e-9);
                assertEquals(name + ": and as tall", q0.h, a.h, 1e-9);
            }
            Placed next = null;
            for (Placed b : keys) {
                if (b.row != a.row || b.x <= a.x || (m == Mode.SPLIT && b.cluster != a.cluster)) continue;
                if (next == null || b.x < next.x) next = b;
            }
            if (next == null) continue;
            double th = 0.5 * (a.rot + next.rot), c = Math.cos(th), s = Math.sin(th);
            double along = c * (next.x - a.x) + s * (next.y - a.y), step = -s * (next.x - a.x) + c * (next.y - a.y);
            assertEquals(name + ": " + a.slot + " and " + next.slot + " stand edge to edge", 0.5 * (a.w + next.w), along, 0.1);
            if (Math.abs(a.h - next.h) < 0.01) assertEquals(name + ": and on one line", 0, step, 0.1);
        }
    }

    private static void assertMirror(String name, Placed[] keys, String a, String b, Params p) {
        Placed l = key(keys, a), r = key(keys, b);
        assertEquals(name + ": " + a + " and " + b + " are as far from the sides", l.x - p.xMin, p.xMax - r.x, 1e-6);
        assertEquals(name + ": and as high", l.y, r.y, 1e-6);
        assertEquals(name + ": and turned the same, the other way round", l.rot, -r.rot, 1e-9);
        assertEquals(name + ": and as wide", l.w, r.w, 1e-6);
    }

    @Test public void theKeyboardInTheScreenshot() {
        Params p = params(Mode.FULL, true);
        Placed[] was = seen(p), now = Even.of(was, Mode.FULL, p);
        assertRegular("screenshot", now, Mode.FULL);
        for (int c = 0; c < 5; c++) assertMirror("screenshot", now, "r0c" + c, "r0c" + (9 - c), p);
        for (int c = 0; c < 4; c++) assertMirror("screenshot", now, "r1c" + c, "r1c" + (8 - c), p);
        for (int c = 0; c < 4; c++) assertMirror("screenshot", now, "r2c" + c, "r2c" + (8 - c), p);
        assertMirror("screenshot", now, "r3c0", "r3c5", p);

        // it still smiles as these thumbs had it do, but by the same amount on both sides
        double q = -Math.toDegrees(key(now, "r0c0").rot);
        assertTrue("q leans in by " + q, q > 4 && q < 9);
        assertTrue("and the middle of the row is lower", key(now, "r0c4").y < key(now, "r0c0").y - 1);
        // and it stands where they had it, as large as they had it
        double off = 0, up = 0;
        for (int i = 0; i < was.length; i++) {
            off += Geo.hypot(now[i].x - was[i].x, now[i].y - was[i].y) / was.length;
            up += (now[i].y - was[i].y) / was.length;
        }
        assertTrue("keys go a millimetre on average: " + off, off < 1.2);
        assertEquals("the keyboard goes neither up nor down", 0, up, 0.2);
        assertEquals("letters are as far apart as they were", (key(was, "r0c9").x - key(was, "r0c0").x) / 9, key(now, "r0c0").w, 0.15);
    }

    @Test public void theHalvesMirrorEachOther() {
        Random r = new Random(4);
        for (int i = 0; i < 12; i++) {
            Params p = params(Mode.SPLIT, false);
            p.convergingRows = i % 2 == 1;
            Placed[] now = Even.of(fitted(Mode.SPLIT, p, false, r), Mode.SPLIT, p);
            String name = "split " + i;
            assertRegular(name, now, Mode.SPLIT);
            for (int c = 0; c < 5; c++) assertMirror(name, now, "r0c" + c, "r0c" + (9 - c), p);
            for (int c = 0; c < 4; c++) assertMirror(name, now, "r1c" + c, "r1c" + (8 - c), p);
            for (int c = 0; c < 4; c++) assertMirror(name, now, "r2c" + c, "r2c" + (8 - c), p); // Shift and Backspace, z and m...
            assertMirror(name, now, "r3c0", "r3c5", p); // 123 and Enter
            assertEquals(name + ": the space keys are alike", key(now, Templates.SPACE_L).w, key(now, Templates.SPACE_R).w, 1e-9);
        }
    }

    @Test public void keysStandInColumnsAndRowsEndOnOneLine() {
        Random r = new Random(5);
        for (Mode m : new Mode[]{Mode.SPLIT, Mode.ONE_LEFT, Mode.ONE_RIGHT}) {
            boolean cover = m != Mode.SPLIT;
            Params p = params(m, cover);
            Placed[] now = Even.of(fitted(m, p, cover, r), m, p);
            double q = key(now, "r0c0").x - key(now, "r0c0").w / 2, o = key(now, "r0c9").x + key(now, "r0c9").w / 2;
            for (String slot : new String[]{"r2c0", "r3c0"}) assertEquals(m + ": " + slot + " begins under Q", q, key(now, slot).x - key(now, slot).w / 2, 1e-6);
            for (String slot : new String[]{"r2c8", "r3c5"}) assertEquals(m + ": " + slot + " ends under P", o, key(now, slot).x + key(now, slot).w / 2, 1e-6);
            assertEquals(m + ": the emoji key is under Z", key(now, "r2c1").x, key(now, "r3c1").x, 1e-6);
            assertEquals(m + ": the comma is under X", key(now, "r2c2").x, key(now, "r3c2").x, 1e-6);
            assertEquals(m + ": the period is under M", key(now, "r2c7").x, key(now, "r3c4").x, 1e-6);
        }
    }

    @Test public void rowsCurveOrRunStraightAndNothingBetween() {
        Random r = new Random(6);
        for (Mode m : new Mode[]{Mode.SPLIT, Mode.ONE_RIGHT}) {
            boolean cover = m != Mode.SPLIT;
            Params p = params(m, cover);
            for (Placed q : Even.of(fitted(m, p, cover, r), m, p)) assertEquals(m + " " + q.slot + " is level", 0, q.rot, 0);
            p.convergingRows = true;
            Placed[] fan = Even.of(fitted(m, p, cover, r), m, p);
            double lean = 0;
            for (Placed q : fan) lean = Math.max(lean, Math.abs(Math.toDegrees(q.rot)));
            assertTrue(m + ": rows that fan can be seen to: " + lean, lean > 2 && lean <= 18.01);
        }
        // a curved keyboard that bends by next to nothing only looks crooked
        Params p = params(Mode.FULL, true);
        Placed[] flat = Even.of(seen(p), Mode.FULL, p);
        for (Placed q : flat) {
            double x = q.x - 0.5 * COVER_W;
            q.y = key(flat, "r3c5").y + (3 - q.row) * p.pitchY + 0.0001 * x * x;
            q.rot = 0.0002 * x;
        }
        for (Placed q : Even.of(flat, Mode.FULL, p)) assertEquals(q.slot + " is level", 0, q.rot, 0);
    }

    @Test public void theFitIsKept() {
        Params p = params(Mode.FULL, true);
        Placed[] was = seen(p), base = Even.of(was, Mode.FULL, p);
        // thumbs that want it higher get it higher
        Placed[] up = new Placed[was.length], wide = new Placed[was.length], bent = new Placed[was.length];
        double mid = 0.5 * COVER_W;
        for (int i = 0; i < was.length; i++) {
            Placed q = was[i];
            up[i] = new Placed(q.slot, q.x, q.y + 1.5, q.rot, q.w, q.h, q.cluster, q.row, q.gx);
            wide[i] = new Placed(q.slot, mid + 1.05 * (q.x - mid), q.y, q.rot, q.w, q.h, q.cluster, q.row, q.gx);
            bent[i] = new Placed(q.slot, q.x, q.y + 0.0015 * (q.x - mid) * (q.x - mid), q.rot + 0.003 * (q.x - mid), q.w, q.h, q.cluster, q.row, q.gx);
        }
        assertEquals(1.5, key(Even.of(up, Mode.FULL, p), "r1c4").y - key(base, "r1c4").y, 0.02);
        assertEquals(1.05, key(Even.of(wide, Mode.FULL, p), "r1c4").w / key(base, "r1c4").w, 0.01);
        assertTrue(Math.abs(key(Even.of(bent, Mode.FULL, p), "r0c0").rot) > 1.4 * Math.abs(key(base, "r0c0").rot));
    }

    @Test public void itIsAtRestAndOnTheScreen() {
        Random r = new Random(7);
        for (int i = 0; i < 80; i++) {
            Mode m = Mode.values()[i % 4];
            boolean cover = m != Mode.SPLIT && r.nextInt(3) > 0;
            Params p = params(m, cover);
            p.pitchX = Math.min(p.pitchX * (0.8 + 0.5 * r.nextDouble()), m == Mode.FULL ? (w(cover) - 2.4) / 10.15 : m == Mode.SPLIT ? (w(cover) - 14.4) / 13 : cover ? (w(cover) - 2.4) / 10.6 : 9);
            p.pitchY = Math.min(p.pitchY * (0.85 + 0.4 * r.nextDouble()), (p.yMax - p.yMin) / 4.35);
            p.convergingRows = r.nextInt(3) == 0;
            p.verticalCenterSpace = r.nextInt(3) == 0;
            p.comfortWeight = 1.6 * r.nextDouble();
            int[] split = {4 + r.nextInt(3), 4 + r.nextInt(2), 3 + r.nextInt(3)};
            boolean[] shared = {r.nextBoolean(), r.nextBoolean(), r.nextBoolean()};
            Placed[] now = Even.of(fitted(m, p, cover, split, shared, r), m, p);
            String name = m + " " + i + " split " + split[0] + split[1] + split[2];
            assertRegular(name, now, m);
            assertSame(name + ": asked again it changes nothing", now, Even.of(now, m, p));
            assertSame(name + ": and the rule about rows agrees", now, LayoutSolver.inOrder(now, m, p));
            for (Placed q : now) {
                double c = Math.abs(Math.cos(q.rot)), s = Math.abs(Math.sin(q.rot));
                double ex = 0.5 * (q.w * c + q.h * s), ey = 0.5 * (q.w * s + q.h * c);
                assertTrue(name + " " + q.slot + " from " + (q.x - ex) + " to " + (q.x + ex), q.x - ex > p.xMin - 0.01 && q.x + ex < p.xMax + 0.01);
                assertTrue(name + " " + q.slot + " from " + (q.y - ey) + " to " + (q.y + ey), q.y - ey > p.yMin - 0.01 && q.y + ey < p.yMax + 0.01);
                if (m == Mode.SPLIT) assertTrue(name + ": the halves are apart", q.cluster == 0 ? q.x + ex < 0.5 * MAIN_W : q.x - ex > 0.5 * MAIN_W);
            }
        }
    }

    @Test public void aTallSpaceKeyIsLevelWithItsRowAtTheTop() {
        Params p = params(Mode.SPLIT, false);
        p.verticalCenterSpace = true;
        Placed[] now = Even.of(fitted(Mode.SPLIT, p, false, new Random(8)), Mode.SPLIT, p);
        Placed space = key(now, Templates.SPACE_L), comma = key(now, "r3c2");
        assertEquals("tall", 1.45, space.h / comma.h, 0.001);
        assertEquals("level at the top", comma.y + comma.h / 2, space.y + space.h / 2, 1e-6);
    }

    /** What thumbs know about a key goes with it, half way at first, and what they do from then on soon outweighs it. */
    @Test public void touchAreasStayWithTheThumbs() {
        ThumbProfile l = ThumbProfile.defaults(false, COVER_W, COVER_H), r = ThumbProfile.defaults(true, COVER_W, COVER_H);
        AdaptiveModel m = new AdaptiveModel(l, r);
        Placed was = new Placed("r1c3", 30, 30, 0, 7, 9, 0, 1, 4), now = new Placed("r1c3", 32, 30, 0, 7, 9, 0, 1, 4);
        Placed half = new Placed("r1c3", 31, 30, 0, 7, 9, 0, 1, 4), seldom = new Placed("r2c1", 31, 20, 0, 7, 9, 0, 2, 2);
        m.most = AdaptiveModel.LEAN_FAR;
        for (int i = 0; i < 300; i++) m.recordTap("r1c3", 30, 30, was.x, was.y, 7, 9, Double.NaN, 0, l, r);
        m.habit.put("r1c3", new double[2]);
        m.habit.put("r2c1", new double[2]);
        m.rebase(new Placed[]{half, seldom}, new Placed[]{now, new Placed("r2c1", 32, 20, 0, 7, 9, 0, 2, 2)});
        m.doubt();
        assertEquals("half way back to where it was", -1, m.area(now, 7, 9)[0], 0.01);
        assertEquals("a key nobody has typed yet too", -1, m.area(new Placed("r2c1", 32, 20, 0, 7, 9, 0, 2, 2), 7, 9)[0], 0.01);
        for (int i = 0; i < 60; i++) m.recordTap("r1c3", 30, 30, now.x, now.y, 7, 9, Double.NaN, 0, l, r);
        assertTrue("thumbs that go on as before keep it there: " + m.area(now, 7, 9)[0], m.area(now, 7, 9)[0] < -1.6);
        m.stay();
        for (int i = 0; i < 200; i++) m.recordTap("r1c3", 32, 30, now.x, now.y, 7, 9, Double.NaN, 0, l, r);
        assertTrue("and ones that go by what they see bring it to the key: " + m.area(now, 7, 9)[0], m.area(now, 7, 9)[0] > -0.5);
        for (int i = 0; i < 20; i++) m.stay();
        assertEquals("where nobody types, the old place is forgotten", 0, m.area(new Placed("r2c1", 32, 20, 0, 7, 9, 0, 2, 2), 7, 9)[0], 1e-9);
        // a wide key is hit wherever is handiest: its ends don't go there
        Placed space = new Placed("r3c3", 38, 12, 0, 28, 9, 0, 3, 5.5);
        for (int i = 0; i < 80; i++) m.recordTap("r3c3", 44, 13, space.x, space.y, 7, 9, Double.NaN, 1, l, r);
        assertEquals(0, m.area(space, 7, 9)[0], 0);
        assertTrue(m.area(space, 7, 9)[1] > 0.8);
    }
}
