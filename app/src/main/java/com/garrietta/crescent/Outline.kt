package com.garrietta.crescent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Turns a rough union of polygons into one smooth, organic outline.
 *
 * The shapes are rasterised onto a coarse grid, converted to a signed distance
 * field, blurred (which rounds corners and fills notches with soft fillets), and
 * blended with the unblurred field so nothing that was drawn ever ends up closer
 * than [minGap] to the edge. The zero line is traced and returned as a path of
 * quadratic curves.
 */
object Outline {

    class Params(
        val cell: Float,     // grid size, px
        val sigma: Float,    // blur, px
        val level: Float,    // how far the outline sits from straight edges, px
        val minGap: Float,   // least room kept around any corner, px
        val blend: Float,    // softness of the blend between the two, px
    )

    /**
     * @param pad how far the drawing extends past the left, right and bottom edges of the view
     *            (shapes that should run off-screen must be drawn out to there)
     */
    fun build(w: Int, h: Int, pad: Float, p: Params, draw: (Canvas, Paint) -> Unit): Path {
        val cell = p.cell
        val gw = ceil((w + 2 * pad) / cell).toInt() + 1
        val gh = ceil((h + pad) / cell).toInt() + 1
        val n = gw * gh

        // 1. rasterise
        val bmp = Bitmap.createBitmap(gw, gh, Bitmap.Config.ALPHA_8)
        val canvas = Canvas(bmp)
        canvas.scale(1f / cell, 1f / cell)
        canvas.translate(pad, 0f)
        val paint = Paint().apply {
            isAntiAlias = false
            style = Paint.Style.FILL
            color = 0xff000000.toInt()
        }
        draw(canvas, paint)
        val rb = bmp.rowBytes
        val bytes = ByteArray(rb * gh)
        bmp.copyPixelsToBuffer(ByteBuffer.wrap(bytes))
        bmp.recycle()
        val inside = BooleanArray(n)
        for (j in 0 until gh) for (i in 0 until gw) {
            inside[j * gw + i] = (bytes[j * rb + i].toInt() and 0xff) >= 128
        }

        // 2. signed distance (in cells)
        val toIn = edt(inside, gw, gh, true)
        val toOut = edt(inside, gw, gh, false)
        val sdf = FloatArray(n)
        for (k in 0 until n) {
            sdf[k] = if (inside[k]) -(sqrt(toOut[k]) - 0.5f) else sqrt(toIn[k]) - 0.5f
        }

        // 3. blur, then blend with the sharp field
        val blurred = gaussian(sdf, gw, gh, p.sigma / cell)
        val level = p.level / cell
        val minGap = p.minGap / cell
        val k = max(1e-3f, p.blend / cell)
        val f = FloatArray(n)
        for (q in 0 until n) {
            val a = blurred[q] - level
            val b = sdf[q] - minGap
            val hh = (0.5f + 0.5f * (b - a) / k).coerceIn(0f, 1f)
            f[q] = b * (1 - hh) + a * hh - k * hh * (1 - hh)
        }

        // 4. trace the zero line
        return trace(f, gw, gh) { i, j, out ->
            out[0] = (i + 0.5f) * cell - pad
            out[1] = (j + 0.5f) * cell
        }
    }

    // ------------------------------------------------------------------ distance transform

    private const val INF = 1e20

    /** Squared distance (cells) from every node to the nearest node whose inside == [target]. */
    private fun edt(inside: BooleanArray, gw: Int, gh: Int, target: Boolean): FloatArray {
        val g = DoubleArray(gw * gh) { if (inside[it] == target) 0.0 else INF }
        val m = max(gw, gh)
        val f = DoubleArray(m)
        val d = DoubleArray(m)
        val v = IntArray(m)
        val z = DoubleArray(m + 1)
        // columns
        for (i in 0 until gw) {
            for (j in 0 until gh) f[j] = g[j * gw + i]
            edt1(f, gh, d, v, z)
            for (j in 0 until gh) g[j * gw + i] = d[j]
        }
        // rows
        val out = FloatArray(gw * gh)
        for (j in 0 until gh) {
            for (i in 0 until gw) f[i] = g[j * gw + i]
            edt1(f, gw, d, v, z)
            for (i in 0 until gw) out[j * gw + i] = min(d[i], 1e9).toFloat()
        }
        return out
    }

    /** Felzenszwalb & Huttenlocher's 1-D squared distance transform. */
    private fun edt1(f: DoubleArray, n: Int, d: DoubleArray, v: IntArray, z: DoubleArray) {
        var k = 0
        v[0] = 0
        z[0] = -INF
        z[1] = INF
        for (q in 1 until n) {
            var s = 0.0
            while (true) {
                val r = v[k]
                s = ((f[q] + q.toDouble() * q) - (f[r] + r.toDouble() * r)) / (2.0 * q - 2.0 * r)
                if (s <= z[k] && k > 0) k-- else break
            }
            if (s <= z[k]) {
                // k == 0 and the new parabola wins everywhere
                v[0] = q
                z[0] = -INF
                z[1] = INF
                k = 0
                continue
            }
            k++
            v[k] = q
            z[k] = s
            z[k + 1] = INF
        }
        k = 0
        for (q in 0 until n) {
            while (z[k + 1] < q) k++
            val r = v[k]
            d[q] = (q - r).toDouble() * (q - r) + f[r]
        }
    }

    // ------------------------------------------------------------------ blur

    private fun gaussian(src: FloatArray, gw: Int, gh: Int, sigma: Float): FloatArray {
        if (sigma < 0.3f) return src.copyOf()
        val r = ceil(sigma * 3).toInt()
        val ker = FloatArray(2 * r + 1)
        var sum = 0f
        for (i in -r..r) {
            ker[i + r] = exp(-(i * i) / (2f * sigma * sigma))
            sum += ker[i + r]
        }
        for (i in ker.indices) ker[i] /= sum
        val tmp = FloatArray(src.size)
        for (j in 0 until gh) {
            val row = j * gw
            for (i in 0 until gw) {
                var acc = 0f
                for (t in -r..r) {
                    val x = (i + t).coerceIn(0, gw - 1)
                    acc += ker[t + r] * src[row + x]
                }
                tmp[row + i] = acc
            }
        }
        val out = FloatArray(src.size)
        for (j in 0 until gh) for (i in 0 until gw) {
            var acc = 0f
            for (t in -r..r) {
                val y = (j + t).coerceIn(0, gh - 1)
                acc += ker[t + r] * tmp[y * gw + i]
            }
            out[j * gw + i] = acc
        }
        return out
    }

    // ------------------------------------------------------------------ marching squares

    /**
     * Traces f < 0. Nodes outside the grid count as outside, so every line closes.
     * Edges are numbered on an extended (gw + 2) x (gh + 2) lattice: horizontal edge
     * from node (i, j) to (i + 1, j) is 2 * id, vertical edge (i, j) to (i, j + 1) is 2 * id + 1.
     */
    private fun trace(f: FloatArray, gw: Int, gh: Int, toView: (Float, Float, FloatArray) -> Unit): Path {
        val ew = gw + 2
        val eh = gh + 2
        fun value(i: Int, j: Int): Float =
            if (i < 0 || j < 0 || i >= gw || j >= gh) 1f else f[j * gw + i]
        fun nodeId(i: Int, j: Int) = (j + 1) * ew + (i + 1)
        val edges = ew * eh * 2
        val link = IntArray(edges * 2) { -1 }
        val px = FloatArray(edges)
        val py = FloatArray(edges)
        val tmp = FloatArray(2)

        fun point(e: Int, i0: Int, j0: Int, i1: Int, j1: Int) {
            val a = value(i0, j0)
            val b = value(i1, j1)
            val t = if (a == b) 0.5f else (a / (a - b)).coerceIn(0f, 1f)
            toView(i0 + (i1 - i0) * t, j0 + (j1 - j0) * t, tmp)
            px[e] = tmp[0]
            py[e] = tmp[1]
        }
        fun connect(a: Int, b: Int) {
            if (link[2 * a] < 0) link[2 * a] = b else link[2 * a + 1] = b
            if (link[2 * b] < 0) link[2 * b] = a else link[2 * b + 1] = a
        }

        for (j in -1 until gh) for (i in -1 until gw) {
            val a = value(i, j) < 0          // top-left
            val b = value(i + 1, j) < 0      // top-right
            val c = value(i + 1, j + 1) < 0  // bottom-right
            val d = value(i, j + 1) < 0      // bottom-left
            val idx = (if (a) 8 else 0) or (if (b) 4 else 0) or (if (c) 2 else 0) or (if (d) 1 else 0)
            if (idx == 0 || idx == 15) continue
            val top = 2 * nodeId(i, j)
            val left = 2 * nodeId(i, j) + 1
            val right = 2 * nodeId(i + 1, j) + 1
            val bottom = 2 * nodeId(i, j + 1)
            fun t() = point(top, i, j, i + 1, j)
            fun l() = point(left, i, j, i, j + 1)
            fun r() = point(right, i + 1, j, i + 1, j + 1)
            fun bo() = point(bottom, i, j + 1, i + 1, j + 1)
            when (idx) {
                8, 7 -> { t(); l(); connect(top, left) }
                4, 11 -> { t(); r(); connect(top, right) }
                2, 13 -> { r(); bo(); connect(right, bottom) }
                1, 14 -> { l(); bo(); connect(left, bottom) }
                12, 3 -> { l(); r(); connect(left, right) }
                6, 9 -> { t(); bo(); connect(top, bottom) }
                10 -> { // a and c inside
                    t(); l(); r(); bo()
                    val center = (value(i, j) + value(i + 1, j) + value(i + 1, j + 1) + value(i, j + 1)) / 4
                    if (center < 0) { connect(top, right); connect(left, bottom) }
                    else { connect(top, left); connect(right, bottom) }
                }
                5 -> { // b and d inside
                    t(); l(); r(); bo()
                    val center = (value(i, j) + value(i + 1, j) + value(i + 1, j + 1) + value(i, j + 1)) / 4
                    if (center < 0) { connect(top, left); connect(right, bottom) }
                    else { connect(top, right); connect(left, bottom) }
                }
            }
        }

        val path = Path()
        path.fillType = Path.FillType.EVEN_ODD
        val seen = BooleanArray(edges)
        val xs = ArrayList<Float>()
        val ys = ArrayList<Float>()
        for (start in 0 until edges) {
            if (seen[start] || link[2 * start] < 0) continue
            xs.clear()
            ys.clear()
            var prev = -1
            var cur = start
            while (cur >= 0 && !seen[cur]) {
                seen[cur] = true
                xs.add(px[cur])
                ys.add(py[cur])
                val n0 = link[2 * cur]
                val n1 = link[2 * cur + 1]
                val next = if (n0 != prev) n0 else n1
                prev = cur
                cur = next
            }
            val m = xs.size
            if (m < 3) continue
            // smooth: quadratic curves through the midpoints
            path.moveTo((xs[m - 1] + xs[0]) / 2, (ys[m - 1] + ys[0]) / 2)
            for (q in 0 until m) {
                val nx = xs[(q + 1) % m]
                val ny = ys[(q + 1) % m]
                path.quadTo(xs[q], ys[q], (xs[q] + nx) / 2, (ys[q] + ny) / 2)
            }
            path.close()
        }
        return path
    }
}
