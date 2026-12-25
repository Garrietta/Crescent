package com.garrietta.crescent.core;

/**
 * Where the keys of one thumb belong, learned from everyday typing.
 *
 * <p>All the taps of a thumb may land a millimetre to one side for two reasons. Either that is
 * where the thumb goes, and the keys should come to meet it. Or somebody aims beside what they
 * see; then the taps move along with the keys, which would walk across the screen and never
 * arrive. One look can't tell the two apart. So the keys go a little way, and this remembers how
 * far they have gone and what was left to go each time: as long as going helps, they go on. Where
 * it doesn't, they come back, and the touch targets take the taps where they fall.
 */
public final class Place {
    /** Taps it takes to have a look. */
    public static final double ENOUGH = 100;
    /** The furthest the keys go this way from where a measuring or a typing test put them, as a share of key pitch... */
    public static final double FAR = 0.5;
    /** ...and in one step. */
    public static final double STEP = 0.07;
    /** Share of what is left that one step takes, and of the way back where going there didn't help. */
    private static final double PACE = 0.5, BACK = 0.25;
    /** How much moving (mm²) it takes to change a first guess half way. */
    private static final double DOUBT = 0.16;
    /** This much of what a look has shown fades by the next one, and what it had shown becomes the first guess... */
    private static final double FADE = 0.07;
    /** ...which, much more slowly, becomes open again: people change their grip. */
    private static final double OPEN = 0.01;
    /** Nothing moves while less than this share of a move helps, and all the way from this. */
    private static final double NO_USE = 0.3, USEFUL = 0.75;

    /** Taps since the last look: their weight, and their summed distance from the keys they were meant for. */
    private double n, sx, sy;
    /** How far the keys have gone since the layout was fitted, mm. */
    private final double[] gone = new double[2];
    /** Per direction, over the looks so far: weight, sums of how far gone and of what was left, of gone², of gone x left. */
    private final double[][] seen = new double[2][5];
    /** The share of a move that is believed to help, before what {@link #seen} says. */
    private final double[] guess = {OPEN_GUESS, OPEN_GUESS};
    private static final double OPEN_GUESS = 0.5;

    /** A tap that landed (dx, dy) mm from the middle of the key it was meant for, counting for w. */
    public void landed(double dx, double dy, double w) {
        if (!(w > 0) || Double.isNaN(dx + dy)) return;
        n += w;
        sx += dx * w;
        sy += dy * w;
    }

    public double goneX() { return gone[0]; }

    public double goneY() { return gone[1]; }

    /** The share of a move that helps, 0 to 1: sideways (0) or up and down (1). */
    public double helps(int way) {
        double[] s = seen[way];
        double spread = 0, together = 0;
        if (s[0] > 0) {
            spread = Math.max(0, s[3] - s[1] * s[1] / s[0]);
            together = s[4] - s[1] * s[2] / s[0];
        }
        // what is left falls by this much for each millimetre gone
        return Geo.clamp((DOUBT * guess[way] - together) / (spread + DOUBT), 0, 1);
    }

    /** How much of what the taps ask for should be done: nothing (0) while it doesn't help, to all of it (1). */
    public double worth(int way) {
        return Geo.clamp((helps(way) - NO_USE) / (USEFUL - NO_USE), 0, 1);
    }

    /** Looks at the taps since the last look and says where the keys should go next, {dx, dy} mm; null if there were too few. */
    public double[] look(double pitch) {
        if (n < ENOUGH) return null;
        double[] left = {sx / n, sy / n};
        n = sx = sy = 0;
        double[] go = new double[2];
        for (int way = 0; way < 2; way++) {
            double[] s = seen[way];
            guess[way] += FADE * (helps(way) - guess[way]) + OPEN * (OPEN_GUESS - guess[way]);
            for (int i = 0; i < s.length; i++) s[i] *= 1 - FADE;
            s[0] += 1;
            s[1] += gone[way];
            s[2] += left[way];
            s[3] += gone[way] * gone[way];
            s[4] += gone[way] * left[way];
            go[way] = PACE * worth(way) * left[way] - BACK * Geo.clamp(1 - helps(way) / NO_USE, 0, 1) * gone[way];
        }
        double d = Geo.hypot(go[0], go[1]), most = STEP * pitch;
        if (d > most) { go[0] *= most / d; go[1] *= most / d; }
        double x = gone[0] + go[0], y = gone[1] + go[1], far = Geo.hypot(x, y);
        double limit = Math.max(FAR * pitch, Geo.hypot(gone[0], gone[1]));
        if (far > limit) { go[0] = x * limit / far - gone[0]; go[1] = y * limit / far - gone[1]; }
        return go;
    }

    /** The keys went, or were put back, this far. */
    public void went(double dx, double dy) {
        gone[0] += dx;
        gone[1] += dy;
    }

    /** The person put the keys back: going there isn't wanted, and for a good while it isn't tried again. */
    public void refused() {
        for (int way = 0; way < 2; way++) {
            guess[way] = 0;
            java.util.Arrays.fill(seen[way], 0);
        }
        n = sx = sy = 0;
    }

    /** The layout was fitted anew: what was learned about the person stays, the way they had come starts over. */
    public void settle() {
        for (int way = 0; way < 2; way++) {
            guess[way] = helps(way);
            java.util.Arrays.fill(seen[way], 0);
            gone[way] = 0;
        }
        n = sx = sy = 0;
    }

    public double[] toArray() {
        return new double[]{n, sx, sy, gone[0], gone[1], guess[0], guess[1],
                seen[0][0], seen[0][1], seen[0][2], seen[0][3], seen[0][4],
                seen[1][0], seen[1][1], seen[1][2], seen[1][3], seen[1][4]};
    }

    public static Place fromArray(double[] a) {
        Place p = new Place();
        if (a == null || a.length < 17) return p;
        for (double v : a) if (Double.isNaN(v) || Double.isInfinite(v)) return p;
        p.n = a[0]; p.sx = a[1]; p.sy = a[2];
        p.gone[0] = a[3]; p.gone[1] = a[4];
        p.guess[0] = Geo.clamp(a[5], 0, 1); p.guess[1] = Geo.clamp(a[6], 0, 1);
        System.arraycopy(a, 7, p.seen[0], 0, 5);
        System.arraycopy(a, 12, p.seen[1], 0, 5);
        return p;
    }
}
