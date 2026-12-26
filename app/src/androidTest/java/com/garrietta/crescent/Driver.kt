package com.garrietta.crescent

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import android.view.inspector.WindowInspector
import android.widget.EditText
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import com.garrietta.crescent.keyboard.KeyKind
import com.garrietta.crescent.keyboard.KeyboardDeck
import com.garrietta.crescent.keyboard.SceneKey
import com.garrietta.crescent.lab.LabActivity
import kotlin.math.abs

/** A person with a phone: folds it, opens fields, puts thumbs on keys, looks at the screen. Nothing here reaches past the glass except to look. */
class Driver {
    val inst = InstrumentationRegistry.getInstrumentation()
    private val ui = inst.uiAutomation
    val ctx: Context get() = inst.targetContext
    private val wrong = ArrayList<String>()

    fun sh(cmd: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(cmd)).bufferedReader().readText().trim()

    fun pause(ms: Long) = SystemClock.sleep(ms)

    fun <T> onMain(f: () -> T): T {
        var r: Result<T>? = null
        inst.runOnMainSync { r = runCatching(f) }
        return r!!.getOrThrow()
    }

    fun log(s: String) = Log.i("CRESCENT", s)

    /** Notes what is wrong and goes on, so one run finds everything there is to find. */
    fun check(what: String, ok: Boolean, detail: () -> String = { "" }) {
        val d = if (ok) "" else detail()
        log((if (ok) "ok    " else "WRONG ") + what + if (d.isEmpty()) "" else ": $d")
        if (!ok) wrong.add(if (d.isEmpty()) what else "$what: $d")
    }

    fun <T> same(what: String, want: T, got: T) = check(what, want == got) { "wanted <$want>, got <$got>" }

    fun finish() {
        val crash = CrashLog.read(ctx)
        if (crash.isNotBlank()) {
            crash.lineSequence().take(40).forEach { Log.e("CRESCENT", "REPORT $it") }
            wrong.add("a crash report was written: " + (crash.lineSequence().firstOrNull() ?: ""))
        }
        CrashLog.clear(ctx)
        if (wrong.isNotEmpty()) throw AssertionError(wrong.joinToString("\n"))
    }

    fun until(ms: Long = 6000, f: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < end) {
            if (onMain(f)) return true
            SystemClock.sleep(40)
        }
        return onMain(f)
    }

    fun shot(name: String) {
        pause(300)
        sh("screencap -p /data/local/tmp/shots/$name.png")
    }

    /**
     * Looks at the glass itself: every key has to be there to see, its stone and what it says.
     * (They once went missing while every other check was content: touching them still worked.)
     */
    fun whole(label: String) {
        pause(250)
        val px = ui.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        val blank = ArrayList<String>()
        val mute = ArrayList<String>()
        onMain {
            val d = deckNow() ?: return@onMain
            val at = IntArray(2).also { d.keys.getLocationOnScreen(it) }
            for (k in d.scene!!.keys) {
                fun look(u: Float, v: Float): Int = px.getPixel(
                    (at[0] + k.cx + u).toInt().coerceIn(0, px.width - 1), (at[1] + k.cy + v).toInt().coerceIn(0, px.height - 1))
                fun apart(a: Int, b: Int) = abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b))
                // from beside the letter down over the lower edge: without a stone that is all one colour
                val beside = -0.55f * k.hw
                val body = look(beside, 0f)
                if ((0..40).maxOf { apart(look(beside, k.hh * 1.2f * it / 40), body) } < 14) blank.add(k.id)
                // a letter or a sign stands out from the stone somewhere round the middle
                val r = minOf(k.hw, k.hh) * 0.55f
                val rim = -5 * ctx.resources.displayMetrics.density
                val marked = (-10..10).any { j ->
                    val v = r * j / 10
                    // no two stones have one shape: only where there is stone beside the letter can it stand out from it
                    k.outside(k.cx - 0.6f * k.hw, k.cy + v) < rim && look(-0.6f * k.hw, v).let { stone -> (-10..10).any { i -> apart(look(r * i / 10, v), stone) > 100 } }
                }
                if (!marked) mute.add(k.id)
            }
        }
        px.recycle()
        check("$label: every key is there to see", blank.isEmpty()) { blank.joinToString(" ") }
        check("$label: every key says what it is", mute.isEmpty()) { mute.joinToString(" ") }
    }

    /** A picture of the whole keyboard, and a look at whether it is whole. */
    fun portrait(name: String) {
        shot(name)
        whole(name)
    }

    // ------------------------------------------------------------------ the phone

    fun screen(w: Int, h: Int) {
        sh("wm size ${w}x$h")
        sh("wm density 420")
        pause(2500)
    }

    fun folded() = screen(1248, 1972)
    fun unfolded() = screen(2392, 1804)
    fun reset() { sh("wm size reset"); sh("wm density reset") }

    fun choose() {
        sh("ime enable com.garrietta.crescent/.CrescentIME")
        sh("ime set com.garrietta.crescent/.CrescentIME")
        CrashLog.clear(ctx)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Activity> open(cls: Class<T>): T =
        inst.startActivitySync(Intent(ctx, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as T

    fun lab(): LabActivity = open(LabActivity::class.java).also { pause(700) }

    fun focus(a: LabActivity, name: String): EditText {
        val f = a.fields.getValue(name)
        onMain {
            f.setText("")
            f.requestFocus()
            a.getSystemService(InputMethodManager::class.java)!!.showSoftInput(f, 0)
        }
        settled()
        return f
    }

    // ------------------------------------------------------------------ the keyboard

    private fun findDeck(v: View): KeyboardDeck? {
        if (v is KeyboardDeck) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findDeck(v.getChildAt(i))?.let { return it }
        return null
    }

    fun deckNow(): KeyboardDeck? = WindowInspector.getGlobalWindowViews().mapNotNull { findDeck(it) }.lastOrNull { it.isShown && it.height > 0 && it.scene != null }

    fun deck(): KeyboardDeck {
        check("a keyboard is up", until(12000) { deckNow() != null })
        return onMain { deckNow() } ?: error("no keyboard")
    }

    /** Up, laid out, and done moving. */
    fun settled(): KeyboardDeck {
        val d = deck()
        var last = -1
        until(6000) {
            val y = IntArray(2).also { d.getLocationOnScreen(it) }[1]
            val same = y == last && !d.isLayoutRequested
            last = y
            same
        }
        pause(250)
        return d
    }

    private fun screenOf(v: View, x: Float, y: Float): FloatArray {
        val at = IntArray(2)
        v.getLocationOnScreen(at)
        return floatArrayOf(at[0] + x, at[1] + y)
    }

    fun key(which: (SceneKey) -> Boolean): FloatArray? = onMain {
        val d = deckNow() ?: return@onMain null
        d.scene?.keys?.firstOrNull(which)?.let { screenOf(d.keys, it.cx, it.cy) }
    }

    fun key(kind: KeyKind): FloatArray = key { it.cap.kind == kind } ?: error("no $kind key")
    fun char(c: Char): FloatArray? = if (c == ' ') key(KeyKind.SPACE) else key { it.cap.kind == KeyKind.CHAR && it.cap.label.equals(c.toString(), true) }

    /** A part of the word line, by its private name: MOON, MIC, WORD (by [index], left to right), CLIP. */
    fun spot(what: String, index: Int = 0): FloatArray? = onMain {
        val l = deckNow()?.line ?: return@onMain null
        val list = l.javaClass.getDeclaredField("spots").apply { isAccessible = true }.get(l) as List<*>
        val s = list.filter { it!!.javaClass.getDeclaredField("what").apply { isAccessible = true }.get(it).toString() == what }
            .map { it!!.javaClass.getDeclaredField("r").apply { isAccessible = true }.get(it) as RectF }.sortedBy { it.left }.getOrNull(index)
        s?.let { screenOf(l, it.centerX(), it.centerY()) }
    }

    /** The word on the line that says [s]. */
    fun word(s: String): FloatArray? = onMain {
        val l = deckNow()?.line ?: return@onMain null
        fun get(o: Any, name: String): Any? = o.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(o)
        val i = (get(l, "words") as com.garrietta.crescent.suggest.Suggestions).items.indexOfFirst { it.text.equals(s, true) }
        val hit = (get(l, "spots") as List<*>).firstOrNull { get(it!!, "what").toString() == "WORD" && get(it, "index") == i } ?: return@onMain null
        (get(hit, "r") as RectF).let { screenOf(l, it.centerX(), it.centerY()) }
    }

    fun words(): List<String> = onMain {
        val l = deckNow()?.line ?: return@onMain emptyList()
        (l.javaClass.getDeclaredField("words").apply { isAccessible = true }.get(l) as com.garrietta.crescent.suggest.Suggestions).items.map { it.text }
    }

    fun notice(): String? = onMain { deckNow()?.line?.let { l -> l.javaClass.getDeclaredField("notice").apply { isAccessible = true }.get(l) as String? } }

    /** How many taps have taught this layout something. */
    fun taught(): Int = onMain {
        val ime = deckNow()!!.context as CrescentIME
        (CrescentIME::class.java.getDeclaredField("ready").apply { isAccessible = true }.get(ime) as com.garrietta.crescent.layout.Ready).engine.model.totalTaps
    }

    // ------------------------------------------------------------------ without looking

    /** The button a screen reader calls [name], anywhere on the keyboard. */
    fun named(name: String): AccessibilityNodeInfo? {
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        fun look(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            n ?: return null
            if (n.contentDescription?.toString().equals(name, true)) return n
            for (i in 0 until n.childCount) look(n.getChild(i))?.let { return it }
            return null
        }
        return ui.windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }.firstNotNullOfOrNull { look(it.root) }
    }

    /** Presses it as a double tap with TalkBack does: by name, not by place. */
    fun pressNamed(name: String) {
        val n = named(name)
        check("a screen reader finds “$name”", n != null)
        n?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        pause(350)
    }

    // ------------------------------------------------------------------ thumbs

    private fun send(down: Long, action: Int, x: Float, y: Float) {
        val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        e.source = InputDevice.SOURCE_TOUCHSCREEN
        ui.injectInputEvent(e, true)
        e.recycle()
    }

    fun tap(p: FloatArray?, hold: Long = 40) {
        if (p == null) return check("something to touch", false)
        val t = SystemClock.uptimeMillis()
        send(t, MotionEvent.ACTION_DOWN, p[0], p[1])
        SystemClock.sleep(hold)
        send(t, MotionEvent.ACTION_UP, p[0], p[1])
        SystemClock.sleep(30)
    }

    /** Down, wait, along the points, a look at what is showing, up. */
    fun slide(points: List<FloatArray>, first: Long = 20, each: Long = 12, last: Long = 60, before: () -> Unit = {}) {
        val t = SystemClock.uptimeMillis()
        send(t, MotionEvent.ACTION_DOWN, points[0][0], points[0][1])
        SystemClock.sleep(first)
        for (i in 1 until points.size) {
            val n = 6
            for (k in 1..n) {
                val f = k / n.toFloat()
                send(t, MotionEvent.ACTION_MOVE, points[i - 1][0] + (points[i][0] - points[i - 1][0]) * f, points[i - 1][1] + (points[i][1] - points[i - 1][1]) * f)
                SystemClock.sleep(each)
            }
        }
        SystemClock.sleep(last)
        before()
        send(t, MotionEvent.ACTION_UP, points.last()[0], points.last()[1])
        SystemClock.sleep(60)
    }

    /** [dx], [dy]: thumbs that always land this far beside the middle of the key, px. */
    fun type(s: String, gap: Long = 45, dx: Float = 0f, dy: Float = 0f) {
        for (c in s) {
            // on a slow machine the keyboard may still be on its way up
            var at = char(c)
            for (i in 1..20) if (at == null) { pause(200); at = char(c) }
            tap(at?.let { floatArrayOf(it[0] + dx, it[1] + dy) })
            SystemClock.sleep(gap)
        }
        pause(250)
    }

    fun text(f: EditText): String = onMain { f.text.toString() }
    fun clear(f: EditText) { onMain { f.setText("") }; pause(250) }

    // ------------------------------------------------------------------ the app's own pages

    private fun labelled(v: View, s: String): View? {
        if (!v.isShown) return null
        if (v is TextView && v.text.toString() == s || v.contentDescription?.toString() == s) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) labelled(v.getChildAt(i), s)?.let { return it }
        return null
    }

    fun seen(a: Activity, s: String): Boolean = onMain { labelled(a.window.decorView, s) != null }

    /** Waits until something on the page says [s]: an emulator can take seconds over what a phone does in a blink. */
    fun comes(a: Activity, s: String, ms: Long = 25000): Boolean {
        val end = SystemClock.uptimeMillis() + ms
        while (!seen(a, s)) {
            if (SystemClock.uptimeMillis() > end) return false
            SystemClock.sleep(100)
        }
        return true
    }

    /** The same for something that says [s] among other things. */
    fun reads(a: Activity, s: String, ms: Long = 25000): Boolean {
        fun look(v: View): Boolean = v.isShown && (v is TextView && v.text.contains(s) || v is ViewGroup && (0 until v.childCount).any { look(v.getChildAt(it)) })
        val end = SystemClock.uptimeMillis() + ms
        while (!onMain { look(a.window.decorView) }) {
            if (SystemClock.uptimeMillis() > end) return false
            SystemClock.sleep(100)
        }
        return true
    }

    /** The typing test from its first line to its results, with thumbs that land [dx], [dy] px beside each key's middle. */
    fun takeTest(dx: Float, dy: Float): TrainActivity {
        val a = open(TrainActivity::class.java)
        settled()
        pause(1500)
        shot("test_typing")
        val target = TrainActivity::class.java.getDeclaredField("target").apply { isAccessible = true }
        var lines = 0
        while (lines < 9 && seen(a, "Finish now")) {
            val line = onMain { (target.get(a) as? TextView)?.text?.toString()?.takeIf { it.isNotBlank() } } ?: break
            type(line, 25, dx, dy)
            pause(900)
            lines++
        }
        check("eight lines were typed", lines >= 8) { "$lines" }
        check("the results are up", comes(a, "What it would change"))
        return a
    }

    /** Touches the thing on a page that says [s], scrolling to it first. */
    fun press(a: Activity, s: String) {
        val v = onMain { labelled(a.window.decorView, s) } ?: return check("“$s” is on the page", false)
        onMain { v.requestRectangleOnScreen(android.graphics.Rect(0, 0, v.width, v.height + 60), true) }
        pause(250)
        tap(onMain { screenOf(v, v.width / 2f, v.height / 2f) })
        pause(500)
    }
}
