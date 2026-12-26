package com.garrietta.crescent.core;

/**
 * Whether Android takes a path for convex, and draws it with its smoothest edges: Skia's own test (SkPath's
 * Convexicator), in the same single precision. All points count, handles too, and one step the other
 * way is enough to fail, if only by a rounding error.
 */
public final class Convex {
    private Convex() {}

    /** @param v a point, then {two handles and a point} again and again, closed */
    public static boolean is(float[] v) { return first(v) < 0; }

    /** The place in {@code v} of the first point where it turns the other way; -1 if there is none. */
    public static int first(float[] v) {
        // no more than three changes between left and right, and between up and down
        int cx = 0, cy = 0, sx = 0, sy = 0;
        float lx = v[0], ly = v[1];
        for (int i = 2; i <= v.length; i += 2) {
            float x = v[i % v.length], y = v[i % v.length + 1], dx = x - lx, dy = y - ly;
            if (dx != 0 || dy != 0) {
                int nx = dx < 0 ? 1 : 2, ny = dy < 0 ? 1 : 2;
                if (nx != sx) cx++;
                if (ny != sy) cy++;
                if (cx > 3 || cy > 3) return i % v.length;
                sx = nx;
                sy = ny;
            }
            lx = x;
            ly = y;
        }
        float px = v[0], py = v[1], vx = 0, vy = 0, fx = 0, fy = 0;
        int way = 0;
        boolean any = false;
        // round once, then on along the first step again
        for (int i = 2; i <= v.length + 2; i += 2) {
            float dx, dy;
            if (i == v.length + 2) {
                dx = fx;
                dy = fy;
            } else {
                float x = v[i % v.length], y = v[i % v.length + 1];
                if (x == px && y == py) continue;
                dx = x - px;
                dy = y - py;
                px = x;
                py = y;
            }
            if (!any) {
                any = true;
                vx = fx = dx;
                vy = fy = dy;
                continue;
            }
            float cross = vx * dy - vy * dx;
            if (cross == 0) {
                if (vx * dx + vy * dy < 0) return i % v.length;
                continue;
            }
            int now = cross > 0 ? 1 : -1;
            if (way == 0) way = now;
            else if (now != way) return i % v.length;
            vx = dx;
            vy = dy;
        }
        return -1;
    }
}
