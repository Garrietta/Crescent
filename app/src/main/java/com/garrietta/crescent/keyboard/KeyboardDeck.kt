package com.garrietta.crescent.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Region
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.inline.InlineContentView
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
        line.onChips = { chips.visibility = if (line.chipsFit) VISIBLE else GONE }
        chips.setOnScrollChangeListener { _, _, _, _, _ -> cutLogins() }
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
            // popups may rise out of the keyboard, so nothing here is cut to its place by itself
            chips.clipBounds = Rect(0, 0, cw, dp(Space.LINE))
            cutLogins()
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
        line.chipsShown = on
        if (!on) chipRow.removeAllViews()
        requestLayout()
    }

    /** A login is drawn by another app, on top of everything of ours, and knows none of our edges: past the end of the line it would cover the microphone. */
    private fun cutLogins() {
        for (i in 0 until chipRow.childCount) {
            val v = chipRow.getChildAt(i) as? InlineContentView ?: continue
            val from = maxOf(0, chips.scrollX - v.left)
            val to = minOf(v.width, chips.scrollX + chips.width - v.left)
            v.visibility = if (to > from) VISIBLE else INVISIBLE
            if (to > from) v.clipBounds = if (from == 0 && to == v.width) null else Rect(from, 0, to, v.height)
        }
    }

    // ------------------------------------------------------------------ TalkBack

    private var under: DrawnNodes? = null
    private var underId = -1
    private var visited: View? = null

    /**
     * Exploring by touch: names whatever is under the finger, a key or a word, and presses it when
     * the finger lifts there. Sliding off the keyboard presses nothing. Chips and panels are views of
     * their own and answer for themselves.
     */
    override fun dispatchHoverEvent(e: MotionEvent): Boolean {
        if (context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true) return super.dispatchHoverEvent(e)
        val gone = e.actionMasked == MotionEvent.ACTION_HOVER_EXIT
        fun on(v: View) = v.visibility == VISIBLE && e.x >= v.left && e.x < v.right && e.y >= v.top && e.y < v.bottom
        val child = if (on(chips)) chips else if (on(panel)) panel else null
        visited?.let { if (it !== child) hover(it, e, MotionEvent.ACTION_HOVER_EXIT) }
        child?.let { hover(it, e, e.actionMasked) }
        visited = if (gone) null else child
        val v: View = if (on(line)) line else keys
        val nodes = if (child != null) null else if (v === line) line.nodes else keys.nodes
        val id = nodes?.at(e.x - v.left, e.y - v.top) ?: -1
        val edge = dp(5f)
        val lifted = gone && nodes === under && id == underId && id >= 0 && e.x > edge && e.x < width - edge && e.y > line.top + edge && e.y < height - edge
        if (gone || nodes !== under || id != underId) {
            if (underId >= 0) under?.send(underId, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
            under = if (gone) null else nodes
            underId = if (gone) -1 else id
            if (underId >= 0) under?.send(underId, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
        }
        if (lifted) nodes?.lift(id)
        return true
    }

    private fun hover(v: View, e: MotionEvent, action: Int) {
        val m = MotionEvent.obtain(e)
        m.action = action
        m.offsetLocation(-v.left.toFloat(), -v.top.toFloat())
        v.dispatchGenericMotionEvent(m)
        m.recycle()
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
