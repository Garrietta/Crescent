package com.garrietta.crescent

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Gap guard for Pebble keycaps drawn as rotated rounded rectangles (pure geometry, no Android types).
 *
 * Keys fanned along an arc lean toward each other: two caps inset by the same amount from their
 * slots can still pinch together at their inner corners. [enforce] measures every nearby pair
 * edge to edge and, where two caps are closer than the minimum gap, shrinks the drawn caps around
 * their own centres (never moving them) until the gap holds. Hit-testing is not involved: this only
 * changes what is drawn.
 *
 * Coordinates are view px, y down; a cap's along-row axis is (cos rot, sin rot) like
 * KeyboardView.RKey.viewPoint.
 */
object PebbleGap {

    class Cap(
        val cx: Float,
        val cy: Float,
        rotDeg: Float,
        /** Drawn half width / half height. */
        var hw: Float,
        var hh: Float,
        /** Target corner radius, and the fraction of the smaller half-size it may take at most. */
        val rMax: Float,
        val rFrac: Float,
        /** The caps never shrink below these half sizes. */
        val minHw: Float,
        val minHh: Float,
    ) {
        val ux = cos(Math.toRadians(rotDeg.toDouble())).toFloat()
        val uy = sin(Math.toRadians(rotDeg.toDouble())).toFloat()
        var r = 0f
            private set

        init {
            fitRadius()
        }

        fun fitRadius() {
            r = min(rMax, rFrac * min(hw, hh)).coerceAtLeast(0f)
        }

        /** Corners of the straight-edged core (the cap minus its corner rounding), x0, y0 .. x3, y3. */
        fun core(out: FloatArray) {
            val a = max(0f, hw - r)
            val b = max(0f, hh - r)
            val vx = -uy
            val vy = ux
            val sx = floatArrayOf(-1f, 1f, 1f, -1f)
            val sy = floatArrayOf(-1f, -1f, 1f, 1f)
            for (i in 0 until 4) {
                out[2 * i] = cx + sx[i] * a * ux + sy[i] * b * vx
                out[2 * i + 1] = cy + sx[i] * a * uy + sy[i] * b * vy
            }
        }
    }

    /** Edge-to-edge distance between two caps, px; negative (minus both radii) when their cores overlap. */
    fun distance(a: Cap, b: Cap): Float {
        if (coresOverlap(a, b)) return -(a.r + b.r)
        val pa = FloatArray(8)
        val pb = FloatArray(8)
        a.core(pa)
        b.core(pb)
        var best = Float.MAX_VALUE
        for (i in 0 until 4) {
            val i2 = (i + 1) % 4
            for (j in 0 until 4) {
                val j2 = (j + 1) % 4
                best = min(best, segSeg(pa[2 * i], pa[2 * i + 1], pa[2 * i2], pa[2 * i2 + 1],
                    pb[2 * j], pb[2 * j + 1], pb[2 * j2], pb[2 * j2 + 1]))
            }
        }
        return best - a.r - b.r
    }

    /**
     * Shrinks caps until every pair is at least [minGap] apart edge to edge, or the caps reach their
     * minimum sizes. Returns the smallest gap left between any two caps (Float.MAX_VALUE for < 2 caps).
     */
    fun enforce(caps: List<Cap>, minGap: Float, passes: Int = 8): Float {
        for (pass in 0 until passes) {
            var changed = false
            for (i in caps.indices) for (j in i + 1 until caps.size) {
                val a = caps[i]
                val b = caps[j]
                if (!near(a, b, minGap)) continue
                val d = distance(a, b)
                if (d >= minGap - 1e-3f) continue
                val need = (minGap - d) / 2f + 0.05f
                changed = shrinkToward(a, b, need) or changed
                changed = shrinkToward(b, a, need) or changed
            }
            if (!changed) break
        }
        return smallestGap(caps, minGap)
    }

    /** The smallest edge-to-edge gap among caps that are anywhere near each other. */
    fun smallestGap(caps: List<Cap>, minGap: Float): Float {
        var least = Float.MAX_VALUE
        for (i in caps.indices) for (j in i + 1 until caps.size) {
            if (near(caps[i], caps[j], minGap)) least = min(least, distance(caps[i], caps[j]))
        }
        return least
    }

    private fun near(a: Cap, b: Cap, minGap: Float): Boolean =
        hypot(b.cx - a.cx, b.cy - a.cy) <= hypot(a.hw, a.hh) + hypot(b.hw, b.hh) + minGap

    /** Pulls in the side of [a] that faces [b] by [amount] (both sides: the cap stays centred). */
    private fun shrinkToward(a: Cap, b: Cap, amount: Float): Boolean {
        val dx = b.cx - a.cx
        val dy = b.cy - a.cy
        val along = abs(dx * a.ux + dy * a.uy)
        val across = abs(-dx * a.uy + dy * a.ux)
        val alongSide = along / max(a.hw, 1e-3f) >= across / max(a.hh, 1e-3f)
        val before = if (alongSide) a.hw else a.hh
        if (alongSide) a.hw = max(a.minHw, a.hw - amount) else a.hh = max(a.minHh, a.hh - amount)
        a.fitRadius()
        return (if (alongSide) a.hw else a.hh) < before
    }

    /** Separating-axis test on the two cores. */
    private fun coresOverlap(a: Cap, b: Cap): Boolean {
        val ah = max(0f, a.hw - a.r)
        val av = max(0f, a.hh - a.r)
        val bh = max(0f, b.hw - b.r)
        val bv = max(0f, b.hh - b.r)
        val dx = b.cx - a.cx
        val dy = b.cy - a.cy
        val axes = floatArrayOf(a.ux, a.uy, -a.uy, a.ux, b.ux, b.uy, -b.uy, b.ux)
        for (k in 0 until 4) {
            val lx = axes[2 * k]
            val ly = axes[2 * k + 1]
            val dist = abs(dx * lx + dy * ly)
            val ra = ah * abs(a.ux * lx + a.uy * ly) + av * abs(-a.uy * lx + a.ux * ly)
            val rb = bh * abs(b.ux * lx + b.uy * ly) + bv * abs(-b.uy * lx + b.ux * ly)
            if (dist > ra + rb) return false
        }
        return true
    }

    /** Distance between two segments that do not cross. */
    private fun segSeg(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, dx: Float, dy: Float): Float =
        min(min(pointSeg(ax, ay, cx, cy, dx, dy), pointSeg(bx, by, cx, cy, dx, dy)),
            min(pointSeg(cx, cy, ax, ay, bx, by), pointSeg(dx, dy, ax, ay, bx, by)))

    private fun pointSeg(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val vx = bx - ax
        val vy = by - ay
        val l2 = vx * vx + vy * vy
        val t = if (l2 < 1e-9f) 0f else (((px - ax) * vx + (py - ay) * vy) / l2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * vx), py - (ay + t * vy))
    }
}
