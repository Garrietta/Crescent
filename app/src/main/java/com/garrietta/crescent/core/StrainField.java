package com.garrietta.crescent.core;

/**
 * A learned map of how hard it is for one thumb to press different places.
 *
 * Indexed in the thumb's own polar coordinates (local angle, radius). Each tap
 * splats a "strain" sample into the four nearest cells. Strain combines how
 * much the phone twisted/tilted in the hand around the tap (gyro + gravity)
 * with whether the tap fell short of the key (thumb at the end of its reach).
 *
 * Because it is a field rather than per-key numbers, it generalises: a hard
 * zone stays hard for every key that might be moved into it.
 */
public final class StrainField {
    public static final int NA = 12, NR = 8;
    /** Pseudo-count pulling sparse cells toward the global mean. */
    private static final double PRIOR = 6.0;

    public double phiLo, phiHi, rLo, rHi;
    public final double[] w = new double[NA * NR];
    public final double[] s = new double[NA * NR];
    public double totalW, totalS;

    public StrainField(ThumbProfile p) {
        phiLo = p.spanLo - 0.5;
        phiHi = p.spanHi + 0.5;
        rLo = Math.max(0, p.minIn() - 20);
        rHi = p.maxOut() + 25;
    }

    private StrainField() {}

    public double globalMean() {
        return totalW > 0 ? totalS / totalW : 1.0;
    }

    public double samples() {
        return totalW;
    }

    public void add(double phi, double r, double strain, double weight) {
        if (Double.isNaN(strain) || Double.isNaN(phi) || Double.isNaN(r) || weight <= 0) return;
        double fa = (phi - phiLo) / (phiHi - phiLo) * (NA - 1);
        double fr = (r - rLo) / (rHi - rLo) * (NR - 1);
        if (fa < -0.5 || fa > NA - 0.5 || fr < -0.5 || fr > NR - 0.5) {
            // outside the mapped region: only counts toward the global mean
            totalW += weight * 0.25;
            totalS += strain * weight * 0.25;
            return;
        }
        fa = Geo.clamp(fa, 0, NA - 1);
        fr = Geo.clamp(fr, 0, NR - 1);
        int a0 = (int) Math.floor(fa), r0 = (int) Math.floor(fr);
        int a1 = Math.min(NA - 1, a0 + 1), r1 = Math.min(NR - 1, r0 + 1);
        double ta = fa - a0, tr = fr - r0;
        splat(a0, r0, (1 - ta) * (1 - tr) * weight, strain);
        splat(a1, r0, ta * (1 - tr) * weight, strain);
        splat(a0, r1, (1 - ta) * tr * weight, strain);
        splat(a1, r1, ta * tr * weight, strain);
        totalW += weight;
        totalS += strain * weight;
    }

    private void splat(int a, int r, double wt, double strain) {
        if (wt <= 0) return;
        int i = r * NA + a;
        w[i] += wt;
        s[i] += strain * wt;
    }

    /**
     * Strain at (phi, r) relative to this thumb's average (1.0 = typical).
     * Cells with little data shrink toward 1.0.
     */
    public double relative(double phi, double r) {
        double g = globalMean();
        if (totalW < 20 || g <= 1e-9) return 1.0;
        double fa = Geo.clamp((phi - phiLo) / (phiHi - phiLo) * (NA - 1), 0, NA - 1);
        double fr = Geo.clamp((r - rLo) / (rHi - rLo) * (NR - 1), 0, NR - 1);
        int a0 = (int) Math.floor(fa), r0 = (int) Math.floor(fr);
        int a1 = Math.min(NA - 1, a0 + 1), r1 = Math.min(NR - 1, r0 + 1);
        double ta = fa - a0, tr = fr - r0;
        double v = (1 - ta) * (1 - tr) * cell(a0, r0, g) + ta * (1 - tr) * cell(a1, r0, g)
                + (1 - ta) * tr * cell(a0, r1, g) + ta * tr * cell(a1, r1, g);
        return v / g;
    }

    private double cell(int a, int r, double g) {
        int i = r * NA + a;
        return (s[i] + PRIOR * g) / (w[i] + PRIOR);
    }

    /** Fades old evidence so the map follows changes in grip over weeks. */
    public void decay(double f) {
        for (int i = 0; i < w.length; i++) {
            w[i] *= f;
            s[i] *= f;
        }
        totalW *= f;
        totalS *= f;
    }

    public double[] toArray() {
        double[] a = new double[6 + 2 * NA * NR];
        a[0] = phiLo; a[1] = phiHi; a[2] = rLo; a[3] = rHi; a[4] = totalW; a[5] = totalS;
        System.arraycopy(w, 0, a, 6, w.length);
        System.arraycopy(s, 0, a, 6 + w.length, s.length);
        return a;
    }

    public static StrainField fromArray(double[] a) {
        if (a == null || a.length != 6 + 2 * NA * NR) return null;
        StrainField f = new StrainField();
        f.phiLo = a[0]; f.phiHi = a[1]; f.rLo = a[2]; f.rHi = a[3]; f.totalW = a[4]; f.totalS = a[5];
        System.arraycopy(a, 6, f.w, 0, f.w.length);
        System.arraycopy(a, 6 + f.w.length, f.s, 0, f.s.length);
        return f;
    }
}
