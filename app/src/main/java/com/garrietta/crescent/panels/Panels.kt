package com.garrietta.crescent.panels

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeProvider
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.garrietta.crescent.R
import com.garrietta.crescent.core.EmojiSearch
import com.garrietta.crescent.data.Clip
import com.garrietta.crescent.design.Icons
import com.garrietta.crescent.design.Theme
import com.garrietta.crescent.keyboard.DrawnNodes
import com.garrietta.crescent.layout.Mode

/** Shared look of everything that opens where the keys were. */
abstract class Panel(context: Context, protected val theme: Theme, protected val icons: Icons, navPx: Int) : LinearLayout(context) {
    protected val density: Float = resources.displayMetrics.density
    protected fun dp(v: Float) = (v * density + 0.5f).toInt()
    protected val pal = theme.palette

    init {
        orientation = VERTICAL
        setBackgroundColor(pal.canvas)
        setPadding(0, 0, 0, navPx)
        isClickable = true
    }

    protected fun round(color: Int, r: Float, stroke: Int = 0, w: Float = 1f) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = r * density
        if (stroke != 0) setStroke(maxOf(1, dp(w)), stroke)
    }

    protected fun iconButton(icon: Int, name: String, act: () -> Unit) = ImageView(context).apply {
        setImageDrawable(context.getDrawable(icon)?.mutate()?.apply { setTint(pal.legend) })
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = name
        setOnClickListener { act() }
    }

    protected fun label(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = s
        textSize = size * density / resources.displayMetrics.scaledDensity
        setTextColor(color)
        typeface = if (bold) theme.type.bold else theme.type.medium
    }

    /** ABC, space and delete stay where the thumbs know them. */
    protected fun foot(back: () -> Unit, delete: (Boolean) -> Unit, middle: View?): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10f), dp(4f), dp(10f), dp(6f))
        addView(label("ABC", 15.5f, pal.legend, true).apply {
            gravity = Gravity.CENTER
            background = round(pal.fnTop, 15f, pal.edge)
            contentDescription = "Back to letters"
            setOnClickListener { back() }
        }, LayoutParams(dp(62f), dp(46f)))
        if (middle != null) addView(middle, LayoutParams(0, dp(46f), 1f).apply { leftMargin = dp(8f); rightMargin = dp(8f) })
        else addView(View(context), LayoutParams(0, 1, 1f))
        addView(repeating(iconButton(R.drawable.ic_delete, "Delete") {}, delete).apply { background = round(pal.fnTop, 15f, pal.edge) }, LayoutParams(dp(62f), dp(46f)))
    }

    /** Fires once when touched and keeps going while held. */
    @SuppressLint("ClickableViewAccessibility")
    private fun repeating(v: ImageView, act: (Boolean) -> Unit): ImageView {
        val r = object : Runnable {
            override fun run() {
                act(true)
                v.postDelayed(this, 60)
            }
        }
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    act(false)
                    v.postDelayed(r, 400)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.removeCallbacks(r)
            }
            true
        }
        // the panel can close under a finger that is still down
        v.addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(gone: View) {}
            override fun onViewDetachedFromWindow(gone: View) { v.removeCallbacks(r) }
        })
        return v
    }
}

/** The emoji set, one drawn row at a time. On the split keyboard each row leaves the middle free. */
@SuppressLint("ViewConstructor")
class EmojiPanel(
    context: Context, theme: Theme, icons: Icons, navPx: Int,
    private val data: EmojiSearch, private val recent: List<String>, private var tone: Int, private val split: Boolean,
    private val onEmoji: (String) -> Unit, private val onTone: (Int) -> Unit, onBack: () -> Unit, onDelete: (Boolean) -> Unit, onSearch: () -> Unit,
) : Panel(context, theme, icons, navPx) {

    private class Row(val title: String?, val items: List<String>)

    private val rows = ArrayList<Row>()
    private val starts = LinkedHashMap<Int, Int>()
    private val list = ListView(context)
    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int) = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(i: Int) = if (rows[i].title != null) 0 else 1
        override fun isEnabled(i: Int) = false
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val r = rows[i]
            if (r.title != null) return ((old as? TextView) ?: label("", 14f, pal.hint, true).apply { setPadding(dp(14f), dp(8f), 0, dp(2f)) }).apply { text = r.title }
            return ((old as? EmojiRow) ?: EmojiRow(context)).apply { set(r.items) }
        }
    }

    init {
        val cats = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        cats.addView(iconButton(R.drawable.ic_search, "Search emoji", onSearch), LayoutParams(dp(44f), LayoutParams.MATCH_PARENT))
        for (c in data.categories()) cats.addView(TextView(context).apply {
            text = EmojiSearch.CATEGORY_ICONS[c]
            textSize = 17f
            gravity = Gravity.CENTER
            contentDescription = EmojiSearch.CATEGORY_NAMES[c]
            setOnClickListener { starts[c]?.let { list.setSelectionFromTop(it, 0) } }
        }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        list.divider = null
        list.selector = GradientDrawable()
        list.isVerticalScrollBarEnabled = false
        list.adapter = adapter
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(foot(onBack, onDelete, cats))
    }

    private var cols = 0

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        val usable = if (split) (w - GAP * w) else w.toFloat()
        val n = (usable / dp(52f)).toInt().coerceAtLeast(6).let { if (split) it / 2 * 2 else it }
        if (n != cols) {
            cols = n
            post { build() }
        }
    }

    private fun build() {
        rows.clear()
        starts.clear()
        fun add(title: String, items: List<String>) {
            rows.add(Row(title, emptyList()))
            for (r in items.chunked(cols)) rows.add(Row(null, r))
        }
        if (recent.isNotEmpty()) add("Recent", recent.take(2 * cols))
        for (c in data.categories()) {
            starts[c] = rows.size
            add(EmojiSearch.CATEGORY_NAMES[c], data.category(c))
        }
        adapter.notifyDataSetChanged()
    }

    /** One row of emoji, drawn rather than built from views: scrolling creates nothing. */
    @SuppressLint("ViewConstructor")
    private inner class EmojiRow(context: Context) : View(context) {
        private var items: List<String> = emptyList()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(28f).toFloat(); textAlign = Paint.Align.CENTER }
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.line }
        private var down = -1
        private var held = false
        private val hold = Runnable {
            val e = items.getOrNull(down) ?: return@Runnable
            if (Tones.takes(e)) {
                held = true
                pickTone(e)
            }
        }

        private val nodes = object : DrawnNodes(this@EmojiRow) {
            override val count get() = items.size
            override fun name(id: Int) = Tones.with(items[id], tone)
            override fun place(id: Int) = centre(id).let { RectF(it - dp(22f), 0f, it + dp(22f), height.toFloat()) }
            override fun at(x: Float, y: Float) = items.indices.firstOrNull { place(it).contains(x, y) } ?: -1
            override fun press(id: Int) = onEmoji(Tones.with(items[id], tone))
            override fun canHold(id: Int) = Tones.takes(items[id])
            override fun hold(id: Int) = pickTone(items[id])
        }

        override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = nodes
        override fun dispatchHoverEvent(e: MotionEvent) = nodes.hover(e) || super.dispatchHoverEvent(e)

        fun set(l: List<String>) {
            items = l
            nodes.changed()
            invalidate()
        }

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), dp(50f))

        private fun centre(i: Int): Float {
            val side = dp(6f)
            if (!split) return side + (width - 2 * side) * (i + 0.5f) / cols
            val half = cols / 2
            val room = (width * (1 - GAP)) / 2 - side
            return if (i < half) side + room * (i + 0.5f) / half else width - side - room * (cols - i - 0.5f) / half
        }

        override fun onDraw(c: Canvas) {
            val y = height / 2f - (p.descent() + p.ascent()) / 2
            for ((i, e) in items.withIndex()) {
                val x = centre(i)
                if (i == down) c.drawRoundRect(RectF(x - dp(24f), dp(1f).toFloat(), x + dp(24f), height - dp(1f).toFloat()), dp(14f).toFloat(), dp(14f).toFloat(), bg)
                c.drawText(Tones.with(e, tone), x, y, p)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    held = false
                    down = items.indices.minByOrNull { Math.abs(centre(it) - e.x) }?.takeIf { Math.abs(centre(it) - e.x) < dp(30f) } ?: -1
                    postDelayed(hold, 380)
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(hold)
                    val i = down
                    down = -1
                    invalidate()
                    if (i >= 0 && !held) items.getOrNull(i)?.let { onEmoji(Tones.with(it, tone)) }
                }
                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(hold)
                    down = -1
                    invalidate()
                }
            }
            return true
        }
    }

    /** Six tones in place of the list's top; the one picked is used for every emoji that has them. */
    private fun pickTone(e: String) {
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            background = round(pal.stoneTop, 18f, pal.sheen, 1.5f)
        }
        for (t in 0..5) row.addView(TextView(context).apply {
            text = Tones.with(e, t)
            textSize = 26f
            gravity = Gravity.CENTER
            if (t == tone) background = round(pal.line, 12f)
            setOnClickListener {
                tone = t
                onTone(t)
                onEmoji(Tones.with(e, t))
                (row.parent as? ViewGroup)?.removeView(row)
                adapter.notifyDataSetChanged()
            }
        }, LayoutParams(dp(50f), dp(48f)))
        addView(row, 0, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(4f) })
    }

    private companion object {
        const val GAP = 0.34f
    }
}

/** Skin tones: which emoji take one, and the emoji with it. */
object Tones {
    fun takes(e: String): Boolean {
        var n = 0
        var i = 0
        while (i < e.length) {
            val cp = e.codePointAt(i)
            if (UCharacter.hasBinaryProperty(cp, UProperty.EMOJI_MODIFIER_BASE)) n++
            i += Character.charCount(cp)
        }
        return n == 1
    }

    fun with(e: String, tone: Int): String {
        if (tone !in 1..5 || !takes(e)) return e
        val b = StringBuilder(e.length + 2)
        var i = 0
        while (i < e.length) {
            val cp = e.codePointAt(i)
            i += Character.charCount(cp)
            b.appendCodePoint(cp)
            if (UCharacter.hasBinaryProperty(cp, UProperty.EMOJI_MODIFIER_BASE)) {
                b.appendCodePoint(0x1F3FA + tone)
                if (i < e.length && e.codePointAt(i) == 0xFE0F) i++ // the tone replaces the "draw as emoji" mark
            }
        }
        return b.toString()
    }
}

/** Everything copied lately. Touch one to paste it, hold it to pin or remove it. */
@SuppressLint("ViewConstructor")
class ClipPanel(
    context: Context, theme: Theme, icons: Icons, navPx: Int, clips: List<Clip>, private val split: Boolean, historyOn: Boolean,
    private val onPaste: (Clip) -> Unit, private val onPin: (Clip) -> Unit, private val onRemove: (Clip) -> Unit,
    onClear: () -> Unit, onBack: () -> Unit, onDelete: (Boolean) -> Unit,
) : Panel(context, theme, icons, navPx) {

    private class Card(val text: TextView, val meta: TextView, val pin: ImageView, val picture: ImageView)

    init {
        if (clips.isEmpty()) {
            addView(label(if (historyOn) "Copy something and it shows up here." else "Clipboard history is off. Turn it on in Settings, under Clipboard and privacy.", 16f, pal.hint).apply {
                gravity = Gravity.CENTER
                setPadding(dp(28f), 0, dp(28f), 0)
            }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            val grid = GridView(context)
            grid.numColumns = 2
            grid.verticalSpacing = dp(8f)
            grid.horizontalSpacing = dp(8f)
            grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
            grid.isVerticalScrollBarEnabled = false
            grid.selector = GradientDrawable()
            grid.setPadding(dp(10f), dp(2f), dp(10f), dp(6f))
            grid.clipToPadding = false
            grid.adapter = object : BaseAdapter() {
                override fun getCount() = clips.size
                override fun getItem(i: Int) = clips[i]
                override fun getItemId(i: Int) = i.toLong()
                override fun getView(i: Int, old: View?, parent: ViewGroup): View = card(clips[i], old)
            }
            grid.addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ ->
                // on the split keyboard: one column under each thumb, nothing in between
                val gap = if (split) ((r - l) * 0.3f).toInt() else dp(8f)
                if (grid.horizontalSpacing != gap) grid.post { grid.horizontalSpacing = gap }
            }
            addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
        val clear = if (clips.any { !it.pinned }) label("Clear unpinned", 15f, pal.hint, true).apply {
            gravity = Gravity.CENTER
            setOnClickListener { onClear() }
        } else null
        addView(foot(onBack, onDelete, clear))
    }

    private fun card(c: Clip, old: View?): View {
        val v = old as? FrameLayout ?: FrameLayout(context).apply {
            val text = label("", 15f, pal.legend).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END }
            val meta = label("", 13f, pal.hint)
            val pin = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER }
            val pic = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = round(pal.line, 10f) }
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(pic, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(64f)))
                addView(text)
                addView(meta)
            }, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(26f) })
            addView(pin, FrameLayout.LayoutParams(dp(40f), dp(40f), Gravity.TOP or Gravity.END).apply { topMargin = -dp(8f); rightMargin = -dp(10f) })
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            minimumHeight = dp(66f)
            background = round(pal.stoneBottom, 16f, pal.edge)
            tag = Card(text, meta, pin, pic)
        }
        val h = v.tag as Card
        h.picture.visibility = if (c.image != null) VISIBLE else GONE
        h.text.visibility = if (c.image != null) GONE else VISIBLE
        if (c.image != null) try { h.picture.setImageURI(c.image) } catch (_: Exception) { h.picture.setImageDrawable(null) }
        h.text.text = c.text.take(240).trim()
        h.meta.text = if (c.pinned) "Pinned" else ago(System.currentTimeMillis() - c.time)
        h.pin.setImageDrawable(context.getDrawable(if (c.image != null) R.drawable.ic_close else R.drawable.ic_pin)?.mutate()?.apply { setTint(if (c.pinned) pal.commit else pal.hint); })
        h.pin.contentDescription = if (c.image != null) "Remove" else if (c.pinned) "Unpin" else "Pin"
        h.pin.setOnClickListener { if (c.image != null) onRemove(c) else onPin(c) }
        v.setOnClickListener { onPaste(c) }
        v.setOnLongClickListener { ask(c, v as FrameLayout); true }
        return v
    }

    /** Held: the card itself asks, so nothing pops up away from the thumb. */
    private fun ask(c: Clip, v: FrameLayout) {
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            background = round(pal.stoneTop, 16f, pal.sheen, 1.5f)
            isClickable = true
        }
        fun add(s: String, color: Int, act: () -> Unit) = row.addView(label(s, 15f, color, true).apply { gravity = Gravity.CENTER; setOnClickListener { act() } }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        add("Remove", pal.danger) { onRemove(c) }
        if (c.image == null) add(if (c.pinned) "Unpin" else "Pin", pal.legend) { onPin(c) }
        add("Back", pal.hint) { v.removeView(row) }
        v.addView(row, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply { setMargins(-v.paddingLeft, -v.paddingTop, -v.paddingRight, -v.paddingBottom) })
    }

    companion object {
        fun ago(ms: Long): String = when {
            ms < 60_000 -> "Just now"
            ms < 3_600_000 -> "${ms / 60_000} min ago"
            ms < 86_400_000 -> "${ms / 3_600_000} h ago"
            ms < 2 * 86_400_000L -> "Yesterday"
            else -> "${ms / 86_400_000} days ago"
        }
    }
}

/** Which keyboard: split, curved, or in reach of one thumb. */
@SuppressLint("ViewConstructor")
class LayoutPanel(
    context: Context, theme: Theme, icons: Icons, navPx: Int, modes: List<Mode>, now: Mode,
    onPick: (Mode) -> Unit, onMeasure: () -> Unit, onTest: () -> Unit, onBack: () -> Unit, onDelete: (Boolean) -> Unit,
) : Panel(context, theme, icons, navPx) {
    init {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER; setPadding(dp(8f), 0, dp(8f), 0) }
        for (m in modes) row.addView(LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            background = if (m == now) round(pal.stoneBottom, 18f, pal.goBottom, 2.5f) else round(pal.stoneBottom, 18f, pal.edge)
            addView(ImageView(context).apply { setImageDrawable(context.getDrawable(icon(m))?.mutate()?.apply { setTint(pal.legend) }) }, LinearLayout.LayoutParams(dp(34f), dp(34f)))
            addView(label(name(m), 15f, pal.legend, m == now).apply { gravity = Gravity.CENTER; setPadding(0, dp(6f), 0, 0) })
            contentDescription = name(m) + if (m == now) ", in use" else ""
            setOnClickListener { onPick(m) }
        }, LayoutParams(0, dp(96f), 1f).apply { setMargins(dp(4f), 0, dp(4f), 0); (this as LinearLayout.LayoutParams).gravity = Gravity.CENTER })
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        val fit = LinearLayout(context).apply { gravity = Gravity.CENTER }
        fun act(s: String, f: () -> Unit) = fit.addView(label(s, 15f, pal.live, true).apply { gravity = Gravity.CENTER; setOnClickListener { f() } }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        act("Typing test", onTest)
        act("Measure thumbs", onMeasure)
        addView(foot(onBack, onDelete, fit))
    }

    companion object {
        fun name(m: Mode) = when (m) { Mode.FULL -> "Curved"; Mode.SPLIT -> "Split"; Mode.ONE_RIGHT -> "Right thumb"; Mode.ONE_LEFT -> "Left thumb" }
        fun icon(m: Mode) = when (m) { Mode.FULL -> R.drawable.ic_curved; Mode.SPLIT -> R.drawable.ic_layout; Mode.ONE_RIGHT -> R.drawable.ic_right; Mode.ONE_LEFT -> R.drawable.ic_left }
    }
}
