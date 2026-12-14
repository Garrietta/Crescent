package com.garrietta.crescent

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.garrietta.crescent.core.KeyCells
import com.garrietta.crescent.core.KeyFit
import com.garrietta.crescent.core.PadChoice
import com.garrietta.crescent.core.TapLabeler
import com.garrietta.crescent.core.Templates
import com.garrietta.crescent.core.TestHistory
import com.garrietta.crescent.core.TuneAdvisor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Taps reported by the keyboard while the typing test field has focus. */
object TrainingBus {
    const val MARKER = "com.garrietta.crescent.training"
    const val CHAR = 0
    const val DELETE = 1

    class Event(val type: Int, val slot: String, val ch: Char, val x: Double, val y: Double,
                val strain: Double, val pRight: Double, val time: Long)

    @Volatile var listener: ((Event) -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())

    fun post(e: Event) {
        main.post { listener?.invoke(e) }
    }
}

/**
 * Typing test: type the phrases shown. Because we know which letter you meant,
 * every tap - hits and misses - is labelled with the key you were aiming for,
 * which is far better evidence than everyday typing. Apply it to tune the fit.
 */
class TrainActivity : Activity() {

    private val phrases = listOf(
        "the quick brown fox jumps over the lazy dog",
        "pack my box with five dozen liquor jugs",
        "how vexingly quick daft zebras jump",
        "sphinx of black quartz judge my vow",
        "we should grab dinner after the game tonight",
        "please send me the photos from the weekend",
        "the meeting moved to thursday afternoon",
        "can you pick up milk and bread on the way home",
        "i just finished the first draft of the report",
        "my phone keyboard finally fits my thumbs",
        "let me know when you are free to talk",
        "the weather looks great for a long walk",
        "jazz musicians often improvise quickly",
        "thanks again for your help yesterday",
        "remind me to water the plants tomorrow",
        "she typed every word without a single mistake",
        "we are running a few minutes late",
        "happy birthday hope you have an amazing year",
        "excited to try the new taco place downtown",
        "could you review this before friday",
        "the kids built a fort from old boxes",
        "every key should sit right under my thumb",
    )


    private lateinit var prefs: Prefs
    private lateinit var engine: ErgoEngine
    private lateinit var root: LinearLayout
    private lateinit var progress: TextView
    private lateinit var target: TextView
    private lateinit var input: EditText
    private lateinit var live: TextView
    private val main = Handler(Looper.getMainLooper())

    private val order = ArrayList<String>()
    private var index = 0
    private val total = 8
    /** This phrase's events, in the order they happened (letters and Backspaces). */
    private val events = ArrayList<TapLabeler.Event>()
    /** Every tap so far, labelled with the key that was meant and what kind of tap it was. */
    private val labeled = ArrayList<TapLabeler.Sample>()
    private val results = ArrayList<TapLabeler.Result>()
    /** When this round started (identifies it in the screen's test history). */
    private var testStartedAt = 0L
    private var keystrokes = 0
    private var charsTyped = 0
    private var typingMs = 0L
    private var phraseStart = 0L
    private var finishing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        CrashLog.install(this)
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        engine = ErgoEngine(this, prefs)
        engine.refresh(prefs.reserveMm(Posture.current(this).id).toDouble())
        order.addAll(phrases.shuffled().take(total))
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(0xFF101114.toInt())
        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(20), dp(16), dp(20), dp(20))
        scroll.addView(root)
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        setContentView(scroll)
        showTyping()
    }

    override fun onResume() {
        super.onResume()
        TrainingBus.listener = { onEvent(it) }
    }

    override fun onPause() {
        super.onPause()
        TrainingBus.listener = null
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setLineSpacing(0f, 1.15f)
    }

    private fun showTyping() {
        testStartedAt = System.currentTimeMillis()
        root.removeAllViews()
        root.addView(text("Typing test", 24f, 0xFFFFFFFF.toInt(), true))
        root.addView(text("Type each phrase with Crescent as you normally would - don't fix mistakes unless you'd normally fix them. " +
            "Every tap is matched to the letter you meant, then used to move keys toward where your thumbs actually land. " +
            "Hold the phone the way you usually do (${Posture.current(this).label}).", 14f, 0xFFA0A0AA.toInt()).apply {
            setPadding(0, dp(6), 0, dp(14))
        })
        progress = text("", 13f, 0xFFF26B3A.toInt(), true)
        root.addView(progress)
        target = text("", 24f, 0xFFF2F2F5.toInt()).apply { setPadding(0, dp(8), 0, dp(8)) }
        root.addView(target)
        input = EditText(this).apply {
            textSize = 20f
            setTextColor(0xFFF2F2F5.toInt())
            setHintTextColor(0xFF5E5E68.toInt())
            hint = "Type the phrase here"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            privateImeOptions = TrainingBus.MARKER
            isSingleLine = true
            background = GradientDrawable().apply {
                setColor(0xFF1B1C21.toInt())
                cornerRadius = dp(14).toFloat()
            }
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        root.addView(input, LinearLayout.LayoutParams(-1, -2))
        live = text("", 13f, 0xFFA0A0AA.toInt()).apply { setPadding(0, dp(8), 0, dp(8)) }
        root.addView(live)
        val row = LinearLayout(this)
        row.addView(Button(this).apply {
            text = "Skip phrase"
            isAllCaps = false
            setOnClickListener { finishPhrase(skip = true) }
        })
        row.addView(Button(this).apply {
            text = "See results"
            isAllCaps = false
            setOnClickListener { showResults() }
        })
        root.addView(row)

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val t = s?.toString() ?: return
                if (phraseStart == 0L && t.isNotEmpty()) phraseStart = System.currentTimeMillis()
                if (!finishing && t.trim() == order[index]) {
                    finishing = true
                    // let the last tap's report arrive (the keyboard sends it ~130 ms later)
                    main.postDelayed({ finishPhrase(skip = false) }, 350)
                }
            }
        })
        input.setOnEditorActionListener { _, _, _ ->
            if (!finishing) {
                finishing = true
                main.postDelayed({ finishPhrase(skip = false) }, 350)
            }
            true
        }
        loadPhrase()
        input.requestFocus()
    }

    private fun loadPhrase() {
        progress.text = "Phrase ${index + 1} of $total"
        target.text = order[index]
        events.clear()
        phraseStart = 0L
        finishing = false
        input.setText("")
        updateLive()
    }

    private fun onEvent(e: TrainingBus.Event) {
        val type = if (e.type == TrainingBus.CHAR) TapLabeler.CHAR else TapLabeler.DELETE
        if (type == TapLabeler.CHAR) keystrokes++
        events.add(TapLabeler.Event(type, e.slot, e.ch, e.x, e.y, e.time, e.strain, e.pRight))
    }

    private fun updateLive() {
        val taps = labeled.count { it.kind != TapLabeler.BACKSPACE }
        val errors = labeled.count { it.kind != TapLabeler.HIT && it.kind != TapLabeler.BACKSPACE }
        val acc = if (taps == 0) 100.0 else 100.0 * (taps - errors) / taps
        val wpm = if (typingMs > 0) (charsTyped / 5.0) / (typingMs / 60000.0) else 0.0
        val learned = labeled.count { it.aim() }
        val slips = labeled.count { it.kind == TapLabeler.SLIP }
        live.text = String.format("Accuracy %.0f%% · %.0f wpm · %d taps learned · %d slips set aside", acc, wpm, learned, slips)
    }

    private fun finishPhrase(skip: Boolean) {
        if (!skip) {
            val tgt = order[index]
            labelPhrase(tgt)
            if (phraseStart > 0) typingMs += System.currentTimeMillis() - phraseStart
            charsTyped += tgt.length
        }
        index++
        if (index >= total) showResults() else loadPhrase()
    }

    /**
     * Labels this phrase's taps with the key that was meant, with checks (TapLabeler): a far-off
     * wrong key is a slip and teaches nothing, a Backspace counts only when it was an accident
     * beside the key that was due next, and a letter typed on the other half is a reach.
     */
    private fun labelPhrase(tgt: String) {
        val r = engine.labeler().label(tgt, ArrayList(events))
        results.add(r)
        labeled.addAll(r.samples)
        updateLive()
    }

    // ------------------------------------------------------------------ results

    /** A key's name for people: its letter, or what it does. */
    private fun keyName(slot: String): String {
        if (slot.startsWith(Templates.SPACE)) return "space"
        val cap = Pages.letters[slot] ?: return slot
        return when (cap.kind) {
            KeyKind.DELETE -> "backspace"
            KeyKind.ENTER -> "enter"
            KeyKind.SPACE -> "space"
            else -> if (cap.label.isEmpty()) slot else cap.label
        }
    }

    private fun showResults() {
        val imm = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(root.windowToken, 0)
        root.removeAllViews()
        root.addView(text("Your results", 24f, 0xFFFFFFFF.toInt(), true))
        val taps = labeled.filter { it.kind != TapLabeler.BACKSPACE }
        val hits = taps.count { it.kind == TapLabeler.HIT }
        val slips = taps.count { it.kind == TapLabeler.SLIP }
        val reaches = taps.count { it.kind == TapLabeler.REACH }
        val accidents = labeled.count { it.kind == TapLabeler.BACKSPACE }
        val ignoredBs = results.sumOf { it.ignoredBackspaces }
        val acc = if (taps.isEmpty()) 0.0 else 100.0 * hits / taps.size
        val wpm = if (typingMs > 0) (charsTyped / 5.0) / (typingMs / 60000.0) else 0.0
        val worst = taps.filter { it.kind != TapLabeler.HIT }.groupingBy { it.slot }.eachCount()
            .entries.sortedByDescending { it.value }.take(5)
            .joinToString(", ") { "${keyName(it.key)} (${it.value})" }
        root.addView(text(String.format("Accuracy %.1f%% · %.0f wpm · %d taps\n", acc, wpm, taps.size) +
            (if (worst.isNotEmpty()) "Most missed: $worst" else "No misses - nice."), 15f, 0xFFD0D0D8.toInt()).apply {
            setPadding(0, dp(6), 0, dp(4))
        })
        // checks and balances: what was kept out of the fit, and why
        root.addView(text(
            "Set aside: $slips slip" + (if (slips == 1) "" else "s") + " (far from the key you meant)" +
                (if (reaches > 0) ", $reaches reach" + (if (reaches == 1) "" else "es") + " to the other pad" else "") +
                ", $ignoredBs deliberate backspace" + (if (ignoredBs == 1) "" else "s") + ". " +
                "Counted: $accidents accidental backspace" + (if (accidents == 1) "" else "s") + " as a near-miss for the key beside it.",
            13f, 0xFFA0A0AA.toInt()).apply { setPadding(0, 0, 0, dp(10)) })

        // kept with the screen's earlier tests: every decision below reads them together
        val record = engine.recordTest(results, wpm, acc, testStartedAt)
        val pid = Posture.current(this).id

        // what this round would change, decided on purpose and explained
        val preview = engine.previewFit(labeled)
        val verdicts = if (engine.mode == Mode.SPLIT)
            PadChoice.decide(prefs.splitRowsFor(pid), prefs.splitSharedFor(pid), engine.padHistoryEvidence())
        else emptyList<PadChoice.Verdict>()
        val splitTests = if (engine.mode == Mode.SPLIT) TestHistory.recent(engine.testHistory(), "SPLIT", TestHistory.WINDOW).size else 0
        // the whole hand first: where each thumb's taps land as a group (shift, reach, turn, size)
        val reach = try { engine.reachFit(labeled, record.time) } catch (_: Exception) { null }
        val reachLines = reach?.let { engine.describeReach(it) } ?: emptyList()
        val lines = ArrayList<String>()
        for (l in reachLines) lines.add("• " + l)
        if (reachLines.isNotEmpty()) lines.add("• Each key's own shape is then fitted to what is left after that move")
        if (splitTests > 0) lines.add("• Which pad each letter goes on comes from your last " +
            (if (splitTests == 1) "split-keyboard test" else "$splitTests split-keyboard tests") + " on this screen together:")
        for (v in verdicts.sortedByDescending { it.moves() }) lines.add("• " + v.why)
        var small = 0
        preview?.change?.entries?.sortedByDescending { kotlin.math.abs(it.value) }?.forEach { (slot, ch) ->
            val pct = kotlin.math.abs(ch * 100).roundToInt()
            if (pct >= 3) {
                lines.add("• " + keyName(slot) + (if (ch > 0) " grows $pct% over where your taps for it land" else " gives up $pct% to a neighbour your taps land on"))
            } else if (pct >= 1) {
                small++
            }
        }
        if (small > 0) lines.add("• $small more key" + (if (small == 1) "" else "s") + " shift by 1-2%")
        if (lines.isEmpty()) lines.add("• Nothing to reshape yet: your taps land on their keys. Another round adds evidence.")
        root.addView(text("What this round changes", 16f, 0xFFF2F2F5.toInt(), true).apply { setPadding(0, dp(4), 0, dp(4)) })
        root.addView(text(lines.joinToString("\n"), 14f, 0xFFD0D0D8.toInt()).apply { setPadding(0, 0, 0, dp(10)) })

        val fit = FitView(this, engine)
        fit.style = prefs.keyStyle
        fit.taps = labeled
        fit.fit = preview
        fit.after = if (reachLines.isNotEmpty() && reach != null) engine.previewReach(reach) else null
        root.addView(fit, LinearLayout.LayoutParams(-1, dp(300)))
        val note = text("Keys are drawn as they would be fitted" +
            (if (fit.after != null) "; blue outlines show where the keyboard moves to fit your reach" else "") +
            ". Dots are your taps: green hit the key you meant, " +
            "orange landed close to it (the line points to the key you meant), grey were slips set aside, " +
            "purple were reaches to the other pad.", 13f, 0xFFA0A0AA.toInt()).apply { setPadding(0, dp(8), 0, dp(8)) }
        root.addView(note)
        val row = LinearLayout(this)
        val apply = Button(this).apply { text = "Apply to my fit"; isAllCaps = false }
        apply.setOnClickListener {
            val before = engine.layout.map { it.copy() }.toTypedArray()
            engine.ingestTest(labeled)
            // the whole hand first (thumb reach, position, key size), then per-key nudges on what is left
            val reachDone = reach?.let { r -> try { engine.applyReachFit(r) } catch (_: Exception) { emptyList() } } ?: emptyList()
            val moved = engine.tuneNow(3)
            val moves = verdicts.filter { it.moves() }
            if (moves.isNotEmpty()) {
                val sp = prefs.splitRowsFor(pid)
                val sh = prefs.splitSharedFor(pid)
                for (v in moves) {
                    sp[v.row] = v.newSplit
                    sh[v.row] = v.newShared
                }
                prefs.setSplitRowsFor(pid, sp)
                prefs.setSplitSharedFor(pid, sh)
            }
            prefs.bumpErgo()
            // reload what was just saved: the moved keys, a fresh solve if a letter changed pads,
            // and the fitted shapes
            engine.refresh(prefs.reserveMm(Posture.current(this).id).toDouble())
            fit.before = before
            fit.after = null
            fit.fit = engine.fitted
            fit.invalidate()
            val done = ArrayList<String>()
            if (reachDone.isNotEmpty()) done.add("adjusted your thumb reach and the keyboard's position and size (" +
                reachDone.joinToString("; ") { it.replaceFirstChar { c -> c.lowercase() } } + ")")
            for (v in moves) done.add(when (v.to) {
                PadChoice.BOTH -> "put ${v.letter} on both pads"
                PadChoice.LEFT -> "moved ${v.letter} to the left pad"
                else -> "moved ${v.letter} to the right pad"
            })
            val reshaped = engine.fitted?.shapes?.size ?: 0
            if (reshaped > 0) done.add("fitted $reshaped key" + (if (reshaped == 1) "" else "s") + " to your taps")
            if (moved > 0) done.add("nudged $moved key" + (if (moved == 1) "" else "s") + " toward where you tap")
            note.text = if (done.isEmpty()) "Not enough evidence to change anything yet - run another round."
            else "Done: " + done.joinToString(", ") + ". Outlines show where keys were. Run the test again to keep refining."
            engine.markTestApplied(record.time, done.joinToString("; "))
            apply.isEnabled = false
        }
        row.addView(apply)
        row.addView(Button(this).apply {
            text = "Another round"
            isAllCaps = false
            setOnClickListener {
                labeled.clear()
                results.clear()
                keystrokes = 0
                charsTyped = 0
                typingMs = 0
                index = 0
                order.clear()
                order.addAll(phrases.shuffled().take(total))
                engine = ErgoEngine(this@TrainActivity, prefs)
                engine.refresh(prefs.reserveMm(Posture.current(this@TrainActivity).id).toDouble())
                showTyping()
            }
        })
        root.addView(row)
        addAiReview(fit, note)
    }

    /**
     * The Gemini / Groq review, from the results: it sees this test and the earlier ones on this
     * screen (where taps land per key, misses, which thumb types each split letter), plus what
     * everyday typing taught the layout.
     */
    private fun addAiReview(fit: FitView, note: TextView) {
        val provider = AiTuner.provider(prefs)
        val out = text("", 14f, 0xFFD0D0D8.toInt()).apply { setPadding(0, dp(8), 0, dp(4)); visibility = View.GONE }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val btn = Button(this).apply {
            isAllCaps = false
            text = if (provider == null) "AI review: add a Gemini or Groq key in Settings" else "Ask ${provider.label} to review my tests"
            isEnabled = provider != null
        }
        btn.setOnClickListener {
            val snap = try { engine.reviewSnapshot() } catch (_: Exception) { null }
            if (snap == null) {
                out.text = "Could not read this screen's layout"
                out.visibility = View.VISIBLE
                return@setOnClickListener
            }
            btn.isEnabled = false
            btn.text = "Reviewing with ${provider?.label ?: "AI"}…"
            actions.removeAllViews()
            Thread {
                val outcome = try { Result.success(AiTuner.review(prefs, snap)) } catch (e: Exception) { Result.failure(e) }
                runOnUiThread {
                    btn.isEnabled = true
                    btn.text = "Ask ${provider?.label ?: "AI"} again"
                    outcome.onFailure {
                        out.text = "Review failed: " + (it.message ?: "error")
                        out.visibility = View.VISIBLE
                    }
                    outcome.onSuccess { advice -> showAdvice(advice, snap, out, actions, fit, note) }
                }
            }.start()
        }
        root.addView(btn)
        root.addView(out)
        root.addView(actions)
    }

    private fun showAdvice(advice: TuneAdvisor.Advice, snap: TuneAdvisor.Snapshot, out: TextView, actions: LinearLayout,
                           fit: FitView, note: TextView) {
        val lines = ArrayList<String>()
        lines.add(advice.summary.ifBlank { "No changes needed." })
        val split = engine.mode == Mode.SPLIT
        for ((h, d) in advice.shifts) if (split || h == 0) lines.add("• " + AiTuner.describeShift(h, d, split))
        for ((slot, d) in advice.moves) lines.add("• " + AiTuner.describeMove(snap.key(slot)?.label ?: '?', d))
        for ((k, v) in advice.settings) lines.add("• " + k + ": " + String.format(java.util.Locale.US, "%.2f", v))
        advice.splitRows?.let { lines.add("• Left thumb types " + it.joinToString(" / ") + " letters per row") }
        out.text = lines.joinToString("\n")
        out.visibility = View.VISIBLE
        actions.removeAllViews()
        if (advice.isEmpty()) return
        actions.addView(Button(this).apply {
            isAllCaps = false
            text = "Apply the AI's suggestions"
            setOnClickListener {
                val before = engine.layout.map { it.copy() }.toTypedArray()
                // whole halves first, then the per-key moves on top
                val shifted = advice.shifts.isNotEmpty() && try { engine.applyShift(advice.shifts) } catch (_: Exception) { false }
                val moved = if (advice.moves.isNotEmpty()) try { engine.applyAdvice(advice.moves) } catch (_: Exception) { 0 } else 0
                if (advice.settings.isNotEmpty() || advice.splitRows != null) {
                    AiTuner.applySettings(prefs, AiTuner.decodeSettings(AiTuner.encodeSettings(advice, Posture.current(this@TrainActivity).id)),
                        Posture.current(this@TrainActivity).id)
                }
                prefs.bumpErgo()
                engine.refresh(prefs.reserveMm(Posture.current(this@TrainActivity).id).toDouble())
                fit.before = before
                fit.after = null
                fit.fit = engine.fitted
                fit.invalidate()
                note.text = "Applied the AI's suggestions" + (if (shifted) " (shifted the keyboard" + (if (moved > 0) ", moved $moved keys)" else ")")
                    else if (moved > 0) " (moved $moved keys)" else "") + ". Outlines show where keys were."
                isEnabled = false
            }
        })
    }

    /** Draws the fit (keys fitted to the taps where there are fitted shapes) with the test's taps on top. */
    @SuppressLint("ViewConstructor")
    class FitView(context: Context, private val engine: ErgoEngine) : View(context) {
        var taps: List<TapLabeler.Sample> = emptyList()
        var before: Array<Placed>? = null
        /** Where a reach fit would move the keys (blue outlines), before it is applied. */
        var after: Array<Placed>? = null
        var fit: KeyFit.Result? = null
        /** Prefs.keyStyle: freeform shows the fitted outlines, the others the keys cut from tiles. */
        var style = "caps"
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rounded = android.graphics.CornerPathEffect(10f)
        private val rect = RectF()
        private val path = android.graphics.Path()

        override fun onDraw(c: Canvas) {
            val keys = engine.layout
            if (keys.isEmpty()) return
            var minX = Double.MAX_VALUE
            var maxX = -Double.MAX_VALUE
            var minY = Double.MAX_VALUE
            var maxY = -Double.MAX_VALUE
            for (k in keys + (after ?: emptyArray()) + (before ?: emptyArray())) {
                minX = minOf(minX, k.x - k.w / 2); maxX = maxOf(maxX, k.x + k.w / 2)
                minY = minOf(minY, k.y - k.h / 2); maxY = maxOf(maxY, k.y + k.h / 2)
            }
            val pad = 4.0
            val sc = min(width / (maxX - minX + 2 * pad), height / (maxY - minY + 2 * pad)).toFloat()
            val ox = (width - (maxX - minX) * sc) / 2f
            fun px(x: Double) = (ox + (x - minX) * sc).toFloat()
            fun py(y: Double) = (height - ((y - minY + pad) * sc)).toFloat()

            paint.textAlign = Paint.Align.CENTER
            // tidy keycaps and tiles: cut from tiles that follow the fit, as on the keyboard
            val tiles = if (style == "free") null else try {
                val gap = min(KeyGeometry.CAP_GAP_MM, 0.06 * engine.params.pitchY)
                KeyCells.compute(KeyFit.effective(keys, fit, gap), engine.relativeFreq(), engine.mode == Mode.SPLIT,
                    engine.params.pitchX, engine.params.pitchY)
            } catch (_: Exception) {
                null
            }
            val letterH = keys.map { (min(it.h, it.w) * sc).toFloat() }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
            fun label(k: Placed, h: Float) {
                val l = Pages.letters[k.slot]?.label
                if (l != null && l.length == 1) {
                    paint.style = Paint.Style.FILL
                    paint.color = 0xFFF2F2F5.toInt()
                    paint.textSize = letterH * 0.42f
                    val a = tiles?.anchors?.get(k.slot) ?: fit?.anchors?.get(k.slot)
                    val lx = if (a != null) px(a[0]) else px(k.x)
                    val ly = if (a != null) py(a[1]) else py(k.y)
                    c.drawText(l, lx, ly + paint.textSize * 0.35f, paint)
                }
            }
            fun drawKeys(list: Array<Placed>, fill: Int, stroke: Int, labels: Boolean, shapes: Map<String, DoubleArray>?) {
                for (k in list) {
                    val h = (k.h * sc).toFloat() - 4
                    val tileCorners = if (shapes != null) tiles?.corners?.get(k.slot) else null
                    val shape = if (tileCorners != null) KeyCells.inset(tileCorners, min(KeyGeometry.CAP_GAP_MM, 0.06 * k.h)) else shapes?.get(k.slot)
                    if (shape != null && shape.size >= 6) {
                        // fitted to the taps: its own outline
                        path.reset()
                        path.moveTo(px(shape[0]), py(shape[1]))
                        var i = 2
                        while (i + 1 < shape.size) {
                            path.lineTo(px(shape[i]), py(shape[i + 1]))
                            i += 2
                        }
                        path.close()
                        paint.pathEffect = if (tileCorners != null) rounded else null
                        if (fill != 0) {
                            paint.style = Paint.Style.FILL
                            paint.color = fill
                            c.drawPath(path, paint)
                        }
                        // orange outline: a key the fit reshaped
                        if (stroke != 0 || shapes?.containsKey(k.slot) == true) {
                            paint.style = Paint.Style.STROKE
                            paint.strokeWidth = 2f
                            paint.color = if (stroke != 0) stroke else 0xFFF26B3A.toInt()
                            c.drawPath(path, paint)
                        }
                        paint.pathEffect = null
                    } else {
                        c.save()
                        c.translate(px(k.x), py(k.y))
                        c.rotate((-Math.toDegrees(k.rot)).toFloat())
                        val w = (k.w * sc).toFloat() - 4
                        rect.set(-w / 2, -h / 2, w / 2, h / 2)
                        if (fill != 0) {
                            paint.style = Paint.Style.FILL
                            paint.color = fill
                            c.drawRoundRect(rect, 8f, 8f, paint)
                        }
                        if (stroke != 0) {
                            paint.style = Paint.Style.STROKE
                            paint.strokeWidth = 2f
                            paint.color = stroke
                            c.drawRoundRect(rect, 8f, 8f, paint)
                        }
                        c.restore()
                    }
                    if (labels) label(k, h)
                }
            }
            before?.let { drawKeys(it, 0, 0x88A0A0AA.toInt(), false, null) }
            drawKeys(keys, 0xFF3A3A40.toInt(), 0, true, fit?.shapes ?: emptyMap())
            after?.let { drawKeys(it, 0, 0xCC5AC8FA.toInt(), false, null) }
            paint.style = Paint.Style.FILL
            val bySlot = keys.associateBy { it.slot }
            for (t in taps) {
                if (!t.x.isFinite() || !t.y.isFinite()) continue
                val x = px(t.x)
                val y = py(t.y)
                val color = when (t.kind) {
                    TapLabeler.HIT -> 0xCC4CD964.toInt()
                    TapLabeler.MISS -> 0xFFFF9F0A.toInt()
                    TapLabeler.BACKSPACE -> 0xFFFF9F0A.toInt()
                    TapLabeler.REACH -> 0xFFBF5AF2.toInt()
                    else -> 0x99A0A0AA.toInt()
                }
                if (t.kind == TapLabeler.MISS || t.kind == TapLabeler.BACKSPACE || t.kind == TapLabeler.REACH) {
                    bySlot[t.slot]?.let { k ->
                        paint.color = color and 0x88FFFFFF.toInt()
                        paint.strokeWidth = 2f
                        c.drawLine(x, y, px(k.x), py(k.y), paint)
                    }
                }
                paint.color = color
                c.drawCircle(x, y, max(3f, sc * 0.45f), paint)
            }
        }
    }
}
