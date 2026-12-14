package com.garrietta.crescent.core;

import java.util.HashMap;
import java.util.Map;

/**
 * Learns from everyday typing and proposes small, bounded layout adjustments.
 *
 * Two speeds:
 * <ul>
 *   <li><b>Invisible, immediate:</b> each key's touch target slides toward where
 *       the user actually lands on it ({@link #hitOffset}).</li>
 *   <li><b>Visible, between sessions:</b> {@link #proposeTargets} nudges keys
 *       (a fraction of a millimetre at a time) toward the user's real aim
 *       point and away from high-strain zones. Never mid-sentence.</li>
 * </ul>
 *
 * Each tap is decomposed relative to the thumb that made it: a tap that lands
 * on the side of the key nearest the thumb's pivot is an UNDERSHOOT (the key
 * sits at the end of the thumb's reach) and counts as strain; landing on the
 * far side is an overshoot (thumb is cramped).
 */
public final class AdaptiveModel {

    public static final class KeyStat {
        public double n, sx, sy;          // aim samples and summed offsets (touch - key centre, mm)
        public double strainSum, strainN; // strain samples
        public double nL, nR;             // thumb attribution
        public double uses;               // presses, for personal key frequency
        public double vn, sxx, syy, sxy;  // weight and summed second moments of the offsets, for spread
        double lastDx, lastDy, lastW, lastStrain;
        boolean hasLast;

        public double[] toArray() {
            return new double[]{n, sx, sy, strainSum, strainN, nL, nR, uses, vn, sxx, syy, sxy};
        }

        public static KeyStat fromArray(double[] a) {
            KeyStat k = new KeyStat();
            if (a == null || a.length < 8) return k;
            k.n = a[0]; k.sx = a[1]; k.sy = a[2]; k.strainSum = a[3]; k.strainN = a[4];
            k.nL = a[5]; k.nR = a[6]; k.uses = a[7];
            if (a.length >= 12) {
                k.vn = a[8]; k.sxx = a[9]; k.syy = a[10]; k.sxy = a[11];
            }
            return k;
        }

        void addAim(double dx, double dy, double w) {
            n += w;
            sx += dx * w;
            sy += dy * w;
            vn += w;
            sxx += dx * dx * w;
            syy += dy * dy * w;
            sxy += dx * dy * w;
        }
    }

    /** Samples needed before a key is allowed to move visibly. */
    public static final int MIN_SAMPLES = 10;
    /** Largest visible move per tuning step, as a fraction of key pitch. */
    public static final double MAX_STEP = 0.12;
    /** Largest total drift from the calibrated layout, as a fraction of key pitch. */
    public static final double MAX_DRIFT = 1.0;

    public final Map<String, KeyStat> stats = new HashMap<>();
    public StrainField fieldL, fieldR;
    /** Running mean of the raw sensor strain metric, used to normalise it. */
    public double sensorMean = Double.NaN;
    public int tapsSinceTune;
    public int totalTaps;

    public AdaptiveModel(ThumbProfile left, ThumbProfile right) {
        fieldL = new StrainField(left);
        fieldR = new StrainField(right);
    }

    public KeyStat stat(String slot) {
        KeyStat k = stats.get(slot);
        if (k == null) {
            k = new KeyStat();
            stats.put(slot, k);
        }
        return k;
    }

    /**
     * Records one press.
     *
     * @param tx,ty        touch point (mm, display frame)
     * @param kx,ky        centre of the key that was pressed
     * @param sensorStrain raw motion metric around the tap (gyro energy + tilt), NaN if unavailable
     * @param pRight       probability the right thumb made the tap
     * @return the combined strain value recorded for this tap
     */
    public double recordTap(String slot, double tx, double ty, double kx, double ky,
                            double pitchX, double pitchY, double sensorStrain, double pRight,
                            ThumbProfile left, ThumbProfile right) {
        return recordTap(slot, tx, ty, kx, ky, pitchX, pitchY, sensorStrain, pRight, left, right, 1.0);
    }

    /** As above, with how much this tap counts (taps in unrecognised words count less). */
    public double recordTap(String slot, double tx, double ty, double kx, double ky,
                            double pitchX, double pitchY, double sensorStrain, double pRight,
                            ThumbProfile left, ThumbProfile right, double weight) {
        double dx = Geo.clamp(tx - kx, -0.7 * pitchX, 0.7 * pitchX);
        double dy = Geo.clamp(ty - ky, -0.7 * pitchY, 0.7 * pitchY);
        double w = Geo.clamp(weight, 0, 1);
        KeyStat k = stat(slot);
        k.addAim(dx, dy, w);
        k.nR += pRight * w;
        k.nL += (1 - pRight) * w;
        k.uses += 1;

        // Normalise the sensor metric against this user's typical motion.
        double rel = 1.0;
        if (!Double.isNaN(sensorStrain) && sensorStrain >= 0) {
            if (Double.isNaN(sensorMean)) sensorMean = Math.max(1e-6, sensorStrain);
            rel = Geo.clamp(sensorStrain / Math.max(1e-6, sensorMean), 0, 5);
            sensorMean = 0.98 * sensorMean + 0.02 * Math.max(1e-6, sensorStrain);
        }
        // Reach evidence: did the thumb fall short of the key or jam past it?
        ThumbProfile t = pRight >= 0.5 ? right : left;
        double[] u = t.radialUnit(kx, ky);
        double along = (dx * u[0] + dy * u[1]) / (0.5 * pitchY); // + = beyond centre, away from pivot
        double strain = rel + 0.6 * Math.max(0, -along) + 0.25 * Math.max(0, along);

        k.strainSum += strain;
        k.strainN += 1;
        k.lastDx = dx;
        k.lastDy = dy;
        k.lastW = w;
        k.lastStrain = strain;
        k.hasLast = true;

        if (pRight > 0.02) fieldR.add(right.localPhi(kx, ky), right.radius(kx, ky), strain, pRight * w);
        if (pRight < 0.98) fieldL.add(left.localPhi(kx, ky), left.radius(kx, ky), strain, (1 - pRight) * w);
        tapsSinceTune++;
        totalTaps++;
        return strain;
    }

    /** The last press on this key was a mistake (deleted right away): forget its aim sample. */
    public void undoLast(String slot) {
        KeyStat k = stats.get(slot);
        if (k == null || !k.hasLast) return;
        k.n = Math.max(0, k.n - k.lastW);
        k.sx -= k.lastDx * k.lastW;
        k.sy -= k.lastDy * k.lastW;
        k.vn = Math.max(0, k.vn - k.lastW);
        k.sxx = Math.max(0, k.sxx - k.lastDx * k.lastDx * k.lastW);
        k.syy = Math.max(0, k.syy - k.lastDy * k.lastDy * k.lastW);
        k.sxy -= k.lastDx * k.lastDy * k.lastW;
        k.strainSum -= k.lastStrain;
        k.strainN = Math.max(0, k.strainN - 1);
        k.uses = Math.max(0, k.uses - 1);
        k.hasLast = false;
    }

    /**
     * A tap at (tx, ty) was meant for this key (the user deleted the wrong letter
     * and typed this one). Teaches where the user's aim for this key really lands.
     */
    public void recordMiss(String slot, double tx, double ty, double kx, double ky, double pitchX, double pitchY) {
        recordMiss(slot, tx, ty, kx, ky, pitchX, pitchY, 0.7);
    }

    /** As above, with how much this miss counts. */
    public void recordMiss(String slot, double tx, double ty, double kx, double ky, double pitchX, double pitchY, double weight) {
        double dx = Geo.clamp(tx - kx, -0.9 * pitchX, 0.9 * pitchX);
        double dy = Geo.clamp(ty - ky, -0.9 * pitchY, 0.9 * pitchY);
        KeyStat k = stat(slot);
        k.addAim(dx, dy, Geo.clamp(weight, 0, 1));
        k.strainSum += 1.3; // a miss is a sign of difficulty
        k.strainN += 1;
    }

    /**
     * What the touch decoder needs to know about this key: where taps on it centre,
     * relative to the drawn key, and how they spread.
     *
     * @return {offX, offY, varXX, varYY, varXY, n}; variances are NaN until there is enough data
     */
    public double[] touchModel(String slot, double pitchX, double pitchY) {
        double[] off = hitOffset(slot, pitchX, pitchY);
        KeyStat k = stats.get(slot);
        if (k == null || k.n <= 0 || k.vn < 3) return new double[]{off[0], off[1], Double.NaN, Double.NaN, Double.NaN, 0};
        double mx = k.sx / k.n, my = k.sy / k.n;
        double vxx = Math.max(0, k.sxx / k.vn - mx * mx);
        double vyy = Math.max(0, k.syy / k.vn - my * my);
        double vxy = k.sxy / k.vn - mx * my;
        return new double[]{off[0], off[1], vxx, vyy, vxy, k.vn};
    }

    /** Where to centre this key's invisible touch target, relative to the drawn key (mm). */
    public double[] hitOffset(String slot, double pitchX, double pitchY) {
        KeyStat k = stats.get(slot);
        if (k == null || k.n < 3) return new double[]{0, 0};
        double shrink = k.n / (k.n + 8.0);
        double ox = k.sx / k.n * shrink, oy = k.sy / k.n * shrink;
        return new double[]{Geo.clamp(ox, -0.35 * pitchX, 0.35 * pitchX), Geo.clamp(oy, -0.35 * pitchY, 0.35 * pitchY)};
    }

    /** Probability the right thumb presses this key, learned (falls back to prior). */
    public double learnedPRight(String slot, double prior) {
        KeyStat k = stats.get(slot);
        if (k == null) return prior;
        return (k.nR + 4 * prior) / (k.nL + k.nR + 4);
    }

    /**
     * Proposes target positions for keys that have enough evidence.
     *
     * @param current layout on screen now
     * @param base    layout produced right after calibration (drift is bounded around it)
     */
    public Map<String, double[]> proposeTargets(LayoutSolver.Placed[] current, LayoutSolver.Placed[] base,
                                                LayoutSolver.Mode mode, ThumbProfile left, ThumbProfile right,
                                                double pitchX, double pitchY) {
        Map<String, double[]> out = new HashMap<>();
        Map<String, LayoutSolver.Placed> baseMap = new HashMap<>();
        if (base != null) for (LayoutSolver.Placed q : base) baseMap.put(q.slot, q);
        for (LayoutSolver.Placed q : current) {
            KeyStat k = stats.get(q.slot);
            if (k == null || k.n < MIN_SAMPLES) continue;
            // 1. Aim: move toward where the user actually presses.
            double shrink = k.n / (k.n + 15.0);
            double ax = 0.6 * k.sx / k.n * shrink, ay = 0.6 * k.sy / k.n * shrink;
            // 2. Strain: if this spot is harder than the thumb's average, slide toward its sweet radius.
            boolean useRight;
            if (mode == LayoutSolver.Mode.ONE_LEFT) useRight = false;
            else if (mode == LayoutSolver.Mode.ONE_RIGHT) useRight = true;
            else if (mode == LayoutSolver.Mode.SPLIT) useRight = q.cluster == 1;
            else useRight = k.nR >= k.nL;
            ThumbProfile t = useRight ? right : left;
            StrainField f = useRight ? fieldR : fieldL;
            double sx = 0, sy = 0;
            if (k.strainN >= 12) {
                double rel = (k.strainSum / k.strainN) / Math.max(1e-6, f.globalMean());
                if (rel > 1.12) {
                    double phi = t.localPhi(q.x, q.y), r = t.radius(q.x, q.y);
                    double mid = t.bandMid(phi);
                    double gap = mid - r;
                    double mag = Math.min(0.10 * pitchY, 0.3 * (rel - 1) * pitchY);
                    mag = Math.min(mag, 0.5 * Math.abs(gap));
                    double[] u = t.radialUnit(q.x, q.y);
                    double sgn = gap >= 0 ? 1 : -1;
                    sx = sgn * mag * u[0];
                    sy = sgn * mag * u[1];
                }
            }
            double mx = ax + sx, my = ay + sy;
            double m = Geo.hypot(mx, my), cap = MAX_STEP * pitchX;
            if (m > cap) { mx *= cap / m; my *= cap / m; }
            if (m < 0.05) continue; // nothing worth moving
            double tx = q.x + mx, ty = q.y + my;
            LayoutSolver.Placed b = baseMap.get(q.slot);
            if (b != null) {
                double ddx = tx - b.x, ddy = ty - b.y, dd = Geo.hypot(ddx, ddy), lim = MAX_DRIFT * pitchX;
                if (dd > lim) {
                    tx = b.x + ddx * lim / dd;
                    ty = b.y + ddy * lim / dd;
                }
            }
            out.put(q.slot, new double[]{tx, ty});
        }
        return out;
    }

    /**
     * Limits how far any key moves in one tuning step, then re-bases the aim
     * statistics on the new key centres and lets old evidence fade.
     */
    public LayoutSolver.Placed[] commit(LayoutSolver.Placed[] before, LayoutSolver.Placed[] after, double pitchX) {
        Map<String, LayoutSolver.Placed> old = new HashMap<>();
        for (LayoutSolver.Placed q : before) old.put(q.slot, q);
        double cap = MAX_STEP * pitchX * 1.25;
        LayoutSolver.Placed[] out = new LayoutSolver.Placed[after.length];
        for (int i = 0; i < after.length; i++) {
            LayoutSolver.Placed q = after[i].copy();
            LayoutSolver.Placed o = old.get(q.slot);
            if (o != null) {
                double dx = q.x - o.x, dy = q.y - o.y, d = Geo.hypot(dx, dy);
                if (d > cap) {
                    q.x = o.x + dx * cap / d;
                    q.y = o.y + dy * cap / d;
                }
                KeyStat k = stats.get(q.slot);
                if (k != null) {
                    // touches did not move, the key did: offsets are now relative to the new centre
                    double mx = q.x - o.x, my = q.y - o.y;
                    double ax = k.n > 0 ? k.sx / k.n : 0, ay = k.n > 0 ? k.sy / k.n : 0;
                    k.sxx = Math.max(0, k.sxx - 2 * mx * ax * k.vn + k.vn * mx * mx);
                    k.syy = Math.max(0, k.syy - 2 * my * ay * k.vn + k.vn * my * my);
                    k.sxy += -mx * ay * k.vn - my * ax * k.vn + k.vn * mx * my;
                    k.sx -= k.n * mx;
                    k.sy -= k.n * my;
                }
            }
            out[i] = q;
        }
        for (KeyStat k : stats.values()) {
            k.n *= 0.6; k.sx *= 0.6; k.sy *= 0.6;
            k.vn *= 0.6; k.sxx *= 0.6; k.syy *= 0.6; k.sxy *= 0.6;
            k.strainSum *= 0.8; k.strainN *= 0.8;
            k.hasLast = false;
        }
        fieldL.decay(0.97);
        fieldR.decay(0.97);
        tapsSinceTune = 0;
        return out;
    }

    /**
     * Keys moved from {@code before} to {@code after} by a whole-layout change (the typing
     * test's reach fit): the touches stay where they were, so every key's aim statistics are
     * re-expressed around its new centre. No step cap and no fading, unlike {@link #commit}.
     */
    public void rebase(LayoutSolver.Placed[] before, LayoutSolver.Placed[] after) {
        Map<String, LayoutSolver.Placed> old = new HashMap<>();
        for (LayoutSolver.Placed q : before) old.put(q.slot, q);
        for (LayoutSolver.Placed q : after) {
            LayoutSolver.Placed o = old.get(q.slot);
            KeyStat k = stats.get(q.slot);
            if (o == null || k == null) continue;
            double mx = q.x - o.x, my = q.y - o.y;
            double ax = k.n > 0 ? k.sx / k.n : 0, ay = k.n > 0 ? k.sy / k.n : 0;
            k.sxx = Math.max(0, k.sxx - 2 * mx * ax * k.vn + k.vn * mx * mx);
            k.syy = Math.max(0, k.syy - 2 * my * ay * k.vn + k.vn * my * my);
            k.sxy += -mx * ay * k.vn - my * ax * k.vn + k.vn * mx * my;
            k.sx -= k.n * mx;
            k.sy -= k.n * my;
            k.hasLast = false;
        }
    }

    /** Blends personal usage into key frequencies once there is enough typing. */
    public void personalise(KeySpec[] specs) {
        double total = 0;
        for (KeySpec s : specs) {
            KeyStat k = stats.get(s.slot);
            if (k != null) total += k.uses;
        }
        double mean = total / Math.max(1, specs.length);
        double blend = Geo.clamp(total / 3000.0, 0, 0.6);
        for (KeySpec s : specs) {
            KeyStat k = stats.get(s.slot);
            double personal = (k == null || mean <= 0) ? s.freq : Geo.clamp(k.uses / mean, 0.2, 4);
            s.freq = Geo.lerp(s.freq, personal, blend);
            s.pRight = learnedPRight(s.slot, s.pRight);
        }
    }

    /** Mean aim error magnitude over keys with data (mm) - a convergence indicator. */
    public double meanAimError() {
        double sum = 0;
        int c = 0;
        for (KeyStat k : stats.values()) {
            if (k.n < 3) continue;
            sum += Geo.hypot(k.sx / k.n, k.sy / k.n);
            c++;
        }
        return c == 0 ? 0 : sum / c;
    }
}
