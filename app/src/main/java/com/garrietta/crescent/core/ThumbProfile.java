package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Model of one thumb's comfortable reach, measured during setup.
 *
 * The thumb is described around a PIVOT (roughly where the thumb's base joint
 * sits relative to the screen, usually just outside the bottom corner). Around
 * that pivot we keep, for each angle, the closest comfortable radius (thumb
 * curled in) and the farthest comfortable radius (thumb stretched). Those two
 * boundaries are measured from the user's own sweeps, angle by angle, so the
 * band is NOT assumed to be a circle: real thumbs reach less far when they
 * curl up and inward than when they swing sideways.
 *
 * Angles are LOCAL: phi = 0 points horizontally toward the middle of the
 * screen and phi = PI/2 points straight up, for both thumbs. For the right
 * thumb the x axis is mirrored, so both thumbs share the same math.
 */
public final class ThumbProfile {
    public static final int BINS = 16;

    public final boolean right;
    public double pivotX, pivotY;
    /** Angular range covered by the radius bins (local angle, radians). */
    public double phiLo, phiHi;
    public final double[] rIn = new double[BINS];
    public final double[] rOut = new double[BINS];
    /** Comfortable angular span actually swept by the user. */
    public double spanLo, spanHi;
    /** Where inside the band the thumb rests: 0 = inner edge, 1 = outer edge. */
    public double restFrac = 0.5;
    /** Local angle of the resting thumb. */
    public double restPhi;
    /** Mean MotionEvent touch orientation seen for this thumb (radians), NaN if unknown. */
    public double touchOrientation = Double.NaN;
    /** Mean contact size (touch major, mm), NaN if unknown. */
    public double touchMajor = Double.NaN;
    public boolean calibrated;

    public ThumbProfile(boolean right) {
        this.right = right;
    }

    // ------------------------------------------------------------------ geometry

    private double side() {
        return right ? -1.0 : 1.0;
    }

    public double localPhi(double x, double y) {
        return Math.atan2(y - pivotY, (x - pivotX) * side());
    }

    public double radius(double x, double y) {
        return Geo.hypot(x - pivotX, y - pivotY);
    }

    /** World-space point at local angle phi and radius r. */
    public double[] pointAt(double phi, double r) {
        return new double[]{pivotX + side() * r * Math.cos(phi), pivotY + r * Math.sin(phi)};
    }

    /** World-space direction angle (radians, CCW, y up) of the radial line at local angle phi. */
    public double worldAngle(double phi) {
        return right ? Math.PI - phi : phi;
    }

    /** Unit vector pointing from the pivot toward (x, y). */
    public double[] radialUnit(double x, double y) {
        double dx = x - pivotX, dy = y - pivotY;
        double d = Math.max(1e-6, Geo.hypot(dx, dy));
        return new double[]{dx / d, dy / d};
    }

    private double binValue(double[] arr, double phi) {
        double t = (phi - phiLo) / (phiHi - phiLo) * (BINS - 1);
        if (t <= 0) return arr[0];
        if (t >= BINS - 1) return arr[BINS - 1];
        int i = (int) Math.floor(t);
        return Geo.lerp(arr[i], arr[i + 1], t - i);
    }

    public double bandIn(double phi) {
        return binValue(rIn, phi);
    }

    public double bandOut(double phi) {
        return binValue(rOut, phi);
    }

    /** The most comfortable radius at this angle (where the thumb naturally rests). */
    public double bandMid(double phi) {
        double in = bandIn(phi), out = bandOut(phi);
        return in + restFrac * (out - in);
    }

    public double minIn() {
        double m = Double.MAX_VALUE;
        for (double v : rIn) m = Math.min(m, v);
        return m;
    }

    public double maxOut() {
        double m = 0;
        for (double v : rOut) m = Math.max(m, v);
        return m;
    }

    // ------------------------------------------------------------------ reach arc (Build 15, item 2)
    //
    // Port of Gemini's ThumbProfile.reachArc idea into the real band model.
    // Gemini sampled its own raw calibration radii (absolute world angles, one
    // comfortable radius per angle) and smoothed them 0.25/0.50/0.25. The real
    // profile has no raw radius list: it has a band (rIn/rOut per angle bin).
    // The analogue of Gemini's comfortable radius is bandOut(phi) — the OUTER
    // edge of the band, i.e. the comfortable reach. (bandMid is the rest
    // position; sampling it understated the arc and forced pad scales of
    // 1.39-1.60. Coordinator correction, Dec 8 — see reachRadius.)
    // Angles here are LOCAL phi (radians, 0 = toward screen middle, PI/2 = up),
    // shared by both thumbs; pointAt() handles the right-thumb mirroring, so
    // callers never convert to world angles. No concentric-circle assumption:
    // the radius varies angle by angle, exactly as the calibration measured.
    // (fit() already smooths rIn/rOut with the same 0.25/0.50/0.25 kernel twice;
    // reachRadius applies one further pass so a defaults() profile, which never
    // went through fit(), gets the same smoothing Gemini specified.)

    /** One sampled point of the smoothed reach arc, in display-frame mm (y up). */
    public static final class ArcPoint {
        /** World position, mm. */
        public final double x, y;
        /** Local angle, radians. */
        public final double phi;
        /** Smoothed comfortable radius at this angle, mm. */
        public final double radius;

        public ArcPoint(double x, double y, double phi, double radius) {
            this.x = x;
            this.y = y;
            this.phi = phi;
            this.radius = radius;
        }
    }

    /**
     * Smoothed comfortable radius at local angle phi: bandOut sampled at the
     * BINS bin centres, one 0.25/0.50/0.25 pass over it, linearly interpolated.
     * Angles outside the band clamp to the nearest edge bin.
     *
     * The arc samples bandOut (the OUTER edge of the comfort band = comfortable
     * reach), not bandMid (the rest position). The reach pad must enclose the
     * keys, so the arc has to be the reach curve: sampling bandMid understates
     * it and forces pad scales of 1.39-1.60, outside the 1.00-1.20 design band.
     * (Coordinator correction, Dec 8: measured by the item-2 JVM test.)
     */
    public double reachRadius(double phi) {
        double[] mid = new double[BINS];
        for (int i = 0; i < BINS; i++) {
            double p = Geo.lerp(phiLo, phiHi, i / (double) (BINS - 1));
            mid[i] = bandOut(p);
        }
        double[] sm = mid.clone();
        for (int i = 0; i < BINS; i++) {
            double a = mid[Math.max(0, i - 1)], b = mid[i], d = mid[Math.min(BINS - 1, i + 1)];
            sm[i] = 0.25 * a + 0.50 * b + 0.25 * d;
        }
        double t = (phi - phiLo) / (phiHi - phiLo) * (BINS - 1);
        if (t <= 0) return sm[0];
        if (t >= BINS - 1) return sm[BINS - 1];
        int i = (int) Math.floor(t);
        return Geo.lerp(sm[i], sm[i + 1], t - i);
    }

    /**
     * Smoothed reach arc: {@code samples} points from the low to the high end
     * of the thumb's swept angular span (spanLo..spanHi when valid, else the
     * full band phiLo..phiHi), radius = {@link #reachRadius(double)} at each
     * angle, positioned with {@link #pointAt(double, double)}.
     */
    public List<ArcPoint> reachArc(int samples) {
        if (samples < 2) samples = 2;
        double lo = (spanHi > spanLo) ? spanLo : phiLo;
        double hi = (spanHi > spanLo) ? spanHi : phiHi;
        List<ArcPoint> out = new ArrayList<>(samples);
        for (int s = 0; s < samples; s++) {
            double phi = Geo.lerp(lo, hi, s / (double) (samples - 1));
            double r = reachRadius(phi);
            double[] p = pointAt(phi, r);
            out.add(new ArcPoint(p[0], p[1], phi, r));
        }
        return out;
    }

    /** {@link #reachArc(int)} with Gemini's default sample count. */
    public List<ArcPoint> reachArc() {
        return reachArc(28);
    }

    /**
     * Dimensionless strain of pressing at (x, y) with this thumb.
     * 0 at the resting radius, about 1 at the band edges, growing steeply beyond
     * them. Over-reaching is penalised harder than curling in, and leaving the
     * swept angular span is penalised too.
     */
    public double comfortCost(double x, double y) {
        double phi = localPhi(x, y);
        double r = radius(x, y);
        double in = bandIn(phi), out = bandOut(phi);
        double mid = in + restFrac * (out - in);
        double half = Math.max(6.0, 0.5 * (out - in));
        double z = (r - mid) / half;
        double c = z * z;
        if (r > out) {
            double e = (r - out) / half;
            c += 4.0 * e * e;
        } else if (r < in) {
            double e = (in - r) / half;
            c += 2.0 * e * e;
        }
        if (phi < spanLo) {
            double e = (spanLo - phi) * r / half;
            c += 1.2 * e * e;
        } else if (phi > spanHi) {
            double e = (phi - spanHi) * r / half;
            c += 1.2 * e * e;
        }
        return c;
    }

    /** Resting point of the thumb in world coordinates. */
    public double[] restPoint() {
        return pointAt(restPhi, bandMid(restPhi));
    }

    // ------------------------------------------------------------------ defaults

    /**
     * Reasonable guess used before the user calibrates.
     * screenW/H are the display size in mm.
     */
    public static ThumbProfile defaults(boolean right, double screenW, double screenH) {
        ThumbProfile p = new ThumbProfile(right);
        double small = Math.min(screenW, screenH);
        boolean wide = screenW > 100; // unfolded or landscape: thumbs come in from the sides
        double rOut = wide ? 74 : Geo.clamp(0.82 * small, 52, 68);
        double rIn = wide ? 34 : Geo.clamp(0.40 * small, 26, 34);
        double px = wide ? -14 : -6;
        double py = wide ? -2 : -6;
        p.pivotX = right ? screenW - px : px;
        p.pivotY = py;
        p.phiLo = Math.toRadians(-15);
        p.phiHi = Math.toRadians(115);
        for (int i = 0; i < BINS; i++) {
            double phi = Geo.lerp(p.phiLo, p.phiHi, i / (double) (BINS - 1));
            // thumbs reach a little less far when curling straight up
            double upFactor = 1.0 - 0.10 * Math.max(0, Math.sin(phi) - 0.6) / 0.4;
            p.rOut[i] = rOut * upFactor;
            p.rIn[i] = rIn;
        }
        p.spanLo = Math.toRadians(wide ? -8 : 8);
        p.spanHi = Math.toRadians(100);
        p.restFrac = 0.5;
        p.restPhi = Math.toRadians(52);
        p.calibrated = false;
        return p;
    }

    // ------------------------------------------------------------------ fitting

    /**
     * Builds a profile from the setup gestures.
     *
     * @param outer points (x, y mm) from the "farthest comfortable arc" sweeps
     * @param inner points from the "thumb curled in" sweeps (may be empty)
     * @param rest  points from the "where does your thumb rest" taps (may be empty)
     * @return a calibrated profile, or null if the input is unusable
     */
    public static ThumbProfile fit(boolean right, List<double[]> outer, List<double[]> inner,
                                   List<double[]> rest, double screenW, double screenH) {
        if (outer == null || outer.size() < 8) return null;
        if (inner == null) inner = new ArrayList<>();
        if (rest == null) rest = new ArrayList<>();
        ThumbProfile p = new ThumbProfile(right);

        // 1. Pivot: least-squares fit of two CONCENTRIC circles (outer & inner sweeps).
        //    x^2 + y^2 = 2a x + 2b y + c_k  is linear in (a, b, c_out, c_in).
        boolean useInner = inner.size() >= 6;
        int nu = useInner ? 4 : 3;
        double[][] ata = new double[nu][nu];
        double[] atb = new double[nu];
        List<double[]> all = new ArrayList<>(outer);
        all.addAll(inner);
        for (int k = 0; k < all.size(); k++) {
            double[] q = all.get(k);
            boolean isOuter = k < outer.size();
            if (!isOuter && !useInner) continue;
            double[] row = new double[nu];
            row[0] = 2 * q[0];
            row[1] = 2 * q[1];
            if (isOuter) row[2] = 1; else row[3] = 1;
            double rhs = q[0] * q[0] + q[1] * q[1];
            for (int i = 0; i < nu; i++) {
                atb[i] += row[i] * rhs;
                for (int j = 0; j < nu; j++) ata[i][j] += row[i] * row[j];
            }
        }
        // light ridge regularisation keeps nearly-straight sweeps stable
        for (int i = 0; i < nu; i++) ata[i][i] += 1e-6;
        double[] sol = Geo.solve(ata, atb);

        double cx = 0, cy = 0;
        for (double[] q : outer) { cx += q[0]; cy += q[1]; }
        cx /= outer.size();
        cy /= outer.size();

        double px, py;
        if (sol == null) {
            ThumbProfile d = defaults(right, screenW, screenH);
            px = d.pivotX;
            py = d.pivotY;
        } else {
            px = sol[0];
            py = sol[1];
        }
        // 2. Plausibility: the pivot must sit below / outside the sweep, at a human distance.
        double dist = Geo.hypot(cx - px, cy - py);
        double maxR = 150, minR = 25;
        if (!(dist >= minR && dist <= maxR) || Double.isNaN(dist)) {
            ThumbProfile d = defaults(right, screenW, screenH);
            double dx = d.pivotX - cx, dy = d.pivotY - cy;
            double dd = Math.max(1e-6, Geo.hypot(dx, dy));
            double want = Geo.clamp(dist, minR, maxR);
            if (Double.isNaN(dist)) want = dd;
            // keep the fitted direction if it is sane, otherwise use the default direction
            double ux = dx / dd, uy = dy / dd;
            if (!Double.isNaN(dist) && dist > 1e-3) {
                ux = (px - cx) / dist;
                uy = (py - cy) / dist;
            }
            px = cx + ux * want;
            py = cy + uy * want;
        }
        // A typing thumb's base does not sit well above the arc it sweeps; if the fit
        // says so, the sweep was too straight to locate it - drop it below the arc.
        if (py > cy + 15) {
            py = cy - Math.max(15, 0.5 * Geo.clamp(dist, minR, maxR));
        }
        p.pivotX = px;
        p.pivotY = py;

        // 3. Band boundaries per angle, straight from the traces (no circle assumption).
        int no = outer.size(), ni = inner.size();
        double[] phO = new double[no], rO = new double[no];
        double[] phI = new double[ni], rI = new double[ni];
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (int i = 0; i < no; i++) {
            double[] q = outer.get(i);
            phO[i] = p.localPhi(q[0], q[1]);
            rO[i] = p.radius(q[0], q[1]);
            lo = Math.min(lo, phO[i]);
            hi = Math.max(hi, phO[i]);
        }
        for (int i = 0; i < ni; i++) {
            double[] q = inner.get(i);
            phI[i] = p.localPhi(q[0], q[1]);
            rI[i] = p.radius(q[0], q[1]);
            lo = Math.min(lo, phI[i]);
            hi = Math.max(hi, phI[i]);
        }
        if (hi - lo < Math.toRadians(20)) {
            double m = 0.5 * (lo + hi);
            lo = m - Math.toRadians(10);
            hi = m + Math.toRadians(10);
        }
        p.phiLo = lo - 0.05;
        p.phiHi = hi + 0.05;
        binMedians(p, phO, rO, no, p.rOut);
        boolean haveInner = ni >= 4 && binMedians(p, phI, rI, ni, p.rIn);
        double meanOut = 0;
        for (double v : p.rOut) meanOut += v;
        meanOut /= BINS;
        if (!haveInner) {
            for (int i = 0; i < BINS; i++) p.rIn[i] = Math.max(12, p.rOut[i] - Math.max(18, 0.45 * meanOut));
        }
        for (int i = 0; i < BINS; i++) {
            if (p.rOut[i] - p.rIn[i] < 12) {
                double m = 0.5 * (p.rOut[i] + p.rIn[i]);
                p.rIn[i] = m - 6;
                p.rOut[i] = m + 6;
            }
            p.rIn[i] = Math.max(8, p.rIn[i]);
        }
        smooth(p.rOut);
        smooth(p.rIn);

        p.spanLo = Geo.percentile(phO, no, 0.04);
        p.spanHi = Geo.percentile(phO, no, 0.96);
        if (p.spanHi - p.spanLo < Math.toRadians(25)) {
            double m = 0.5 * (p.spanLo + p.spanHi);
            p.spanLo = m - Math.toRadians(12.5);
            p.spanHi = m + Math.toRadians(12.5);
        }

        // 4. Resting position.
        if (rest.size() > 0) {
            double sf = 0, sp = 0;
            for (double[] q : rest) {
                double phi = p.localPhi(q[0], q[1]);
                double r = p.radius(q[0], q[1]);
                double in = p.bandIn(phi), out = p.bandOut(phi);
                sf += (r - in) / Math.max(1e-3, out - in);
                sp += phi;
            }
            p.restFrac = Geo.clamp(sf / rest.size(), 0.2, 0.8);
            p.restPhi = Geo.clamp(sp / rest.size(), p.spanLo, p.spanHi);
        } else {
            p.restFrac = 0.5;
            p.restPhi = 0.5 * (p.spanLo + p.spanHi);
        }
        p.calibrated = true;
        return p;
    }

    /** Fills out[] with per-bin medians; fills gaps by interpolation. Returns false if no data. */
    private static boolean binMedians(ThumbProfile p, double[] ph, double[] r, int n, double[] out) {
        double[][] buckets = new double[BINS][n];
        int[] counts = new int[BINS];
        for (int i = 0; i < n; i++) {
            int b = (int) Math.round((ph[i] - p.phiLo) / (p.phiHi - p.phiLo) * (BINS - 1));
            b = (int) Geo.clamp(b, 0, BINS - 1);
            buckets[b][counts[b]++] = r[i];
        }
        boolean[] has = new boolean[BINS];
        boolean any = false;
        for (int b = 0; b < BINS; b++) {
            if (counts[b] > 0) {
                out[b] = Geo.median(buckets[b], counts[b]);
                has[b] = true;
                any = true;
            }
        }
        if (!any) return false;
        for (int b = 0; b < BINS; b++) {
            if (has[b]) continue;
            int l = b - 1, h = b + 1;
            while (l >= 0 && !has[l]) l--;
            while (h < BINS && !has[h]) h++;
            if (l >= 0 && h < BINS) out[b] = Geo.lerp(out[l], out[h], (b - l) / (double) (h - l));
            else if (l >= 0) out[b] = out[l];
            else out[b] = out[h];
        }
        return true;
    }

    private static void smooth(double[] v) {
        for (int pass = 0; pass < 2; pass++) {
            double[] c = v.clone();
            for (int i = 0; i < v.length; i++) {
                double a = c[Math.max(0, i - 1)], b = c[i], d = c[Math.min(v.length - 1, i + 1)];
                v[i] = 0.25 * a + 0.5 * b + 0.25 * d;
            }
        }
    }

    // ------------------------------------------------------------------ persistence

    /** Flat numeric encoding (the Android layer wraps it in JSON). */
    public double[] toArray() {
        double[] a = new double[11 + 2 * BINS];
        int k = 0;
        a[k++] = right ? 1 : 0;
        a[k++] = pivotX;
        a[k++] = pivotY;
        a[k++] = phiLo;
        a[k++] = phiHi;
        a[k++] = spanLo;
        a[k++] = spanHi;
        a[k++] = restFrac;
        a[k++] = restPhi;
        a[k++] = touchOrientation;
        a[k++] = calibrated ? (Double.isNaN(touchMajor) ? -1 : touchMajor) : -2;
        for (int i = 0; i < BINS; i++) a[k++] = rIn[i];
        for (int i = 0; i < BINS; i++) a[k++] = rOut[i];
        return a;
    }

    public static ThumbProfile fromArray(double[] a) {
        if (a == null || a.length != 11 + 2 * BINS) return null;
        int k = 0;
        ThumbProfile p = new ThumbProfile(a[k++] > 0.5);
        p.pivotX = a[k++];
        p.pivotY = a[k++];
        p.phiLo = a[k++];
        p.phiHi = a[k++];
        p.spanLo = a[k++];
        p.spanHi = a[k++];
        p.restFrac = a[k++];
        p.restPhi = a[k++];
        p.touchOrientation = a[k++];
        double flag = a[k++];
        p.calibrated = flag > -1.5;
        p.touchMajor = flag >= 0 ? flag : Double.NaN;
        for (int i = 0; i < BINS; i++) p.rIn[i] = a[k++];
        for (int i = 0; i < BINS; i++) p.rOut[i] = a[k++];
        return p;
    }
}
