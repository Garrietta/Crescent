package com.garrietta.crescent.keyboard

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** A finger landing on a key: where, how, and when. */
class Touch(val x: Float, val y: Float, val orientation: Float, val time: Long)

/**
 * What fingers do on the keys. Each finger is one [Finger], which starts as a tap and may become
 * a hold, a swipe across letters, a slide of the cursor, words picked for deletion, or a choice
 * on the arc. Nothing here knows about Android or about text: it reports to [Host], and views read
 * [fingers] and [arc] to draw. That keeps every gesture testable.
 *
 * Distances are in dp internally; [dp] converts.
 */
class TouchEngine(private val host: Host, private val timers: Timers, private val dp: Float) {

    interface Timers {
        fun after(ms: Long, task: Runnable)
        fun cancel(task: Runnable)
    }

    interface Host {
        /** The key a tap at a point means, or null if it is on no key. */
        fun keyFor(x: Float, y: Float): SceneKey?
        /** The key drawn at a point (for sliding over keys). */
        fun keyAt(x: Float, y: Float): SceneKey?
        val swipeAllowed: Boolean

        fun onPress(key: SceneKey)
        fun onTap(key: SceneKey, touch: Touch)
        fun onAlternate(key: SceneKey, text: String, touch: Touch)
        /** Delete: once when touched ([repeat] 0), then again while held. */
        fun onDelete(touch: Touch, repeat: Int)
        /** Words picked so far by sliding left from delete; [done] when the finger lifts (0 words = never mind). */
        fun onDeleteSlide(words: Int, done: Boolean)
        /** The cursor moved by sliding on space. Called with (0, 0) once when the slide starts. */
        fun onCursor(dx: Int, dy: Int)
        fun onCursorEnd()
        /** A path across the letters: x, y pairs. */
        fun onSwipe(path: FloatArray)
        /** Shift or 123 held while another key is picked by sliding to it. */
        fun onPeek(from: SceneKey)
        fun onPeekEnd(from: SceneKey, picked: SceneKey?, touch: Touch)
        fun onArcOpened()
        fun onArcMoved()
        fun onTool(index: Int)
        fun changed()
    }

    enum class Mode { TAP, DONE, ALTS, SWIPE, CURSOR, DELETE, ARC, PEEK }

    /** Characters offered by holding a key. */
    class Alts(val items: List<String>, val left: Float, val top: Float, val cellW: Float, val cellH: Float) {
        var index = 0; internal set
        val width get() = cellW * items.size
        internal fun select(x: Float): Boolean {
            val i = ((x - left) / cellW).toInt().coerceIn(0, items.size - 1)
            if (i == index) return false
            index = i
            return true
        }
    }

    /** The five tools round the thumb. Angles are degrees, 0 pointing up, clockwise. */
    class Arc(val x: Float, val y: Float, val tilt: Float, val radius: Float) {
        /** The tool under the thumb, or -1 in the middle. */
        var index = -1; internal set
        fun angle(i: Int): Float = tilt + (i - 2) * ARC_STEP
        internal fun pick(px: Float, py: Float, dead: Float): Int {
            val dx = px - x
            val dy = py - y
            if (hypot(dx, dy) < dead) return -1
            var a = Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble())).toFloat() - tilt
            while (a > 180) a -= 360
            while (a < -180) a += 360
            if (abs(a) > 100) return -1
            return (a / ARC_STEP).roundToInt().coerceIn(-2, 2) + 2
        }
    }

    class Finger(val id: Int, val key: SceneKey, val down: Touch) {
        var mode = Mode.TAP; internal set
        var x = down.x; internal set
        var y = down.y; internal set
        /** Pulled straight down: the key's second character is meant. */
        var flick = false; internal set
        var alts: Alts? = null; internal set
        /** Key under a finger that slid off shift or 123. */
        var over: SceneKey? = null; internal set
        /** The swipe's path, x, y pairs; [pathSize] of them are valid. */
        var path = FloatArray(0); internal set
        var pathSize = 0; internal set
        internal var hold: Runnable? = null
        internal var anchorX = 0f
        internal var anchorY = 0f
        internal var moved = false
        internal var words = 0

        internal fun add(px: Float, py: Float) {
            if (pathSize + 2 > path.size) path = path.copyOf(maxOf(128, path.size * 2))
            path[pathSize++] = px
            path[pathSize++] = py
        }
    }

    private val live = ArrayList<Finger>(4)
    val fingers: List<Finger> get() = live
    var arc: Arc? = null; private set

    /** Set by the view: its width, and what the settings say. */
    var width = 0f
    var arcHoldMs = 260L
    var arcOn = true
    var cursorOn = true
    var deleteOn = true

    val busy: Boolean get() = live.isNotEmpty()
    fun find(id: Int): Finger? = live.firstOrNull { it.id == id }
    fun isDown(k: SceneKey): Boolean = live.any { (it.key.id == k.id && it.mode != Mode.ARC && it.mode != Mode.SWIPE) || it.over?.id == k.id }

    fun down(id: Int, t: Touch) {
        // rolling from one thumb to the other: what the first one typed is in before this one's key
        for (f in live.toList()) if (f.mode == Mode.TAP && (f.key.cap.kind == KeyKind.CHAR || f.key.cap.kind == KeyKind.SPACE)) commit(f)
        if (arc != null) return
        val k = host.keyFor(t.x, t.y) ?: return
        val f = Finger(id, k, t)
        live.add(f)
        host.onPress(k)
        when (k.cap.kind) {
            KeyKind.CHAR -> {
                if (host.swipeAllowed && k.cap.isLetter && live.size == 1) f.add(t.x, t.y)
                if (k.cap.alts.isNotEmpty()) hold(f, LONG_PRESS_MS) { openAlts(f) }
            }
            KeyKind.SPACE -> if (arcOn) hold(f, arcHoldMs) { openArc(f) }
            KeyKind.DELETE -> {
                host.onDelete(t, 0)
                repeat(f, 0) { n -> host.onDelete(t, n) }
            }
            KeyKind.COMMAND -> if (k.cap.command?.repeats == true) repeat(f, 0) { host.onTap(k, t); f.moved = true }
            else -> {}
        }
        host.changed()
    }

    /** Points between the last event and this one, for a smooth swipe path. */
    fun between(id: Int, x: Float, y: Float) {
        val f = find(id) ?: return
        if (f.mode == Mode.SWIPE || (f.mode == Mode.TAP && f.pathSize > 0)) addPoint(f, x, y)
    }

    fun move(id: Int, x: Float, y: Float) {
        val f = find(id) ?: return
        f.x = x
        f.y = y
        val dx = x - f.down.x
        val dy = y - f.down.y
        when (f.mode) {
            Mode.ARC -> moveArc(x, y)
            Mode.ALTS -> if (f.alts?.select(x) == true) host.changed()
            Mode.CURSOR -> moveCursor(f)
            Mode.DELETE -> moveDelete(f, dx)
            Mode.PEEK -> {
                val k = host.keyAt(x, y)
                if (k?.id != f.over?.id) {
                    f.over = k
                    host.changed()
                }
            }
            Mode.SWIPE -> {
                addPoint(f, x, y)
                host.changed()
            }
            Mode.TAP -> when (f.key.cap.kind) {
                KeyKind.SPACE -> when {
                    arcOn && dy < -FLICK_UP * dp && abs(dy) > abs(dx) * 0.9f -> {
                        openArc(f)
                        moveArc(x, y)
                    }
                    cursorOn && abs(dx) > CURSOR_SLOP * dp && abs(dx) > abs(dy) -> {
                        drop(f)
                        f.mode = Mode.CURSOR
                        f.anchorX = x
                        f.anchorY = y
                        host.onCursor(0, 0)
                        host.changed()
                    }
                }
                KeyKind.DELETE -> if (deleteOn && dx < -DELETE_SLOP * dp && abs(dx) > abs(dy)) {
                    drop(f)
                    f.mode = Mode.DELETE
                    moveDelete(f, dx)
                    host.changed()
                }
                KeyKind.SHIFT, KeyKind.SYMBOLS -> if (f.key.outside(x, y) > PEEK_SLOP * dp) {
                    f.mode = Mode.PEEK
                    host.onPeek(f.key)
                    f.over = host.keyAt(x, y)
                    host.changed()
                }
                KeyKind.CHAR -> moveLetter(f, x, y, dx, dy)
                else -> {}
            }
            Mode.DONE -> {}
        }
    }

    fun up(id: Int, x: Float, y: Float) {
        val f = find(id) ?: return
        f.x = x
        f.y = y
        live.remove(f)
        drop(f)
        when (f.mode) {
            Mode.TAP -> when (f.key.cap.kind) {
                KeyKind.DELETE -> {}
                KeyKind.COMMAND -> if (!f.moved) host.onTap(f.key, f.down)
                KeyKind.CHAR -> if (f.flick && f.key.cap.hint != null) host.onAlternate(f.key, f.key.cap.hint, f.down) else host.onTap(f.key, f.down)
                else -> host.onTap(f.key, f.down)
            }
            Mode.ALTS -> f.alts?.let { host.onAlternate(f.key, it.items[it.index], f.down) }
            Mode.SWIPE -> {
                addPoint(f, x, y)
                host.onSwipe(f.path.copyOf(f.pathSize))
            }
            Mode.CURSOR -> {
                host.onCursorEnd()
                // it never got as far as one step: that was a space with a careless thumb
                if (!f.moved) host.onTap(f.key, f.down)
            }
            Mode.DELETE -> host.onDeleteSlide(f.words, true)
            Mode.PEEK -> host.onPeekEnd(f.key, f.over?.takeIf { it.id != f.key.id }, Touch(x, y, f.down.orientation, f.down.time))
            Mode.ARC -> {
                val a = arc
                arc = null
                host.onArcMoved()
                // back in the middle (or never left it): the space that was pressed
                if (a == null || a.index < 0) host.onTap(f.key, f.down) else host.onTool(a.index)
            }
            Mode.DONE -> {}
        }
        host.changed()
    }

    fun cancelAll() {
        for (f in live.toList()) {
            drop(f)
            live.remove(f)
            when (f.mode) {
                Mode.CURSOR -> host.onCursorEnd()
                Mode.DELETE -> host.onDeleteSlide(0, true)
                Mode.PEEK -> host.onPeekEnd(f.key, null, f.down)
                else -> {}
            }
        }
        if (arc != null) {
            arc = null
            host.onArcMoved()
        }
        host.changed()
    }

    // ------------------------------------------------------------------

    private fun commit(f: Finger) {
        drop(f)
        f.mode = Mode.DONE
        if (f.flick && f.key.cap.hint != null) host.onAlternate(f.key, f.key.cap.hint, f.down) else host.onTap(f.key, f.down)
    }

    private fun hold(f: Finger, ms: Long, act: () -> Unit) {
        val r = Runnable { if (f.mode == Mode.TAP && live.contains(f)) act() }
        f.hold = r
        timers.after(ms, r)
    }

    private fun repeat(f: Finger, n: Int, act: (Int) -> Unit) {
        val r = Runnable {
            if (f.mode == Mode.TAP && live.contains(f)) {
                act(n + 1)
                repeat(f, n + 1, act)
            }
        }
        f.hold = r
        timers.after(if (n == 0) REPEAT_AFTER_MS else if (n > 12) 38L else 62L, r)
    }

    private fun drop(f: Finger) {
        f.hold?.let { timers.cancel(it) }
        f.hold = null
    }

    private fun openAlts(f: Finger) {
        if (f.flick) return
        val k = f.key
        val items = k.cap.alts
        val cellW = maxOf(40 * dp, minOf(k.hw * 1.9f, 56 * dp)).coerceAtMost((width - 8 * dp) / items.size)
        val cellH = 54 * dp
        val total = cellW * items.size
        val left = (k.cx - cellW / 2).coerceIn(4 * dp, maxOf(4 * dp, width - total - 4 * dp))
        val top = maxOf(2 * dp, k.cy - k.hh - cellH - 8 * dp)
        f.alts = Alts(items, left, top, cellW, cellH).also { it.select(f.down.x) }
        f.mode = Mode.ALTS
        host.onPress(k)
        host.changed()
    }

    private fun openArc(f: Finger) {
        drop(f)
        f.mode = Mode.ARC
        val x = f.down.x
        val near = minOf(x, width - x)
        // near an edge of the screen the arc leans away from it, so every tool stays on the glass
        val lean = if (near < ARC_REACH * dp) 32f * (1f - (near / (ARC_REACH * dp)).coerceIn(0f, 1f)) + 6f else 0f
        arc = Arc(x, f.down.y, if (x < width / 2) lean else -lean, ARC_RADIUS * dp)
        host.onArcOpened()
        host.changed()
    }

    private fun moveArc(x: Float, y: Float) {
        val a = arc ?: return
        val i = a.pick(x, y, ARC_DEAD * dp)
        if (i != a.index) {
            a.index = i
            host.onArcMoved()
        }
    }

    private fun moveCursor(f: Finger) {
        val sx = ((f.x - f.anchorX) / (CURSOR_STEP * dp)).toInt()
        val sy = ((f.y - f.anchorY) / (LINE_STEP * dp)).toInt()
        if (sx == 0 && sy == 0) return
        f.anchorX += sx * CURSOR_STEP * dp
        f.anchorY += sy * LINE_STEP * dp
        f.moved = true
        host.onCursor(sx, sy)
    }

    private fun moveDelete(f: Finger, dx: Float) {
        val n = ((-dx - DELETE_SLOP * dp * 0.4f) / (WORD_STEP * dp)).toInt().coerceAtLeast(0)
        if (n != f.words) {
            f.words = n
            host.onDeleteSlide(n, false)
        }
    }

    private fun addPoint(f: Finger, x: Float, y: Float) {
        val n = f.pathSize
        if (n >= 2 && hypot(x - f.path[n - 2], y - f.path[n - 1]) < 2 * dp) return
        f.add(x, y)
    }

    private fun moveLetter(f: Finger, x: Float, y: Float, dx: Float, dy: Float) {
        val k = f.key
        if (f.pathSize > 0) {
            addPoint(f, x, y)
            // a short pull straight down is the key's second character, not a swipe
            val far = abs(dx) > k.hw * 1.2f || dy < -k.hh || dy > k.hh * 2.2f
            if (far) {
                val o = host.keyAt(x, y)
                if (o != null && o.id != k.id && o.cap.isLetter) {
                    drop(f)
                    f.flick = false
                    f.mode = Mode.SWIPE
                    host.changed()
                    return
                }
            }
        }
        val v = k.v(x, y) - k.v(f.down.x, f.down.y)
        val u = k.u(x, y) - k.u(f.down.x, f.down.y)
        val flick = k.cap.hint != null && v > k.hh * 0.84f && abs(u) < k.hw * 1.6f
        if (flick != f.flick) {
            f.flick = flick
            if (flick) drop(f)
            host.changed()
        }
    }

    companion object {
        const val LONG_PRESS_MS = 330L
        const val REPEAT_AFTER_MS = 400L
        const val ARC_STEP = 33f
        const val ARC_RADIUS = 92f
        const val ARC_DEAD = 34f
        private const val ARC_REACH = 132f
        private const val FLICK_UP = 26f
        private const val CURSOR_SLOP = 22f
        private const val CURSOR_STEP = 10f
        private const val LINE_STEP = 26f
        private const val DELETE_SLOP = 18f
        private const val WORD_STEP = 24f
        private const val PEEK_SLOP = 8f
    }
}
