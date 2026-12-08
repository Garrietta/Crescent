package com.garrietta.crescent

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import com.garrietta.crescent.core.LetterModel
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Draws the fitted layout and turns touches into key events.
 *
 * - Keys come from the solver in display millimetres and are converted to pixels
 *   using this view's real position on screen.
 * - Each key is bent along its row's curve (an annular sector), not just rotated.
 * - The background hugs the keys; everything else is transparent and lets
 *   touches through (see [touchRegion]).
 * - Taps that land between letters are settled with a letter model of English.
 *
 * Build 15: when the IME supplies reach arcs ([setLayout]'s [reachArcs]), one
 * shared [KeyGeometry] snapshot is built per layout (item 6) and is the single
 * source for drawing the keycaps/tiles, hit-testing, label anchors, the
 * reach-shaped pads (item 2) and the curved toolbar. The key SHAPE rotates;
 * the glyph on it stays upright (item 7). Without reach arcs the view behaves
 * exactly as Build 13 (legacy pads, contour toolbar, tile hit-testing).
 */
@SuppressLint("ViewConstructor")
class KeyboardView(context: Context, private val listener: Listener) : View(context) {

    interface Listener {
        fun onKeyDown(key: RKey)
        fun onKeyCommit(key: RKey, touch: Touch)
        fun onAltCommit(key: RKey, text: String, touch: Touch)
        fun onDelete(touch: Touch?, repeat: Boolean)
        fun onCursor(steps: Int)
        fun onSpaceLongPress()
        fun onMicDown()
        fun onMicUp(heldMs: Long)
        fun onStrip(action: StripAction, index: Int)
        fun onGeometryChanged(bottomGapMm: Float, navInsetMm: Float)
        fun textBeforeCursor(): String
        /** A finger swiped across the letters: [path] in view px, [keys] letter -> key centre. */
        fun onSwipe(path: FloatArray, keys: Map<Char, FloatArray>, keyW: Float)
    }

    enum class StripAction { MODE, CLIPBOARD, MIC, SUGGESTION, SETTINGS, HIDE, DICT_CANCEL, DICT_DONE, NOTICE, CALIBRATE, SWAP_SIDE, TWO_THUMBS }
    enum class ShiftState { OFF, ON, LOCK }
    enum class MicState { IDLE, LISTENING, WORKING, DISABLED }

    class RKey(
        val slot: String,
        val cap: KeyCap,
        val cx: Float, val cy: Float,
        val w: Float, val h: Float,
        val rotDeg: Float,
        val hitCx: Float, val hitCy: Float,
        val group: Int, val row: Int, val gx: Double,
    ) {
        private val rad = Math.toRadians(rotDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val outline = Path()
        /** The key's tile (trapezoid filling the space), view px: TL, TR, BR, BL. */
        var tile: FloatArray? = null
        /** Tile shifted by the learned aim offset, for hit-testing. */
        var hitTile: FloatArray? = null
        var labelX = cx
        var labelY = cy
        /** Corners of the drawn key in view px: TL, TR, BR, BL. */
        var corners: FloatArray? = null
        /** Outline of the drawn key in view px (tile or keycap), for the toolbar and background. */
        var shape: FloatArray? = null
        /** Shared-geometry entry for this key (Build 15, item 6); null when the
         *  caller did not supply reach arcs and no KeyGeometry was built. */
        var geo: KeyGeometry.KeyEntry? = null
        /** KeyShape outline in view px, before the local-frame transform below:
         *  the upright draw path (item 7) draws the shape without rotating the
         *  canvas, so it needs the outline in view coordinates. */
        var outlineView: Path? = null

        fun inTile(x: Float, y: Float): Boolean {
            val p = hitTile ?: return false
            var inside = false
            val n = p.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val xi = p[2 * i]
                val yi = p[2 * i + 1]
                val xj = p[2 * j]
                val yj = p[2 * j + 1]
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
                j = i
            }
            return inside
        }

        /**
         * Touch point -> (along-row, across-row) coordinates relative to the hit
         * centre. (Item 8: the row-curvature term is gone — kappa was always 0,
         * computeCurvature() was never called, so this is a plain rotation into
         * the key's frame, with identical behaviour.)
         */
        fun curved(x: Float, y: Float): FloatArray {
            val dx = x - hitCx
            val dy = y - hitCy
            return floatArrayOf(dx * c + dy * s, -dx * s + dy * c)
        }

        /** Normalised squared distance (1 = on the key's edge). */
        fun norm2(x: Float, y: Float): Float {
            val p = curved(x, y)
            val nx = p[0] / (w / 2)
            val ny = p[1] / (h / 2)
            return nx * nx + ny * ny
        }

        /** Point at (along s, across v) in the key's local frame. */
        fun localPoint(s: Float, v: Float, out: FloatArray) {
            out[0] = s
            out[1] = v
        }

        /** Same point in view coordinates. */
        fun viewPoint(along: Float, across: Float, out: FloatArray) {
            localPoint(along, across, out)
            val lx = out[0]
            val ly = out[1]
            out[0] = cx + lx * c - ly * s
            out[1] = cy + lx * s + ly * c
        }
    }

    class Touch(val x: Float, val y: Float, val major: Float, val orientation: Float, val eventTime: Long)

    // ------------------------------------------------------------------ state from the IME

    private var placed: Array<Placed> = emptyArray()
    private var caps: Map<String, KeyCap> = emptyMap()
    private var hitOffsets: Map<String, DoubleArray> = emptyMap()
    private var tilesMm: com.garrietta.crescent.core.KeyCells.Result? = null
    private var display: DisplayMm? = null
    private var topEdgeMm = 40.0
    private var assumedGapMm = 0f
    var mode: Mode = Mode.FULL; private set
    var theme: KbTheme = KbTheme.from(context, Prefs(context)); private set

    var shift = ShiftState.OFF
        set(v) { field = v; invalidate() }
    var enterLabel = "↵"
        set(v) { field = v; invalidate() }
    var micState = MicState.IDLE
        set(v) { field = v; layoutStrip(); rebuildShape(); invalidate() }
    var showPopup = true
    var showHints = true
    var shaped = true
        set(v) { field = v; rebuildShape(); invalidate() }
    /** Keys as tiles that fill the space (true) or as separate keycaps fanned around the thumb (false). */
    var tileKeys = true
        set(v) { if (field != v) { field = v; rebuild(); invalidate() } }
    /** "pads": a rounded pad per half like a split desk keyboard; "flow": runs down to the navigation bar. */
    var backdrop = "pads"
        set(v) { if (field != v) { field = v; shapeSig = 0; rebuildShape(); invalidate() } }
    /** When a panel (emoji, clipboard) covers the keys. */
    var keysHidden = false
        set(v) { field = v; cancelAllPointers(); layoutSideButtons(); layoutStrip(); rebuildShape(); invalidate() }
    var letterModel: LetterModel? = null
    /** Swipe across the letters to type a word. */
    var swipeTyping = true
    var smartTouch = true
    var lettersPage = true
    /** Baseplate toggle (Prefs.baseplate, Build 15): when on, one solid plate
     *  flush to every edge; when off, the app shows between the pads. */
    var baseplate = Prefs(context).baseplate
        set(v) { if (field != v) { field = v; rebuildShape(); invalidate() } }
    /** Trapezoid-shape toggle (Prefs.trapezoidShape, Build 15): tile polygons
     *  when on, separate rounded keycaps when off. */
    var trapezoidShape = Prefs(context).trapezoidShape
        set(v) { if (field != v) { field = v; rebuild(); invalidate() } }
    /** Tile polygons or separate keycaps. The legacy tileKeys setting and the
     *  Build 15 trapezoid toggle mean the same thing; either one selects tiles.
     *  (Prefs.convergingRows and Prefs.verticalCenterSpace are solver/template
     *  concerns and have no view behaviour, so the view does not read them.) */
    private val useTiles get() = tileKeys || trapezoidShape

    // strip content
    private var suggestions: List<String> = emptyList()
    private var suggestionBold = -1
    private var notice: String? = null
    private var dictText: String? = null
    private var level = 0f
    private val levels = FloatArray(16)
    private var levelHead = 0
    private var calibrated = true

    // ------------------------------------------------------------------ geometry

    val keys = ArrayList<RKey>()
    val stripH = dp(46f)
    private val padTop = dp(14f)
    private val loc = IntArray(2)
    private var navInsetPx = 0
    /**
     * Split edge-to-edge (Dec 8): unfolded only, the IME window draws
     * behind the nav bar and this view runs to the screen bottom, so the
     * pads extend into the bottom corners under the nav bar. The valley
     * between the pads stays transparent — no full-width fill in the nav
     * strip (see rebuildPads / the outline path below).
     */
    private val edgeToEdgeNav get() = mode == Mode.SPLIT && navInsetPx > 0
    private val stripRects = HashMap<StripAction, RectF>()
    private val leftPill = RectF()
    private val rightPill = RectF()
    /** Top edge of the keys at each x (every [contourStep] px); Float.NaN where there are no keys. */
    private var contour = FloatArray(0)
    private val contourStep get() = dp(4f)
    private var leftBandPoly = FloatArray(0)
    private var rightBandPoly = FloatArray(0)
    private var shapeSig = 0
    /** How far background shapes run past the screen edges before the outline is smoothed. */
    private val outlinePad get() = dp(11f) * 3 + dp(6f)
    /**
     * A plain keyboard: flat top edge across the screen and the toolbar as one straight row.
     * Only the unfolded split keyboard gets a shaped background and a toolbar riding on the keys.
     */
    private val flat: Boolean get() = !shaped || keysHidden || mode != Mode.SPLIT
    /** Bottom of the toolbar row on a flat keyboard: icons centred in the space above the keys. */
    private val flatStripBottom: Float get() = (stripH + padTop - dp(4f) + (stripH - dp(6f))) / 2
    private val outlineParams by lazy {
        Outline.Params(cell = dp(2f), sigma = dp(11f), level = dp(6.5f), minGap = dp(4f), blend = dp(3f))
    }
    private var leftGroupRight = 0f
    private var rightGroupLeft = 0f
    private val centerPill = RectF()
    /** C1 dictation bar: the pill across the canopy (mic + waveform +
     *  live transcript, or "Tap to dictate" when idle). Empty when
     *  dictation is unavailable (password fields). */
    private val dictBarRect = RectF()
    private val suggestionRects = ArrayList<RectF>()
    private val sideButtons = HashMap<StripAction, RectF>()
    private val shapePath = Path()
    private val pt = FloatArray(2)

    /** Reach arcs for this layout, supplied by the IME (ErgoEngine.reachArcs);
     *  null when the caller did not pass them — the view then behaves exactly
     *  as Build 13 (legacy pads, contour toolbar, tile hit-testing). */
    private var reachArcs: ReachArcs? = null
    /** Shared geometry snapshot (Build 15, item 6), built once per layout. */
    private var geometry: KeyGeometry? = null
    private var geometryPlaced: Array<Placed>? = null
    private var geometryTiles: com.garrietta.crescent.core.KeyCells.Result? = null
    private var geometryArcs: ReachArcs? = null
    private var geometryW = 0
    private var geometryH = 0
    private var geometryGap = Float.NaN
    private val keysBySlot = HashMap<String, RKey>()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    /** Single uniform key outline (Build 15 outline fix): one 1.6px ROUND-join
     *  stroke on every drawn key, in the theme's hairline colour. */
    private val keyStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val rect = RectF()

    private val mainHandler = Handler(Looper.getMainLooper())

    init {
        isHapticFeedbackEnabled = true
        shapePaint.style = Paint.Style.FILL
        shapePaint.pathEffect = null
        keyPaint.style = Paint.Style.FILL
    }

    fun dp(v: Float): Float = v * resources.displayMetrics.density

    fun setLayout(placed: Array<Placed>, caps: Map<String, KeyCap>, hitOffsets: Map<String, DoubleArray>,
                  display: DisplayMm, topEdgeMm: Double, gapMm: Float, mode: Mode, theme: KbTheme, calibrated: Boolean,
                  tiles: com.garrietta.crescent.core.KeyCells.Result? = null,
                  reachArcs: ReachArcs? = null) {
        this.placed = placed
        this.tilesMm = tiles
        this.caps = caps
        this.hitOffsets = hitOffsets
        this.display = display
        this.topEdgeMm = topEdgeMm
        this.assumedGapMm = gapMm
        this.mode = mode
        this.theme = theme
        this.calibrated = calibrated
        this.reachArcs = reachArcs
        cancelAllPointers()
        requestLayout()
        rebuild()
        invalidate()
    }

    fun setCaps(caps: Map<String, KeyCap>) {
        this.caps = caps
        rebuild()
        invalidate()
    }

    fun setSuggestions(list: List<String>, bold: Int) {
        suggestions = list
        suggestionBold = bold
        layoutCenterPill()
        invalidate()
    }

    fun setNotice(text: String?) {
        notice = text
        layoutCenterPill()
        invalidate()
    }

    fun setDictation(textLine: String?, lvl: Float) {
        dictText = textLine
        level = lvl
        levels[levelHead] = lvl
        levelHead = (levelHead + 1) % levels.size
        layoutCenterPill()
        invalidate()
    }

    // ------------------------------------------------------------------ measure / layout

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val nav = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
        if (nav != navInsetPx) {
            navInsetPx = nav
            // Split edge-to-edge: the view height includes the nav inset,
            // so a changed inset re-measures (keys stay put — the height
            // grows by the inset while the bottom gap shrinks by the same).
            if (mode == Mode.SPLIT) requestLayout()
            post { reportGeometry() }
        }
        return super.onApplyWindowInsets(insets)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val d = display
        val keysH = if (d != null) ((topEdgeMm - assumedGapMm) * d.pxPerMmY).toFloat() else dp(220f)
        // C1 wave canopy: the view grows at the top so the wave crest
        // (CANOPY_PEAK_MM above the top keys) fits. The keys do not move
        // on screen — the view grows upward from its bottom-anchored
        // position. Only when reach arcs are supplied (the canopy geometry
        // exists); the legacy fallback keeps the old height.
        val canopyExtraPx = if (d != null && reachArcs != null)
            max(0f, (CANOPY_PEAK_MM * d.pxPerMmY).toFloat() - (stripH + padTop)) else 0f
        // Split edge-to-edge: run to the screen bottom so the pads draw
        // under the nav bar. Keys do not move: the measured height grows by
        // the inset while the bottom gap (assumedGapMm) shrinks by the same.
        val h = (stripH + padTop + max(dp(120f), keysH) + canopyExtraPx +
            if (edgeToEdgeNav) navInsetPx.toFloat() else 0f).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        rebuild()
        post { reportGeometry() }
    }

    private fun reportGeometry() {
        val d = display ?: return
        if (!isAttachedToWindow || height == 0) return
        getLocationOnScreen(loc)
        val gapPx = d.heightPx - (loc[1] + height)
        val gapMm = max(0f, gapPx / d.pxPerMmY)
        listener.onGeometryChanged(gapMm, navInsetPx / d.pxPerMmY)
        rebuild()
        invalidate()
    }

    /** Touch point in display millimetres (x, y-up). */
    fun toMm(x: Float, y: Float): DoubleArray {
        val d = display ?: return doubleArrayOf(0.0, 0.0)
        return doubleArrayOf((x + loc[0]) / d.pxPerMmX.toDouble(), assumedGapMm + (height - y) / d.pxPerMmY.toDouble())
    }

    private fun rebuild() {
        keys.clear()
        val d = display ?: return
        if (height == 0) return
        getLocationOnScreen(loc)
        for (q in placed) {
            val cap = caps[q.slot] ?: continue
            val cx = (q.x * d.pxPerMmX - loc[0]).toFloat()
            val cy = (height - (q.y - assumedGapMm) * d.pxPerMmY).toFloat()
            val off = hitOffsets[q.slot]
            val hx = if (off != null) cx + (off[0] * d.pxPerMmX).toFloat() else cx
            val hy = if (off != null) cy - (off[1] * d.pxPerMmY).toFloat() else cy
            val group = if (mode == Mode.SPLIT) q.cluster else 0
            keys.add(RKey(q.slot, cap, cx, cy, (q.w * d.pxPerMmX).toFloat(), (q.h * d.pxPerMmY).toFloat(),
                (-Math.toDegrees(q.rot)).toFloat(), hx, hy, group, q.row, q.gx))
        }
        keysBySlot.clear()
        for (k in keys) keysBySlot[k.slot] = k
        refreshGeometry()
        buildTiles(d)
        layoutStrip()
        layoutSideButtons()
        rebuildShape()
    }

    /**
     * Builds (or reuses) the shared [KeyGeometry] snapshot for the current layout
     * (Build 15, item 6). The toolbar height is the measured strip height in mm;
     * [assumedGapMm] is the y-offset, matching the view's own px conversion.
     * Rebuilt only when an input actually changed; without reach arcs there is
     * no geometry and every legacy path below is used instead.
     */
    private fun refreshGeometry() {
        val arcs = reachArcs
        if (arcs == null || placed.isEmpty() || width == 0 || height == 0) {
            geometry = null
            geometryPlaced = null
            geometryTiles = null
            geometryArcs = null
            return
        }
        if (geometry != null && placed === geometryPlaced && tilesMm === geometryTiles && arcs === geometryArcs &&
            width == geometryW && height == geometryH && assumedGapMm == geometryGap) return
        val d = display ?: return
        geometry = KeyGeometry.build(
            placed, tilesMm, arcs, d.pxPerMmX, d.pxPerMmY,
            width.toFloat(), height.toFloat(),
            (stripH / d.pxPerMmY).toDouble(), assumedGapMm.toDouble(),
        )
        geometryPlaced = placed
        geometryTiles = tilesMm
        geometryArcs = arcs
        geometryW = width
        geometryH = height
        geometryGap = assumedGapMm
    }

    /**
     * KeyGeometry paths are in display px (x = mm * pxPerMmX); the view draws
     * in view px, offset by its on-screen x. The y mapping already matches
     * (view height minus (mm - gap) * pxPerMmY), so only x needs shifting.
     */
    private fun geoMatrix(): Matrix {
        val m = Matrix()
        m.setTranslate(-loc[0].toFloat(), 0f)
        return m
    }

    private fun buildTiles(d: DisplayMm) {
        val res = tilesMm
        fun px(x: Double) = (x * d.pxPerMmX - loc[0]).toFloat()
        fun py(y: Double) = (height - (y - assumedGapMm) * d.pxPerMmY).toFloat()
        for (k in keys) {
            k.geo = geometry?.entryForSlot(k.slot)
            val cell = res?.tiles?.get(k.slot)
            var t: FloatArray? = null
            if (cell != null) {
                // the tile always decides what a touch hits, so there are no dead gaps between keys
                t = FloatArray(cell.size) { if (it % 2 == 0) px(cell[it]) else py(cell[it]) }
                k.tile = t
                val off = hitOffsets[k.slot]
                val dx = if (off != null) (off[0] * d.pxPerMmX).toFloat() else 0f
                val dy = if (off != null) -(off[1] * d.pxPerMmY).toFloat() else 0f
                k.hitTile = FloatArray(t.size) { if (it % 2 == 0) t[it] + dx else t[it] + dy }
            }
            if (!useTiles || t == null) {
                buildCap(k)
                continue
            }
            res?.corners?.get(k.slot)?.let { c -> k.corners = FloatArray(8) { if (it % 2 == 0) px(c[it]) else py(c[it]) } }
            val geoEntry = k.geo
            if (geoEntry != null) {
                // the label anchor from the shared geometry (same KeyCells anchor,
                // converted through KeyGeometry's display-px mapping)
                k.labelX = geoEntry.labelPx.x - loc[0]
                k.labelY = geoEntry.labelPx.y
            } else {
                res?.anchors?.get(k.slot)?.let { a ->
                    k.labelX = px(a[0])
                    k.labelY = py(a[1])
                }
            }
            k.shape = t
            val p = k.outline
            p.reset()
            val corners = k.corners
            if (corners != null && KeyShape.build(t, corners, dp(1.5f), min(dp(7f), k.h * 0.18f), p)) {
                // View-coords copy: the upright draw path (item 7) draws the shape
                // without rotating the canvas, so it needs the outline before the
                // local-frame transform below.
                k.outlineView = Path(p)
                // into the key's own frame (drawKey translates to the label and rotates)
                val m = Matrix()
                m.setRotate(-k.rotDeg)
                m.preTranslate(-k.labelX, -k.labelY)
                p.transform(m)
            } else {
                // KeyShape could not shape this tile. Statically unreachable with
                // the current KeyCells (put() always stores corners, and build()
                // keeps >= 4 points so it always returns true) — but a degenerate
                // tile must never render as a sharp raw polygon, so fall back to
                // a uniformly rounded quad from the tile corners instead.
                val fallback = fallbackTilePath(t, corners, min(dp(7f), k.h * 0.18f))
                k.outlineView = Path(fallback)
                p.set(fallback)
                val m = Matrix()
                m.setRotate(-k.rotDeg)
                m.preTranslate(-k.labelX, -k.labelY)
                p.transform(m)
            }
        }
        buildContour()
    }

    /** A separate keycap: a rounded rectangle at the key's own angle, a small gap all round. */
    private fun buildCap(k: RKey) {
        val g = min(dp(3f), k.h * 0.06f)
        val hw = max(1f, k.w / 2 - g)
        val hh = max(1f, k.h / 2 - g)
        val r = min(dp(8f), min(hw, hh) * 0.36f)
        val geoEntry = k.geo
        if (geoEntry != null) {
            k.labelX = geoEntry.labelPx.x - loc[0]
            k.labelY = geoEntry.labelPx.y
        } else {
            k.labelX = k.cx
            k.labelY = k.cy
        }
        k.outline.reset()
        k.outline.addRoundRect(RectF(-hw, -hh, hw, hh), r, r, Path.Direction.CW)
        val c = FloatArray(8)
        val signs = floatArrayOf(-1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f)
        for (i in 0 until 4) {
            val lx = signs[2 * i] * hw
            val ly = signs[2 * i + 1] * hh
            c[2 * i] = k.cx + lx * k.c - ly * k.s
            c[2 * i + 1] = k.cy + lx * k.s + ly * k.c
        }
        k.corners = c
        k.shape = c
    }

    /**
     * Uniform rounded polygon through [pts] (x0, y0, ... in view px). Corner
     * radius is clamped per corner to 0.32x the shorter adjacent edge, like
     * KeyGeometry's cap rounding, so no corner ever comes out square.
     */
    private fun roundedPolyPath(pts: FloatArray, radiusPx: Float): Path {
        val p = Path()
        val n = pts.size / 2
        if (n < 3) return p
        for (i in 0 until n) {
            val prevX = pts[2 * ((i - 1 + n) % n)]
            val prevY = pts[2 * ((i - 1 + n) % n) + 1]
            val curX = pts[2 * i]
            val curY = pts[2 * i + 1]
            val nextX = pts[2 * ((i + 1) % n)]
            val nextY = pts[2 * ((i + 1) % n) + 1]
            val l1 = hypot(prevX - curX, prevY - curY).coerceAtLeast(1e-3f)
            val l2 = hypot(nextX - curX, nextY - curY).coerceAtLeast(1e-3f)
            val r = radiusPx.coerceAtMost(minOf(l1, l2) * 0.32f)
            val p1x = curX + (prevX - curX) / l1 * r
            val p1y = curY + (prevY - curY) / l1 * r
            val p2x = curX + (nextX - curX) / l2 * r
            val p2y = curY + (nextY - curY) / l2 * r
            if (i == 0) p.moveTo(p1x, p1y) else p.lineTo(p1x, p1y)
            p.quadTo(curX, curY, p2x, p2y)
        }
        p.close()
        return p
    }

    /** Degenerate-tile fallback: a uniformly rounded quad from the tile corners
     *  (or the tile's bounding box when no corners were stored). */
    private fun fallbackTilePath(t: FloatArray, corners: FloatArray?, radiusPx: Float): Path {
        val quad = corners ?: run {
            var minX = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            var i = 0
            while (i + 1 < t.size) {
                minX = min(minX, t[i])
                maxX = max(maxX, t[i])
                minY = min(minY, t[i + 1])
                maxY = max(maxY, t[i + 1])
                i += 2
            }
            floatArrayOf(minX, minY, maxX, minY, maxX, maxY, minX, maxY)
        }
        return roundedPolyPath(quad, radiusPx)
    }

    /** Highest key edge at every x across the view: the line the toolbar rides on. */
    private fun buildContour() {
        val step = contourStep
        val n = (width / step).toInt() + 2
        val c = FloatArray(n) { Float.NaN }
        for (k in keys) {
            val t = k.shape ?: continue
            val m = t.size / 2
            for (i in 0 until m) {
                val x0 = t[2 * i]
                val y0 = t[2 * i + 1]
                val x1 = t[2 * ((i + 1) % m)]
                val y1 = t[2 * ((i + 1) % m) + 1]
                val lo = min(x0, x1)
                val hi = max(x0, x1)
                // the ends themselves, then every sample that lies on the edge (never past its ends)
                for ((ex, ey) in arrayOf(Pair(x0, y0), Pair(x1, y1))) {
                    val j = (ex / step).roundToInt()
                    if (j in 0 until n && (c[j].isNaN() || ey < c[j])) c[j] = ey
                }
                var j = max(0, ceil(lo / step).toInt())
                while (j < n && j * step <= hi) {
                    val x = j * step
                    val y = if (hi - lo < 0.5f) min(y0, y1) else y0 + (y1 - y0) * ((x - x0) / (x1 - x0)).coerceIn(0f, 1f)
                    if (c[j].isNaN() || y < c[j]) c[j] = y
                    j++
                }
            }
        }
        contour = c
    }

    /** Highest key edge between x0 and x1, or NaN if there are no keys there. */
    private fun topBetween(x0: Float, x1: Float): Float {
        if (contour.isEmpty()) return Float.NaN
        val step = contourStep
        var best = Float.NaN
        var j = max(0, (x0 / step).toInt())
        val end = min(contour.size - 1, (x1 / step).toInt() + 1)
        while (j <= end) {
            val v = contour[j]
            if (!v.isNaN() && (best.isNaN() || v < best)) best = v
            j++
        }
        return best
    }

    private fun rowsOf(): Map<Pair<Int, Int>, List<RKey>> =
        keys.groupBy { Pair(it.group, it.row) }.mapValues { e -> e.value.sortedBy { it.gx } }

    private fun layoutStrip() {
        stripRects.clear()
        val w = width.toFloat()
        if (w <= 0f) return
        val bandH = stripH - dp(6f)
        val bw = bandH * 1.05f
        val isFlat = flat
        fun place(action: StripAction, x0: Float) {
            // C1 split: the top space grew for the wave canopy, and the
            // corner buttons stay at the top of it (clear of the canopy),
            // as in the C1 mockups — same corners, same x; only their y
            // follows the view top instead of riding the key contour.
            // They do not move to a new home. Flat keeps its own anchor.
            val bottom = if (isFlat) flatStripBottom else bandH + dp(3f)
            stripRects[action] = RectF(x0, bottom - bandH, x0 + bw, bottom)
        }
        val left = dp(2f)
        place(StripAction.MODE, left)
        place(StripAction.CLIPBOARD, left + bw)
        leftGroupRight = left + 2 * bw
        val right = w - dp(2f)
        if (micState == MicState.LISTENING || micState == MicState.WORKING) {
            place(StripAction.DICT_DONE, right - bw)
            place(StripAction.DICT_CANCEL, right - 2 * bw)
            rightGroupLeft = right - 2 * bw
        } else {
            place(StripAction.HIDE, right - bw)
            place(StripAction.SETTINGS, right - 2 * bw)
            place(StripAction.MIC, right - 3 * bw)
            rightGroupLeft = right - 3 * bw
        }
        if (isFlat) {
            leftBandPoly = FloatArray(0)
            rightBandPoly = FloatArray(0)
        } else {
            val ramp = max(1f, min(bw * 1.6f, max(0f, rightGroupLeft - leftGroupRight) * 0.3f))
            leftBandPoly = bandPoly(left, leftGroupRight + dp(4f), true, ramp)
            rightBandPoly = bandPoly(rightGroupLeft - dp(4f), right, false, ramp)
        }
        leftPill.set(0f, 0f, leftGroupRight, stripH)
        rightPill.set(rightGroupLeft, 0f, w, stripH)
        // The dictation bar lays out before the centre pill: the pill's
        // content skips dictation while the bar shows it.
        layoutDictBar()
        layoutCenterPill()
    }

    /**
     * C1 dictation bar: a pill across the canopy, centred, its top 8mm
     * below the view top (inside the wave where the canopy is tall, as in
     * the C1 mockups). Up to 76mm wide, never more than 85% of the view.
     * Taller while dictating (room for the waveform + two transcript
     * lines) than idle ("Tap to dictate"). Empty when dictation is
     * unavailable (password fields) — the canopy stays, the bar hides.
     */
    private fun layoutDictBar() {
        dictBarRect.setEmpty()
        val d = display ?: return
        if (width <= 0 || micState == MicState.DISABLED) return
        val dictating = micState == MicState.LISTENING || micState == MicState.WORKING
        val barH = (if (dictating) 9.2f else 6.8f) * d.pxPerMmY
        val barW = min(76f * d.pxPerMmX, width * 0.85f)
        val top = 8f * d.pxPerMmY
        dictBarRect.set((width - barW) / 2, top, (width + barW) / 2, top + barH)
    }

    /** True when the dictation bar is showing the live transcript, so the
     *  centre pill must not duplicate it. */
    private val dictBarVisible get() = micState != MicState.DISABLED && !dictBarRect.isEmpty

    /**
     * Background strip under a group of toolbar buttons spanning [b0, b1]. It follows the top
     * of the keys, runs off the screen on the outer side, and eases down onto the keys over
     * [ramp] on the inner side so the toolbar flows into the keyboard instead of stepping.
     */
    private fun bandPoly(b0: Float, b1: Float, rampRight: Boolean, ramp: Float): FloatArray {
        val w = width.toFloat()
        val pad = outlinePad
        val step = contourStep / 2
        val bandH = stripH - dp(6f)
        val bw = bandH * 1.05f
        val lift = dp(4f)
        val fallbackTop = stripH + padTop
        val a = if (rampRight) -pad else b0 - ramp
        val e = if (rampRight) b1 + ramp else w + pad
        val xs = ArrayList<Float>()
        var x = a
        while (x < e) { xs.add(x); x += step }
        xs.add(e)
        val m = xs.size
        val out = FloatArray(m * 4)
        val lo0 = max(b0, 0f)
        val hi0 = max(lo0, min(b1, w))
        for ((i, xi) in xs.withIndex()) {
            val xq = xi.coerceIn(0f, w)
            val cx = xi.coerceIn(lo0, hi0)
            val near = topBetween(cx - bw * 1.3f, cx + bw * 1.3f).let { if (it.isNaN()) fallbackTop else it }
            val here = topBetween(xq - contourStep, xq + contourStep).let { if (it.isNaN()) near else it }
            val top = max(near - lift - bandH - dp(3f), dp(8f))
            var t = when {
                rampRight && xi > b1 -> (xi - b1) / ramp
                !rampRight && xi < b0 -> (b0 - xi) / ramp
                else -> 0f
            }.coerceIn(0f, 1f)
            t = t * t * (3 - 2 * t)
            out[2 * i] = xi
            out[2 * i + 1] = min(top + (here - top) * t, here)
            val lo = 2 * (2 * m - 1 - i)
            out[lo] = xi
            out[lo + 1] = here + dp(10f)
        }
        return out
    }

    /**
     * What the centre pill shows. When the C1 dictation bar is visible it
     * carries the live transcript, so the pill falls through to notice /
     * suggestions instead of duplicating it.
     */
    private fun centerContent(): Int = when {
        dictBarVisible -> when {
            notice != null -> 2
            suggestions.isNotEmpty() -> 3
            !calibrated -> 4
            else -> 0
        }
        micState == MicState.LISTENING || micState == MicState.WORKING || dictText != null -> 1
        notice != null -> 2
        suggestions.isNotEmpty() -> 3
        !calibrated -> 4
        else -> 0
    }

    private fun layoutCenterPill() {
        suggestionRects.clear()
        val l = leftGroupRight + dp(8f)
        val r = rightGroupLeft - dp(8f)
        if (r <= l) {
            centerPill.setEmpty()
            return
        }
        val bandH = stripH - dp(6f)
        val bottom = if (flat) flatStripBottom else {
            val top = topBetween(l, r).let { if (it.isNaN()) stripH + padTop else it }
            max(top - dp(4f), bandH + dp(3f))
        }
        when (centerContent()) {
            0 -> centerPill.setEmpty()
            3 -> {
                text.textSize = dp(16f)
                val padX = dp(18f)
                val widths = suggestions.map { min(text.measureText(it) + 2 * padX, (r - l) / 3f) }
                val total = widths.sum()
                var x = max(l, (l + r) / 2 - min(total, r - l) / 2)
                centerPill.set(x, bottom - bandH, min(r, x + total), bottom)
                for (wd in widths) {
                    suggestionRects.add(RectF(x, bottom - bandH, x + wd, bottom))
                    x += wd
                }
            }
            else -> centerPill.set(l, bottom - bandH, r, bottom)
        }
    }

    private fun layoutSideButtons() {
        sideButtons.clear()
        if (keys.isEmpty() || (mode != Mode.ONE_LEFT && mode != Mode.ONE_RIGHT) || keysHidden) return
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        for (k in keys) {
            minX = min(minX, k.cx - k.w / 2)
            maxX = max(maxX, k.cx + k.w / 2)
        }
        val free = if (mode == Mode.ONE_RIGHT) minX else width - maxX
        val size = dp(52f)
        if (free < size + dp(16f)) return
        val cx = if (mode == Mode.ONE_RIGHT) free / 2 else maxX + free / 2
        val mid = stripH + padTop + (height - stripH - padTop) / 2f
        sideButtons[StripAction.SWAP_SIDE] = RectF(cx - size / 2, mid - size - dp(8f), cx + size / 2, mid - dp(8f))
        sideButtons[StripAction.TWO_THUMBS] = RectF(cx - size / 2, mid + dp(8f), cx + size / 2, mid + size + dp(8f))
    }

    /**
     * Background: one solid shape per thumb cluster. Its top follows the top row,
     * its inner side follows the innermost keys, and it runs down to the bottom
     * (the navigation bar) and out to the screen edge on the outer side. The
     * toolbar pills join it. Everything else stays transparent.
     */
    private fun rebuildShape() {
        if (width == 0 || height == 0) {
            shapePath.reset()
            return
        }
        if (flat || keys.isEmpty()) {
            shapePath.reset()
            shapeSig = 0
            val geo = geometry
            if (geo != null && !keysHidden && !baseplate) {
                // Folded C1: wave canopy over the body. The canopy's lower
                // edge is the toolbar curve; the body runs from the curve to
                // the bottom. Above the wave stays transparent, and the
                // folded wave keeps its asymmetry. The baseplate toggle and
                // hidden keys keep the old full round rect.
                val m = geoMatrix()
                val acc = Path()
                val cp = Path(geo.canopyPathPx)
                cp.transform(m)
                acc.op(cp, Path.Op.UNION)
                val curve = geo.toolbarCurvePx()
                if (curve.isNotEmpty()) {
                    val body = Path()
                    body.moveTo(curve.first().x, curve.first().y)
                    for (pt in curve) body.lineTo(pt.x, pt.y)
                    body.lineTo(curve.last().x, height.toFloat() + dp(12f))
                    body.lineTo(curve.first().x, height.toFloat() + dp(12f))
                    body.close()
                    body.transform(m)
                    acc.op(body, Path.Op.UNION)
                }
                shapePath.set(acc)
                return
            }
            val r = dp(12f)
            shapePath.addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat() + r), r, r, Path.Direction.CW)
            return
        }
        val geo = geometry
        if (geo != null && baseplate) {
            // Baseplate ON: one solid plate, flush to every edge — nothing
            // bleeds through between the pads.
            shapePath.reset()
            val p = Path(geo.baseplatePathPx)
            p.transform(geoMatrix())
            shapePath.set(p)
            shapeSig = 0
            return
        }
        if (geo != null && backdrop == "pads") {
            // Reach-shaped pads (item 2) + wave canopy (C1) over the top,
            // all from the shared geometry. The canopy's lower edge is the
            // toolbar curve, extended below it so it overlaps the pads and
            // no slit of app shows at the junction (the old bridge rects
            // are gone — the overlap does their job without filling the
            // dips above the wave). Above the wave stays transparent.
            // The strip buttons sit inside the canopy area, above the
            // toolbar curve, so they need no separate background.
            val m = geoMatrix()
            val acc = Path()
            val lp = Path(geo.leftPadPathPx)
            lp.transform(m)
            val rp = Path(geo.rightPadPathPx)
            rp.transform(m)
            val cp = Path(geo.canopyPathPx)
            cp.transform(m)
            acc.op(lp, Path.Op.UNION)
            acc.op(rp, Path.Op.UNION)
            acc.op(cp, Path.Op.UNION)
            shapeSig = 0
            shapePath.set(acc)
            return
        }
        if (backdrop == "pads") {
            rebuildPads()
            return
        }
        val h = height.toFloat()
        val w = width.toFloat()
        val pad = outlinePad
        val far = h + pad
        val polys = ArrayList<FloatArray>()
        val corners = HashMap<RKey, FloatArray>()
        for (k in keys) {
            val c = k.corners ?: FloatArray(8).also { q ->
                k.viewPoint(-k.w / 2, -k.h / 2, pt); q[0] = pt[0]; q[1] = pt[1]
                k.viewPoint(k.w / 2, -k.h / 2, pt); q[2] = pt[0]; q[3] = pt[1]
                k.viewPoint(k.w / 2, k.h / 2, pt); q[4] = pt[0]; q[5] = pt[1]
                k.viewPoint(-k.w / 2, k.h / 2, pt); q[6] = pt[0]; q[7] = pt[1]
            }
            corners[k] = c
            polys.add(k.shape ?: c)
            polys.add(floatArrayOf(c[6], c[7], c[4], c[5], c[4], far, c[6], far)) // down to the navigation bar
        }
        val rows = rowsOf()
        // out to the screen edge on the outer side of each row
        for ((key, row) in rows) {
            val toLeft = mode == Mode.FULL || mode == Mode.ONE_LEFT || (mode == Mode.SPLIT && key.first == 0)
            val toRight = mode == Mode.FULL || mode == Mode.ONE_RIGHT || (mode == Mode.SPLIT && key.first == 1)
            if (toLeft) corners[row.first()]?.let { c ->
                polys.add(floatArrayOf(-pad, c[1], c[0], c[1], c[6], c[7], c[6], far, -pad, far))
            }
            if (toRight) corners[row.last()]?.let { c ->
                polys.add(floatArrayOf(c[2], c[3], w + pad, c[3], w + pad, far, c[4], far, c[4], c[5]))
            }
        }
        // inner side: fill the notches between rows so it reads as one flowing edge
        val groups = rows.keys.map { it.first }.distinct()
        fun innerRight(g: Int): Boolean? = when (mode) {
            Mode.SPLIT -> g == 0
            Mode.ONE_LEFT -> true
            Mode.ONE_RIGHT -> false
            else -> null
        }
        for (g in groups) {
            val right = innerRight(g) ?: continue
            var prev: FloatArray? = null
            for (key in rows.keys.filter { it.first == g }.sortedBy { it.second }) {
                val row = rows[key] ?: continue
                val c = corners[if (right) row.last() else row.first()] ?: continue
                val edge = if (right) floatArrayOf(c[2], c[3], c[4], c[5]) else floatArrayOf(c[0], c[1], c[6], c[7])
                prev?.let { pe -> polys.add(hull(floatArrayOf(pe[0], pe[1], pe[2], pe[3], edge[0], edge[1], edge[2], edge[3]))) }
                prev = edge
            }
        }
        // the navigation bar, and a flared root where each cluster's inner side meets it
        run {
            // when the system draws the bar itself (in the keyboard colour) the join is the view's bottom edge
            val yn = if (navInsetPx > 0) h - navInsetPx - dp(2f) else h
            // Split edge-to-edge (Dec 8): no full-width strip — the row
            // shapes already run to the bottom edge, and the strip would
            // fill the valley between the pads.
            if (!edgeToEdgeNav) polys.add(floatArrayOf(-pad, yn, w + pad, yn, w + pad, far, -pad, far))
            for (g in groups) {
                val right = innerRight(g) ?: continue
                val mine = keys.filter { it.group == g }.mapNotNull { corners[it] }
                val others = keys.filter { it.group != g }.mapNotNull { corners[it] }
                if (mine.isEmpty()) continue
                val xi = if (right) mine.maxOf { it[4] } else mine.minOf { it[6] }
                val free = when {
                    others.isEmpty() -> if (right) w - xi else xi
                    right -> others.minOf { it[6] } - xi
                    else -> xi - others.maxOf { it[4] }
                }
                val share = if (mode == Mode.SPLIT) 0.36f else 0.3f
                val rx = min(dp(95f), free * share)
                val topY = mine.minOf { min(it[1], it[3]) }
                val ry = min(rx * 1.15f, (yn - topY) * 0.7f)
                if (rx < dp(6f) || ry < dp(6f)) continue
                val sgn = if (right) 1f else -1f
                val steps = 24
                val f = FloatArray((steps + 1) * 2 + 6)
                f[0] = xi; f[1] = yn - ry
                for (i in 0..steps) {
                    val a = (Math.PI / 2 * i / steps)
                    f[2 + 2 * i] = xi + sgn * rx - sgn * rx * cos(a).toFloat()
                    f[3 + 2 * i] = yn - ry + ry * sin(a).toFloat()
                }
                val o = 2 + 2 * (steps + 1)
                f[o] = xi + sgn * rx; f[o + 1] = yn + dp(2f)
                f[o + 2] = xi; f[o + 3] = yn + dp(2f)
                polys.add(f)
            }
        }
        // the toolbar bands, riding on the keys and running off the screen edges
        if (leftBandPoly.size >= 6) polys.add(leftBandPoly)
        if (rightBandPoly.size >= 6) polys.add(rightBandPoly)

        var sig = 17 * 31 + width
        sig = sig * 31 + height
        for (poly in polys) for (v in poly) sig = sig * 31 + (v * 2).toInt()
        for ((_, r) in sideButtons) {
            sig = sig * 31 + r.left.toInt()
            sig = sig * 31 + r.top.toInt()
        }
        if (sig == shapeSig && !shapePath.isEmpty) return
        shapeSig = sig
        val buttons = sideButtons.values.toList()
        val outline = Outline.build(width, height, pad, outlineParams) { c, paint ->
            val q = Path()
            for (poly in polys) {
                q.rewind()
                q.moveTo(poly[0], poly[1])
                var i = 2
                while (i + 1 < poly.size) {
                    q.lineTo(poly[i], poly[i + 1])
                    i += 2
                }
                q.close()
                c.drawPath(q, paint)
            }
            for (r in buttons) c.drawRoundRect(r, r.height() / 2, r.height() / 2, paint)
        }
        shapePath.set(outline)
    }

    /**
     * One pad under each half of the split keyboard, like a split desk keyboard's case.
     * It fills out to its own screen edge and down to the bottom; its top and inner side are
     * a single smooth curve, y = foot - b * sqrt(1 - t^3) with t = distance from the outer
     * edge / a: flat over the outer keys and the toolbar, bending down toward the middle to
     * meet the bottom at the pad's foot. The rows of keys are fitted to the same family of
     * curves (see LayoutSolver), so they head for the same place. a is the smallest reach
     * that keeps every key and button of the half inside, with a margin.
     */
    private fun rebuildPads() {
        val w = width.toFloat()
        val h = height.toFloat()
        val groups = keys.map { it.group }.distinct()
        val pts = HashMap<Int, ArrayList<Float>>()
        val span = HashMap<Int, FloatArray>()
        for (k in keys) {
            val sh = k.shape ?: k.corners ?: continue
            val list = pts.getOrPut(k.group) { ArrayList() }
            val sp = span.getOrPut(k.group) { floatArrayOf(Float.MAX_VALUE, -Float.MAX_VALUE) }
            var i = 0
            while (i + 1 < sh.size) {
                list.add(sh[i]); list.add(sh[i + 1])
                sp[0] = min(sp[0], sh[i]); sp[1] = max(sp[1], sh[i])
                i += 2
            }
        }
        val acc = Path()
        // toolbar buttons belong to the half they sit over
        for ((_, r) in stripRects) {
            val cx = r.centerX()
            val g = groups.firstOrNull { gg -> span[gg]?.let { cx >= it[0] - stripH && cx <= it[1] + stripH } == true }
            if (g != null) pts[g]?.addAll(listOf(r.left, r.top, r.right, r.top, r.right, r.bottom, r.left, r.bottom))
            else acc.addRoundRect(r, r.height() / 2, r.height() / 2, Path.Direction.CW)
        }
        val pad = outlinePad
        val foot = h - navInsetPx
        val m = dp(10f)
        for (g in groups) {
            val list = pts[g] ?: continue
            if (list.size < 6) continue
            val leftSide = g == 0
            val side = if (leftSide) 1f else -1f
            val xo = if (leftSide) 0f else w
            var minY = Float.MAX_VALUE
            var i = 1
            while (i < list.size) { minY = min(minY, list[i]); i += 2 }
            var b = (foot - minY + m) * 1.06f
            val cap = w / 2 - dp(6f)
            var a = 0f
            for (attempt in 0 until 12) {
                a = 0f
                var j = 0
                while (j + 1 < list.size) {
                    val dx = side * (list[j] - xo) + m
                    val q = (foot - list[j + 1] + m) / b
                    if (dx > 0f && q > 0f) {
                        a = if (q >= 0.999f) Float.MAX_VALUE else max(a, dx / Math.cbrt((1f - q * q).toDouble()).toFloat())
                    }
                    j += 2
                }
                if (a <= cap) break
                b *= 1.1f // not enough room: give the pad a higher top so it can reach further in
            }
            a = min(a, cap)
            val p = Path()
            p.moveTo(xo - side * pad, foot - b)
            val steps = 72
            for (k in 0..steps) {
                val u = k / steps.toFloat()
                val t = 1f - (1f - u) * (1f - u) // denser where the curve turns down
                val e = sqrt(max(0f, 1f - t * t * t))
                p.lineTo(xo + side * a * t, foot - b * e)
            }
            p.lineTo(xo + side * a, h + pad)
            p.lineTo(xo - side * pad, h + pad)
            p.close()
            acc.op(p, Path.Op.UNION)
        }
        // The nav strip below the pads' foot: a full-width rect used to join
        // the pads to the system nav bar (itself coloured to match). Split
        // edge-to-edge (Dec 8): skip it — the pads already run to the screen
        // bottom, and the rect would fill the valley between them. Folded
        // and non-edge-to-edge split keep the old join.
        if (navInsetPx > 0 && !edgeToEdgeNav) {
            val nb = Path()
            nb.addRect(-pad, foot - dp(1f), w + pad, h + pad, Path.Direction.CW)
            acc.op(nb, Path.Op.UNION)
        }
        for ((_, r) in sideButtons) {
            val c = Path()
            c.addRoundRect(r, r.height() / 2, r.height() / 2, Path.Direction.CW)
            acc.op(c, Path.Op.UNION)
        }
        shapeSig = 0
        shapePath.set(acc)
    }

    /** Convex hull of a few points (x0, y0, x1, y1, ...), as a polygon. */
    private fun hull(v: FloatArray): FloatArray {
        val pts = (0 until v.size / 2).map { Pair(v[2 * it], v[2 * it + 1]) }
            .sortedWith(compareBy({ it.first }, { it.second }))
        fun cross(o: Pair<Float, Float>, a: Pair<Float, Float>, b: Pair<Float, Float>) =
            (a.first - o.first) * (b.second - o.second) - (a.second - o.second) * (b.first - o.first)
        val lower = ArrayList<Pair<Float, Float>>()
        for (p in pts) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0) lower.removeAt(lower.size - 1)
            lower.add(p)
        }
        val upper = ArrayList<Pair<Float, Float>>()
        for (p in pts.asReversed()) {
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0) upper.removeAt(upper.size - 1)
            upper.add(p)
        }
        val h = lower.dropLast(1) + upper.dropLast(1)
        val out = FloatArray(h.size * 2)
        for ((i, p) in h.withIndex()) {
            out[2 * i] = p.first
            out[2 * i + 1] = p.second
        }
        return out
    }

    /** Where this view should receive touches (view coordinates). Elsewhere touches go to the app. */
    fun touchRegion(): Region {
        val clip = Region(0, 0, max(1, width), max(1, height))
        if (flat) return clip
        val r = Region()
        r.setPath(shapePath, clip)
        val l = (leftGroupRight + dp(8f)).toInt()
        val rr = (rightGroupLeft - dp(8f)).toInt()
        val top = topBetween(l.toFloat(), rr.toFloat()).let { if (it.isNaN()) stripH + padTop else it }
        if (rr > l) r.op(Rect(l, (top - stripH).toInt().coerceAtLeast(0), rr, top.toInt()), Region.Op.UNION)
        return r
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        val t = theme
        shapePaint.color = t.panel
        canvas.drawPath(shapePath, shapePaint)
        drawStrip(canvas, t)
        drawDictBar(canvas, t)
        if (keysHidden) return
        for (k in keys) drawKey(canvas, k, t)
        drawSideButtons(canvas, t)
        for (p in pointers.values) {
            val k = p.key ?: continue
            if (p.swiping) drawTrail(canvas, p, t)
            else if (p.popup != null) drawPopup(canvas, p, t)
            else if (showPopup && k.cap.kind == KeyKind.CHAR && !p.committed) drawPreview(canvas, k, p, t)
        }
    }

    private fun keyColor(k: RKey, t: KbTheme, pressed: Boolean): Int {
        if (pressed) return t.keyPressed
        return when (k.cap.kind) {
            KeyKind.CHAR, KeyKind.SPACE -> t.key
            KeyKind.ENTER -> t.enter
            KeyKind.SHIFT -> if (shift != ShiftState.OFF) t.text else t.keyFn
            else -> t.keyFn
        }
    }

    private fun isPressed(k: RKey): Boolean {
        for (p in pointers.values) if (p.key === k) return true
        return false
    }

    private fun centredBaseline(): Float = -(text.ascent() + text.descent()) / 2

    private fun drawKey(c: Canvas, k: RKey, t: KbTheme) {
        val pressed = isPressed(k)
        keyPaint.color = keyColor(k, t, pressed)
        keyPaint.pathEffect = null
        keyStrokePaint.color = t.divider
        val entry = k.geo
        if (entry != null) {
            // Shared-geometry path (items 6 + 7): the SHAPE is drawn already
            // rotated, in view coordinates; the GLYPH stays upright at the
            // label anchor. One uniform stroke on the shape (outline fix).
            if (useTiles) {
                k.outlineView?.let { c.drawPath(it, keyPaint) }
                k.outlineView?.let { c.drawPath(it, keyStrokePaint) }
            } else {
                c.save()
                c.translate(-loc[0].toFloat(), 0f)
                c.drawPath(entry.capPathPx, keyPaint)
                c.drawPath(entry.capPathPx, keyStrokePaint)
                c.restore()
            }
            drawKeyContent(c, k, t, k.labelX, k.labelY)
            return
        }
        // Legacy path: no shared geometry (the caller did not supply reach
        // arcs). The key rotates with its row, glyph and all, as in Build 13.
        c.save()
        c.translate(k.labelX, k.labelY)
        c.rotate(k.rotDeg)
        c.drawPath(k.outline, keyPaint)
        c.drawPath(k.outline, keyStrokePaint)
        drawKeyContent(c, k, t, 0f, 0f)
        c.restore()
    }

    /**
     * The glyph or icon on a key, always drawn upright (item 7) at (x, y): the
     * key SHAPE rotates, the letter does not. On the legacy path this runs
     * inside the rotated frame (x = 0, y = 0), so the glyph rotates with the
     * key exactly as before; on the shared-geometry path it runs in view
     * coordinates at the label anchor, so the glyph stays upright.
     */
    private fun drawKeyContent(c: Canvas, k: RKey, t: KbTheme, x: Float, y: Float) {
        val fg = if (k.cap.kind == KeyKind.SHIFT && shift != ShiftState.OFF) t.panel else t.text
        val ih = k.h * 0.84f
        val s = min(k.w * 0.86f, ih)
        icon.color = fg
        icon.strokeWidth = max(dp(1.6f), s * 0.055f)
        when (k.cap.kind) {
            KeyKind.CHAR -> {
                val label = if (shift != ShiftState.OFF && k.cap.label.length == 1) k.cap.label.uppercase() else k.cap.label
                text.color = fg
                text.typeface = Typeface.DEFAULT
                text.textSize = ih * (if (label.length > 1) 0.34f else 0.44f)
                c.drawText(label, x, y + centredBaseline(), text)
                val hint = k.cap.hint
                if (showHints && hint != null) {
                    text.color = t.textDim
                    text.textSize = ih * 0.2f
                    c.drawText(hint, x + k.w * 0.3f, y - k.h * 0.26f + text.textSize * 0.35f, text)
                }
            }
            KeyKind.SHIFT -> Icons.shift(c, x, y, s * 0.62f, icon, shift != ShiftState.OFF, shift == ShiftState.LOCK)
            KeyKind.DELETE -> Icons.backspace(c, x, y, s * 0.6f, icon)
            KeyKind.ENTER -> {
                if (enterLabel == "↵") Icons.enter(c, x, y, s * 0.6f, icon)
                else {
                    text.color = fg
                    text.typeface = Typeface.DEFAULT_BOLD
                    text.textSize = ih * 0.28f
                    c.drawText(enterLabel, x, y + centredBaseline(), text)
                }
            }
            KeyKind.EMOJI -> Icons.smiley(c, x, y, s * 0.56f, icon)
            KeyKind.SPACE -> {
                text.color = t.textDim
                text.typeface = Typeface.DEFAULT
                text.textSize = ih * 0.24f
                if (k.w > dp(120f)) c.drawText("Crescent", x, y + centredBaseline(), text)
                else if (k.h > k.w * 1.2f) {
                    // a tall thumb space key: a small space-bar mark
                    icon.color = t.textDim
                    icon.strokeWidth = dp(1.8f)
                    val a = min(k.w * 0.2f, dp(12f))
                    val b = dp(4f)
                    c.drawLine(x - a, y - b / 2, x - a, y + b / 2, icon)
                    c.drawLine(x - a, y + b / 2, x + a, y + b / 2, icon)
                    c.drawLine(x + a, y + b / 2, x + a, y - b / 2, icon)
                }
            }
            KeyKind.SYMBOLS, KeyKind.SYMBOLS_MORE -> {
                text.color = fg
                text.typeface = Typeface.DEFAULT
                text.textSize = ih * 0.3f
                c.drawText(k.cap.label, x, y + centredBaseline(), text)
            }
        }
    }

    private fun drawStrip(c: Canvas, t: KbTheme) {
        icon.color = t.text
        icon.strokeWidth = dp(1.8f)
        val iconS = stripH * 0.52f
        if (!flat) {
            // C1 split: the corner buttons float over the app above the
            // canopy (no toolbar background behind them), so each gets a
            // filled circle behind its icon, as in the C1 mockups. MIC and
            // DICT_DONE already draw their own accent circles below.
            paint.style = Paint.Style.FILL
            paint.color = t.keyFn
            for ((action, r) in stripRects) {
                if (action == StripAction.MIC || action == StripAction.DICT_DONE) continue
                c.drawCircle(r.centerX(), r.centerY(), stripH * 0.36f, paint)
            }
        }
        stripRects[StripAction.MODE]?.let { Icons.layout(c, it.centerX(), it.centerY() + dp(2f), iconS, icon, mode) }
        stripRects[StripAction.CLIPBOARD]?.let { Icons.clipboard(c, it.centerX(), it.centerY(), iconS * 0.9f, icon) }
        stripRects[StripAction.SETTINGS]?.let { Icons.gear(c, it.centerX(), it.centerY(), iconS * 0.9f, icon) }
        stripRects[StripAction.HIDE]?.let { Icons.chevronDown(c, it.centerX(), it.centerY(), iconS, icon) }
        stripRects[StripAction.MIC]?.let {
            paint.style = Paint.Style.FILL
            paint.color = if (micState == MicState.DISABLED) t.keyFn else t.accent
            c.drawCircle(it.centerX(), it.centerY(), stripH * 0.36f, paint)
            icon.color = t.accentText
            Icons.mic(c, it.centerX(), it.centerY(), iconS * 0.85f, icon, false)
            icon.color = t.text
        }
        stripRects[StripAction.DICT_CANCEL]?.let { Icons.close(c, it.centerX(), it.centerY(), iconS * 0.8f, icon) }
        stripRects[StripAction.DICT_DONE]?.let {
            paint.style = Paint.Style.FILL
            paint.color = t.accent
            val pulse = if (micState == MicState.LISTENING) 1f + 0.18f * level else 1f
            c.drawCircle(it.centerX(), it.centerY(), stripH * 0.36f * pulse, paint)
            icon.color = t.accentText
            Icons.check(c, it.centerX(), it.centerY(), iconS * 0.7f, icon)
            icon.color = t.text
        }

        val content = centerContent()
        if (content == 0 || centerPill.isEmpty) return
        if (!flat) {
            paint.style = Paint.Style.FILL
            paint.color = t.panel
            val pr = centerPill.height() / 2
            c.drawRoundRect(centerPill, pr, pr, paint)
        }
        text.typeface = Typeface.DEFAULT
        val cy = centerPill.centerY()
        when (content) {
            1 -> {
                val left = centerPill.left + dp(14f)
                paint.color = t.accent
                val bw = dp(3f)
                for (i in 0 until 6) {
                    val v = levels[(levelHead - 1 - i + levels.size * 2) % levels.size]
                    val h = if (micState == MicState.LISTENING) dp(4f) + v * centerPill.height() * 0.6f else dp(4f)
                    val x = left + i * (bw + dp(3f))
                    rect.set(x, cy - h / 2, x + bw, cy + h / 2)
                    c.drawRoundRect(rect, bw / 2, bw / 2, paint)
                }
                text.color = t.text
                text.textSize = dp(14.5f)
                text.textAlign = Paint.Align.LEFT
                val tx = left + 6 * (bw + dp(3f)) + dp(8f)
                val avail = centerPill.right - tx - dp(12f)
                c.drawText(ellipsizeStart(dictText ?: "", avail), tx, cy + centredBaseline(), text)
                text.textAlign = Paint.Align.CENTER
            }
            2 -> {
                text.color = t.accent
                text.textSize = dp(14f)
                c.drawText(ellipsize(notice ?: "", centerPill.width() - dp(24f)), centerPill.centerX(), cy + centredBaseline(), text)
            }
            3 -> {
                text.textSize = dp(16f)
                for (i in suggestions.indices) {
                    if (i >= suggestionRects.size) break
                    val r = suggestionRects[i]
                    text.color = t.text
                    text.typeface = if (i == suggestionBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    c.drawText(ellipsize(suggestions[i], r.width() - dp(12f)), r.centerX(), cy + centredBaseline(), text)
                    if (i > 0) {
                        paint.color = t.divider
                        c.drawRect(r.left - dp(0.5f), cy - dp(9f), r.left + dp(0.5f), cy + dp(9f), paint)
                    }
                }
                text.typeface = Typeface.DEFAULT
            }
            4 -> {
                text.color = t.textDim
                text.textSize = dp(13.5f)
                c.drawText(ellipsize("Tap to fit Crescent to your thumbs", centerPill.width() - dp(20f)),
                    centerPill.centerX(), cy + centredBaseline(), text)
            }
        }
    }

    /**
     * C1 dictation bar: a pill across the canopy (mockup C1). Mic icon at
     * the left; while dictating, waveform bars from the level history plus
     * the live transcript on up to two lines (latest words kept); idle, a
     * "Tap to dictate" prompt. Tapping the bar starts/stops dictation
     * (see stripAt). Drawn after the strip so it sits on top of the canopy.
     */
    private fun drawDictBar(c: Canvas, t: KbTheme) {
        if (dictBarRect.isEmpty) return
        val r = dictBarRect
        val dictating = micState == MicState.LISTENING || micState == MicState.WORKING
        paint.style = Paint.Style.FILL
        paint.color = t.popup
        val rad = r.height() / 2
        c.drawRoundRect(r, rad, rad, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.5f)
        paint.color = t.accent
        c.drawRoundRect(r, rad, rad, paint)
        paint.style = Paint.Style.FILL
        icon.color = t.accent
        Icons.mic(c, r.left + dp(20f), r.centerY(), r.height() * 0.44f, icon, false)
        icon.color = t.text
        if (!dictating) {
            text.color = t.textDim
            text.textSize = dp(14f)
            text.textAlign = Paint.Align.LEFT
            text.typeface = Typeface.DEFAULT
            c.drawText("Tap to dictate", r.left + dp(38f), r.centerY() + centredBaseline(), text)
            text.textAlign = Paint.Align.CENTER
            return
        }
        // Waveform bars from the level history (most recent first).
        val bw = dp(3f)
        val gap = dp(3f)
        var x = r.left + dp(38f)
        paint.color = t.accent
        for (i in 0 until 10) {
            val v = levels[(levelHead - 1 - i + levels.size * 2) % levels.size]
            val h = if (micState == MicState.LISTENING) dp(4f) + v * r.height() * 0.55f else dp(4f)
            rect.set(x, r.centerY() - h / 2, x + bw, r.centerY() + h / 2)
            c.drawRoundRect(rect, bw / 2, bw / 2, paint)
            x += bw + gap
        }
        // Transcript, up to two lines, latest words kept.
        val tx = x + dp(8f)
        val avail = r.right - tx - dp(12f)
        if (avail <= 0) return
        val (line1, line2) = wrapTwoLines(dictText ?: "", avail)
        text.color = t.text
        text.textSize = dp(14f)
        text.textAlign = Paint.Align.LEFT
        text.typeface = Typeface.DEFAULT
        if (line2.isEmpty()) {
            c.drawText(line1, tx, r.centerY() + centredBaseline(), text)
        } else {
            c.drawText(line1, tx, r.top + r.height() * 0.43f, text)
            text.color = t.textDim
            c.drawText(line2, tx, r.top + r.height() * 0.80f, text)
        }
        text.textAlign = Paint.Align.CENTER
    }

    /** Wraps [s] into at most two lines fitting [maxWidth], keeping the
     *  latest words (the live transcript grows at the end). Returns
     *  (line1, line2); line2 is empty when it fits on one line. */
    private fun wrapTwoLines(s: String, maxWidth: Float): Pair<String, String> {
        val words = s.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return Pair("", "")
        text.textSize = dp(14f)
        var start = 0
        while (start < words.size) {
            val lines = ArrayList<String>()
            var cur = ""
            for (w in words.subList(start, words.size)) {
                val cand = if (cur.isEmpty()) w else "$cur $w"
                if (text.measureText(cand) <= maxWidth || cur.isEmpty()) cur = cand
                else { lines.add(cur); cur = w }
            }
            if (cur.isNotEmpty()) lines.add(cur)
            if (lines.size <= 2) {
                return Pair(lines.getOrElse(0) { "" }, lines.getOrElse(1) { "" })
            }
            start++
        }
        return Pair(words.last(), "")
    }

    private fun drawSideButtons(c: Canvas, t: KbTheme) {
        for ((action, r) in sideButtons) {
            paint.style = Paint.Style.FILL
            paint.color = t.keyFn
            c.drawRoundRect(r, r.height() / 2, r.height() / 2, paint)
            text.color = t.text
            text.textSize = r.height() * 0.42f
            text.typeface = Typeface.DEFAULT
            val label = if (action == StripAction.SWAP_SIDE) "⇄" else "⇔"
            c.drawText(label, r.centerX(), r.centerY() + centredBaseline(), text)
        }
    }

    private fun drawPreview(c: Canvas, k: RKey, p: Ptr, t: KbTheme) {
        val w = max(k.w * 1.2f, dp(40f))
        val h = k.h * 1.15f
        val cx = k.cx.coerceIn(w / 2, width - w / 2)
        val cy = max(h / 2, k.cy - k.h * 1.05f)
        rect.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        paint.style = Paint.Style.FILL
        paint.color = t.popup
        c.drawRoundRect(rect, dp(10f), dp(10f), paint)
        val label = when {
            p.flick && k.cap.hint != null -> k.cap.hint
            shift != ShiftState.OFF && k.cap.label.length == 1 -> k.cap.label.uppercase()
            else -> k.cap.label
        }
        text.color = t.text
        text.typeface = Typeface.DEFAULT
        text.textSize = h * 0.48f
        c.drawText(label, cx, cy + centredBaseline(), text)
    }

    private fun drawPopup(c: Canvas, p: Ptr, t: KbTheme) {
        val pop = p.popup ?: return
        paint.style = Paint.Style.FILL
        paint.color = t.popup
        c.drawRoundRect(pop.bounds, dp(12f), dp(12f), paint)
        for (i in pop.items.indices) {
            val cell = pop.cell(i)
            if (i == pop.selected) {
                paint.color = t.accent
                rect.set(cell.left + dp(3f), cell.top + dp(3f), cell.right - dp(3f), cell.bottom - dp(3f))
                c.drawRoundRect(rect, dp(9f), dp(9f), paint)
            }
            text.color = if (i == pop.selected) t.accentText else t.text
            text.textSize = cell.height() * 0.42f
            val label = if (shift != ShiftState.OFF) pop.items[i].uppercase() else pop.items[i]
            c.drawText(label, cell.centerX(), cell.centerY() + centredBaseline(), text)
        }
    }

    private fun ellipsize(s: String, w: Float): String {
        if (text.measureText(s) <= w) return s
        var e = s
        while (e.isNotEmpty() && text.measureText("$e…") > w) e = e.dropLast(1)
        return "$e…"
    }

    private fun ellipsizeStart(s: String, w: Float): String {
        if (text.measureText(s) <= w) return s
        var e = s
        while (e.isNotEmpty() && text.measureText("…$e") > w) e = e.drop(1)
        return "…$e"
    }

    // ------------------------------------------------------------------ touch

    private class Popup(val items: List<String>, val bounds: RectF, val cellW: Float) {
        var selected = 0
        fun cell(i: Int) = RectF(bounds.left + i * cellW, bounds.top, bounds.left + (i + 1) * cellW, bounds.bottom)
        fun select(x: Float) {
            selected = ((x - bounds.left) / cellW).toInt().coerceIn(0, items.size - 1)
        }
    }

    private inner class Ptr(val id: Int, val key: RKey?, val strip: StripAction?, val stripIndex: Int, val down: Touch) {
        var committed = false
        var longPressed = false
        var cursorMode = false
        var cursorAnchor = down.x
        var flick = false
        /** Finger path while it may still turn into a swipe (x, y, x, y, ...). */
        var trail: ArrayList<Float>? = null
        var swiping = false
        var popup: Popup? = null
        var longPress: Runnable? = null
        var repeat: Runnable? = null
    }

    private val pointers = LinkedHashMap<Int, Ptr>()

    private fun isLetterKey(k: RKey): Boolean =
        k.cap.kind == KeyKind.CHAR && k.cap.label.length == 1 && k.cap.label[0].isLetter()

    /** Geometric nearest key: the shared geometry when available, else the legacy tile/curve search. */
    private fun nearestKey(x: Float, y: Float): RKey? {
        val geo = geometry
        if (geo != null) {
            // The drawn keycap is the hit key (item 6). Touch x is in view px;
            // KeyGeometry works in display px, so shift by the view's on-screen x.
            val entry = geo.hitTestPx(x + loc[0], y, useTiles) ?: return null
            return keysBySlot[entry.slot]
        }
        for (k in keys) if (k.inTile(x, y)) return k
        var inside: RKey? = null
        var insideD = Float.MAX_VALUE
        var best: RKey? = null
        var bestD = Float.MAX_VALUE
        for (k in keys) {
            val p = k.curved(x, y)
            val nx = p[0] / (k.w / 2)
            val ny = p[1] / (k.h / 2)
            if (abs(nx) <= 1f && abs(ny) <= 1f) {
                val d = nx * nx + ny * ny
                if (d < insideD) {
                    insideD = d
                    inside = k
                }
            }
            // distance in key-heights so wide keys don't swallow their neighbours
            val ex = max(0f, abs(p[0]) - k.w / 2 + k.h / 2) / (k.h / 2)
            val dd = ex * ex + ny * ny
            if (dd < bestD) {
                bestD = dd
                best = k
            }
        }
        if (inside != null) return inside
        return if (bestD < 4.0f) best else null
    }

    /**
     * The key a tap means. Clear hits are taken as they are; taps near a border
     * between letters are settled by how likely each letter is after what was
     * just typed, weighed against how close the tap is to each key.
     */
    private fun decideKey(x: Float, y: Float): RKey? {
        val nearest = nearestKey(x, y) ?: return null
        val lm = letterModel
        if (!smartTouch || lm == null || !lettersPage || !isLetterKey(nearest) || shift == ShiftState.LOCK) return nearest
        if (nearest.norm2(x, y) < 0.36f) return nearest
        val cands = keys.filter { isLetterKey(it) && it.norm2(x, y) < 4.0f }
        if (cands.size < 2) return nearest
        val before = listener.textBeforeCursor()
        val c2 = if (before.isNotEmpty()) before[before.length - 1] else ' '
        val c1 = if (before.length >= 2) before[before.length - 2] else ' '
        val sigma2 = 0.55f * 0.55f
        val letters = CharArray(cands.size) { cands[it].cap.label[0] }
        val ll = DoubleArray(cands.size) { (-0.5 * cands[it].norm2(x, y) / sigma2).toDouble() }
        return cands[lm.choose(letters, ll, c1, c2, 0.5)]
    }

    private fun stripAt(x: Float, y: Float): Pair<StripAction, Int>? {
        // C1 dictation bar: tapping it starts/stops dictation, like the mic
        // button (the view delivers MIC via onMicDown on press-and-hold).
        if (dictBarRect.contains(x, y)) return Pair(StripAction.MIC, 0)
        for ((a, r) in sideButtons) if (r.contains(x, y)) return Pair(a, 0)
        for ((a, r) in stripRects) if (r.contains(x, y)) return Pair(a, 0)
        when (centerContent()) {
            2 -> if (centerPill.contains(x, y)) return Pair(StripAction.NOTICE, 0)
            3 -> for (i in suggestionRects.indices) {
                if (i < suggestions.size && suggestionRects[i].contains(x, y)) return Pair(StripAction.SUGGESTION, i)
            }
            4 -> if (centerPill.contains(x, y)) return Pair(StripAction.CALIBRATE, 0)
        }
        return null
    }

    private fun touchOf(e: MotionEvent, idx: Int): Touch =
        Touch(e.getX(idx), e.getY(idx), e.getTouchMajor(idx), e.getOrientation(idx), e.eventTime)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = e.actionIndex
                val id = e.getPointerId(idx)
                val t = touchOf(e, idx)
                // roll-over: a new thumb landing commits the previous letter right away
                for (p in pointers.values) {
                    val k = p.key ?: continue
                    if (k.cap.kind == KeyKind.CHAR && !p.committed && p.popup == null && !p.longPressed && !p.swiping) commitChar(p)
                }
                val s = stripAt(t.x, t.y)
                if (s != null) {
                    pointers[id] = Ptr(id, null, s.first, s.second, t)
                    if (s.first == StripAction.MIC) listener.onMicDown()
                    return true
                }
                if (keysHidden) return true
                val k = decideKey(t.x, t.y) ?: return true
                val p = Ptr(id, k, null, 0, t)
                pointers[id] = p
                if (swipeTyping && lettersPage && isLetterKey(k) && pointers.size == 1) p.trail = arrayListOf(t.x, t.y)
                listener.onKeyDown(k)
                when (k.cap.kind) {
                    KeyKind.DELETE -> {
                        listener.onDelete(t, false)
                        val r = object : Runnable {
                            var count = 0
                            override fun run() {
                                listener.onDelete(null, true)
                                count++
                                mainHandler.postDelayed(this, if (count > 12) 35L else 60L)
                            }
                        }
                        p.repeat = r
                        mainHandler.postDelayed(r, 420L)
                    }
                    KeyKind.CHAR -> if (k.cap.alts.isNotEmpty()) {
                        val r = Runnable { openPopup(p) }
                        p.longPress = r
                        mainHandler.postDelayed(r, 330L)
                    }
                    KeyKind.SPACE -> {
                        val r = Runnable {
                            if (!p.cursorMode) {
                                p.longPressed = true
                                listener.onSpaceLongPress()
                            }
                        }
                        p.longPress = r
                        mainHandler.postDelayed(r, 550L)
                    }
                    else -> {}
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val p = pointers[e.getPointerId(i)] ?: continue
                    val k = p.key ?: continue
                    val x = e.getX(i)
                    val y = e.getY(i)
                    val pop = p.popup
                    if (pop != null) {
                        pop.select(x)
                        invalidate()
                        continue
                    }
                    when (k.cap.kind) {
                        KeyKind.SPACE -> {
                            val stepPx = dp(11f)
                            if (!p.cursorMode && abs(x - p.down.x) > dp(30f)) {
                                p.cursorMode = true
                                p.cursorAnchor = x
                                p.longPress?.let { mainHandler.removeCallbacks(it) }
                            }
                            if (p.cursorMode) {
                                val steps = ((x - p.cursorAnchor) / stepPx).toInt()
                                if (steps != 0) {
                                    listener.onCursor(steps)
                                    p.cursorAnchor += steps * stepPx
                                }
                            }
                        }
                        KeyKind.CHAR -> {
                            val tr = p.trail
                            if (tr != null && !p.committed) {
                                for (h in 0 until e.historySize) {
                                    tr.add(e.getHistoricalX(i, h)); tr.add(e.getHistoricalY(i, h))
                                }
                            }
                            trackSwipe(p, k, x, y)
                            if (p.swiping) {
                                invalidate()
                                continue
                            }
                            val l0 = k.curved(p.down.x, p.down.y)
                            val l1 = k.curved(x, y)
                            val dy = l1[1] - l0[1]
                            val dx = l1[0] - l0[0]
                            val wasFlick = p.flick
                            p.flick = k.cap.hint != null && dy > k.h * 0.42f && abs(dx) < k.w * 0.8f
                            if (p.flick) p.longPress?.let { mainHandler.removeCallbacks(it) }
                            if (wasFlick != p.flick) invalidate()
                        }
                        else -> {}
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val idx = e.actionIndex
                val id = e.getPointerId(idx)
                val p = pointers.remove(id) ?: return true
                finishPointer(p, e.getX(idx), e.getY(idx))
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> cancelAllPointers()
        }
        return true
    }

    private fun finishPointer(p: Ptr, x: Float, y: Float) {
        p.longPress?.let { mainHandler.removeCallbacks(it) }
        p.repeat?.let { mainHandler.removeCallbacks(it) }
        val s = p.strip
        if (s != null) {
            if (s == StripAction.MIC) {
                listener.onMicUp(SystemClock.uptimeMillis() - p.down.eventTime)
                return
            }
            val again = stripAt(x, y)
            if (again != null && again.first == s && again.second == p.stripIndex) listener.onStrip(s, p.stripIndex)
            return
        }
        val k = p.key ?: return
        if (p.swiping) {
            val tr = p.trail
            if (tr != null) {
                tr.add(x); tr.add(y)
                listener.onSwipe(tr.toFloatArray(), letterCenters(), letterKeyWidth())
            }
            return
        }
        when (k.cap.kind) {
            KeyKind.CHAR -> {
                if (p.committed) return
                val pop = p.popup
                if (pop != null) listener.onAltCommit(k, pop.items[pop.selected], p.down)
                else if (p.flick && k.cap.hint != null) listener.onAltCommit(k, k.cap.hint, p.down)
                else commitChar(p)
            }
            KeyKind.SPACE -> if (!p.cursorMode && !p.longPressed) listener.onKeyCommit(k, p.down)
            KeyKind.DELETE -> {}
            else -> listener.onKeyCommit(k, p.down)
        }
    }

    /** Records the path and decides when a press on a letter becomes a swipe across the letters. */
    private fun trackSwipe(p: Ptr, k: RKey, x: Float, y: Float) {
        val tr = p.trail ?: return
        if (p.committed) return
        if (hypot(x - tr[tr.size - 2], y - tr[tr.size - 1]) > dp(2f)) {
            tr.add(x); tr.add(y)
        }
        if (p.swiping || p.popup != null || p.longPressed) return
        val dx = x - p.down.x
        val dy = y - p.down.y
        // a short pull straight down is a flick for the key's second character, not a swipe
        val far = abs(dx) > k.w * 0.6f || dy < -k.h * 0.5f || dy > k.h * 1.1f
        if (!far) return
        val other = nearestKey(x, y) ?: return
        if (other === k || !isLetterKey(other)) return
        p.swiping = true
        p.flick = false
        p.longPress?.let { mainHandler.removeCallbacks(it) }
    }

    private fun letterCenters(): Map<Char, FloatArray> {
        val m = HashMap<Char, FloatArray>()
        for (k in keys) if (isLetterKey(k)) m[k.cap.label[0].lowercaseChar()] = floatArrayOf(k.labelX, k.labelY)
        return m
    }

    private fun letterKeyWidth(): Float {
        val ws = keys.filter { isLetterKey(it) }.map { min(it.w, it.h * 1.4f) }.sorted()
        return if (ws.isEmpty()) dp(36f) else ws[ws.size / 2]
    }

    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun drawTrail(c: Canvas, p: Ptr, t: KbTheme) {
        val tr = p.trail ?: return
        if (tr.size < 4) return
        val path = Path()
        path.moveTo(tr[0], tr[1])
        var i = 2
        while (i + 1 < tr.size) {
            // smooth through midpoints
            val mx = if (i + 3 < tr.size) (tr[i] + tr[i + 2]) / 2 else tr[i]
            val my = if (i + 3 < tr.size) (tr[i + 1] + tr[i + 3]) / 2 else tr[i + 1]
            path.quadTo(tr[i], tr[i + 1], mx, my)
            i += 2
        }
        trailPaint.color = t.accent
        trailPaint.alpha = 200
        trailPaint.strokeWidth = dp(5f)
        c.drawPath(path, trailPaint)
    }

    private fun commitChar(p: Ptr) {
        val k = p.key ?: return
        p.committed = true
        p.longPress?.let { mainHandler.removeCallbacks(it) }
        listener.onKeyCommit(k, p.down)
    }

    private fun openPopup(p: Ptr) {
        val k = p.key ?: return
        if (p.committed || p.flick) return
        val items = k.cap.alts
        if (items.isEmpty()) return
        p.longPressed = true
        val cellW = max(dp(38f), k.w * 0.9f)
        val cellH = max(dp(46f), k.h * 0.95f)
        val totalW = cellW * items.size
        val left = (k.cx - cellW / 2).coerceIn(dp(4f), max(dp(4f), width - totalW - dp(4f)))
        val top = max(dp(2f), k.cy - k.h / 2 - cellH - dp(6f))
        val pop = Popup(items, RectF(left, top, left + totalW, top + cellH), cellW)
        pop.select(p.down.x)
        p.popup = pop
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    fun cancelAllPointers() {
        for (p in pointers.values) {
            p.longPress?.let { mainHandler.removeCallbacks(it) }
            p.repeat?.let { mainHandler.removeCallbacks(it) }
        }
        pointers.clear()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        cancelAllPointers()
        super.onDetachedFromWindow()
    }
}
