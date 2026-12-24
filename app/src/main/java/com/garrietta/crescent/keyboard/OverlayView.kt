package com.garrietta.crescent.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import com.garrietta.crescent.core.ShiftKey
import com.garrietta.crescent.design.Icons
import com.garrietta.crescent.design.Motion
import com.garrietta.crescent.design.StonePainter
import com.garrietta.crescent.design.Theme
import com.garrietta.crescent.design.Type
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * What floats over the keys and the word line while a finger is down: the letter being pressed,
 * the accents to choose from, the trail of a swipe, and the arc of tools. Never touched itself.
 */
@SuppressLint("ViewConstructor")
class OverlayView(context: Context, private val board: KeyboardView, private val icons: Icons) : View(context) {
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private var theme: Theme? = null
    var showPressed = true
    private var arcAt = 0L
    private var arcShown: TouchEngine.Arc? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setTheme(t: Theme) {
        theme = t
        invalidate()
    }

    fun changed() {
        val a = board.touch.arc
        if (a !== arcShown) {
            arcShown = a
            arcAt = SystemClock.uptimeMillis()
        }
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val t = theme ?: return
        for (f in board.touch.fingers) when (f.mode) {
            TouchEngine.Mode.SWIPE -> trail(c, f, t)
            TouchEngine.Mode.ALTS -> f.alts?.let { alternates(c, it, t) }
            TouchEngine.Mode.TAP -> if (showPressed && f.key.cap.kind == KeyKind.CHAR && board.scene?.board?.fitted == true) pressed(c, f, t)
            TouchEngine.Mode.PEEK -> {}
            else -> {}
        }
        board.touch.arc?.let { arc(c, it, t) }
    }

    /** The letter under the thumb, shown above it (its second character once pulled down). */
    private fun pressed(c: Canvas, f: TouchEngine.Finger, t: Theme) {
        val k = f.key
        val s = if (f.flick) k.cap.hint ?: return else if (k.cap.label == " ") return else if (board.shift != ShiftKey.State.OFF && k.cap.isLetter) k.cap.label.uppercase() else k.cap.label
        val hw = maxOf(dp(25f), k.hw * 1.12f)
        val hh = dp(29f)
        val x = k.cx.coerceIn(hw + dp(3f), maxOf(hw + dp(3f), width - hw - dp(3f)))
        val y = maxOf(hh + dp(1f), k.cy - k.hh - hh - dp(9f))
        plaque(c, x, y, hw, hh, t, StonePainter.ROUND)
        letter(c, s, x, y, 28f, if (f.flick) t.palette.commit else t.palette.legend, t)
    }

    private fun plaque(c: Canvas, x: Float, y: Float, hw: Float, hh: Float, t: Theme, round: Float) {
        StonePainter.pebble(path, hw, hh, round)
        c.save()
        c.translate(x, y + dp(2.5f))
        fill.color = if (t.palette.dark) 0x99000000.toInt() else 0x3326345A
        c.drawPath(path, fill)
        c.translate(0f, -dp(2.5f))
        fill.color = t.palette.stoneTop
        c.drawPath(path, fill)
        line.color = t.palette.sheen
        line.strokeWidth = dp(1.5f)
        c.drawPath(path, line)
        c.restore()
    }

    private fun letter(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, t: Theme) {
        text.color = color
        text.typeface = t.type.medium
        text.textSize = dp(size)
        c.drawText(s, x, y + dp(size) * 0.35f, text)
    }

    private fun alternates(c: Canvas, a: TouchEngine.Alts, t: Theme) {
        val x = a.left + a.width / 2
        val y = a.top + a.cellH / 2
        plaque(c, x, y, a.width / 2 + dp(5f), a.cellH / 2 + dp(2f), t, 0.72f)
        StonePainter.pebble(path, min(a.cellW / 2 - dp(1f), dp(26f)), a.cellH / 2 - dp(4f), StonePainter.ROUND)
        c.save()
        c.translate(a.left + a.cellW * (a.index + 0.5f), y)
        fill.color = t.palette.goBottom
        c.drawPath(path, fill)
        c.restore()
        for ((i, s) in a.items.withIndex()) {
            val up = if (board.shift != ShiftKey.State.OFF && s.length == 1) s.uppercase() else s
            letter(c, if (up == " ") "␣" else up, a.left + a.cellW * (i + 0.5f), y, if (up.length > 2) 15f else 25f, if (i == a.index) t.palette.onGo else t.palette.legend, t)
        }
    }

    /** A swipe leaves a tapering tail of light, thickest at the finger. */
    private fun trail(c: Canvas, f: TouchEngine.Finger, t: Theme) {
        val n = f.pathSize / 2
        if (n < 3) return
        val first = maxOf(0, n - TRAIL)
        val m = n - first
        fill.color = t.palette.sheen
        fill.alpha = 210
        path.rewind()
        fun half(i: Int) = dp(5.5f) * (i / m.toFloat()).pow(0.7f)
        // out along one side of the tail and back along the other
        for (pass in 0..1) for (j in 0 until m) {
            val i = if (pass == 0) j else m - 1 - j
            val a = first + maxOf(0, i - 1)
            val b = first + min(m - 1, i + 1)
            val dx = f.path[2 * b] - f.path[2 * a]
            val dy = f.path[2 * b + 1] - f.path[2 * a + 1]
            val l = hypot(dx, dy).coerceAtLeast(0.001f)
            val w = if (pass == 0) half(i) else -half(i)
            val x = f.path[2 * (first + i)] - dy / l * w
            val y = f.path[2 * (first + i) + 1] + dx / l * w
            if (pass == 0 && j == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        c.drawPath(path, fill)
        c.drawCircle(f.path[2 * n - 2], f.path[2 * n - 1], dp(5.5f), fill)
        fill.alpha = 255
    }

    // ------------------------------------------------------------------ the arc

    /** The band is a moon in its first quarter: full over the thumb, closing to a point at each end. */
    private fun arc(c: Canvas, a: TouchEngine.Arc, t: Theme) {
        val pal = t.palette
        val p = if (Motion.on) Motion.rise.getInterpolation(((SystemClock.uptimeMillis() - arcAt) / Motion.ARC_MS.toFloat()).coerceIn(0f, 1f)) else 1f
        val out = dp(OUT) * (0.7f + 0.3f * p)
        val shift = dp(SHIFT) * (0.7f + 0.3f * p)
        c.save()
        c.translate(a.x, a.y)
        c.rotate(a.tilt)
        band(path, out, shift)
        fill.color = pal.line
        fill.alpha = (255 * p).toInt()
        c.drawPath(path, fill)
        fill.alpha = 255
        line.color = pal.edge
        line.strokeWidth = dp(1f)
        c.drawPath(path, line)
        c.restore()

        val tools = board.arcTools
        for (i in 0 until min(5, tools.size)) {
            val q = ((p * 1.25f) - abs(i - 2) * 0.12f).coerceIn(0f, 1f)
            val an = Math.toRadians(a.angle(i).toDouble())
            val x = a.x + (sin(an) * a.radius * q).toFloat()
            val y = a.y - (cos(an) * a.radius * q).toFloat()
            val on = i == a.index
            val r = dp(if (on) 28.5f else 25f) * (0.4f + 0.6f * q)
            fill.color = if (on) pal.goBottom else pal.stoneTop
            c.drawCircle(x, y, r, fill)
            line.color = if (on) pal.goEdge else pal.edge
            c.drawCircle(x, y, r, line)
            icons.draw(c, tools[i].icon, x, y, dp(24f) * (0.5f + 0.5f * q), if (on) pal.onGo else pal.legend)
        }
        if (a.index in tools.indices) {
            val s = tools[a.index].label
            text.typeface = t.type.bold
            text.textSize = dp(Type.WORD)
            val hw = text.measureText(s) / 2 + dp(14f)
            val up = Math.toRadians(a.tilt.toDouble())
            val x = (a.x + (sin(up) * dp(NAME)).toFloat()).coerceIn(hw + dp(4f), maxOf(hw + dp(4f), width - hw - dp(4f)))
            val y = maxOf(dp(18f), a.y - (cos(up) * dp(NAME)).toFloat())
            plaque(c, x, y, hw, dp(16.5f), t, 0.8f)
            text.color = pal.legend
            c.drawText(s, x, y + dp(Type.WORD) * 0.35f, text)
        }
        if (p < 1f) postInvalidateOnAnimation()
    }

    companion object {
        private const val TRAIL = 40
        const val OUT = 124f
        const val SHIFT = 60f
        private const val SPREAD = 106f
        private const val NAME = 146f

        /** The outline of the arc round the origin: [out] px across the top, its inner edge a wider circle centred [shift] below. */
        fun band(path: Path, out: Float, shift: Float) {
            val tip = Math.toRadians(SPREAD.toDouble())
            val tx = (out * sin(tip)).toFloat()
            val ty = (-out * cos(tip)).toFloat()
            val inner = hypot(tx, ty - shift)
            path.rewind()
            path.arcTo(-out, -out, out, out, -90f - SPREAD, 2 * SPREAD, true)
            val end = Math.toDegrees(atan2((ty - shift).toDouble(), tx.toDouble())).toFloat()
            val half = Math.toDegrees(asin((tx / inner).coerceIn(-1f, 1f).toDouble())).toFloat()
            val sweep = if (ty - shift < 0) 2 * half else 360f - 2 * half
            path.arcTo(-inner, shift - inner, inner, shift + inner, end, -sweep, false)
            path.close()
        }
    }
}
