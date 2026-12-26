package com.garrietta.crescent.layout

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.WindowInsets
import android.view.WindowManager
import com.garrietta.crescent.CrashLog
import com.garrietta.crescent.core.Corrector
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.design.Finish
import com.garrietta.crescent.input.Field
import com.garrietta.crescent.keyboard.Board
import com.garrietta.crescent.keyboard.KeyCap
import com.garrietta.crescent.keyboard.KeyKind
import com.garrietta.crescent.keyboard.KeyScene
import com.garrietta.crescent.keyboard.Pages
import com.garrietta.crescent.keyboard.SceneBuilder
import com.garrietta.crescent.keyboard.SceneSpec
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The glass a keyboard is made for. */
data class Screen(val posture: Posture, val display: DisplayMm, val widthPx: Int, val originX: Int, val navPx: Int, val density: Float) {
    /** Height left free under the keys of a layout made from scratch, mm. One that exists has its own: see [LayoutRepository.reserve]. */
    fun reserveMm(mode: Mode): Double {
        val nav = navPx / display.pxPerMmY.toDouble()
        return if (mode == Mode.SPLIT) 2 * nav + 1.5 else nav + 1.5
    }

    companion object {
        /**
         * The glass as it is now. A window that is up knows better than the display how high its
         * navigation bar is, how wide it was made and where it starts: [navPx], [widthPx], [originX].
         */
        fun of(context: Context, navPx: Int = -1, widthPx: Int = 0, originX: Int = 0): Screen {
            val d = DisplayMm.of(context)
            val nav = if (navPx >= 0) navPx else try {
                context.getSystemService(WindowManager::class.java)!!.currentWindowMetrics.windowInsets
                    .getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
            } catch (_: Exception) {
                0
            }
            return Screen(Posture.current(context), d, if (widthPx > 0) widthPx else d.widthPx, originX, nav, context.resources.displayMetrics.density)
        }
    }
}

/** A keyboard ready to type on: the engine that learns on it, and the scenes drawn from it. */
class Ready(val screen: Screen, val engine: LayoutEngine, private val lightAbove: Boolean, private val numberRow: Boolean, private val open: Boolean, private val wide: Mode?, internal val key: String) {
    private val scenes = HashMap<String, KeyScene>()
    private var shapes: Any? = null

    /** The scene for a board. The letter pages share one geometry; grids are small and made on first use. */
    fun scene(board: Board, address: Field.Address): KeyScene {
        if (shapes !== engine.ground) {
            // everyday typing refined the touch areas (and the key shapes) since: everything made from them is stale
            scenes.clear()
            shapes = engine.ground
        }
        val name = if (board == Board.LETTERS) "LETTERS$address" else board.name
        return scenes.getOrPut(name) {
            if (!board.fitted) SceneBuilder.build(spec(board, emptyMap()))
            else {
                val base = scenes.getOrPut("LETTERS" + Field.Address.NONE) { SceneBuilder.build(spec(Board.LETTERS, page(Pages.letters))) }
                when {
                    board == Board.SYMBOLS -> base.withCaps(board, page(Pages.symbols))
                    board == Board.SYMBOLS_MORE -> base.withCaps(board, page(Pages.symbolsMore))
                    address == Field.Address.EMAIL -> base.withCaps(board, page(Pages.lettersForAddress))
                    address == Field.Address.URL -> base.withCaps(board, page(Pages.lettersForUrl))
                    else -> base
                }
            }
        }
    }

    private fun page(caps: Map<String, KeyCap>) = if (numberRow) Pages.underDigits(caps) else caps

    private fun spec(board: Board, caps: Map<String, KeyCap>): SceneSpec {
        val e = engine
        val aim = HashMap<String, DoubleArray>()
        for (q in e.layout) aim[q.slot] = e.touchModelMm(q.slot)
        return SceneSpec(
            board, e.mode, e.layout, e.stones, e.ground, if (board.fitted) e.relativeFreq() else emptyMap(), aim, caps, screen.display, e.pitchX, e.pitchY,
            e.left.pivotX, e.left.pivotY, e.right.pivotX, e.right.pivotY,
            screen.widthPx, screen.originX, screen.navPx, screen.density, numberRow, lightAbove, open, wide,
        )
    }

    /** Which letters neighbour which here, for autocorrect. */
    fun neighbours(): Corrector.Neighbours? {
        val ch = ArrayList<Char>()
        val x = ArrayList<Double>()
        val y = ArrayList<Double>()
        val half = ArrayList<Int>()
        for (q in engine.layout) {
            val cap = Pages.letters[q.slot] ?: continue
            if (cap.kind != KeyKind.CHAR || !cap.isLetter || cap.label[0] !in 'a'..'z') continue
            ch.add(cap.label[0])
            x.add(q.x)
            y.add(q.y)
            half.add(if (engine.mode == Mode.SPLIT) q.cluster else -1)
        }
        if (ch.isEmpty()) return null
        return Corrector.Neighbours.build(ch.toCharArray(), x.toDoubleArray(), y.toDoubleArray(), half.toIntArray(), engine.pitchX)
    }
}

/**
 * Gets keyboards ready off the main thread. Reading a posture's file, solving its layout and
 * building its geometry take tens of milliseconds; the main thread only ever swaps in the result,
 * and the keyboard on screen stays usable until then. If a layout can't be made, the one on
 * screen simply stays.
 */
class LayoutRepository(private val context: Context, private val prefs: Prefs) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "layout") }

    /** The last few keyboards made, newest last. Main thread. */
    private val cache = LinkedHashMap<String, Ready>()
    private var seq = 0

    private fun keyOf(s: Screen, mode: Mode): String = listOf(
        s.posture.id, mode.name, prefs.ergoVersion, s.navPx, s.display.widthPx, s.display.heightPx, s.widthPx, s.originX,
        s.density, prefs.numberRow, prefs.finish, prefs.background, wide(s, mode)?.name,
    ).joinToString("|")

    /** Where the key beside a one-thumb layout goes back to; null for the others, which have none. */
    private fun wide(s: Screen, mode: Mode): Mode? = if (mode == Mode.ONE_LEFT || mode == Mode.ONE_RIGHT) wideMode(prefs, s) else null

    private fun ready(s: Screen, e: LayoutEngine, key: String) =
        Ready(s, e, Finish.of(prefs.finish) == Finish.PEBBLE, prefs.numberRow, prefs.background != "solid", wide(s, e.mode), key)

    fun modeFor(s: Screen): Mode = LayoutEngine.modeFor(prefs, s.posture, s.display)

    /** One that is already made, if there is one. */
    fun cached(s: Screen, mode: Mode): Ready? = cache[keyOf(s, mode)]

    /** Makes (or finds) the keyboard for a screen and layout, then calls [done]; only the newest call is answered. */
    fun open(s: Screen, mode: Mode, done: (Ready) -> Unit, failed: (Throwable) -> Unit) {
        val my = ++seq
        cached(s, mode)?.let {
            done(it)
            return
        }
        submit(s, mode, { r -> if (my == seq) done(r) }, { e -> if (my == seq) failed(e) })
    }

    /** As [open], but waits up to [ms] for it: only for the very first keyboard, whose work [warm] already started. */
    fun openNow(s: Screen, mode: Mode, ms: Long): Ready? {
        seq++
        cached(s, mode)?.let { return it }
        val done = CountDownLatch(1)
        var got: Ready? = null
        val key = keyOf(s, mode)
        worker.execute {
            // the work may have been done by the time this runs
            got = lastMade?.takeIf { it.key == key } ?: try { make(s, mode, key) } catch (_: Throwable) { null }
            done.countDown()
        }
        done.await(ms, TimeUnit.MILLISECONDS)
        return got?.also { keep(it) }
    }

    /** Gets a keyboard ready before it is needed: the next layout on the button, or this one at start-up. */
    fun warm(s: Screen, mode: Mode) {
        if (cached(s, mode) == null) submit(s, mode, {}, {})
    }

    @Volatile private var lastMade: Ready? = null

    private fun submit(s: Screen, mode: Mode, done: (Ready) -> Unit, failed: (Throwable) -> Unit) {
        val key = keyOf(s, mode)
        worker.execute {
            val r = try {
                lastMade?.takeIf { it.key == key } ?: make(s, mode, key)
            } catch (e: Throwable) {
                CrashLog.record(context, "getting the $mode layout ready failed", e)
                main.post { failed(e) }
                return@execute
            }
            main.post { done(keep(r)) }
        }
    }

    /** The engine that is already teaching on this keyboard wins over a second copy of it. */
    private fun keep(r: Ready): Ready {
        cache[r.key]?.let { return it }
        // one copy of a layout learns, and only one: a second, made for another navigation bar, say, would be saved over it
        cache.values.removeAll { it.screen.posture == r.screen.posture && it.engine.mode == r.engine.mode }
        cache[r.key] = r
        while (cache.size > KEEP) cache.remove(cache.keys.first())
        return r
    }

    private fun make(s: Screen, mode: Mode, key: String): Ready {
        val e = engine(context, prefs, s, mode)
        check(e.layout.isNotEmpty()) { "empty layout" }
        val r = ready(s, e, key)
        r.scene(Board.LETTERS, Field.Address.NONE)
        r.scene(Board.SYMBOLS, Field.Address.NONE)
        lastMade = r
        return r
    }

    /**
     * Between typing sessions is the only time keys may move. The tune runs on a copy read back
     * from storage; if it moved anything and nobody typed meanwhile, the copy takes over.
     */
    fun tune(r: Ready, done: (Ready, Int) -> Unit) {
        val taps = r.engine.model.totalTaps
        if (r.engine.model.tapsSinceTune < LayoutEngine.TUNE_EVERY) return
        r.engine.save()
        val lay = r.engine.layout
        worker.execute {
            try {
                val e = engine(context, prefs, r.screen, r.engine.mode)
                val moved = e.tuneIfDue()
                main.post {
                    if (r.engine.model.totalTaps == taps && r.engine.layout === lay && cache[r.key] === r) {
                        val n = ready(r.screen, e, r.key)
                        cache[r.key] = n
                        done(n, moved)
                    }
                }
            } catch (_: Exception) {
                // the layout as it is stays
            }
        }
    }

    /** Settings changed the fit on disk: nothing made before is right any more. */
    fun forget() {
        cache.clear()
        lastMade = null
        seq++
    }

    /** Runs small layout work (refitting key shapes) on the same thread. */
    val executor get() = worker

    fun close() {
        worker.shutdown()
    }

    companion object {
        private const val KEEP = 6

        /** The two-thumb layout last used on a screen, or the one it starts with. */
        fun wideMode(prefs: Prefs, s: Screen): Mode =
            LayoutEngine.modeCycle(s.display).firstOrNull { it.name == prefs.wideModeFor(s.posture.id) && (it == Mode.SPLIT || it == Mode.FULL) } ?: LayoutEngine.defaultMode(s.display)

        /**
         * A layout read from storage, or solved. Tens of milliseconds, so not on the main thread.
         * Anyone who changes and saves it must bump Prefs.ergoVersion after, or a keyboard that is
         * already open will write its own copy back over it.
         */
        fun engine(context: Context, prefs: Prefs, s: Screen, mode: Mode = LayoutEngine.modeFor(prefs, s.posture, s.display)): LayoutEngine {
            LayoutStore(context).keepFromBefore(s.posture.id, LayoutEngine.modeFor(prefs, s.posture, s.display), s.display, prefs)
            val e = LayoutEngine(context, prefs)
            e.open(s.posture, s.display, mode, reserve(e.store, s, mode))
            return e
        }

        /**
         * The room under the keys. A layout stays where these thumbs know it, whatever the navigation
         * bar does: some apps hide it for a moment, and before the keyboard's window is up nobody
         * knows how high it is. Only while the bar would cover the keys are they held above it.
         */
        fun reserve(store: LayoutStore, s: Screen, mode: Mode): Double {
            val own = store.savedReserve(s.posture.id, mode.name, s.display)?.takeIf { it in LayoutEngine.ROOM } ?: return s.reserveMm(mode)
            val nav = s.navPx / s.display.pxPerMmY.toDouble()
            return if (own >= nav) own else nav + 1.5
        }
    }
}
