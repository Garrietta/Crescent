package com.garrietta.crescent

import android.content.Context
import android.content.Intent
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.view.inspector.WindowInspector
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.garrietta.crescent.core.ThumbProfile
import com.garrietta.crescent.lab.LabActivity
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/** Presses the layout button through every layout on both screens and reports what breaks. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LayoutSwitchHunt {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ui = inst.uiAutomation
    private val ctx: Context get() = inst.targetContext

    private fun sh(cmd: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(cmd)).bufferedReader().readText().trim()

    private fun shot(name: String) {
        SystemClock.sleep(350)
        sh("screencap -p /data/local/tmp/shots/$name.png")
    }

    private fun <T> onMain(f: () -> T): T {
        var r: Result<T>? = null
        inst.runOnMainSync { r = runCatching(f) }
        return r!!.getOrThrow()
    }

    private fun find(v: View): KeyboardView? {
        if (v is KeyboardView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun kv(): KeyboardView? = onMain {
        WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { find(it) }?.takeIf { it.isShown && it.height > 0 }
    }

    private fun waitKv(): KeyboardView {
        val end = SystemClock.uptimeMillis() + 8000
        while (SystemClock.uptimeMillis() < end) {
            kv()?.let { return it }
            SystemClock.sleep(100)
        }
        error("keyboard never showed")
    }

    private fun tap(x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        for ((a, dt) in listOf(MotionEvent.ACTION_DOWN to 0L, MotionEvent.ACTION_UP to 45L)) {
            if (dt > 0) SystemClock.sleep(dt)
            val e = MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, x, y, 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN
            ui.injectInputEvent(e, true)
            e.recycle()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun strip(v: KeyboardView, action: KeyboardView.StripAction): FloatArray? = onMain {
        val f = KeyboardView::class.java.getDeclaredField("stripRects").apply { isAccessible = true }
        val r = (f.get(v) as Map<KeyboardView.StripAction, RectF>)[action] ?: return@onMain null
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        floatArrayOf(loc[0] + r.centerX(), loc[1] + r.centerY())
    }

    private fun type(v: KeyboardView, s: String) {
        for (c in s) {
            val p = onMain {
                val loc = IntArray(2)
                v.getLocationOnScreen(loc)
                v.keys.firstOrNull { it.cap.label.equals(c.toString(), true) || (c == ' ' && it.cap.kind == KeyKind.SPACE) }
                    ?.let { floatArrayOf(loc[0] + it.labelX, loc[1] + it.labelY) }
            } ?: continue
            tap(p[0], p[1])
            SystemClock.sleep(60)
        }
    }

    private fun log(s: String) = sh("log -t HUNT $s".replace("(", "[").replace(")", "]").replace("'", ""))

    private fun run(label: String, prepare: () -> Unit) {
        sh("ime enable com.garrietta.crescent/.CrescentIME")
        sh("ime set com.garrietta.crescent/.CrescentIME")
        CrashLog.clear(ctx)
        prepare()
        val act = inst.startActivitySync(Intent(ctx, LabActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as LabActivity
        SystemClock.sleep(800)
        val field = act.fields.getValue("text")
        onMain {
            field.requestFocus()
            act.getSystemService(InputMethodManager::class.java)!!.showSoftInput(field, 0)
        }
        var v = waitKv()
        SystemClock.sleep(900)
        log("$label mode=${v.mode} size=${v.width}x${v.height} crash=${CrashLog.read(ctx).length}")
        shot("${label}_0_${v.mode}")
        for (i in 1..5) {
            v = waitKv()
            val p = strip(v, KeyboardView.StripAction.MODE)
            if (p == null) { log("$label no mode button"); break }
            tap(p[0], p[1])
            SystemClock.sleep(1100)
            v = waitKv()
            val crash = CrashLog.read(ctx)
            log("$label step=$i mode=${v.mode} keys=${v.keys.size} size=${v.width}x${v.height} crash=${crash.length}")
            if (crash.isNotEmpty()) crash.lineSequence().take(14).forEach { log("CRASH $it") }
            shot("${label}_${i}_${v.mode}")
            type(v, "hello ")
            SystemClock.sleep(200)
        }
        log("$label text=" + onMain { field.text.toString() })
        shot("${label}_9_end")
        onMain { act.finish() }
        SystemClock.sleep(500)
    }

    private fun size(w: Int, h: Int, density: Int) {
        sh("wm size ${w}x$h")
        sh("wm density $density")
        SystemClock.sleep(2500)
    }

    private fun calibrate(widened: Boolean) {
        // as setup and a couple of typing tests leave it: calibrated profiles, a reach change, shared letters
        val prefs = Prefs(ctx)
        val p = Posture.current(ctx)
        val d = DisplayMm.of(ctx)
        val l = ThumbProfile.defaults(false, d.widthMm, d.heightMm).apply { calibrated = true }
        val r = ThumbProfile.defaults(true, d.widthMm, d.heightMm).apply { calibrated = true }
        val store = ErgoStore(ctx)
        store.saveProfiles(p.id, l, r)
        if (widened) {
            l.pivotX -= 4; r.pivotX -= 4
            store.saveReach(p.id, l, r, "hunt")
            prefs.setSplitRowsFor(p.id, intArrayOf(5, 5, 4))
            prefs.setSplitSharedFor(p.id, booleanArrayOf(false, true, true))
        }
        prefs.bumpErgo()
    }

    @Test fun a_coverFresh() { size(1248, 1972, 420); run("cover") {} }
    @Test fun b_mainFresh() { size(2392, 1804, 420); run("main") {} }
    @Test fun c_coverCalibrated() { size(1248, 1972, 420); run("coverCal") { calibrate(false) } }
    @Test fun d_mainCalibrated() { size(2392, 1804, 420); run("mainCal") { calibrate(true) } }
    @Test fun e_mainKeycaps() {
        size(2392, 1804, 420)
        run("mainFreeform") { val p = Prefs(ctx); p.freeform = true; p.tileKeys = false; p.bumpErgo() }
        val p = Prefs(ctx); p.freeform = false
        sh("wm size reset"); sh("wm density reset")
    }
}
