package com.garrietta.crescent.core;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The typing test's whole-hand fit: what the pattern of where taps land says about the thumb
 * itself, not just about single keys.
 *
 * <p>Per-key learning moves one key toward where its taps land. But misses are correlated: if
 * the taps for the far middle keys (Y, G, B on the left thumb) fall short toward the thumb while
 * A and Z land where they should, the thumb's comfortable reach is shorter there than setup
 * measured; if A, Z and Y all land 2 mm to the right, the whole half belongs 2 mm to the right.
 * This explains each thumb's mean tap offsets with a handful of whole-hand terms, in the thumb's
 * own polar frame around its pivot (see {@link ThumbProfile}):
 *
 * <pre>
 *   offset(key) = shift (dx, dy)
 *               + radial (a + b (r - rRef) + c (phi - phiRef)) along the line from the pivot
 *               + (rot + stretch (phi - phiRef)) r            across it, along the arc
 * </pre>
 *
 * <ul>
 * <li>shift: the half sits too far left/right/up/down: the thumb's pivot moves;</li>
 * <li>radial a: reach is longer or shorter everywhere; b: far keys fall short while near keys
 *     (space, enter) overshoot outward (the comfortable band is narrower: rows a little shorter);
 *     c: reach differs toward the middle of the screen versus straight up;</li>
 * <li>rot: the thumb sweeps a few degrees turned; stretch: taps spread wider or narrower along
 *     the arc than the keys (keys a little wider or narrower).</li>
 * </ul>
 *
 * <p>Fitted by ridge-regularised weighted least squares (every term starts at "no change" and
 * needs consistent evidence across several keys), damped by {@link #DAMPING} so repeated tests
 * converge rather than overshoot, and clamped per round.
 *
 * <p>Not every offset is reach. Taps that land where the thumb comfortably goes stay put when the
 * keys move, so after a correction the next test finds that error mostly gone. An aim offset
 * relative to what you see (fingers landing a little low on every key, say) moves with the keys:
 * the next test finds it again, and moving the keys for it would only walk the keyboard away.
 * {@link Memory} keeps what one test measured and moved; the next test compares and holds back
 * the share that followed the keys (the touch targets already absorb that share). Pure Java, no
 * Android types.
 */
public final class ReachFit {
    private ReachFit() {}

    /** Share of the fitted correction applied per typing test (repeat tests converge on the rest). */
    public static final double DAMPING = 0.7;
    /** A thumb needs taps on this many keys... */
    public static final int MIN_KEYS = 6;
    /** ...with at least this many taps each, and this many taps in all. */
    public static final double MIN_KEY_TAPS = 2.5, MIN_TAPS = 40;
    /** A fit that explains less than this (mm, RMS) is noise and changes nothing. */
    public static final double MIN_GAIN_MM = 0.15;
    /** Width / height changes per test round: at most this much, and none below the dead band. */
    public static final double MAX_SIZE_STEP = 0.06, SIZE_DEADBAND = 0.02;

    /** One tap: the centre of the key it was meant for, where it landed, and the chance the right thumb made it. */
    public static final class Tap {
        public final String slot;
        public final double kx, ky, tx, ty, pRight;

        public Tap(String slot, double kx, double ky, double tx, double ty, double pRight) {
            this.slot = slot;
            this.kx = kx;
            this.ky = ky;
            this.tx = tx;
            this.ty = ty;
            this.pRight = pRight;
        }
    }

    /** One thumb's fitted correction (mm, radians), in the frame of the profile it was fitted against. */
    public static final class ThumbFit {
        public final boolean right;
        public int keys;
        public double taps;
        public double dx, dy;
        public double a, b, c;
        public double rot, stretch;
        public double rRef, phiRef, rMin, rMax, phiMin, phiMax;
        /** Local angles of the keys nearest to and farthest from the pivot. */
        public double phiNear, phiFar;
        public double rmsBefore, rmsAfter;
        /** Centres of the keys the fit used (x0, y0, x1, y1, ...), display mm. */
        public double[] probes = new double[0];
        /**
         * Share of the shift (sideways, up/down) and of the rest (reach, turn, spread) that followed
         * the keys after the previous test moved them (0 = stayed where the thumb lands: real reach;
         * 1 = moves with whatever you see; estimates may stray a little outside 0..1, read through
         * {@link #keep}). Held back from the correction.
         */
        public double followX, followY, followShape;
        /** How much evidence each share rests on (mm² of past moves, capped at {@link #MAX_EVIDENCE}). */
        public double evidenceX, evidenceY, evidenceShape;

        /** The shift's share that follows the keys, weighted by how much of the shift is on each axis. */
        public double followShift() {
            double fx = Geo.clamp(followX, 0, 1), fy = Geo.clamp(followY, 0, 1);
            double w = Math.abs(dx) + Math.abs(dy);
            return w < 1e-9 ? (fx + fy) / 2 : (Math.abs(dx) * fx + Math.abs(dy) * fy) / w;
        }

        ThumbFit(boolean right) {
            this.right = right;
        }

        private double side() {
            return right ? -1 : 1;
        }

        /** Radial change (mm, + = farther from the pivot) at radius r and local angle phi. */
        public double radial(double r, double phi) {
            double rc = Geo.clamp(r, rMin - 15, rMax + 15);
            double pc = Geo.clamp(phi, phiMin, phiMax);
            return a + b * (rc - rRef) + c * (pc - phiRef);
        }

        /** Where taps for a key centred at (x, y) land relative to it, per this fit (mm). */
        public double[] offsetAt(ThumbProfile p, double x, double y) {
            double r = Math.max(1e-6, p.radius(x, y));
            double phi = p.localPhi(x, y);
            double ux = (x - p.pivotX) / r, uy = (y - p.pivotY) / r;
            // direction of increasing local angle: counter-clockwise for the left thumb, clockwise for the right
            double tx = -uy * side(), ty = ux * side();
            double rad = radial(r, phi);
            double tan = (rot + stretch * (Geo.clamp(phi, phiMin, phiMax) - phiRef)) * r;
            return new double[]{dx + rad * ux + tan * tx, dy + rad * uy + tan * ty};
        }

        /**
         * The correction without the shares that followed the keys last time (see
         * {@link #learnFrom}) - but only up to what the touch targets can absorb
         * ({@link #heldCap}): an offset bigger than that lands taps on the neighbouring key
         * whatever its cause, so the keys must move for the rest of it.
         */
        public ThumbFit kept(double pitchX) {
            double cap = heldCap(pitchX);
            double[] hs = heldShift(pitchX);
            // the shape (reach, turn, spread) may hold back what the shift left of the budget,
            // at the keys it moves most: together never more than cap at any key
            double budget = Math.max(0, cap - Math.hypot(hs[0], hs[1]));
            double reach = shapeReach();
            double hold = 1 - keep(followShape);
            if (reach > 1e-9 && hold * reach > budget) hold = budget / reach;
            ThumbFit t = scaled(1 - hold);
            t.dx = dx - hs[0];
            t.dy = dy - hs[1];
            return t;
        }

        /** The shift held back as aim that follows the keys {x, y} mm: at most {@link #heldCap} in all. */
        public double[] heldShift(double pitchX) {
            double cap = heldCap(pitchX);
            double hx = dx * (1 - keep(followX)), hy = dy * (1 - keep(followY));
            double h = Math.hypot(hx, hy);
            if (h > cap) { hx *= cap / h; hy *= cap / h; }
            return new double[]{hx, hy};
        }

        /** The most the reach, turn and spread terms move any key (mm), over the corners of the keys' band. */
        public double shapeReach() {
            double most = 0;
            for (double r : new double[]{rMin, rMax}) {
                for (double phi : new double[]{phiMin, phiMax}) {
                    double tan = (rot + stretch * (Geo.clamp(phi, phiMin, phiMax) - phiRef)) * r;
                    most = Math.max(most, Math.hypot(radial(r, phi), tan));
                }
            }
            return most;
        }

        /** The part of the sideways shift held back as aim that follows the keys (mm, capped). */
        public double heldX(double pitchX) {
            return heldShift(pitchX)[0];
        }

        /** The part of the up/down shift held back as aim that follows the keys (mm, capped). */
        public double heldY(double pitchX) {
            return heldShift(pitchX)[1];
        }

        /**
         * Compares this test with what the previous one measured and moved (fitted against
         * {@code now}, this test's profile) and updates {@link #followX}, {@link #followY} and
         * {@link #followShape}: each is a running mean of what the tests so far observed,
         * weighted by how far the keys moved before each (a small move says little). The shift
         * uses each axis's own change; the reach/turn/spread share uses its own part of the field
         * only after a clear reach move ({@link #EVIDENCE_MOVE}), else the whole field (how a fit
         * splits an offset between shift and reach terms varies from test to test). When the taps
         * land clearly differently than last time (a new grip), past evidence mostly lapses and
         * the held share halves, so the next test moves and measures again.
         */
        public void learnFrom(Memory m, ThumbProfile now) {
            if (m == null || m.right != right) return;
            int n = m.px.length;
            double numS = 0, denS = 0, numT = 0, denT = 0;
            double[] chx = new double[n], chy = new double[n];
            double mcx = 0, mcy = 0, meanMx = 0, meanMy = 0;
            for (int i = 0; i < n; i++) {
                double[] o = offsetAt(now, m.px[i], m.py[i]);
                double ex = o[0] - dx - m.ox[i], ey = o[1] - dy - m.oy[i];
                numS += ex * m.mx[i] + ey * m.my[i];
                denS += m.mx[i] * m.mx[i] + m.my[i] * m.my[i];
                double tx = o[0] - m.ox[i] - m.sdx, ty = o[1] - m.oy[i] - m.sdy;
                double gx = m.mx[i] + m.mdx, gy = m.my[i] + m.mdy;
                numT += tx * gx + ty * gy;
                denT += gx * gx + gy * gy;
                // change of the whole field, less what the last move explains if the taps stayed put
                chx[i] = tx + gx;
                chy[i] = ty + gy;
                mcx += chx[i] / n;
                mcy += chy[i] / n;
                meanMx += m.mx[i] / n;
                meanMy += m.my[i] / n;
            }
            double ms = n > 0 ? denS / n : 0, mt = n > 0 ? denT / n : 0;
            // a change beyond noise that no move explains either way: the grip changed
            double tol = 0.75;
            boolean sameX = Math.abs(dx - m.sdx) <= Math.max(tol, 0.35 * Math.abs(dx)) || Math.abs(dx - (m.sdx - m.mdx)) <= tol;
            boolean sameY = Math.abs(dy - m.sdy) <= Math.max(tol, 0.35 * Math.abs(dy)) || Math.abs(dy - (m.sdy - m.mdy)) <= tol;
            // the field's shape (its mean change aside) as last time, or as the last move predicts
            double spreadSeen = 0, spreadWorld = 0;
            for (int i = 0; i < n; i++) {
                double gx = m.mx[i] + m.mdx, gy = m.my[i] + m.mdy;
                double vx = chx[i] - gx - (mcx - m.mdx - meanMx), vy = chy[i] - gy - (mcy - m.mdy - meanMy);
                spreadSeen += (vx * vx + vy * vy) / n;
                spreadWorld += ((chx[i] - mcx) * (chx[i] - mcx) + (chy[i] - mcy) * (chy[i] - mcy)) / n;
            }
            boolean sameShape = n > 0 ? Math.min(spreadSeen, spreadWorld) <= tol * tol : sameX && sameY;
            double total = 1 + (mt > 1e-12 ? numT / denT : 0);
            // shift, per axis
            double[] fx = Memory.lapse(m.followX, m.evidenceX, sameX);
            fx = Memory.observe(fx, Math.abs(m.mdx) > 1e-9 ? 1 + (dx - m.sdx) / m.mdx : 0, m.mdx * m.mdx);
            followX = fx[0]; evidenceX = fx[1];
            double[] fy = Memory.lapse(m.followY, m.evidenceY, sameY);
            fy = Memory.observe(fy, Math.abs(m.mdy) > 1e-9 ? 1 + (dy - m.sdy) / m.mdy : 0, m.mdy * m.mdy);
            followY = fy[0]; evidenceY = fy[1];
            // reach, turn, spread
            double[] fs = Memory.lapse(m.followShape, m.evidenceShape, sameShape);
            if (ms >= EVIDENCE_MOVE * EVIDENCE_MOVE) fs = Memory.observe(fs, 1 + numS / denS, ms);
            else fs = Memory.observe(fs, total, mt);
            followShape = fs[0]; evidenceShape = fs[1];
        }

        /** A copy with every term multiplied by f (damping). */
        public ThumbFit scaled(double f) {
            ThumbFit t = copy();
            t.dx *= f;
            t.dy *= f;
            t.a *= f;
            t.b *= f;
            t.c *= f;
            t.rot *= f;
            t.stretch *= f;
            return t;
        }

        ThumbFit copy() {
            ThumbFit t = new ThumbFit(right);
            t.keys = keys; t.taps = taps;
            t.dx = dx; t.dy = dy; t.a = a; t.b = b; t.c = c; t.rot = rot; t.stretch = stretch;
            t.rRef = rRef; t.phiRef = phiRef; t.rMin = rMin; t.rMax = rMax; t.phiMin = phiMin; t.phiMax = phiMax;
            t.phiNear = phiNear; t.phiFar = phiFar;
            t.rmsBefore = rmsBefore; t.rmsAfter = rmsAfter;
            t.probes = probes; t.followX = followX; t.followY = followY; t.followShape = followShape;
            t.evidenceX = evidenceX; t.evidenceY = evidenceY; t.evidenceShape = evidenceShape;
            return t;
        }

        /** Clamps each term to what one test round may change. */
        void clamp(double pitchX) {
            double dmax = Math.min(6.0, 0.7 * pitchX);
            double d = Geo.hypot(dx, dy);
            if (d > dmax) { dx *= dmax / d; dy *= dmax / d; }
            a = Geo.clamp(a, -6, 6);
            b = Geo.clamp(b, -0.12, 0.12);
            c = Geo.clamp(c, -8, 8);
            rot = Geo.clamp(rot, -Math.toRadians(6), Math.toRadians(6));
            stretch = Geo.clamp(stretch, -0.12, 0.12);
        }

        /** Reach change at the key farthest from the pivot (mm, - = shorter reach). */
        public double outerChange() {
            return radial(rMax, phiFar);
        }

        /** Change at the key nearest the pivot (mm, + = the curled-in edge moves out). */
        public double innerChange() {
            return radial(rMin, phiNear);
        }

        /**
         * The profile corrected by this fit: the pivot moves with the shift, the inner and outer
         * band edges move radially, and the swept angles turn and stretch. Returns a new profile.
         */
        public ThumbProfile apply(ThumbProfile p) {
            ThumbProfile q = ThumbProfile.fromArray(p.toArray());
            if (q == null) return p;
            for (int i = 0; i < ThumbProfile.BINS; i++) {
                double phi = Geo.lerp(p.phiLo, p.phiHi, i / (double) (ThumbProfile.BINS - 1));
                double in = p.rIn[i] + radial(p.rIn[i], phi);
                double out = p.rOut[i] + radial(p.rOut[i], phi);
                if (out - in < 12) {
                    double m = 0.5 * (in + out);
                    in = m - 6;
                    out = m + 6;
                }
                q.rIn[i] = Math.max(8, in);
                q.rOut[i] = Math.max(q.rIn[i] + 12, out);
            }
            q.phiLo = mapPhi(p.phiLo);
            q.phiHi = mapPhi(p.phiHi);
            q.spanLo = mapPhi(p.spanLo);
            q.spanHi = mapPhi(p.spanHi);
            q.restPhi = mapPhi(p.restPhi);
            q.pivotX = p.pivotX + dx;
            q.pivotY = p.pivotY + dy;
            return q;
        }

        private double mapPhi(double phi) {
            return phiRef + (phi - phiRef) * (1 + stretch) + rot;
        }
    }

    /** Both thumbs' fits (null where a thumb had too little evidence or nothing to correct) and size changes. */
    public static final class Result {
        public ThumbFit left, right;
        /** Suggested multipliers for key width and row height (1 = keep), as measured. */
        public double widthScale = 1, heightScale = 1;
        /** The damped size changes before the per-round limits ({@link #widthScale} = 1 + limited). */
        public double widthChange, heightChange;

        public boolean isEmpty() {
            return left == null && right == null && widthScale == 1 && heightScale == 1;
        }

        /** The damped, clamped correction one test applies. */
        public Result damped(double pitchX) {
            Result r = new Result();
            if (left != null) { r.left = left.kept(pitchX).scaled(DAMPING); r.left.clamp(pitchX); }
            if (right != null) { r.right = right.kept(pitchX).scaled(DAMPING); r.right.clamp(pitchX); }
            // size follows the same evidence as the reach and spread terms
            double keep = 0, w = 0;
            for (ThumbFit t : new ThumbFit[]{left, right}) {
                if (t == null) continue;
                keep += t.taps * keep(t.followShape);
                w += t.taps;
            }
            keep = w > 0 ? keep / w : 1;
            r.widthScale = keep == 1 ? widthScale : sizeStep(widthChange * keep);
            r.heightScale = keep == 1 ? heightScale : sizeStep(heightChange * keep);
            return r;
        }

        /** How far a key centred at (x, y), typed with the right thumb with chance pRight, should move (mm). */
        public double[] move(ThumbProfile l, ThumbProfile rp, double x, double y, double pRight) {
            double mx = 0, my = 0;
            double wl = left != null ? 1 - pRight : 0, wr = right != null ? pRight : 0;
            if (wl > 0) {
                double[] o = left.offsetAt(l, x, y);
                mx += wl * o[0];
                my += wl * o[1];
            }
            if (wr > 0) {
                double[] o = right.offsetAt(rp, x, y);
                mx += wr * o[0];
                my += wr * o[1];
            }
            return new double[]{mx, my};
        }
    }

    // ------------------------------------------------------------------ fitting

    /** Fits both thumbs from a typing test's aimed taps (the labeler's hits and near-misses). */
    public static Result fit(List<Tap> taps, ThumbProfile left, ThumbProfile right, double pitchX, double pitchY) {
        Result res = new Result();
        res.left = fitThumb(taps, left, false, pitchX, pitchY);
        res.right = fitThumb(taps, right, true, pitchX, pitchY);
        // width follows the spread along the arc, row height the radial compression, averaged over the thumbs
        double ws = 0, hs = 0, wsum = 0;
        for (ThumbFit t : new ThumbFit[]{res.left, res.right}) {
            if (t == null) continue;
            ws += t.taps * t.stretch;
            hs += t.taps * t.b;
            wsum += t.taps;
        }
        if (wsum > 0) {
            res.widthChange = DAMPING * ws / wsum;
            res.heightChange = DAMPING * hs / wsum;
            res.widthScale = sizeStep(res.widthChange);
            res.heightScale = sizeStep(res.heightChange);
        }
        return res;
    }

    // ------------------------------------------------------------------ between tests

    /** A correction that only moves one thumb's keys (and its pivot) by (dx, dy) mm, e.g. an AI review's shift. */
    public static ThumbFit shiftOnly(boolean right, double dx, double dy) {
        ThumbFit f = new ThumbFit(right);
        f.dx = dx;
        f.dy = dy;
        f.rMin = f.rMax = f.rRef = 40;
        f.phiMin = f.phiMax = f.phiRef = f.phiNear = f.phiFar = 0;
        return f;
    }

    /** A reach move this big (mm, RMS over the keys) makes the reach terms' own comparison trustworthy. */
    public static final double EVIDENCE_MOVE = 0.8;
    /** Evidence (mm² of past moves) a share keeps at most, so it can still adapt. */
    public static final double MAX_EVIDENCE = 3.0;

    /**
     * How much of a correction to apply given the share that followed the keys: all of it up to
     * 0.2, none from 0.75, in between in proportion. One test's estimate is good to about 0.3,
     * and a share wrongly read as a little under 1 would leak a small move every round that is
     * itself too small to correct the estimate: the keyboard would creep.
     */
    public static double keep(double follow) {
        return Geo.clamp((0.75 - follow) / 0.55, 0, 1);
    }
    /** When the taps land clearly differently than last time, the held-back share is multiplied by this... */
    public static final double FOLLOW_FADE = 0.4;
    /**
     * Aim that follows the keys is held back only up to this (mm): a typical "fingers land a
     * little low" offset. The touch targets can take about that much (a learned offset is capped at
     * 0.35 of a key, and a tap deep inside a drawn key always types it); anything bigger is not
     * aim but where the thumb goes, and lands on the neighbouring key until the keys move.
     */
    public static final double VISUAL_MAX_MM = 2.0;

    /** What may be held back as aim that follows the keys, mm, for keys this wide. */
    public static double heldCap(double pitchX) {
        return Math.min(VISUAL_MAX_MM, 0.25 * pitchX);
    }
    /** ...and its evidence by this. */
    public static final double EVIDENCE_LAPSE = 0.25;

    /** What one test measured and moved for one thumb, kept for the next test (see the class notes). */
    public static final class Memory {
        private static final int HEAD = 12;
        public boolean right;
        public double followX, followY, followShape;
        public double evidenceX, evidenceY, evidenceShape;

        /** A share and its evidence after a test whose taps landed (or did not) as the last one's. */
        static double[] lapse(double follow, double evidence, boolean same) {
            return same ? new double[]{follow, evidence} : new double[]{FOLLOW_FADE * follow, EVIDENCE_LAPSE * evidence};
        }

        /**
         * Adds one observation of the share, weighted by the move (mm²) it was measured over. The
         * mean is kept unclamped (within -1..2, against outliers): clamping each noisy observation
         * to 0..1 would pull a share that is really 1 (or 0) toward the middle.
         */
        static double[] observe(double[] fe, double observed, double weight) {
            if (!(weight > 1e-6) || Double.isNaN(observed)) return fe;
            double w = Math.min(weight, MAX_EVIDENCE);
            double f = (fe[1] * fe[0] + w * Geo.clamp(observed, -1, 2)) / (fe[1] + w);
            return new double[]{Geo.clamp(f, -1, 2), Math.min(MAX_EVIDENCE, fe[1] + w)};
        }
        /** Shift measured, and shift applied. */
        public double sdx, sdy, mdx, mdy;
        /** Where the keys went; the rest of the offset (beyond the shift) measured there; the rest of the move applied. */
        public double[] px = new double[0], py = new double[0], ox = new double[0], oy = new double[0],
                mx = new double[0], my = new double[0];

        /**
         * This test: {@code measured} (fitted against {@code p}) and {@code applied} (its damped,
         * clamped correction, null when nothing moved for this thumb).
         */
        public static Memory of(ThumbFit measured, ThumbFit applied, ThumbProfile p) {
            if (measured == null || p == null) return null;
            Memory m = new Memory();
            m.right = measured.right;
            m.followX = measured.followX;
            m.followY = measured.followY;
            m.followShape = measured.followShape;
            m.evidenceX = measured.evidenceX;
            m.evidenceY = measured.evidenceY;
            m.evidenceShape = measured.evidenceShape;
            m.sdx = measured.dx;
            m.sdy = measured.dy;
            if (applied != null) {
                m.mdx = applied.dx;
                m.mdy = applied.dy;
            }
            int n = measured.probes.length / 2;
            m.px = new double[n]; m.py = new double[n]; m.ox = new double[n]; m.oy = new double[n];
            m.mx = new double[n]; m.my = new double[n];
            for (int i = 0; i < n; i++) {
                double x = measured.probes[2 * i], y = measured.probes[2 * i + 1];
                double[] o = measured.offsetAt(p, x, y);
                double[] g = applied != null ? applied.offsetAt(p, x, y) : new double[2];
                m.ox[i] = o[0] - measured.dx;
                m.oy[i] = o[1] - measured.dy;
                m.mx[i] = g[0] - m.mdx;
                m.my[i] = g[1] - m.mdy;
                m.px[i] = x + g[0];
                m.py[i] = y + g[1];
            }
            return m;
        }

        public double[] toArray() {
            int n = px.length;
            double[] a = new double[HEAD + 6 * n];
            a[0] = right ? 1 : 0; a[1] = followX; a[2] = followY; a[3] = followShape;
            a[4] = sdx; a[5] = sdy; a[6] = mdx; a[7] = mdy; a[8] = n;
            a[9] = evidenceX; a[10] = evidenceY; a[11] = evidenceShape;
            for (int i = 0; i < n; i++) {
                int j = HEAD + 6 * i;
                a[j] = px[i]; a[j + 1] = py[i]; a[j + 2] = ox[i]; a[j + 3] = oy[i]; a[j + 4] = mx[i]; a[j + 5] = my[i];
            }
            return a;
        }

        /**
         * This memory with its planned move replaced by what really happened to this thumb's keys
         * between the two tests (other changes in between included, a move undone left out).
         * {@code went} is {x, y, dx, dy} for each of them: where it was, and how far it went, mm.
         * A plan needn't come true everywhere alike: at the edge of the screen a half stops short,
         * and keys drawn to one standard ({@link Even}) go along with a shift, but not with a lean.
         */
        public Memory realized(double[][] went) {
            Memory m = fromArray(toArray());
            if (m == null || went.length == 0) return this;
            double ax = 0, ay = 0;
            for (double[] k : went) {
                ax += k[2] / went.length;
                ay += k[3] / went.length;
            }
            for (int i = 0; i < px.length; i++) {
                double x = px[i] - mdx - mx[i], y = py[i] - mdy - my[i]; // where it was measured
                double gx = 0, gy = 0, all = 0;
                for (double[] k : went) {
                    double far = (k[0] - x) * (k[0] - x) + (k[1] - y) * (k[1] - y), w = 1 / (1 + far * far);
                    gx += w * k[2];
                    gy += w * k[3];
                    all += w;
                }
                m.mx[i] = gx / all - ax;
                m.my[i] = gy / all - ay;
                m.px[i] = x + gx / all;
                m.py[i] = y + gy / all;
            }
            m.mdx = ax;
            m.mdy = ay;
            return m;
        }

        public static Memory fromArray(double[] a) {
            if (a == null || a.length < HEAD) return null;
            int n = (int) a[8];
            if (n < 0 || a.length != HEAD + 6 * n) return null;
            Memory m = new Memory();
            m.right = a[0] > 0.5; m.followX = a[1]; m.followY = a[2]; m.followShape = a[3];
            m.sdx = a[4]; m.sdy = a[5]; m.mdx = a[6]; m.mdy = a[7];
            m.evidenceX = a[9]; m.evidenceY = a[10]; m.evidenceShape = a[11];
            m.px = new double[n]; m.py = new double[n]; m.ox = new double[n]; m.oy = new double[n];
            m.mx = new double[n]; m.my = new double[n];
            for (int i = 0; i < n; i++) {
                int j = HEAD + 6 * i;
                m.px[i] = a[j]; m.py[i] = a[j + 1]; m.ox[i] = a[j + 2]; m.oy[i] = a[j + 3]; m.mx[i] = a[j + 4]; m.my[i] = a[j + 5];
            }
            return m;
        }
    }

    private static double sizeStep(double change) {
        if (Math.abs(change) < SIZE_DEADBAND) return 1;
        return 1 + Geo.clamp(change, -MAX_SIZE_STEP, MAX_SIZE_STEP);
    }

    /** One key's mean tap offset for one thumb. */
    private static final class KeyMean {
        double kx, ky, w, sx, sy;
    }

    static ThumbFit fitThumb(List<Tap> taps, ThumbProfile p, boolean right, double pitchX, double pitchY) {
        if (p == null) return null;
        double cap = 1.2 * Math.max(pitchX, pitchY);
        Map<String, KeyMean> keys = new HashMap<>();
        for (Tap t : taps) {
            double w = right ? t.pRight : 1 - t.pRight;
            if (w < 0.05 || !finite(t.kx, t.ky, t.tx, t.ty)) continue;
            double ox = t.tx - t.kx, oy = t.ty - t.ky;
            double d = Geo.hypot(ox, oy);
            if (d > cap) { ox *= cap / d; oy *= cap / d; }
            KeyMean k = keys.get(t.slot);
            if (k == null) {
                k = new KeyMean();
                k.kx = t.kx;
                k.ky = t.ky;
                keys.put(t.slot, k);
            }
            k.w += w;
            k.sx += w * ox;
            k.sy += w * oy;
        }
        // keys with enough taps, weighted by taps (capped: no single key dominates)
        int n = 0;
        double total = 0;
        for (KeyMean k : keys.values()) if (k.w >= MIN_KEY_TAPS) { n++; total += k.w; }
        if (n < MIN_KEYS || total < MIN_TAPS) return null;
        double[] kx = new double[n], ky = new double[n], ox = new double[n], oy = new double[n], w = new double[n];
        double[] r = new double[n], phi = new double[n];
        int i = 0;
        for (KeyMean k : keys.values()) {
            if (k.w < MIN_KEY_TAPS) continue;
            kx[i] = k.kx;
            ky[i] = k.ky;
            ox[i] = k.sx / k.w;
            oy[i] = k.sy / k.w;
            w[i] = Math.min(k.w, 12);
            r[i] = Math.max(1e-6, p.radius(k.kx, k.ky));
            phi[i] = p.localPhi(k.kx, k.ky);
            i++;
        }
        ThumbFit f = new ThumbFit(right);
        f.keys = n;
        f.taps = total;
        f.probes = new double[2 * n];
        for (int k = 0; k < n; k++) { f.probes[2 * k] = kx[k]; f.probes[2 * k + 1] = ky[k]; }
        double ws = 0;
        f.rMin = Double.MAX_VALUE;
        f.rMax = -Double.MAX_VALUE;
        f.phiMin = Double.MAX_VALUE;
        f.phiMax = -Double.MAX_VALUE;
        for (int k = 0; k < n; k++) {
            ws += w[k];
            f.rRef += w[k] * r[k];
            f.phiRef += w[k] * phi[k];
            if (r[k] < f.rMin) { f.rMin = r[k]; f.phiNear = phi[k]; }
            if (r[k] > f.rMax) { f.rMax = r[k]; f.phiFar = phi[k]; }
            f.phiMin = Math.min(f.phiMin, phi[k]);
            f.phiMax = Math.max(f.phiMax, phi[k]);
        }
        f.rRef /= ws;
        f.phiRef /= ws;
        double vr = 0, vp = 0;
        for (int k = 0; k < n; k++) {
            vr += w[k] * (r[k] - f.rRef) * (r[k] - f.rRef);
            vp += w[k] * (phi[k] - f.phiRef) * (phi[k] - f.phiRef);
        }
        double sr = Math.sqrt(vr / ws), sp = Math.sqrt(vp / ws);
        boolean radialSpread = sr >= 5.0;           // keys at different distances from the pivot
        boolean angularSpread = sp >= Math.toRadians(12); // keys around enough of the arc
        double srU = Math.max(sr, 1e-3), spU = Math.max(sp, 1e-3);

        // columns (all in mm at typical keys, so one ridge strength suits all):
        // dx, dy, a, b*sr, c*sp, rot*rRef, stretch*sp*rRef
        final int P = 7;
        double[][] ata = new double[P][P];
        double[] atb = new double[P];
        double side = right ? -1 : 1;
        double before = 0;
        for (int k = 0; k < n; k++) {
            double ux = (kx[k] - p.pivotX) / r[k], uy = (ky[k] - p.pivotY) / r[k];
            double tx = -uy * side, ty = ux * side;
            double zr = (r[k] - f.rRef) / srU, zp = (phi[k] - f.phiRef) / spU, rr = r[k] / f.rRef;
            double[] cx = {1, 0, ux, zr * ux, zp * ux, rr * tx, zp * rr * tx};
            double[] cy = {0, 1, uy, zr * uy, zp * uy, rr * ty, zp * rr * ty};
            for (int a = 0; a < P; a++) {
                atb[a] += w[k] * (cx[a] * ox[k] + cy[a] * oy[k]);
                for (int b = 0; b < P; b++) ata[a][b] += w[k] * (cx[a] * cx[b] + cy[a] * cy[b]);
            }
            before += w[k] * (ox[k] * ox[k] + oy[k] * oy[k]);
        }
        // every term starts at "no change": a few taps' worth of evidence at zero
        double[] ridge = {2, 2, 4, 4, 4, 6, 6};
        if (!radialSpread) ridge[3] = 1e6;
        if (!angularSpread) { ridge[4] = 1e6; ridge[6] = 1e6; ridge[5] = 40; }
        for (int a = 0; a < P; a++) ata[a][a] += ridge[a];
        double[] th = Geo.solve(ata, atb);
        if (th == null) return null;
        f.dx = th[0];
        f.dy = th[1];
        f.a = th[2];
        f.b = th[3] / srU;
        f.c = th[4] / spU;
        f.rot = th[5] / f.rRef;
        f.stretch = th[6] / (spU * f.rRef);
        if (!finite(f.dx, f.dy, f.a, f.b) || !finite(f.c, f.rot, f.stretch, 0)) return null;
        double after = 0;
        for (int k = 0; k < n; k++) {
            double[] o = f.offsetAt(p, kx[k], ky[k]);
            double ex = ox[k] - o[0], ey = oy[k] - o[1];
            after += w[k] * (ex * ex + ey * ey);
        }
        f.rmsBefore = Math.sqrt(before / ws);
        f.rmsAfter = Math.sqrt(after / ws);
        if (f.rmsBefore - f.rmsAfter < MIN_GAIN_MM) return null; // nothing the whole hand explains
        return f;
    }

    private static boolean finite(double a, double b, double c, double d) {
        return !(Double.isNaN(a) || Double.isNaN(b) || Double.isNaN(c) || Double.isNaN(d)
                || Double.isInfinite(a) || Double.isInfinite(b) || Double.isInfinite(c) || Double.isInfinite(d));
    }
}
