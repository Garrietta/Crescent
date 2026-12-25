package com.garrietta.crescent.core;

import java.util.Arrays;

/**
 * Small math helpers shared by the ergonomic engine.
 *
 * Every coordinate in the core package is in millimetres in the DISPLAY FRAME:
 * origin at the bottom-left corner of the screen, x to the right, y UP.
 * Physical units keep a thumb profile valid when the user changes display zoom.
 */
public final class Geo {
    private Geo() {}

    public static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    public static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    public static double sigmoid(double x) {
        return 1.0 / (1.0 + Math.exp(-x));
    }

    public static double hypot(double x, double y) {
        return Math.sqrt(x * x + y * y);
    }

    /** Median of the first n values (copies, does not modify the input). */
    public static double median(double[] v, int n) {
        if (n <= 0) return Double.NaN;
        double[] c = Arrays.copyOf(v, n);
        Arrays.sort(c);
        return (n % 2 == 1) ? c[n / 2] : 0.5 * (c[n / 2 - 1] + c[n / 2]);
    }

    /** Percentile (0..1) of the first n values. */
    public static double percentile(double[] v, int n, double p) {
        if (n <= 0) return Double.NaN;
        double[] c = Arrays.copyOf(v, n);
        Arrays.sort(c);
        double idx = clamp(p, 0, 1) * (n - 1);
        int lo = (int) Math.floor(idx);
        int hi = Math.min(n - 1, lo + 1);
        return lerp(c[lo], c[hi], idx - lo);
    }

    /**
     * Solves the dense linear system A x = b with partial pivoting, leaving both as they are.
     * Returns null when the system is singular.
     */
    public static double[] solve(double[][] a, double[] b) {
        int n = b.length;
        double[][] m = new double[n][n + 1];
        for (int i = 0; i < n; i++) {
            System.arraycopy(a[i], 0, m[i], 0, n);
            m[i][n] = b[i];
        }
        for (int col = 0; col < n; col++) {
            int piv = col;
            for (int r = col + 1; r < n; r++) {
                if (Math.abs(m[r][col]) > Math.abs(m[piv][col])) piv = r;
            }
            if (Math.abs(m[piv][col]) < 1e-12) return null;
            double[] tmp = m[col]; m[col] = m[piv]; m[piv] = tmp;
            for (int r = 0; r < n; r++) {
                if (r == col) continue;
                double f = m[r][col] / m[col][col];
                if (f == 0) continue;
                for (int c = col; c <= n; c++) m[r][c] -= f * m[col][c];
            }
        }
        double[] x = new double[n];
        for (int i = 0; i < n; i++) x[i] = m[i][n] / m[i][i];
        return x;
    }

    /** Wraps an angle to (-PI, PI]. */
    public static double wrap(double a) {
        while (a <= -Math.PI) a += 2 * Math.PI;
        while (a > Math.PI) a -= 2 * Math.PI;
        return a;
    }
}
