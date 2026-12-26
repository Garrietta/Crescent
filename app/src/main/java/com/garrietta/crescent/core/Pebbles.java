package com.garrietta.crescent.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Stones that have grown until they met.
 *
 * <p>(Garrett, Dec 25: "the key shape could be this erratic pattern but the keys would then expand to
 * fill space between them to give a look of cohesive design. Like one block of wood cut at many many
 * intricate angles without creating scrap", "not hard cuts, still have the pebble design maybe just
 * less symmetrical pebble shapes, doesn't have to stay 4 sided", and "the keys can disform even more
 * to sort of follow a consistent row".)
 *
 * <p>A fit gives every key a place and a size of its own. Drawn as so many equal pebbles that is a
 * handful of loose stones: gaps of every width, no two keys at one height. So each stone grows from
 * where its key is until it meets the ones round it, and is worn to the room there is:
 *
 * <ul>
 *   <li><b>One line between two rows.</b> It runs through the whole keyboard as a gentle curve, and all
 *       these curves are of one family. The fit says where a row lies, how high it is and how it
 *       bends; within it every stone ends at the same two lines. (Only where that would take one
 *       further than some 1.7 mm from where its thumb goes, the line gives way.)</li>
 *   <li><b>One border between two keys.</b> It lies half way between them, and leans the more the
 *       higher one of them would stand. That, and how wide a key is, is what is left to see of
 *       its own fit: no two stones are alike, and what one gives up the other has.</li>
 *   <li><b>They settle.</b> Under a gap a stone comes up a little, over a gap it goes down, as stones in
 *       a bed do. So one that meets two others has five sides, not four.</li>
 *   <li><b>One gap, one softness.</b> Every stone keeps the same small distance from its borders, and
 *       turns from one to the next as softly as all the others: never a cut corner.</li>
 * </ul>
 *
 * <p>Any unit of length, y down.
 */
public final class Pebbles {
    private Pebbles() {}

    /** How much the borders between two rows lie across the way from one key to the other: 1 is square on it, more is flatter... */
    private static final double FLAT = 2.6;
    /** ...and where both rows end, with nothing beyond to settle between. */
    private static final double FLAT_END = 7;
    /** The most a border between two keys of a row leans away from square on the row, radians: to be seen, and where every key has its own height. */
    private static final double LEAN = 0.26, LEAN_OWN = 0.42;
    /** The most a side of the outline leans, radians. */
    private static final double SIDE_LEAN = 0.2;
    /** Share of the way that an outer stone goes to be level with the rows over and under it, and the most it grows by, in half letters. */
    private static final double SIDE = 0.7, SIDE_MOST = 0.7;
    /** How quickly a stone turns from one side to the next: this over half its size. */
    private static final double SOFT = 3.2;
    /** How much of that is its own size, and how much that of the letters round it. */
    private static final double SOFT_OWN = 0.6;
    /** Where one side is made of two borders it turns this much quicker. */
    private static final double CREASE = 3;
    /** A key this much wider than a letter lies along the curve of its row; a letter is too short to show it. */
    private static final double WIDE = 1.3;
    /** A side that would be hollow by less than this, in half letters, is straight. */
    private static final double HOLLOW = 0.12;
    /** Keys of two rows that overlap by less than this, in half letters, have nothing to do with each other. */
    private static final double CORNER = 0.12;
    /** The most a key's own height gives way to its row's, as a share of half its height: beyond that the row bends to the key. */
    private static final double GIVE = 0.36;
    /** How firmly the rows keep to one family of curves: what they have in common counts as this many keys more, one at each end. */
    private static final double FAMILY = 0.6;
    /** Share of the narrower key that the busier of two neighbours in a row takes, unless both are letters: this for each time e that it is used more, and at most that. */
    private static final double BUSY = 0.06, BUSY_MOST = 0.11;
    /** The sides of a stone; and where one meets another corner to corner. */
    private static final int TOP = 0, RIGHT = 1, BOTTOM = 2, LEFT = 3, EDGE = 4, SIDES = 5;

    /** What a stone grows from: the middle of a key and half its size, up to half way to its neighbours. */
    public static final class Seed {
        public final String slot;
        /** Stones of one block grow together. Rows count down from the top. */
        public final int block, row;
        public final double x, y, hw, hh;
        /** How much it is used next to the others, 1 being as much as any. */
        public final double use;
        /** It types a letter: where a touch lies between two of these, the word tells which was meant. */
        public final boolean letter;

        public Seed(String slot, int block, int row, double x, double y, double hw, double hh, double use, boolean letter) {
            this.slot = slot;
            this.block = block;
            this.row = row;
            this.x = x;
            this.y = y;
            this.hw = hw;
            this.hh = hh;
            this.use = use;
            this.letter = letter;
        }
    }

    /** Something that depends on which way a side faces, such as how wide its lit rim is. */
    public interface Facing {
        double at(double nx, double ny);
    }

    /** A line through a row: y = a t² + b t + c, with t counted from x0. */
    public static final class Curve {
        final double x0, a, b, c;

        Curve(double x0, double a, double b, double c) {
            this.x0 = x0;
            this.a = a;
            this.b = b;
            this.c = c;
        }

        public double at(double x) {
            double t = x - x0;
            return (a * t + b) * t + c;
        }

        public double slope(double x) {
            return 2 * a * (x - x0) + b;
        }

        /** Half way from this one to another, both counted from the same x0. */
        Curve half(Curve o) { return new Curve(x0, (a + o.a) / 2, (b + o.b) / 2, (c + o.c) / 2); }

        Curve down(double y) { return new Curve(x0, a, b, c + y); }

        /**
         * The curves nearest to rows of points, {x, y, weight} each, that are still of one family: each
         * row has its own height, and bends and leans as all of them do unless its points insist.
         */
        public static Curve[] family(List<List<double[]>> rows) {
            double x0 = 0, n = 0, far = 1e-9;
            for (List<double[]> r : rows) for (double[] p : r) {
                x0 += p[0];
                n++;
            }
            x0 /= n;
            for (List<double[]> r : rows) for (double[] p : r) far = Math.max(far, Math.abs(p[0] - x0));
            // for each row how its points lie about their middle, t in half widths of the keyboard: {tt.tt, tt.t, t.t, tt.y, t.y} and the middle
            double[][] sum = new double[rows.size()][5], mid = new double[rows.size()][3];
            double[] all = new double[5];
            for (int i = 0; i < sum.length; i++) {
                double w = 0;
                for (double[] p : rows.get(i)) {
                    double t = (p[0] - x0) / far;
                    w += p[2];
                    mid[i][0] += p[2] * t * t;
                    mid[i][1] += p[2] * t;
                    mid[i][2] += p[2] * p[1];
                }
                for (int j = 0; j < 3; j++) mid[i][j] /= w;
                double usual = w / rows.get(i).size();
                for (double[] p : rows.get(i)) {
                    double t = (p[0] - x0) / far, u = t * t - mid[i][0], v = t - mid[i][1], y = p[1] - mid[i][2], g = p[2] / usual;
                    double[] d = {u * u, u * v, v * v, u * y, v * y};
                    for (int j = 0; j < 5; j++) {
                        sum[i][j] += g * d[j];
                        all[j] += g * d[j];
                    }
                }
            }
            // a keyboard of two or three keys has no bend to speak of
            double[] shared = bend(all, 0.02, 0, 0);
            Curve[] out = new Curve[sum.length];
            for (int i = 0; i < out.length; i++) {
                double[] p = bend(sum[i], FAMILY, shared[0], shared[1]);
                out[i] = new Curve(x0, p[0] / (far * far), p[1] / far, mid[i][2] - p[0] * mid[i][0] - p[1] * mid[i][1]);
            }
            return out;
        }

        /** Bend and lean for these sums, held to (a0, b0) as {@code firm} points would. */
        private static double[] bend(double[] s, double firm, double a0, double b0) {
            double aa = s[0] + firm, ab = s[1], bb = s[2] + firm, ya = s[3] + firm * a0, yb = s[4] + firm * b0, det = aa * bb - ab * ab;
            return new double[]{(ya * bb - yb * ab) / det, (yb * aa - ya * ab) / det};
        }
    }

    // ------------------------------------------------------------------ one stone

    /** One stone: the borders it lies between, and the shape they give it. */
    public static final class Pebble {
        public final String slot;
        /** Straight borders, {nx, ny, c} each: it lies where nx x + ny y < c. Those of a side stand together, {@link #from} which on. */
        private final double[] lines;
        private final int[] from;
        /** Bent ones, {side, x0, a, b, c} each: it lies over the curve (side 1) or under it (side -1). */
        private final double[] bends;
        private final double soft, inset, turn;
        /** Where its shape is measured from: its deepest point, and how far to both sides of it along the row the same depth goes on. */
        private double px, py, toLeft, toRight;
        /** Where what it says is written: in its middle, on the line of its row. And the room from there to its edge: half a width, half a height. */
        public double x, y, hw, hh;
        /** Its outermost points. */
        public double left, top, right, bottom;

        private Pebble(String slot, double[] lines, int[] from, double[] bends, double soft, double inset, double turn) {
            this.slot = slot;
            this.lines = lines;
            this.from = from;
            this.bends = bends;
            this.soft = soft;
            this.inset = inset;
            this.turn = turn;
        }

        /** The same stone somewhere else. */
        public Pebble moved(double dx, double dy) {
            double[] l = lines.clone(), b = bends.clone();
            for (int i = 0; i < l.length; i += 3) l[i + 2] += l[i] * dx + l[i + 1] * dy;
            for (int i = 0; i < b.length; i += 5) {
                b[i + 1] += dx;
                b[i + 4] += dy;
            }
            Pebble p = new Pebble(slot, l, from, b, soft, inset, turn);
            p.px = px + dx;
            p.py = py + dy;
            p.toLeft = toLeft;
            p.toRight = toRight;
            p.x = x + dx;
            p.y = y + dy;
            p.hw = hw;
            p.hh = hh;
            p.left = left + dx;
            p.right = right + dx;
            p.top = top + dy;
            p.bottom = bottom + dy;
            return p;
        }

        /** How far (x, y) is from the nearest border, on this stone's side of all of them; negative beyond one. */
        public double inside(double x, double y) {
            double d = Double.MAX_VALUE;
            for (int i = 0; i < lines.length; i += 3) d = Math.min(d, lines[i + 2] - lines[i] * x - lines[i + 1] * y);
            for (int i = 0; i < bends.length; i += 5) d = Math.min(d, bent(i, x, y));
            return d;
        }

        /** How far (x, y) is from the stone itself, straight out from its nearest side; negative inside. */
        public double outside(double x, double y) {
            return inset - inside(x, y);
        }

        private double bent(int i, double x, double y) {
            double t = x - bends[i + 1], s = 2 * bends[i + 2] * t + bends[i + 3];
            return bends[i] * ((bends[i + 2] * t + bends[i + 3]) * t + bends[i + 4] - y) / Math.sqrt(1 + s * s);
        }

        /** What the softened borders come to at one place: its value (0 on the edge), and which way out is. */
        private static final class Soft {
            double value, nx, ny;
            /** While they are added up: how near each side is, and which way it faces. */
            final double[] d = new double[SIDES + 2], fx = new double[SIDES + 2], fy = new double[SIDES + 2];
        }

        /**
         * All borders at (x, y) at once, each {@code in} further inside than it is, softened into one:
         * the logarithm of how much they press together, over {@link #soft}. The borders of one side
         * come to one first, or two that nearly agree would press twice as hard as one.
         */
        private void press(double x, double y, double in, Facing rim, Soft out) {
            int n = 0;
            for (int s = 0; s + 1 < from.length; s++) {
                if (from[s] == from[s + 1]) continue;
                double least = Double.MAX_VALUE;
                for (int i = from[s]; i < from[s + 1]; i += 3) least = Math.min(least, at(i, x, y, rim));
                double sum = 0, sx = 0, sy = 0;
                for (int i = from[s]; i < from[s + 1]; i += 3) {
                    double e = Math.exp(-CREASE * soft * (at(i, x, y, rim) - least));
                    sum += e;
                    sx += e * lines[i];
                    sy += e * lines[i + 1];
                }
                out.d[n] = least - Math.log(sum) / (CREASE * soft) - in;
                out.fx[n] = sx / sum;
                out.fy[n++] = sy / sum;
            }
            for (int i = 0; i < bends.length; i += 5) {
                double t = 2 * bends[i + 2] * (x - bends[i + 1]) + bends[i + 3], l = bends[i] / Math.sqrt(1 + t * t);
                out.fx[n] = -t * l;
                out.fy[n] = l;
                out.d[n] = bent(i, x, y) - in - (rim == null ? 0 : rim.at(out.fx[n], out.fy[n]));
                n++;
            }
            double least = Double.MAX_VALUE, sum = 0, sx = 0, sy = 0;
            for (int i = 0; i < n; i++) least = Math.min(least, out.d[i]);
            for (int i = 0; i < n; i++) {
                double e = Math.exp(-soft * (out.d[i] - least));
                sum += e;
                sx += e * out.fx[i];
                sy += e * out.fy[i];
            }
            out.value = Math.log(sum) / soft - least;
            out.nx = sx / sum;
            out.ny = sy / sum;
        }

        private double at(int i, double x, double y, Facing rim) {
            return lines[i + 2] - lines[i] * x - lines[i + 1] * y - (rim == null ? 0 : rim.at(lines[i], lines[i + 1]));
        }

        /** How far it is from (x, y) in the direction (ex, ey) to the edge, or to {@code in} inside it. 0 if (x, y) isn't inside itself. */
        private double cast(double x, double y, double ex, double ey, double in, Facing rim, Soft at) {
            press(x, y, inset + in, rim, at);
            if (at.value >= 0) return 0;
            double lo = 0, hi = Double.MAX_VALUE, r = -at.value;
            for (int i = 0; i < 40; i++) {
                press(x + r * ex, y + r * ey, inset + in, rim, at);
                if (at.value > 0) hi = r; else lo = r;
                double k = at.nx * ex + at.ny * ey;
                double next = k > 1e-3 ? r - at.value / k : 2 * r + 1 / soft;
                if (!(next > lo && next < hi)) next = hi == Double.MAX_VALUE ? 2 * r + 1 / soft : (lo + hi) / 2;
                boolean there = Math.abs(next - r) < 1e-4 / soft;
                r = next;
                if (there) break;
            }
            return r;
        }

        /** Finds where the stone is deepest, from (x, y) on, and what its shape comes to. Its name goes on {@code line}, or in its middle. */
        private void settle(double x, double y, double step, Curve line) {
            Soft at = new Soft(), to = new Soft();
            px = x;
            py = y;
            press(px, py, inset, null, at);
            for (int i = 0; i < 60 && step > 1e-3 / soft; i++) {
                double l = Math.hypot(at.nx, at.ny);
                if (l < 1e-3) break;
                double nx = px - step * Math.min(1, 3 * l) * at.nx / l, ny = py - step * Math.min(1, 3 * l) * at.ny / l;
                press(nx, ny, inset, null, to);
                if (to.value < at.value) {
                    px = nx;
                    py = ny;
                    Soft was = at;
                    at = to;
                    to = was;
                    step *= 1.2;
                } else step /= 2;
            }
            // a long stone is measured from a line along its middle, a short one from a point
            double c = Math.cos(turn), s = Math.sin(turn);
            double l = cast(px, py, -c, -s, 0, null, at), r = cast(px, py, c, s, 0, null, at);
            double v = Math.min(cast(px, py, s, -c, 0, null, at), cast(px, py, -s, c, 0, null, at));
            if (l + r > 2.4 * v) {
                toLeft = Math.max(0, l - 0.95 * v);
                toRight = Math.max(0, r - 0.95 * v);
            }
            float[] p = outline(0, 0, 0, null);
            double area = 0, mx = 0, my = 0;
            left = top = Double.MAX_VALUE;
            right = bottom = -Double.MAX_VALUE;
            for (int i = 0; i + 6 < p.length; i += 6) {
                double x0 = p[i] - px, y0 = p[i + 1] - py, x1 = p[i + 6] - px, y1 = p[i + 7] - py, k = x0 * y1 - x1 * y0;
                area += k;
                mx += (x0 + x1) * k;
                my += (y0 + y1) * k;
                left = Math.min(left, p[i]);
                right = Math.max(right, p[i]);
                top = Math.min(top, p[i + 1]);
                bottom = Math.max(bottom, p[i + 1]);
            }
            // squeezed to nothing it is a dot where it should be
            boolean dot = Math.abs(area) < 1e-9;
            this.x = dot ? px : px + mx / (3 * area);
            this.y = line != null ? line.at(this.x) : dot ? py : py + my / (3 * area);
            hw = Math.max(0, Math.min(this.x - left, right - this.x));
            hh = Math.max(0, Math.min(this.y - top, bottom - this.y));
        }

        /**
         * Its edge as one closed run of curves, clockwise on the screen from (ox, oy): a starting point,
         * then {two handles and a point} again and again. {@code in} further inside than the stone
         * itself, and by what {@code rim} says for the way each side faces.
         */
        public float[] outline(double ox, double oy, double in, Facing rim) {
            boolean wide = toLeft + toRight > 0;
            // where it is looked at from (along its middle), and in which direction
            List<double[]> look = new ArrayList<>();
            if (!wide) for (int i = 0; i < ROUND; i++) look.add(new double[]{0, 2 * Math.PI * (i + 0.5) / ROUND});
            else {
                int along = (int) Math.ceil((toLeft + toRight) * soft / 4);
                for (int i = 0; i < along; i++) look.add(new double[]{-toLeft + (toLeft + toRight) * (i + 0.5) / along, -Math.PI / 2});
                for (int i = 0; i <= END; i++) look.add(new double[]{toRight, -Math.PI / 2 + Math.PI * i / END});
                for (int i = 0; i < along; i++) look.add(new double[]{toRight - (toLeft + toRight) * (i + 0.5) / along, Math.PI / 2});
                for (int i = 0; i <= END; i++) look.add(new double[]{-toLeft, Math.PI / 2 + Math.PI * i / END});
            }
            int n = look.size();
            double c = Math.cos(turn), s = Math.sin(turn);
            double[][] p = new double[n][];
            Soft at = new Soft();
            for (int i = 0; i < n; i++) {
                double[] l = look.get(i);
                double fx = px + l[0] * c, fy = py + l[0] * s, a = l[1] + turn, ex = Math.cos(a), ey = Math.sin(a);
                double r = cast(fx, fy, ex, ey, in, rim, at), k = Math.max(1e-9, Math.hypot(at.nx, at.ny));
                // a point of the edge, and the way it goes on there
                p[i] = new double[]{fx + r * ex - ox, fy + r * ey - oy, -at.ny / k, at.nx / k};
            }
            return round(p, STRAIGHT / soft);
        }

        /**
         * Joins the points of an edge, {x, y, and which way it goes on} each. A stone without a hollow
         * side has to come out as a shape that never turns the other way, not by a rounding error
         * either: only such shapes does Android draw with its smoothest edges. So where it runs
         * straight on, to within {@code least}, it becomes a line, and everywhere else its handles
         * are turned inwards by a hair.
         */
        private static float[] round(double[][] p, double least) {
            int n = p.length;
            boolean hollow = false;
            for (int i = 0; i < n; i++) {
                double[] d = bow(p[i], p[(i + 1) % n]);
                hollow |= Math.min(d[0], d[1]) < -least;
            }
            List<double[]> on = new ArrayList<>(Arrays.asList(p));
            if (!hollow) {
                // begin where it turns most, and leave out what lies on a line between two others
                int first = 0;
                double most = -1;
                for (int i = 0; i < n; i++) {
                    double[] a = p[(i + n - 1) % n], b = p[(i + 1) % n];
                    double by = a[2] * b[3] - a[3] * b[2];
                    if (by > most) {
                        most = by;
                        first = i;
                    }
                }
                on.clear();
                on.add(p[first]);
                boolean line = false;
                for (int i = 1; i <= n; i++) {
                    double[] a = on.get(on.size() - 1), b = p[(first + i) % n], from = line ? on.get(on.size() - 2) : a;
                    if (flat(from, b, least)) {
                        // one line as far as it goes
                        if (line) on.remove(on.size() - 1);
                        line = true;
                    } else line = false;
                    if (i < n) on.add(b);
                }
            }
            int m = on.size();
            double[][] q = new double[m][];
            for (int i = 0; i < m; i++) q[i] = on.get(i).clone();
            boolean[] line = new boolean[m];
            if (!hollow) for (int i = 0; i < m; i++) {
                double[] a = q[i], b = q[(i + 1) % m];
                if (!(line[i] = flat(a, b, least))) continue;
                double x = b[0] - a[0], y = b[1] - a[1], l = Math.max(1e-9, Math.hypot(x, y));
                a[2] = b[2] = x / l;
                a[3] = b[3] = y / l;
            }
            float[] out = new float[2 + 6 * m];
            out[0] = (float) q[0][0];
            out[1] = (float) q[0][1];
            for (int i = 0; i < m; i++) {
                double[] a = q[i], b = q[(i + 1) % m], d = bow(a, b);
                double far = Math.hypot(b[0] - a[0], b[1] - a[1]), turn = d[0] + d[1], ha, hb, ta = 0, tb = 0;
                if (line[i]) ha = hb = 0;
                else if (d[0] * d[1] <= 0) ha = hb = far * 2 / 3 / (1 + Math.cos(turn / 2));
                else {
                    // towards where the two ways meet, as far as an arc of a circle would have them
                    double k = 4 / 3.0 * Math.tan(turn / 4) / Math.tan(turn / 2) * far / Math.sin(turn);
                    ha = k * Math.sin(d[1]);
                    hb = k * Math.sin(d[0]);
                    if (!hollow) {
                        ta = Math.min(HAIR, d[0] / 8);
                        tb = Math.min(HAIR, d[1] / 8);
                    }
                }
                out[2 + 6 * i] = (float) (a[0] + ha * (a[2] - ta * a[3]));
                out[3 + 6 * i] = (float) (a[1] + ha * (a[3] + ta * a[2]));
                out[4 + 6 * i] = (float) (b[0] - hb * (b[2] + tb * b[3]));
                out[5 + 6 * i] = (float) (b[1] - hb * (b[3] - tb * b[2]));
                out[6 + 6 * i] = (float) b[0];
                out[7 + 6 * i] = (float) b[1];
            }
            return out;
        }

        /** How far an edge turns between two of its points: first from the way it goes on at {@code a} to the straight way to {@code b}, then from that to the way it goes on there. */
        private static double[] bow(double[] a, double[] b) {
            double x = b[0] - a[0], y = b[1] - a[1];
            return new double[]{Math.atan2(a[2] * y - a[3] * x, a[2] * x + a[3] * y), Math.atan2(x * b[3] - y * b[2], x * b[2] + y * b[3])};
        }

        /** Whether an edge runs straight on from one point to another. */
        private static boolean flat(double[] a, double[] b, double least) {
            double[] d = bow(a, b);
            return Math.max(Math.abs(d[0]), Math.abs(d[1])) * Math.hypot(b[0] - a[0], b[1] - a[1]) < least;
        }

        /** How far one can go from its middle in this direction (radians, clockwise from the right) and still be {@code in} inside it. */
        public double reach(double angle, double in) {
            return cast(x, y, Math.cos(angle), Math.sin(angle), in, null, new Soft());
        }

        /** Points of a round stone's edge, and of half a turn round the end of a long one. */
        private static final int ROUND = 24, END = 12;
        /** What goes for straight: a bow of this over {@link #soft}, some hundredth of a pixel. */
        private static final double STRAIGHT = 1e-3;
        /** The hair by which handles are turned inwards, radians. */
        private static final double HAIR = 5e-4;
    }

    /** A stone by itself: nothing presses on it but its own size. */
    public static Pebble lone(String slot, double x, double y, double hw, double hh) {
        double[] e = {0, -1, hh - y, 1, 0, x + hw, 0, 1, y + hh, -1, 0, hw - x};
        Pebble p = new Pebble(slot, e, new int[]{0, 3, 6, 9, 12}, new double[0], SOFT / Math.min(hw, hh), 0, 0);
        p.settle(x, y, 0.2 * Math.min(hw, hh), null);
        return p;
    }

    // ------------------------------------------------------------------ all of them

    /** A stone while its borders are being found. */
    private static final class Growing {
        final Seed k;
        /** Its middle if it were as high as the rest of its row, and half its height then. What it has over that hangs down from the row. */
        double y, hh;
        double turn, soft;
        /** How much further up or down it stands than its row would have it. */
        double off;
        final List<List<double[]>> sides = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        /** Sides that lie along the line of the row, at the top and the bottom; null where there are borders instead. */
        double[] over, under;
        /** The line its name stands on. */
        Curve line;

        Growing(Seed k) {
            this.k = k;
            y = k.y;
            hh = k.hh;
        }

        /** A border on this side through (x, y), facing out along (nx, ny). */
        void border(int side, double nx, double ny, double x, double y) { sides.get(side).add(new double[]{nx, ny, nx * x + ny * y}); }

        Pebble grown(double gap) {
            int n = 0;
            int[] from = new int[SIDES + 1];
            for (int s = 0; s < SIDES; s++) from[s + 1] = n += 3 * sides.get(s).size();
            double[] l = new double[n], b = new double[(over == null ? 0 : 5) + (under == null ? 0 : 5)];
            for (int s = 0; s < SIDES; s++) for (int j = 0; j < sides.get(s).size(); j++) System.arraycopy(sides.get(s).get(j), 0, l, from[s] + 3 * j, 3);
            if (over != null) System.arraycopy(over, 0, b, 0, 5);
            if (under != null) System.arraycopy(under, 0, b, b.length - 5, 5);
            Pebble p = new Pebble(k.slot, l, from, b, soft, gap / 2, turn);
            p.settle(k.x, line.at(k.x), 0.2 * Math.min(k.hw, k.hh), line);
            return p;
        }
    }

    /** Where two stones of neighbouring rows meet: a point of their border, how much of them faces the other, and which way the border runs. */
    private static final class Meeting {
        Growing a, b, owner;
        double x, y, off, wide, nx, ny;

        void close() {
            if (owner != a) a.border(wide > 0 ? BOTTOM : EDGE, nx, ny, x, y);
            if (owner != b) b.border(wide > 0 ? TOP : EDGE, -nx, -ny, x, y);
        }
    }

    /**
     * Grows a stone from every seed, in the order given.
     *
     * @param gap   how far apart two stones are
     * @param left  the edges of the glass: no stone goes beyond
     * @param right see left
     * @param own   how much of its own height every key keeps: 0, and all of a row end at the same two
     *              lines; 1, and what is over and under it goes half way to each of its neighbours
     */
    public static Pebble[] grow(Seed[] seeds, double gap, double left, double right, double own) {
        Map<Integer, TreeMap<Integer, List<Growing>>> blocks = new HashMap<>();
        Map<Growing, Pebble> grown = new HashMap<>();
        Growing[] all = new Growing[seeds.length];
        for (int i = 0; i < seeds.length; i++) {
            all[i] = new Growing(seeds[i]);
            blocks.computeIfAbsent(seeds[i].block, x -> new TreeMap<>()).computeIfAbsent(seeds[i].row, x -> new ArrayList<>()).add(all[i]);
        }
        List<Meeting> corners = new ArrayList<>();
        for (TreeMap<Integer, List<Growing>> block : blocks.values()) {
            List<List<Growing>> rows = new ArrayList<>(block.values());
            for (List<Growing> r : rows) r.sort(Comparator.comparingDouble(g -> g.k.x));
            meet(rows, gap, left, right, own, corners);
        }
        for (Growing g : all) grown.put(g, g.grown(gap));
        // others lie between two stones that are corner to corner, unless one of them reaches past those
        for (Meeting m : corners) {
            if (!near(grown.get(m.a), grown.get(m.b), 0.95 * gap)) continue;
            m.close();
            grown.put(m.a, m.a.grown(gap));
            grown.put(m.b, m.b.grown(gap));
        }
        Pebble[] out = new Pebble[seeds.length];
        for (int i = 0; i < out.length; i++) out[i] = grown.get(all[i]);
        return out;
    }

    /** Whether two stones may be nearer to each other than this. */
    private static boolean near(Pebble a, Pebble b, double gap) {
        if (a.left > b.right + gap || b.left > a.right + gap || a.top > b.bottom + gap || b.top > a.bottom + gap) return false;
        return reaches(a, b, gap) || reaches(b, a, gap);
    }

    private static boolean reaches(Pebble a, Pebble b, double gap) {
        float[] p = a.outline(0, 0, 0, null);
        for (int i = 0; i < p.length; i += 6) if (b.outside(p[i], p[i + 1]) < gap) return true;
        return false;
    }

    private static double median(double[] v) {
        Arrays.sort(v);
        return v[v.length / 2];
    }

    /** Finds the borders of every stone of a block, whose rows are given from the top, each from the left; and in {@code corners} those that may need one more. */
    private static void meet(List<List<Growing>> rows, double gap, double left, double right, double own, List<Meeting> corners) {
        List<Growing> all = new ArrayList<>();
        for (List<Growing> r : rows) all.addAll(r);
        double letter = median(all.stream().mapToDouble(g -> g.k.hw).toArray());
        double small = median(all.stream().mapToDouble(g -> Math.min(g.k.hw, g.k.hh)).toArray()) - gap / 2;
        for (Growing g : all) {
            double mine = Math.min(1.25 * small, Math.min(g.k.hw, g.k.hh) - gap / 2);
            g.soft = SOFT / ((1 - SOFT_OWN) * small + SOFT_OWN * mine);
        }

        // where the rows lie: a curve through the keys of each, and how high it is
        int n = rows.size();
        double[] high = new double[n];
        List<List<double[]>> through = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            List<Growing> r = rows.get(i);
            double[] h = r.stream().mapToDouble(g -> g.k.hh).sorted().toArray();
            double usual = h[(h.length - 1) / 2], sum = 0;
            List<double[]> p = new ArrayList<>();
            for (Growing g : r) {
                // a tall space key is level with its row at the top, and stands out below
                if (g.k.hh > 1.15 * usual && g.k.hw > 1.5 * letter) {
                    g.y -= g.k.hh - usual;
                    g.hh = usual;
                }
                p.add(new double[]{g.k.x, g.y, 1});
                high[i] += g.k.hw * g.hh;
                sum += g.k.hw;
            }
            high[i] /= sum;
            through.add(p);
        }
        Curve[] middle = Curve.family(through), line = new Curve[n + 1];
        line[0] = middle[0].down(-high[0]);
        line[n] = middle[n - 1].down(high[n - 1]);
        for (int i = 1; i < n; i++) line[i] = middle[i - 1].down(high[i - 1]).half(middle[i].down(-high[i]));
        for (int i = 0; i < n; i++) for (Growing g : rows.get(i)) {
            g.off = g.y - line[i].half(line[i + 1]).at(g.k.x);
            g.line = line[i].half(line[i + 1]).down(g.k.hh - g.hh + pull(g.off, own, g.hh));
            g.turn = Geo.clamp(Math.atan((line[i].slope(g.k.x) + line[i + 1].slope(g.k.x)) / 2), -0.6, 0.6);
        }

        for (int i = 0; i < n; i++) beside(rows.get(i), line[i].half(line[i + 1]), letter, own);
        for (int i = 0; i + 1 < n; i++) under(rows.get(i), rows.get(i + 1), middle[i], middle[i + 1], line[i + 1], letter, own, corners);
        for (int i = 0; i < n; i++) for (Growing g : rows.get(i)) {
            alone(g, TOP, line[i], letter, own);
            alone(g, BOTTOM, line[i + 1], letter, own);
        }
        side(rows, line, false, letter, left - gap / 2);
        side(rows, line, true, letter, right + gap / 2);
    }

    /** How much of being {@code d} off its row's line a key keeps. */
    private static double pull(double d, double own, double hh) {
        return own * d + (1 - own) * Math.signum(d) * Math.max(0, Math.abs(d) - GIVE * hh);
    }

    /** How far in from its end a wide key is as good as a letter, and the middle of that letter: where its neighbour on that side finds it. */
    private static double end(Growing g, double letter) { return Math.max(0, g.k.hw - letter); }

    /** The borders between the keys of a row. */
    private static void beside(List<Growing> row, Curve line, double letter, double own) {
        for (int i = 0; i + 1 < row.size(); i++) {
            Growing a = row.get(i), b = row.get(i + 1);
            double ax = a.k.x + end(a, letter), bx = b.k.x - end(b, letter), dx = Math.max(1e-6, bx - ax);
            double ha = Math.min(a.k.hw, letter), hb = Math.min(b.k.hw, letter);
            double take = a.k.letter && b.k.letter ? 0 : Geo.clamp(BUSY * Math.log(Math.max(1e-3, a.k.use) / Math.max(1e-3, b.k.use)), -BUSY_MOST, BUSY_MOST) * 2 * Math.min(a.k.hw, b.k.hw);
            double x = ax + dx * Geo.clamp(0.5 + (ha - hb) / (2 * dx), 0.2, 0.8) + take, y = line.at(x) + (pull(a.off, own, a.hh) + pull(b.off, own, b.hh)) / 2;
            // it leans to the one that would stand higher, had the row not made them level
            double most = LEAN + own * (LEAN_OWN - LEAN);
            double lean = (a.turn + b.turn) / 2 + Geo.clamp(Math.atan2(b.off - a.off, dx), -most, most), nx = Math.cos(lean), ny = Math.sin(lean);
            a.border(RIGHT, nx, ny, x, y);
            b.border(LEFT, -nx, -ny, x, y);
        }
    }

    /** The borders between a row and the one under it: along the line between the two, those of letters each a little across it. */
    private static void under(List<Growing> up, List<Growing> low, Curve upMiddle, Curve lowMiddle, Curve line, double letter, double own, List<Meeting> corners) {
        List<Meeting> all = new ArrayList<>();
        for (Growing a : up) for (Growing b : low) {
            double l = Math.max(a.k.x - a.k.hw, b.k.x - b.k.hw), r = Math.min(a.k.x + a.k.hw, b.k.x + b.k.hw);
            if (r - l < -0.5 * letter) continue;
            Meeting m = new Meeting();
            m.a = a;
            m.b = b;
            m.x = (l + r) / 2;
            double level = (a.y + a.hh + upMiddle.at(m.x) - upMiddle.at(a.k.x) + b.y - b.hh + lowMiddle.at(m.x) - lowMiddle.at(b.k.x)) / 2;
            m.off = pull(level - line.at(m.x), own, (a.hh + b.hh) / 2);
            if (r - l < CORNER * letter) {
                // corner to corner
                double dx = (b.k.x - a.k.x) / (a.k.hw + b.k.hw), dy = Math.max(0.5, (b.y - a.y) / (a.hh + b.hh));
                m.y = line.at(m.x) + m.off;
                m.nx = dx / Math.hypot(dx, dy);
                m.ny = dy / Math.hypot(dx, dy);
                corners.add(m);
                continue;
            }
            m.wide = r - l;
            all.add(m);
        }
        // a wide stone lies along the whole line, as high as suits those it meets there; the widest first
        List<Growing> wide = new ArrayList<>();
        for (List<Growing> r : List.of(up, low)) for (Growing g : r) if (g.k.hw > WIDE * letter) wide.add(g);
        wide.sort(Comparator.comparingDouble(g -> -g.k.hw));
        for (Growing w : wide) {
            double off = 0, sum = 0;
            for (Meeting m : all) if (m.owner == null && (m.a == w || m.b == w)) {
                off += m.wide * m.off;
                sum += m.wide;
            }
            if (sum == 0) continue;
            for (Meeting m : all) if (m.owner == null && (m.a == w || m.b == w)) {
                m.owner = w;
                m.off = off / sum;
            }
            along(w, up.contains(w) ? BOTTOM : TOP, line, off / sum, letter);
        }
        for (Meeting m : all) {
            boolean ends = (m.a == up.get(0) && m.b == low.get(0)) || (m.a == up.get(up.size() - 1) && m.b == low.get(low.size() - 1));
            double across = m.owner != null ? 0 : Math.atan((m.b.k.x - m.a.k.x) / ((ends ? FLAT_END : FLAT) * (m.a.hh + m.b.hh)));
            double turn = Math.atan(line.slope(m.x)) - across;
            m.y = line.at(m.x) + m.off;
            m.nx = -Math.sin(turn);
            m.ny = Math.cos(turn);
            m.close();
        }
    }

    /**
     * Lays the top or the bottom of a stone along a line, {@code off} under it. A line that bends into
     * the stone would leave it a hollow side; where that is so shallow that nobody would see why, the
     * side goes straight on instead, half way between the ends of the bend and its middle.
     */
    private static void along(Growing g, int side, Curve line, double off, double letter) {
        int s = side == TOP ? -1 : 1;
        double x = g.k.x, in = s * line.a * g.k.hw * g.k.hw;
        if (in > 0 && in < HOLLOW * letter) straight(g, side, line, off + s * in / 3);
        else {
            double[] b = {s, x, line.a, line.slope(x), line.at(x) + off};
            if (side == TOP) g.over = b; else g.under = b;
        }
    }

    /** A straight top or bottom, as the line runs over or under the middle of the stone. */
    private static void straight(Growing g, int side, Curve line, double off) {
        int s = side == TOP ? -1 : 1;
        double x = g.k.x, turn = Math.atan(line.slope(x));
        g.border(side, -s * Math.sin(turn), s * Math.cos(turn), x, line.at(x) + off);
    }

    /** The top or the bottom of a stone that meets nobody there lies along the line of its row. */
    private static void alone(Growing g, int side, Curve line, double letter, double own) {
        if (!g.sides.get(side).isEmpty() || (side == TOP ? g.over : g.under) != null) return;
        int s = side == TOP ? -1 : 1;
        double x = g.k.x, off = pull(g.y + s * g.hh - line.at(x), own, g.hh) + (side == TOP ? 0 : 2 * (g.k.hh - g.hh));
        if (g.k.hw > WIDE * letter) along(g, side, line, off, letter); else straight(g, side, line, off);
    }

    /** The outline down one side: from each row's end toward the next one's, a corner between any two. No further than the glass. */
    private static void side(List<List<Growing>> rows, Curve[] line, boolean toRight, double letter, double glass) {
        int n = rows.size(), sgn = toRight ? 1 : -1;
        double[] end = new double[n];
        for (int i = 0; i < n; i++) {
            Growing g = last(rows.get(i), toRight);
            end[i] = g.k.x + sgn * g.k.hw;
        }
        for (int i = 0; i < n; i++) {
            Growing g = last(rows.get(i), toRight);
            double over = i > 0 ? (end[i - 1] + end[i]) / 2 : end[i], under = i + 1 < n ? (end[i + 1] + end[i]) / 2 : end[i];
            double out = Geo.clamp(SIDE * sgn * ((over + under) / 2 - end[i]), 0, SIDE_MOST * letter), x = end[i] + sgn * out;
            double lean = Geo.clamp(SIDE * Math.atan2(under - over, 2 * g.hh), -SIDE_LEAN, SIDE_LEAN);
            g.border(toRight ? RIGHT : LEFT, sgn * Math.cos(lean), -sgn * Math.sin(lean), x, line[i].half(line[i + 1]).at(x));
            g.border(toRight ? RIGHT : LEFT, sgn, 0, glass, 0);
        }
    }

    private static Growing last(List<Growing> row, boolean toRight) { return row.get(toRight ? row.size() - 1 : 0); }
}
