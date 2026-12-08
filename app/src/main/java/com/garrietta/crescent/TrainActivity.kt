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
import kotlin.math.max
import kotlin.math.min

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

    class Labeled(val slot: String, val x: Double, val y: Double, val strain: Double, val pRight: Double, val correct: Boolean)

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
    private val stack = ArrayList<TrainingBus.Event>()
    private val deleted = ArrayList<Pair<Int, TrainingBus.Event>>()
    private val labeled = ArrayList<Labeled>()
    private var keystrokes = 0
    private var charsTyped = 0
    private var typingMs = 0L
    private var phraseStart = 0L
    private var finishing = false

    override fun onCreate(savedInstanceState: Bundle?) {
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
        stack.clear()
        deleted.clear()
        phraseStart = 0L
        finishing = false
        input.setText("")
        updateLive()
    }

    private fun onEvent(e: TrainingBus.Event) {
        if (e.type == TrainingBus.CHAR) {
            stack.add(e)
            keystrokes++
        } else if (stack.isNotEmpty()) {
            val last = stack.removeAt(stack.size - 1)
            deleted.add(Pair(stack.size, last))
        }
    }

    private fun updateLive() {
        val errors = labeled.count { !it.correct }
        val acc = if (labeled.isEmpty()) 100.0 else 100.0 * (labeled.size - errors) / labeled.size
        val wpm = if (typingMs > 0) (charsTyped / 5.0) / (typingMs / 60000.0) else 0.0
        live.text = String.format("Accuracy %.0f%% · %.0f wpm · %d taps learned", acc, wpm, labeled.size)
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

    /** Aligns what was typed with the phrase, and labels every tap with the key that was meant. */
    private fun labelPhrase(tgt: String) {
        val typed = stack.map { it.ch.lowercaseChar() }
        val n = typed.size
        val m = tgt.length
        val d = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) d[i][0] = i
        for (j in 0..m) d[0][j] = j
        for (i in 1..n) for (j in 1..m) {
            val sub = d[i - 1][j - 1] + if (typed[i - 1] == tgt[j - 1]) 0 else 1
            d[i][j] = min(sub, min(d[i - 1][j] + 1, d[i][j - 1] + 1))
        }
        // backtrace: typed index -> target index
        val map = IntArray(n) { -1 }
        var i = n
        var j = m
        while (i > 0 && j > 0) {
            val sub = d[i - 1][j - 1] + if (typed[i - 1] == tgt[j - 1]) 0 else 1
            if (d[i][j] == sub) {
                map[i - 1] = j - 1
                i--
                j--
            } else if (d[i][j] == d[i - 1][j] + 1) {
                i--
            } else {
                j--
            }
        }
        for (k in 0 until n) {
            val tj = map[k]
            if (tj < 0) continue
            add(stack[k], tgt[tj])
        }
        // deleted attempts: they were aiming at whatever ended up at that position
        for ((pos, e) in deleted) {
            if (pos < n && map[pos] >= 0) add(e, tgt[map[pos]])
        }
        updateLive()
    }

    private fun add(e: TrainingBus.Event, intended: Char) {
        val slot = engine.slotForChar(intended, e.x) ?: return
        labeled.add(Labeled(slot, e.x, e.y, e.strain, e.pRight, e.ch.lowercaseChar() == intended))
    }

    // ------------------------------------------------------------------ results

    private fun showResults() {
        val imm = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(root.windowToken, 0)
        root.removeAllViews()
        root.addView(text("Your results", 24f, 0xFFFFFFFF.toInt(), true))
        val errors = labeled.count { !it.correct }
        val acc = if (labeled.isEmpty()) 0.0 else 100.0 * (labeled.size - errors) / labeled.size
        val wpm = if (typingMs > 0) (charsTyped / 5.0) / (typingMs / 60000.0) else 0.0
        val missesByKey = labeled.filter { !it.correct }.groupingBy { it.slot }.eachCount()
            .entries.sortedByDescending { it.value }.take(5)
        val letters = Pages.letters
        val worst = missesByKey.joinToString(", ") { "${letters[it.key]?.label ?: "space"} (${it.value})" }
        root.addView(text(String.format("Accuracy %.1f%% · %.0f wpm · %d taps\n", acc, wpm, labeled.size) +
            (if (worst.isNotEmpty()) "Most missed: $worst" else "No misses - nice."), 15f, 0xFFD0D0D8.toInt()).apply {
            setPadding(0, dp(6), 0, dp(10))
        })
        val fit = FitView(this, engine)
        fit.taps = labeled
        root.addView(fit, LinearLayout.LayoutParams(-1, dp(300)))
        val note = text("Dots are your taps: green hit the key you meant, red missed it (the line points to the key you were aiming for).",
            13f, 0xFFA0A0AA.toInt()).apply { setPadding(0, dp(8), 0, dp(8)) }
        root.addView(note)
        val row = LinearLayout(this)
        val apply = Button(this).apply { text = "Apply to my fit"; isAllCaps = false }
        apply.setOnClickListener {
            val before = engine.layout.map { it.copy() }.toTypedArray()
            engine.ingestLabeled(labeled)
            val moved = engine.tuneNow(3)
            prefs.bumpErgo()
            fit.before = before
            fit.invalidate()
            note.text = if (moved > 0) "Moved $moved keys toward where you actually tap (outlines show where they were). Run the test again to keep refining."
            else "Not enough taps per key yet to move anything - run another round."
            apply.isEnabled = false
        }
        row.addView(apply)
        row.addView(Button(this).apply {
            text = "Another round"
            isAllCaps = false
            setOnClickListener {
                labeled.clear()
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
    }

    /** Draws the current fit with the test's taps on top. */
    @SuppressLint("ViewConstructor")
    class FitView(context: Context, private val engine: ErgoEngine) : View(context) {
        var taps: List<Labeled> = emptyList()
        var before: Array<Placed>? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()

        override fun onDraw(c: Canvas) {
            val keys = engine.layout
            if (keys.isEmpty()) return
            var minX = Double.MAX_VALUE
            var maxX = -Double.MAX_VALUE
            var minY = Double.MAX_VALUE
            var maxY = -Double.MAX_VALUE
            for (k in keys) {
                minX = minOf(minX, k.x - k.w / 2); maxX = maxOf(maxX, k.x + k.w / 2)
                minY = minOf(minY, k.y - k.h / 2); maxY = maxOf(maxY, k.y + k.h / 2)
            }
            val pad = 4.0
            val sc = min(width / (maxX - minX + 2 * pad), height / (maxY - minY + 2 * pad)).toFloat()
            val ox = (width - (maxX - minX) * sc) / 2f
            fun px(x: Double) = (ox + (x - minX) * sc).toFloat()
            fun py(y: Double) = (height - ((y - minY + pad) * sc)).toFloat()

            paint.textAlign = Paint.Align.CENTER
            fun drawKeys(list: Array<Placed>, fill: Int, stroke: Int, labels: Boolean) {
                for (k in list) {
                    c.save()
                    c.translate(px(k.x), py(k.y))
                    c.rotate((-Math.toDegrees(k.rot)).toFloat())
                    val w = (k.w * sc).toFloat() - 4
                    val h = (k.h * sc).toFloat() - 4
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
                    if (labels) {
                        val l = Pages.letters[k.slot]?.label
                        if (l != null && l.length == 1) {
                            paint.style = Paint.Style.FILL
                            paint.color = 0xFFF2F2F5.toInt()
                            paint.textSize = h * 0.42f
                            c.drawText(l, 0f, paint.textSize * 0.35f, paint)
                        }
                    }
                    c.restore()
                }
            }
            before?.let { drawKeys(it, 0, 0x88A0A0AA.toInt(), false) }
            drawKeys(keys, 0xFF3A3A40.toInt(), 0, true)
            paint.style = Paint.Style.FILL
            val bySlot = keys.associateBy { it.slot }
            for (t in taps) {
                val x = px(t.x)
                val y = py(t.y)
                if (!t.correct) {
                    bySlot[t.slot]?.let { k ->
                        paint.color = 0x88FF5A5A.toInt()
                        paint.strokeWidth = 2f
                        c.drawLine(x, y, px(k.x), py(k.y), paint)
                    }
                }
                paint.color = if (t.correct) 0xCC4CD964.toInt() else 0xFFFF5A5A.toInt()
                c.drawCircle(x, y, max(3f, sc * 0.45f), paint)
            }
        }
    }
}
