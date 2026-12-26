package com.garrietta.crescent.studio

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.garrietta.crescent.core.Pebbles
import com.garrietta.crescent.core.TapLabeler
import com.garrietta.crescent.core.TestHistory
import com.garrietta.crescent.design.Hue
import com.garrietta.crescent.design.Motion
import com.garrietta.crescent.design.Space
import com.garrietta.crescent.design.StonePainter
import com.garrietta.crescent.keyboard.Pages
import com.garrietta.crescent.layout.Placed
import com.garrietta.crescent.settings.Kit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The keyboard as a drawing: its stones, what they would become (a blue line round the new shape),
 * and where every tap of the test landed. The halves of a [split] keyboard have nothing to do with each
 * other. [use] is how much each key is used, where that shows in its size.
 */
@SuppressLint("ViewConstructor")
class FitPicture(private val k: Kit, private var keys: Array<Placed>, private var then: Array<Placed>?, private val taps: List<TapLabeler.Sample>, private val split: Boolean, private val use: Map<String, Double>) : View(k.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()
    private var p = 1f
    private var before: Array<Placed>? = null
    /** The stones of [keys], and of what they are compared with, for the size the picture has. */
    private var here: Map<String, Pebbles.Pebble> = emptyMap()
    private var there: Map<String, Pebbles.Pebble> = emptyMap()
    private var grownFor: List<Any?> = emptyList()

    init { contentDescription = "Your keyboard with the taps of this test on it" }

    /** The changes were made: the keys go to their new places, and a line stays where they were. */
    fun settle(now: Array<Placed>) {
        before = keys
        keys = now
        then = null
        if (!Motion.on) {
            invalidate()
            return
        }
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 520
            interpolator = Motion.rise
            addUpdateListener { p = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private class Box(var x0: Double, var x1: Double, var y0: Double, var y1: Double)

    private fun bounds(): Box {
        val b = Box(Double.MAX_VALUE, -Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE)
        for (l in listOfNotNull(keys, then, before)) for (q in l) {
            b.x0 = min(b.x0, q.x - q.w / 2); b.x1 = max(b.x1, q.x + q.w / 2)
            b.y0 = min(b.y0, q.y - q.h / 2); b.y1 = max(b.y1, q.y + q.h / 2)
        }
        return b
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val b = bounds()
        val h = if (keys.isEmpty()) 0 else ((b.y1 - b.y0 + 2 * EDGE) / (b.x1 - b.x0 + 2 * EDGE) * w).toInt()
        setMeasuredDimension(w, min(h, k.dp(380)))
    }

    override fun onDraw(c: Canvas) {
        if (keys.isEmpty()) return
        val b = bounds()
        val s = min(width / (b.x1 - b.x0 + 2 * EDGE), height / (b.y1 - b.y0 + 2 * EDGE)).toFloat()
        val ox = (width - (b.x1 - b.x0) * s) / 2
        fun px(x: Double) = (ox + (x - b.x0) * s).toFloat()
        fun py(y: Double) = (height - (y - b.y0 + EDGE) * s).toFloat()
        val pal = k.pal
        paint.style = Paint.Style.FILL
        paint.color = pal.canvas
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), k.dp(22f).toFloat(), k.dp(22f).toFloat(), paint)
        val small = keys.map { min(it.w, it.h) }.sorted().let { it[it.size / 2] } * s
        text.typeface = k.theme.type.medium
        text.textSize = (small * 0.42f).toFloat()

        val others = then ?: before
        val state = listOf(keys, others, width, height)
        if (state != grownFor) {
            fun grow(l: Array<Placed>) = Pebbles.grow(Array(l.size) { i ->
                val q = l[i]
                Pebbles.Seed(q.slot, if (split) q.cluster else 0, q.row, px(q.x).toDouble(), py(q.y).toDouble(), q.w * s / 2, q.h * s / 2, use[q.slot] ?: 1.0, Pages.letters[q.slot]?.isLetter == true)
            }, GAP * s.toDouble(), 0.0, width.toDouble(), 0.0).associateBy { it.slot }
            here = grow(keys)
            there = others?.let(::grow) ?: emptyMap()
            grownFor = state
        }
        for (q in keys) {
            val stone = here.getValue(q.slot)
            // on its way from where it was
            val was = if (then == null) there[q.slot] else null
            c.save()
            c.translate(mix(was?.x?.toFloat() ?: 0f, stone.x.toFloat(), if (was == null) 1f else p), mix(was?.y?.toFloat() ?: 0f, stone.y.toFloat(), if (was == null) 1f else p))
            StonePainter.trace(path, stone.outline(stone.x, stone.y, 0.0, null))
            paint.style = Paint.Style.FILL
            paint.color = if (Pages.letters[q.slot]?.quiet == true) pal.fnTop else pal.stoneTop
            c.drawPath(path, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = k.dp(1f).toFloat()
            paint.color = pal.edge
            c.drawPath(path, paint)
            val cap = Pages.letters[q.slot]
            if (cap != null && cap.isLetter) {
                text.color = pal.hint
                c.drawText(cap.label, 0f, text.textSize * 0.35f, text)
            }
            c.restore()
        }
        // what they would become, or what they were
        val now = keys.associateBy { it.slot }
        for (q in others ?: emptyArray()) {
            val stands = now[q.slot]
            if (stands != null && abs(stands.x - q.x) + abs(stands.y - q.y) + abs(stands.w - q.w) + abs(stands.h - q.h) < 0.25) continue
            StonePainter.trace(path, there.getValue(q.slot).outline(0.0, 0.0, 0.0, null))
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = k.dp(if (then != null) 1.8f else 1.2f).toFloat()
            paint.color = if (then != null) pal.live else Hue.fade(pal.hint, 0.6f)
            c.drawPath(path, paint)
        }
        val r = k.dp(2.6f).toFloat()
        for (t in taps) {
            if (!t.x.isFinite() || !t.y.isFinite()) continue
            val x = px(t.x)
            val y = py(t.y)
            when (t.kind) {
                TapLabeler.HIT -> {
                    paint.style = Paint.Style.FILL
                    paint.color = Hue.fade(pal.live, 0.75f)
                    c.drawCircle(x, y, r, paint)
                }
                TapLabeler.MISS, TapLabeler.BACKSPACE -> {
                    paint.color = pal.commit
                    now[t.slot]?.let { q ->
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = k.dp(1.2f).toFloat()
                        c.drawLine(x, y, px(q.x), py(q.y), paint)
                    }
                    paint.style = Paint.Style.FILL
                    c.drawCircle(x, y, r * 1.35f, paint)
                }
                else -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = k.dp(1.2f).toFloat()
                    paint.color = pal.hint
                    c.drawCircle(x, y, r * 1.2f, paint)
                }
            }
        }
    }

    private fun mix(a: Float, b: Float, f: Float) = a + (b - a) * f

    private companion object {
        const val EDGE = 3.0
        /** Room between two stones, mm: as on the keyboard itself. */
        const val GAP = Space.GAP * 25.4 / 160
    }
}

/** Every test on this screen so far, oldest first: how many of a hundred taps landed on the key. */
@SuppressLint("ViewConstructor")
class Trend(private val k: Kit, private val tests: List<TestHistory.Test>) : View(k.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()
    private val v = tests.map { it.accuracy.toFloat() }.filter { !it.isNaN() }.takeLast(12)

    init { contentDescription = "Accuracy of your last tests: " + v.joinToString(", ") { it.toInt().toString() } }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), if (v.size < 2) 0 else k.dp(96))

    override fun onDraw(c: Canvas) {
        if (v.size < 2) return
        val lo = v.min() - 2f
        val hi = max(v.max(), lo + 8f)
        val side = k.dp(18f).toFloat()
        val top = k.dp(30f).toFloat()
        val low = height - k.dp(14f).toFloat()
        fun x(i: Int) = side + (width - 2 * side) * i / (v.size - 1)
        fun y(i: Int) = low - (low - top) * (v[i] - lo) / (hi - lo)
        path.rewind()
        for (i in v.indices) if (i == 0) path.moveTo(x(i), y(i)) else path.lineTo(x(i), y(i))
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = k.dp(2.4f).toFloat()
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = k.pal.live
        c.drawPath(path, paint)
        text.typeface = k.theme.type.bold
        text.textSize = k.dp(14.5f).toFloat()
        for (i in v.indices) {
            val last = i == v.size - 1
            paint.style = Paint.Style.FILL
            paint.color = if (last) k.pal.goBottom else k.pal.live
            c.drawCircle(x(i), y(i), k.dp(if (last) 6.5f else 4f).toFloat(), paint)
            // the first, the last and the best carry their number
            if (last || i == 0 || v[i] == v.max() && i == v.indexOf(v.max())) {
                text.color = if (last) k.pal.ink else k.pal.ink2
                c.drawText("%.0f".format(v[i]), x(i), y(i) - k.dp(11f), text)
            }
        }
    }
}

/** How far along: a moon for each line, new, half and full. */
@SuppressLint("ViewConstructor")
class Moons(private val k: Kit, private val count: Int) : View(k.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var at = 0
        set(v) { field = v; contentDescription = "Line ${min(v + 1, count)} of $count"; invalidate() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(k.dp(17) * count, k.dp(24))

    override fun onDraw(c: Canvas) {
        val r = k.dp(5.5f).toFloat()
        val y = height / 2f
        for (i in 0 until count) {
            val x = k.dp(17f) * (i + 0.5f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = k.dp(1.5f).toFloat()
            paint.color = if (i <= at) k.pal.live else Hue.fade(k.pal.ink2, 0.6f)
            c.drawCircle(x, y, r, paint)
            paint.style = Paint.Style.FILL
            if (i < at) c.drawCircle(x, y, r, paint) else if (i == at) c.drawArc(x - r, y - r, x + r, y + r, 90f, 180f, true, paint)
        }
    }
}
