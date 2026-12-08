package com.garrietta.crescent

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

private fun Context.dpi(v: Float): Int = (v * resources.displayMetrics.density).toInt()

private fun pill(color: Int, radius: Float) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
}

/** Emoji picker shown in place of the keys. */
@SuppressLint("ViewConstructor")
class EmojiPanel(
    context: Context,
    private val theme: KbTheme,
    private val recents: () -> List<String>,
    private val onEmoji: (String) -> Unit,
    private val onBack: () -> Unit,
    private val onDelete: () -> Unit,
    private val onSpace: () -> Unit,
) : LinearLayout(context) {

    private val grid = GridView(context)
    private val tabs = LinearLayout(context)
    private var current: List<String> = emptyList()

    private val adapter = object : BaseAdapter() {
        override fun getCount() = current.size
        override fun getItem(position: Int): Any = current[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val tv = (convertView as? TextView) ?: TextView(context).apply {
                gravity = Gravity.CENTER
                textSize = 27f
                layoutParams = android.widget.AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dpi(50f))
            }
            tv.text = current[position]
            return tv
        }
    }

    init {
        orientation = VERTICAL
        background = pill(theme.panel, context.dpi(22f).toFloat())
        setPadding(context.dpi(6f), context.dpi(4f), context.dpi(6f), context.dpi(6f))

        val scroll = HorizontalScrollView(context)
        scroll.isHorizontalScrollBarEnabled = false
        tabs.orientation = HORIZONTAL
        scroll.addView(tabs)
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, context.dpi(42f)))

        grid.numColumns = GridView.AUTO_FIT
        grid.columnWidth = context.dpi(50f)
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, pos, _ -> onEmoji(current[pos]) }
        grid.isVerticalScrollBarEnabled = false
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        val bottom = LinearLayout(context)
        bottom.orientation = HORIZONTAL
        bottom.addView(button("ABC", 1f) { onBack() })
        bottom.addView(button("space", 3f) { onSpace() })
        bottom.addView(button("⌫", 1f) { onDelete() })
        addView(bottom, LayoutParams(LayoutParams.MATCH_PARENT, context.dpi(46f)))

        buildTabs()
        val r = recents()
        show(if (r.isNotEmpty()) r else Emoji.categories[0].items)
    }

    private fun button(label: String, weight: Float, click: () -> Unit): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = 15f
        setTextColor(theme.text)
        background = pill(theme.keyFn, context.dpi(12f).toFloat())
        setOnClickListener { click() }
        layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, weight).apply {
            val m = context.dpi(3f)
            setMargins(m, m, m, m)
        }
    }

    private fun buildTabs() {
        tabs.removeAllViews()
        fun tab(icon: String, items: () -> List<String>) {
            tabs.addView(TextView(context).apply {
                text = icon
                textSize = 20f
                gravity = Gravity.CENTER
                setPadding(context.dpi(10f), 0, context.dpi(10f), 0)
                setOnClickListener { show(items()) }
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
            })
        }
        tab("🕘") { recents() }
        for (c in Emoji.categories) tab(c.icon) { c.items }
    }

    private fun show(items: List<String>) {
        current = items
        adapter.notifyDataSetChanged()
        grid.setSelection(0)
    }
}

/** Clipboard history shown in place of the keys. */
@SuppressLint("ViewConstructor")
class ClipboardPanel(
    context: Context,
    private val theme: KbTheme,
    private val store: ClipStore,
    private val onPaste: (String) -> Unit,
    private val onBack: () -> Unit,
) : LinearLayout(context) {

    private var items: List<ClipStore.Clip> = emptyList()
    private val list = ListView(context)
    private val empty = TextView(context)

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val clip = items[position]
            val row = LinearLayout(context)
            row.orientation = HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.background = pill(theme.key, context.dpi(14f).toFloat())
            row.setPadding(context.dpi(12f), context.dpi(8f), context.dpi(4f), context.dpi(8f))
            val tv = TextView(context).apply {
                text = clip.text.replace('\n', ' ')
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                textSize = 14.5f
                setTextColor(theme.text)
            }
            row.addView(tv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            row.addView(small(if (clip.pinned) "📌" else "pin", if (clip.pinned) theme.accent else theme.textDim) {
                store.togglePin(clip.text)
                refresh()
            })
            row.addView(small("✕", theme.textDim) {
                store.remove(clip.text)
                refresh()
            })
            row.setOnClickListener { onPaste(clip.text) }
            val wrap = LinearLayout(context)
            wrap.setPadding(0, context.dpi(3f), 0, context.dpi(3f))
            wrap.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            return wrap
        }
    }

    init {
        orientation = VERTICAL
        background = pill(theme.panel, context.dpi(22f).toFloat())
        setPadding(context.dpi(10f), context.dpi(6f), context.dpi(10f), context.dpi(6f))

        val header = LinearLayout(context)
        header.orientation = HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.addView(TextView(context).apply {
            text = "Clipboard"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(theme.text)
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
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
        addView(empty, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        list.divider = null
        list.adapter = adapter
        list.isVerticalScrollBarEnabled = false
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        refresh()
    }

    private fun small(label: String, color: Int, click: () -> Unit): TextView = TextView(context).apply {
        text = label
        textSize = 14f
        setTextColor(color)
        gravity = Gravity.CENTER
        setPadding(context.dpi(12f), context.dpi(8f), context.dpi(12f), context.dpi(8f))
        setOnClickListener { click() }
    }

    fun refresh() {
        items = store.all()
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }
}
