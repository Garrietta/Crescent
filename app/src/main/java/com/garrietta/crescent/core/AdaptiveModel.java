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
 *   <li><b>Visible, between sessions:</b> {@link #creep} brings each
 *       thumb's keys (a fraction of a millimetre at a time) to where they are
 *       really hit, for as long as that helps ({@link Place}). Never
 *       mid-sentence.</li>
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

        /** Keeps what the taps say, and lets it count for no more than so many of them. */
        void limit(double taps) {
            if (n <= taps) return;
            double f = taps / n;
            n *= f; sx *= f; sy *= f;
            vn *= f; sxx *= f; syy *= f; sxy *= f;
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
    /** Furthest a key goes from its place in the fitted layout for an AI review, as a fraction of key pitch... */
    public static final double MAX_DRIFT = 1.0;
    /** ...and for everyday typing, which has no way to tell whether it helped. */
    public static final double MAX_CREEP = 0.3;
    /** How far a touch target leans where every key can move by itself, and where all keep to one line ({@link Even}). */
    public static final double LEAN = 0.35, LEAN_FAR = 0.5;
    /** What is believed about a key's taps beforehand counts as this many of them. */
    private static final double DOUBT = 8;
    /** Share of a habit that is left at each tuning step (some 150 taps). */
    private static final double HABIT_FADE = 0.8;

    public final Map<String, KeyStat> stats = new HashMap<>();
    public StrainField fieldL, fieldR;
    /** Running mean of the raw sensor strain metric, used to normalise it. */
    public double sensorMean = Double.NaN;
    public int tapsSinceTune;
    public int totalTaps;
    /** Where each half's keys belong; a keyboard in one piece has only the first. */
    public final Place[] places = {new Place(), new Place()};
    /**
     * Where thumbs may still look for a key that was put somewhere else, {dx, dy} mm from where it is
     * now. It is what is believed about a key's taps before there are any, and it fades: people
     * get used to what they see.
     */
    public final Map<String, double[]> habit = new HashMap<>();
    /** The furthest a touch target may lean away from its key, as a share of key pitch. */
    public double most = LEAN;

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

        if (pRight > 0.02) fieldR.add(right.localPhi(kx, ky), right.radius(kx, ky), strain, pRight * w);
        if (pRight < 0.98) fieldL.add(left.localPhi(kx, ky), left.radius(kx, ky), strain, (1 - pRight) * w);
        tapsSinceTune++;
        totalTaps++;
        return strain;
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
        double[] h = habit.get(slot);
        double hx = h == null ? 0 : h[0], hy = h == null ? 0 : h[1];
        double ox = hx, oy = hy;
        if (k != null && k.n >= 3) {
            ox = (k.sx + DOUBT * hx) / (k.n + DOUBT);
            oy = (k.sy + DOUBT * hy) / (k.n + DOUBT);
        }
        return new double[]{Geo.clamp(ox, -most * pitchX, most * pitchX), Geo.clamp(oy, -most * pitchY, most * pitchY)};
    }

    /**
     * How far this key's touch area stands from the key itself, mm. That is where its taps land,
     * except along a wide key: it is hit wherever that is handiest, which says nothing about its ends.
     */
    public double[] area(LayoutSolver.Placed q, double pitchX, double pitchY) {
        double[] to = hitOffset(q.slot, pitchX, pitchY);
        if (q.w >= WIDE * pitchX) {
            double[] h = habit.get(q.slot);
            to[0] = h == null ? 0 : Geo.clamp(h[0], -most * pitchX, most * pitchX);
        }
        return to;
    }

    /** Probability the right thumb presses this key, learned (falls back to prior). */
    public double learnedPRight(String slot, double prior) {
        KeyStat k = stats.get(slot);
        if (k == null) return prior;
        return (k.nR + 4 * prior) / (k.nL + k.nR + 4);
    }

    /** A half needs evidence on this many keys before its shape creeps. */
    public static final int MIN_KEYS = 6;
    /** A key wider than this many pitches (space, Shift) is hit wherever on it is handiest: that says nothing about aim. */
    public static final double WIDE = 1.3;
    /** Share of what the shape has left that one step takes, and the most it moves any key, as a fraction of key pitch. */
    private static final double PACE = 0.5, MAX_SHAPE_STEP = 0.05;

    /**
     * Where everyday typing would have the keys go: {dx, dy} mm for every key, or null when there
     * is nothing worth moving.
     *
     * <p>Two things, for each half. Its <b>place</b>: what all its taps have in common ({@link Place}).
     * And its <b>shape</b>: one even stretch, squeeze or lean that explains best how the keys' taps
     * differ (far keys that fall short draw in, a row hit wider than it is spreads). Every key
     * follows both, also those hardly ever typed, so rows stay rows. The shape takes no key further
     * than {@link #MAX_CREEP} from {@code base}. What single keys have left over is the touch
     * targets' ({@link #hitOffset}).
     */
    public double[][] creep(LayoutSolver.Placed[] now, LayoutSolver.Placed[] base, LayoutSolver.Mode mode, double pitchX) {
        double[][] by = new double[now.length][2];
        Map<String, LayoutSolver.Placed> home = new HashMap<>();
        if (base != null) for (LayoutSolver.Placed q : base) home.put(q.slot, q);
        double most = 0;
        for (int g = 0; g < (mode == LayoutSolver.Mode.SPLIT ? 2 : 1); g++) {
            double mx = 0, my = 0;
            int m = 0, known = 0;
            for (LayoutSolver.Placed q : now) {
                if (mode == LayoutSolver.Mode.SPLIT && q.cluster != g) continue;
                mx += q.x;
                my += q.y;
                m++;
                KeyStat k = stats.get(q.slot);
                if (k != null && k.n >= MIN_SAMPLES && q.w < WIDE * pitchX) known++;
            }
            double[] go = places[g].look(pitchX);
            if (go != null) {
                for (int i = 0; i < now.length; i++) {
                    if (mode == LayoutSolver.Mode.SPLIT && now[i].cluster != g) continue;
                    by[i][0] = go[0];
                    by[i][1] = go[1];
                }
                most = Math.max(most, Geo.hypot(go[0], go[1]));
            }
            if (known < MIN_KEYS) continue;
            mx /= m;
            my /= m;
            // offset = a + b (x - mx) + c (y - my), for each direction; b and c start at nothing and need evidence
            double[][] a = new double[3][3];
            double[] bx = new double[3], bz = new double[3];
            a[1][1] = a[2][2] = 1 / (SHAPE_PRIOR * SHAPE_PRIOR);
            for (LayoutSolver.Placed q : now) {
                if (mode == LayoutSolver.Mode.SPLIT && q.cluster != g) continue;
                KeyStat k = stats.get(q.slot);
                if (k == null || k.n < MIN_SAMPLES || q.w >= WIDE * pitchX) continue;
                double ox = k.sx / k.n, oy = k.sy / k.n;
                double w = 1 / (KEY_NOISE * KEY_NOISE + TAP_NOISE * TAP_NOISE / k.n);
                double[] u = {1, q.x - mx, q.y - my};
                for (int r = 0; r < 3; r++) {
                    for (int c = 0; c < 3; c++) a[r][c] += w * u[r] * u[c];
                    bx[r] += w * u[r] * ox;
                    bz[r] += w * u[r] * oy;
                }
            }
            double[] fx = Geo.solve(a, bx), fy = Geo.solve(a, bz);
            if (fx == null || fy == null) continue;
            // as much of it as one step may take, and as brings no key too far from home
            double[] sx = new double[now.length], sy = new double[now.length];
            double far = 0, share = PACE;
            for (int i = 0; i < now.length; i++) {
                if (mode == LayoutSolver.Mode.SPLIT && now[i].cluster != g) continue;
                // where coming to meet the thumb doesn't help, neither does this
                sx[i] = places[g].worth(0) * (fx[1] * (now[i].x - mx) + fx[2] * (now[i].y - my));
                sy[i] = places[g].worth(1) * (fy[1] * (now[i].x - mx) + fy[2] * (now[i].y - my));
                far = Math.max(far, Geo.hypot(sx[i], sy[i]));
            }
            if (far * share > MAX_SHAPE_STEP * pitchX) share = MAX_SHAPE_STEP * pitchX / far;
            for (int i = 0; i < now.length; i++) {
                LayoutSolver.Placed h = home.get(now[i].slot);
                if (h == null || (mode == LayoutSolver.Mode.SPLIT && now[i].cluster != g)) continue;
                double ax = now[i].x - h.x - places[g].goneX(), ay = now[i].y - h.y - places[g].goneY();
                share = Math.min(share, reach(ax, ay, sx[i], sy[i], Math.max(MAX_CREEP * pitchX, Geo.hypot(ax, ay))));
            }
            for (int i = 0; i < now.length; i++) {
                by[i][0] += share * sx[i];
                by[i][1] += share * sy[i];
                most = Math.max(most, Geo.hypot(by[i][0], by[i][1]));
            }
        }
        return most < 0.05 ? null : by;
    }

    /** Stretch or lean that is believed without question: 3 hundredths of a millimetre for each millimetre. */
    private static final double SHAPE_PRIOR = 0.03;
    /** How far one key's own aim strays from its neighbours', and one tap from its key's aim, mm. */
    private static final double KEY_NOISE = 0.5, TAP_NOISE = 1.2;

    /** The largest share (0 to 1) of (dx, dy) that can be added to (x, y) without leaving the circle of radius r. */
    private static double reach(double x, double y, double dx, double dy, double r) {
        double a = dx * dx + dy * dy, b = x * dx + y * dy, c = x * x + y * y - r * r;
        if (a < 1e-12) return 1;
        return Geo.clamp((-b + Math.sqrt(Math.max(0, b * b - a * c))) / a, 0, 1);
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
                shiftHabit(q.slot, o.x - q.x, o.y - q.y);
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
        }
        fadeHabit();
        fieldL.decay(0.97);
        fieldR.decay(0.97);
        tapsSinceTune = 0;
        return out;
    }

    private void shiftHabit(String slot, double dx, double dy) {
        double[] h = habit.get(slot);
        if (h == null) return;
        h[0] += dx;
        h[1] += dy;
    }

    /**
     * All keys were put somewhere else at once. Nobody knows whether these thumbs will go on to where
     * the keys were or follow what they see, so what was learned makes room for new taps soon.
     */
    public void doubt() {
        for (KeyStat k : stats.values()) k.limit(NEW);
    }

    /** A tuning step that had nothing to move: old taps still make room for new ones. */
    public void stay() {
        fadeHabit();
        for (KeyStat k : stats.values()) k.limit(PLENTY);
        tapsSinceTune = 0;
    }

    /** Taps that everything learned about a key counts for: after its keyboard was drawn anew, and at any time. */
    private static final double NEW = 20, PLENTY = 60;

    /** One tuning step's worth of typing on what is there now: the old places count for less. */
    private void fadeHabit() {
        for (double[] h : habit.values()) {
            h[0] *= HABIT_FADE;
            h[1] *= HABIT_FADE;
        }
        habit.values().removeIf(h -> Geo.hypot(h[0], h[1]) < 0.05);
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
            if (o != null) shiftHabit(q.slot, o.x - q.x, o.y - q.y);
            KeyStat k = stats.get(q.slot);
            if (o == null || k == null) continue;
            double mx = q.x - o.x, my = q.y - o.y;
            double ax = k.n > 0 ? k.sx / k.n : 0, ay = k.n > 0 ? k.sy / k.n : 0;
            k.sxx = Math.max(0, k.sxx - 2 * mx * ax * k.vn + k.vn * mx * mx);
            k.syy = Math.max(0, k.syy - 2 * my * ay * k.vn + k.vn * my * my);
            k.sxy += -mx * ay * k.vn - my * ax * k.vn + k.vn * mx * my;
            k.sx -= k.n * mx;
            k.sy -= k.n * my;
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
}
