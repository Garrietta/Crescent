package com.garrietta.crescent.settings

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.garrietta.crescent.R
import com.garrietta.crescent.design.Hue
import com.garrietta.crescent.design.Icons
import com.garrietta.crescent.design.Motion
import com.garrietta.crescent.design.Theme
import com.garrietta.crescent.design.Type

/**
 * The app's controls, in the keyboard's own colours and type. Few on purpose: a line that
 * switches, a choice, a slider, a field, a button. Every one is at least 48 dp tall and says
 * what it is to TalkBack.
 */
class Kit(val context: Context, val theme: Theme) {
    val pal = theme.palette
    val icons = Icons(context)
    private val density = context.resources.displayMetrics.density
    fun dp(v: Float) = (v * density + 0.5f).toInt()
    fun dp(v: Int) = dp(v.toFloat())

    enum class Look { QUIET, GO, DANGER, BARE }

    // ------------------------------------------------------------------ words

    fun text(s: CharSequence, size: Float = Type.BODY, color: Int = pal.ink, bold: Boolean = false) = TextView(context).apply {
        text = s
        textSize = size
        setTextColor(color)
        typeface = if (bold) theme.type.bold else theme.type.regular
        setLineSpacing(0f, 1.12f)
    }

    /** Second text: what something does, or what it found. */
    fun note(s: CharSequence) = text(s, Type.SMALL, pal.ink2)

    fun heading(s: String) = text(s, Type.BODY, pal.ink, true).apply { isAccessibilityHeading = true }

    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    /** Lines with a hair between them. */
    fun lines() = column().apply {
        dividerDrawable = GradientDrawable().apply { setColor(pal.hair); setSize(1, maxOf(1, dp(1f))) }
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
    }

    fun shape(color: Int, radius: Float, stroke: Int = 0, width: Float = 1.5f) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != 0) setStroke(dp(width), stroke)
    }

    /** [base] with a soft light where it is touched. */
    fun pressed(base: Drawable?, radius: Float): Drawable =
        RippleDrawable(ColorStateList.valueOf(Hue.fade(pal.live, 0.22f)), base, shape(-1, radius))

    // ------------------------------------------------------------------ buttons

    fun button(label: String, look: Look = Look.QUIET, act: () -> Unit) = text(label, 16f, bold = true).apply {
        gravity = Gravity.CENTER
        minHeight = dp(48)
        dress(this, look)
        button(this)
        setOnClickListener { act() }
    }

    /** Peach is for what commits, so a button can change its look with what it does. */
    fun dress(v: TextView, look: Look) {
        v.setTextColor(when (look) {
            Look.GO -> pal.onGo
            Look.DANGER -> pal.danger
            Look.BARE -> pal.live
            Look.QUIET -> pal.ink
        })
        val side = if (look == Look.BARE) dp(6) else dp(18)
        v.setPadding(side, dp(8), side, dp(8))
        v.background = pressed(when (look) {
            Look.GO -> GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(pal.goTop, pal.goBottom)).apply { cornerRadius = dp(15).toFloat() }
            Look.BARE -> null
            Look.DANGER -> shape(pal.dangerSoft, 15f)
            Look.QUIET -> shape(pal.app2, 15f)
        }, 15f)
    }

    fun iconButton(icon: Int, name: String, color: Int = pal.ink, act: () -> Unit) = ImageView(context).apply {
        setImageDrawable(context.getDrawable(icon)?.mutate()?.apply { setTint(color) })
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = name
        background = pressed(null, 16f)
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        button(this)
        setOnClickListener { act() }
    }

    /** Tells TalkBack that [v] is a button. */
    private fun button(v: View) = describe(v, "android.widget.Button")

    private fun describe(v: View, role: String, more: (AccessibilityNodeInfo) -> Unit = {}) {
        v.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = role
                more(info)
            }
        }
    }

    // ------------------------------------------------------------------ lines

    /** A title, a line under it, and something at the end. The whole line is what is touched. */
    @SuppressLint("ViewConstructor")
    class Line(kit: Kit, title: String, detail: String?) : LinearLayout(kit.context) {
        val title: TextView = kit.text(title)
        val detail: TextView = kit.note(detail ?: "")
        internal var verb: View? = null
        private val words = kit.column()

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = kit.dp(56)
            setPadding(0, kit.dp(9), 0, kit.dp(9))
            words.addView(this.title)
            this.detail.setPadding(0, kit.dp(2), 0, 0)
            words.addView(this.detail)
            this.detail.visibility = if (detail.isNullOrEmpty()) View.GONE else View.VISIBLE
            addView(words, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }

        fun say(s: String) {
            detail.text = s
            detail.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
        }

        /** Whether there is anything for it to do now. */
        fun can(on: Boolean) {
            isEnabled = on
            verb?.visibility = if (on) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun gapBefore(v: View) = v.apply {
        layoutParams = LinearLayout.LayoutParams(layoutParams?.width ?: -2, layoutParams?.height ?: -2).apply { marginStart = dp(14) }
    }

    /** Does one thing: [verb] names it. */
    fun action(title: String, detail: String?, verb: String, look: Look = Look.BARE, act: () -> Unit): Line = Line(this, title, detail).apply {
        val b = button(verb, look, act)
        this.verb = b
        if (look == Look.BARE) {
            // the word is the sign, the whole line is the button
            b.isClickable = false
            b.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            b.background = null
            background = pressed(null, 14f)
            setOnClickListener { act() }
            describe(this, "android.widget.Button")
        }
        addView(gapBefore(b))
    }

    /** Opens something, elsewhere or in here. */
    fun door(title: String, state: String, act: () -> Unit): Line = Line(this, title, null).apply {
        this.title.typeface = theme.type.bold
        minimumHeight = dp(48)
        setPadding(0, dp(4), 0, dp(4))
        addView(gapBefore(note(state).apply { gravity = Gravity.END }))
        background = pressed(null, 14f)
        setOnClickListener { act() }
        describe(this, "android.widget.Button")
    }

    /**
     * Something that can't be taken back: touching it asks, right here in the line, and only the
     * second touch does it.
     */
    fun confirm(title: String, detail: String?, verb: String, question: String, act: () -> Unit): View {
        val box = column()
        lateinit var line: Line
        val ask = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setPadding(0, dp(2), 0, dp(12))
        }
        fun open(on: Boolean) {
            ask.visibility = if (on) View.VISIBLE else View.GONE
            line.say(if (on) question else detail ?: "")
            line.getChildAt(1).visibility = if (on) View.GONE else View.VISIBLE
        }
        line = action(title, detail, verb) { open(true) }
        (line.getChildAt(1) as TextView).setTextColor(pal.danger)
        ask.addView(button("Keep", Look.QUIET) { open(false) }, LinearLayout.LayoutParams(0, -2, 1f))
        ask.addView(button(verb, Look.DANGER) { open(false); act() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        box.addView(line)
        box.addView(ask)
        return box
    }

    /** On or off. The switch is a moon: new when off, full when on. */
    fun toggle(title: String, detail: String?, get: () -> Boolean, set: (Boolean) -> Unit): Line = Line(this, title, detail).apply {
        val moon = MoonSwitch(this@Kit, get())
        addView(gapBefore(moon))
        background = pressed(null, 14f)
        describe(this, "android.widget.Switch") {
            it.isCheckable = true
            it.isChecked = moon.on
        }
        setOnClickListener {
            moon.on = !moon.on
            set(moon.on)
        }
    }

    /** One of a few. Short ones sit beside the title, the rest under it. */
    fun choice(title: String, detail: String?, options: List<Pair<String, String>>, get: () -> String, set: (String) -> Unit): View {
        val seg = Segments(this, options, get, set).apply { contentDescription = title }
        val short = options.sumOf { it.second.length + 3 } + title.length < 30
        val line = Line(this, title, detail)
        if (short) {
            line.addView(gapBefore(seg))
            return line
        }
        return column().apply {
            line.minimumHeight = 0
            line.setPadding(0, dp(11), 0, dp(6))
            addView(line)
            addView(seg, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }
    }

    /** One of several that each need a line of explanation. */
    fun options(options: List<Triple<String, String, String>>, get: () -> String, set: (String) -> Unit): View = column().apply {
        val all = ArrayList<Pair<String, View>>()
        fun paint() { for ((id, dot) in all) { dot.isSelected = id == get(); dot.invalidate() } }
        for ((id, name, detail) in options) {
            val line = Line(this@Kit, name, detail)
            val dot = MoonDot(this@Kit)
            line.addView(dot, 0, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(14) })
            line.background = pressed(null, 14f)
            line.setOnClickListener {
                set(id)
                paint()
            }
            describe(line, "android.widget.RadioButton") {
                it.isCheckable = true
                it.isChecked = id == get()
            }
            all.add(id to dot)
            addView(line)
        }
        paint()
    }

    /** A number on a scale. [moving] hears every step, [done] only where the thumb lets go. */
    fun slider(title: String, min: Int, max: Int, step: Int, get: () -> Int, label: (Int) -> String, moving: (Int) -> Unit = {}, done: (Int) -> Unit): View {
        val box = column()
        val head = Line(this, title, null).apply { minimumHeight = 0; setPadding(0, dp(11), 0, 0) }
        val value = text(label(get()), Type.BODY, pal.ink2)
        head.addView(gapBefore(value))
        box.addView(head)
        val bar = SeekBar(context).apply {
            this.max = (max - min) / step
            progress = ((get() - min).toFloat() / step).toInt().coerceIn(0, this.max)
            splitTrack = false
            minimumHeight = dp(48)
            maxHeight = dp(6)
            minHeight = dp(6)
            progressDrawable = LayerDrawable(arrayOf(shape(pal.hair, 3f), ClipDrawable(shape(pal.live, 3f), Gravity.START, ClipDrawable.HORIZONTAL))).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            thumb = shape(pal.live, 10f, pal.app, 2f).apply { setSize(dp(28), dp(28)) }
            thumbOffset = dp(2)
            setPadding(dp(14), dp(12), dp(14), dp(14))
            contentDescription = title
            stateDescription = label(get())
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            private var held = false
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
                val v = min + p * step
                value.text = label(v)
                s.stateDescription = label(v)
                if (!user) return
                // from TalkBack or a keyboard there is no letting go
                if (held) moving(v) else done(v)
            }
            override fun onStartTrackingTouch(s: SeekBar) { held = true }
            override fun onStopTrackingTouch(s: SeekBar) {
                held = false
                done(min + s.progress * step)
            }
        })
        box.addView(bar, LinearLayout.LayoutParams(-1, dp(48)).apply { marginStart = -dp(12); marginEnd = -dp(12) })
        return box
    }

    enum class Entry { PLAIN, CODE, SECRET, SEVERAL }

    fun input(hint: String, value: String, entry: Entry = Entry.PLAIN, change: (String) -> Unit) = EditText(context).apply {
        setText(value)
        this.hint = hint
        textSize = Type.BODY
        typeface = theme.type.regular
        setTextColor(pal.ink)
        setHintTextColor(pal.ink2)
        highlightColor = Hue.fade(pal.live, 0.3f)
        inputType = when (entry) {
            Entry.SECRET -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            Entry.CODE -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            Entry.SEVERAL -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            Entry.PLAIN -> InputType.TYPE_CLASS_TEXT
        }
        typeface = theme.type.regular // a password type changes it
        if (entry != Entry.SEVERAL) isSingleLine = true
        minHeight = dp(50)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(pal.app2, 14f, pal.live, 2f))
            addState(intArrayOf(), shape(pal.app2, 14f))
        }
        val tint = pal.live
        textCursorDrawable = GradientDrawable().apply { setColor(tint); setSize(dp(2), 1) }
        textSelectHandle?.mutate()?.let { it.setTint(tint); setTextSelectHandle(it) }
        textSelectHandleLeft?.mutate()?.let { it.setTint(tint); setTextSelectHandleLeft(it) }
        textSelectHandleRight?.mutate()?.let { it.setTint(tint); setTextSelectHandleRight(it) }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = change(s?.toString() ?: "")
        })
    }

    /** A named field. A secret one shows itself only while asked to. */
    fun field(title: String, hint: String, value: String, entry: Entry = Entry.PLAIN, change: (String) -> Unit): FieldBox {
        val e = input(hint, value, entry, change).apply { contentDescription = title }
        val box = FieldBox(context, e)
        box.setPadding(0, dp(11), 0, dp(12))
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(title), LinearLayout.LayoutParams(0, -2, 1f))
        if (entry == Entry.SECRET) {
            var open = false
            val eye = button("Show", Look.BARE) {}
            eye.setOnClickListener {
                open = !open
                e.inputType = InputType.TYPE_CLASS_TEXT or (if (open) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD)
                e.typeface = theme.type.regular
                e.setSelection(e.length())
                eye.text = if (open) "Hide" else "Show"
            }
            head.addView(eye, LinearLayout.LayoutParams(-2, dp(40)))
        }
        box.addView(head)
        box.addView(e, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        return box
    }

    @SuppressLint("ViewConstructor")
    class FieldBox(context: Context, val input: EditText) : LinearLayout(context) {
        init { orientation = VERTICAL }
    }

    /** A small thing that can be touched away: a word, a tool. */
    fun chip(label: String, icon: Int = 0, on: Boolean = false, act: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(44)
        setPadding(dp(14), dp(6), dp(14), dp(6))
        val ink = if (on) pal.app else pal.ink
        if (icon != 0) addView(ImageView(context).apply {
            setImageDrawable(context.getDrawable(icon)?.mutate()?.apply { setTint(ink) })
        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })
        addView(text(label, 16f, ink))
        background = pressed(shape(if (on) pal.ink else pal.app2, 14f), 14f)
        contentDescription = label
        button(this)
        setOnClickListener { act() }
    }

    /** Progress of a download. */
    fun meter() = Meter(this)
}

/** The switch: a new moon that waxes to full as it slides over. */
@SuppressLint("ViewConstructor")
class MoonSwitch(private val kit: Kit, start: Boolean) : View(kit.context) {
    private var at = if (start) 1f else 0f
    private var running: ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val disc = Path()

    var on = start
        set(v) {
            if (v == field) return
            field = v
            running?.cancel()
            val to = if (v) 1f else 0f
            if (!Motion.on || !isAttachedToWindow) {
                at = to
                invalidate()
                return
            }
            running = ValueAnimator.ofFloat(at, to).apply {
                duration = 200
                interpolator = Motion.rise
                addUpdateListener { at = it.animatedValue as Float; invalidate() }
                start()
            }
        }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(kit.dp(52), kit.dp(32))

    override fun onDraw(c: Canvas) {
        val p = kit.pal
        val h = height.toFloat()
        val w = width.toFloat()
        val line = kit.dp(1.6f).toFloat()
        val track = Hue.mix(p.app2, p.live, at)
        paint.style = Paint.Style.FILL
        paint.color = track
        c.drawRoundRect(line / 2, line / 2, w - line / 2, h - line / 2, h / 2, h / 2, paint)
        if (at < 1f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = line
            paint.color = Hue.fade(p.ink2, 1f - at)
            c.drawRoundRect(line / 2, line / 2, w - line / 2, h - line / 2, h / 2, h / 2, paint)
        }
        val r = h / 2 - kit.dp(6f)
        val cx = h / 2 + (w - h) * at
        disc.rewind()
        disc.addCircle(cx, h / 2, r, Path.Direction.CW)
        paint.style = Paint.Style.FILL
        paint.color = Hue.mix(p.ink2, p.app, at)
        c.save()
        c.clipPath(disc)
        c.drawPath(disc, paint)
        // the shadow that makes it a crescent, leaving as it fills
        if (at < 1f) {
            paint.color = track
            c.drawCircle(cx + r * (0.62f + 1.5f * at), h / 2 - r * 0.12f, r * 1.02f, paint)
        }
        c.restore()
    }
}

/** A round mark: outline when not chosen, a full moon in its ring when chosen. */
@SuppressLint("ViewConstructor")
class MoonDot(private val kit: Kit) : View(kit.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val r = minOf(width, height) / 2f
        val line = kit.dp(1.8f).toFloat()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = line
        paint.color = if (isSelected) kit.pal.live else kit.pal.ink2
        c.drawCircle(width / 2f, height / 2f, r - line, paint)
        if (isSelected) {
            paint.style = Paint.Style.FILL
            c.drawCircle(width / 2f, height / 2f, r - line * 2.8f, paint)
        }
    }
}

/** A few short choices side by side; the chosen one is inked in. */
@SuppressLint("ViewConstructor")
class Segments(private val kit: Kit, options: List<Pair<String, String>>, private val get: () -> String, set: (String) -> Unit) : LinearLayout(kit.context) {
    private val all = ArrayList<Pair<String, TextView>>()
    /** The widest name, written the way the chosen one is, px. */
    private val widest: Float by lazy {
        val p = Paint().apply { typeface = kit.theme.type.bold; textSize = all[0].second.textSize }
        all.maxOf { (_, v) -> p.measureText(v.text.toString()) }
    }
    private var fittedTo = -1

    init {
        orientation = HORIZONTAL
        setPadding(kit.dp(4), kit.dp(4), kit.dp(4), kit.dp(4))
        background = kit.shape(kit.pal.app2, 15f)
        for ((id, name) in options) {
            val v = kit.text(name, SIZE).apply {
                gravity = Gravity.CENTER
                minHeight = kit.dp(42)
                maxLines = 2
                setPadding(kit.dp(ROOM), kit.dp(5), kit.dp(ROOM), kit.dp(5))
                setOnClickListener {
                    if (get() == id) return@setOnClickListener
                    set(id)
                    paint()
                }
                accessibilityDelegate = object : AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = "android.widget.RadioButton"
                        info.isCheckable = true
                        info.isChecked = get() == id
                    }
                }
            }
            all.add(id to v)
            addView(v, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        paint()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        // beside a title it is as wide as its longest word times the count, so all stay equal
        val room = MeasureSpec.getSize(widthSpec)
        val w = if (MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY) room else {
            val each = widest.toInt() + 2 * kit.dp(ROOM) + kit.dp(2)
            (each * all.size + paddingLeft + paddingRight).let { if (room > 0) minOf(it, room) else it }
        }
        fit((w - paddingLeft - paddingRight) / all.size)
        super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), heightSpec)
    }

    /** Four names in a narrow column stand closer and a little smaller rather than break in two. */
    private fun fit(cell: Int) {
        if (cell <= 0 || cell == fittedTo) return
        fittedTo = cell
        val tight = widest + 2 * kit.dp(ROOM) > cell
        val size = if (tight) (SIZE * (cell - 2 * kit.dp(5)) / widest).coerceIn(12.5f, SIZE) else SIZE
        val side = kit.dp(if (tight) 3 else ROOM)
        for ((_, v) in all) {
            v.textSize = size
            v.setPadding(side, v.paddingTop, side, v.paddingBottom)
        }
    }

    fun paint() {
        val now = get()
        for ((id, v) in all) {
            val on = id == now
            v.setTextColor(if (on) kit.pal.app else kit.pal.ink)
            v.typeface = if (on) kit.theme.type.bold else kit.theme.type.regular
            v.background = if (on) kit.shape(kit.pal.ink, 11f) else kit.pressed(null, 11f)
        }
    }

    private companion object {
        const val SIZE = 15.5f
        /** Beside each name, dp. */
        const val ROOM = 12
    }
}

/** A bar that fills from left to right. */
@SuppressLint("ViewConstructor")
class Meter(private val kit: Kit) : View(kit.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var part = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), kit.dp(22))

    override fun onDraw(c: Canvas) {
        val h = kit.dp(6f).toFloat()
        val y = height / 2f
        paint.color = kit.pal.hair
        c.drawRoundRect(0f, y - h / 2, width.toFloat(), y + h / 2, h / 2, h / 2, paint)
        paint.color = kit.pal.live
        c.drawRoundRect(0f, y - h / 2, width * part, y + h / 2, h / 2, h / 2, paint)
    }
}

/** Wraps its children onto as many rows as they need. */
class Flow(context: Context) : ViewGroup(context) {
    private val gap = (8 * resources.displayMetrics.density).toInt()

    private inline fun walk(width: Int, each: (View, Int, Int) -> Unit): Int {
        var x = 0
        var y = 0
        var row = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == GONE) continue
            if (x > 0 && x + v.measuredWidth > width) {
                x = 0
                y += row + gap
                row = 0
            }
            each(v, x, y)
            x += v.measuredWidth + gap
            row = maxOf(row, v.measuredHeight)
        }
        return y + row
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        setMeasuredDimension(w, walk(w) { _, _, _ -> })
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        walk(r - l) { v, x, y -> v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight) }
    }
}

/**
 * Its children in one column, or in two when there is room, kept in order and split where the
 * two come out most even.
 */
class Columns(context: Context, private val wide: Int, private val gutter: Int, private val between: Int) : ViewGroup(context) {
    private var cut = Int.MAX_VALUE
    private var each = 0

    private fun shown() = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val kids = shown()
        val two = w >= wide && kids.size > 1
        each = if (two) (w - gutter) / 2 else w
        for (v in kids) v.measure(MeasureSpec.makeMeasureSpec(each, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        fun tall(l: List<View>) = l.sumOf { it.measuredHeight } + between * maxOf(0, l.size - 1)
        cut = Int.MAX_VALUE
        var h = tall(kids)
        if (two) for (i in 1 until kids.size) {
            val t = maxOf(tall(kids.subList(0, i)), tall(kids.subList(i, kids.size)))
            if (t < h) {
                h = t
                cut = i
            }
        }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var x = 0
        var y = 0
        for ((i, v) in shown().withIndex()) {
            if (i == cut) {
                x = each + gutter
                y = 0
            }
            v.layout(x, y, x + each, y + v.measuredHeight)
            y += v.measuredHeight + between
        }
    }
}
