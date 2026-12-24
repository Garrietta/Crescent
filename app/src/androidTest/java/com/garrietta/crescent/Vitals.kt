package com.garrietta.crescent

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Debug
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.util.Printer
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.view.inspector.WindowInspector
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.garrietta.crescent.lab.LabActivity
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Times the keyboard from the outside, the same way for any version of it: how long the main
 * thread is busy per keystroke, how much is allocated, how long a tap takes to become text, and
 * how long opening the keyboard and changing layout block it.
 */
@RunWith(AndroidJUnit4::class)
class Vitals {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ui = inst.uiAutomation
    private val ctx: Context get() = inst.targetContext

    private fun sh(cmd: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(cmd)).bufferedReader().readText().trim()

    private fun <T> onMain(f: () -> T): T {
        var r: Result<T>? = null
        inst.runOnMainSync { r = runCatching(f) }
        return r!!.getOrThrow()
    }

    /** Main-thread message durations while something runs. */
    private class Busy : Printer {
        private var t0 = 0L
        val ms = ArrayList<Double>()
        override fun println(x: String?) {
            if (x == null) return
            if (x.startsWith(">>>>>")) t0 = System.nanoTime()
            else if (t0 != 0L) synchronized(ms) { ms.add((System.nanoTime() - t0) / 1e6) }
        }
        fun total() = synchronized(ms) { ms.sum() }
        fun worst() = synchronized(ms) { ms.maxOrNull() ?: 0.0 }
    }

    /** Where the main thread is, looked at every few milliseconds: which of our own steps a slow opening is spent in. */
    private inner class Watch : Thread("watch") {
        private val seen = HashMap<String, Int>()
        private var looks = 0
        @Volatile var on = true

        override fun run() {
            val who = Looper.getMainLooper().thread
            while (on) {
                val st = who.stackTrace
                if (st.isNotEmpty() && !(st[0].className == "android.os.MessageQueue" && st[0].methodName == "nativePollOnce")) {
                    looks++
                    val ours = st.filter { it.className.startsWith("com.garrietta.crescent") }.map { it.className.substringAfterLast('.').substringBefore('$') + "." + it.methodName }
                    val top = st[0].className.substringAfterLast('.') + "." + st[0].methodName
                    val path = if (ours.isEmpty()) "android: " + (st.firstOrNull { f -> f.methodName in ANDROID_STEPS }?.methodName ?: top) else (ours.takeLast(1) + ours.take(2).reversed()).distinct().joinToString(" > ") + " [" + top + "]"
                    seen[path] = (seen[path] ?: 0) + 1
                }
                sleep(3)
            }
        }

        fun tell(label: String) {
            on = false
            join()
            for ((k, n) in seen.entries.sortedByDescending { it.value }.take(16)) out("$label %3d%% of %d looks: %s".format(100 * n / maxOf(1, looks), looks, k))
        }
    }

    private fun measured(f: () -> Unit): Busy {
        val b = Busy()
        onMain { Looper.getMainLooper().setMessageLogging(b) }
        f()
        onMain { Looper.getMainLooper().setMessageLogging(null) }
        return b
    }

    private fun find(v: View, name: String): View? {
        if (v.javaClass.simpleName == name && v.isShown && v.height > 0) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), name)?.let { return it }
        return null
    }

    private fun board(): View {
        val end = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < end) {
            onMain { WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { find(it, "KeyboardView") } }?.let { return it }
            SystemClock.sleep(30)
        }
        error("keyboard never showed")
    }

    private fun tap(x: Float, y: Float, hold: Long = 28) {
        val t = SystemClock.uptimeMillis()
        val d = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0)
        d.source = InputDevice.SOURCE_TOUCHSCREEN
        ui.injectInputEvent(d, true); d.recycle()
        SystemClock.sleep(hold)
        val u = MotionEvent.obtain(t, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0)
        u.source = InputDevice.SOURCE_TOUCHSCREEN
        ui.injectInputEvent(u, true); u.recycle()
    }

    private fun spots(text: String): Map<Char, FloatArray> {
        val v = board()
        return onMain { VitalsProbe.spots(v, text.toSet()) }
    }

    private fun pct(xs: List<Double>, p: Double): Double {
        if (xs.isEmpty()) return 0.0
        val s = xs.sorted()
        return s[((s.size - 1) * p).toInt()]
    }

    private fun out(s: String) = android.util.Log.i("VITALS", s)

    /** [w] = 0 leaves the screen as it is. In a [quiet] field nothing of it is learned. */
    internal fun run(label: String, w: Int, h: Int, quiet: Boolean = false) {
        if (w > 0) {
            sh("wm size ${w}x$h"); sh("wm density 420"); SystemClock.sleep(2500)
        }
        sh("ime enable com.garrietta.crescent/.CrescentIME")
        sh("ime set com.garrietta.crescent/.CrescentIME")
        val act = inst.startActivitySync(Intent(ctx, LabActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as LabActivity
        SystemClock.sleep(1000)
        val field = act.fields.getValue("multiline")
        if (quiet) onMain { field.imeOptions = field.imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
        val imm = act.getSystemService(InputMethodManager::class.java)!!
        // on a fresh install Android can take a while to notice the field; asking too early asks nobody
        onMain { field.requestFocus() }
        val served = SystemClock.uptimeMillis() + 15000
        while (!onMain { imm.isActive(field) && act.hasWindowFocus() } && SystemClock.uptimeMillis() < served) SystemClock.sleep(50)

        // opening the keyboard: first time, then warm
        for (k in 0 until 4) {
            val t0 = SystemClock.uptimeMillis()
            var shown = 0L
            val watch = if (k == 0) Watch().apply { start() } else null
            val b = measured {
                onMain { field.requestFocus(); imm.showSoftInput(field, 0) }
                board()
                shown = SystemClock.uptimeMillis() - t0
                SystemClock.sleep(900)
            }
            out("$label open#$k visible=${shown}ms busy=%.0fms worst=%.0fms".format(b.total(), b.worst()))
            watch?.tell("$label open#0")
            if (k < 3) { onMain { imm.hideSoftInputFromWindow(field.windowToken, 0) }; SystemClock.sleep(700) }
        }

        // typing
        val text = "the quick brown fox jumps over the lazy dog and then we went home for dinner with some friends "
        val spots = spots(text)
        val changes = ArrayList<Long>()
        onMain {
            field.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { synchronized(changes) { changes.add(SystemClock.uptimeMillis()) } }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        // warm up the runtime first
        for (c in text) spots[c]?.let { tap(it[0], it[1], 12); SystemClock.sleep(20) }
        SystemClock.sleep(600)
        val lat = ArrayList<Double>()
        var n = 0
        sh("dumpsys gfxinfo ${ctx.packageName} reset")
        Debug.getRuntimeStats()
        val a0 = Debug.getRuntimeStat("art.gc.bytes-allocated").toLong()
        val b = measured {
            for (c in text + text) {
                val p = spots[c] ?: continue
                synchronized(changes) { changes.clear() }
                val t = SystemClock.uptimeMillis()
                tap(p[0], p[1], 24)
                n++
                val end = t + 400
                while (SystemClock.uptimeMillis() < end && synchronized(changes) { changes.isEmpty() }) SystemClock.sleep(1)
                synchronized(changes) { changes.firstOrNull() }?.let { lat.add((it - t).toDouble()) }
                SystemClock.sleep(35)
            }
        }
        val alloc = Debug.getRuntimeStat("art.gc.bytes-allocated").toLong() - a0
        out("$label typing keys=$n busy/key=%.2fms worst=%.1fms p99msg=%.1fms tapToText p50=%.0fms p95=%.0fms alloc/key=%.1fKB".format(
            b.total() / n, b.worst(), pct(b.ms, 0.99), pct(lat, 0.5), pct(lat, 0.95), alloc / 1024.0 / n))
        // the frames themselves, as Android counts them
        val frames = sh("dumpsys gfxinfo ${ctx.packageName}")
        fun stat(name: String) = Regex("(?m)^" + Regex.escape(name) + ": (.*)$").find(frames)?.groupValues?.get(1)?.trim() ?: "?"
        out("$label frames=${stat("Total frames rendered")} for $n keys p50=${stat("50th percentile")} p90=${stat("90th percentile")} gpu p50=${stat("50th gpu percentile")} p90=${stat("90th gpu percentile")} slow: ui=${stat("Number Slow UI thread")} uploads=${stat("Number Slow bitmap uploads")} draw=${stat("Number Slow issue draw commands")}")
        // once more with nothing watching: the watching makes garbage of its own
        val a1 = Debug.getRuntimeStat("art.gc.bytes-allocated").toLong()
        var quiet = 0
        for (c in text) spots[c]?.let { tap(it[0], it[1], 24); SystemClock.sleep(60); quiet++ }
        out("$label garbage/key=%.1fKB, the app typed into included".format((Debug.getRuntimeStat("art.gc.bytes-allocated").toLong() - a1) / 1024.0 / quiet))
        // what the app typed into makes by itself: the same letters, put there without a keyboard
        val a2 = Debug.getRuntimeStat("art.gc.bytes-allocated").toLong()
        for (c in text) { onMain { field.append(c.toString()) }; SystemClock.sleep(60) }
        out("$label garbage/letter without a keyboard=%.1fKB".format((Debug.getRuntimeStat("art.gc.bytes-allocated").toLong() - a2) / 1024.0 / text.length))
        out("$label text=" + onMain { field.text.toString().takeLast(100).replace('\n', '|') })

        // changing layout
        val bs = ArrayList<Busy>()
        for (k in 0 until 4) {
            var ok = false
            val watch = if (k == 0) Watch().apply { start() } else null
            bs.add(measured { onMain { ok = VitalsProbe.nextLayout(boardNow()) }; SystemClock.sleep(1100) })
            watch?.tell("$label layoutSwitch#0")
            if (!ok) break
        }
        if (bs.isNotEmpty()) out("$label layoutSwitch worst=" + bs.joinToString("/") { "%.0f".format(it.worst()) } + "ms busy=" + bs.joinToString("/") { "%.0f".format(it.total()) } + "ms")

        val r = Rect()
        onMain { boardNow().getGlobalVisibleRect(r) }
        val mem = Debug.MemoryInfo()
        Debug.getMemoryInfo(mem)
        out("$label pss=${mem.totalPss / 1024}MB java=${mem.getMemoryStat("summary.java-heap")}KB native=${mem.getMemoryStat("summary.native-heap")}KB graphics=${mem.getMemoryStat("summary.graphics")}KB height=${r.height()}")
        onMain { act.finish() }
        SystemClock.sleep(600)
    }

    private companion object {
        val ANDROID_STEPS = setOf("performMeasure", "performLayout", "performDraw", "inflate", "setView", "relayoutWindow", "handleCreateService", "attach", "show", "startInputOrWindowGainedFocus")
    }

    private fun boardNow(): View = WindowInspector.getGlobalWindowViews().firstNotNullOf { find(it, "KeyboardView") }

    @Test fun cover() = run("cover", 1248, 1972)
    @Test fun main() {
        run("main", 2392, 1804)
        sh("wm size reset"); sh("wm density reset")
    }
}
