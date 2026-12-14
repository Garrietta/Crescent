package com.garrietta.crescent

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.garrietta.crescent.core.LayoutSolver
import com.garrietta.crescent.core.Templates
import com.garrietta.crescent.core.ThumbProfile
import kotlin.math.abs
import kotlin.math.hypot

/**
 * One-time fit for the current screen (folded or unfolded).
 *
 * For each thumb: sweep the farthest comfortable arc (twice), sweep the
 * closest arc with the thumb curled in, then tap where it naturally rests.
 * The result is previewed before saving.
 */
class SetupActivity : Activity() {

    private enum class Step(val right: Boolean, val kind: Int, val need: Int) {
        INTRO(false, 0, 0),
        R_OUTER(true, 1, 2), R_INNER(true, 2, 1), R_REST(true, 3, 3),
        L_OUTER(false, 1, 2), L_INNER(false, 2, 1), L_REST(false, 3, 3),
        RESULT(false, 0, 0),
    }

    private lateinit var prefs: Prefs
    private lateinit var view: CalibrationView
    private lateinit var title: TextView
    private lateinit var body: TextView
    private lateinit var primary: Button
    private lateinit var secondary: Button
    private lateinit var posture: Posture
    private lateinit var display: DisplayMm

    private var step = Step.INTRO
    private var count = 0
    private val outer = arrayOf(ArrayList<DoubleArray>(), ArrayList<DoubleArray>())
    private val inner = arrayOf(ArrayList<DoubleArray>(), ArrayList<DoubleArray>())
    private val rest = arrayOf(ArrayList<DoubleArray>(), ArrayList<DoubleArray>())
    private val orient = arrayOf(ArrayList<Double>(), ArrayList<Double>())
    private val major = arrayOf(ArrayList<Double>(), ArrayList<Double>())
    private var fitted: Pair<ThumbProfile, ThumbProfile>? = null

    private val accent = 0xFFF26B3A.toInt()
    private val blue = 0xFF5AA0FF.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        CrashLog.install(this)
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        posture = Posture.current(this)
        display = DisplayMm.of(this)

        val root = FrameLayout(this)
        view = CalibrationView(this)
        root.addView(view, FrameLayout.LayoutParams(-1, -1))

        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(dp(22), dp(18), dp(22), dp(12))
        title = TextView(this).apply {
            textSize = 22f
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.DEFAULT_BOLD
        }
        body = TextView(this).apply {
            textSize = 15.5f
            setTextColor(0xFFC8C8D0.toInt())
            setPadding(0, dp(6), 0, dp(10))
            setLineSpacing(0f, 1.15f)
        }
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        primary = Button(this).apply { isAllCaps = false }
        secondary = Button(this).apply { isAllCaps = false }
        row.addView(primary, LinearLayout.LayoutParams(-2, -2))
        row.addView(secondary, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10) })
        panel.addView(title)
        panel.addView(body)
        panel.addView(row)
        root.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            panel.setPadding(dp(22) + bars.left, dp(18) + bars.top, dp(22) + bars.right, dp(12))
            insets
        }
        setContentView(root)
        window.insetsController?.let {
            it.hide(WindowInsets.Type.navigationBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        show(Step.INTRO)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val p = Posture.current(this)
        display = DisplayMm.of(this)
        if (p != posture) {
            posture = p
            resetAll()
            show(Step.INTRO)
            Toast.makeText(this, "Screen changed - setting up for: ${p.label}", Toast.LENGTH_LONG).show()
        }
        view.invalidate()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun resetAll() {
        for (i in 0..1) {
            outer[i].clear(); inner[i].clear(); rest[i].clear(); orient[i].clear(); major[i].clear()
        }
        fitted = null
        view.strokes.clear()
        view.dots.clear()
        view.preview = null
    }

    private fun idx(right: Boolean) = if (right) 1 else 0

    private fun show(s: Step, keepCount: Boolean = false) {
        step = s
        if (!keepCount) count = 0
        view.mode = if (s.kind == 1 || s.kind == 2) CalibrationView.SWEEP else if (s.kind == 3) CalibrationView.TAP else CalibrationView.NONE
        view.guideRight = if (s.kind != 0) s.right else null
        view.guideInner = s.kind == 2
        val thumb = if (s.right) "right" else "left"
        when (s) {
            Step.INTRO -> {
                title.text = "Fit Crescent to your thumbs"
                body.text = "Setting up for: ${posture.label}.\n\nHold your phone exactly the way you normally type with both thumbs, and keep that grip the whole time. " +
                    "You'll sweep each thumb across its comfortable reach - about 30 seconds. Do it again later when the phone is " +
                    (if (posture.cover) "unfolded" else "folded") + " - each screen gets its own fit."
                primary.text = "Start"
                primary.setOnClickListener { show(Step.R_OUTER) }
                secondary.text = "Cancel"
                secondary.setOnClickListener { finish() }
            }
            Step.RESULT -> {
                showResult()
                return
            }
            else -> {
                val cap = thumb.replaceFirstChar { it.uppercase() }
                title.text = when (s.kind) {
                    1 -> "$cap thumb · farthest comfortable arc"
                    2 -> "$cap thumb · closest arc"
                    else -> "$cap thumb · resting spot"
                }
                body.text = when (s.kind) {
                    1 -> "Without changing your grip, sweep your $thumb thumb along the FARTHEST arc you can reach comfortably - no straining. " +
                        "Go from the bottom edge up and across, like a windshield wiper. (${count + 1} of ${s.need})"
                    2 -> "Now curl your $thumb thumb in and sweep the CLOSEST arc it can still reach comfortably near its base."
                    else -> "Tap ${s.need} times where your $thumb thumb naturally rests when you're about to type."
                }
                primary.text = "Redo step"
                primary.setOnClickListener { redoStep() }
                secondary.text = "Cancel"
                secondary.setOnClickListener { finish() }
            }
        }
        view.invalidate()
    }

    private fun redoStep() {
        val i = idx(step.right)
        when (step.kind) {
            1 -> outer[i].clear()
            2 -> inner[i].clear()
            3 -> rest[i].clear()
        }
        view.strokes.removeAll { it.step == step.ordinal }
        view.dots.removeAll { it.step == step.ordinal }
        show(step)
    }

    /** A finished sweep, in view pixels. */
    fun onSweep(points: List<FloatArray>, orientation: Double, majorPx: Double) {
        val pts = points.map { view.toMm(it[0], it[1]) }
        var len = 0.0
        for (k in 1 until pts.size) len += hypot(pts[k][0] - pts[k - 1][0], pts[k][1] - pts[k - 1][1])
        if (pts.size < 12 || len < 25) {
            body.text = "That sweep was too short - sweep a longer arc with your thumb. (${count + 1} of ${step.need})"
            view.strokes.removeAll { it.step == step.ordinal && it.pending }
            view.invalidate()
            return
        }
        val i = idx(step.right)
        // resample evenly so slow and fast parts of the sweep count the same
        val even = resample(pts, 1.5)
        if (step.kind == 1) outer[i].addAll(even) else inner[i].addAll(even)
        if (!orientation.isNaN() && orientation != 0.0) orient[i].add(orientation)
        if (majorPx > 0) major[i].add(majorPx / display.pxPerMmX)
        view.strokes.forEach { if (it.pending) it.pending = false }
        count++
        if (count >= step.need) advance() else show(step, keepCount = true)
    }

    fun onTapPoint(x: Float, y: Float) {
        val i = idx(step.right)
        rest[i].add(view.toMm(x, y))
        view.dots.add(CalibrationView.Dot(x, y, if (step.right) accent else blue, step.ordinal))
        count++
        view.invalidate()
        if (count >= step.need) advance() else body.text = "Tap ${step.need - count} more time${if (step.need - count == 1) "" else "s"}."
    }

    private fun advance() {
        val next = Step.values()[step.ordinal + 1]
        show(next)
    }

    /**
     * The keyboard sits above the navigation bar, so the preview must use the same
     * bottom margin or it shows a different layout from the real keyboard.
     */
    private fun reserveForPreview(): Double {
        if (prefs.hasReserve(posture.id)) return prefs.reserveMm(posture.id).toDouble()
        val nav = window.decorView.rootWindowInsets?.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())?.bottom ?: 0
        val est = nav / display.pxPerMmY + 1.5
        prefs.setReserveMm(posture.id, est.toFloat())
        return est
    }

    private fun resample(p: List<DoubleArray>, spacing: Double): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        out.add(p[0])
        var acc = 0.0
        for (k in 1 until p.size) {
            val d = hypot(p[k][0] - p[k - 1][0], p[k][1] - p[k - 1][1])
            acc += d
            if (acc >= spacing) {
                out.add(p[k])
                acc = 0.0
            }
        }
        return out
    }

    private fun showResult() {
        val w = display.widthMm
        val h = display.heightMm
        val l = ThumbProfile.fit(false, outer[0], inner[0], rest[0], w, h)
        val r = ThumbProfile.fit(true, outer[1], inner[1], rest[1], w, h)
        if (l == null || r == null) {
            title.text = "Let's try that again"
            body.text = "The sweeps were too short to measure your reach. Sweep long, smooth arcs."
            primary.text = "Start over"
            primary.setOnClickListener { resetAll(); show(Step.R_OUTER) }
            secondary.text = "Cancel"
            secondary.setOnClickListener { finish() }
            return
        }
        if (orient[0].isNotEmpty()) l.touchOrientation = orient[0].average()
        if (orient[1].isNotEmpty()) r.touchOrientation = orient[1].average()
        if (major[0].isNotEmpty()) l.touchMajor = major[0].average()
        if (major[1].isNotEmpty()) r.touchMajor = major[1].average()
        fitted = Pair(l, r)

        val mode = ErgoEngine.modeFor(prefs, posture, display)
        val params = ErgoEngine.paramsFor(prefs, display, mode, reserveForPreview())
        val keys = LayoutSolver.solve(Templates.forMode(mode, prefs.splitRowsFor(posture.id), prefs.splitSharedFor(posture.id)), mode, l, r, null, null, params, null, null)
        val freq = HashMap<String, Double>()
        for (k in Templates.forMode(mode, prefs.splitRowsFor(posture.id), prefs.splitSharedFor(posture.id))) freq[k.slot] = k.freq
        val cells = try {
            com.garrietta.crescent.core.KeyCells.build(keys, freq, mode == LayoutSolver.Mode.SPLIT, params.pitchX, params.pitchY)
        } catch (_: Exception) {
            emptyMap<String, DoubleArray>()
        }
        val shown = keys
        view.preview = CalibrationView.Preview(l, r, shown, if (prefs.keyStyle != "free") cells else emptyMap())
        view.mode = CalibrationView.NONE
        view.guideRight = null

        title.text = "Your fit"
        val reachL = l.maxOut().toInt()
        val reachR = r.maxOut().toInt()
        body.text = "Shaded bands show each thumb's comfortable reach (left ≈ $reachL mm, right ≈ $reachR mm). " +
            "Keys are placed so the ones you use most sit in the easiest spots. It keeps fine-tuning itself as you type."
        primary.text = "Save fit"
        primary.setOnClickListener {
            ErgoStore(this).saveProfiles(posture.id, l, r)
            prefs.bumpErgo()
            Toast.makeText(this, "Saved - Crescent now fits your thumbs (${posture.label})", Toast.LENGTH_LONG).show()
            finish()
        }
        secondary.text = "Redo"
        secondary.setOnClickListener { resetAll(); show(Step.R_OUTER) }
        view.invalidate()
    }

    // ====================================================================== drawing surface

    @SuppressLint("ViewConstructor")
    class CalibrationView(private val host: SetupActivity) : View(host) {
        companion object {
            const val NONE = 0
            const val SWEEP = 1
            const val TAP = 2
        }

        class Stroke(val pts: ArrayList<FloatArray>, val color: Int, val step: Int, var pending: Boolean)
        class Dot(val x: Float, val y: Float, val color: Int, val step: Int)
        class Preview(val left: ThumbProfile, val right: ThumbProfile, val keys: Array<LayoutSolver.Placed>,
                      val cells: Map<String, DoubleArray>)

        var mode = NONE
        var guideRight: Boolean? = null
        var guideInner = false
        val strokes = ArrayList<Stroke>()
        val dots = ArrayList<Dot>()
        var preview: Preview? = null

        private var current: Stroke? = null
        private var orientSum = 0.0
        private var orientN = 0
        private var majorSum = 0.0
        private var downX = 0f
        private var downY = 0f
        private val loc = IntArray(2)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val rect = RectF()

        private fun display(): DisplayMm = DisplayMm.of(context)

        fun toMm(x: Float, y: Float): DoubleArray {
            getLocationOnScreen(loc)
            val d = display()
            return doubleArrayOf((x + loc[0]) / d.pxPerMmX.toDouble(), (d.heightPx - (y + loc[1])) / d.pxPerMmY.toDouble())
        }

        private fun toPx(xMm: Double, yMm: Double): FloatArray {
            getLocationOnScreen(loc)
            val d = display()
            return floatArrayOf((xMm * d.pxPerMmX - loc[0]).toFloat(), (d.heightPx - yMm * d.pxPerMmY - loc[1]).toFloat())
        }

        override fun onDraw(c: Canvas) {
            c.drawColor(0xFF0E0E11.toInt())
            val d = display()
            // where the keyboard will live
            val zoneTop = toPx(0.0, d.heightMm * (if (d.heightMm > d.widthMm) 0.42 else 0.52))[1]
            paint.style = Paint.Style.FILL
            paint.color = 0xFF17171C.toInt()
            c.drawRect(0f, zoneTop, width.toFloat(), height.toFloat(), paint)
            paint.color = 0xFF55555E.toInt()
            paint.textSize = 13f * resources.displayMetrics.density
            paint.textAlign = Paint.Align.CENTER
            c.drawText("keyboard area", width / 2f, zoneTop + paint.textSize * 1.6f, paint)

            // a guide arc for the current thumb, from the generic profile
            val g = guideRight
            if (g != null && mode == SWEEP) {
                val prof = ThumbProfile.defaults(g, d.widthMm, d.heightMm)
                path.reset()
                var first = true
                var a = prof.spanLo
                while (a <= prof.spanHi) {
                    val r = if (guideInner) prof.bandIn(a) else prof.bandOut(a)
                    val q = prof.pointAt(a, r)
                    val p = toPx(q[0], q[1])
                    if (first) path.moveTo(p[0], p[1]) else path.lineTo(p[0], p[1])
                    first = false
                    a += 0.04
                }
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3f * resources.displayMetrics.density
                paint.color = 0x55FFFFFF
                paint.pathEffect = DashPathEffect(floatArrayOf(18f, 14f), 0f)
                c.drawPath(path, paint)
                paint.pathEffect = null
            }

            preview?.let { drawPreview(c, it) }

            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = 6f * resources.displayMetrics.density
            for (s in strokes) {
                paint.color = s.color
                paint.alpha = if (s.step == (host.currentStepOrdinal())) 255 else 90
                path.reset()
                s.pts.forEachIndexed { i, p -> if (i == 0) path.moveTo(p[0], p[1]) else path.lineTo(p[0], p[1]) }
                c.drawPath(path, paint)
            }
            paint.alpha = 255
            paint.style = Paint.Style.FILL
            for (dot in dots) {
                paint.color = dot.color
                c.drawCircle(dot.x, dot.y, 12f * resources.displayMetrics.density, paint)
            }
        }

        private fun drawPreview(c: Canvas, p: Preview) {
            val dens = resources.displayMetrics.density
            val thumbs = listOf(Pair(p.left, 0x335AA0FF), Pair(p.right, 0x33F26B3A))
            for ((t, col) in thumbs) {
                path.reset()
                var a = t.spanLo
                var first = true
                while (a <= t.spanHi) {
                    val q = t.pointAt(a, t.bandOut(a))
                    val px = toPx(q[0], q[1])
                    if (first) path.moveTo(px[0], px[1]) else path.lineTo(px[0], px[1])
                    first = false
                    a += 0.03
                }
                a = t.spanHi
                while (a >= t.spanLo) {
                    val q = t.pointAt(a, t.bandIn(a))
                    val px = toPx(q[0], q[1])
                    path.lineTo(px[0], px[1])
                    a -= 0.03
                }
                path.close()
                paint.style = Paint.Style.FILL
                paint.color = col
                c.drawPath(path, paint)
            }
            val d = display()
            val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            keyPaint.style = Paint.Style.FILL
            keyPaint.color = 0xFF3A3A40.toInt()
            keyPaint.pathEffect = android.graphics.CornerPathEffect(6 * dens)
            for (k in p.keys) {
                val cell = p.cells[k.slot]
                if (cell == null) {
                    // keycap: a rounded rectangle at the key's own angle
                    val ctr0 = toPx(k.x, k.y)
                    val kw = (k.w * d.pxPerMmX).toFloat()
                    val kh = (k.h * d.pxPerMmY).toFloat()
                    val g = minOf(3f * dens, kh * 0.06f)
                    c.save()
                    c.translate(ctr0[0], ctr0[1])
                    c.rotate((-Math.toDegrees(k.rot)).toFloat())
                    val rr = minOf(8f * dens, minOf(kw, kh) / 2 * 0.36f)
                    keyPaint.pathEffect = null
                    c.drawRoundRect(-kw / 2 + g, -kh / 2 + g, kw / 2 - g, kh / 2 - g, rr, rr, keyPaint)
                    c.restore()
                } else {
                    val inset = cell
                    val kp = Path()
                    for (i in 0 until inset.size / 2) {
                        val q = toPx(inset[2 * i], inset[2 * i + 1])
                        if (i == 0) kp.moveTo(q[0], q[1]) else kp.lineTo(q[0], q[1])
                    }
                    kp.close()
                    c.drawPath(kp, keyPaint)
                    val gapPaint = Paint(Paint.ANTI_ALIAS_FLAG)
                    gapPaint.style = Paint.Style.STROKE
                    gapPaint.strokeWidth = 2.6f * dens
                    gapPaint.strokeJoin = Paint.Join.ROUND
                    gapPaint.color = 0xFF17171C.toInt()
                    c.drawPath(kp, gapPaint)
                }
                val ctr = toPx(k.x, k.y)
                val h = (k.h * d.pxPerMmY).toFloat()
                val label = Pages.letters[k.slot]?.label ?: ""
                if (label.length == 1 && label[0].isLetter()) {
                    c.save()
                    c.translate(ctr[0], ctr[1])
                    c.rotate((-Math.toDegrees(k.rot)).toFloat())
                    paint.style = Paint.Style.FILL
                    paint.color = 0xFFF2F2F5.toInt()
                    paint.textAlign = Paint.Align.CENTER
                    paint.textSize = h * 0.4f
                    c.drawText(label, 0f, -(paint.ascent() + paint.descent()) / 2, paint)
                    c.restore()
                }
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (mode == NONE) return true
            val right = guideRight ?: return true
            val color = if (right) 0xFFF26B3A.toInt() else 0xFF5AA0FF.toInt()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x
                    downY = e.y
                    orientSum = 0.0
                    orientN = 0
                    majorSum = 0.0
                    if (mode == SWEEP) {
                        val s = Stroke(arrayListOf(floatArrayOf(e.x, e.y)), color, host.currentStepOrdinal(), true)
                        strokes.add(s)
                        current = s
                    }
                    sample(e)
                }
                MotionEvent.ACTION_MOVE -> {
                    val s = current
                    if (s != null) {
                        for (h in 0 until e.historySize) s.pts.add(floatArrayOf(e.getHistoricalX(h), e.getHistoricalY(h)))
                        s.pts.add(floatArrayOf(e.x, e.y))
                        sample(e)
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val s = current
                    current = null
                    if (mode == SWEEP && s != null) {
                        val o = if (orientN > 0) orientSum / orientN else Double.NaN
                        val m = if (orientN > 0) majorSum / orientN else 0.0
                        host.onSweep(s.pts, o, m)
                    } else if (mode == TAP && abs(e.x - downX) < 40 && abs(e.y - downY) < 40) {
                        host.onTapPoint(e.x, e.y)
                    }
                    invalidate()
                }
                MotionEvent.ACTION_CANCEL -> {
                    current?.let { strokes.remove(it) }
                    current = null
                    invalidate()
                }
            }
            return true
        }

        private fun sample(e: MotionEvent) {
            orientSum += e.orientation
            majorSum += e.touchMajor
            orientN++
        }
    }

    fun currentStepOrdinal(): Int = step.ordinal
}
