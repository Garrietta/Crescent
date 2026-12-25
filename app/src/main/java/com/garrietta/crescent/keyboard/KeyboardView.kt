package com.garrietta.crescent.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderNode
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeProvider
import com.garrietta.crescent.R
import com.garrietta.crescent.core.ShiftKey
import com.garrietta.crescent.design.Icons
import com.garrietta.crescent.design.Motion
import com.garrietta.crescent.design.StonePainter
import com.garrietta.crescent.design.Theme
import com.garrietta.crescent.design.Type
import kotlin.math.cos
import kotlin.math.sin

/**
 * The keys. Draws a [KeyScene] and turns touches into what [Keys] is told.
 *
 * All stones, and all legends, are recorded once into two layers the GPU keeps; a frame replays
 * them and draws only the keys that are pressed or on their way back up. Changing layout is the
 * one time every key is drawn one by one, while they travel to their new places.
 */
@SuppressLint("ViewConstructor")
class KeyboardView(context: Context, private val keys: Keys, private val icons: Icons) : View(context), TouchEngine.Timers {

    /** What the keyboard does with the keys. */
    interface Keys {
        fun onPress(key: SceneKey)
        fun onTap(key: SceneKey, touch: Touch)
        fun onAlternate(key: SceneKey, text: String, touch: Touch)
        fun onDelete(touch: Touch, repeat: Int)
        fun onDeleteSlide(words: Int, done: Boolean)
        fun onCursor(dx: Int, dy: Int)
        fun onCursorEnd()
        fun onSwipe(path: FloatArray)
        fun onPeek(kind: KeyKind)
        fun onPeekEnd(kind: KeyKind, picked: SceneKey?, touch: Touch)
        fun onTool(tool: Tool)
        /** A small tick while choosing (a tool under the thumb, an accent). */
        fun onStep()
        /** Log-probabilities of the next letter, or null when language shouldn't be asked. */
        fun letterPrior(): DoubleArray?
        /** Drawing or a touch failed. The keyboard must outlive it. */
        fun onFailure(where: String, e: Throwable)
    }

    enum class Dim { NONE, CURSOR, ARC, DELETE }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    var scene: KeyScene? = null; private set
    private var theme: Theme? = null
    private var painter: StonePainter? = null
    private val stones = RenderNode("stones")
    private val legends = RenderNode("legends")
    private var stonesValid = false
    private var legendsValid = false

    var shift = ShiftKey.State.OFF
        set(v) {
            if (v == field) return
            // caps lock puts a ring on the stone; an ordinary capital only changes letters
            val ring = v == ShiftKey.State.LOCK || field == ShiftKey.State.LOCK
            field = v
            refreshLegends(ring)
        }
    var enterText: String? = null; private set
    private var enterIcon = R.drawable.ic_enter
    var showHints = true
        set(v) { if (v != field) { field = v; refreshLegends() } }
    /** The edit board's Select is on. */
    var selecting = false
        set(v) { if (v != field) { field = v; refreshLegends(true) } }
    var dim = Dim.NONE
        set(v) { if (v != field) { field = v; invalidate() } }
    /** Keys that stand out while the rest step back (the app's settings map); null: all alike. */
    var focus: Set<String>? = null
        set(v) { if (v != field) { field = v; invalidate() } }
    /** A panel covers the keys. */
    var covered = false
        set(v) { if (v != field) { field = v; if (v) touch.cancelAll(); invalidate() } }
    /** Set by the app's settings map: touches choose a key instead of typing. */
    var picker: ((SceneKey?) -> Unit)? = null

    var swipeTyping = true
    var smartTouch = true
    /** Learned aim since the scene was built, by slot. */
    private var models: Map<String, DoubleArray> = emptyMap()

    /** Tells the overlay (popups, arc, trail) that something it shows changed. */
    var onOverlay: () -> Unit = {}
    lateinit var arcTools: List<Tool>

    init {
        setWillNotDraw(false)
        isFocusable = false
        contentDescription = null
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    // ------------------------------------------------------------------ what to show

    fun setTheme(t: Theme) {
        if (theme?.key == t.key) return
        theme = t
        painter = StonePainter(t, density)
        stonesValid = false
        legendsValid = false
        invalidate()
    }

    private var travelFrom: Map<String, SceneKey>? = null
    private var travelAt = 0L

    /** Shows [s]; with [travel], keys that exist in both move to their new places instead of jumping. */
    fun show(s: KeyScene, travel: Boolean) {
        val was = scene
        if (was === s) return
        // same geometry with other caps: nothing moves
        val samePlaces = was != null && was.keys.size == s.keys.size && was.keys.indices.all { was.keys[it].cx == s.keys[it].cx && was.keys[it].cy == s.keys[it].cy }
        travelFrom = if (travel && was != null && !samePlaces && Motion.on && isAttachedToWindow && s.board.fitted && was.board.fitted) {
            val drop = s.height - was.height
            was.keys.associateBy({ it.id }, { shifted(it, drop.toFloat()) })
        } else null
        travelAt = SystemClock.uptimeMillis()
        scene = s
        models = emptyMap()
        releases.clear()
        touch.width = s.width.toFloat()
        if (!samePlaces) {
            painter?.forget()
            touch.cancelAll()
        }
        // letters and symbols stand on the same stones, unless one of them has caps lock's ring on it
        if (was == null || was.width != s.width || was.height != s.height || was.keys.size != s.keys.size || shift == ShiftKey.State.LOCK ||
            !was.keys.indices.all { was.keys[it].sameStone(s.keys[it]) }) stonesValid = false
        legendsValid = false
        nodes.changed()
        invalidate()
    }

    private fun shifted(k: SceneKey, dy: Float) =
        SceneKey(k.id, k.cap, k.cluster, k.row, k.cx, k.cy + dy, k.hw, k.hh, k.rot, k.lightX, k.lightY, k.lit, null, k.aimX, k.aimY + dy)

    fun setEnter(text: String?, icon: Int) {
        if (text == enterText && icon == enterIcon) return
        enterText = text
        enterIcon = icon
        refreshLegends()
    }

    fun setModels(m: Map<String, DoubleArray>) {
        models = if (models.isEmpty()) m else HashMap(models).apply { putAll(m) }
    }

    private fun refreshLegends(stonesToo: Boolean = false) {
        if (stonesToo) stonesValid = false
        legendsValid = false
        nodes.changed()
        invalidate()
    }

    // ------------------------------------------------------------------ drawing

    private class Release(val key: SceneKey, val at: Long)

    private val releases = ArrayList<Release>(6)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val padPath = Path()
    private var padFor: KeyScene? = null

    override fun onDraw(c: Canvas) {
        try {
            render(c)
        } catch (e: Throwable) {
            keys.onFailure("drawing", e)
        }
    }

    private fun render(c: Canvas) {
        val s = scene ?: return
        val t = theme ?: return
        val art = painter ?: return
        fill.color = t.palette.canvas
        // a panel lies on one plate, whatever the keys lie on
        if (s.pads.isEmpty() || covered) c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill) else {
            if (padFor !== s) {
                padPath.rewind()
                for (p in s.pads) {
                    padPath.moveTo(p[0], p[1])
                    for (i in 2 until p.size step 2) padPath.lineTo(p[i], p[i + 1])
                    padPath.close()
                }
                padFor = s
            }
            c.drawPath(padPath, fill)
        }
        if (covered) return

        val now = SystemClock.uptimeMillis()
        val from = travelFrom
        if (from != null) {
            val p = (now - travelAt) / Motion.TRAVEL_MS.toFloat()
            if (p >= 1f) travelFrom = null else {
                val e = Motion.rise.getInterpolation(p.coerceIn(0f, 1f))
                for (k in s.keys) drawKey(c, art, k, from[k.id], e, 0f)
                postInvalidateOnAnimation()
                return
            }
        }
        val hot = focus
        val back = if (hot != null) 0.3f else when (dim) {
            Dim.NONE, Dim.CURSOR -> 1f
            Dim.ARC, Dim.DELETE -> 0.42f
        }
        val words = if (dim == Dim.CURSOR) 0.13f else back
        if (c.isHardwareAccelerated) {
            // Android throws a drawing away once a frame goes by without it (a panel was open, the keyboard
            // was hidden), so having recorded it is not enough: it has to be still there
            if (!stonesValid || !legendsValid || !stones.hasDisplayList() || !legends.hasDisplayList()) record(s, art)
            if (stones.alpha != back) stones.alpha = back
            if (legends.alpha != words) legends.alpha = words
            c.drawRenderNode(stones)
            c.drawRenderNode(legends)
        } else {
            for (k in s.keys) {
                place(c, k) { stone(it, art, k, 0f) }
                place(c, k) { legend(it, k) }
            }
        }
        if (hot != null) for (k in s.keys) if (k.id in hot) drawKey(c, art, k, null, 1f, 0f)
        if (dim == Dim.ARC || dim == Dim.DELETE) {
            val kind = if (dim == Dim.ARC) KeyKind.SPACE else KeyKind.DELETE
            for (k in s.keys) if (k.cap.kind == kind) drawKey(c, art, k, null, 1f, if (dim == Dim.DELETE) 1f else 0f)
        }

        var again = false
        var i = 0
        while (i < releases.size) {
            val r = releases[i]
            val p = (now - r.at) / Motion.RELEASE_MS.toFloat()
            if (p >= 1f || s.byId[r.key.id] == null) {
                releases.removeAt(i)
                continue
            }
            val press = 1f - Motion.rise.getInterpolation(p)
            if (press > 0.02f && dim == Dim.NONE) drawKey(c, art, r.key, null, 1f, press)
            again = true
            i++
        }
        if (dim == Dim.NONE || dim == Dim.CURSOR) for (f in touch.fingers) {
            if (f.mode == TouchEngine.Mode.SWIPE || f.mode == TouchEngine.Mode.ARC || f.mode == TouchEngine.Mode.DONE) continue
            val k = (if (f.mode == TouchEngine.Mode.PEEK) f.over ?: f.key else f.key).let { s.byId[it.id] } ?: continue
            drawKey(c, art, k, null, 1f, 1f, legend = dim != Dim.CURSOR)
        }
        if (again) postInvalidateOnAnimation()
    }

    /** Records the resting stones and the legends into their two layers: only the one that changed. */
    private fun record(s: KeyScene, art: StonePainter) {
        val w = s.width
        val h = s.height
        for (node in arrayOf(stones, legends)) {
            if (node.hasDisplayList() && (if (node === stones) stonesValid else legendsValid)) continue
            node.setPosition(0, 0, w, h)
            // stones are many soft paths, so they are kept as a picture; letters come from the glyph
            // cache anyway, and a second picture that size would cost ten megabytes unfolded
            node.setUseCompositingLayer(node === stones, null)
            node.setHasOverlappingRendering(node === stones)
            val c = node.beginRecording(w, h)
            try {
                for (k in s.keys) place(c, k) { if (node === stones) stone(it, art, k, 0f) else legend(it, k) }
            } finally {
                node.endRecording()
            }
        }
        stonesValid = true
        legendsValid = true
    }

    private inline fun place(c: Canvas, k: SceneKey, draw: (Canvas) -> Unit) {
        c.save()
        c.translate(k.cx, k.cy)
        c.rotate(k.rot)
        draw(c)
        c.restore()
    }

    private fun drawKey(c: Canvas, art: StonePainter, k: SceneKey, from: SceneKey?, p: Float, press: Float, legend: Boolean = true) {
        c.save()
        if (from == null) {
            c.translate(k.cx, k.cy)
            c.rotate(k.rot)
        } else {
            c.translate(from.cx + (k.cx - from.cx) * p, from.cy + (k.cy - from.cy) * p)
            c.rotate(from.rot + (k.rot - from.rot) * p)
        }
        stone(c, art, k, press)
        if (legend) legend(c, k)
        c.restore()
    }

    private fun stone(c: Canvas, art: StonePainter, k: SceneKey, press: Float) {
        val pal = theme!!.palette
        val tone = if (k.cap.kind == KeyKind.ENTER) StonePainter.Tone.GO else if (k.cap.quiet) StonePainter.Tone.QUIET else StonePainter.Tone.LETTER
        val ring = when {
            k.cap.kind == KeyKind.SHIFT && shift == ShiftKey.State.LOCK -> pal.goBottom
            k.cap.command == Command.SELECT && selecting -> pal.sheen
            else -> 0
        }
        art.draw(c, k, k.hw, k.hh, k.lightX, k.lightY, k.lit, tone, press, ring)
    }

    private val shiftPath = Path()

    private fun legend(c: Canvas, k: SceneKey) {
        val t = theme!!
        val pal = t.palette
        val cap = k.cap
        when (cap.kind) {
            KeyKind.SPACE -> arcDots(c, pal.hint)
            KeyKind.ENTER -> {
                val label = enterText
                if (label == null) icons.draw(c, enterIcon, 0f, 0f, dp(24f), pal.onGo)
                else label(c, label, if (label.length > 5) Type.LABEL - 1.5f else Type.LABEL + 0.5f, 0f, pal.onGo, t.type.bold)
            }
            KeyKind.SHIFT -> shift(c, pal.legend, pal.commit)
            KeyKind.COMMAND -> {
                val cmd = cap.command!!
                val on = cmd == Command.SELECT && selecting
                val color = if (on) pal.live else pal.legend
                if (cmd.arrow || cmd == Command.DELETE_WORD) icons.draw(c, cmd.icon, 0f, 0f, dp(24f), color) else {
                    icons.draw(c, cmd.icon, 0f, dp(-7.5f), dp(21f), color)
                    label(c, cmd.label, Type.COMMAND, dp(13f), color, t.type.medium)
                }
            }
            KeyKind.CHAR -> {
                val up = shift != ShiftKey.State.OFF && cap.isLetter
                val size = if (!scene!!.board.fitted) Type.LEGEND_PAD else if (k.row == -1) Type.LEGEND_SMALL else Type.LEGEND
                val s = if (cap.label == " ") "␣" else if (up) cap.label.uppercase() else cap.label
                label(c, s, if (cap.quiet) size - 3f else size, 0f, pal.legend, t.type.medium)
                val h = cap.hint
                if (h != null && showHints && !(k.row == 0 && scene!!.keys.any { it.row == -1 })) {
                    text.color = pal.hint
                    text.typeface = t.type.medium
                    text.textSize = dp(Type.HINT)
                    c.drawText(h, k.hw - dp(9.5f), -k.hh + dp(14f), text)
                }
            }
            else -> if (cap.icon != 0) icons.draw(c, cap.icon, 0f, 0f, dp(24f), pal.legend) else label(c, cap.label, Type.LABEL, 0f, pal.legend, t.type.bold)
        }
    }

    private fun label(c: Canvas, s: String, size: Float, dy: Float, color: Int, face: android.graphics.Typeface) {
        text.color = color
        text.typeface = face
        text.textSize = dp(size)
        c.drawText(s, 0f, dy + dp(size) * 0.35f, text)
    }

    /** Five dots on an arc over the space bar: hold it and they open into the tools. */
    private fun arcDots(c: Canvas, color: Int) {
        fill.color = color
        for (i in 0 until 5) {
            val a = Math.toRadians(-150.0 + 30 * i)
            c.drawCircle(dp(17f) * cos(a).toFloat(), dp(9f) * sin(a).toFloat() + dp(5f), dp(if (i == 2) 2.3f else 1.7f), fill)
        }
    }

    /** Off: an outline. One capital: outline in peach, half lit. Caps lock: full. */
    private fun shift(c: Canvas, idle: Int, on: Int) {
        val s = dp(1f)
        if (shiftPath.isEmpty) shiftPath.apply {
            moveTo(0f, -7.5f * s); lineTo(-7.5f * s, 0.5f * s); lineTo(-3f * s, 0.5f * s); lineTo(-3f * s, 7f * s)
            lineTo(3f * s, 7f * s); lineTo(3f * s, 0.5f * s); lineTo(7.5f * s, 0.5f * s); close()
        }
        val color = if (shift == ShiftKey.State.OFF) idle else on
        fill.color = color
        if (shift != ShiftKey.State.OFF) {
            fill.style = Paint.Style.FILL
            fill.alpha = if (shift == ShiftKey.State.LOCK) 255 else 70
            c.drawPath(shiftPath, fill)
            fill.alpha = 255
        }
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = 1.8f * s
        fill.strokeJoin = Paint.Join.ROUND
        c.drawPath(shiftPath, fill)
        fill.style = Paint.Style.FILL
    }

    // ------------------------------------------------------------------ touch

    val touch = TouchEngine(object : TouchEngine.Host {
        override fun keyFor(x: Float, y: Float): SceneKey? {
            val s = scene ?: return null
            if (covered) return null
            return s.meant(x, y, dp(REACH), models, if (smartTouch && shift != ShiftKey.State.LOCK) keys::letterPrior else null)
        }

        override fun keyAt(x: Float, y: Float): SceneKey? = scene?.literal(x, y, dp(REACH))
        override val swipeAllowed: Boolean get() = swipeTyping && scene?.board == Board.LETTERS
        override fun onPress(key: SceneKey) = keys.onPress(key)
        override fun onTap(key: SceneKey, touch: Touch) { keys.onTap(key, touch); released(key) }
        override fun onAlternate(key: SceneKey, text: String, touch: Touch) { keys.onAlternate(key, text, touch); released(key) }
        override fun onDelete(touch: Touch, repeat: Int) = keys.onDelete(touch, repeat)
        override fun onDeleteSlide(words: Int, done: Boolean) {
            dim = if (done) Dim.NONE else Dim.DELETE
            keys.onDeleteSlide(words, done)
        }

        override fun onCursor(dx: Int, dy: Int) { dim = Dim.CURSOR; keys.onCursor(dx, dy) }
        override fun onCursorEnd() { dim = Dim.NONE; keys.onCursorEnd() }
        override fun onSwipe(path: FloatArray) = keys.onSwipe(path)
        override fun onPeek(from: SceneKey) = keys.onPeek(from.cap.kind)
        override fun onPeekEnd(from: SceneKey, picked: SceneKey?, touch: Touch) = keys.onPeekEnd(from.cap.kind, picked, touch)
        override fun onArcOpened() { dim = Dim.ARC; keys.onStep(); onOverlay() }
        override fun onArcMoved() {
            val a = arcNow()
            if (a == null) dim = Dim.NONE else if (a.index >= 0) keys.onStep()
            onOverlay()
        }

        override fun onTool(index: Int) { arcTools.getOrNull(index)?.let { keys.onTool(it) } }
        override fun changed() { onOverlay(); invalidate() }
    }, this, density)

    private fun arcNow(): TouchEngine.Arc? = touch.arc

    private fun released(k: SceneKey) {
        if (Motion.on) releases.add(Release(k, SystemClock.uptimeMillis()))
    }

    override fun after(ms: Long, task: Runnable) { handler?.postDelayed(task, ms) ?: postDelayed(task, ms) }
    override fun cancel(task: Runnable) { removeCallbacks(task); handler?.removeCallbacks(task) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean = try {
        handle(e)
    } catch (err: Throwable) {
        touch.cancelAll()
        keys.onFailure("handling a touch", err)
        true
    }

    private fun handle(e: MotionEvent): Boolean {
        val pick = picker
        if (pick != null) {
            if (e.actionMasked == MotionEvent.ACTION_UP) pick(scene?.literal(e.x, e.y, dp(REACH)))
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                if (e.actionMasked == MotionEvent.ACTION_DOWN && touch.busy) touch.cancelAll()
                touch.down(e.getPointerId(i), Touch(e.getX(i), e.getY(i), e.getOrientation(i), e.eventTime))
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                val id = e.getPointerId(i)
                for (h in 0 until e.historySize) touch.between(id, e.getHistoricalX(i, h), e.getHistoricalY(i, h))
                touch.move(id, e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = e.actionIndex
                touch.up(e.getPointerId(i), e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_CANCEL -> touch.cancelAll()
        }
        return true
    }

    override fun onDetachedFromWindow() {
        touch.cancelAll()
        releases.clear()
        travelFrom = null
        super.onDetachedFromWindow()
    }

    // ------------------------------------------------------------------ TalkBack

    val nodes = object : DrawnNodes(this@KeyboardView) {
        private fun key(id: Int) = scene!!.keys[id]
        override val count get() = if (covered) 0 else scene?.keys?.size ?: 0
        override fun name(id: Int) = describe(key(id))
        override fun place(id: Int) = key(id).let { RectF(it.cx - it.hw, it.cy - it.hh, it.cx + it.hw, it.cy + it.hh) }
        override fun at(x: Float, y: Float): Int {
            val s = scene ?: return -1
            return if (covered) -1 else s.keys.indexOf(s.literal(x, y, dp(24f)) ?: return -1)
        }
        override fun types(id: Int) = key(id).cap.kind.let { it == KeyKind.CHAR || it == KeyKind.SPACE || it == KeyKind.DELETE }
        override fun press(id: Int) {
            val k = key(id)
            picker?.let {
                it(k)
                return
            }
            keys.onPress(k)
            keys.onTap(k, Touch(k.cx, k.cy, 0f, SystemClock.uptimeMillis()))
        }
    }

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = nodes

    /** What TalkBack says for a key as it is now. */
    fun describe(k: SceneKey): String = when (k.cap.kind) {
        KeyKind.CHAR -> if (shift != ShiftKey.State.OFF && k.cap.isLetter) "capital " + k.cap.label else DrawnNodes.spoken(k.cap.label)
        KeyKind.SHIFT -> when (shift) { ShiftKey.State.OFF -> "Shift"; ShiftKey.State.ON -> "Shift, on"; else -> "Caps lock, on" }
        KeyKind.ENTER -> enterText ?: "New line"
        else -> k.cap.name
    }

    private companion object {
        /** How far outside every key a touch may land and still count, dp. */
        const val REACH = 26f
    }
}
