package com.garrietta.crescent

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.garrietta.crescent.core.EmojiSearch

private fun Context.dpi(v: Float): Int = (v * resources.displayMetrics.density).toInt()

private fun pill(color: Int, radius: Float) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
}

/**
 * Backspace that repeats while held, as the key does: once on touch, then again and again
 * after a short wait.
 */
@SuppressLint("ClickableViewAccessibility")
private fun View.repeatOnHold(action: () -> Unit) {
    val h = Handler(Looper.getMainLooper())
    val again = object : Runnable {
        override fun run() {
            action()
            h.postDelayed(this, 55)
        }
    }
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                v.isPressed = true
                action()
                h.postDelayed(again, 420)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.isPressed = false
                h.removeCallbacks(again)
            }
        }
        true
    }
}

/**
 * The emoji picker shown in place of the keys: a row of tabs (search, recent, then each kind of
 * emoji), every emoji in one grid that scrolls through the kinds in order under a heading each
 * (the tab of the kind on screen lights up; a tab jumps to its kind), and ABC / space / delete
 * along the bottom. Search hands back to the keyboard ([onSearch]): the keys type the words and
 * the matches show along the top.
 */
@SuppressLint("ViewConstructor")
class EmojiPanel(
    context: Context,
    private val theme: KbTheme,
    private val data: EmojiSearch,
    recents: List<String>,
    private val onEmoji: (String) -> Unit,
    private val onBack: () -> Unit,
    private val onDelete: () -> Unit,
    private val onSpace: () -> Unit,
    private val onSearch: () -> Unit,
) : LinearLayout(context) {

    private class Section(val title: String, val icon: String, val items: List<String>)

    /** A heading (items null) or one line of the grid. */
    private class Row(val section: Int, val items: List<String>?)

    private val sections = ArrayList<Section>()
    private val rows = ArrayList<Row>()
    private val headerRow = ArrayList<Int>()
    private val tabs = LinearLayout(context)
    private val tabViews = ArrayList<TextView>()
    private val list = ListView(context)
    private var cols = 0
    private var lit = -1
    private val cellH = context.dpi(46f)

    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int): Any = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (rows[position].items == null) 0 else 1
        override fun isEnabled(position: Int) = false

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row = rows[position]
            val items = row.items
            if (items == null) {
                val tv = (convertView as? TextView) ?: TextView(context).apply {
                    textSize = 12.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(theme.textDim)
                    setPadding(context.dpi(8f), context.dpi(10f), 0, context.dpi(4f))
                }
                tv.text = sections[row.section].title
                return tv
            }
            val line = (convertView as? LinearLayout)?.takeIf { it.childCount == cols } ?: LinearLayout(context).apply {
                orientation = HORIZONTAL
                layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cellH)
                repeat(cols) {
                    addView(TextView(context).apply {
                        gravity = Gravity.CENTER
                        textSize = 26f
                        background = pressable()
                    }, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                }
            }
            for (i in 0 until cols) {
                val cell = line.getChildAt(i) as TextView
                val e = items.getOrNull(i)
                cell.text = e ?: ""
                if (e != null) cell.setOnClickListener { onEmoji(e) } else cell.setOnClickListener(null)
                cell.isClickable = e != null
            }
            return line
        }
    }

    init {
        orientation = VERTICAL
        background = pill(theme.panel, context.dpi(22f).toFloat())
        setPadding(context.dpi(6f), context.dpi(4f), context.dpi(6f), context.dpi(6f))

        if (recents.isNotEmpty()) sections.add(Section("Recently used", "🕘", recents))
        for (c in data.categories()) {
            sections.add(Section(EmojiSearch.CATEGORY_NAMES[c], EmojiSearch.CATEGORY_ICONS[c], data.category(c)))
        }

        tabs.orientation = HORIZONTAL
        tabs.addView(tab("🔍") { onSearch() }, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        for ((i, s) in sections.withIndex()) {
            val tv = tab(s.icon) { jumpTo(i) }
            tabViews.add(tv)
            tabs.addView(tv, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        addView(tabs, LayoutParams(LayoutParams.MATCH_PARENT, context.dpi(40f)))

        list.divider = null
        list.isVerticalScrollBarEnabled = false
        list.selector = pill(0, 0f)
        list.adapter = adapter
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) {
                rows.getOrNull(first)?.let { light(it.section) }
            }
        })
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        val bottom = LinearLayout(context)
        bottom.orientation = HORIZONTAL
        bottom.addView(button("ABC", 1.2f).apply { setOnClickListener { onBack() } })
        bottom.addView(button("space", 3f).apply { setOnClickListener { onSpace() } })
        bottom.addView(button("⌫", 1.2f).apply { repeatOnHold { onDelete() } })
        addView(bottom, LayoutParams(LayoutParams.MATCH_PARENT, context.dpi(44f)))
        light(0)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val n = ((w - paddingLeft - paddingRight) / context.dpi(46f)).coerceIn(6, 16)
        // off the layout pass: the list's rows change and it hears of it in one go
        post { buildRows(n) }
    }

    private fun buildRows(n: Int) {
        if (n == cols) return
        val next = ArrayList<Row>()
        val heads = ArrayList<Int>()
        for ((si, s) in sections.withIndex()) {
            heads.add(next.size)
            next.add(Row(si, null))
            var i = 0
            while (i < s.items.size) {
                next.add(Row(si, s.items.subList(i, minOf(s.items.size, i + n))))
                i += n
            }
        }
        cols = n
        rows.clear()
        rows.addAll(next)
        headerRow.clear()
        headerRow.addAll(heads)
        adapter.notifyDataSetChanged()
    }

    private fun jumpTo(section: Int) {
        val at = headerRow.getOrNull(section) ?: return
        list.setSelection(at)
        light(section)
    }

    private fun light(section: Int) {
        if (section == lit) return
        lit = section
        for ((i, tv) in tabViews.withIndex()) {
            tv.background = if (i == section) pill(theme.key, context.dpi(12f).toFloat()) else null
            tv.alpha = if (i == section) 1f else 0.6f
        }
    }

    private fun tab(icon: String, click: () -> Unit): TextView = TextView(context).apply {
        text = icon
        textSize = 19f
        gravity = Gravity.CENTER
        setOnClickListener { click() }
    }

    private fun pressable() = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), pill(theme.keyPressed, context.dpi(12f).toFloat()))
    }

    private fun button(label: String, weight: Float): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = 15f
        setTextColor(theme.text)
        background = pill(theme.keyFn, context.dpi(12f).toFloat())
        layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, weight).apply {
            val m = context.dpi(3f)
            setMargins(m, m, m, m)
        }
    }
}

/** Clipboard history shown in place of the keys: cards in two columns, newest (and pinned) first. */
@SuppressLint("ViewConstructor")
class ClipboardPanel(
    context: Context,
    private val theme: KbTheme,
    private val store: ClipStore,
    private val onPick: (String) -> Unit,
    private val onPasteNow: (() -> Unit)?,
    private val onBack: () -> Unit,
) : LinearLayout(context) {

    private var items: List<ClipStore.Clip> = emptyList()
    private val grid = GridView(context)
    private val empty = TextView(context)
    private val cardH = context.dpi(98f)

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val clip = items[position]
            val card = LinearLayout(context)
            card.orientation = VERTICAL
            card.background = pill(theme.key, context.dpi(14f).toFloat())
            card.setPadding(context.dpi(11f), context.dpi(9f), context.dpi(2f), 0)
            card.layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cardH)
            card.addView(TextView(context).apply {
                text = clip.text.trim().replace(Regex("\\s+"), " ")
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                textSize = 13.5f
                setLineSpacing(0f, 1.05f)
                setTextColor(theme.text)
                setPadding(0, 0, context.dpi(9f), 0)
            }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
            val actions = LinearLayout(context)
            actions.orientation = HORIZONTAL
            actions.gravity = Gravity.END or Gravity.CENTER_VERTICAL
            actions.addView(small(if (clip.pinned) "📌" else "pin", if (clip.pinned) theme.accent else theme.textDim) {
                store.togglePin(clip.text)
                refresh()
            })
            actions.addView(small("✕", theme.textDim) {
                store.remove(clip.text)
                refresh()
            })
            card.addView(actions, LayoutParams(LayoutParams.MATCH_PARENT, context.dpi(30f)))
            card.setOnClickListener { onPick(clip.text) }
            return card
        }
    }

    init {
        orientation = VERTICAL
        background = pill(theme.panel, context.dpi(22f).toFloat())
        setPadding(context.dpi(8f), context.dpi(4f), context.dpi(8f), context.dpi(6f))

        val header = LinearLayout(context)
        header.orientation = HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.addView(TextView(context).apply {
            text = "Clipboard"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(theme.text)
            setPadding(context.dpi(4f), 0, 0, 0)
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (onPasteNow != null) header.addView(small("Paste", theme.text) { onPasteNow.invoke() })
        header.addView(small("Clear", theme.textDim) {
            store.clearUnpinned()
            refresh()
        })
        header.addView(small("ABC", theme.accent) { onBack() })
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, context.dpi(40f)))

        empty.text = "Copy something and it shows up here. Tap to paste · pin to keep."
        empty.setTextColor(theme.textDim)
        empty.textSize = 14f
        empty.gravity = Gravity.CENTER
        empty.setPadding(context.dpi(16f), context.dpi(24f), context.dpi(16f), 0)
        addView(empty, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        grid.numColumns = 2
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.horizontalSpacing = context.dpi(6f)
        grid.verticalSpacing = context.dpi(6f)
        grid.selector = pill(0, 0f)
        grid.isVerticalScrollBarEnabled = false
        grid.adapter = adapter
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        refresh()
    }

    private fun small(label: String, color: Int, click: () -> Unit): TextView = TextView(context).apply {
        text = label
        textSize = 13.5f
        setTextColor(color)
        gravity = Gravity.CENTER
        setPadding(context.dpi(10f), context.dpi(6f), context.dpi(10f), context.dpi(6f))
        setOnClickListener { click() }
    }

    fun refresh() {
        items = store.all()
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }
}
