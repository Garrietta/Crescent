package com.garrietta.crescent

import android.graphics.Path
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The drawn shape of a key: its tile, pulled in by half the gap on every side,
 * with the same rounding on all four corners.
 *
 * Tiles carry extra points along their top and bottom edges (where the row line
 * bends). Points close to a corner, or on a nearly straight run, are dropped first,
 * so no corner ends up sharp just because a tiny edge sits next to it.
 */
object KeyShape {

    /**
     * @param tile    polygon in view px (x0, y0, x1, y1, ...)
     * @param corners TL, TR, BR, BL in view px
     * @return false if the tile could not be shaped (caller falls back to the raw polygon)
     */
    fun build(tile: FloatArray, corners: FloatArray, gap: Float, radius: Float, out: Path): Boolean {
        // 1. clean points
        val xs = ArrayList<Float>()
        val ys = ArrayList<Float>()
        for (i in 0 until tile.size / 2) {
            val x = tile[2 * i]
            val y = tile[2 * i + 1]
            if (xs.isEmpty() || hypot(x - xs.last(), y - ys.last()) > 0.5f) {
                xs.add(x)
                ys.add(y)
            }
        }
        while (xs.size > 1 && hypot(xs[0] - xs.last(), ys[0] - ys.last()) <= 0.5f) {
            xs.removeAt(xs.size - 1)
            ys.removeAt(ys.size - 1)
        }
        var n = xs.size
        // 2. where the four corners are in the polygon
        var idx = IntArray(4) { c ->
            var best = 0
            var bd = Float.MAX_VALUE
            for (i in 0 until n) {
                val d = hypot(xs[i] - corners[2 * c], ys[i] - corners[2 * c + 1])
                if (d < bd) { bd = d; best = i }
            }
            best
        }
        if (n < 4 || idx.distinct().size < 4) {
            xs.clear(); ys.clear()
            for (c in 0 until 4) { xs.add(corners[2 * c]); ys.add(corners[2 * c + 1]) }
            n = 4
            idx = intArrayOf(0, 1, 2, 3)
        }
        val first = idx[0]
        val order = idx.sortedBy { (it - first + n) % n }

        // 3. each side from corner to corner, simplified
        val px = ArrayList<Float>()
        val py = ArrayList<Float>()
        val isCorner = ArrayList<Boolean>()
        for (s in 0 until 4) {
            val a = order[s]
            val b = order[(s + 1) % 4]
            val len = (b - a + n) % n
            val sx = FloatArray(len + 1) { xs[(a + it) % n] }
            val sy = FloatArray(len + 1) { ys[(a + it) % n] }
            val along = FloatArray(len + 1)
            for (i in 1..len) along[i] = along[i - 1] + hypot(sx[i] - sx[i - 1], sy[i] - sy[i - 1])
            val keepX = ArrayList<Float>()
            val keepY = ArrayList<Float>()
            keepX.add(sx[0]); keepY.add(sy[0])
            for (i in 1 until len) {
                if (along[i] > 1.6f * radius && along[len] - along[i] > 1.6f * radius) {
                    keepX.add(sx[i]); keepY.add(sy[i])
                }
            }
            keepX.add(sx[len]); keepY.add(sy[len])
            val simple = simplify(keepX, keepY, 0.8f)
            for (i in 0 until simple.size - 1) {
                px.add(keepX[simple[i]])
                py.add(keepY[simple[i]])
                isCorner.add(i == 0)
            }
        }
        val m = px.size
        if (m < 3) return false

        // 4. pull every edge in by the gap
        var area = 0f
        for (i in 0 until m) {
            val j = (i + 1) % m
            area += px[i] * py[j] - px[j] * py[i]
        }
        val sgn = if (area > 0) 1f else -1f
        val ix = FloatArray(m)
        val iy = FloatArray(m)
        for (i in 0 until m) {
            val p0 = (i - 1 + m) % m
            val p2 = (i + 1) % m
            val d1x = px[i] - px[p0]; val d1y = py[i] - py[p0]
            val l1 = max(1e-6f, hypot(d1x, d1y))
            val n1x = -d1y / l1 * sgn; val n1y = d1x / l1 * sgn
            val d2x = px[p2] - px[i]; val d2y = py[p2] - py[i]
            val l2 = max(1e-6f, hypot(d2x, d2y))
            val n2x = -d2y / l2 * sgn; val n2y = d2x / l2 * sgn
            val den = max(0.25f, 1f + n1x * n2x + n1y * n2y)
            ix[i] = px[i] + gap * (n1x + n2x) / den
            iy[i] = py[i] + gap * (n1y + n2y) / den
        }

        // 5. path with rounded corners
        out.reset()
        out.moveTo((ix[m - 1] + ix[0]) / 2, (iy[m - 1] + iy[0]) / 2)
        val k = 0.552f
        for (i in 0 until m) {
            val vx = ix[i]
            val vy = iy[i]
            if (!isCorner[i]) {
                out.lineTo(vx, vy)
                continue
            }
            val ax = ix[(i - 1 + m) % m]; val ay = iy[(i - 1 + m) % m]
            val bx = ix[(i + 1) % m]; val by = iy[(i + 1) % m]
            val la = max(1e-6f, hypot(ax - vx, ay - vy))
            val lb = max(1e-6f, hypot(bx - vx, by - vy))
            val r = min(radius, 0.4f * min(la, lb))
            val inX = vx + (ax - vx) * r / la; val inY = vy + (ay - vy) * r / la
            val outX = vx + (bx - vx) * r / lb; val outY = vy + (by - vy) * r / lb
            out.lineTo(inX, inY)
            out.cubicTo(inX + (vx - inX) * k, inY + (vy - inY) * k, outX + (vx - outX) * k, outY + (vy - outY) * k, outX, outY)
        }
        out.close()
        return true
    }

    /** Douglas-Peucker: indices of the points to keep (always the first and the last). */
    private fun simplify(xs: List<Float>, ys: List<Float>, tol: Float): List<Int> {
        val keep = BooleanArray(xs.size)
        keep[0] = true
        keep[xs.size - 1] = true
        fun rec(a: Int, b: Int) {
            if (b - a < 2) return
            val l = max(1e-6f, hypot(xs[b] - xs[a], ys[b] - ys[a]))
            var best = -1f
            var bi = -1
            for (i in a + 1 until b) {
                val d = abs((xs[b] - xs[a]) * (ys[a] - ys[i]) - (xs[a] - xs[i]) * (ys[b] - ys[a])) / l
                if (d > best) { best = d; bi = i }
            }
            if (best > tol) {
                keep[bi] = true
                rec(a, bi)
                rec(bi, b)
            }
        }
        rec(0, xs.size - 1)
        return keep.indices.filter { keep[it] }
    }
}
