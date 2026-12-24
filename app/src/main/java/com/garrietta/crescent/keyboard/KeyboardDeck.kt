package com.garrietta.crescent.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Region
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.garrietta.crescent.design.Icons
import com.garrietta.crescent.design.Motion
import com.garrietta.crescent.design.Space
import com.garrietta.crescent.design.Theme

/**
 * The whole keyboard: keys, the word line over them, chips and panels that visit, and the overlay
 * on top. It always runs to the bottom of the screen, behind the navigation bar, and leaves that
 * bar's height free itself, so the window never changes its mind about how it is laid out.
 */
@SuppressLint("ViewConstructor")
class KeyboardDeck(context: Context, keyActions: KeyboardView.Keys, lineActions: WordLineView.Actions) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density + 0.5f).toInt()

    val icons = Icons(context)
    val keys = KeyboardView(context, keyActions, icons)
    val line = WordLineView(context, icons, lineActions)
    val overlay = OverlayView(context, keys, icons)
    val panel = FrameLayout(context).apply { visibility = GONE }
    val chipRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
    val chips = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        visibility = GONE
        addView(chipRow, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    var scene: KeyScene? = null; private set
    var navPx = -1; private set
    /** How wide the window made us and where it put us, px on screen; 0 wide until it has. Beside a navigation bar that is less than the display. */
    var placedWidth = 0; private set
    var placedX = 0; private set
    /** The navigation bar's height, or our own place, became known or changed. */
    var onGlass: () -> Unit = {}
    /** Height to take before the first scene is ready. */
    var expectedHeight = 0
    var theme: Theme? = null; private set

    init {
        clipChildren = false
        addView(keys)
        addView(panel)
        addView(line)
        addView(chips)
        addView(overlay)
        keys.onOverlay = overlay::changed
    }

    fun setTheme(t: Theme) {
        theme = t
        keys.setTheme(t)
        line.setTheme(t)
        overlay.setTheme(t)
    }

    fun show(s: KeyScene, travel: Boolean) {
        val was = scene
        scene = s
        keys.show(s, travel)
        line.setSpans(s.spans)
        if (was == null || was.height != s.height || was.width != s.width || was.lineTop != s.lineTop) requestLayout()
        invalidate()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val nav = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
        if (nav != navPx) {
            navPx = nav
            onGlass()
        }
        return super.onApplyWindowInsets(insets)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val s = scene
        val h = s?.height ?: if (expectedHeight > 0) expectedHeight else dp(300f)
        setMeasuredDimension(w, h)
        val fw = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY)
        val fh = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        keys.measure(fw, fh)
        overlay.measure(fw, fh)
        line.measure(fw, MeasureSpec.makeMeasureSpec(dp(Space.LINE), MeasureSpec.EXACTLY))
        val top = panelTop()
        panel.measure(fw, MeasureSpec.makeMeasureSpec(maxOf(0, h - top), MeasureSpec.EXACTLY))
        val area = line.chipArea()
        if (area != null) chips.measure(MeasureSpec.makeMeasureSpec(area.width().toInt(), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(dp(Space.LINE), MeasureSpec.EXACTLY))
    }

    private fun panelTop(): Int = ((scene?.lineTop ?: 0f) + dp(Space.LINE)).toInt()

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        keys.layout(0, 0, w, h)
        overlay.layout(0, 0, w, h)
        val lt = (scene?.lineTop ?: 0f).toInt()
        line.layout(0, lt, w, lt + dp(Space.LINE))
        val top = panelTop()
        panel.layout(0, top, w, h)
        line.chipArea()?.let { a ->
            val cw = chips.measuredWidth
            val x = (a.left + maxOf(0f, (a.width() - cw) / 2)).toInt()
            chips.layout(x, lt, x + cw, lt + dp(Space.LINE))
        }
        getLocationOnScreen(at)
        if (w != placedWidth || at[0] != placedX) {
            placedWidth = w
            placedX = at[0]
            if (scene?.let { it.width != w } == true || at[0] != 0) onGlass()
        }
    }

    private val at = IntArray(2)

    // ------------------------------------------------------------------ panels and chips

    val panelOpen get() = panel.visibility == VISIBLE

    fun openPanel(v: View) {
        panel.removeAllViews()
        panel.addView(v, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        panel.visibility = VISIBLE
        keys.covered = true
        if (Motion.on) {
            v.translationY = dp(24f).toFloat()
            v.animate().translationY(0f).setDuration(Motion.PANEL_MS).setInterpolator(Motion.rise).start()
        }
        requestLayout()
    }

    fun closePanel() {
        if (!panelOpen) return
        panel.removeAllViews()
        panel.visibility = GONE
        keys.covered = false
        requestLayout()
    }

    fun showChips(on: Boolean) {
        chips.visibility = if (on) VISIBLE else GONE
        line.chipsShown = on
        if (!on) chipRow.removeAllViews()
        requestLayout()
    }

    // ------------------------------------------------------------------ which touches are ours

    private val clip = Region()
    private val path = Path()
    private val rect = Rect()

    /**
     * The split keyboard's two pads and what is open between them, in this view; null when the
     * keyboard covers its whole width. Touches anywhere else go to the app behind.
     */
    fun touchRegion(): Region? {
        val s = scene ?: return null
        if (s.pads.isEmpty() || panelOpen) return null
        val out = Region()
        clip.set(0, 0, width, height)
        for (p in s.pads) {
            path.rewind()
            path.moveTo(p[0], p[1])
            for (i in 2 until p.size step 2) path.lineTo(p[i], p[i + 1])
            path.close()
            val r = Region()
            r.setPath(path, clip)
            out.op(r, Region.Op.UNION)
        }
        for (sp in s.spans) out.op(sp.left.toInt(), line.top, sp.right.toInt(), line.bottom, Region.Op.UNION)
        if (chips.visibility == VISIBLE) {
            rect.set(chips.left, chips.top, chips.right, chips.bottom)
            out.op(rect, Region.Op.UNION)
        }
        // while the arc or an accent row is open, everything under it belongs to it
        if (keys.touch.busy) out.op(0, 0, width, height, Region.Op.UNION)
        return out
    }
}
