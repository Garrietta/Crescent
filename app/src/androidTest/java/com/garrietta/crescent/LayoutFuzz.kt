package com.garrietta.crescent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.garrietta.crescent.core.LayoutSolver.Mode
import com.garrietta.crescent.core.PadChoice
import com.garrietta.crescent.core.TapLabeler
import com.garrietta.crescent.core.ThumbProfile
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Proxy
import java.util.Random

/** Random hands, typing tests and settings, through every layout: finds what makes a layout switch fail. */
@RunWith(AndroidJUnit4::class)
class LayoutFuzz {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context get() = inst.targetContext
    private val seen = HashMap<String, Int>()
    private var steps = 0

    private fun sh(cmd: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).bufferedReader().readText().trim()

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

    private fun step(where: String, seed: Int, f: () -> Unit): Boolean {
        var ok = true
        inst.runOnMainSync {
            try { f() } catch (e: Throwable) { ok = false; report(where, seed, e) }
        }
        steps++
        return ok
    }

    private fun prepare(r: Random, fresh: Boolean) {
        val prefs = Prefs(ctx)
        val p = Posture.current(ctx)
        val d = DisplayMm.of(ctx)
        val store = ErgoStore(ctx)
        store.forgetCalibration(p.id)
        store.forgetLearning(p.id)
        prefs.tileKeys = r.nextInt(3) != 0
        prefs.freeform = r.nextBoolean()
        prefs.trapezoidShape = r.nextBoolean()
        prefs.baseplate = r.nextBoolean()
        prefs.backdrop = listOf("pads", "slab", "none")[r.nextInt(3)]
        prefs.shapedBackground = r.nextInt(4) != 0
        prefs.keyScale = 0.8f + 0.5f * r.nextFloat()
        prefs.keyHeight = 0.8f + 0.5f * r.nextFloat()
        prefs.keyWidth = 0.8f + 0.5f * r.nextFloat()
        if (!fresh) {
            fun hand(right: Boolean) = ThumbProfile.defaults(right, d.widthMm, d.heightMm).apply {
                calibrated = true
                pivotX += (r.nextGaussian() * 6)
                pivotY += (r.nextGaussian() * 6)
            }
            store.saveProfiles(p.id, hand(false), hand(true))
            prefs.setSplitRowsFor(p.id, intArrayOf(4 + r.nextInt(3), 4 + r.nextInt(2), 3 + r.nextInt(3)))
            prefs.setSplitSharedFor(p.id, booleanArrayOf(r.nextBoolean(), r.nextBoolean(), r.nextBoolean()))
        }
        prefs.bumpErgo()
    }

    /** Types a phrase with a drift and spread of its own, as a person would. */
    private fun fakeTest(engine: ErgoEngine, prefs: Prefs, r: Random) {
        val phrases = listOf("the quick brown fox jumps over the lazy dog", "pack my box with five dozen jugs",
            "thanks for getting back to me about this", "we could try that new place tonight")
        val dx = r.nextGaussian() * 2.5
        val dy = r.nextGaussian() * 2.5
        val results = ArrayList<TapLabeler.Result>()
        val labeled = ArrayList<TapLabeler.Sample>()
        var t = System.currentTimeMillis()
        for (ph in phrases) {
            val ev = ArrayList<TapLabeler.Event>()
            var last = engine.display.widthMm / 2
            for (c in ph) {
                val slot = engine.slotForChar(c, last) ?: continue
                val k = engine.placed(slot) ?: continue
                val x = k.x + dx + r.nextGaussian() * 1.6
                val y = k.y + dy + r.nextGaussian() * 1.6
                last = x
                t += 120 + r.nextInt(120)
                val hit = engine.layout.minByOrNull { Math.hypot(it.x - x, it.y - y) } ?: continue
                val label = Pages.letters[hit.slot]?.label ?: ""
                val ch = if (label.length == 1) label[0] else if (hit.slot.startsWith("space")) ' ' else c
                ev.add(TapLabeler.Event(TapLabeler.CHAR, hit.slot, ch, x, y, t, 0.3, if (x > engine.display.widthMm / 2) 0.95 else 0.05))
                if (ch != c && r.nextBoolean()) {
                    t += 150
                    ev.add(TapLabeler.Event(TapLabeler.DELETE, "del", ' ', x, y, t, 0.3, 0.9))
                    t += 150
                    ev.add(TapLabeler.Event(TapLabeler.CHAR, slot, c, k.x, k.y, t, 0.3, 0.9))
                }
            }
            val res = engine.labeler().label(ph, ev)
            results.add(res)
            labeled.addAll(res.samples)
        }
        val rec = engine.recordTest(results, 40.0, 92.0, t - 60000)
        engine.previewFit(labeled)
        val pid = Posture.current(ctx).id
        val verdicts = if (engine.mode == Mode.SPLIT)
            PadChoice.decide(prefs.splitRowsFor(pid), prefs.splitSharedFor(pid), engine.padHistoryEvidence()) else emptyList()
        val reach = engine.reachFit(labeled, rec.time)
        engine.describeReach(reach)
        engine.previewReach(reach)
        engine.ingestTest(labeled)
        engine.applyReachFit(reach)
        engine.tuneNow(3)
        val moves = verdicts.filter { it.moves() }
        if (moves.isNotEmpty()) {
            val sp = prefs.splitRowsFor(pid)
            val shd = prefs.splitSharedFor(pid)
            for (v in moves) { sp[v.row] = v.newSplit; shd[v.row] = v.newShared }
            prefs.setSplitRowsFor(pid, sp)
            prefs.setSplitSharedFor(pid, shd)
        }
        prefs.bumpErgo()
        engine.refresh(prefs.reserveMm(pid).toDouble())
        engine.reviewSnapshot()
        engine.markTestApplied(rec.time, "fuzz")
    }

    private fun push(v: KeyboardView, engine: ErgoEngine, prefs: Prefs, page: Page) {
        val hits = HashMap<String, DoubleArray>()
        for (q in engine.layout) hits[q.slot] = engine.touchModelMm(q.slot)
        v.tileKeys = prefs.tileKeys
        v.freeform = prefs.freeform
        v.backdrop = prefs.backdrop
        v.shaped = prefs.shapedBackground
        v.setLayout(engine.visualLayout(!prefs.tileKeys), Pages.forPage(page), hits, engine.display, engine.topEdgeMm(),
            2f, engine.mode, KbTheme.from(ctx, prefs), engine.calibrated, engine.tiles, engine.reachArcs(), engine.fitted)
        v.baseplate = prefs.baseplate
        v.trapezoidShape = prefs.trapezoidShape
        v.lettersPage = page == Page.LETTERS
    }

    private fun draw(v: KeyboardView, w: Int) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val b = Bitmap.createBitmap(maxOf(1, v.width / 4), maxOf(1, v.height / 4), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.scale(0.25f, 0.25f)
        v.draw(c)
        b.recycle()
        v.touchRegion()
    }

    private fun poke(v: KeyboardView, r: Random) {
        val t = SystemClock.uptimeMillis()
        repeat(6) { i ->
            val x = r.nextFloat() * v.width
            val y = r.nextFloat() * v.height
            val down = MotionEvent.obtain(t + i * 100L, t + i * 100L, MotionEvent.ACTION_DOWN, x, y, 0)
            v.dispatchTouchEvent(down); down.recycle()
            repeat(r.nextInt(6)) { j ->
                val mv = MotionEvent.obtain(t + i * 100L, t + i * 100L + j * 8, MotionEvent.ACTION_MOVE,
                    x + r.nextFloat() * 300 - 150, y + r.nextFloat() * 200 - 100, 0)
                v.dispatchTouchEvent(mv); mv.recycle()
            }
            val up = MotionEvent.obtain(t + i * 100L, t + i * 100L + 60,
                if (r.nextInt(8) == 0) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, x, y, 0)
            v.dispatchTouchEvent(up); up.recycle()
        }
    }

    private fun hunt(label: String, from: Int, count: Int) {
        for (seed in from until from + count) {
            val r = Random(seed.toLong())
            step("prepare", seed) { prepare(r, seed % 7 == 0) }
            val prefs = Prefs(ctx)
            var engine: ErgoEngine? = null
            var view: KeyboardView? = null
            step("view", seed) {
                engine = ErgoEngine(ctx, prefs)
                val quiet = Proxy.newProxyInstance(KeyboardView.Listener::class.java.classLoader, arrayOf(KeyboardView.Listener::class.java)) { _, m, _ ->
                    when (m.returnType) {
                        Boolean::class.javaPrimitiveType -> false
                        Int::class.javaPrimitiveType -> 0
                        Double::class.javaPrimitiveType -> 0.5
                        Float::class.javaPrimitiveType -> 0f
                        else -> null
                    }
                } as KeyboardView.Listener
                view = KeyboardView(ctx, quiet)
            }
            val e = engine ?: continue
            val v = view ?: continue
            val w = ctx.resources.displayMetrics.widthPixels
            val cycle = ErgoEngine.modeCycle(DisplayMm.of(ctx))
            for (i in 0 until cycle.size + 2) {
                val m = cycle[(seed + i) % cycle.size]
                val pid = Posture.current(ctx).id
                step("save before $m", seed) { e.save(); prefs.setModeFor(pid, m.name) }
                step("refresh $m", seed) { e.refresh(prefs.reserveMm(pid).toDouble()) }
                step("push $m", seed) { push(v, e, prefs, if (r.nextInt(5) == 0) Page.SYMBOLS else Page.LETTERS) }
                step("draw $m", seed) { draw(v, w) }
                step("touch $m", seed) { poke(v, r) }
                if (r.nextInt(2) == 0) {
                    step("test $m", seed) { fakeTest(e, prefs, r) }
                    step("push after test $m", seed) { push(v, e, prefs, Page.LETTERS) }
                    step("draw after test $m", seed) { draw(v, w) }
                }
                val keys = v.keys.size
                val bad = e.layout.count { !it.x.isFinite() || !it.y.isFinite() || !it.w.isFinite() || !it.h.isFinite() }
                if (bad > 0 || keys < 28) android.util.Log.e("CRESCENT", "FUZZ ODD $label seed=$seed $m keys=$keys bad=$bad")
            }
        }
        android.util.Log.i("CRESCENT", "FUZZ $label done seeds=$count steps=$steps distinct=${seen.size} $seen")
    }

    @Test fun cover() {
        sh("wm size 1248x1972"); sh("wm density 420"); SystemClock.sleep(2500)
        hunt("cover", 0, 40)
        if (seen.isNotEmpty()) throw AssertionError(seen.toString())
    }

    @Test fun main() {
        sh("wm size 2392x1804"); sh("wm density 420"); SystemClock.sleep(2500)
        hunt("main", 1000, 40)
        sh("wm size reset"); sh("wm density reset")
        if (seen.isNotEmpty()) throw AssertionError(seen.toString())
    }
}
