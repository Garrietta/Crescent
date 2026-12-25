package com.garrietta.crescent.settings

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import com.garrietta.crescent.R
import com.garrietta.crescent.design.StonePainter
import com.garrietta.crescent.keyboard.OverlayView
import com.garrietta.crescent.keyboard.Tool
import com.garrietta.crescent.keyboard.TouchEngine
import kotlin.math.cos
import kotlin.math.sin

/** What holding, sliding and flicking do. */
internal fun movesPart(h: Host): List<Group> {
    val p = h.prefs
    return listOf(
        Group("The space bar",
            Item("Tools on the arc", "shortcuts menu clipboard emoji edit layout settings hold space crescent") { k -> ArcEditor(k, h) },
            Item("How long to hold", "hold time delay long press space arc") { k ->
                k.slider("How long to hold", 160, 460, 20, { p.arcHoldMs }, { String.format(java.util.Locale.US, "%.2f seconds", it / 1000f) }) { p.arcHoldMs = it }
            },
            Item("Slide on space to move the cursor", "trackpad caret cursor control") { k ->
                k.toggle("Slide on space to move the cursor", "Keep going up or down to change lines", { p.cursorSlide }) { p.cursorSlide = it }
            },
            Item("Two spaces make a full stop", "double space period dot") { k ->
                k.toggle("Two spaces make a full stop", null, { p.doubleSpacePeriod }) { p.doubleSpacePeriod = it }
            },
        ),
        Group("Delete",
            Item("Slide left on delete to pick words", "backspace swipe delete gesture") { k ->
                k.toggle("Slide left on delete to pick words", "They are marked as you go, and gone when you let go. Slide back to spare them", { p.deleteSlide }) { p.deleteSlide = it }
            },
        ),
        Group("Already on every key",
            Item("Hold a letter", "accents alternate characters long press") { k -> tip(k, "Hold a letter", "Its accents and symbols, in a row to slide along") },
            Item("Pull a letter down", "flick symbol second character") { k -> tip(k, "Pull a letter down", "Types the character in its corner") },
            Item("Slide off shift or 123", "momentary capital symbol") { k -> tip(k, "Slide off shift or 123", "Onto one key, for one capital or one symbol") },
            Item("Flick space up", "arc quick") { k -> tip(k, "Flick space up", "Opens the arc without the wait") },
        ),
    )
}

private fun tip(k: Kit, title: String, detail: String) = Kit.Line(k, title, detail)

/** The arc as it opens round the thumb. Touch a place on it, then the tool that should be there. */
@SuppressLint("ViewConstructor")
private class ArcEditor(private val k: Kit, private val h: Host) : LinearLayout(k.context) {
    private var picked = 2
    private val arc = Arc()
    private val all = Flow(k.context)
    private val say = k.note("")

    init {
        orientation = VERTICAL
        setPadding(0, k.dp(6), 0, k.dp(14))
        addView(k.text("Tools on the arc"))
        addView(say, LayoutParams(-1, -2).apply { topMargin = k.dp(2) })
        addView(arc, LayoutParams(-1, k.dp(172)).apply { topMargin = k.dp(6); bottomMargin = k.dp(10) })
        addView(all, LayoutParams(-1, -2))
        show()
    }

    private fun tools() = Tool.arc(h.prefs.arcTools)

    private fun show() {
        val t = tools()
        say.text = "Hold space and it opens round your thumb. Touch a place, then choose what goes there"
        arc.show(t)
        all.removeAllViews()
        for (x in Tool.entries) all.addView(k.chip(x.label, x.icon, x == t[picked]) { put(x) })
    }

    /** Puts [x] in the picked place; if it was on the arc already, the two trade places. */
    private fun put(x: Tool) {
        val t = tools().toMutableList()
        val at = t.indexOf(x)
        if (at >= 0) t[at] = t[picked]
        t[picked] = x
        h.prefs.arcTools = t.joinToString(",") { it.id }
        show()
        h.repaint()
    }

    private inner class Arc : ViewGroup(k.context) {
        private val path = Path()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            setWillNotDraw(false)
            for (i in 0 until 5) addView(ImageView(k.context).apply {
                scaleType = ImageView.ScaleType.CENTER
                setOnClickListener {
                    picked = i
                    show()
                }
            })
        }

        fun show(t: List<Tool>) {
            for (i in 0 until 5) (getChildAt(i) as ImageView).apply {
                val on = i == picked
                setImageDrawable(k.context.getDrawable(t[i].icon)?.mutate()?.apply { setTint(if (on) k.pal.onGo else k.pal.legend) })
                contentDescription = "Place ${i + 1} of 5: ${t[i].label}"
                isSelected = on
                background = k.pressed(if (on) k.shape(k.pal.goBottom, 28f, k.pal.goEdge, 1f) else k.shape(k.pal.stoneTop, 28f, k.pal.edge, 1f), 28f)
            }
        }

        private val cx get() = width / 2f
        private val cy get() = k.dp(OverlayView.OUT + 2f).toFloat()

        override fun onMeasure(w: Int, h: Int) {
            for (i in 0 until childCount) {
                val s = MeasureSpec.makeMeasureSpec(k.dp(52), MeasureSpec.EXACTLY)
                getChildAt(i).measure(s, s)
            }
            setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            for (i in 0 until childCount) {
                val a = Math.toRadians(((i - 2) * TouchEngine.ARC_STEP).toDouble())
                val v = getChildAt(i)
                val x = (cx + sin(a) * k.dp(TouchEngine.ARC_RADIUS)).toInt() - v.measuredWidth / 2
                val y = (cy - cos(a) * k.dp(TouchEngine.ARC_RADIUS)).toInt() - v.measuredHeight / 2
                v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
            }
        }

        override fun onDraw(c: Canvas) {
            val p = k.pal
            c.save()
            c.translate(cx, cy)
            OverlayView.band(path, k.dp(OverlayView.OUT).toFloat(), k.dp(OverlayView.SHIFT).toFloat())
            paint.style = Paint.Style.FILL
            paint.color = p.line
            c.drawPath(path, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = k.dp(1f).toFloat()
            paint.color = p.edge
            c.drawPath(path, paint)
            // the space bar it comes from
            c.translate(0f, k.dp(18f).toFloat())
            StonePainter.pebble(path, k.dp(84f).toFloat(), k.dp(21f).toFloat(), StonePainter.ROUND)
            paint.style = Paint.Style.FILL
            paint.color = p.stoneTop
            c.drawPath(path, paint)
            paint.style = Paint.Style.STROKE
            paint.color = p.sheen
            paint.strokeWidth = k.dp(1.5f).toFloat()
            c.drawPath(path, paint)
            c.restore()
        }
    }
}
