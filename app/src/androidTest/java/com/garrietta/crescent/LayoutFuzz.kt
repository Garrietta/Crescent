package com.garrietta.crescent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.garrietta.crescent.core.PadChoice
import com.garrietta.crescent.core.TapLabeler
import com.garrietta.crescent.core.ThumbProfile
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.design.Theme
import com.garrietta.crescent.input.Field
import com.garrietta.crescent.keyboard.Board
import com.garrietta.crescent.keyboard.KeyKind
import com.garrietta.crescent.keyboard.KeyboardDeck
import com.garrietta.crescent.keyboard.Pages
import com.garrietta.crescent.keyboard.Tool
import com.garrietta.crescent.layout.LayoutEngine
import com.garrietta.crescent.layout.LayoutRepository
import com.garrietta.crescent.layout.LayoutStore
import com.garrietta.crescent.layout.Mode
import com.garrietta.crescent.layout.Posture
import com.garrietta.crescent.layout.Ready
import com.garrietta.crescent.layout.Screen
import com.garrietta.crescent.settings.StillKeys
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Random

/**
 * Random hands, sizes, splits and typing tests through every layout, opened the way the keyboard
 * opens them, drawn and touched. Whatever this finds, somebody's thumbs would have found.
 */
@RunWith(AndroidJUnit4::class)
class LayoutFuzz {
    private val d = Driver()
    private val ctx: Context get() = d.ctx
    private val seen = HashMap<String, Int>()
    private var steps = 0

    private fun report(where: String, seed: Int, e: Throwable) {
        val root = generateSequence(e) { it.cause }.last()
        val at = root.stackTrace.firstOrNull { it.className.contains("crescent") }
        val key = "${root.javaClass.simpleName} ${at?.fileName}:${at?.lineNumber}"
        val n = (seen[key] ?: 0) + 1
        seen[key] = n
        if (n > 1) return
        android.util.Log.e("CRESCENT", "FUZZ $where seed=$seed $key ${root.message}")
        root.stackTrace.take(14).forEach { android.util.Log.e("CRESCENT", "FUZZ    at $it") }
    }

    private fun <T> step(where: String, seed: Int, main: Boolean = true, f: () -> T): T? {
        steps++
        return try {
            if (main) d.onMain(f) else f()
        } catch (e: Throwable) {
            report(where, seed, e)
            null
        }
    }

    private fun prepare(r: Random, fresh: Boolean) {
        val prefs = Prefs(ctx)
        val s = Screen.of(ctx)
        val store = LayoutStore(ctx)
        store.forgetCalibration(s.posture.id)
        store.forgetLearning(s.posture.id)
        // settings as older builds could leave them, looks that are gone included
        prefs.tileKeys = r.nextInt(3) == 0
        prefs.freeform = r.nextBoolean()
        prefs.background = listOf("pads", "flow", "solid")[r.nextInt(3)]
        prefs.finish = if (r.nextInt(3) == 0) "pebble" else "moonstone"
        prefs.numberRow = r.nextInt(3) == 0
        prefs.convergingRows = r.nextInt(3) == 0
        prefs.verticalCenterSpace = r.nextInt(3) == 0
        prefs.sculpt = 1.6f * r.nextFloat()
        prefs.evenKeys = r.nextInt(3) == 0
        prefs.setKeyScaleFor(s.posture.id, 0.8f + 0.5f * r.nextFloat())
        prefs.setKeyHeightFor(s.posture.id, 0.85f + 0.4f * r.nextFloat())
        prefs.setKeyWidthFor(s.posture.id, 0.85f + 0.4f * r.nextFloat())
        if (!fresh) {
            fun hand(right: Boolean) = ThumbProfile.defaults(right, s.display.widthMm, s.display.heightMm).apply {
                calibrated = true
                pivotX += r.nextGaussian() * 6
                pivotY += r.nextGaussian() * 6
            }
            store.saveProfiles(s.posture.id, hand(false), hand(true))
            prefs.setSplitRowsFor(s.posture.id, intArrayOf(4 + r.nextInt(3), 4 + r.nextInt(2), 3 + r.nextInt(3)))
            prefs.setSplitSharedFor(s.posture.id, booleanArrayOf(r.nextBoolean(), r.nextBoolean(), r.nextBoolean()))
        }
        prefs.bumpErgo()
    }

    /** Types a few lines with a drift and spread of its own, as a person would, and applies the result. */
    private fun typingTest(e: LayoutEngine, prefs: Prefs, r: Random) {
        val lines = listOf("the quick brown fox jumps over the lazy dog", "pack my box with five dozen jugs",
            "thanks for getting back to me about this", "we could try that new place tonight")
        val test = com.garrietta.crescent.studio.TypingTest(e, lines, System.currentTimeMillis())
        val dx = r.nextGaussian() * 2.5
        val dy = r.nextGaussian() * 2.5
        var t = System.currentTimeMillis()
        for (line in lines) {
            test.typing(t)
            var last = e.display.widthMm / 2
            for (c in line) {
                val slot = e.slotForChar(c, last) ?: continue
                val k = e.placed(slot) ?: continue
                val x = k.x + dx + r.nextGaussian() * 1.6
                val y = k.y + dy + r.nextGaussian() * 1.6
                last = x
                t += 120 + r.nextInt(120)
                val hit = e.layout.minByOrNull { Math.hypot(it.x - x, it.y - y) } ?: continue
                val label = Pages.letters[hit.slot]?.label ?: ""
                val ch = if (label.length == 1) label[0] else c
                test.tap(TapLabeler.Event(TapLabeler.CHAR, hit.slot, ch, x, y, t, 0.3, if (x > e.display.widthMm / 2) 0.95 else 0.05))
                if (ch != c && r.nextBoolean()) {
                    t += 150
                    test.tap(TapLabeler.Event(TapLabeler.DELETE, "r2c8", '\b', x, y, t, 0.3, 0.9))
                    t += 150
                    test.tap(TapLabeler.Event(TapLabeler.CHAR, slot, c, k.x, k.y, t, 0.3, 0.9))
                }
            }
            test.finishLine(t, false)
        }
        val report = com.garrietta.crescent.studio.TestReport(e, prefs, test)
        check(report.then.isNotEmpty())
        if (r.nextInt(4) != 0) report.apply()
        e.reviewSnapshot()
    }

    private fun draw(deck: KeyboardDeck, w: Int) {
        deck.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        deck.layout(0, 0, deck.measuredWidth, deck.measuredHeight)
        check(deck.height > 300) { "only ${deck.height} px tall" }
        val b = Bitmap.createBitmap(maxOf(1, deck.width / 4), maxOf(1, deck.height / 4), Bitmap.Config.ARGB_8888)
        Canvas(b).apply { scale(0.25f, 0.25f) }.let(deck::draw)
        b.recycle()
        deck.touchRegion()
    }

    private fun poke(deck: KeyboardDeck, r: Random) {
        val t = SystemClock.uptimeMillis()
        val v = deck.keys
        repeat(6) { i ->
            val x = r.nextFloat() * v.width
            val y = r.nextFloat() * v.height
            fun send(a: Int, at: Long, px: Float, py: Float) = MotionEvent.obtain(t + i * 100L, t + i * 100L + at, a, px, py, 0).let { v.onTouchEvent(it); it.recycle() }
            send(MotionEvent.ACTION_DOWN, 0, x, y)
            repeat(r.nextInt(6)) { j -> send(MotionEvent.ACTION_MOVE, j * 8L, x + r.nextFloat() * 300 - 150, y + r.nextFloat() * 200 - 100) }
            send(if (r.nextInt(8) == 0) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, 60, x, y)
        }
    }

    private fun hunt(label: String, from: Int, count: Int) {
        val lost = ArrayList<String>()
        for (seed in from until from + count) {
            val r = Random(seed.toLong())
            step("prepare", seed) { prepare(r, seed % 7 == 0) }
            val prefs = Prefs(ctx)
            val deck = step("view", seed) { KeyboardDeck(ctx, StillKeys, StillKeys).apply { keys.arcTools = Tool.arc(prefs.arcTools); setTheme(Theme.from(ctx, prefs)) } } ?: continue
            val s = Screen.of(ctx)
            val cycle = LayoutEngine.modeCycle(s.display)
            for (i in 0 until cycle.size + 2) {
                val m = cycle[(seed + i) % cycle.size]
                if (i % 3 == 2) {
                    prefs.evenKeys = !prefs.evenKeys
                    prefs.bumpErgo()
                }
                val e = step("open $m", seed, false) { LayoutRepository.engine(ctx, prefs, s, m) } ?: continue
                val ready = Ready(s, e, prefs.finish == "pebble", prefs.numberRow, prefs.background != "solid", LayoutRepository.wideMode(prefs, s), "fuzz")
                val board = Board.entries[if (r.nextInt(3) == 0) r.nextInt(Board.entries.size) else 0]
                val scene = step("build $m $board", seed, false) { ready.scene(board, Field.Address.NONE) } ?: continue
                step("show $m $board", seed) { deck.show(scene, false); draw(deck, s.widthPx); poke(deck, r) }
                for (k in scene.keys) if (!k.cx.isFinite() || !k.cy.isFinite() || k.cx < 0 || k.cx > scene.width || k.cy < 0 || k.cy > scene.height)
                    lost.add("$label seed $seed $m $board: ${k.id} at ${k.cx}, ${k.cy} of ${scene.width} x ${scene.height}")
                // every letter can still be typed: a touch in the middle of a stone is that stone
                if (board == Board.LETTERS) for (k in scene.keys) if (k.cap.kind == KeyKind.CHAR && scene.literal(k.cx, k.cy, 10f)?.id != k.id)
                    lost.add("$label seed $seed $m: touching ${k.cap.label} gives ${scene.literal(k.cx, k.cy, 10f)?.cap?.label}")
                if (r.nextInt(2) == 0) step("test $m", seed, false) { typingTest(e, prefs, r) }
                step("save $m", seed, false) { e.save() }
            }
        }
        lost.take(20).forEach { android.util.Log.e("CRESCENT", "FUZZ LOST $it") }
        android.util.Log.i("CRESCENT", "FUZZ $label done hands=$count steps=$steps distinct=${seen.size} lost=${lost.size} $seen")
        if (seen.isNotEmpty() || lost.isNotEmpty()) throw AssertionError("$seen ${lost.take(5)}")
    }

    private fun clean() {
        val p = Prefs(ctx)
        p.sp.edit().clear().commit()
        val s = LayoutStore(ctx)
        for (q in Posture.ALL) s.forgetCalibration(q.id)
        java.io.File(ctx.filesDir, "tests_cover_port.json").delete()
        java.io.File(ctx.filesDir, "tests_main_land.json").delete()
    }

    @Test fun folded() { try { d.folded(); hunt("cover", 0, 12) } finally { clean(); d.reset() } }
    @Test fun unfolded() { try { d.unfolded(); hunt("main", 1000, 12) } finally { clean(); d.reset() } }
}
