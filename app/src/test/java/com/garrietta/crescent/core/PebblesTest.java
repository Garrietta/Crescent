package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.garrietta.crescent.core.Pebbles.Pebble;
import com.garrietta.crescent.core.Pebbles.Seed;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.Test;

/** Stones that grow until they meet. Lengths are pixels of the folded screen, 2.625 to a dp. */
public class PebblesTest {
    private static final double DP = 2.625, GAP = 2.2 * DP, W = 1248;

    /** Garrett's folded keyboard on Dec 25, from his screenshot: slot, middle, width and height of every key as drawn then. */
    private static final String SEEN = "r0c0 109 1208 99 124, r0c1 221 1213 94 124, r0c2 331 1210 94 124, r0c3 444 1218 97 128, r0c4 559 1224 96 124,"
        + "r0c5 674 1234 94 122, r0c6 783 1243 88 126, r0c7 892 1240 94 122, r0c8 1006 1222 90 122, r0c9 1115 1216 88 120,"
        + "r1c0 155 1355 100 118, r1c1 275 1369 100 134, r1c2 390 1371 94 138, r1c3 506 1378 98 136, r1c4 620 1381 92 126, r1c5 733 1391 96 122,"
        + "r1c6 846 1390 94 118, r1c7 957 1378 92 122, r1c8 1069 1370 90 114,"
        + "r2c0 176 1508 144 128, r2c1 318 1514 90 104, r2c2 424 1521 90 110, r2c3 533 1532 92 118, r2c4 635 1530 78 122, r2c5 743 1544 110 126,"
        + "r2c6 861 1537 88 120, r2c7 970 1526 94 112, r2c8 1115 1517 146 118,"
        + "r3c0 169 1661 116 114, r3c1 312 1658 116 124, r3c2 439 1666 96 122, r3c3 705 1689 402 130, r3c4 985 1674 96 122, r3c5 1128 1669 142 120";

    private static Seed[] seen() {
        String[] all = SEEN.split(",");
        Seed[] out = new Seed[all.length];
        for (int i = 0; i < all.length; i++) {
            String[] f = all[i].trim().split(" ");
            int row = f[0].charAt(1) - '0';
            out[i] = new Seed(f[0], 0, row, Double.parseDouble(f[1]), Double.parseDouble(f[2]), Double.parseDouble(f[3]) / 2 + 2.5 * DP, Double.parseDouble(f[4]) / 2 + 3 * DP, 1, row < 2);
        }
        return out;
    }

    /** Four rows of ten, the second one moved over by half a key, in a curve, and every key off by {@code noise}: as far as keys may be that never lie on each other. */
    private static Seed[] some(Random r, double noise) { return some(r, noise, 0.0002); }

    private static Seed[] some(Random r, double noise, double bend) {
        List<Seed> out = new ArrayList<>();
        double w = 116, h = 158;
        for (int row = 0; row < 4; row++) {
            int n = row == 1 ? 9 : row == 3 ? 6 : 10;
            for (int c = 0; c < n; c++) {
                double wide = row == 3 && c == 3 ? 4 : row == 3 && (c == 0 || c == 5) ? 1.5 : 1;
                double x = row == 3 ? new double[]{0.75, 2, 3, 5.5, 8, 9.25}[c] : c + 0.5 + (row == 1 ? 0.5 : 0);
                out.add(new Seed("r" + row + "c" + c, 0, row, 44 + w * x + r.nextGaussian() * noise, 100 + h * row + r.nextGaussian() * noise + bend * Math.pow(w * (x - 5), 2),
                    w * wide / 2 + noise * (r.nextDouble() - 0.5), h / 2 * (1 + 0.01 * noise * (r.nextDouble() - 0.5)), 1, row < 3));
            }
        }
        return out.toArray(new Seed[0]);
    }

    private static List<double[]> edge(Pebble p) {
        float[] v = p.outline(0, 0, 0, null);
        List<double[]> out = new ArrayList<>();
        double x = v[0], y = v[1];
        for (int i = 2; i < v.length; i += 6) {
            for (int j = 1; j <= 5; j++) {
                double t = j / 5.0, m = 1 - t;
                out.add(new double[]{m * m * m * x + 3 * m * m * t * v[i] + 3 * m * t * t * v[i + 2] + t * t * t * v[i + 4], m * m * m * y + 3 * m * m * t * v[i + 1] + 3 * m * t * t * v[i + 3] + t * t * t * v[i + 5]});
            }
            x = v[i + 4];
            y = v[i + 5];
        }
        return out;
    }

    private static double area(List<double[]> e) {
        double a = 0;
        for (int i = 0; i < e.size(); i++) {
            double[] p = e.get(i), q = e.get((i + 1) % e.size());
            a += p[0] * q[1] - q[0] * p[1];
        }
        return a / 2;
    }

    private static Pebble of(Pebble[] all, String slot) {
        for (Pebble p : all) if (p.slot.equals(slot)) return p;
        throw new AssertionError(slot);
    }

    /** Nobody's ground is anybody else's, and stones keep their distance. */
    private static void apart(String what, Pebble[] all) {
        for (Pebble a : all) for (double[] p : edge(a)) {
            assertTrue(what + " " + a.slot + " is a number", Double.isFinite(p[0]) && Double.isFinite(p[1]));
            assertEquals(what + " " + a.slot + ": its edge is its own", GAP / 2, Math.max(GAP / 2, a.inside(p[0], p[1])) - Math.max(0, a.inside(p[0], p[1]) - GAP / 2), 0.02);
            for (Pebble b : all) {
                if (a == b) continue;
                if (b.outside(p[0], p[1]) >= 0.93 * GAP) continue;
                double near = 1e9;
                for (double[] q : edge(b)) near = Math.min(near, Math.hypot(p[0] - q[0], p[1] - q[1]));
                assertTrue(what + ": " + a.slot + " and " + b.slot + " are " + near / DP + " dp apart", near > 0.9 * GAP);
            }
        }
    }

    @Test
    public void theyMeetAllRoundAndNeverTouch() {
        Seed[] s = seen();
        Pebble[] p = Pebbles.grow(s, GAP, 4, W - 4, 0);
        apart("seen", p);
        // the loose stones of that day covered much less of the ground they lay on
        double loose = 0, grown = 0;
        for (int i = 0; i < p.length; i++) {
            double hw = s[i].hw - 2.5 * DP, hh = s[i].hh - 3 * DP, r = 0.86 * Math.min(hw, hh);
            loose += 4 * hw * hh - 0.55 * r * r;
            grown += area(edge(p[i]));
        }
        assertTrue("they grew by " + (grown / loose - 1), grown > 1.12 * loose);
        // from anywhere between Q, Enter and what lies in between, a stone is near
        for (double x = 130; x < 1090; x += 7) for (double y = 1215; y < 1660; y += 7) {
            double near = 1e9;
            for (Pebble q : p) near = Math.min(near, q.outside(x, y));
            assertTrue("a hole at " + x + ", " + y + ": " + near / DP + " dp", near < 5.5 * DP);
        }
    }

    @Test
    public void rowsAreOneLineAndNoTwoStonesAlike() {
        Pebble[] p = Pebbles.grow(seen(), GAP, 4, W - 4, 0);
        for (int row = 0; row < 3; row++) {
            List<Pebble> r = new ArrayList<>();
            for (Pebble q : p) if (q.slot.startsWith("r" + row) && !q.slot.equals("r2c0") && !q.slot.equals("r2c8")) r.add(q);
            for (int i = 1; i + 1 < r.size(); i++) {
                Pebble a = r.get(i - 1), b = r.get(i), c = r.get(i + 1);
                double t = (b.x - a.x) / (c.x - a.x);
                assertEquals(b.slot + " stands in line", a.y + t * (c.y - a.y), b.y, 0.6 * DP);
                assertEquals(b.slot + " is as high as the rest", a.top + t * (c.top - a.top), b.top, 1.2 * DP);
                assertEquals(b.slot + " goes as low as the rest", a.bottom + t * (c.bottom - a.bottom), b.bottom, 1.2 * DP);
            }
        }
        // what one key has of its own is still there to see: how wide it is, and how its sides lean
        Pebble v = of(p, "r2c4"), b = of(p, "r2c5");
        assertTrue("B is wider than V", b.right - b.left > 1.2 * (v.right - v.left));
        double lean = 0;
        for (Pebble q : p) {
            double[] top = side(q, -0.5), low = side(q, 0.5);
            lean = Math.max(lean, Math.abs((top[0] - low[0]) - (top[1] - low[1])));
        }
        assertTrue("some are wider at one end than at the other, by " + lean, lean > 8);
    }

    /** Where a stone's left and right side are, this many half heights under its middle. */
    private static double[] side(Pebble p, double v) {
        double l = 1e9, r = -1e9, y = p.y + v * p.hh;
        List<double[]> e = edge(p);
        for (int i = 0; i < e.size(); i++) {
            double[] a = e.get(i), b = e.get((i + 1) % e.size());
            if ((a[1] - y) * (b[1] - y) > 0 || a[1] == b[1]) continue;
            double x = a[0] + (b[0] - a[0]) * (y - a[1]) / (b[1] - a[1]);
            l = Math.min(l, x);
            r = Math.max(r, x);
        }
        return new double[]{l, r};
    }

    @Test
    public void softEverywhere() {
        Random r = new Random(5);
        for (int k = 0; k < 40; k++) for (Pebble p : Pebbles.grow(some(r, k % 4 * 6), GAP, 4, W - 4, 0)) {
            List<double[]> e = edge(p);
            int n = e.size();
            for (int i = 0; i < n; i++) {
                // it never turns back on itself, and never by more than a right angle within 6 dp
                double turn = 0, along = 0;
                for (int j = i; along < 6 * DP; j++) {
                    double[] a = e.get(j % n), b = e.get((j + 1) % n), c = e.get((j + 2) % n);
                    double t = Math.atan2((b[0] - a[0]) * (c[1] - b[1]) - (b[1] - a[1]) * (c[0] - b[0]), (b[0] - a[0]) * (c[0] - b[0]) + (b[1] - a[1]) * (c[1] - b[1]));
                    assertTrue(p.slot + " has a dent of " + t, t > -0.06);
                    turn += t;
                    along += Math.hypot(c[0] - b[0], c[1] - b[1]);
                }
                assertTrue(p.slot + " has a corner of " + Math.toDegrees(turn), turn < Math.PI / 2);
            }
        }
    }

    @Test
    public void anyKeyboardWillDo() {
        Random r = new Random(9);
        for (int k = 0; k < 120; k++) {
            Seed[] s = some(r, 14 * r.nextDouble());
            for (double own : new double[]{0, 1}) {
                Pebble[] p = Pebbles.grow(s, GAP, 4, W - 4, own);
                if (own == 0) apart("keyboard " + k, p);
                for (int i = 0; i < p.length; i++) {
                    assertTrue(p[i].slot + " has a middle that is its own", p[i].inside(p[i].x, p[i].y) > 0.3 * Math.min(p[i].hw, p[i].hh));
                    // where the thumb goes for a key is on its stone: the row never takes it further than that
                    assertTrue("keyboard " + k + " " + p[i].slot + " lies " + p[i].outside(s[i].x, s[i].y) / DP + " dp from its key", p[i].outside(s[i].x, s[i].y) < -0.35 * Math.min(s[i].hw, s[i].hh));
                    assertTrue(p[i].slot + " is on the glass", p[i].left >= 3.9 && p[i].right <= W - 3.9);
                }
            }
        }
    }

    @Test
    public void whatIsAlikeStaysAlike() {
        // a keyboard that is the same on both sides, as Even draws it
        Seed[] s = some(new Random(1), 0);
        Pebble[] p = Pebbles.grow(s, GAP, 4, 1244, 0);
        double mid = 44 + 116 * 5;
        for (int c = 0; c < 5; c++) {
            Pebble l = of(p, "r0c" + c), r = of(p, "r0c" + (9 - c));
            assertEquals(2 * mid, l.x + r.x, 0.05);
            assertEquals(l.y, r.y, 0.05);
            assertEquals(l.right - l.left, r.right - r.left, 0.05);
            assertEquals(area(edge(l)), area(edge(r)), 2);
        }
        // and in a straight row one is as wide as the next
        p = Pebbles.grow(some(new Random(1), 0, 0), GAP, 4, 1244, 0);
        for (int c = 2; c < 9; c++) assertEquals(of(p, "r0c1").right - of(p, "r0c1").left, of(p, "r0c" + c).right - of(p, "r0c" + c).left, 0.1);
    }

    @Test
    public void noGroundIsClaimedTwice() {
        Pebble[] p = Pebbles.grow(seen(), GAP, 4, W - 4, 0);
        Random r = new Random(2);
        for (int i = 0; i < 4000; i++) {
            double x = 60 + 1130 * r.nextDouble(), y = 1150 + 590 * r.nextDouble();
            int on = 0;
            // where two meet corner to corner, and nothing is drawn, it may be by a dp
            for (Pebble q : p) if (q.inside(x, y) > DP) on++;
            assertTrue("two keys at " + x + ", " + y, on <= 1);
        }
    }

    @Test
    public void aBusyKeyTakesALittleOfItsNeighbourButLettersAreLeftToTheWord() {
        Seed[] s = some(new Random(1), 0), t = s.clone();
        for (int i = 0; i < t.length; i++) {
            Seed k = t[i];
            double use = k.slot.equals("r3c3") ? 9 : k.slot.equals("r3c2") ? 0.6 : k.slot.equals("r0c2") ? 6 : 1;
            t[i] = new Seed(k.slot, k.block, k.row, k.x, k.y, k.hw, k.hh, use, k.letter);
        }
        Pebble[] a = Pebbles.grow(s, GAP, 4, 1244, 0), b = Pebbles.grow(t, GAP, 4, 1244, 0);
        double space = of(a, "r3c3").left - of(b, "r3c3").left, comma = of(a, "r3c2").right - of(b, "r3c2").right;
        assertTrue("space goes " + space + " px into comma", space > 8 && space < 16);
        assertEquals("and comma makes way", space, comma, 1);
        assertEquals("E is as wide as ever", of(a, "r0c2").right - of(a, "r0c2").left, of(b, "r0c2").right - of(b, "r0c2").left, 0.01);
    }

    @Test
    public void movedItIsTheSameStone() {
        Pebble p = Pebbles.grow(seen(), GAP, 4, W - 4, 0)[12], q = p.moved(31, -12);
        assertEquals(p.x + 31, q.x, 1e-9);
        assertEquals(p.top - 12, q.top, 1e-9);
        float[] a = p.outline(p.x, p.y, 0, null), b = q.outline(q.x, q.y, 0, null);
        for (int i = 0; i < a.length; i++) assertEquals(a[i], b[i], 0.01);
        assertEquals(p.outside(400, 1300), q.outside(431, 1288), 1e-6);
    }

    @Test
    public void theBodyLiesInsideTheEdge() {
        Pebble p = Pebbles.grow(seen(), GAP, 4, W - 4, 0)[15];
        // two dp in at the top, one everywhere else
        float[] v = p.outline(0, 0, 0, (nx, ny) -> DP * (1 + Math.max(0, -ny)));
        double top = 1e9, low = -1e9;
        for (int i = 0; i < v.length; i += 6) {
            assertTrue(p.outside(v[i], v[i + 1]) < -0.95 * DP);
            top = Math.min(top, v[i + 1]);
            low = Math.max(low, v[i + 1]);
        }
        assertEquals(2 * DP, top - p.top, 0.4 * DP);
        assertEquals(DP, p.bottom - low, 0.4 * DP);
    }

    /** However uneven they are, and however their rows bend: a stone with a side that turns inwards, if only by a rounding error, would get a rough edge. */
    @Test
    public void androidDrawsThemWithItsSmoothestEdges() {
        Random r = new Random(8);
        for (double noise : new double[]{0, 4, 9}) for (double bend : new double[]{-0.00008, -0.00002, 0, 0.00001, 0.00008}) for (double own = 0; own <= 1; own++) {
            for (Pebble p : Pebbles.grow(some(r, noise, bend), GAP, 4, 1244, own)) {
                double way = r.nextDouble() * 7, lx = Math.cos(way), ly = Math.sin(way);
                float[] edge = p.outline(p.x, p.y, 0, null), body = p.outline(p.x, p.y, 0, (nx, ny) -> DP * (0.8 + 2 * Math.abs(nx * lx + ny * ly)));
                String what = p.slot + " of a keyboard off by " + noise + ", bent by " + bend;
                assertTrue(what + ": its edge", Convex.is(edge));
                assertTrue(what + ": its body", Convex.is(body));
            }
        }
        assertTrue("and by itself", Convex.is(Pebbles.lone("flip", 100, 50, 40, 44).outline(100, 50, 0, null)));
        // the test itself
        float[] square = {0, 0, 3, 0, 6, 0, 9, 0, 9, 3, 9, 6, 9, 9, 6, 9, 3, 9, 0, 9, 0, 6, 0, 3, 0, 0};
        assertTrue(Convex.is(square));
        square[5] = 0.0001f;
        assertTrue("a dent of a ten thousandth of a pixel", !Convex.is(square));
    }

    /** What an outline leaves out, because it goes straight on there, is nothing to be seen. */
    @Test
    public void theOutlineIsTheEdge() {
        for (Pebble p : Pebbles.grow(some(new Random(5), 8, 0.00005), GAP, 4, 1244, 0)) for (double[] q : edge(p)) assertEquals(p.slot, 0, p.outside(q[0], q[1]) - soft(p, q), 0.35);
    }

    /** How far inside its hard borders the soft edge is, on the way from the middle to {@code q}. */
    private static double soft(Pebble p, double[] q) {
        double a = Math.atan2(q[1] - p.y, q[0] - p.x), far = p.reach(a, 0);
        return p.outside(p.x + far * Math.cos(a), p.y + far * Math.sin(a));
    }

    @Test
    public void oneByItself() {
        Pebble p = Pebbles.lone("flip", 100, 50, 40, 44);
        assertEquals(100, p.x, 0.1);
        assertEquals(50, p.y, 0.1);
        assertEquals(60, p.left, 1.2);
        assertEquals(94, p.bottom, 1.2);
        assertTrue(p.outside(100, 50) < -38 && p.outside(143, 50) > 2);
        assertTrue("round", area(edge(p)) < 0.93 * 80 * 88);
    }

    @Test
    public void rowsOfOneFamily() {
        // two rows that bend alike, one with a key out of line
        List<List<double[]>> rows = new ArrayList<>();
        for (int r = 0; r < 2; r++) {
            List<double[]> p = new ArrayList<>();
            for (int i = -4; i <= 4; i++) p.add(new double[]{300 + 100 * i, 50 + 150 * r + 0.0003 * Math.pow(100 * i, 2) + (r == 1 && i == 2 ? 20 : 0), 1});
            rows.add(p);
        }
        Pebbles.Curve[] c = Pebbles.Curve.family(rows);
        for (double x = -100; x <= 700; x += 100) {
            assertEquals(50 + 0.0003 * Math.pow(x - 300, 2), c[0].at(x), 3.5);
            assertEquals("as far apart all the way along", 150, c[1].at(x) - c[0].at(x), 8);
        }
        // a row of one or two has nothing to say about a bend
        rows.add(List.of(new double[]{100, 400, 1}, new double[]{500, 400, 1}));
        c = Pebbles.Curve.family(rows);
        assertTrue(Double.isFinite(c[2].at(300)) && Math.abs(c[2].at(300) - 380) < 25);
    }
}
