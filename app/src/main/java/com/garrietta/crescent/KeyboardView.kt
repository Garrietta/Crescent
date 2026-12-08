package com.garrietta.crescent

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import com.garrietta.crescent.core.LetterModel
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/**
 * Draws the fitted layout and turns touches into key events.
 *
 * - Keys come from the solver in display millimetres and are converted to pixels
 *   using this view's real position on screen.
 * - Each key is bent along its row's curve (an annular sector), not just rotated.
 * - The background hugs the keys; everything else is transparent and lets
 *   touches through (see [touchRegion]).
 * - Taps that land between letters are settled with a letter model of English.
 */
@SuppressLint("ViewConstructor")
class KeyboardView(context: Context, private val listener: Listener) : View(context) {

    interface Listener {
        fun onKeyDown(key: RKey)
        fun onKeyCommit(key: RKey, touch: Touch)
        fun onAltCommit(key: RKey, text: String, touch: Touch)
        fun onDelete(touch: Touch?, repeat: Boolean)
        fun onCursor(steps: Int)
        fun onSpaceLongPress()
        fun onMicDown()
        fun onMicUp(heldMs: Long)
        fun onStrip(action: StripAction, index: Int)
        fun onGeometryChanged(bottomGapMm: Float, navInsetMm: Float)
        fun textBeforeCursor(): String
    }

    enum class StripAction { MODE, CLIPBOARD, MIC, SUGGESTION, SETTINGS, HIDE, DICT_CANCEL, DICT_DONE, NOTICE, CALIBRATE, SWAP_SIDE, TWO_THUMBS }
    enum class ShiftState { OFF, ON, LOCK }
    enum class MicState { IDLE, LISTENING, WORKING, DISABLED }

    class RKey(
        val slot: String,
        val cap: KeyCap,
        val cx: Float, val cy: Float,
        val w: Float, val h: Float,
        val rotDeg: Float,
        val hitCx: Float, val hitCy: Float,
        val group: Int, val row: Int, val gx: Double,
    ) {
        private val rad = Math.toRadians(rotDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        /** Row curvature (1/px). Positive: row arches like ∩; negative: like ∪. */
        var kappa = 0f
        val outline = Path()
        /** The key's tile (trapezoid filling the space), view px: TL, TR, BR, BL. */
        var tile: FloatArray? = null
        /** Tile shifted by the learned aim offset, for hit-testing. */
        var hitTile: FloatArray? = null
        var labelX = cx
        var labelY = cy

        fun inTile(x: Float, y: Float): Boolean {
            val p = hitTile ?: return false
            var inside = false
            val n = p.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val xi = p[2 * i]
                val yi = p[2 * i + 1]
                val xj = p[2 * j]
                val yj = p[2 * j + 1]
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
                j = i
            }
            return inside
        }

        /** Touch point -> (along-row, across-row) coordinates relative to the hit centre, following the curve. */
        fun curved(x: Float, y: Float): FloatArray {
            val dx = x - hitCx
            val dy = y - hitCy
            val lx = dx * c + dy * s
            val ly = -dx * s + dy * c
            val k = kappa
            if (abs(k) < 1e-5f) return floatArrayOf(lx, ly)
            val r = 1f / k
            val sg = sign(r)
            val ddy = ly - r
            val dist = hypot(lx, ddy)
            return floatArrayOf(r * atan2(lx * sg, -ddy * sg), r - sg * dist)
        }

        /** Normalised squared distance (1 = on the key's edge). */
        fun norm2(x: Float, y: Float): Float {
            val p = curved(x, y)
            val nx = p[0] / (w / 2)
            val ny = p[1] / (h / 2)
            return nx * nx + ny * ny
        }

        /** Point at (along s, across v) in the key's local frame. */
        fun localPoint(s: Float, v: Float, out: FloatArray) {
            val k = kappa
            if (abs(k) < 1e-5f) {
                out[0] = s; out[1] = v
                return
            }
            val f = 1f - k * v
            out[0] = f / k * sin(k * s)
            out[1] = (1f - f * cos(k * s)) / k
        }

        /** Same point in view coordinates. */
        fun viewPoint(along: Float, across: Float, out: FloatArray) {
            localPoint(along, across, out)
            val lx = out[0]
            val ly = out[1]
            out[0] = cx + lx * c - ly * s
            out[1] = cy + lx * s + ly * c
        }
    }

    class Touch(val x: Float, val y: Float, val major: Float, val orientation: Float, val eventTime: Long)

    // ------------------------------------------------------------------ state from the IME

    private var placed: Array<Placed> = emptyArray()
    private var caps: Map<String, KeyCap> = emptyMap()
    private var hitOffsets: Map<String, DoubleArray> = emptyMap()
    private var cellsMm: Map<String, DoubleArray> = emptyMap()
    private var display: DisplayMm? = null
    private var topEdgeMm = 40.0
    private var assumedGapMm = 0f
    var mode: Mode = Mode.FULL; private set
    var theme: KbTheme = KbTheme.from(context, Prefs(context)); private set

    var shift = ShiftState.OFF
        set(v) { field = v; invalidate() }
    var enterLabel = "↵"
        set(v) { field = v; invalidate() }
    var micState = MicState.IDLE
        set(v) { field = v; layoutStrip(); rebuildShape(); invalidate() }
    var showPopup = true
    var showHints = true
    var shaped = true
        set(v) { field = v; rebuildShape(); invalidate() }
    /** When a panel (emoji, clipboard) covers the keys. */
    var keysHidden = false
        set(v) { field = v; cancelAllPointers(); layoutSideButtons(); rebuildShape(); invalidate() }
    var letterModel: LetterModel? = null
    var smartTouch = true
    var lettersPage = true

    // strip content
    private var suggestions: List<String> = emptyList()
    private var suggestionBold = -1
    private var notice: String? = null
    private var dictText: String? = null
    private var level = 0f
    private val levels = FloatArray(16)
    private var levelHead = 0
    private var calibrated = true

    // ------------------------------------------------------------------ geometry

    val keys = ArrayList<RKey>()
    val stripH = dp(46f)
    private val padTop = dp(8f)
    private val loc = IntArray(2)
    private var navInsetPx = 0
    private val stripRects = HashMap<StripAction, RectF>()
    private val leftPill = RectF()
    private val rightPill = RectF()
    private val centerPill = RectF()
    private val suggestionRects = ArrayList<RectF>()
    private val sideButtons = HashMap<StripAction, RectF>()
    private val shapePath = Path()
    private val pt = FloatArray(2)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val rect = RectF()

    private val mainHandler = Handler(Looper.getMainLooper())

    init {
        isHapticFeedbackEnabled = true
        shapePaint.style = Paint.Style.FILL
        shapePaint.pathEffect = CornerPathEffect(dp(16f))
        keyPaint.style = Paint.Style.FILL
    }

    fun dp(v: Float): Float = v * resources.displayMetrics.density

    fun setLayout(placed: Array<Placed>, caps: Map<String, KeyCap>, hitOffsets: Map<String, DoubleArray>,
                  display: DisplayMm, topEdgeMm: Double, gapMm: Float, mode: Mode, theme: KbTheme, calibrated: Boolean,
                  cells: Map<String, DoubleArray> = emptyMap()) {
        this.placed = placed
        this.cellsMm = cells
        this.caps = caps
        this.hitOffsets = hitOffsets
        this.display = display
        this.topEdgeMm = topEdgeMm
        this.assumedGapMm = gapMm
        this.mode = mode
        this.theme = theme
        this.calibrated = calibrated
        cancelAllPointers()
        requestLayout()
        rebuild()
        invalidate()
    }

    fun setCaps(caps: Map<String, KeyCap>) {
        this.caps = caps
        rebuild()
        invalidate()
    }

    fun setSuggestions(list: List<String>, bold: Int) {
        suggestions = list
        suggestionBold = bold
        layoutCenterPill()
        invalidate()
    }

    fun setNotice(text: String?) {
        notice = text
        layoutCenterPill()
        invalidate()
    }

    fun setDictation(textLine: String?, lvl: Float) {
        dictText = textLine
        level = lvl
        levels[levelHead] = lvl
        levelHead = (levelHead + 1) % levels.size
        layoutCenterPill()
        invalidate()
    }

    // ------------------------------------------------------------------ measure / layout

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val nav = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
        if (nav != navInsetPx) {
            navInsetPx = nav
            post { reportGeometry() }
        }
        return super.onApplyWindowInsets(insets)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val d = display
        val keysH = if (d != null) ((topEdgeMm - assumedGapMm) * d.pxPerMmY).toFloat() else dp(220f)
        val h = (stripH + padTop + max(dp(120f), keysH)).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        rebuild()
        post { reportGeometry() }
    }

    private fun reportGeometry() {
        val d = display ?: return
        if (!isAttachedToWindow || height == 0) return
        getLocationOnScreen(loc)
        val gapPx = d.heightPx - (loc[1] + height)
        val gapMm = max(0f, gapPx / d.pxPerMmY)
        listener.onGeometryChanged(gapMm, navInsetPx / d.pxPerMmY)
        rebuild()
        invalidate()
    }

    /** Touch point in display millimetres (x, y-up). */
    fun toMm(x: Float, y: Float): DoubleArray {
        val d = display ?: return doubleArrayOf(0.0, 0.0)
        return doubleArrayOf((x + loc[0]) / d.pxPerMmX.toDouble(), assumedGapMm + (height - y) / d.pxPerMmY.toDouble())
    }

    private fun rebuild() {
        keys.clear()
        val d = display ?: return
        if (height == 0) return
        getLocationOnScreen(loc)
        for (q in placed) {
            val cap = caps[q.slot] ?: continue
            val cx = (q.x * d.pxPerMmX - loc[0]).toFloat()
            val cy = (height - (q.y - assumedGapMm) * d.pxPerMmY).toFloat()
            val off = hitOffsets[q.slot]
            val hx = if (off != null) cx + (off[0] * d.pxPerMmX).toFloat() else cx
            val hy = if (off != null) cy - (off[1] * d.pxPerMmY).toFloat() else cy
            val group = if (mode == Mode.SPLIT) q.cluster else 0
            keys.add(RKey(q.slot, cap, cx, cy, (q.w * d.pxPerMmX).toFloat(), (q.h * d.pxPerMmY).toFloat(),
                (-Math.toDegrees(q.rot)).toFloat(), hx, hy, group, q.row, q.gx))
        }
        buildTiles(d)
        layoutStrip()
        layoutSideButtons()
        rebuildShape()
    }

    private fun buildTiles(d: DisplayMm) {
        val gap = dp(2.6f) / d.pxPerMmX.toDouble() // visual gap between tiles, in mm
        for (k in keys) {
            val cell = cellsMm[k.slot]
            if (cell == null) {
                buildOutline(k)
                continue
            }
            val inset = com.garrietta.crescent.core.KeyCells.inset(cell, gap)
            val n = inset.size / 2
            val px = FloatArray(inset.size)
            for (i in 0 until n) {
                px[2 * i] = (inset[2 * i] * d.pxPerMmX - loc[0]).toFloat()
                px[2 * i + 1] = (height - (inset[2 * i + 1] - assumedGapMm) * d.pxPerMmY).toFloat()
            }
            k.tile = px
            val off = hitOffsets[k.slot]
            val dx = if (off != null) (off[0] * d.pxPerMmX).toFloat() else 0f
            val dy = if (off != null) -(off[1] * d.pxPerMmY).toFloat() else 0f
            val full = FloatArray(cell.size)
            for (i in 0 until n) {
                full[2 * i] = (cell[2 * i] * d.pxPerMmX - loc[0]).toFloat() + dx
                full[2 * i + 1] = (height - (cell[2 * i + 1] - assumedGapMm) * d.pxPerMmY).toFloat() + dy
            }
            k.hitTile = full
            var sx = 0f
            var sy = 0f
            for (i in 0 until n) {
                sx += px[2 * i]
                sy += px[2 * i + 1]
            }
            k.labelX = sx / n
            k.labelY = sy / n
            // path in the key's rotated frame, centred on its label point
            val p = k.outline
            p.reset()
            for (i in 0 until n) {
                val ox = px[2 * i] - k.labelX
                val oy = px[2 * i + 1] - k.labelY
                val lx = ox * k.c + oy * k.s
                val ly = -ox * k.s + oy * k.c
                if (i == 0) p.moveTo(lx, ly) else p.lineTo(lx, ly)
            }
            p.close()
        }
    }

    private fun rowsOf(): Map<Pair<Int, Int>, List<RKey>> =
        keys.groupBy { Pair(it.group, it.row) }.mapValues { e -> e.value.sortedBy { it.gx } }

    /** Curvature of each row from how key angles change along it. */
    private fun computeCurvature() {
        val rows = rowsOf()
        val rowK = HashMap<Pair<Int, Int>, Float>()
        for ((key, row) in rows) {
            if (row.size < 2) continue
            var num = 0f
            var den = 0f
            for (i in 1 until row.size) {
                val a = row[i - 1]
                val b = row[i]
                num += Math.toRadians((b.rotDeg - a.rotDeg).toDouble()).toFloat()
                den += hypot(b.cx - a.cx, b.cy - a.cy)
            }
            if (den > 0) rowK[key] = num / den
        }
        for ((key, row) in rows) {
            var k = rowK[key] ?: rowK[Pair(key.first, key.second - 1)] ?: 0f
            val hMin = row.minOf { it.h }
            val limit = 1f / max(1f, hMin * 3.5f)
            k = k.coerceIn(-limit, limit)
            for (r in row) r.kappa = k
        }
    }

    private fun buildOutline(k: RKey) {
        val gx = min(dp(3.2f), k.w * 0.07f)
        val gy = min(dp(3.6f), k.h * 0.08f)
        val hw = k.w / 2 - gx
        val hh = k.h / 2 - gy
        val p = k.outline
        p.reset()
        val n = 8
        for (i in 0..n) {
            k.localPoint(-hw + 2 * hw * i / n, -hh, pt)
            if (i == 0) p.moveTo(pt[0], pt[1]) else p.lineTo(pt[0], pt[1])
        }
        for (i in 0..n) {
            k.localPoint(hw - 2 * hw * i / n, hh, pt)
            p.lineTo(pt[0], pt[1])
        }
        p.close()
    }

    private fun layoutStrip() {
        stripRects.clear()
        val w = width.toFloat()
        if (w <= 0f) return
        val b = stripH
        val m = dp(4f)
        val bw = b * 1.05f
        stripRects[StripAction.MODE] = RectF(m, m, m + bw, b - m)
        stripRects[StripAction.CLIPBOARD] = RectF(m + bw, m, m + 2 * bw, b - m)
        leftPill.set(m, m, m + 2 * bw, b - m)
        if (micState == MicState.LISTENING || micState == MicState.WORKING) {
            stripRects[StripAction.DICT_DONE] = RectF(w - m - bw, m, w - m, b - m)
            stripRects[StripAction.DICT_CANCEL] = RectF(w - m - 2 * bw, m, w - m - bw, b - m)
            rightPill.set(w - m - 2 * bw, m, w - m, b - m)
        } else {
            stripRects[StripAction.HIDE] = RectF(w - m - bw, m, w - m, b - m)
            stripRects[StripAction.SETTINGS] = RectF(w - m - 2 * bw, m, w - m - bw, b - m)
            stripRects[StripAction.MIC] = RectF(w - m - 3 * bw, m, w - m - 2 * bw, b - m)
            rightPill.set(w - m - 3 * bw, m, w - m, b - m)
        }
        layoutCenterPill()
    }

    private fun centerContent(): Int = when {
        micState == MicState.LISTENING || micState == MicState.WORKING || dictText != null -> 1
        notice != null -> 2
        suggestions.isNotEmpty() -> 3
        !calibrated -> 4
        else -> 0
    }

    private fun layoutCenterPill() {
        suggestionRects.clear()
        val l = leftPill.right + dp(8f)
        val r = rightPill.left - dp(8f)
        if (r <= l) {
            centerPill.setEmpty()
            return
        }
        val m = dp(4f)
        when (centerContent()) {
            0 -> centerPill.setEmpty()
            3 -> {
                text.textSize = dp(16f)
                val padX = dp(18f)
                val widths = suggestions.map { min(text.measureText(it) + 2 * padX, (r - l) / 3f) }
                val total = widths.sum()
                var x = max(l, (l + r) / 2 - min(total, r - l) / 2)
                centerPill.set(x, m, min(r, x + total), stripH - m)
                for (wd in widths) {
                    suggestionRects.add(RectF(x, m, x + wd, stripH - m))
                    x += wd
                }
            }
            else -> centerPill.set(l, m, r, stripH - m)
        }
    }

    private fun layoutSideButtons() {
        sideButtons.clear()
        if (keys.isEmpty() || (mode != Mode.ONE_LEFT && mode != Mode.ONE_RIGHT) || keysHidden) return
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        for (k in keys) {
            minX = min(minX, k.cx - k.w / 2)
            maxX = max(maxX, k.cx + k.w / 2)
        }
        val free = if (mode == Mode.ONE_RIGHT) minX else width - maxX
        val size = dp(52f)
        if (free < size + dp(16f)) return
        val cx = if (mode == Mode.ONE_RIGHT) free / 2 else maxX + free / 2
        val mid = stripH + padTop + (height - stripH - padTop) / 2f
        sideButtons[StripAction.SWAP_SIDE] = RectF(cx - size / 2, mid - size - dp(8f), cx + size / 2, mid - dp(8f))
        sideButtons[StripAction.TWO_THUMBS] = RectF(cx - size / 2, mid + dp(8f), cx + size / 2, mid + size + dp(8f))
    }

    /**
     * Background: one solid shape per thumb cluster. Its top follows the top row,
     * its inner side follows the innermost keys, and it runs down to the bottom
     * (the navigation bar) and out to the screen edge on the outer side. The
     * toolbar pills join it. Everything else stays transparent.
     */
    private fun rebuildShape() {
        shapePath.reset()
        if (width == 0 || height == 0) return
        if (!shaped || keysHidden || keys.isEmpty()) {
            val r = dp(22f)
            shapePath.addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat() + r), r, r, Path.Direction.CW)
            return
        }
        val pad = dp(6f).toDouble()
        val h = height.toFloat()
        val w = width.toFloat()
        val acc = Path()
        fun quad(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float, g: Float, i: Float) {
            val q = Path()
            q.moveTo(a, b); q.lineTo(c, d); q.lineTo(e, f); q.lineTo(g, i); q.close()
            acc.op(q, Path.Op.UNION)
        }
        for (k in keys) {
            val t = k.tile
            val poly: FloatArray = if (t != null) {
                val dbl = DoubleArray(t.size) { t[it].toDouble() }
                val out = com.garrietta.crescent.core.KeyCells.inset(dbl, -pad - dp(1.3f))
                FloatArray(out.size) { out[it].toFloat() }
            } else {
                k.viewPoint(-k.w / 2 - pad.toFloat(), -k.h / 2 - pad.toFloat(), pt); val x0 = pt[0]; val y0 = pt[1]
                k.viewPoint(k.w / 2 + pad.toFloat(), -k.h / 2 - pad.toFloat(), pt); val x1 = pt[0]; val y1 = pt[1]
                k.viewPoint(k.w / 2 + pad.toFloat(), k.h / 2 + pad.toFloat(), pt); val x2 = pt[0]; val y2 = pt[1]
                k.viewPoint(-k.w / 2 - pad.toFloat(), k.h / 2 + pad.toFloat(), pt); val x3 = pt[0]; val y3 = pt[1]
                floatArrayOf(x0, y0, x1, y1, x2, y2, x3, y3)
            }
            // the tile itself (TL, TR, BR, BL)
            quad(poly[0], poly[1], poly[2], poly[3], poly[4], poly[5], poly[6], poly[7])
            // down to the bottom of the keyboard
            quad(poly[6], poly[7], poly[4], poly[5], poly[4], h, poly[6], h)
        }
        // out to the screen edge on the outer side of each row
        val leftOuter = mode == Mode.FULL || mode == Mode.ONE_LEFT
        val rightOuter = mode == Mode.FULL || mode == Mode.ONE_RIGHT
        for ((key, row) in rowsOf()) {
            val first = row.first()
            val last = row.last()
            val toLeft = leftOuter || (mode == Mode.SPLIT && key.first == 0)
            val toRight = rightOuter || (mode == Mode.SPLIT && key.first == 1)
            if (toLeft) {
                val t = first.tile
                if (t != null) {
                    quad(0f, t[1] - pad.toFloat(), t[0], t[1] - pad.toFloat(), t[6], h, 0f, h)
                }
            }
            if (toRight) {
                val t = last.tile
                if (t != null) {
                    quad(t[2], t[3] - pad.toFloat(), w, t[3] - pad.toFloat(), w, h, t[4], h)
                }
            }
        }
        // toolbar pills, joined to the keys below them when they are close
        val pr = (stripH - dp(8f)) / 2
        for (pill in listOf(leftPill, rightPill)) {
            if (pill.isEmpty) continue
            val pp = Path()
            pp.addRoundRect(pill, pr, pr, Path.Direction.CW)
            acc.op(pp, Path.Op.UNION)
            var top = Float.MAX_VALUE
            for (k in keys) {
                val t = k.tile ?: continue
                for (i in 0 until t.size / 2) {
                    if (t[2 * i] in pill.left..pill.right) top = min(top, t[2 * i + 1])
                }
            }
            if (top < Float.MAX_VALUE && top - pill.bottom < dp(70f)) {
                val c = Path()
                c.addRect(pill.left, pill.centerY(), pill.right, top + dp(4f), Path.Direction.CW)
                acc.op(c, Path.Op.UNION)
            }
        }
        for ((_, r) in sideButtons) {
            val c = Path()
            c.addRoundRect(r, r.height() / 2, r.height() / 2, Path.Direction.CW)
            acc.op(c, Path.Op.UNION)
        }
        if (navInsetPx > 0) {
            val nb = Path()
            nb.addRect(0f, h - navInsetPx - dp(2f), w, h, Path.Direction.CW)
            acc.op(nb, Path.Op.UNION)
        }
        shapePath.set(acc)
    }

    /** Where this view should receive touches (view coordinates). Elsewhere touches go to the app. */
    fun touchRegion(): Region {
        val clip = Region(0, 0, max(1, width), max(1, height))
        if (!shaped || keysHidden) return clip
        val r = Region()
        r.setPath(shapePath, clip)
        r.op(Rect(0, 0, width, stripH.toInt()), Region.Op.UNION)
        return r
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        val t = theme
        shapePaint.color = t.panel
        canvas.drawPath(shapePath, shapePaint)
        drawStrip(canvas, t)
        if (keysHidden) return
        for (k in keys) drawKey(canvas, k, t)
        drawSideButtons(canvas, t)
        for (p in pointers.values) {
            val k = p.key ?: continue
            if (p.popup != null) drawPopup(canvas, p, t)
            else if (showPopup && k.cap.kind == KeyKind.CHAR && !p.committed) drawPreview(canvas, k, p, t)
        }
    }

    private fun keyColor(k: RKey, t: KbTheme, pressed: Boolean): Int {
        if (pressed) return t.keyPressed
        return when (k.cap.kind) {
            KeyKind.CHAR, KeyKind.SPACE -> t.key
            KeyKind.ENTER -> t.enter
            KeyKind.SHIFT -> if (shift != ShiftState.OFF) t.text else t.keyFn
            else -> t.keyFn
        }
    }

    private fun isPressed(k: RKey): Boolean {
        for (p in pointers.values) if (p.key === k) return true
        return false
    }

    private fun centredBaseline(): Float = -(text.ascent() + text.descent()) / 2

    private fun drawKey(c: Canvas, k: RKey, t: KbTheme) {
        val pressed = isPressed(k)
        c.save()
        c.translate(k.labelX, k.labelY)
        c.rotate(k.rotDeg)
        keyPaint.color = keyColor(k, t, pressed)
        keyPaint.pathEffect = CornerPathEffect(min(dp(9f), k.h * 0.22f))
        c.drawPath(k.outline, keyPaint)

        val fg = if (k.cap.kind == KeyKind.SHIFT && shift != ShiftState.OFF) t.panel else t.text
        val ih = k.h * 0.84f
        val s = min(k.w * 0.86f, ih)
        icon.color = fg
        icon.strokeWidth = max(dp(1.6f), s * 0.055f)
        when (k.cap.kind) {
            KeyKind.CHAR -> {
                val label = if (shift != ShiftState.OFF && k.cap.label.length == 1) k.cap.label.uppercase() else k.cap.label
                text.color = fg
                text.typeface = Typeface.DEFAULT
                text.textSize = ih * (if (label.length > 1) 0.34f else 0.44f)
                c.drawText(label, 0f, centredBaseline(), text)
                val hint = k.cap.hint
                if (showHints && hint != null) {
                    text.color = t.textDim
                    text.textSize = ih * 0.2f
                    c.drawText(hint, k.w * 0.3f, -k.h * 0.26f + text.textSize * 0.35f, text)
                }
            }
            KeyKind.SHIFT -> Icons.shift(c, 0f, 0f, s * 0.62f, icon, shift != ShiftState.OFF, shift == ShiftState.LOCK)
            KeyKind.DELETE -> Icons.backspace(c, 0f, 0f, s * 0.6f, icon)
            KeyKind.ENTER -> {
                if (enterLabel == "↵") Icons.enter(c, 0f, 0f, s * 0.6f, icon)
                else {
                    text.color = fg
                    text.typeface = Typeface.DEFAULT_BOLD
                    text.textSize = ih * 0.28f
                    c.drawText(enterLabel, 0f, centredBaseline(), text)
                }
            }
            KeyKind.EMOJI -> Icons.smiley(c, 0f, 0f, s * 0.56f, icon)
            KeyKind.SPACE -> {
                text.color = t.textDim
                text.typeface = Typeface.DEFAULT
                text.textSize = ih * 0.24f
                if (k.w > dp(120f)) c.drawText("Crescent", 0f, centredBaseline(), text)
            }
            KeyKind.SYMBOLS, KeyKind.SYMBOLS_MORE -> {
                text.color = fg
                text.typeface = Typeface.DEFAULT
                text.textSize = ih * 0.3f
                c.drawText(k.cap.label, 0f, centredBaseline(), text)
            }
        }
        c.restore()
    }

    private fun drawStrip(c: Canvas, t: KbTheme) {
        icon.color = t.text
        icon.strokeWidth = dp(1.8f)
        val iconS = stripH * 0.52f
        stripRects[StripAction.MODE]?.let { Icons.layout(c, it.centerX(), it.centerY() + dp(2f), iconS, icon, mode) }
        stripRects[StripAction.CLIPBOARD]?.let { Icons.clipboard(c, it.centerX(), it.centerY(), iconS * 0.9f, icon) }
        stripRects[StripAction.SETTINGS]?.let { Icons.gear(c, it.centerX(), it.centerY(), iconS * 0.9f, icon) }
        stripRects[StripAction.HIDE]?.let { Icons.chevronDown(c, it.centerX(), it.centerY(), iconS, icon) }
        stripRects[StripAction.MIC]?.let {
            paint.style = Paint.Style.FILL
            paint.color = if (micState == MicState.DISABLED) t.keyFn else t.accent
            c.drawCircle(it.centerX(), it.centerY(), stripH * 0.36f, paint)
            icon.color = t.accentText
            Icons.mic(c, it.centerX(), it.centerY(), iconS * 0.85f, icon, false)
            icon.color = t.text
        }
        stripRects[StripAction.DICT_CANCEL]?.let { Icons.close(c, it.centerX(), it.centerY(), iconS * 0.8f, icon) }
        stripRects[StripAction.DICT_DONE]?.let {
            paint.style = Paint.Style.FILL
            paint.color = t.accent
            val pulse = if (micState == MicState.LISTENING) 1f + 0.18f * level else 1f
            c.drawCircle(it.centerX(), it.centerY(), stripH * 0.36f * pulse, paint)
            icon.color = t.accentText
            Icons.check(c, it.centerX(), it.centerY(), iconS * 0.7f, icon)
            icon.color = t.text
        }

        val content = centerContent()
        if (content == 0 || centerPill.isEmpty) return
        paint.style = Paint.Style.FILL
        paint.color = t.panel
        val pr = centerPill.height() / 2
        c.drawRoundRect(centerPill, pr, pr, paint)
        text.typeface = Typeface.DEFAULT
        val cy = centerPill.centerY()
        when (content) {
            1 -> {
                val left = centerPill.left + dp(14f)
                paint.color = t.accent
                val bw = dp(3f)
                for (i in 0 until 6) {
                    val v = levels[(levelHead - 1 - i + levels.size * 2) % levels.size]
                    val h = if (micState == MicState.LISTENING) dp(4f) + v * centerPill.height() * 0.6f else dp(4f)
                    val x = left + i * (bw + dp(3f))
                    rect.set(x, cy - h / 2, x + bw, cy + h / 2)
                    c.drawRoundRect(rect, bw / 2, bw / 2, paint)
                }
                text.color = t.text
                text.textSize = dp(14.5f)
                text.textAlign = Paint.Align.LEFT
                val tx = left + 6 * (bw + dp(3f)) + dp(8f)
                val avail = centerPill.right - tx - dp(12f)
                c.drawText(ellipsizeStart(dictText ?: "", avail), tx, cy + centredBaseline(), text)
                text.textAlign = Paint.Align.CENTER
            }
            2 -> {
                text.color = t.accent
                text.textSize = dp(14f)
                c.drawText(ellipsize(notice ?: "", centerPill.width() - dp(24f)), centerPill.centerX(), cy + centredBaseline(), text)
            }
            3 -> {
                text.textSize = dp(16f)
                for (i in suggestions.indices) {
                    if (i >= suggestionRects.size) break
                    val r = suggestionRects[i]
                    text.color = t.text
                    text.typeface = if (i == suggestionBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    c.drawText(ellipsize(suggestions[i], r.width() - dp(12f)), r.centerX(), cy + centredBaseline(), text)
                    if (i > 0) {
                        paint.color = t.divider
                        c.drawRect(r.left - dp(0.5f), cy - dp(9f), r.left + dp(0.5f), cy + dp(9f), paint)
                    }
                }
                text.typeface = Typeface.DEFAULT
            }
            4 -> {
                text.color = t.textDim
                text.textSize = dp(13.5f)
                c.drawText(ellipsize("Tap to fit Crescent to your thumbs", centerPill.width() - dp(20f)),
                    centerPill.centerX(), cy + centredBaseline(), text)
            }
        }
    }

    private fun drawSideButtons(c: Canvas, t: KbTheme) {
        for ((action, r) in sideButtons) {
            paint.style = Paint.Style.FILL
            paint.color = t.keyFn
            c.drawRoundRect(r, r.height() / 2, r.height() / 2, paint)
            text.color = t.text
            text.textSize = r.height() * 0.42f
            text.typeface = Typeface.DEFAULT
            val label = if (action == StripAction.SWAP_SIDE) "⇄" else "⇔"
            c.drawText(label, r.centerX(), r.centerY() + centredBaseline(), text)
        }
    }

    private fun drawPreview(c: Canvas, k: RKey, p: Ptr, t: KbTheme) {
        val w = max(k.w * 1.2f, dp(40f))
        val h = k.h * 1.15f
        val cx = k.cx.coerceIn(w / 2, width - w / 2)
        val cy = max(h / 2, k.cy - k.h * 1.05f)
        rect.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        paint.style = Paint.Style.FILL
        paint.color = t.popup
        c.drawRoundRect(rect, dp(10f), dp(10f), paint)
        val label = when {
            p.flick && k.cap.hint != null -> k.cap.hint
            shift != ShiftState.OFF && k.cap.label.length == 1 -> k.cap.label.uppercase()
            else -> k.cap.label
        }
        text.color = t.text
        text.typeface = Typeface.DEFAULT
        text.textSize = h * 0.48f
        c.drawText(label, cx, cy + centredBaseline(), text)
    }

    private fun drawPopup(c: Canvas, p: Ptr, t: KbTheme) {
        val pop = p.popup ?: return
        paint.style = Paint.Style.FILL
        paint.color = t.popup
        c.drawRoundRect(pop.bounds, dp(12f), dp(12f), paint)
        for (i in pop.items.indices) {
            val cell = pop.cell(i)
            if (i == pop.selected) {
                paint.color = t.accent
                rect.set(cell.left + dp(3f), cell.top + dp(3f), cell.right - dp(3f), cell.bottom - dp(3f))
                c.drawRoundRect(rect, dp(9f), dp(9f), paint)
            }
            text.color = if (i == pop.selected) t.accentText else t.text
            text.textSize = cell.height() * 0.42f
            val label = if (shift != ShiftState.OFF) pop.items[i].uppercase() else pop.items[i]
            c.drawText(label, cell.centerX(), cell.centerY() + centredBaseline(), text)
        }
    }

    private fun ellipsize(s: String, w: Float): String {
        if (text.measureText(s) <= w) return s
        var e = s
        while (e.isNotEmpty() && text.measureText("$e…") > w) e = e.dropLast(1)
        return "$e…"
    }

    private fun ellipsizeStart(s: String, w: Float): String {
        if (text.measureText(s) <= w) return s
        var e = s
        while (e.isNotEmpty() && text.measureText("…$e") > w) e = e.drop(1)
        return "…$e"
    }

    // ------------------------------------------------------------------ touch

    private class Popup(val items: List<String>, val bounds: RectF, val cellW: Float) {
        var selected = 0
        fun cell(i: Int) = RectF(bounds.left + i * cellW, bounds.top, bounds.left + (i + 1) * cellW, bounds.bottom)
        fun select(x: Float) {
            selected = ((x - bounds.left) / cellW).toInt().coerceIn(0, items.size - 1)
        }
    }

    private inner class Ptr(val id: Int, val key: RKey?, val strip: StripAction?, val stripIndex: Int, val down: Touch) {
        var committed = false
        var longPressed = false
        var cursorMode = false
        var cursorAnchor = down.x
        var flick = false
        var popup: Popup? = null
        var longPress: Runnable? = null
        var repeat: Runnable? = null
    }

    private val pointers = LinkedHashMap<Int, Ptr>()

    private fun isLetterKey(k: RKey): Boolean =
        k.cap.kind == KeyKind.CHAR && k.cap.label.length == 1 && k.cap.label[0].isLetter()

    /** Geometric nearest key, measured along the curve. */
    private fun nearestKey(x: Float, y: Float): RKey? {
        for (k in keys) if (k.inTile(x, y)) return k
        var inside: RKey? = null
        var insideD = Float.MAX_VALUE
        var best: RKey? = null
        var bestD = Float.MAX_VALUE
        for (k in keys) {
            val p = k.curved(x, y)
            val nx = p[0] / (k.w / 2)
            val ny = p[1] / (k.h / 2)
            if (abs(nx) <= 1f && abs(ny) <= 1f) {
                val d = nx * nx + ny * ny
                if (d < insideD) {
                    insideD = d
                    inside = k
                }
            }
            // distance in key-heights so wide keys don't swallow their neighbours
            val ex = max(0f, abs(p[0]) - k.w / 2 + k.h / 2) / (k.h / 2)
            val dd = ex * ex + ny * ny
            if (dd < bestD) {
                bestD = dd
                best = k
            }
        }
        if (inside != null) return inside
        return if (bestD < 4.0f) best else null
    }

    /**
     * The key a tap means. Clear hits are taken as they are; taps near a border
     * between letters are settled by how likely each letter is after what was
     * just typed, weighed against how close the tap is to each key.
     */
    private fun decideKey(x: Float, y: Float): RKey? {
        val nearest = nearestKey(x, y) ?: return null
        val lm = letterModel
        if (!smartTouch || lm == null || !lettersPage || !isLetterKey(nearest) || shift == ShiftState.LOCK) return nearest
        if (nearest.norm2(x, y) < 0.36f) return nearest
        val cands = keys.filter { isLetterKey(it) && it.norm2(x, y) < 4.0f }
        if (cands.size < 2) return nearest
        val before = listener.textBeforeCursor()
        val c2 = if (before.isNotEmpty()) before[before.length - 1] else ' '
        val c1 = if (before.length >= 2) before[before.length - 2] else ' '
        val sigma2 = 0.55f * 0.55f
        val letters = CharArray(cands.size) { cands[it].cap.label[0] }
        val ll = DoubleArray(cands.size) { (-0.5 * cands[it].norm2(x, y) / sigma2).toDouble() }
        return cands[lm.choose(letters, ll, c1, c2, 0.5)]
    }

    private fun stripAt(x: Float, y: Float): Pair<StripAction, Int>? {
        for ((a, r) in sideButtons) if (r.contains(x, y)) return Pair(a, 0)
        if (y > stripH) return null
        for ((a, r) in stripRects) if (r.contains(x, y)) return Pair(a, 0)
        when (centerContent()) {
            2 -> if (centerPill.contains(x, y)) return Pair(StripAction.NOTICE, 0)
            3 -> for (i in suggestionRects.indices) {
                if (i < suggestions.size && suggestionRects[i].contains(x, y)) return Pair(StripAction.SUGGESTION, i)
            }
            4 -> if (centerPill.contains(x, y)) return Pair(StripAction.CALIBRATE, 0)
        }
        return null
    }

    private fun touchOf(e: MotionEvent, idx: Int): Touch =
        Touch(e.getX(idx), e.getY(idx), e.getTouchMajor(idx), e.getOrientation(idx), e.eventTime)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = e.actionIndex
                val id = e.getPointerId(idx)
                val t = touchOf(e, idx)
                // roll-over: a new thumb landing commits the previous letter right away
                for (p in pointers.values) {
                    val k = p.key ?: continue
                    if (k.cap.kind == KeyKind.CHAR && !p.committed && p.popup == null && !p.longPressed) commitChar(p)
                }
                val s = stripAt(t.x, t.y)
                if (s != null) {
                    pointers[id] = Ptr(id, null, s.first, s.second, t)
                    if (s.first == StripAction.MIC) listener.onMicDown()
                    return true
                }
                if (keysHidden) return true
                val k = decideKey(t.x, t.y) ?: return true
                val p = Ptr(id, k, null, 0, t)
                pointers[id] = p
                listener.onKeyDown(k)
                when (k.cap.kind) {
                    KeyKind.DELETE -> {
                        listener.onDelete(t, false)
                        val r = object : Runnable {
                            var count = 0
                            override fun run() {
                                listener.onDelete(null, true)
                                count++
                                mainHandler.postDelayed(this, if (count > 12) 35L else 60L)
                            }
                        }
                        p.repeat = r
                        mainHandler.postDelayed(r, 420L)
                    }
                    KeyKind.CHAR -> if (k.cap.alts.isNotEmpty()) {
                        val r = Runnable { openPopup(p) }
                        p.longPress = r
                        mainHandler.postDelayed(r, 330L)
                    }
                    KeyKind.SPACE -> {
                        val r = Runnable {
                            if (!p.cursorMode) {
                                p.longPressed = true
                                listener.onSpaceLongPress()
                            }
                        }
                        p.longPress = r
                        mainHandler.postDelayed(r, 550L)
                    }
                    else -> {}
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val p = pointers[e.getPointerId(i)] ?: continue
                    val k = p.key ?: continue
                    val x = e.getX(i)
                    val y = e.getY(i)
                    val pop = p.popup
                    if (pop != null) {
                        pop.select(x)
                        invalidate()
                        continue
                    }
                    when (k.cap.kind) {
                        KeyKind.SPACE -> {
                            val stepPx = dp(11f)
                            if (!p.cursorMode && abs(x - p.down.x) > dp(30f)) {
                                p.cursorMode = true
                                p.cursorAnchor = x
                                p.longPress?.let { mainHandler.removeCallbacks(it) }
                            }
                            if (p.cursorMode) {
                                val steps = ((x - p.cursorAnchor) / stepPx).toInt()
                                if (steps != 0) {
                                    listener.onCursor(steps)
                                    p.cursorAnchor += steps * stepPx
                                }
                            }
                        }
                        KeyKind.CHAR -> {
                            val l0 = k.curved(p.down.x, p.down.y)
                            val l1 = k.curved(x, y)
                            val dy = l1[1] - l0[1]
                            val dx = l1[0] - l0[0]
                            val wasFlick = p.flick
                            p.flick = k.cap.hint != null && dy > k.h * 0.42f && abs(dx) < k.w * 0.8f
                            if (p.flick) p.longPress?.let { mainHandler.removeCallbacks(it) }
                            if (wasFlick != p.flick) invalidate()
                        }
                        else -> {}
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val idx = e.actionIndex
                val id = e.getPointerId(idx)
                val p = pointers.remove(id) ?: return true
                finishPointer(p, e.getX(idx), e.getY(idx))
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> cancelAllPointers()
        }
        return true
    }

    private fun finishPointer(p: Ptr, x: Float, y: Float) {
        p.longPress?.let { mainHandler.removeCallbacks(it) }
        p.repeat?.let { mainHandler.removeCallbacks(it) }
        val s = p.strip
        if (s != null) {
            if (s == StripAction.MIC) {
                listener.onMicUp(SystemClock.uptimeMillis() - p.down.eventTime)
                return
            }
            val again = stripAt(x, y)
            if (again != null && again.first == s && again.second == p.stripIndex) listener.onStrip(s, p.stripIndex)
            return
        }
        val k = p.key ?: return
        when (k.cap.kind) {
            KeyKind.CHAR -> {
                if (p.committed) return
                val pop = p.popup
                if (pop != null) listener.onAltCommit(k, pop.items[pop.selected], p.down)
                else if (p.flick && k.cap.hint != null) listener.onAltCommit(k, k.cap.hint, p.down)
                else commitChar(p)
            }
            KeyKind.SPACE -> if (!p.cursorMode && !p.longPressed) listener.onKeyCommit(k, p.down)
            KeyKind.DELETE -> {}
            else -> listener.onKeyCommit(k, p.down)
        }
    }

    private fun commitChar(p: Ptr) {
        val k = p.key ?: return
        p.committed = true
        p.longPress?.let { mainHandler.removeCallbacks(it) }
        listener.onKeyCommit(k, p.down)
    }

    private fun openPopup(p: Ptr) {
        val k = p.key ?: return
        if (p.committed || p.flick) return
        val items = k.cap.alts
        if (items.isEmpty()) return
        p.longPressed = true
        val cellW = max(dp(38f), k.w * 0.9f)
        val cellH = max(dp(46f), k.h * 0.95f)
        val totalW = cellW * items.size
        val left = (k.cx - cellW / 2).coerceIn(dp(4f), max(dp(4f), width - totalW - dp(4f)))
        val top = max(dp(2f), k.cy - k.h / 2 - cellH - dp(6f))
        val pop = Popup(items, RectF(left, top, left + totalW, top + cellH), cellW)
        pop.select(p.down.x)
        p.popup = pop
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    fun cancelAllPointers() {
        for (p in pointers.values) {
            p.longPress?.let { mainHandler.removeCallbacks(it) }
            p.repeat?.let { mainHandler.removeCallbacks(it) }
        }
        pointers.clear()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        cancelAllPointers()
        super.onDetachedFromWindow()
    }
}
