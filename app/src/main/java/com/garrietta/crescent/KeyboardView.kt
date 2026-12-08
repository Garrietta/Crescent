package com.garrietta.crescent

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws the fitted layout and turns touches into key events.
 *
 * Keys come from the solver in display millimetres (y up). This view converts
 * them to its own pixels using its real position on screen, so a key lands
 * exactly where the thumb calibration measured it.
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
    }

    enum class StripAction { MODE, SUGGESTION, SETTINGS, HIDE, DICT_CANCEL, DICT_DONE, NOTICE, CALIBRATE, SWAP_SIDE, TWO_THUMBS }
    enum class ShiftState { OFF, ON, LOCK }
    enum class MicState { IDLE, LISTENING, WORKING, DISABLED }

    class RKey(
        val slot: String,
        val cap: KeyCap,
        val cx: Float, val cy: Float,
        val w: Float, val h: Float,
        val rotDeg: Float,
        val hitCx: Float, val hitCy: Float,
    ) {
        private val rad = Math.toRadians(rotDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()

        /** Touch point in the key's own (unrotated) frame, relative to its hit centre. */
        fun local(x: Float, y: Float): FloatArray {
            val dx = x - hitCx
            val dy = y - hitCy
            return floatArrayOf(dx * c + dy * s, -dx * s + dy * c)
        }
    }

    class Touch(val x: Float, val y: Float, val major: Float, val orientation: Float, val eventTime: Long)

    // ------------------------------------------------------------------ state from the IME

    private var placed: Array<Placed> = emptyArray()
    private var caps: Map<String, KeyCap> = emptyMap()
    private var hitOffsets: Map<String, DoubleArray> = emptyMap()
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
        set(v) { field = v; invalidate() }
    var showPopup = true
    var showHints = true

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
    private val stripH = dp(44f)
    private val padTop = dp(6f)
    private val loc = IntArray(2)
    private var navInsetPx = 0
    private val stripRects = HashMap<StripAction, RectF>()
    private val suggestionRects = ArrayList<RectF>()
    private val sideButtons = HashMap<StripAction, RectF>()
    private var noticeRect = RectF()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val rect = RectF()
    private val panelPath = Path()

    private val mainHandler = Handler(Looper.getMainLooper())

    init {
        isHapticFeedbackEnabled = true
    }

    fun dp(v: Float): Float = v * resources.displayMetrics.density

    /** Installs a new layout (positions in mm) and its key caps. */
    fun setLayout(placed: Array<Placed>, caps: Map<String, KeyCap>, hitOffsets: Map<String, DoubleArray>,
                  display: DisplayMm, topEdgeMm: Double, gapMm: Float, mode: Mode, theme: KbTheme, calibrated: Boolean) {
        this.placed = placed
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
        invalidate()
    }

    fun setNotice(text: String?) {
        notice = text
        invalidate()
    }

    fun setDictation(textLine: String?, lvl: Float) {
        dictText = textLine
        level = lvl
        levels[levelHead] = lvl
        levelHead = (levelHead + 1) % levels.size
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

    private fun mmToX(x: Double, d: DisplayMm): Float = (x * d.pxPerMmX - loc[0]).toFloat()
    private fun mmToY(y: Double, d: DisplayMm): Float = (height - (y - assumedGapMm) * d.pxPerMmY).toFloat()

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
            val cx = mmToX(q.x, d)
            val cy = mmToY(q.y, d)
            val off = hitOffsets[q.slot]
            val hx = if (off != null) cx + (off[0] * d.pxPerMmX).toFloat() else cx
            val hy = if (off != null) cy - (off[1] * d.pxPerMmY).toFloat() else cy
            keys.add(RKey(q.slot, cap, cx, cy, (q.w * d.pxPerMmX).toFloat(), (q.h * d.pxPerMmY).toFloat(),
                (-Math.toDegrees(q.rot)).toFloat(), hx, hy))
        }
        layoutStrip()
        layoutSideButtons()
    }

    private fun layoutStrip() {
        stripRects.clear()
        suggestionRects.clear()
        val w = width.toFloat()
        val b = stripH
        stripRects[StripAction.MODE] = RectF(0f, 0f, b * 1.15f, b)
        if (micState == MicState.LISTENING || micState == MicState.WORKING) {
            stripRects[StripAction.DICT_DONE] = RectF(w - b * 1.15f, 0f, w, b)
            stripRects[StripAction.DICT_CANCEL] = RectF(w - b * 2.3f, 0f, w - b * 1.15f, b)
        } else {
            stripRects[StripAction.HIDE] = RectF(w - b * 1.15f, 0f, w, b)
            stripRects[StripAction.SETTINGS] = RectF(w - b * 2.3f, 0f, w - b * 1.15f, b)
        }
        val l = b * 1.15f
        val r = w - b * 2.3f
        noticeRect = RectF(l, 0f, r, b)
        val n = 3
        val cw = (r - l) / n
        for (i in 0 until n) suggestionRects.add(RectF(l + i * cw, 0f, l + (i + 1) * cw, b))
    }

    private fun layoutSideButtons() {
        sideButtons.clear()
        if (keys.isEmpty() || (mode != Mode.ONE_LEFT && mode != Mode.ONE_RIGHT)) return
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

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        val t = theme
        // panel
        val r = dp(22f)
        panelPath.reset()
        rect.set(0f, 0f, width.toFloat(), height.toFloat() + r)
        panelPath.addRoundRect(rect, r, r, Path.Direction.CW)
        paint.style = Paint.Style.FILL
        paint.color = t.panel
        canvas.drawPath(panelPath, paint)

        drawStrip(canvas, t)
        for (k in keys) drawKey(canvas, k, t)
        drawSideButtons(canvas, t)
        // pressed previews & popups on top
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
            KeyKind.MIC -> if (micState == MicState.DISABLED) t.keyFn else t.accent
            KeyKind.SHIFT -> if (shift != ShiftState.OFF) t.text else t.keyFn
            else -> t.keyFn
        }
    }

    private fun isPressed(k: RKey): Boolean {
        for (p in pointers.values) if (p.key === k) return true
        return false
    }

    private fun drawKey(c: Canvas, k: RKey, t: KbTheme) {
        val pressed = isPressed(k)
        c.save()
        c.translate(k.cx, k.cy)
        c.rotate(k.rotDeg)
        val gx = min(dp(3.2f), k.w * 0.07f)
        val gy = min(dp(3.6f), k.h * 0.08f)
        rect.set(-k.w / 2 + gx, -k.h / 2 + gy, k.w / 2 - gx, k.h / 2 - gy)
        val rr = min(dp(9f), rect.height() * 0.24f)
        paint.style = Paint.Style.FILL
        paint.color = keyColor(k, t, pressed)
        c.drawRoundRect(rect, rr, rr, paint)

        val fg = when {
            k.cap.kind == KeyKind.MIC && micState != MicState.DISABLED -> t.accentText
            k.cap.kind == KeyKind.SHIFT && shift != ShiftState.OFF -> t.panel
            else -> t.text
        }
        val s = min(rect.width(), rect.height())
        icon.color = fg
        icon.strokeWidth = max(dp(1.6f), s * 0.055f)
        when (k.cap.kind) {
            KeyKind.CHAR -> {
                val label = if (shift != ShiftState.OFF && k.cap.label.length == 1) k.cap.label.uppercase() else k.cap.label
                text.color = fg
                text.typeface = Typeface.DEFAULT
                text.textSize = rect.height() * (if (label.length > 1) 0.34f else 0.44f)
                c.drawText(label, 0f, -(text.ascent() + text.descent()) / 2, text)
                val hint = k.cap.hint
                if (showHints && hint != null) {
                    text.color = t.textDim
                    text.textSize = rect.height() * 0.2f
                    c.drawText(hint, rect.right - rect.width() * 0.2f, rect.top + rect.height() * 0.27f, text)
                }
            }
            KeyKind.SHIFT -> Icons.shift(c, 0f, 0f, s * 0.62f, icon, shift != ShiftState.OFF, shift == ShiftState.LOCK)
            KeyKind.DELETE -> Icons.backspace(c, 0f, 0f, s * 0.6f, icon)
            KeyKind.ENTER -> {
                if (enterLabel == "↵") Icons.enter(c, 0f, 0f, s * 0.6f, icon)
                else {
                    text.color = fg
                    text.typeface = Typeface.DEFAULT_BOLD
                    text.textSize = rect.height() * 0.28f
                    c.drawText(enterLabel, 0f, -(text.ascent() + text.descent()) / 2, text)
                }
            }
            KeyKind.MIC -> {
                if (micState == MicState.LISTENING) {
                    paint.color = 0x33FFFFFF
                    c.drawCircle(0f, 0f, s * (0.32f + 0.25f * level), paint)
                }
                Icons.mic(c, 0f, 0f, s * 0.6f, icon, micState == MicState.LISTENING)
            }
            KeyKind.SPACE -> {
                text.color = t.textDim
                text.typeface = Typeface.DEFAULT
                text.textSize = rect.height() * 0.24f
                if (k.w > dp(120f)) c.drawText("Crescent", 0f, -(text.ascent() + text.descent()) / 2, text)
            }
            KeyKind.SYMBOLS, KeyKind.SYMBOLS_MORE -> {
                text.color = fg
                text.typeface = Typeface.DEFAULT
                text.textSize = rect.height() * 0.3f
                c.drawText(k.cap.label, 0f, -(text.ascent() + text.descent()) / 2, text)
            }
        }
        c.restore()
    }

    private fun drawStrip(c: Canvas, t: KbTheme) {
        icon.color = t.text
        icon.strokeWidth = dp(1.8f)
        val iconS = stripH * 0.55f
        stripRects[StripAction.MODE]?.let { Icons.layout(c, it.centerX(), it.centerY() + dp(2f), iconS, icon, mode) }
        stripRects[StripAction.SETTINGS]?.let { Icons.gear(c, it.centerX(), it.centerY(), iconS * 0.9f, icon) }
        stripRects[StripAction.HIDE]?.let { Icons.chevronDown(c, it.centerX(), it.centerY(), iconS, icon) }
        stripRects[StripAction.DICT_CANCEL]?.let { Icons.close(c, it.centerX(), it.centerY(), iconS * 0.8f, icon) }
        stripRects[StripAction.DICT_DONE]?.let {
            paint.style = Paint.Style.FILL
            paint.color = t.accent
            c.drawCircle(it.centerX(), it.centerY(), stripH * 0.34f, paint)
            icon.color = t.accentText
            Icons.check(c, it.centerX(), it.centerY(), iconS * 0.7f, icon)
            icon.color = t.text
        }

        val dt = dictText
        val nt = notice
        text.typeface = Typeface.DEFAULT
        if (micState == MicState.LISTENING || micState == MicState.WORKING || dt != null) {
            // level meter + status / live transcript
            val left = noticeRect.left + dp(8f)
            paint.style = Paint.Style.FILL
            paint.color = t.accent
            val bw = dp(3f)
            for (i in 0 until 6) {
                val v = levels[(levelHead - 1 - i + levels.size * 2) % levels.size]
                val h = if (micState == MicState.LISTENING) dp(4f) + v * stripH * 0.55f else dp(4f)
                val x = left + i * (bw + dp(3f))
                rect.set(x, stripH / 2 - h / 2, x + bw, stripH / 2 + h / 2)
                c.drawRoundRect(rect, bw / 2, bw / 2, paint)
            }
            text.color = t.text
            text.textSize = dp(14.5f)
            text.textAlign = Paint.Align.LEFT
            val tx = left + 6 * (bw + dp(3f)) + dp(8f)
            val avail = noticeRect.right - tx - dp(4f)
            c.drawText(ellipsizeStart(dt ?: "", avail), tx, stripH / 2 - (text.ascent() + text.descent()) / 2, text)
            text.textAlign = Paint.Align.CENTER
        } else if (nt != null) {
            text.color = t.accent
            text.textSize = dp(14f)
            c.drawText(ellipsize(nt, noticeRect.width() - dp(12f)), noticeRect.centerX(), stripH / 2 - (text.ascent() + text.descent()) / 2, text)
        } else if (suggestions.isNotEmpty()) {
            text.textSize = dp(16f)
            for (i in suggestions.indices) {
                if (i >= suggestionRects.size) break
                val r = suggestionRects[i]
                text.color = t.text
                text.typeface = if (i == suggestionBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                c.drawText(ellipsize(suggestions[i], r.width() - dp(10f)), r.centerX(), stripH / 2 - (text.ascent() + text.descent()) / 2, text)
                if (i > 0) {
                    paint.color = t.divider
                    paint.style = Paint.Style.FILL
                    c.drawRect(r.left - dp(0.5f), stripH * 0.3f, r.left + dp(0.5f), stripH * 0.7f, paint)
                }
            }
            text.typeface = Typeface.DEFAULT
        } else if (!calibrated) {
            text.color = t.textDim
            text.textSize = dp(13.5f)
            c.drawText("Tap to fit Crescent to your thumbs", noticeRect.centerX(), stripH / 2 - (text.ascent() + text.descent()) / 2, text)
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
            c.drawText(label, r.centerX(), r.centerY() - (text.ascent() + text.descent()) / 2, text)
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
        c.drawText(label, cx, cy - (text.ascent() + text.descent()) / 2, text)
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
            c.drawText(label, cell.centerX(), cell.centerY() - (text.ascent() + text.descent()) / 2, text)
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

    private inner class Ptr(
        val id: Int,
        val key: RKey?,
        val strip: StripAction?,
        val stripIndex: Int,
        val down: Touch,
    ) {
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

    private fun findKey(x: Float, y: Float): RKey? {
        var best: RKey? = null
        var bestD = Float.MAX_VALUE
        var inside: RKey? = null
        var insideD = Float.MAX_VALUE
        for (k in keys) {
            val l = k.local(x, y)
            val nx = l[0] / (k.w / 2)
            val ny = l[1] / (k.h / 2)
            val d = nx * nx + ny * ny
            if (abs(nx) <= 1f && abs(ny) <= 1f && d < insideD) {
                inside = k
                insideD = d
            }
            // distance measured in key-heights so wide keys do not swallow their neighbours
            val ex = max(0f, abs(l[0]) - k.w / 2 + k.h / 2) / (k.h / 2)
            val dd = ex * ex + ny * ny
            if (dd < bestD) {
                bestD = dd
                best = k
            }
        }
        if (inside != null) return inside
        return if (bestD < 4.0f) best else null
    }

    private fun stripAt(x: Float, y: Float): Pair<StripAction, Int>? {
        for ((a, r) in sideButtons) if (r.contains(x, y)) return Pair(a, 0)
        if (y > stripH) return null
        for ((a, r) in stripRects) if (r.contains(x, y)) return Pair(a, 0)
        if (micState == MicState.IDLE || micState == MicState.DISABLED) {
            if (notice != null && noticeRect.contains(x, y)) return Pair(StripAction.NOTICE, 0)
            if (suggestions.isNotEmpty()) {
                for (i in suggestionRects.indices) if (i < suggestions.size && suggestionRects[i].contains(x, y)) return Pair(StripAction.SUGGESTION, i)
            } else if (!calibrated && noticeRect.contains(x, y)) return Pair(StripAction.CALIBRATE, 0)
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
                    if (k.cap.kind == KeyKind.CHAR && !p.committed && p.popup == null && !p.longPressed) {
                        commitChar(p)
                    }
                }
                val s = stripAt(t.x, t.y)
                if (s != null) {
                    pointers[id] = Ptr(id, null, s.first, s.second, t)
                    return true
                }
                val k = findKey(t.x, t.y) ?: return true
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
                    KeyKind.MIC -> listener.onMicDown()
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
                            if (!p.cursorMode && abs(x - p.down.x) > dp(18f)) {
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
                            val l0 = k.local(p.down.x, p.down.y)
                            val l1 = k.local(x, y)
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
            val again = stripAt(x, y)
            if (again != null && again.first == s && again.second == p.stripIndex) listener.onStrip(s, p.stripIndex)
            return
        }
        val k = p.key ?: return
        when (k.cap.kind) {
            KeyKind.CHAR -> {
                if (p.committed) return
                val pop = p.popup
                if (pop != null) {
                    listener.onAltCommit(k, pop.items[pop.selected], p.down)
                } else if (p.flick && k.cap.hint != null) {
                    listener.onAltCommit(k, k.cap.hint, p.down)
                } else {
                    commitChar(p)
                }
            }
            KeyKind.SPACE -> if (!p.cursorMode && !p.longPressed) listener.onKeyCommit(k, p.down)
            KeyKind.DELETE -> {}
            KeyKind.MIC -> listener.onMicUp(SystemClock.uptimeMillis() - p.down.eventTime)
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
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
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
