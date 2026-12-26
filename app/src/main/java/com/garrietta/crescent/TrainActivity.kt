package com.garrietta.crescent

import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.garrietta.crescent.core.TapLabeler
import com.garrietta.crescent.design.Space
import com.garrietta.crescent.design.Type
import com.garrietta.crescent.layout.LayoutEngine
import com.garrietta.crescent.layout.LayoutRepository
import com.garrietta.crescent.layout.Mode
import com.garrietta.crescent.layout.Placed
import com.garrietta.crescent.layout.Posture
import com.garrietta.crescent.panels.LayoutPanel
import com.garrietta.crescent.settings.Columns
import com.garrietta.crescent.settings.Kit
import com.garrietta.crescent.settings.PageActivity
import com.garrietta.crescent.settings.ReviewBox
import com.garrietta.crescent.settings.Standing
import com.garrietta.crescent.studio.FitPicture
import com.garrietta.crescent.studio.Moons
import com.garrietta.crescent.studio.TestReport
import com.garrietta.crescent.studio.Trend
import com.garrietta.crescent.studio.TypingTest
import java.util.Locale

/** Taps the keyboard reports while the typing test's field has the focus. */
object TrainingBus {
    const val MARKER = "com.garrietta.crescent.training"
    const val CHAR = 0
    const val DELETE = 1

    class Event(val type: Int, val slot: String, val ch: Char, val x: Double, val y: Double,
                val strain: Double, val pRight: Double, val time: Long, val mode: Mode?)

    @Volatile var listener: ((Event) -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())

    fun post(e: Event) {
        main.post { listener?.invoke(e) }
    }
}

/**
 * The typing test: eight short lines on the real keyboard, then what they say about the fit, a
 * picture of it, and one button that makes the change. Each test adds to the ones before it.
 */
class TrainActivity : PageActivity() {
    private enum class Stage { TYPING, WORKING, RESULTS }

    private var stage = Stage.TYPING
    private lateinit var scroll: ScrollView
    private lateinit var posture: Posture
    private var engine: LayoutEngine? = null
    private var test: TypingTest? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        posture = Posture.current(this)
        begin()
    }

    override fun onResume() {
        super.onResume()
        TrainingBus.listener = { e ->
            val on = engine?.mode
            if (stage == Stage.TYPING && e.mode != null && on != null && e.mode != on) {
                // another layout has its keys somewhere else, and a fit of its own
                val lost = (test?.taps ?: 0) > 0
                begin()
                if (lost) say("Started over for the ${LayoutPanel.name(e.mode).lowercase()} layout, which has a fit of its own")
            } else test?.tap(TapLabeler.Event(if (e.type == TrainingBus.CHAR) TapLabeler.CHAR else TapLabeler.DELETE, e.slot, e.ch, e.x, e.y, e.time, e.strain, e.pRight))
        }
    }

    override fun onPause() {
        TrainingBus.listener = null
        super.onPause()
    }

    /** Folding starts an unfinished test over, since the other screen has other keys. Results stay up. */
    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        val p = Posture.current(this)
        val moved = p != posture
        posture = p
        if (stage == Stage.TYPING && moved) {
            val lost = (test?.index ?: 0) > 0
            begin()
            if (lost) say("Started over for the ${p.label.lowercase()} screen, which has a fit of its own")
        } else show()
    }

    private var chosen = false

    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        // back from the keyboard picker
        if (focused && stage == Stage.TYPING && chosen != Standing.chosen(this)) show()
    }

    // ------------------------------------------------------------------ the frame

    private fun frame(title: String, end: (Kit) -> View? = { null }) {
        val root = freshRoot()
        val col = kit.column()
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(8), 0, kit.dp(12), 0) }
        bar.addView(kit.iconButton(R.drawable.ic_back, "Back") { back() })
        bar.addView(heading(title), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = kit.dp(6) })
        end(kit)?.let { bar.addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = kit.dp(10) }) }
        scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; clipToPadding = false }
        col.addView(bar, LinearLayout.LayoutParams(-1, kit.dp(56)))
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime = insets.getInsets(WindowInsets.Type.ime()).bottom
            col.setPadding(bars.left, bars.top, bars.right, ime)
            scroll.setPadding(0, 0, 0, if (ime > 0) 0 else bars.bottom)
            insets
        }
        setContentView(root)
    }

    private fun page(v: View) {
        val box = FrameLayout(this).apply { setPadding(kit.dp(Space.PAGE), kit.dp(2), kit.dp(Space.PAGE), kit.dp(24)) }
        box.addView(v, FrameLayout.LayoutParams(-1, -2))
        scroll.addView(box, FrameLayout.LayoutParams(-1, -2))
    }

    private fun show() = when (stage) {
        Stage.TYPING -> typingPage()
        Stage.WORKING -> { frame("Your fit"); page(kit.note("Working out what your taps say…")) }
        Stage.RESULTS -> resultsPage()
    }

    override fun redraw() = show()

    // ------------------------------------------------------------------ typing

    private lateinit var target: TextView
    private lateinit var score: TextView
    private lateinit var moons: Moons
    private var input: EditText? = null
    private var finishing = false

    private fun begin() {
        stage = Stage.TYPING
        test = null
        input = null
        finishing = false
        show()
        val s = screen()
        val lines = TypingTest.pick()
        later({ LayoutRepository.engine(this, prefs, s) }) { r ->
            val e = r.getOrNull()
            if (e == null) say("This screen's layout couldn't be read") else {
                engine = e
                test = TypingTest(e, lines, System.currentTimeMillis())
                if (stage == Stage.TYPING) showLine(input?.text?.toString() ?: "")
            }
        }
    }

    private fun typingPage() {
        val typed = input?.text?.toString() ?: ""
        chosen = Standing.chosen(this)
        frame("Typing test") { k -> Moons(k, TypingTest.LINES).also { moons = it } }
        val col = kit.column()
        if (!chosen) {
            input = null
            col.addView(kit.text("The test needs Crescent as your keyboard", Type.TITLE, bold = true))
            col.addView(kit.note("It learns from where you touch its keys, which another keyboard can't tell it").apply { setPadding(0, kit.dp(6), 0, kit.dp(16)) })
            col.addView(kit.button("Choose Crescent", Kit.Look.GO) { if (Standing.enabled(this)) Standing.choose(this) else Standing.enable(this) }, LinearLayout.LayoutParams(-2, -2))
            page(col)
            return
        }
        target = kit.text("", 25f, kit.pal.ink2).apply { typeface = kit.theme.type.medium; setPadding(0, kit.dp(2), 0, kit.dp(12)) }
        col.addView(target)
        val field = kit.input("Type the line above, as you normally would", typed) { onTyped(it) }.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            privateImeOptions = TrainingBus.MARKER
            textSize = 20f
            setOnEditorActionListener { _, _, _ -> endLine(); true }
        }
        input = field
        col.addView(field, LinearLayout.LayoutParams(-1, -2))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        score = kit.note("")
        row.addView(score, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(kit.button("Skip", Kit.Look.BARE) { next(true) })
        row.addView(kit.button("Finish now", Kit.Look.BARE) { results() }.apply { setPadding(kit.dp(14), 0, 0, 0) })
        col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(6) })
        page(col)
        showLine(typed)
        field.requestFocus()
        field.setSelection(field.length())
        field.post { getSystemService(InputMethodManager::class.java)?.showSoftInput(field, 0) }
    }

    private fun showLine(typed: String) {
        val t = test ?: return
        if (!chosen || t.done) return
        val line = t.line
        moons.at = t.index
        val (ok, wrong) = TypingTest.agree(line, typed)
        target.text = SpannableString(line).apply {
            if (ok > 0) setSpan(ForegroundColorSpan(kit.pal.ink), 0, ok, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (wrong && ok < line.length) setSpan(ForegroundColorSpan(kit.pal.danger), ok, minOf(line.length, maxOf(ok + 1, typed.length)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        score.text = if (t.taps == 0) "Fix mistakes only if you usually do" else String.format(Locale.US, "%.0f of 100 on the key, %.0f words a minute", t.accuracy, t.wpm)
    }

    private fun onTyped(s: String) {
        val t = test ?: return
        if (s.isNotEmpty()) t.typing(System.currentTimeMillis())
        showLine(s)
        if (s.trim().equals(t.line, ignoreCase = true)) endLine()
    }

    /** The keyboard reports a tap about an eighth of a second after it: the last one has to arrive first. */
    private fun endLine() {
        if (finishing || stage != Stage.TYPING || test == null) return
        finishing = true
        root.postDelayed({ if (finishing) next(false) }, 350)
    }

    private fun next(skipped: Boolean) {
        val t = test ?: return
        finishing = false
        t.finishLine(System.currentTimeMillis(), skipped)
        if (t.done) return results()
        input?.setText("")
        showLine("")
    }

    // ------------------------------------------------------------------ results

    private var report: TestReport? = null
    /** What was done with the results, once something was, and the keys after it. */
    private var made: String? = null
    private var after: Array<Placed>? = null
    private var undoable = false

    private fun results() {
        val t = test ?: return
        val e = engine ?: return
        finishing = false
        while (!t.done) t.finishLine(0, true)
        if (t.taps < ENOUGH) {
            begin()
            say("That was too little to learn from. Here are eight new lines")
            return
        }
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(root.windowToken, 0)
        stage = Stage.WORKING
        report = null
        made = null
        after = null
        undoable = false
        show()
        later({ TestReport(e, prefs, t) }) { r ->
            report = r.getOrNull()
            if (report == null) {
                begin()
                say("The results couldn't be worked out")
                return@later
            }
            stage = Stage.RESULTS
            show()
            scroll.getChildAt(0)?.let { arrive(it) }
        }
    }

    private fun resultsPage() {
        val r = report ?: return
        val taps = test?.samples ?: return
        val y = if (this::scroll.isInitialized) scroll.scrollY else 0
        frame("Your fit")
        val cols = Columns(this, kit.dp(640), kit.dp(44), kit.dp(22))

        val top = kit.column()
        top.addView(kit.text(r.headline, Type.TITLE, bold = true).apply { isAccessibilityHeading = true })
        top.addView(kit.text(r.speed + if (r.worst.isEmpty()) "" else ". Missed most: " + r.worst.joinToString(", ") { it.first }, color = kit.pal.ink2))
        if (r.history.size > 1) {
            top.addView(Trend(kit, r.history), LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(8) })
            top.addView(kit.note("Your last ${minOf(12, r.history.size)} tests with this layout. Each one adds to the ones before"))
        }
        cols.addView(top)

        val picture = FitPicture(kit, after ?: r.now, if (made == null) r.then else null, taps, r.split, r.use)
        cols.addView(kit.column().apply {
            addView(picture, LinearLayout.LayoutParams(-1, -2))
            addView(kit.note("Blue dots hit their key. Orange ones landed beside it, with a line to the key you meant. Rings are slips" +
                if (made == null) ". Blue outlines show where keys would go" else "").apply { setPadding(0, kit.dp(8), 0, 0) })
        })

        val what = kit.column()
        fun tell() {
            what.removeAllViews()
            val said = made
            what.addView(kit.heading(if (said == null) "What it would change" else "Done"))
            val list = kit.lines()
            for (s in if (said != null) listOf(said) else r.changes.ifEmpty { listOf("Nothing yet. Your taps land on their keys") })
                list.addView(kit.text(s, 16f).apply { setPadding(0, kit.dp(10), 0, kit.dp(10)) })
            what.addView(list)
            if (r.aside.isNotEmpty()) what.addView(kit.note(r.aside).apply { setPadding(0, kit.dp(4), 0, kit.dp(8)) })
            if (said == null) {
                lateinit var go: TextView
                go = kit.button("Make these changes", Kit.Look.GO) {
                    go.isEnabled = false
                    go.text = "Moving the keys…"
                    later({ r.apply() }) { a ->
                        val (words, keys) = a.getOrNull() ?: return@later say("The changes couldn't be saved")
                        undoable = true
                        made = words
                        after = keys
                        tell()
                        picture.settle(keys)
                    }
                }
                what.addView(go, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(6) })
            }
            what.addView(kit.button("Another round") { begin() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(10) })
            if (said != null && undoable) what.addView(kit.button("Undo", Kit.Look.BARE) {
                later({ r.undo() }) { u ->
                    if (u.isFailure) return@later say("That couldn't be undone")
                    made = null
                    after = null
                    undoable = false
                    show()
                    say("Everything is as it was before the test")
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(4) })
        }
        tell()
        cols.addView(what)

        cols.addView(kit.column().apply {
            addView(kit.heading("A second opinion"))
            addView(ReviewBox(kit, this@TrainActivity, inTest = true) { words ->
                val s = screen()
                later({ LayoutRepository.engine(this@TrainActivity, prefs, s).stones }) { k ->
                    val keys = k.getOrNull() ?: return@later
                    // the review kept its own copy to go back to, which is undone on the Fit page
                    undoable = false
                    made = words
                    after = keys
                    tell()
                    picture.settle(keys)
                }
            })
        })
        page(cols)
        if (y > 0) scroll.post { scroll.scrollTo(0, y) }
        refresh()
    }

    private companion object {
        /** Fewer taps than this say nothing. */
        const val ENOUGH = 20
    }
}
