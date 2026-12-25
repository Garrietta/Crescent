package com.garrietta.crescent.studio

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import com.garrietta.crescent.core.ThumbProfile
import com.garrietta.crescent.design.Hue
import com.garrietta.crescent.design.Motion
import com.garrietta.crescent.layout.DisplayMm
import com.garrietta.crescent.settings.Kit
import kotlin.math.hypot

/** The glass thumbs are swept across while they are measured, and the reach that came of it. */
@SuppressLint("ViewConstructor")
class SweepView(private val k: Kit, private val display: DisplayMm, private val host: Host) : View(k.context) {

    interface Host {
        /** A sweep: its points in millimetres (x right, y up from the bottom of the screen), and how the thumb lay. */
        fun onSweep(points: List<DoubleArray>, orientation: Double, majorPx: Double)
        fun onRest(x: Double, y: Double)
    }

    enum class Ask { NOTHING, SWEEP, TAPS }

    private class Mark(val right: Boolean, val points: ArrayList<FloatArray>, var step: Int)

    var ask = Ask.NOTHING
    /** Whose turn it is, and whether it is the near arc. */
    var right = false
    var near = false
    var step = 0
    private val sweeps = ArrayList<Mark>()
    private val rests = ArrayList<Mark>()
    private var reach: Pair<ThumbProfile, ThumbProfile>? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val at = IntArray(2)

    fun clear() {
        sweeps.clear()
        rests.clear()
        reach = null
        invalidate()
    }

    fun clearStep(s: Int) {
        sweeps.removeAll { it.step == s }
        rests.removeAll { it.step == s }
        invalidate()
    }

    /** Takes back the last sweep: it was too short. */
    fun dropLast() {
        sweeps.removeLastOrNull()
        invalidate()
    }

    fun showReach(l: ThumbProfile, r: ThumbProfile) {
        reach = l to r
        ask = Ask.NOTHING
        invalidate()
    }

    private fun mm(x: Float, y: Float): DoubleArray {
        getLocationOnScreen(at)
        return doubleArrayOf((x + at[0]) / display.pxPerMmX.toDouble(), (display.heightPx - (y + at[1])) / display.pxPerMmY.toDouble())
    }

    private fun px(x: Double, y: Double): FloatArray =
        floatArrayOf((x * display.pxPerMmX - at[0]).toFloat(), (display.heightPx - y * display.pxPerMmY - at[1]).toFloat())

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        // sweeps start at the very edge: that is not the back gesture here
        systemGestureExclusionRects = listOf(Rect(0, 0, r - l, b - t))
    }

    override fun onDraw(c: Canvas) {
        getLocationOnScreen(at)
        val pal = k.pal
        reach?.let { (l, r) -> band(c, l); band(c, r) }
        if (ask == Ask.SWEEP) guide(c)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        if (reach == null) for (s in sweeps) {
            path.rewind()
            s.points.forEachIndexed { i, p -> if (i == 0) path.moveTo(p[0], p[1]) else path.lineTo(p[0], p[1]) }
            val now = s.step == step
            paint.strokeWidth = k.dp(if (now) 9f else 5f).toFloat()
            paint.color = Hue.fade(tint(s.right), if (now) 0.95f else 0.35f)
            c.drawPath(path, paint)
        }
        paint.style = Paint.Style.FILL
        if (reach == null) for (d in rests) for (p in d.points) {
            paint.color = Hue.fade(tint(d.right), 0.3f)
            c.drawCircle(p[0], p[1], k.dp(22f).toFloat(), paint)
            paint.color = tint(d.right)
            c.drawCircle(p[0], p[1], k.dp(9f).toFloat(), paint)
        }
        if (ask == Ask.SWEEP && Motion.on) postInvalidateOnAnimation()
        paint.color = pal.ink
    }

    private fun tint(right: Boolean) = if (right) k.pal.goBottom else k.pal.live

    /** Where a thumb like most people's would go, with a light travelling along it. */
    private fun guide(c: Canvas) {
        val p = ThumbProfile.defaults(right, display.widthMm, display.heightMm)
        val pts = ArrayList<FloatArray>()
        var a = p.spanLo
        while (a <= p.spanHi) {
            val q = p.pointAt(a, if (near) p.bandIn(a) else p.bandOut(a))
            pts.add(px(q[0], q[1]))
            a += 0.03
        }
        if (pts.size < 2) return
        path.rewind()
        pts.forEachIndexed { i, q -> if (i == 0) path.moveTo(q[0], q[1]) else path.lineTo(q[0], q[1]) }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = k.dp(2.4f).toFloat()
        paint.color = Hue.fade(k.pal.ink2, 0.6f)
        paint.pathEffect = DashPathEffect(floatArrayOf(k.dp(8f).toFloat(), k.dp(8f).toFloat()), 0f)
        c.drawPath(path, paint)
        paint.pathEffect = null
        if (!Motion.on || down) return
        val t = (android.os.SystemClock.uptimeMillis() % 2200L) / 1700f
        if (t > 1f) return
        val f = Motion.rise.getInterpolation(t) * (pts.size - 1)
        val i = f.toInt().coerceIn(0, pts.size - 2)
        val x = pts[i][0] + (pts[i + 1][0] - pts[i][0]) * (f - i)
        val y = pts[i][1] + (pts[i + 1][1] - pts[i][1]) * (f - i)
        paint.style = Paint.Style.FILL
        paint.color = Hue.fade(tint(right), 0.25f)
        c.drawCircle(x, y, k.dp(20f).toFloat(), paint)
        paint.color = tint(right)
        c.drawCircle(x, y, k.dp(9f).toFloat(), paint)
    }

    /** The ground one thumb covers comfortably, between its near and far arcs. */
    private fun band(c: Canvas, t: ThumbProfile) {
        path.rewind()
        var first = true
        var a = t.spanLo
        fun add(phi: Double, r: Double) {
            val q = t.pointAt(phi, r)
            val p = px(q[0], q[1])
            if (first) path.moveTo(p[0], p[1]) else path.lineTo(p[0], p[1])
            first = false
        }
        while (a <= t.spanHi) { add(a, t.bandOut(a)); a += 0.03 }
        a = t.spanHi
        while (a >= t.spanLo) { add(a, t.bandIn(a)); a -= 0.03 }
        path.close()
        paint.style = Paint.Style.FILL
        paint.color = Hue.fade(tint(t.right), 0.28f)
        c.drawPath(path, paint)
    }

    // ------------------------------------------------------------------ touch

    private var down = false
    private var sum = 0.0
    private var major = 0.0
    private var n = 0
    private var x0 = 0f
    private var y0 = 0f
    private var now: Mark? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (ask == Ask.NOTHING) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                down = true
                x0 = e.x
                y0 = e.y
                sum = 0.0
                major = 0.0
                n = 0
                if (ask == Ask.SWEEP) now = Mark(right, arrayListOf(floatArrayOf(e.x, e.y)), step).also { sweeps.add(it) }
                sample(e)
            }
            MotionEvent.ACTION_MOVE -> now?.let { m ->
                for (h in 0 until e.historySize) m.points.add(floatArrayOf(e.getHistoricalX(h), e.getHistoricalY(h)))
                m.points.add(floatArrayOf(e.x, e.y))
                sample(e)
            }
            MotionEvent.ACTION_UP -> {
                down = false
                val m = now
                now = null
                if (m != null) host.onSweep(m.points.map { mm(it[0], it[1]) }, if (n > 0) sum / n else Double.NaN, if (n > 0) major / n else 0.0)
                else if (ask == Ask.TAPS && hypot(e.x - x0, e.y - y0) < k.dp(16f)) {
                    rests.add(Mark(right, arrayListOf(floatArrayOf(e.x, e.y)), step))
                    val q = mm(e.x, e.y)
                    host.onRest(q[0], q[1])
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                down = false
                now?.let { sweeps.remove(it) }
                now = null
            }
        }
        invalidate()
        return true
    }

    private fun sample(e: MotionEvent) {
        sum += e.orientation
        major += e.touchMajor
        n++
    }
}
