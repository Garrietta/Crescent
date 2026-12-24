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
 * to the middle and the crescent closes into a ring.
 *
 * Paths and shaders are made once per stone and kept, so drawing a frame allocates nothing.
 */
class StonePainter(private val theme: Theme, private val density: Float) {

    enum class Tone { LETTER, QUIET, GO }

    /** One stone's shape and light. [owner] identifies it between frames. */
    interface Stone {
        val hw: Float
        val hh: Float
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
    private val letters = IdentityHashMap<Any, Art>()
    private val quiets = IdentityHashMap<Any, Art>()
    private val goes = IdentityHashMap<Any, Art>()

    fun forget() {
        letters.clear()
        quiets.clear()
        goes.clear()
    }

    /** Draws at the canvas origin, unrotated: the caller has moved the canvas to the key. [press] is 0..1. */
    fun draw(c: Canvas, owner: Any, hw: Float, hh: Float, lightX: Float, lightY: Float, lit: Float, tone: Tone, press: Float, ring: Int = 0) {
        val map = when (tone) {
            Tone.LETTER -> letters
            Tone.QUIET -> quiets
            Tone.GO -> goes
        }
        val a = map[owner] ?: make(hw, hh, lightX, lightY, lit, tone).also { map[owner] = it }
        paint.alpha = 255
        if (p.shade ushr 24 != 0 && press < 1f) {
            paint.shader = null
            paint.color = Hue.fade(p.shade, 1f - press)
            val ox = -lightX * 1.6f * density
            val oy = (-lightY * 1.2f + 1.8f) * density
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

    private fun make(hw: Float, hh: Float, lx: Float, ly: Float, lit: Float, tone: Tone): Art {
        val far = 0.8f * density
        val ihw = hw - (abs(lx) * lit + (2 - abs(lx)) * far) / 2
        val ihh = hh - (abs(ly) * lit + (2 - abs(ly)) * far) / 2
        val go = tone == Tone.GO
        val edge = if (go) p.goEdge else p.edge
        val rim = LinearGradient(
            -lx * hw, -ly * hh, lx * hw, ly * hh,
            if (go) intArrayOf(edge, edge, p.goLit) else intArrayOf(edge, edge, p.sheen, p.sheenBright),
            if (go) floatArrayOf(0f, 0.35f, 0.78f) else floatArrayOf(0f, 0.35f, 0.62f, 1f), Shader.TileMode.CLAMP,
        )
        val top = when (tone) { Tone.LETTER -> p.stoneTop; Tone.QUIET -> p.fnTop; Tone.GO -> p.goTop }
        val bottom = when (tone) { Tone.LETTER -> p.stoneBottom; Tone.QUIET -> p.fnBottom; Tone.GO -> p.goBottom }
        val body = LinearGradient(0f, -ihh, 0f, ihh, top, bottom, Shader.TileMode.CLAMP)
        val down = LinearGradient(0f, -ihh, 0f, ihh, if (go) p.goBottom else p.downTop, if (go) p.goBottom else p.downBottom, Shader.TileMode.CLAMP)
        val glow = if (p.glow ushr 24 == 0 || go) null else RadialGradient(
            0f, 0f, 1f, p.glow, p.glow and 0xFFFFFF, Shader.TileMode.CLAMP,
        ).apply {
            setLocalMatrix(Matrix().apply {
                setScale(1.44f * ihw, 1.44f * ihh)
                postTranslate(1.12f * ihw * lx, 1.12f * ihh * ly)
            })
        }
        val inset = 2.6f * density
        return Art(
            Path().also { pebble(it, hw, hh, ROUND) }, Path().also { pebble(it, ihw, ihh, ROUND - 0.02f) }, rim, body, down, glow,
            -lx * (lit - far) / 2, -ly * (lit - far) / 2, 1f - inset / ihw, 1f - inset / ihh,
        )
    }

    companion object {
        const val ROUND = 0.86f

        /** A pebble centred on the origin: straight sides running into soft, continuous corners. */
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
