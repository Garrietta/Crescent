package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.garrietta.crescent.core.LayoutSolver.Mode;
import com.garrietta.crescent.core.LayoutSolver.Params;
import com.garrietta.crescent.core.LayoutSolver.Placed;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

/**
 * Keys that somebody knows go where they are sent, and nowhere else. The solver used to be asked for
 * this: a key sent 0.6 mm up went 0.1 mm up and 0.6 mm to the side, and the half that nobody had
 * sent anywhere went 2 mm.
 */
public class MovesTest {
    private static final double COVER_W = 75.5, COVER_H = 119.3, MAIN_W = 144.7, MAIN_H = 109.1;

    private static double w(Mode m) { return m == Mode.SPLIT ? MAIN_W : COVER_W; }

    private static double h(Mode m) { return m == Mode.SPLIT ? MAIN_H : COVER_H; }

    private static Params params(Mode m, double pitch) {
        Params p = new Params();
        p.pitchX = pitch;
        p.pitchY = pitch * 1.3;
        p.xMin = 1.2;
        p.xMax = w(m) - 1.2;
        p.yMin = 8;
        p.yMax = 8 + 0.5 * h(m);
        return p;
    }

    private static Placed[] solved(Mode m, Params p) {
        return LayoutSolver.solve(Templates.forMode(m), m, ThumbProfile.defaults(false, w(m), h(m)),
                ThumbProfile.defaults(true, w(m), h(m)), null, null, p);
    }

    private static Placed key(Placed[] keys, String slot) {
        for (Placed q : keys) if (q.slot.equals(slot)) return q;
        throw new AssertionError(slot);
    }

    /** The largest and smallest distance between neighbours in a row, as a share of what it was. */
    private static double[] spacing(Mode m, Placed[] was, Placed[] now) {
        double least = 9, most = 0;
        for (Placed a : was) {
            Placed next = null;
            for (Placed b : was) {
                if (b.row != a.row || b.gx <= a.gx || (m == Mode.SPLIT && b.cluster != a.cluster)) continue;
                if (next == null || b.gx < next.gx) next = b;
            }
            if (next == null) continue;
            Placed c = key(now, a.slot), d = key(now, next.slot);
            double share = Geo.hypot(d.x - c.x, d.y - c.y) / Geo.hypot(next.x - a.x, next.y - a.y);
            least = Math.min(least, share);
            most = Math.max(most, share);
        }
        return new double[]{least, most};
    }

    @Test
    public void everyLayoutGrowsAndShrinksInOnePiece() {
        for (Mode m : Mode.values()) {
            for (double[] s : new double[][]{{0.85, 0.85}, {0.95, 1.1}, {1.06, 0.94}}) {
                Params p = params(m, 6.6), next = params(m, 6.6);
                next.pitchX *= s[0];
                next.pitchY *= s[1];
                Placed[] was = solved(m, p);
                double x0 = was[0].x, w0 = was[0].w;
                Placed[] now = Moves.reach(was, m, next, s[0], s[1], Moves.STAY, Moves.STAY, true);
                String what = m + " " + s[0] + " x " + s[1];
                assertEquals(was.length, now.length);
                for (int i = 0; i < was.length; i++) {
                    assertTrue(was[i] != now[i]);
                    assertEquals(was[i].slot, now[i].slot);
                    assertEquals(was[i].cluster, now[i].cluster);
                    assertEquals(what, was[i].w * s[0], now[i].w, 1e-9);
                    assertEquals(what, was[i].h * s[1], now[i].h, 1e-9);
                }
                double[] gaps = spacing(m, was, now);
                assertTrue(what + ": keys stay as far apart as they are wide " + gaps[0] + ".." + gaps[1],
                        gaps[0] > s[0] - 0.05 && gaps[1] < s[0] + 0.05);
                assertEquals("the saved keys are left alone", x0, was[0].x, 0);
                assertEquals(w0, was[0].w, 0);
            }
        }
    }

    @Test
    public void whatStandsAtAnEdgeStaysThere() {
        Params p = params(Mode.SPLIT, 6.6);
        Placed[] was = solved(Mode.SPLIT, p);
        Placed[] now = Moves.reach(was, Mode.SPLIT, params(Mode.SPLIT, 5.6), 5.6 / 6.6, 5.6 / 6.6, Moves.STAY, Moves.STAY, true);
        assertEquals(edge(was, 0, -1), edge(now, 0, -1), 0.9); // from its middle it would be 2.6
        assertEquals(edge(was, 1, 1), edge(now, 1, 1), 0.9);
    }

    /** The outermost edge of a half, to the left (-1) or right (1). */
    private static double edge(Placed[] keys, int half, int side) {
        double e = -1e9;
        for (Placed q : keys) if (q.cluster == half) e = Math.max(e, side * q.x + q.w / 2);
        return side * e;
    }

    @Test
    public void aSizeAndBackIsWhereItWas() {
        for (Mode m : Mode.values()) {
            Params p = params(m, 6.4), larger = params(m, 6.4 * 1.05);
            Placed[] was = solved(m, p);
            Placed[] back = Moves.reach(Moves.reach(was, m, larger, 1.05, 1.05, Moves.STAY, Moves.STAY, true), m, p, 1 / 1.05, 1 / 1.05, Moves.STAY, Moves.STAY, true);
            double off = 0;
            for (Placed q : back) off += Geo.hypot(q.x - key(was, q.slot).x, q.y - key(was, q.slot).y) / was.length;
            assertTrue(m + ": " + off, off < 0.5);
        }
    }

    @Test
    public void aHalfGoesWhereItsThumbGoesAndTheOtherStays() {
        Params p = params(Mode.SPLIT, 6.6);
        Placed[] was = solved(Mode.SPLIT, p);
        Placed[] now = Moves.reach(was, Mode.SPLIT, p, 1, 1, Moves.STAY, (x, y) -> new double[]{-2, 0.9}, false);
        for (Placed q : now) {
            Placed o = key(was, q.slot);
            assertEquals(q.slot, o.x - (q.cluster == 1 ? 2 : 0), q.x, 1e-6);
            assertEquals(q.slot, o.y + (q.cluster == 1 ? 0.9 : 0), q.y, 1e-6);
        }
    }

    /** Sent off the screen, a half stops at the edge. It draws in a little on the way, evenly, so its far keys still come nearer to where they were sent. */
    @Test
    public void aHalfDrawsInAndStopsAtTheEdge() {
        for (Mode m : new Mode[]{Mode.SPLIT, Mode.FULL}) {
            Params p = params(m, 6.6);
            Placed[] was = solved(m, p);
            for (double[] go : new double[][]{{9, 0}, {1.2, 0}, {0, -9}}) {
                Placed[] now = Moves.reach(was, m, p, 1, 1, m == Mode.FULL ? (x, y) -> go : Moves.STAY, (x, y) -> go, false);
                String what = m + " " + go[0] + ", " + go[1];
                for (Placed q : now) {
                    if (m == Mode.SPLIT && q.cluster != 1) continue;
                    double ex = 0.5 * (q.w * Math.abs(Math.cos(q.rot)) + q.h * Math.abs(Math.sin(q.rot)));
                    double ey = 0.5 * (q.w * Math.abs(Math.sin(q.rot)) + q.h * Math.abs(Math.cos(q.rot)));
                    assertTrue(what + " " + q.slot, q.x + ex <= p.xMax + 0.02 && q.y - ey >= p.yMin - 0.02);
                    Placed o = key(was, q.slot);
                    assertTrue(what + ": nothing goes back " + q.slot, go[0] > 0 ? q.x > o.x - 0.02 : q.y < o.y + 0.02);
                }
                double[] gaps = spacing(m, was, now);
                assertTrue(what + ": evenly " + gaps[0] + ".." + gaps[1], gaps[0] > 0.94 && gaps[1] < 1.02);
            }
        }
    }

    /** Two thumbs that ask for the opposite must not break a keyboard that is in one piece. */
    @Test
    public void aKeyboardInOnePieceStaysInOnePiece() {
        Params p = params(Mode.FULL, 6.4);
        Placed[] was = solved(Mode.FULL, p);
        for (double d : new double[]{-1.2, 1.2}) {
            Placed[] now = Moves.reach(was, Mode.FULL, p, 1, 1, (x, y) -> new double[]{-d, 0.8 * d}, (x, y) -> new double[]{d, -0.8 * d}, false);
            double[] gaps = spacing(Mode.FULL, was, now);
            assertTrue(gaps[0] + ".." + gaps[1], gaps[0] > 0.88 && gaps[1] < 1.12);
        }
    }

    /** How wide the taps of each thumb spread is the size's business: it isn't done twice. */
    @Test
    public void spreadCountsOnce() {
        Params p = params(Mode.SPLIT, 6.0), larger = params(Mode.SPLIT, 6.0 * 1.05);
        Placed[] was = solved(Mode.SPLIT, p);
        double[] m = new double[2];
        int n = 0;
        for (Placed q : was) if (q.cluster == 0) { m[0] += q.x; m[1] += q.y; n++; }
        double mx = m[0] / n, my = m[1] / n;
        Placed[] now = Moves.reach(was, Mode.SPLIT, larger, 1.05, 1.05, (x, y) -> new double[]{0.05 * (x - mx) + 1, 0.05 * (y - my)}, Moves.STAY, false);
        for (Placed q : now) {
            if (q.cluster != 0) continue;
            Placed o = key(was, q.slot);
            assertEquals(q.slot, mx + 1.05 * (o.x - mx) + 1, q.x, 0.02);
            assertEquals(q.slot, my + 1.05 * (o.y - my), q.y, 0.02);
        }
    }

    @Test
    public void rowsOfTheHalvesStayAboutLevel() {
        Params p = params(Mode.SPLIT, 6.6);
        Placed[] was = solved(Mode.SPLIT, p);
        Placed[] now = Moves.reach(was, Mode.SPLIT, p, 1, 1, Moves.STAY, (x, y) -> new double[]{0, 3}, false);
        double g = key(now, "r1c4").y, j = key(now, "r1c5").y;
        assertTrue("g and h: " + (j - g), Math.abs(j - g) < 1.5);
        assertEquals("the half that wasn't sent anywhere", key(was, "r1c4").y, g, 1e-6);
    }

    @Test
    public void oneKeyGoesWhereItIsSentAndNoOtherMoves() {
        for (Mode m : Mode.values()) {
            Params p = params(m, 6.6);
            Placed[] was = solved(m, p);
            Placed e = key(was, "r1c3");
            Map<String, double[]> to = new HashMap<>();
            to.put(e.slot, new double[]{e.x + 0.3, e.y + 0.4});
            Placed[] now = Moves.some(was, m, p, to);
            for (Placed q : now) {
                Placed o = key(was, q.slot);
                assertEquals(m + " " + q.slot, o.x + (q.slot.equals(e.slot) ? 0.3 : 0), q.x, 0.011);
                assertEquals(m + " " + q.slot, o.y + (q.slot.equals(e.slot) ? 0.4 : 0), q.y, 0.011);
            }
        }
    }

    @Test
    public void aKeyStopsBeforeItsNeighbour() {
        Params p = params(Mode.FULL, 6.6);
        Placed[] was = solved(Mode.FULL, p);
        Placed d = key(was, "r1c2"), f = key(was, "r1c3");
        Map<String, double[]> to = new HashMap<>();
        to.put(d.slot, new double[]{f.x, f.y});
        Placed[] now = Moves.some(was, Mode.FULL, p, to);
        Placed got = key(now, d.slot);
        assertTrue("it went some way", got.x > d.x + 0.2);
        assertTrue("and left room: " + (f.x - got.x), f.x - got.x > 0.8 * 0.5 * (d.w + f.w));
        assertEquals("the neighbour didn't move", f.x, key(now, f.slot).x, 0);
    }

    @Test
    public void aThumbThatReachesDifferentlyTakesItsKeysAlong() {
        ThumbProfile was = ThumbProfile.defaults(true, MAIN_W, MAIN_H);
        double[] none = Moves.follow(was, was, 110, 40);
        assertEquals(0, none[0], 1e-9);
        assertEquals(0, none[1], 1e-9);
        ThumbProfile moved = ThumbProfile.fromArray(was.toArray());
        moved.pivotX -= 1.7;
        moved.pivotY += 0.6;
        double[] shift = Moves.follow(was, moved, 110, 40);
        assertEquals(-1.7, shift[0], 1e-9);
        assertEquals(0.6, shift[1], 1e-9);
        ThumbProfile longer = ThumbProfile.fromArray(was.toArray());
        for (int i = 0; i < ThumbProfile.BINS; i++) longer.rOut[i] *= 1.1;
        double[] u = was.radialUnit(100, 45);
        double[] far = Moves.follow(was, longer, 100, 45);
        assertTrue("outward", far[0] * u[0] + far[1] * u[1] > 1);
        assertEquals("and not to the side", 0, far[0] * u[1] - far[1] * u[0], 1e-6);
    }
}
