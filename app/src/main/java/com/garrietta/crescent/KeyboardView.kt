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
import com.garrietta.crescent.core.DictBridge
import com.garrietta.crescent.core.KeyFit
import com.garrietta.crescent.core.LetterModel
import com.garrietta.crescent.core.PadArc
import com.garrietta.crescent.core.TopBand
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
 * - Build 16: the top of the keyboard is a toolbar band riding on the top row
 *   of keys ([TopBand]): on the split keyboard each pad's top follows its own
 *   top row and curves down into the pad's inner edge (the valley stays open);
 *   folded, the top follows the curve of the row. The toolbar buttons sit in
 *   the band, so everything tappable is on the keyboard and inside the
 *   touchable region. Dictation shows as a bar across the top only while it
 *   runs (bridging the valley on the split keyboard).
 * - Taps that land between letters are settled with a letter model of English.
 *
 * Build 15: when the IME supplies reach arcs ([setLayout]'s [reachArcs]), one
 * shared [KeyGeometry] snapshot is built per layout (item 6) and is the single
 * source for drawing the keycaps/tiles, hit-testing, label anchors, the
 * reach-shaped pads (item 2). The key SHAPE rotates; the glyph on it stays
 * upright (item 7). Without reach arcs the view falls back to the Build 13
 * pads and tile hit-testing (the toolbar band is the same either way).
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
        set(v) {
            // the wave over the top draws itself in each time listening starts
            if (v == MicState.LISTENING && field != MicState.LISTENING) {
                waveStart = SystemClock.uptimeMillis()
                waveLevels.fill(0f)
            }
            field = v
            layoutStrip()
            rebuildShape()
            invalidate()
        }
    var showPopup = true
    var showHints = true
    var shaped = true
        set(v) { if (field != v) { field = v; rebuild(); invalidate() } }
    /** Keys as tiles that fill the space (true) or as separate keycaps fanned around the thumb (false). */
    var tileKeys = true
        set(v) { if (field != v) { field = v; rebuild(); invalidate() } }
    /** "pads": a rounded pad per half like a split desk keyboard; "flow": runs down to the navigation bar. */
    var backdrop = "pads"
        set(v) { if (field != v) { field = v; shapeSig = 0; rebuild(); invalidate() } }
    /** When a panel (emoji, clipboard) covers the keys. */
    var keysHidden = false
        set(v) { field = v; cancelAllPointers(); buildBands(); layoutSideButtons(); layoutStrip(); rebuildShape(); invalidate() }
    var letterModel: LetterModel? = null
    /** Swipe across the letters to type a word. */
    var swipeTyping = true
    var smartTouch = true
    var lettersPage = true
    /** Baseplate toggle (Prefs.baseplate, Build 15): when on, one solid plate
     *  flush to every edge; when off, the app shows between the pads. */
    var baseplate = Prefs(context).baseplate
        set(v) { if (field != v) { field = v; rebuild(); invalidate() } }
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
    /** Dictation wave: when it started drawing in, and the last ~2.4 s of levels (newest at waveHead - 1). */
    private var waveStart = 0L
    private val waveLevels = FloatArray(48)
    private var waveHead = 0
    private val wavePath = Path()
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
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
    /** The toolbar band of each group (0 = left half or the whole keyboard, 1 = right half). */
    private val bands = HashMap<Int, TopBand>()
    /** Split: x where each half's top row ends on the valley side (left half: right edge, right: left). */
    private val rowEnd = FloatArray(2)
    /** Split: the dictation bar's middle line across both halves; null otherwise. */
    private var dictLine: DictBridge? = null
    /** Whether the last rebuildShape wanted the dictation bridge, and whether it built it. */
    private var shapeBridgeWanted = false
    private var shapeBridge = false
    /**
     * Where the corner buttons sit when not dictating (clipboard left, mic right). The pad curve
     * clears these, so the halves keep their shape while the toolbar changes for dictation.
     */
    private val cornerAnchor = arrayOfNulls<RectF>(2)
    private var shapeSig = 0
    /** How far background shapes run past the screen edges before the outline is smoothed. */
    private val outlinePad get() = dp(11f) * 3 + dp(6f)
    /**
     * A plain keyboard: flat top edge across the screen and the toolbar as one straight row —
     * with the baseplate on, a shaped background off, a panel open, or a one-thumb layout.
     * Otherwise (split and full-width) the top is the toolbar band riding on the keys.
     */
    private val flat: Boolean
        get() = !shaped || keysHidden || baseplate || (mode != Mode.SPLIT && mode != Mode.FULL)
    /** Bottom of the toolbar row on a flat keyboard: icons centred in the space above the keys. */
    private val flatStripBottom: Float get() = (stripH + padTop - dp(4f) + (stripH - dp(6f))) / 2
    private val outlineParams by lazy {
        Outline.Params(cell = dp(2f), sigma = dp(11f), level = dp(6.5f), minGap = dp(4f), blend = dp(3f))
    }
    private var leftGroupRight = 0f
    private var rightGroupLeft = 0f
    private val centerPill = RectF()
    private val suggestionRects = ArrayList<RectF>()
    private val sideButtons = HashMap<StripAction, RectF>()
    private val shapePath = Path()
    private val pt = FloatArray(2)

    /** Reach arcs for this layout, supplied by the IME (ErgoEngine.reachArcs);
     *  null when the caller did not pass them — the view then falls back to
     *  the Build 13 pads and tile hit-testing. */
    private var reachArcs: ReachArcs? = null
    /** Shared geometry snapshot (Build 15, item 6), built once per layout. */
    private var geometry: KeyGeometry? = null
    private var geometryPlaced: Array<Placed>? = null
    private var geometryTiles: com.garrietta.crescent.core.KeyCells.Result? = null
    private var geometryArcs: ReachArcs? = null
    private var geometryW = 0
    private var geometryH = 0
    private var geometryGap = Float.NaN
    private var geometryFitted: KeyFit.Result? = null
    /** Key shapes fitted to the typing test's taps (keycap mode only); null when there are none. */
    private var fitted: KeyFit.Result? = null
    private var rebuildFitted: KeyFit.Result? = null
    /** Build 17: inputs of the last rebuild, for the open-path early-out.
     *  Identity for the object inputs (a new layout array / caps map / theme
     *  always means a rebuild), value for the scalars. */
    private var rebuildPlaced: Array<Placed>? = null
    private var rebuildCaps: Map<String, KeyCap>? = null
    private var rebuildHitOffsets: Map<String, DoubleArray>? = null
    private var rebuildTiles: com.garrietta.crescent.core.KeyCells.Result? = null
    private var rebuildArcs: ReachArcs? = null
    private var rebuildDisplay: DisplayMm? = null
    private var rebuildTheme: KbTheme? = null
    private var rebuildTopEdge = Double.NaN
    private var rebuildGap = Float.NaN
    private var rebuildMode: Mode? = null
    private var rebuildCalibrated = false
    private var rebuildW = 0
    private var rebuildH = 0
    private var rebuildLoc = IntArray(2)
    private var rebuildMic: MicState? = null
    private var rebuildShaped = false
    private var rebuildKeysHidden = false
    private var rebuildBaseplate = false
    private var rebuildTileKeys = false
    private var rebuildTrapezoid = false
    private var rebuildBackdrop: String? = null
    private var rebuildNavInset = 0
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
                  reachArcs: ReachArcs? = null,
                  fitted: KeyFit.Result? = null) {
        this.placed = placed
        this.fitted = fitted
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
        waveLevels[waveHead] = lvl
        waveHead = (waveHead + 1) % waveLevels.size
        layoutCenterPill()
        // the bar can come or go with its words too (not only with the mic state)
        if (bridgeWanted() != shapeBridgeWanted) rebuildShape()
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
        // Split edge-to-edge: run to the screen bottom so the pads draw
        // under the nav bar. Keys do not move: the measured height grows by
        // the inset while the bottom gap (assumedGapMm) shrinks by the same.
        val h = (stripH + padTop + max(dp(120f), keysH) +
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
        val d = display ?: return
        if (height == 0) return
        getLocationOnScreen(loc)
        // Build 17: the open path rebuilds 2–3 times (setLayout, onLayout,
        // reportGeometry) with identical inputs. Skip the repeat work — the
        // keys, geometry, tiles, bands, strip and shape are all pure
        // functions of the inputs below, so an unchanged input set means an
        // unchanged result. Any real change (a new layout array, a new caps
        // map, a moved view, a different gap) fails the check and rebuilds.
        // keys must be non-empty: the first build after a clear always runs.
        if (keys.isNotEmpty() && placed === rebuildPlaced && caps === rebuildCaps &&
            hitOffsets === rebuildHitOffsets && tilesMm === rebuildTiles &&
            reachArcs === rebuildArcs && d === rebuildDisplay &&
            theme == rebuildTheme && topEdgeMm == rebuildTopEdge &&
            assumedGapMm == rebuildGap && mode == rebuildMode &&
            calibrated == rebuildCalibrated && width == rebuildW && height == rebuildH &&
            loc.contentEquals(rebuildLoc) && micState == rebuildMic &&
            shaped == rebuildShaped && keysHidden == rebuildKeysHidden &&
            baseplate == rebuildBaseplate && tileKeys == rebuildTileKeys &&
            trapezoidShape == rebuildTrapezoid && backdrop == rebuildBackdrop &&
            navInsetPx == rebuildNavInset && fitted === rebuildFitted) return
        rebuildPlaced = placed
        rebuildCaps = caps
        rebuildHitOffsets = hitOffsets
        rebuildTiles = tilesMm
        rebuildArcs = reachArcs
        rebuildDisplay = d
        rebuildTheme = theme
        rebuildTopEdge = topEdgeMm
        rebuildGap = assumedGapMm
        rebuildMode = mode
        rebuildCalibrated = calibrated
        rebuildW = width
        rebuildH = height
        rebuildLoc = loc.copyOf()
        rebuildMic = micState
        rebuildShaped = shaped
        rebuildKeysHidden = keysHidden
        rebuildBaseplate = baseplate
        rebuildTileKeys = tileKeys
        rebuildTrapezoid = trapezoidShape
        rebuildBackdrop = backdrop
        rebuildNavInset = navInsetPx
        rebuildFitted = fitted
        keys.clear()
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
        buildBands()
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
        // fitted shapes only replace keycaps; tiles keep their own look
        val fit = if (useTiles) null else fitted
        if (geometry != null && placed === geometryPlaced && tilesMm === geometryTiles && arcs === geometryArcs &&
            width == geometryW && height == geometryH && assumedGapMm == geometryGap && fit === geometryFitted) return
        val d = display ?: return
        geometry = KeyGeometry.build(
            placed, tilesMm, arcs, d.pxPerMmX, d.pxPerMmY,
            width.toFloat(), height.toFloat(),
            (stripH / d.pxPerMmY).toDouble(), assumedGapMm.toDouble(),
            fit,
        )
        geometryFitted = fit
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
        // a key fitted to the typing test's taps: the toolbar band follows its real outline
        val fitPts = geoEntry?.capCornersPx
        if (fitPts != null && fitPts.size > 4) {
            val f = FloatArray(fitPts.size * 2)
            for ((i, p) in fitPts.withIndex()) {
                f[2 * i] = p.x - loc[0]
                f[2 * i + 1] = p.y
            }
            k.shape = f
        }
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

    private fun rowsOf(): Map<Pair<Int, Int>, List<RKey>> =
        keys.groupBy { Pair(it.group, it.row) }.mapValues { e -> e.value.sortedBy { it.gx } }

    /**
     * The toolbar band over each group's top row of keys (see [TopBand]). On the split keyboard
     * each half gets its own band, whose inner end curves down onto that half's pad edge; the
     * full-width (folded) keyboard gets one band right across. None on a flat keyboard.
     */
    private fun buildBands() {
        bands.clear()
        dictLine = null
        if (flat || keys.isEmpty() || width == 0) return
        val d = display ?: return
        val split = mode == Mode.SPLIT
        val bandH = stripH - dp(6f)
        val pad = outlinePad
        for (g in if (split) listOf(0, 1) else listOf(0)) {
            val mine = keys.filter { !split || it.group == g }
            if (mine.isEmpty()) continue
            val topRow = mine.minOf { it.row }
            val row = mine.filter { it.row == topRow }
            val polys = row.mapNotNull { it.shape ?: it.corners }
            if (polys.isEmpty()) continue
            var lo = Float.MAX_VALUE
            var hi = -Float.MAX_VALUE
            for (p in polys) {
                var i = 0
                while (i + 1 < p.size) {
                    lo = min(lo, p[i])
                    hi = max(hi, p[i])
                    i += 2
                }
            }
            val kw = row.map { it.w }.sorted()[row.size / 2]
            val kh = row.map { it.h }.sorted()[row.size / 2]
            // the inner end lines up with the pad edge, which keeps this much room around the keys
            val inner = (REACH_PAD_MARGIN_MM * d.pxPerMmX).toFloat()
            val leftHalf = split && g == 0
            val rightHalf = split && g == 1
            var band = TopBand.of(polys, if (rightHalf) lo - inner else -pad, if (leftHalf) hi + inner else width + pad,
                dp(3f), 0.35f * kw, 0.6f * kw, dp(3f), bandH, dp(2f), bandH * 0.75f, rightHalf, leftHalf)
            val padPoly = if (split && backdrop == "pads") padPolygon(g) else null
            if (padPoly != null) {
                // one curve from the top edge down into the pad's inner edge, beside the inner key
                val innerX = if (leftHalf) hi else lo
                val y = band.keyTopAt(innerX) + 0.35f * kh
                band = band.landOn(padPoly, y, 0.55f * (y - band.edgeY(innerX)))
            }
            bands[g] = band
            if (split) rowEnd[g] = if (leftHalf) hi else lo
        }
        // Split: the dictation bar's middle line, one smooth curve from the left half's toolbar row
        // across the valley into the right half's (see DictBridge)
        val lb = bands[0]
        val rb = bands[1]
        if (split && lb != null && rb != null) {
            dictLine = DictBridge.line(lb, rowEnd[0], rb, rowEnd[1], -pad, width + pad, dp(3f))
        }
    }

    /** A split half's pad outline in view px, as it is drawn (same points and smoothing as KeyGeometry). */
    private fun padPolygon(g: Int): FloatArray? {
        val arcs = reachArcs ?: return null
        val d = display ?: return null
        val pts = (if (g == 0) arcs.leftPad else arcs.rightPad).outlineMm
        if (pts.size < 3) return null
        val f = FloatArray(pts.size * 2)
        for ((i, p) in pts.withIndex()) {
            f[2 * i] = (p[0] * d.pxPerMmX - loc[0]).toFloat()
            f[2 * i + 1] = (height - (p[1] - assumedGapMm) * d.pxPerMmY).toFloat()
        }
        return TopBand.smoothClosed(f, 8)
    }

    /** The band under x (the half it is on, on the split keyboard). */
    private fun bandAt(x: Float): TopBand? =
        if (bands.size <= 1) bands[0] ?: bands[1] else if (x < width / 2f) bands[0] else bands[1]

    private fun layoutStrip() {
        stripRects.clear()
        val w = width.toFloat()
        if (w <= 0f) return
        val bandH = stripH - dp(6f)
        val bw = bandH * 1.05f
        val isFlat = flat
        fun place(action: StripAction, x0: Float) {
            // flat: one straight row; otherwise each button sits in the band, at the height of the keys under it
            val cx = x0 + bw / 2
            val cy = if (isFlat) flatStripBottom - bandH / 2 else bandAt(cx)?.centerY(cx) ?: (bandH / 2 + dp(3f))
            stripRects[action] = RectF(x0, cy - bandH / 2, x0 + bw, cy + bandH / 2)
        }
        val left = dp(2f)
        // the corner buttons' places whether or not they show (the pad curves clear these)
        place(StripAction.CLIPBOARD, left + bw)
        cornerAnchor[0] = stripRects.remove(StripAction.CLIPBOARD)
        place(StripAction.MIC, w - dp(2f) - 3 * bw)
        cornerAnchor[1] = stripRects.remove(StripAction.MIC)
        val dictating = micState == MicState.LISTENING || micState == MicState.WORKING
        if (dictating) {
            // while dictating the bar takes the whole top up to ✕ / ✓ (the layout and clipboard
            // buttons aren't needed meanwhile), so there is room for the words
            leftGroupRight = left
        } else {
            place(StripAction.MODE, left)
            place(StripAction.CLIPBOARD, left + bw)
            leftGroupRight = left + 2 * bw
        }
        val right = w - dp(2f)
        place(StripAction.HIDE, right - bw)
        if (dictating) {
            // the same places as the mic and settings, so nothing moves when dictation starts
            place(StripAction.DICT_DONE, right - 2 * bw)
            place(StripAction.DICT_CANCEL, right - 3 * bw)
        } else {
            place(StripAction.SETTINGS, right - 2 * bw)
            place(StripAction.MIC, right - 3 * bw)
        }
        rightGroupLeft = right - 3 * bw
        leftPill.set(0f, 0f, leftGroupRight, stripH)
        rightPill.set(rightGroupLeft, 0f, w, stripH)
        layoutCenterPill()
    }

    /** What the middle of the toolbar shows: 1 dictation, 2 a notice, 3 suggestions, 4 the setup hint, 0 nothing. */
    private fun centerContent(): Int = when {
        micState == MicState.LISTENING || micState == MicState.WORKING || dictText != null -> 1
        notice != null -> 2
        suggestions.isNotEmpty() -> 3
        !calibrated -> 4
        else -> 0
    }

    /** The folded (full-width) keyboard's band, when the middle of the toolbar follows its curve. */
    private fun curvedBand(): TopBand? = if (!flat && mode != Mode.SPLIT) bands[0] else null

    /** Split: the dictation bar's curved middle line (null when the bar is straight or folded). */
    private fun splitDictLine(): DictBridge? = if (!flat && mode == Mode.SPLIT) dictLine else null

    /** Whether the split keyboard should join its halves under the dictation bar right now. */
    private fun bridgeWanted(): Boolean =
        mode == Mode.SPLIT && !flat && backdrop == "pads" && dictLine != null && centerContent() == 1

    /** Half the dictation bar's height. */
    private fun dictRadius(): Float = (stripH - dp(6f)) / 2 - dp(2f)

    /** Middle of the dictation bar at x when it follows a curve (folded band or split line), else null. */
    private fun dictMid(x: Float): Float? = curvedBand()?.centerY(x) ?: splitDictLine()?.midAt(x)

    /** On the dictation bar: within its height of its (possibly curved) middle line, between its ends. */
    private fun onDictBar(x: Float, y: Float): Boolean {
        val r = centerPill
        if (r.isEmpty || x < r.left || x > r.right) return false
        val m = dictMid(x) ?: return r.contains(x, y)
        return abs(y - m) <= (stripH - dp(6f)) / 2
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
        val curved = curvedBand()
        val cy = when {
            flat || bands.isEmpty() -> flatStripBottom - bandH / 2
            curved != null -> curved.centerY((l + r) / 2)
            else -> highestRowCenter(l, r)
        }
        when (centerContent()) {
            0 -> centerPill.setEmpty()
            3 -> {
                text.textSize = dp(16f)
                val padX = dp(18f)
                val widths = suggestions.map { min(text.measureText(it) + 2 * padX, (r - l) / 3f) }
                val total = widths.sum()
                var x = max(l, (l + r) / 2 - min(total, r - l) / 2)
                centerPill.set(x, cy - bandH / 2, min(r, x + total), cy + bandH / 2)
                for (wd in widths) {
                    // folded: each suggestion sits in the band where it is, following the curve
                    val y = curved?.centerY(x + wd / 2) ?: cy
                    val cell = RectF(x, y - bandH / 2, x + wd, y + bandH / 2)
                    suggestionRects.add(cell)
                    centerPill.union(cell)
                    x += wd
                }
            }
            else -> {
                val line = if (centerContent() == 1) splitDictLine() else null
                if (line != null) {
                    // split dictation: the bar follows the curve across the valley; this is its
                    // bounding box (taps are matched against the curve itself, see onDictBar)
                    var top = Float.MAX_VALUE
                    var bottom = -Float.MAX_VALUE
                    var x = l
                    while (x <= r) {
                        val m = line.midAt(x)
                        top = min(top, m - bandH / 2)
                        bottom = max(bottom, m + bandH / 2)
                        x += dp(4f)
                    }
                    centerPill.set(l, top, r, bottom)
                } else if (curved == null) {
                    centerPill.set(l, cy - bandH / 2, r, cy + bandH / 2)
                } else {
                    // the stretch of the band between the button groups
                    var top = Float.MAX_VALUE
                    var bottom = -Float.MAX_VALUE
                    var x = l
                    while (x <= r) {
                        top = min(top, curved.rowTop(x))
                        bottom = max(bottom, curved.rowTop(x) + bandH)
                        x += dp(4f)
                    }
                    centerPill.set(l, top, r, bottom)
                }
            }
        }
    }

    /**
     * Middle of the toolbar row for something bridging the valley of the split keyboard: the
     * highest point of the bands between l and r, so it never dips onto the keys.
     */
    private fun highestRowCenter(l: Float, r: Float): Float {
        var best = Float.MAX_VALUE
        var x = l
        while (x <= r) {
            for (b in bands.values) if (x >= b.xa && x <= b.xb) best = min(best, b.centerY(x))
            x += dp(4f)
        }
        if (best == Float.MAX_VALUE) best = bands.values.minOf { it.centerY((l + r) / 2) }
        return best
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
     * The smooth-curve wedge for one split half (view px, y-down), or null when
     * there is nothing to wedge (no band, no inner keys). Since Build 19 the half's
     * background is exactly this wedge (see rebuildShape). The anchors
     * are the touch point (where the keyboard's top edge meets the screen edge),
     * the corner button's valley-side top corner (clipboard left, mic right),
     * one valley-side top corner per row from the inner keys, and a bottom point
     * below the space key at the view's bottom edge. PadArc fits one superellipse
     * (exponent 3) that clears them by 2.5dp — Garrett's "five to nine pixels"
     * midpoint on the Fold 8 — without passing through them, so the half's edge
     * is one smooth line, not a shape following the keys. The wedge follows the
     * layout: any layout change moves the anchors, so the curve moves with it.
     * Skipped while dictating if the corner button is hidden; the fit works
     * without the button anchor.
     */
    private fun buildPadArcWedge(g: Int): FloatArray? {
        val band = bands[g] ?: return null
        val right = g == 1
        val outerX = if (right) width.toFloat() else 0f
        val ax = ArrayList<Double>()
        val ay = ArrayList<Double>()
        ax.add(outerX.toDouble()); ay.add(band.edgeY(outerX).toDouble())
        // where the corner button sits when not dictating, so the half keeps its shape when the
        // toolbar changes for dictation (the clipboard button is hidden meanwhile)
        val button = cornerAnchor[g] ?: if (right) {
            stripRects[StripAction.MIC] ?: stripRects[StripAction.DICT_CANCEL] ?: stripRects[StripAction.SETTINGS]
        } else {
            stripRects[StripAction.CLIPBOARD] ?: stripRects[StripAction.MODE]
        }
        button?.let { r ->
            ax.add(if (right) r.left.toDouble() else r.right.toDouble())
            ay.add(r.top.toDouble())
        }
        // One inner-key valley-side top corner per row, top row first.
        val inner = keys.filter { it.group == g }.groupBy { it.row }.values.mapNotNull { row ->
            if (right) row.minByOrNull { it.cx } else row.maxByOrNull { it.cx }
        }.sortedBy { it.row }
        if (inner.isEmpty()) return null
        for (k in inner) {
            val geoEntry = k.geo
            val tile = k.tile
            if (useTiles && tile != null && tile.size >= 6) {
                // tiles are drawn (bigger than the caps): the tile's valley-most vertex in its
                // upper half, so the curve clears what is actually on screen
                var cy = 0f
                for (i in 1 until tile.size step 2) cy += tile[i]
                cy /= tile.size / 2
                var bx = Float.NaN
                var by = Float.NaN
                for (i in 0 until tile.size step 2) {
                    if (tile[i + 1] > cy) continue
                    if (bx.isNaN() || (if (right) tile[i] < bx else tile[i] > bx)) {
                        bx = tile[i]; by = tile[i + 1]
                    }
                }
                if (!bx.isNaN()) { ax.add(bx.toDouble()); ay.add(by.toDouble()); continue }
            }
            if (geoEntry != null && geoEntry.capCornersPx.size == 4) {
                // capCornersPx is BL / BR / TR / TL in display px: index 2 is the
                // top-right corner, index 3 the top-left; x needs the loc shift.
                val p = geoEntry.capCornersPx[if (right) 3 else 2]
                ax.add((p.x - loc[0]).toDouble()); ay.add(p.y.toDouble())
            } else if (geoEntry != null && geoEntry.capCornersPx.size > 4) {
                // a key fitted to the typing test's taps: its valley-most point, wherever on its
                // outline that is, so the curve clears all of it
                var best = geoEntry.capCornersPx[0]
                for (p in geoEntry.capCornersPx) if (if (right) p.x < best.x else p.x > best.x) best = p
                ax.add((best.x - loc[0]).toDouble()); ay.add(best.y.toDouble())
            } else {
                val c = k.corners ?: continue
                // k.corners is TL / TR / BR / BL: top-right is indices 2,3,
                // top-left is indices 0,1.
                if (right) { ax.add(c[0].toDouble()); ay.add(c[1].toDouble()) }
                else { ax.add(c[2].toDouble()); ay.add(c[3].toDouble()) }
            }
        }
        if (ax.size < 2) return null
        // Bottom point: below the space key's valley-side edge, at the bottom edge.
        ax.add(ax.last()); ay.add(height.toDouble())
        val wedge = PadArc.wedge(
            right, width.toDouble(), height.toDouble(), outlinePad.toDouble(),
            ax.toDoubleArray(), ay.toDoubleArray(), dp(2.5f).toDouble(),
        ) ?: return null
        return FloatArray(wedge.size) { wedge[it].toFloat() }
    }

    /**
     * Background. Split: a pad per half hugging its keys (item 2), topped by that half's toolbar
     * band, with the valley between left open. Folded / full width: everything below the band,
     * whose top follows the top row. Flat: a plain rounded sheet, or with the baseplate on, one
     * solid plate flush to every edge. Everything else stays transparent.
     */
    private fun rebuildShape() {
        shapeBridgeWanted = bridgeWanted()
        shapeBridge = false
        if (width == 0 || height == 0) {
            shapePath.reset()
            return
        }
        if (flat || keys.isEmpty()) {
            shapePath.reset()
            shapeSig = 0
            if (baseplate && !keysHidden) {
                shapePath.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            } else {
                val r = dp(12f)
                shapePath.addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat() + r), r, r, Path.Direction.CW)
            }
            return
        }
        // Coordinator fix (Build 16 port): Claude's new name collided with the
        // pre-existing `far` (a y-coordinate) in the "flow" path below — same
        // function scope, so kotlinc rejected both declarations. Renamed to
        // `over`: this one is the horizontal/vertical overshoot for the band.
        val over = outlinePad
        if (mode != Mode.SPLIT) {
            shapePath.reset()
            shapeSig = 0
            val b = bands[0]
            if (b != null) {
                shapePath.set(polyPath(b.below(-over, width + over, height + over)))
            } else {
                val r = dp(12f)
                shapePath.addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat() + r), r, r, Path.Direction.CW)
            }
            return
        }
        val geo = geometry
        if (geo != null && backdrop == "pads") {
            val m = geoMatrix()
            val acc = Path()
            val wedges = arrayOfNulls<FloatArray>(2)
            for ((g, src) in listOf(geo.leftPadPathPx, geo.rightPadPathPx).withIndex()) {
                val pad = Path(src)
                pad.transform(m)
                val b = bands[g]
                val wedge = if (b != null) buildPadArcWedge(g) else null
                wedges[g] = wedge
                if (wedge != null) {
                    // Build 19: the half IS the wedge. Its edge is one smooth line: from
                    // the top of the band at the screen edge, along the top of the
                    // keyboard, over and down past the inner keys, back in a little under
                    // the space key, and down to the bottom of the screen through the
                    // nav-bar strip. Build 18 intersected the item-2 pad (which hugs the
                    // inner keys) with the wedge, so the hug's jagged edge still showed
                    // wherever it sat inside the curve, and clipping to b.below() cut the
                    // band's shoulder (which dives onto the pad beside the inner key)
                    // into the top of the curve as a notch. The curve starts at the band's
                    // top edge at the screen edge and stays on or below it, so the strip
                    // above the band stays transparent; the toolbar buttons sit inside.
                    acc.op(polyPath(wedge), Path.Op.UNION)
                } else if (b != null) {
                    // no wedge (no inner keys): the item-2 pad under its band, as before
                    pad.op(polyPath(b.below(-over, width + over, height + over)), Path.Op.INTERSECT)
                    acc.op(pad, Path.Op.UNION)
                    acc.op(polyPath(b.outline(dp(4f))), Path.Op.UNION)
                } else {
                    acc.op(pad, Path.Op.UNION)
                }
            }
            val line = dictLine
            val wl = wedges[0]
            val wr = wedges[1]
            if (shapeBridgeWanted && line != null && wl != null && wr != null) {
                // While the dictation bar shows, a strap of keyboard runs under it from one half to
                // the other, so the bar is part of the keyboard like on the folded one: its top is
                // level with the halves' top edge (just under it at the screen edges), it reaches
                // a little further below the bar, and where it meets a half the corner is rounded
                // off, so the valley under it opens as a soft arch.
                val rad = dictRadius()
                val strap = line.strap(rad + dp(3f), rad + dp(9f))
                acc.op(polyPath(strap), Path.Op.UNION)
                for (w in listOf(wl, wr)) {
                    for (p in DictBridge.fillets(w, strap, dp(24f), 1f, width - 1f)) acc.op(polyPath(p), Path.Op.UNION)
                }
                shapeBridge = true
            }
            shapeSig = 0
            shapePath.set(acc)
            return
        }
        if (backdrop == "pads") {
            rebuildPads()
            for (b in bands.values) shapePath.op(polyPath(b.outline(dp(4f))), Path.Op.UNION)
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
        // the toolbar bands, riding on the top rows and running off the screen edges
        val depth = keys.map { it.h }.sorted().let { if (it.isEmpty()) 0f else 0.9f * it[it.size / 2] }
        for (b in bands.values) polys.add(b.outline(depth))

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

    /** A closed polygon (x, y pairs) as a path. */
    private fun polyPath(p: FloatArray): Path {
        val path = Path()
        if (p.size < 6) return path
        path.moveTo(p[0], p[1])
        var i = 2
        while (i + 1 < p.size) {
            path.lineTo(p[i], p[i + 1])
            i += 2
        }
        path.close()
        return path
    }

    /**
     * Where this view should receive touches (view coordinates). Elsewhere touches go to the app.
     * Everything that can be tapped is included explicitly, whatever is drawn under it: Build 15's
     * corner buttons and most of its dictation bar lay outside the drawn shape, so taps on them
     * went straight through to the app.
     */
    fun touchRegion(): Region {
        val clip = Region(0, 0, max(1, width), max(1, height))
        if (flat) return clip
        val r = Region()
        r.setPath(shapePath, clip)
        fun add(rf: RectF) {
            if (!rf.isEmpty) {
                r.op(Rect(rf.left.toInt() - 1, rf.top.toInt() - 1, rf.right.toInt() + 1, rf.bottom.toInt() + 1), Region.Op.UNION)
            }
        }
        for (rf in stripRects.values) add(rf)
        for (rf in sideButtons.values) add(rf)
        // the joined dictation bar is inside the shape already; its bounding box would also catch
        // taps on the app above and below the curve
        if (centerContent() != 0 && !(centerContent() == 1 && shapeBridge)) add(centerPill)
        return r
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        val t = theme
        shapePaint.color = t.panel
        canvas.drawPath(shapePath, shapePaint)
        drawStrip(canvas, t)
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
        val curved = curvedBand()
        if (content == 1) {
            drawDictation(c, t)
            return
        }
        if (!flat && curved == null) {
            // split: the pill bridges the valley between the pads, only while it has something to say
            paint.style = Paint.Style.FILL
            paint.color = t.panel
            val pr = centerPill.height() / 2
            c.drawRoundRect(centerPill, pr, pr, paint)
        }
        text.typeface = Typeface.DEFAULT
        val cx = centerPill.centerX()
        val cy = curved?.centerY(cx) ?: centerPill.centerY()
        when (content) {
            2 -> {
                text.color = t.accent
                text.textSize = dp(14f)
                c.drawText(ellipsize(notice ?: "", centerPill.width() - dp(24f)), cx, cy + centredBaseline(), text)
            }
            3 -> {
                text.textSize = dp(16f)
                for (i in suggestions.indices) {
                    if (i >= suggestionRects.size) break
                    val r = suggestionRects[i]
                    text.color = t.text
                    text.typeface = if (i == suggestionBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    c.drawText(ellipsize(suggestions[i], r.width() - dp(12f)), r.centerX(), r.centerY() + centredBaseline(), text)
                    if (i > 0) {
                        paint.style = Paint.Style.FILL
                        paint.color = t.divider
                        c.drawRect(r.left - dp(0.5f), r.centerY() - dp(9f), r.left + dp(0.5f), r.centerY() + dp(9f), paint)
                    }
                }
                text.typeface = Typeface.DEFAULT
            }
            4 -> {
                text.color = t.textDim
                text.textSize = dp(13.5f)
                c.drawText(ellipsize("Tap to fit Crescent to your thumbs", centerPill.width() - dp(20f)), cx, cy + centredBaseline(), text)
            }
        }
    }

    /**
     * The dictation bar, shown only while dictation runs: across the top between the button
     * groups (on the split keyboard it bridges the valley; folded it is a stretch of the band and
     * follows the curve of the keys). Mic, live waveform, and the words so far — the latest kept.
     * Tapping it finishes, like the ✓ next to it.
     */
    private fun drawDictation(c: Canvas, t: KbTheme) {
        val r = centerPill
        val bandH = stripH - dp(6f)
        val rad = dictRadius()
        val x0 = r.left + rad
        val x1 = max(x0, r.right - rad)
        // folded: the band's curve; split: one curve across the valley; else a straight bar
        val curved = dictMid(r.centerX()) != null
        fun midY(x: Float): Float = dictMid(x) ?: r.centerY()
        val bar = Path()
        val step = dp(4f)
        bar.moveTo(x0, midY(x0) - rad)
        var x = x0
        while (x < x1) {
            x = min(x + step, x1)
            bar.lineTo(x, midY(x) - rad)
        }
        rect.set(x1 - rad, midY(x1) - rad, x1 + rad, midY(x1) + rad)
        bar.arcTo(rect, -90f, 180f)
        x = x1
        while (x > x0) {
            x = max(x - step, x0)
            bar.lineTo(x, midY(x) + rad)
        }
        rect.set(x0 - rad, midY(x0) - rad, x0 + rad, midY(x0) + rad)
        bar.arcTo(rect, 90f, 180f)
        bar.close()
        paint.style = Paint.Style.FILL
        paint.color = t.popup
        c.drawPath(bar, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.5f)
        paint.color = if (micState == MicState.LISTENING) t.accent else t.divider
        c.drawPath(bar, paint)
        paint.style = Paint.Style.FILL

        icon.color = t.accent
        Icons.mic(c, x0 + dp(4f), midY(x0 + dp(4f)), bandH * 0.44f, icon, false)
        icon.color = t.text
        // the level now shows as the wave over the top of the keyboard (drawWave), so the words
        // start right after the mic
        val tx = x0 + dp(22f)
        val avail = x1 + rad - dp(14f) - tx
        drawWave(c, t, rad)
        if (avail <= dp(12f)) return
        text.color = t.text
        text.textSize = dp(14.5f)
        text.typeface = Typeface.DEFAULT
        text.textAlign = Paint.Align.LEFT
        val words = ellipsizeStart(dictText ?: "", avail)
        if (curved) {
            // the words follow the curve too
            val line = Path()
            line.moveTo(tx, midY(tx))
            var lx = tx
            while (lx < tx + avail) {
                lx = min(lx + step, tx + avail)
                line.lineTo(lx, midY(lx))
            }
            c.drawTextOnPath(words, line, 0f, centredBaseline(), text)
        } else {
            c.drawText(words, tx, r.centerY() + centredBaseline(), text)
        }
        text.textAlign = Paint.Align.CENTER
    }

    /**
     * The dictation wave (Garrett, Dec 9: "some kind of animation that has this wave bar, maybe
     * draw in like this over top, and then the bar moves as like a waveform as text moves"):
     * an accent line along the top edge of the keyboard, edge to edge (on the split keyboard it
     * follows the bar's curve across the valley). When listening starts it draws itself in from
     * the left; then it moves as a waveform: the newest sound enters at the mic end and flows
     * along it, louder speech makes taller waves, and it keeps a gentle ripple in silence. While
     * the words are being worked out it calms to a slow shimmer. Redraws itself every frame while
     * dictation is on.
     */
    private fun drawWave(c: Canvas, t: KbTheme, rad: Float) {
        val listening = micState == MicState.LISTENING
        val working = micState == MicState.WORKING
        if (!listening && !working) return
        val w = width.toFloat()
        if (w <= 0f) return
        val now = SystemClock.uptimeMillis()
        // draw-in: eased from the left over half a second
        val p = ((now - waveStart) / 520f).coerceIn(0f, 1f)
        val drawn = w * (1f - (1f - p) * (1f - p) * (1f - p))
        // the top edge of the keyboard under the bar
        val line = splitDictLine()
        val band = curvedBand()
        fun baseY(x: Float): Float = when {
            line != null -> line.midAt(x) - rad - dp(3f)
            band != null -> band.edgeY(x)
            else -> centerPill.top - dp(3f)
        }
        val secs = now / 1000f
        val wavelength = dp(64f)
        val k = (2 * Math.PI / wavelength).toFloat()
        val n = waveLevels.size
        val step = dp(3f)
        wavePath.reset()
        var x = 0f
        var first = true
        while (x <= drawn) {
            // the level that reached this point: newest at the left, flowing right (~2.4 s across)
            val age = (x / w) * (n - 1)
            val i0 = age.toInt().coerceIn(0, n - 1)
            val i1 = (i0 + 1).coerceAtMost(n - 1)
            val f = age - i0
            val l0 = waveLevels[(waveHead - 1 - i0 + n * 4) % n]
            val l1 = waveLevels[(waveHead - 1 - i1 + n * 4) % n]
            val lvl = if (listening) l0 + (l1 - l0) * f else 0f
            // calm ends: the wave fades in from the screen edges
            val edge = dp(28f)
            val taper = min(1f, min(x / edge, (w - x) / edge)).coerceAtLeast(0f)
            val amp = (dp(1.3f) + lvl * dp(7.5f)) * taper * (if (working) 0.8f else 1f)
            val speed = if (working) 1.2f else 3.2f + lvl * 4f
            val phase = k * x - secs * speed
            val y = baseY(x) - amp * (0.75f * kotlin.math.sin(phase) + 0.25f * kotlin.math.sin(1.9f * phase + 1.1f + secs * 1.3f))
            if (first) {
                wavePath.moveTo(x, y)
                first = false
            } else {
                wavePath.lineTo(x, y)
            }
            x += step
        }
        val alpha = if (working) 0.55f else 1f
        // a soft glow under a crisp line
        wavePaint.color = t.accent
        wavePaint.alpha = (0.18f * alpha * 255).toInt()
        wavePaint.strokeWidth = dp(6f)
        c.drawPath(wavePath, wavePaint)
        wavePaint.alpha = (alpha * 255).toInt()
        wavePaint.strokeWidth = dp(2.2f)
        c.drawPath(wavePath, wavePaint)
        postInvalidateOnAnimation()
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
        for ((a, r) in sideButtons) if (r.contains(x, y)) return Pair(a, 0)
        for ((a, r) in stripRects) if (r.contains(x, y)) return Pair(a, 0)
        when (centerContent()) {
            // tapping the dictation bar finishes, like the ✓ next to it
            1 -> if (onDictBar(x, y)) return Pair(StripAction.DICT_DONE, 0)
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
