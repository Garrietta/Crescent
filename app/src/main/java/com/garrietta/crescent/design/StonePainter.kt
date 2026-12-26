package com.garrietta.crescent.design

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.min

/**
 * Draws a key as a stone lit from one side: a contact shadow, a rim that brightens into a crescent
 * where the light comes from, the body, and the light that has entered it. Pressed, the body sinks
 * to the middle and the crescent closes into a ring. What shape a stone has is not its business.
 *
 * Paths and shaders are made once per stone and kept, so drawing a frame allocates nothing.
 */
class StonePainter(private val theme: Theme, private val density: Float) {

    enum class Tone { LETTER, QUIET, GO }

    /** One stone's shape, as curves round its middle, and its light. */
    interface Stone {
        val edge: FloatArray
        val body: FloatArray
        val lightX: Float
        val lightY: Float
        val lit: Float
    }

    private class Art(
        val outer: Path, val inner: Path, val rim: Shader, val body: Shader, val down: Shader, val glow: Shader?,
        val dx: Float, val dy: Float, val sx: Float, val sy: Float,
    )

    private val p = theme.palette
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val letters = IdentityHashMap<Stone, Art>()
    private val quiets = IdentityHashMap<Stone, Art>()
    private val goes = IdentityHashMap<Stone, Art>()

    fun forget() {
        letters.clear()
        quiets.clear()
        goes.clear()
    }

    /** Draws at the canvas origin: the caller has moved the canvas to the key. [press] is 0..1. */
    fun draw(c: Canvas, stone: Stone, tone: Tone, press: Float, ring: Int = 0) {
        val map = when (tone) {
            Tone.LETTER -> letters
            Tone.QUIET -> quiets
            Tone.GO -> goes
        }
        val a = map[stone] ?: make(stone, tone).also { map[stone] = it }
        paint.alpha = 255
        if (p.shade ushr 24 != 0 && press < 1f) {
            paint.shader = null
            paint.color = Hue.fade(p.shade, 1f - press)
            val ox = -stone.lightX * 1.6f * density
            val oy = (-stone.lightY * 1.2f + 1.8f) * density
            c.translate(ox, oy)
            c.drawPath(a.outer, paint)
            c.translate(-ox, -oy)
        }
        paint.color = -0x1000000
        paint.shader = a.rim
        c.drawPath(a.outer, paint)
        if (press > 0f || ring != 0) {
            paint.shader = null
            paint.color = if (ring != 0) ring else Hue.fade(if (tone == Tone.GO) p.goLit else p.sheen, press)
            c.drawPath(a.outer, paint)
            paint.color = -0x1000000
        }
        c.save()
        c.translate(a.dx * (1f - press), a.dy * (1f - press))
        if (press > 0f) c.scale(1f + (a.sx - 1f) * press, 1f + (a.sy - 1f) * press)
        paint.shader = a.body
        c.drawPath(a.inner, paint)
        if (a.glow != null) {
            paint.shader = a.glow
            c.drawPath(a.inner, paint)
        }
        if (press > 0f) {
            paint.shader = a.down
            paint.alpha = (255 * press).toInt()
            c.drawPath(a.inner, paint)
            paint.alpha = 255
        }
        c.restore()
        paint.shader = null
    }

    private fun make(s: Stone, tone: Tone): Art {
        val far = RIM * density
        val lx = s.lightX
        val ly = s.lightY
        // how far the stone goes from its middle, to the left, up, right and down
        val l = s.edge.indices.step(2).minOf { s.edge[it] }
        val r = s.edge.indices.step(2).maxOf { s.edge[it] }
        val t = (1 until s.edge.size step 2).minOf { s.edge[it] }
        val b = (1 until s.edge.size step 2).maxOf { s.edge[it] }
        val hw = (r - l) / 2
        val hh = (b - t) / 2
        val ihw = hw - (abs(lx) * s.lit + (2 - abs(lx)) * far) / 2
        val ihh = hh - (abs(ly) * s.lit + (2 - abs(ly)) * far) / 2
        val mx = (l + r) / 2
        val my = (t + b) / 2
        val go = tone == Tone.GO
        val edge = if (go) p.goEdge else p.edge
        // twice as long as the stone, so that it ends well outside: right where a gradient ends some graphics chips leave specks
        val rim = LinearGradient(
            mx - 2 * lx * hw, my - 2 * ly * hh, mx + 2 * lx * hw, my + 2 * ly * hh,
            if (go) intArrayOf(edge, edge, p.goLit, p.goLit) else intArrayOf(edge, edge, p.sheen, p.sheenBright, p.sheenBright),
            if (go) floatArrayOf(0f, 0.425f, 0.64f, 1f) else floatArrayOf(0f, 0.425f, 0.56f, 0.75f, 1f), Shader.TileMode.CLAMP,
        )
        val top = when (tone) { Tone.LETTER -> p.stoneTop; Tone.QUIET -> p.fnTop; Tone.GO -> p.goTop }
        val bottom = when (tone) { Tone.LETTER -> p.stoneBottom; Tone.QUIET -> p.fnBottom; Tone.GO -> p.goBottom }
        val body = LinearGradient(0f, my - ihh, 0f, my + ihh, top, bottom, Shader.TileMode.CLAMP)
        val down = LinearGradient(0f, my - ihh, 0f, my + ihh, if (go) p.goBottom else p.downTop, if (go) p.goBottom else p.downBottom, Shader.TileMode.CLAMP)
        val glow = if (p.glow ushr 24 == 0 || go) null else RadialGradient(
            0f, 0f, 1f, p.glow, p.glow and 0xFFFFFF, Shader.TileMode.CLAMP,
        ).apply {
            setLocalMatrix(Matrix().apply {
                setScale(1.44f * ihw, 1.44f * ihh)
                postTranslate(mx + 1.12f * ihw * lx, my + 1.12f * ihh * ly)
            })
        }
        val inset = 2.6f * density
        return Art(
            Path().also { trace(it, s.edge) }, Path().also { trace(it, s.body) }, rim, body, down, glow,
            -lx * (s.lit - far) / 2, -ly * (s.lit - far) / 2, 1f - inset / ihw, 1f - inset / ihh,
        )
    }

    companion object {
        const val ROUND = 0.86f
        /** How wide the rim is on the side away from the light, dp. */
        private const val RIM = 0.8f

        /**
         * How far the body of a stone lies inside its edge, on a side that faces the light by [facing]
         * (1: straight at it, 0: past it, -1: away), before it moves away from the light by half of what the
         * lit side has over the dark one. [lit] px is the rim's width at its widest, [density] px a dp.
         */
        fun rim(facing: Double, lit: Double, density: Double): Double {
            val far = RIM * density
            return abs(facing) * (lit + far) / 2 + (1 - abs(facing)) * far
        }

        /** Makes a path of a run of curves: a point, then {two handles and a point} again and again. */
        fun trace(out: Path, v: FloatArray) {
            out.rewind()
            out.moveTo(v[0], v[1])
            for (i in 2 until v.size step 6) out.cubicTo(v[i], v[i + 1], v[i + 2], v[i + 3], v[i + 4], v[i + 5])
            out.close()
        }

        /** A pebble that nothing has shaped yet, centred on the origin: straight sides running into soft, continuous corners. */
        fun pebble(out: Path, hw: Float, hh: Float, round: Float) {
            val r = min(hw, hh) * round
            val k = r * 0.34f
            out.rewind()
            out.moveTo(-hw + r, -hh)
            out.lineTo(hw - r, -hh)
            out.cubicTo(hw - k, -hh, hw, -hh + k, hw, -hh + r)
            out.lineTo(hw, hh - r)
            out.cubicTo(hw, hh - k, hw - k, hh, hw - r, hh)
            out.lineTo(-hw + r, hh)
            out.cubicTo(-hw + k, hh, -hw, hh - k, -hw, hh - r)
            out.lineTo(-hw, -hh + r)
            out.cubicTo(-hw, -hh + k, -hw + k, -hh, -hw + r, -hh)
            out.close()
        }
    }
}
