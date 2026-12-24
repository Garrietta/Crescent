package com.garrietta.crescent.core;

/**
 * Decides which letter a tap meant.
 *
 * Each letter key is a 2-D Gaussian: centred where this person actually hits it
 * (the drawn centre plus their learned aim offset), as wide as their taps on it
 * actually spread. A tap's score for a key is how likely that Gaussian makes the
 * touch point, plus how likely the letter is next in the word being typed.
 *
 * A tap well inside a key always types that key, whatever the language says:
 * you can always type what you aimed at. Only taps near a border are weighed.
 *
 * Coordinates are display millimetres, y up, the same frame as LayoutSolver.Placed.
 */
public final class TouchDecoder {

    /** Taps at least this deep inside the drawn key (fraction of its half-size) type it as drawn. */
    public static final double CORE = 0.4;
    /** Default spread of taps on a key, as a fraction of its half-width / half-height. */
    static final double SPREAD = 0.55;
    /** Pseudo-count of the default spread when blending in a learned one. */
    static final double SPREAD_PRIOR = 12;
    /** Learned spreads are kept within these fractions of the half-size. */
    static final double SPREAD_MIN = 0.3, SPREAD_MAX = 0.9;
    /** Samples needed before a learned spread is used at all. */
    static final double SPREAD_MIN_N = 5;
    /** Keys farther than this (in their own half-sizes) are not candidates. */
    static final double REACH = 2.0;

    /** One key, as the decoder sees it. */
    public static final class Key {
        public final String slot;
        /** Lowercase letter (or apostrophe) this key types, or 0 if it isn't a letter key. */
        public final char ch;
        final double cx, cy, cos, sin, halfW, halfH;
        /** Gaussian centre and inverse covariance (display frame). */
        final double mx, my, ia, ib, ic, logNorm;

        /**
         * @param cx,cy     drawn centre
         * @param rotRad    key rotation, radians (counter-clockwise, y up)
         * @param halfW,halfH half the key's width and height
         * @param learned   {offX, offY, varXX, varYY, varXY, n} from AdaptiveModel.touchModel, or null
         */
        public Key(String slot, char ch, double cx, double cy, double rotRad, double halfW, double halfH, double[] learned) {
            this.slot = slot;
            this.ch = Character.toLowerCase(ch);
            this.cx = cx;
            this.cy = cy;
            this.cos = Math.cos(rotRad);
            this.sin = Math.sin(rotRad);
            this.halfW = Math.max(0.5, halfW);
            this.halfH = Math.max(0.5, halfH);
            double ox = 0, oy = 0;
            // default covariance: SPREAD of the half-size along the key's own axes
            double su = SPREAD * this.halfW, sv = SPREAD * this.halfH;
            double a = cos * cos * su * su + sin * sin * sv * sv;
            double d = sin * sin * su * su + cos * cos * sv * sv;
            double b = cos * sin * (su * su - sv * sv);
            if (learned != null && learned.length >= 2) {
                ox = finite(learned[0]);
                oy = finite(learned[1]);
                if (learned.length >= 6 && learned[5] >= SPREAD_MIN_N
                        && Double.isFinite(learned[2]) && Double.isFinite(learned[3]) && Double.isFinite(learned[4])) {
                    double n = learned[5];
                    double w0 = SPREAD_PRIOR / (SPREAD_PRIOR + n), w1 = n / (SPREAD_PRIOR + n);
                    a = w0 * a + w1 * Math.max(0, learned[2]);
                    d = w0 * d + w1 * Math.max(0, learned[3]);
                    b = w0 * b + w1 * learned[4];
                }
            }
            // keep the spread sane along the key's axes, whatever was learned
            double[] cov = clampCov(a, b, d, cos, sin, this.halfW, this.halfH);
            a = cov[0]; b = cov[1]; d = cov[2];
            double det = a * d - b * b;
            this.mx = cx + ox;
            this.my = cy + oy;
            this.ia = d / det;
            this.ib = -b / det;
            this.ic = a / det;
            this.logNorm = -0.5 * Math.log(det);
        }

        /** This key with another learned touch model (see the constructor), drawn where it was. */
        public Key withAim(double[] learned) {
            return new Key(slot, ch, cx, cy, Math.atan2(sin, cos), halfW, halfH, learned);
        }

        /** Log-likelihood of a touch at (x, y) for this key (up to a shared constant). */
        public double logLikelihood(double x, double y) {
            double dx = x - mx, dy = y - my;
            return logNorm - 0.5 * (ia * dx * dx + 2 * ib * dx * dy + ic * dy * dy);
        }

        /** How far (x, y) is from the drawn centre, in this key's half-sizes (1 = its edge). */
        public double reach(double x, double y) {
            double dx = x - cx, dy = y - cy;
            double u = (dx * cos + dy * sin) / halfW;
            double v = (-dx * sin + dy * cos) / halfH;
            return Math.max(Math.abs(u), Math.abs(v));
        }
    }

    private static double finite(double v) {
        return Double.isFinite(v) ? v : 0;
    }

    /** Clamps a covariance's spread along the key's own axes into [SPREAD_MIN, SPREAD_MAX] of the half-size. */
    static double[] clampCov(double a, double b, double d, double cos, double sin, double halfW, double halfH) {
        // into key axes
        double uu = cos * cos * a + 2 * cos * sin * b + sin * sin * d;
        double vv = sin * sin * a - 2 * cos * sin * b + cos * cos * d;
        double uv = -cos * sin * a + (cos * cos - sin * sin) * b + cos * sin * d;
        double lo = SPREAD_MIN * halfW, hi = SPREAD_MAX * halfW;
        uu = Geo.clamp(uu, lo * lo, hi * hi);
        lo = SPREAD_MIN * halfH;
        hi = SPREAD_MAX * halfH;
        vv = Geo.clamp(vv, lo * lo, hi * hi);
        double lim = 0.9 * Math.sqrt(uu * vv);
        uv = Geo.clamp(uv, -lim, lim);
        // back to display axes
        double na = cos * cos * uu - 2 * cos * sin * uv + sin * sin * vv;
        double nd = sin * sin * uu + 2 * cos * sin * uv + cos * cos * vv;
        double nb = cos * sin * (uu - vv) + (cos * cos - sin * sin) * uv;
        return new double[]{na, nb, nd};
    }

    /**
     * The key a tap means.
     *
     * @param keys      every key on the keyboard
     * @param literal   index of the key the drawn shapes put the tap on
     * @param depth     how deep inside that drawn shape the tap is, in its half-size
     *                  (see {@link #depth}); negative when outside it
     * @param prior     log-probability of each next letter (NextLetter order), or null
     * @param lmWeight  how much the language counts against geometry (0 = geometry only)
     * @return index of the chosen key; {@code literal} unless a nearby letter is clearly likelier
     */
    public static int decide(Key[] keys, int literal, double depth, double x, double y, double[] prior, double lmWeight) {
        if (literal < 0 || literal >= keys.length) return literal;
        Key lit = keys[literal];
        if (lit.ch == 0 || NextLetter.index(lit.ch) < 0) return literal;
        if (depth >= CORE) return literal;
        int best = literal;
        double bestScore = score(lit, x, y, prior, lmWeight);
        for (int i = 0; i < keys.length; i++) {
            if (i == literal) continue;
            Key k = keys[i];
            if (k.ch == 0 || NextLetter.index(k.ch) < 0) continue;
            if (k.reach(x, y) > REACH) continue;
            double s = score(k, x, y, prior, lmWeight);
            if (s > bestScore) {
                bestScore = s;
                best = i;
            }
        }
        return best;
    }

    private static double score(Key k, double x, double y, double[] prior, double lmWeight) {
        double s = k.logLikelihood(x, y);
        if (prior != null && lmWeight > 0) {
            int c = NextLetter.index(k.ch);
            if (c >= 0 && c < prior.length) s += lmWeight * prior[c];
        }
        return s;
    }

    /**
     * Signed distance from (x, y) to the polygon's edge, divided by {@code half}:
     * positive inside, negative outside. Polygon as x0, y0, x1, y1, ...
     */
    public static double depth(double[] poly, double x, double y, double half) {
        int n = poly.length / 2;
        if (n < 3 || half <= 0) return -1;
        boolean inside = false;
        double best = Double.MAX_VALUE;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            double xi = poly[2 * i], yi = poly[2 * i + 1], xj = poly[2 * j], yj = poly[2 * j + 1];
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside;
            double ex = xj - xi, ey = yj - yi;
            double len2 = ex * ex + ey * ey;
            double t = len2 <= 0 ? 0 : Geo.clamp(((x - xi) * ex + (y - yi) * ey) / len2, 0, 1);
            double px = xi + t * ex - x, py = yi + t * ey - y;
            best = Math.min(best, px * px + py * py);
        }
        double dist = Math.sqrt(best) / half;
        return inside ? dist : -dist;
    }
}
