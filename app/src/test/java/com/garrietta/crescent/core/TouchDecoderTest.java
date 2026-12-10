package com.garrietta.crescent.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The touch decoder: taps deep inside a key type it as drawn, border taps go to the
 * likelier letter, and learned aim (where this person really hits a key) counts.
 */
public final class TouchDecoderTest {
    private static final double P = 8.6, H = P * 1.16;

    /** Three keys in a row: e, r, t, plus a shift key under them. */
    private static TouchDecoder.Key[] row(double[] learnedR) {
        return new TouchDecoder.Key[]{
            new TouchDecoder.Key("r0c2", 'e', 0, 0, 0, P / 2, H / 2, null),
            new TouchDecoder.Key("r0c3", 'r', P, 0, 0, P / 2, H / 2, learnedR),
            new TouchDecoder.Key("r0c4", 't', 2 * P, 0, 0, P / 2, H / 2, null),
            new TouchDecoder.Key("shift", (char) 0, P, -H, 0, P / 2, H / 2, null),
        };
    }

    private static double[] prior(char likely, double pLikely) {
        double[] p = new double[NextLetter.N];
        double rest = (1 - pLikely) / (NextLetter.N - 1);
        for (int i = 0; i < p.length; i++) p[i] = Math.log(rest);
        p[NextLetter.index(likely)] = Math.log(pLikely);
        return p;
    }

    private static double[] rect(double cx, double cy, double hw, double hh) {
        return new double[]{cx - hw, cy - hh, cx + hw, cy - hh, cx + hw, cy + hh, cx - hw, cy + hh};
    }

    private static double depthIn(int key, double x, double y) {
        return TouchDecoder.depth(rect(key * P, 0, P / 2, H / 2), x, y, P / 2);
    }

    @Test
    public void deepInsideAKeyAlwaysTypesIt() {
        TouchDecoder.Key[] k = row(null);
        double x = P + 0.5, y = 0.3; // near the middle of r
        int got = TouchDecoder.decide(k, 1, depthIn(1, x, y), x, y, prior('e', 0.95), 1.0);
        assertEquals("the language must not override a clear hit", 1, got);
    }

    @Test
    public void borderTapGoesToTheLikelierLetter() {
        TouchDecoder.Key[] k = row(null);
        double x = P / 2 + 0.4, y = 0; // just inside r, right on the e|r border
        double d = depthIn(1, x, y);
        assertTrue("border tap is outside the protected core", d < TouchDecoder.CORE);
        assertEquals(0, TouchDecoder.decide(k, 1, d, x, y, prior('e', 0.6), 0.6));
        assertEquals(1, TouchDecoder.decide(k, 1, d, x, y, prior('r', 0.6), 0.6));
    }

    @Test
    public void withoutLanguageTheNearestCentreWins() {
        TouchDecoder.Key[] k = row(null);
        double x = P / 2 + 0.4, y = 0;
        assertEquals(1, TouchDecoder.decide(k, 1, depthIn(1, x, y), x, y, null, 0));
    }

    @Test
    public void learnedAimPullsBorderTapsToTheKeyTheyWereFor() {
        // this person hits r about 2.4 mm left of its drawn centre, tightly
        double[] learned = {-2.4, 0, 0.6, 0.8, 0, 40};
        TouchDecoder.Key[] k = row(learned);
        double x = P / 2 - 0.3, y = 0; // just inside e, by the border
        double d = TouchDecoder.depth(rect(0, 0, P / 2, H / 2), x, y, P / 2);
        assertEquals("without learning it's an e", 0, TouchDecoder.decide(row(null), 0, d, x, y, null, 0));
        assertEquals("with learning it's the r they were aiming at", 1, TouchDecoder.decide(k, 0, d, x, y, null, 0));
    }

    @Test
    public void functionKeysAreNeverRedirected() {
        TouchDecoder.Key[] k = row(null);
        double x = P, y = -H / 2 - 0.2; // edge of shift, right under r
        assertEquals(3, TouchDecoder.decide(k, 3, -0.05, x, y, prior('r', 0.99), 1.0));
    }

    @Test
    public void farKeysAreNotCandidates() {
        TouchDecoder.Key[] k = row(null);
        double x = -P / 2 + 0.2, y = 0; // left edge of e: t is far away
        int got = TouchDecoder.decide(k, 0, depthIn(0, x, y), x, y, prior('t', 0.99), 5.0);
        assertEquals(0, got);
    }

    @Test
    public void rotatedKeysUseTheirOwnAxes() {
        // a key rotated 30 degrees: a point along its long axis is near, the same distance across is not
        TouchDecoder.Key key = new TouchDecoder.Key("k", 'a', 0, 0, Math.toRadians(30), 6, 3, null);
        double c = Math.cos(Math.toRadians(30)), s = Math.sin(Math.toRadians(30));
        double along = key.logLikelihood(4 * c, 4 * s);
        double across = key.logLikelihood(-4 * s, 4 * c);
        assertTrue(along > across);
        assertEquals(4.0 / 6.0, key.reach(4 * c, 4 * s), 1e-9);
    }

    @Test
    public void depthIsSignedDistanceToTheEdge() {
        double[] sq = rect(0, 0, 5, 5);
        assertEquals(1.0, TouchDecoder.depth(sq, 0, 0, 5), 1e-9);
        assertEquals(0.4, TouchDecoder.depth(sq, 3, 0, 5), 1e-9);
        assertEquals(-0.2, TouchDecoder.depth(sq, 6, 0, 5), 1e-9);
    }

    @Test
    public void absurdLearnedSpreadIsClamped() {
        // a huge learned spread must not let one key swallow its neighbours
        double[] wild = {0, 0, 400, 400, 0, 500};
        TouchDecoder.Key[] k = row(wild);
        double x = 0.7 * P / 2, y = 0; // on e's side of the border, outside the core
        double d = depthIn(0, x, y);
        assertTrue(d < TouchDecoder.CORE);
        assertEquals(0, TouchDecoder.decide(k, 0, d, x, y, null, 0));
    }
}
