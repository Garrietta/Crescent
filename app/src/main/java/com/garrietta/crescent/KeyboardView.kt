package com.garrietta.crescent

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import com.garrietta.crescent.core.KeyFit
import com.garrietta.crescent.core.LetterModel
import com.garrietta.crescent.core.PadArc
import com.garrietta.crescent.core.TopBand
import com.garrietta.crescent.core.TouchDecoder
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
 * - One shared [KeyGeometry] per layout (built when the IME supplies reach arcs)
 *   is the single source for keycaps or tiles, label anchors and the split pads.
 *   Key shapes rotate with their row; glyphs stay upright.
 * - The background hugs the keys; everything else is transparent and lets
 *   touches through (see [touchRegion]). The toolbar row sits at the top of the
 *   keyboard; dictation draws a level wave across it.
 * - Taps go through [TouchDecoder]: deep inside a key they type it, nearer a
 *   border they weigh where this person really hits each letter against which
 *   letter fits the word being typed.
 */
private const val LANGUAGE_WEIGHT = 0.6
/** How long a key takes to ease back to its resting colour after it's let go. */
private const val RELEASE_FADE_MS = 140L
/** How much of a key's learned tap offset moves where swipes aim for it. */
private const val SWIPE_AIM_SHARE = 0.5f
/** Voice levels kept for the dictation wave (several seconds at ~30 a second). */
private const val WAVE_RING = 256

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
        /** Log-probability of each next letter (NextLetter order) given the word so far, or null. */
        fun letterPrior(): DoubleArray?
        /** A finger swiped across the letters: [path] in view px, [keys] letter -> key centre. */
        fun onSwipe(path: FloatArray, keys: Map<Char, FloatArray>, keyW: Float)
        /** Laying out, drawing or a touch failed ([where]); the view carried on instead of crashing. */
        fun onViewFailure(where: String, e: Throwable) {}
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
        /** Shared-geometry entry for this key; null when no KeyGeometry was built. */
        var geo: KeyGeometry.KeyEntry? = null
        /** Room around the label inside a fitted keycap, px (NaN: an ordinary key). */
        var labelRoom = Float.NaN
        /** Press state seen by the last frame, and when the key was let go (for the release fade). */
        var wasPressed = false
        var releasedAt = 0L
        /** KeyShape outline in view px, for drawing the shape without rotating the canvas. */
        var outlineView: Path? = null
        /** Upper-case label, made once (not per frame) for shift. */
        val upperLabel: String = if (cap.label.length == 1) cap.label.uppercase() else cap.label

        // ---- Pebble (visual only: hit-testing never reads these)
        /** What is drawn for this key, view px: the Pebble keycap cut from its tile, the tile, a fitted outline or a rounded cap. */
        var body: Path? = null
        /** [body] pulled in by 1dp, for the top bevel and the pressed inner shadow (null: use [body]). */
        var inner: Path? = null
        /** A rotated rounded-rectangle cap still to be sized by the gap guard (see finishCaps). */
        var pebbleCap: PebbleGap.Cap? = null
        /** Whether the gap round this key can hold a drop shadow (keycaps yes, hairline tiles no). */
        var castsShadow = true
        /** Top and bottom of [body] (gradient stops). */
        var bodyTop = 0f
        var bodyBottom = 0f
        /** Cached shaders, built on a layout or theme change, never while drawing. */
        var fillShader: Shader? = null
        var fadeShader: Shader? = null
        var flatFill = 0
        /** How pressed the key looks this frame: 1 held, easing to 0 over the release fade. */
        var down = 0f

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

    /** A new theme only: fresh colours and shaders, no geometry rebuild. */
    fun applyTheme(theme: KbTheme) {
        if (theme == this.theme) return
        this.theme = theme
        ensurePebble()
        invalidate()
    }

    var shift = ShiftState.OFF
        set(v) { field = v; invalidate() }
    var enterLabel = "↵"
        set(v) { field = v; invalidate() }
    var micState = MicState.IDLE
        set(v) {
            // the wave over the top draws itself in each time listening starts
            if (v == MicState.LISTENING && field != MicState.LISTENING) {
                waveStart = SystemClock.uptimeMillis()
                waveRing.fill(0f)
                waveSerial = 0L
                waveGain = 1f
                waveFloor = 0f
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
    /** Keys as tiles that fill the space (true) or as separate keycaps (false). */
    var tileKeys = true
        set(v) { if (field != v) { field = v; rebuild(); invalidate() } }
    /** Keycaps drawn as the freeform shapes fitted to the taps, instead of tidy keycaps. */
    var freeform = false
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
    /** Taps near a border go to the letter that fits the word being typed. */
    var smartTouch = true
    /** Every key as the touch decoder sees it (learned aim and spread included), rebuilt with the layout. */
    private var decoderKeys: Array<TouchDecoder.Key> = emptyArray()
    private val decoderIndex = HashMap<String, Int>()
    /** Fresher learned aim than the last layout push carried, per slot (see [setTouchModels]). */
    private var touchModels: Map<String, DoubleArray> = emptyMap()
    var lettersPage = true
    /** One solid plate flush to every edge; off, the app shows between the pads. */
    var baseplate = Prefs(context).baseplate
        set(v) { if (field != v) { field = v; rebuild(); invalidate() } }
    /** Older name for tiles; either switch selects them. */
    var trapezoidShape = Prefs(context).trapezoidShape
        set(v) { if (field != v) { field = v; rebuild(); invalidate() } }
    /** Tiles that fill the space (with hairline gaps). */
    private val tileStyle get() = tileKeys || trapezoidShape
    /**
     * Keys drawn from the tiles: tiles themselves, or tidy keycaps cut from them (the tiles
     * follow the fit, so tidy keycaps take each key's fitted size and place in neat rows).
     * Only freeform keycaps are drawn from their own outlines.
     */
    private val useTiles get() = tileStyle || !freeform
    /** Letter size shared by every key, so labels line up whatever each key's size. */
    private var labelBase = 0f

    // strip content
    private var suggestions: List<String> = emptyList()
    private var suggestionBold = -1
    private var notice: String? = null
    private var dictText: String? = null
    private var level = 0f
    private val levels = FloatArray(16)
    private var levelHead = 0
    /** Dictation wave: when it started drawing in. */
    private var waveStart = 0L
    /** Recent voice levels, one per sample (ring); [waveSerial] counts them, so the newest is at waveSerial. */
    private val waveRing = FloatArray(WAVE_RING)
    private var waveSerial = 0L
    /** When the newest level arrived, and the usual time between levels (ms), for smooth scrolling. */
    private var waveLastAt = 0L
    private var wavePeriod = 40f
    /** Shown height per unit of level: eases toward making the loudest visible point fill the space. */
    private var waveGain = 1f
    private var waveFloor = 0f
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
    /** The flat keyboard's key tops (it has no bands); the dictation space ends on them. */
    private var keyTops: TopBand? = null
    /** Split: x where each half's top row ends on the valley side (left half: right edge, right: left). */
    private val rowEnd = FloatArray(2)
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
    /**
     * The toolbar row: every button, the suggestions and the dictation words sit in one straight
     * row just under the top of the keyboard (Garrett, Dec 9: "top of keyboard background
     * justified, with a very small vertical offset"), not along the curve of the keys.
     */
    private val topRowCy: Float get() = dp(4f) + (stripH - dp(6f)) / 2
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

    /** Reach arcs for this layout (ErgoEngine.reachArcs); without them the view uses
     *  its fallback pads and tile hit-testing. */
    private var reachArcs: ReachArcs? = null
    /** Shared geometry snapshot, built once per layout. */
    private var geometry: KeyGeometry? = null
    private var geometryPlaced: Array<Placed>? = null
    private var geometryTiles: com.garrietta.crescent.core.KeyCells.Result? = null
    private var geometryArcs: ReachArcs? = null
    private var geometryW = 0
    private var geometryH = 0
    private var geometryGap = Float.NaN
    private var geometryFitted: KeyFit.Result? = null
    private var geometryTileMode = false
    /** Key shapes fitted to the typing test's taps (keycap mode only); null when there are none. */
    private var fitted: KeyFit.Result? = null
    private var rebuildFitted: KeyFit.Result? = null
    /** Inputs of the last rebuild, to skip identical rebuilds: identity for objects
     *  (a new layout array or caps map always rebuilds), value for scalars. */
    private var rebuildPlaced: Array<Placed>? = null
    private var rebuildCaps: Map<String, KeyCap>? = null
    private var rebuildHitOffsets: Map<String, DoubleArray>? = null
    private var rebuildTiles: com.garrietta.crescent.core.KeyCells.Result? = null
    private var rebuildArcs: ReachArcs? = null
    private var rebuildDisplay: DisplayMm? = null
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
    private var rebuildFreeform = false
    private var rebuildTrapezoid = false
    private var rebuildBackdrop: String? = null
    private var rebuildNavInset = 0
    private val keysBySlot = HashMap<String, RKey>()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    /** One uniform hairline stroke (round joins) on every drawn key. */
    private val keyStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    // ---- Pebble paints and caches. Built on a layout or theme change, never in onDraw: no
    // per-key shadow layers, blur filters or clip paths, and no allocations while drawing.
    /** Drop shadow: the key's own outline offset down-right (dy <= 2dp incl. the soft edge, so it stays in the gap). */
    private val shadowDx = dp(0.5f)
    private val shadowDy = dp(1.25f)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    /** ... and a 1dp stroke round it at half strength, so the shadow's edge is soft. */
    private val shadowSoftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        strokeJoin = Paint.Join.ROUND
    }
    /** Top bevel (raised) and inner top shadow (pressed): a stroke just inside the outline that fades out down the key. */
    private val bevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private var bevelFilter: PorterDuffColorFilter? = null
    private var searchBevelFilter: PorterDuffColorFilter? = null
    private var shiftBevelFilter: PorterDuffColorFilter? = null
    private var innerFilter: PorterDuffColorFilter? = null
    /** The theme and key set the cached shaders were built for. */
    private var pebbleTheme: KbTheme? = null
    private var pebbleGen = -1
    private var keysGen = 0
    private val boundsTmp = RectF()
    private val medium: Typeface = Typeface.create(Typeface.DEFAULT, 500, false)
    private val regular: Typeface = Typeface.create(Typeface.DEFAULT, 400, false)
    private fun sp(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private val spLegend = sp(20f)
    private val spLegendLong = sp(15f)
    private val spHint = sp(9f)
    private val spSpace = sp(12f)
    private val spFn = sp(14f)
    private val spSuggestion = sp(14f)
    private val spSuggestionPill = sp(14.5f)
    private val iconStroke = dp(1.75f)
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
        touchModels = emptyMap()
        this.display = display
        this.topEdgeMm = topEdgeMm
        this.assumedGapMm = gapMm
        this.mode = mode
        this.theme = theme
        this.calibrated = calibrated
        this.reachArcs = reachArcs
        failureReported = false
        cancelAllPointers()
        requestLayout()
        rebuild()
        ensurePebble()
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
        val now = SystemClock.uptimeMillis()
        if (waveSerial > 0) wavePeriod = 0.9f * wavePeriod + 0.1f * (now - waveLastAt).coerceIn(8L, 200L).toFloat()
        waveSerial++
        waveRing[(waveSerial % WAVE_RING).toInt()] = lvl.coerceIn(0f, 1f)
        waveLastAt = now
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
        // Split edge-to-edge: run to the screen bottom so the pads draw
        // under the nav bar. Keys do not move: the measured height grows by
        // the inset while the bottom gap (assumedGapMm) shrinks by the same.
        val h = (stripH + padTop + max(dp(120f), keysH) +
            if (edgeToEdgeNav) navInsetPx.toFloat() else 0f).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        try {
            rebuild()
        } catch (e: Throwable) {
            failed("laying out", e)
        }
        post { reportGeometry() }
    }

    /** Set after a failure is reported, so one broken frame doesn't report itself 60 times a second. */
    private var failureReported = false

    private fun failed(where: String, e: Throwable) {
        if (failureReported) return
        failureReported = true
        try { listener.onViewFailure(where, e) } catch (_: Throwable) {}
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
        // Opening the keyboard asks for a rebuild 2-3 times with the same inputs. Everything
        // built here is a pure function of the inputs below, so skip when none changed.
        // (keys must be non-empty: the first build after a clear always runs)
        // The theme is not an input: colours live in cached shaders (ensurePebble), so a theme
        // change never rebuilds the geometry.
        if (keys.isNotEmpty() && placed === rebuildPlaced && caps === rebuildCaps &&
            hitOffsets === rebuildHitOffsets && tilesMm === rebuildTiles &&
            reachArcs === rebuildArcs && d === rebuildDisplay &&
            topEdgeMm == rebuildTopEdge &&
            assumedGapMm == rebuildGap && mode == rebuildMode &&
            calibrated == rebuildCalibrated && width == rebuildW && height == rebuildH &&
            loc.contentEquals(rebuildLoc) && micState == rebuildMic &&
            shaped == rebuildShaped && keysHidden == rebuildKeysHidden &&
            baseplate == rebuildBaseplate && tileKeys == rebuildTileKeys && freeform == rebuildFreeform &&
            trapezoidShape == rebuildTrapezoid && backdrop == rebuildBackdrop &&
            navInsetPx == rebuildNavInset && fitted === rebuildFitted) return
        rebuildPlaced = placed
        rebuildCaps = caps
        rebuildHitOffsets = hitOffsets
        rebuildTiles = tilesMm
        rebuildArcs = reachArcs
        rebuildDisplay = d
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
        rebuildFreeform = freeform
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
        val sizes = keys.filter { it.cap.kind == KeyKind.CHAR && it.cap.label.length == 1 }.map { min(it.h * 0.84f, it.w * 0.95f) }.sorted()
        labelBase = if (sizes.isEmpty()) 0f else sizes[sizes.size / 2]
        buildDecoder()
        refreshGeometry()
        buildTiles(d)
        buildBands()
        layoutStrip()
        layoutSideButtons()
        rebuildShape()
        finishBodies()
        ensurePebble()
    }

    /** The touch decoder's view of every key: drawn centre and size plus where this person really hits it. */
    private fun buildDecoder() {
        val list = ArrayList<TouchDecoder.Key>(placed.size)
        decoderIndex.clear()
        for (q in placed) {
            val cap = caps[q.slot] ?: continue
            val label = cap.label
            val ch = if (cap.kind == KeyKind.CHAR && label.length == 1 && (label[0].isLetter() || label[0] == '\'')) label[0].lowercaseChar() else '\u0000'
            decoderIndex[q.slot] = list.size
            list.add(TouchDecoder.Key(q.slot, ch, q.x, q.y, q.rot, q.w / 2, q.h / 2, touchModels[q.slot] ?: hitOffsets[q.slot]))
        }
        decoderKeys = list.toTypedArray()
    }

    /** New learned aim for some keys, applied to the next tap without rebuilding the layout. */
    fun setTouchModels(models: Map<String, DoubleArray>) {
        touchModels = models
        buildDecoder()
    }

    /**
     * Builds (or reuses) the shared [KeyGeometry] for the current layout. The toolbar
     * height is the measured strip height in mm; [assumedGapMm] is the y-offset.
     * Without reach arcs there is no geometry and the fallback paths are used.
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
        // freeform: the fitted outlines are the keys; tidy keycaps: only the fitted hit cells
        // are used (taps still go where the fit says); tiles: neither
        val fit = if (tileStyle) null else fitted
        if (geometry != null && placed === geometryPlaced && tilesMm === geometryTiles && arcs === geometryArcs &&
            width == geometryW && height == geometryH && assumedGapMm == geometryGap && fit === geometryFitted &&
            useTiles == geometryTileMode) return
        val d = display ?: return
        geometry = KeyGeometry.build(
            placed, tilesMm, arcs, d.pxPerMmX, d.pxPerMmY,
            width.toFloat(), height.toFloat(),
            (stripH / d.pxPerMmY).toDouble(), assumedGapMm.toDouble(),
            fit,
            useTiles,
            !useTiles,
        )
        geometryFitted = fit
        geometryTileMode = useTiles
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
            // tiles keep a hairline gap; tidy keycaps are Pebble keycaps: pulled in from their tile
            // by at least 2.5dp on every side (3dp on keys turned along an arc), so neighbours are
            // >= 5dp apart and a key's shadow stays inside its own half of the gap; 15dp corners
            // (16dp on the space bar), which KeyShape caps at 40% of the shorter adjacent edge
            val inset = if (tileStyle) dp(1.5f) else pebbleInset(k)
            val radius = if (tileStyle) min(dp(7f), k.h * 0.18f) else pebbleRadius(k)
            k.pebbleCap = null
            k.castsShadow = !tileStyle
            k.inner = null
            if (corners != null && KeyShape.build(t, corners, inset, radius, p)) {
                // view-coordinates copy, for drawing without rotating the canvas
                k.outlineView = Path(p)
                k.body = k.outlineView
                // the same keycap 1dp further in: the bevel / inner shadow stroke runs along it
                val inner = Path()
                if (KeyShape.build(t, corners, inset + dp(1f), max(0f, radius - dp(1f)), inner)) k.inner = inner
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
                val fallback = fallbackTilePath(t, corners, radius)
                k.outlineView = Path(fallback)
                k.body = k.outlineView
                p.set(fallback)
                val m = Matrix()
                m.setRotate(-k.rotDeg)
                m.preTranslate(-k.labelX, -k.labelY)
                p.transform(m)
            }
        }
        finishCaps()
    }

    /**
     * Pebble keycap inset from the key's cell: at least 2.5dp (3dp on a key turned along an arc),
     * and never less than the geometry's own keycap gap, so the drawn cap always stays inside the
     * cap the hit test uses.
     */
    private fun pebbleInset(k: RKey): Float =
        max(min(dp(3f), k.h * 0.06f), if (abs(k.rotDeg) > 0.5f) dp(3f) else dp(2.5f))

    private fun pebbleRadius(k: RKey): Float = if (k.cap.kind == KeyKind.SPACE) dp(16f) else dp(15f)

    /**
     * Sizes the rounded-rectangle Pebble caps (freeform keys without a fitted outline, keys
     * without a tile) together: the gap guard shrinks any caps that pinch closer than 5dp where
     * the rows curve, then each cap's outline is made in view px. Visual only.
     */
    private fun finishCaps() {
        val list = keys.filter { it.pebbleCap != null }
        if (list.isEmpty()) return
        PebbleGap.enforce(list.map { it.pebbleCap!! }, dp(5f))
        val m = Matrix()
        for (k in list) {
            val pc = k.pebbleCap ?: continue
            val body = Path()
            body.addRoundRect(RectF(-pc.hw, -pc.hh, pc.hw, pc.hh), pc.r, pc.r, Path.Direction.CW)
            val inner = Path()
            val i = dp(1f)
            val ir = max(0f, pc.r - i)
            inner.addRoundRect(RectF(-pc.hw + i, -pc.hh + i, pc.hw - i, pc.hh - i), ir, ir, Path.Direction.CW)
            m.setRotate(k.rotDeg)
            m.postTranslate(k.cx, k.cy)
            body.transform(m)
            inner.transform(m)
            k.body = body
            k.inner = inner
        }
    }

    /** Bounds and the bevel fade of every key's drawn body; the colours follow in [ensurePebble]. */
    private fun finishBodies() {
        for (k in keys) {
            val body = k.body ?: continue
            body.computeBounds(boundsTmp, true)
            k.bodyTop = boundsTmp.top
            k.bodyBottom = max(boundsTmp.bottom, boundsTmp.top + 1f)
            // the bevel (or pressed inner shadow) covers the top edge and the top corners, fading
            // out by the time the corners have turned down the sides
            val fadeLen = min((k.bodyBottom - k.bodyTop) * 0.42f, dp(16f)).coerceAtLeast(dp(4f))
            k.fadeShader = LinearGradient(0f, k.bodyTop, 0f, k.bodyTop + fadeLen,
                0xFFFFFFFF.toInt(), 0x00FFFFFF, Shader.TileMode.CLAMP)
        }
        keysGen++
    }

    /**
     * The theme's paints for the current keys: one vertical gradient per key (concave letters and
     * function keys, the Search key), and the colour filters that tint the shared bevel fade.
     * Runs when the theme or the keys change; a theme change never touches the geometry.
     */
    private fun ensurePebble() {
        val t = theme
        if (pebbleTheme == t && pebbleGen == keysGen) return
        val p = t.pebble
        fun filter(c: Int) = if (c == 0) null else PorterDuffColorFilter(c, PorterDuff.Mode.SRC_IN)
        bevelFilter = filter(p.bevel)
        searchBevelFilter = filter(p.searchBevel)
        shiftBevelFilter = if (p.shiftBevel != 0) filter(p.shiftBevel) else bevelFilter
        innerFilter = filter(p.pressedInner)
        for (k in keys) {
            val top: Int
            val bottom: Int
            when (k.cap.kind) {
                KeyKind.CHAR -> { top = p.letterTop; bottom = p.letterBottom }
                KeyKind.SPACE -> { top = p.spaceTop; bottom = p.spaceBottom }
                KeyKind.ENTER -> { top = p.searchTop; bottom = p.searchBottom }
                else -> { top = p.funcTop; bottom = p.funcBottom }
            }
            k.flatFill = bottom
            k.fillShader = if (top != bottom && k.body != null) {
                LinearGradient(0f, k.bodyTop, 0f, k.bodyBottom, top, bottom, Shader.TileMode.CLAMP)
            } else null
        }
        pebbleTheme = t
        pebbleGen = keysGen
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
            val room = geoEntry.labelRoomMm
            k.labelRoom = if (room.isFinite()) (room * (display?.pxPerMmX ?: 0f)).toFloat() else Float.NaN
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
        // Pebble (drawn only): a fitted keycap keeps its own fitted outline (KeyFit already keeps
        // the keycap gap round it); any other cap becomes a rounded rectangle at the key's angle,
        // pulled in by the Pebble inset and sized with its neighbours in finishCaps()
        k.inner = null
        k.castsShadow = true
        if (geoEntry != null && fitPts != null && fitPts.size > 4) {
            k.pebbleCap = null
            k.body = Path(geoEntry.capPathPx).apply { offset(-loc[0].toFloat(), 0f) }
        } else {
            val pg = pebbleInset(k)
            val phw = max(1f, k.w / 2 - pg)
            val phh = max(1f, k.h / 2 - pg)
            k.body = null
            k.pebbleCap = PebbleGap.Cap(k.cx, k.cy, k.rotDeg, phw, phh, pebbleRadius(k), 0.8f,
                max(1f, phw * 0.7f), max(1f, phh * 0.7f))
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
        keyTops = null
        if (keys.isEmpty() || width == 0) return
        if (flat) {
            keyTops = flatKeyTops()
            return
        }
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
    /**
     * The flat keyboard's top row of keys as a smooth line (no toolbar band is drawn over it):
     * the dictation wave fills the space above it. Gaps between keys are bridged and the steps
     * smoothed, like a band's, so the space follows the arc of the keys.
     */
    private fun flatKeyTops(): TopBand? {
        val topRow = keys.minOf { it.row }
        val row = keys.filter { it.row == topRow }
        val polys = row.mapNotNull { it.shape ?: it.corners }
        if (polys.isEmpty()) return null
        val kw = row.map { it.w }.sorted()[row.size / 2]
        return TopBand.of(polys, -outlinePad, width + outlinePad, dp(3f), 0.35f * kw, 0.6f * kw,
            0f, stripH, 0f, 0f, false, false)
    }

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
            // one straight row, just under the top of the keyboard
            val cy = if (isFlat) flatStripBottom - bandH / 2 else topRowCy
            stripRects[action] = RectF(x0, cy - bandH / 2, x0 + bw, cy + bandH / 2)
        }
        val left = dp(2f)
        // the corner buttons' places whether or not they show (the pad curves clear these)
        place(StripAction.CLIPBOARD, left + bw)
        cornerAnchor[0] = stripRects.remove(StripAction.CLIPBOARD)
        place(StripAction.MIC, w - dp(2f) - 2 * bw)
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
        // no hide button: the system's own hide-keyboard chevron below does the same (Garrett, Dec 10)
        if (dictating) {
            // the same places as the mic and settings, so nothing moves when dictation starts
            place(StripAction.DICT_DONE, right - bw)
            place(StripAction.DICT_CANCEL, right - 2 * bw)
        } else {
            place(StripAction.SETTINGS, right - bw)
            place(StripAction.MIC, right - 2 * bw)
        }
        rightGroupLeft = right - 2 * bw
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


    /**
     * The toolbar space at x: from just under the top of the keyboard to just above the top row
     * of keys (which curves). The dictation wave fills it.
     */
    private fun spaceTop(): Float = dp(5f)

    private fun spaceBottom(x: Float): Float {
        val b = bandAt(x) ?: keyTops ?: return centerPill.bottom
        return max(spaceTop() + dp(12f), b.keyTopAt(x) - dp(5f))
    }

    /** On the dictation space: between its ends, above the keys. */
    private fun onDictBar(x: Float, y: Float): Boolean {
        val r = centerPill
        if (r.isEmpty || x < r.left || x > r.right) return false
        return y >= 0f && y <= spaceBottom(x) + dp(2f)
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
        val cy = if (flat || bands.isEmpty()) flatStripBottom - bandH / 2 else topRowCy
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
                    val cell = RectF(x, cy - bandH / 2, x + wd, cy + bandH / 2)
                    suggestionRects.add(cell)
                    centerPill.union(cell)
                    x += wd
                }
            }
            else -> {
                if (centerContent() == 1 && (bands.isNotEmpty() || keyTops != null)) {
                    // dictation: the whole toolbar space between the button groups, from the top of
                    // the keyboard down to the (curved) top of the keys; the wave fills it
                    var bottom = spaceTop() + dp(12f)
                    var x = l
                    while (x <= r) {
                        bottom = max(bottom, spaceBottom(x))
                        x += dp(4f)
                    }
                    centerPill.set(l, spaceTop(), r, bottom)
                } else {
                    centerPill.set(l, cy - bandH / 2, r, cy + bandH / 2)
                }
            }
        }
    }

    /**
     * Middle of the toolbar row for something bridging the valley of the split keyboard: the
     * highest point of the bands between l and r, so it never dips onto the keys.
     */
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
     * there is nothing to wedge (no band, no inner keys). The half's background is
     * exactly this wedge (see rebuildShape). The anchors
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
        // the half starts at the top of the keyboard (normal keyboard height, Garrett, Dec 9), so
        // an app that paints the space it leaves for the keyboard can't show above the half
        ax.add(outerX.toDouble()); ay.add(0.0)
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
            // the margin between the keys and the half's edge (Garrett, Dec 9: "more of a buffer")
            ax.toDoubleArray(), ay.toDoubleArray(), dp(8f).toDouble(),
        ) ?: return null
        return FloatArray(wedge.size) { wedge[it].toFloat() }
    }

    /**
     * Background. Split: a pad per half hugging its keys, topped by that half's toolbar
     * band, with the valley between left open. Folded / full width: everything below the band,
     * whose top follows the top row. Flat: a plain rounded sheet, or with the baseplate on, one
     * solid plate flush to every edge. Everything else stays transparent.
     */
    private fun rebuildShape() {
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
        // how far shapes overshoot the view so their edges never show
        val over = outlinePad
        if (mode != Mode.SPLIT) {
            shapePath.reset()
            shapeSig = 0
            // the full keyboard's background is flat-topped at the normal keyboard height (Garrett,
            // Dec 9): an app that paints the space it leaves for the keyboard (Messages) can't show
            // through above the curved top row; the toolbar sits in a straight row under the top
            val r = dp(12f)
            shapePath.addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat() + r), r, r, Path.Direction.CW)
            return
        }
        val geo = geometry
        if (geo != null && backdrop == "pads") {
            val m = geoMatrix()
            val acc = Path()
            for ((g, src) in listOf(geo.leftPadPathPx, geo.rightPadPathPx).withIndex()) {
                val pad = Path(src)
                pad.transform(m)
                val b = bands[g]
                val wedge = if (b != null) buildPadArcWedge(g) else null
                if (wedge != null) {
                    // The half is the wedge: one smooth edge from the top of the keyboard
                    // at the screen edge, over and down past the inner keys, back in a
                    // little under the space key, and down to the bottom of the screen.
                    // (Intersecting it with the key-hugging pad brought back that pad's
                    // jagged edge, so the wedge is used alone.)
                    acc.op(polyPath(wedge), Path.Op.UNION)
                } else if (b != null) {
                    // no wedge (no inner keys): the key-hugging pad under its band
                    pad.op(polyPath(b.below(-over, width + over, height + over)), Path.Op.INTERSECT)
                    acc.op(pad, Path.Op.UNION)
                    acc.op(polyPath(b.outline(dp(4f))), Path.Op.UNION)
                } else {
                    acc.op(pad, Path.Op.UNION)
                }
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
     * Everything that can be tapped is included explicitly, whatever is drawn under it, so a
     * button that pokes outside the drawn shape never lets its taps through to the app.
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
        // the dictation space lies inside the keyboard's shape already (on the split keyboard its
        // box would also catch taps on the app in the valley)
        if (centerContent() != 0 && !(centerContent() == 1 && !flat && bands.isNotEmpty())) add(centerPill)
        return r
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        // a drawing error must not take the keyboard down: it is reported and the frame skipped
        val saved = canvas.save()
        try {
            drawAll(canvas)
        } catch (e: Throwable) {
            failed("drawing", e)
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    private fun drawAll(canvas: Canvas) {
        val t = theme
        // normally a no-op: the shaders are rebuilt where the theme or the keys change
        if (pebbleTheme != t || pebbleGen != keysGen) ensurePebble()
        shapePaint.color = t.panel
        canvas.drawPath(shapePath, shapePaint)
        drawStrip(canvas, t)
        if (keysHidden) return
        frameTime = SystemClock.uptimeMillis()
        var fading = false
        for (k in keys) {
            val pressed = isPressed(k)
            if (k.wasPressed && !pressed) k.releasedAt = frameTime
            k.wasPressed = pressed
            // let go: ease back from the pressed look instead of snapping
            val age = frameTime - k.releasedAt
            k.down = when {
                pressed -> 1f
                age in 0 until RELEASE_FADE_MS -> {
                    fading = true
                    val f = age.toFloat() / RELEASE_FADE_MS
                    1f - f * (2 - f)
                }
                else -> 0f
            }
        }
        // every drop shadow first, so no shadow ever lands on a key already drawn
        if (t.pebble.shadow != 0) for (k in keys) drawShadow(canvas, k, t.pebble)
        for (k in keys) drawKey(canvas, k, t)
        if (fading) postInvalidateOnAnimation()
        drawSideButtons(canvas, t)
        for (p in pointers.values) {
            val k = p.key ?: continue
            if (p.swiping) drawTrail(canvas, p, t)
            else if (p.popup != null) drawPopup(canvas, p, t)
            else if (showPopup && k.cap.kind == KeyKind.CHAR && !p.committed) drawPreview(canvas, k, p, t)
        }
    }

    /** Time of the frame being drawn, for the release fade. */
    private var frameTime = 0L

    private fun isPressed(k: RKey): Boolean {
        for (p in pointers.values) if (p.key === k) return true
        return false
    }

    private fun centredBaseline(): Float = -(text.ascent() + text.descent()) / 2

    /**
     * A raised key's shadow: its own outline offset 0.5dp right and 1.25dp down, plus a soft 1dp
     * edge at half strength (2dp down at most, inside the key's half of the >= 5dp gap). Pressed
     * keys are sunken and cast none; hairline tiles have no gap to hold one.
     */
    private fun drawShadow(c: Canvas, k: RKey, p: PebblePalette) {
        val body = k.body ?: return
        if (!k.castsShadow || k.down >= 1f) return
        val rest = 1f - k.down
        shadowPaint.color = KbTheme.fade(p.shadow, rest)
        shadowSoftPaint.color = KbTheme.fade(p.shadow, 0.5f * rest)
        c.save()
        c.translate(shadowDx, shadowDy)
        c.drawPath(body, shadowPaint)
        c.drawPath(body, shadowSoftPaint)
        c.restore()
    }

    /**
     * One Pebble key. At rest: the cached concave gradient (or flat state colour), then the top
     * bevel - a stroke just inside the outline, tinted by a colour filter over a cached fade that is
     * opaque at the top edge and gone by the time the corners turn down. Pressed: the lighting
     * inverts - flat, sunken, bevel gone, the same fade tinted as an inner top shadow. Then the
     * hairline outline and the glyph.
     */
    private fun drawKey(c: Canvas, k: RKey, t: KbTheme) {
        val p = t.pebble
        val body = k.body
        if (body != null) {
            val down = k.down
            val rest = 1f - down
            val kind = k.cap.kind
            val capsOn = kind == KeyKind.SHIFT && shift == ShiftState.LOCK
            val shiftOn = kind == KeyKind.SHIFT && shift == ShiftState.ON
            val search = kind == KeyKind.ENTER
            val inner = k.inner
            val fade = k.fadeShader
            if (rest > 0f) {
                val sh = k.fillShader
                keyPaint.shader = null
                when {
                    capsOn -> keyPaint.color = p.capsFill
                    shiftOn -> keyPaint.color = p.shiftActive
                    sh != null -> {
                        keyPaint.color = 0xFF000000.toInt()
                        keyPaint.shader = sh
                    }
                    else -> keyPaint.color = k.flatFill
                }
                c.drawPath(body, keyPaint)
                keyPaint.shader = null
                val bf = when {
                    search -> searchBevelFilter
                    capsOn || shiftOn -> shiftBevelFilter
                    else -> bevelFilter
                }
                if (bf != null && fade != null) {
                    bevelPaint.shader = fade
                    bevelPaint.colorFilter = bf
                    bevelPaint.strokeWidth = if (inner != null) dp(1.5f) else dp(1f)
                    bevelPaint.alpha = (255 * rest).toInt()
                    c.drawPath(inner ?: body, bevelPaint)
                }
            }
            if (down > 0f) {
                keyPaint.shader = null
                keyPaint.color = KbTheme.fade(if (search) p.searchPressed else p.pressed, down)
                c.drawPath(body, keyPaint)
                val f = innerFilter
                if (f != null && fade != null) {
                    bevelPaint.shader = fade
                    bevelPaint.colorFilter = f
                    bevelPaint.strokeWidth = if (inner != null) dp(2f) else dp(1.2f)
                    bevelPaint.alpha = (255 * down).toInt()
                    c.drawPath(inner ?: body, bevelPaint)
                }
            }
            bevelPaint.colorFilter = null
            bevelPaint.shader = null
            val restStroke = when {
                capsOn && p.capsStroke != 0 -> p.capsStroke
                shiftOn && p.shiftStroke != 0 -> p.shiftStroke
                else -> p.keyStroke
            }
            keyStrokePaint.color = if (down > 0f && p.pressedStroke != 0) KbTheme.mix(restStroke, p.pressedStroke, down) else restStroke
            c.drawPath(body, keyStrokePaint)
        }
        if (k.geo != null) {
            // shared geometry: the shape is drawn rotated, the glyph stays upright at the label anchor
            drawKeyContent(c, k, t, k.labelX, k.labelY)
        } else {
            // fallback without shared geometry: the glyph turns with its row, as before
            c.save()
            c.translate(k.labelX, k.labelY)
            c.rotate(k.rotDeg)
            drawKeyContent(c, k, t, 0f, 0f)
            c.restore()
        }
    }

    /**
     * The glyph or icon on a key at (x, y). With shared geometry this runs in view
     * coordinates at the label anchor, so the glyph stays upright while the shape
     * rotates; the fallback path runs it inside the key's rotated frame.
     */
    private fun drawKeyContent(c: Canvas, k: RKey, t: KbTheme, x: Float, y: Float) {
        val p = t.pebble
        val fg = when {
            k.cap.kind == KeyKind.SHIFT && shift == ShiftState.LOCK -> p.capsArrow
            k.cap.kind == KeyKind.SHIFT && shift == ShiftState.ON -> p.shiftArrow
            k.cap.kind == KeyKind.ENTER -> p.searchText
            else -> p.legend
        }
        // labels follow the key's smaller side, so narrow keys don't crowd their letter; in a
        // fitted shape they also fit the room around the label point
        val room = k.labelRoom
        // one size for every key (the median letter key's), smaller only where a key has no room for it
        val own = min(k.h * 0.84f, k.w * 0.95f)
        val base = if (labelBase > 0f) min(labelBase, min(k.h * 0.95f, k.w * 1.1f)) else own
        val ih = if (room.isFinite()) min(base, room * 2.4f) else base
        val s = if (room.isFinite()) min(min(k.w * 0.86f, ih), room * 2.6f) else min(k.w * 0.86f, ih)
        icon.color = fg
        icon.strokeWidth = iconStroke
        when (k.cap.kind) {
            KeyKind.CHAR -> {
                val label = if (shift != ShiftState.OFF) k.upperLabel else k.cap.label
                text.color = fg
                text.typeface = medium
                // primary legend W500 ~20sp, smaller only where the key has no room for it
                text.textSize = if (label.length > 1) min(spLegendLong, ih * 0.34f) else min(spLegend, ih * 0.48f)
                c.drawText(label, x, y + centredBaseline(), text)
                val hint = k.cap.hint
                if (showHints && hint != null) {
                    text.color = p.secondary
                    text.typeface = regular
                    text.textSize = min(spHint, ih * 0.24f)
                    val cs = k.corners
                    if (room.isFinite()) {
                        // up and right of the label, inside the circle that fits there
                        c.drawText(hint, x + room * 0.62f, y - room * 0.62f + text.textSize * 0.35f, text)
                    } else if (cs != null && cs.size >= 4 && k.geo != null) {
                        // the same spot in every key: a third of the way from its top-right corner to the label
                        val hx = cs[2] + (x - cs[2]) * 0.36f
                        val hy = cs[3] + (y - cs[3]) * 0.36f
                        c.drawText(hint, hx, hy + text.textSize * 0.35f, text)
                    } else {
                        c.drawText(hint, x + k.w * 0.3f, y - k.h * 0.26f + text.textSize * 0.35f, text)
                    }
                }
            }
            KeyKind.SHIFT -> {
                val sz = s * 0.62f
                Icons.shift(c, x, y, sz, icon, shift != ShiftState.OFF, false)
                if (shift == ShiftState.LOCK) {
                    // caps lock: a 14 x 2dp underline under the solid arrow
                    paint.style = Paint.Style.FILL
                    paint.color = p.capsUnderline
                    val top = y + 0.30f * sz + dp(3f)
                    rect.set(x - dp(7f), top, x + dp(7f), top + dp(2f))
                    c.drawRoundRect(rect, dp(1f), dp(1f), paint)
                }
            }
            KeyKind.DELETE -> Icons.backspace(c, x, y, s * 0.6f, icon)
            KeyKind.ENTER -> {
                if (enterLabel == "↵") Icons.enter(c, x, y, s * 0.6f, icon)
                else {
                    text.color = fg
                    text.typeface = medium
                    text.textSize = min(spFn, ih * 0.3f)
                    c.drawText(enterLabel, x, y + centredBaseline(), text)
                }
            }
            KeyKind.EMOJI -> Icons.smiley(c, x, y, s * 0.56f, icon)
            KeyKind.SPACE -> {
                text.typeface = medium
                text.textSize = min(spSpace, ih * 0.3f)
                if (k.w > dp(120f)) {
                    // debossed: a 0.5dp highlight under the label
                    if (p.spaceDeboss != 0) {
                        text.color = p.spaceDeboss
                        c.drawText("Crescent", x, y + centredBaseline() + dp(0.5f), text)
                    }
                    text.color = p.spaceLabel
                    c.drawText("Crescent", x, y + centredBaseline(), text)
                } else if (k.h > k.w * 1.2f) {
                    // a tall thumb space key: a small space-bar mark
                    icon.color = p.spaceLabel
                    val a = min(k.w * 0.2f, dp(12f))
                    val b = dp(4f)
                    c.drawLine(x - a, y - b / 2, x - a, y + b / 2, icon)
                    c.drawLine(x - a, y + b / 2, x + a, y + b / 2, icon)
                    c.drawLine(x + a, y + b / 2, x + a, y - b / 2, icon)
                }
            }
            KeyKind.SYMBOLS, KeyKind.SYMBOLS_MORE -> {
                text.color = fg
                text.typeface = medium
                text.textSize = min(spFn, ih * 0.3f)
                c.drawText(k.cap.label, x, y + centredBaseline(), text)
            }
        }
    }

    private fun drawStrip(c: Canvas, t: KbTheme) {
        val p = t.pebble
        icon.color = p.toolbarIcon
        icon.strokeWidth = iconStroke
        val iconS = stripH * 0.52f
        stripRects[StripAction.MODE]?.let { Icons.layout(c, it.centerX(), it.centerY() + dp(2f), iconS, icon, mode) }
        stripRects[StripAction.CLIPBOARD]?.let { Icons.clipboard(c, it.centerX(), it.centerY(), iconS * 0.9f, icon) }
        stripRects[StripAction.SETTINGS]?.let { Icons.gear(c, it.centerX(), it.centerY(), iconS * 0.9f, icon) }
        stripRects[StripAction.HIDE]?.let { Icons.chevronDown(c, it.centerX(), it.centerY(), iconS, icon) }
        val micR = stripH * 0.36f
        stripRects[StripAction.MIC]?.let {
            // at rest: a neutral circle with an accent ring and an accent vector glyph
            val off = micState == MicState.DISABLED
            paint.style = Paint.Style.FILL
            paint.color = p.micIdle
            c.drawCircle(it.centerX(), it.centerY(), micR, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = iconStroke
            paint.color = if (off) p.secondary else p.micRing
            c.drawCircle(it.centerX(), it.centerY(), micR - iconStroke / 2, paint)
            paint.style = Paint.Style.FILL
            icon.color = if (off) p.secondary else p.micGlyph
            Icons.mic(c, it.centerX(), it.centerY(), iconS * 0.85f, icon, false)
            icon.color = p.toolbarIcon
        }
        stripRects[StripAction.DICT_CANCEL]?.let { Icons.close(c, it.centerX(), it.centerY(), iconS * 0.8f, icon) }
        stripRects[StripAction.DICT_DONE]?.let {
            // listening: the warm "on" circle with a halo that swells with the voice, white glyph
            paint.style = Paint.Style.FILL
            if (p.micHalo != 0) {
                val swell = if (micState == MicState.LISTENING) level.coerceIn(0f, 1f) else 0f
                val haloR = min(micR + dp(2.5f) + swell * dp(3f), it.height() / 2 + dp(1.5f))
                paint.color = p.micHalo
                c.drawCircle(it.centerX(), it.centerY(), haloR, paint)
            }
            paint.color = p.micListening
            c.drawCircle(it.centerX(), it.centerY(), micR, paint)
            icon.color = p.micListeningGlyph
            Icons.check(c, it.centerX(), it.centerY(), iconS * 0.7f, icon)
            icon.color = p.toolbarIcon
        }

        val content = centerContent()
        if (content == 0 || centerPill.isEmpty) return
        if (content == 1) {
            drawDictation(c, t)
            return
        }
        // the stadium suggestion track (on the split keyboard it also bridges the valley)
        rect.set(centerPill)
        rect.inset(0f, dp(2f))
        val tr = rect.height() / 2
        paint.style = Paint.Style.FILL
        paint.color = p.track
        c.drawRoundRect(rect, tr, tr, paint)
        if (p.trackStroke != 0) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1f)
            paint.color = p.trackStroke
            c.drawRoundRect(rect, tr, tr, paint)
            paint.style = Paint.Style.FILL
        }
        val trackTop = rect.top
        val trackBottom = rect.bottom
        text.typeface = regular
        val cx = centerPill.centerX()
        val cy = centerPill.centerY()
        when (content) {
            2 -> {
                text.color = t.accent
                text.textSize = dp(14f)
                c.drawText(ellipsize(notice ?: "", centerPill.width() - dp(24f)), cx, cy + centredBaseline(), text)
            }
            3 -> {
                for (i in suggestions.indices) {
                    if (i >= suggestionRects.size) break
                    val r = suggestionRects[i]
                    val hi = i == suggestionBold
                    if (hi) {
                        // the suggestion a space would commit: its own pill on the track
                        rect.set(r.left + dp(3f), trackTop + dp(3f), r.right - dp(3f), trackBottom - dp(3f))
                        val pr = rect.height() / 2
                        paint.style = Paint.Style.FILL
                        paint.color = p.pillFill
                        c.drawRoundRect(rect, pr, pr, paint)
                        if (p.pillStroke != 0) {
                            paint.style = Paint.Style.STROKE
                            paint.strokeWidth = dp(1f)
                            paint.color = p.pillStroke
                            c.drawRoundRect(rect, pr, pr, paint)
                            paint.style = Paint.Style.FILL
                        }
                    }
                    text.color = if (hi) p.pillText else p.legend
                    text.typeface = if (hi) medium else regular
                    text.textSize = if (hi) spSuggestionPill else spSuggestion
                    c.drawText(ellipsize(suggestions[i], r.width() - dp(12f)), r.centerX(), r.centerY() + centredBaseline(), text)
                    if (i > 0 && !hi && i - 1 != suggestionBold && p.trackStroke != 0) {
                        paint.style = Paint.Style.FILL
                        paint.color = p.trackStroke
                        c.drawRect(r.left - dp(0.5f), r.centerY() - dp(9f), r.left + dp(0.5f), r.centerY() + dp(9f), paint)
                    }
                }
                text.typeface = Typeface.DEFAULT
            }
            4 -> {
                text.color = p.secondary
                text.textSize = dp(13.5f)
                c.drawText(ellipsize("Tap to fit Crescent to your thumbs", centerPill.width() - dp(20f)), cx, cy + centredBaseline(), text)
            }
        }
    }

    /**
     * Dictation (Garrett, Dec 9-10): no bar and no label. While listening (and while the words are
     * worked out) the wave is the whole toolbar space from the left edge up to ✕ / ✓, from the top
     * of the keyboard down to the curved top of the keys (see drawWave); on the split keyboard it
     * never crosses the split. A message left over afterwards (an error) shows as words on the
     * toolbar row. Tapping the space finishes, like the ✓.
     */
    private fun drawDictation(c: Canvas, t: KbTheme) {
        val r = centerPill
        if (r.isEmpty) return
        val live = micState == MicState.LISTENING || micState == MicState.WORKING
        if (live) {
            // no label (Garrett, Dec 10): the wave is the whole toolbar space up to ✕ / ✓
            drawWave(c, t, r.left + dp(6f), r.right)
            return
        }
        // a message left over after dictation (an error, say): the words on the toolbar row
        val words = dictText ?: return
        val rowY = if (bands.isNotEmpty()) topRowCy else r.centerY()
        text.color = t.text
        text.textSize = dp(14.5f)
        text.typeface = Typeface.DEFAULT
        text.textAlign = Paint.Align.LEFT
        c.drawText(ellipsize(words, r.width() - dp(16f)), r.left + dp(8f), rowY + centredBaseline(), text)
        text.textAlign = Paint.Align.CENTER
    }

    /**
     * The dictation wave: a live, detailed trace of the voice across the toolbar space, between
     * the top of the keyboard and the top of the keys at each point.
     *
     * Every voice level is one point of the trace, alternately above and below the middle, as tall
     * as the level was loud - so each syllable shows as its own peaks and valleys. Each point's
     * height is averaged with its neighbours (one each side) and the trace is drawn as a smooth
     * curve through the points, so nothing is jagged but nothing is lost either. Heights are
     * measured from the quieter stretches on screen up to the loudest point (auto-gain) and eased,
     * so the loudest syllables reach the edges and softer ones stay smaller. On every keyboard,
     * folded too, the space runs down to the arc of the keys. The
     * same -1..1 swing is scaled to the room at every point, small over a high key, big where the
     * keys dip. The newest sound enters at the start and the trace flows along smoothly. While the
     * words are worked out it settles into a calm shimmer. It draws itself in from the left, fades
     * at its ends and, on the split keyboard, at each side of the split, which it never crosses.
     */
    private fun drawWave(c: Canvas, t: KbTheme, from: Float, to: Float) {
        val listening = micState == MicState.LISTENING
        val working = micState == MicState.WORKING
        if ((!listening && !working) || to - from < dp(24f)) return
        val now = SystemClock.uptimeMillis()
        val span = to - from
        // draw-in: eased from the start over half a second
        val p = ((now - waveStart) / 520f).coerceIn(0f, 1f)
        val drawn = from + span * (1f - (1f - p) * (1f - p) * (1f - p))
        val banded = bands.isNotEmpty() || keyTops != null
        val top = if (banded) spaceTop() else centerPill.top
        val spacing = dp(6f)
        val count = min(WAVE_RING - 4, (span / spacing).toInt() + 3)
        // where the newest point has got to since it arrived (scrolls smoothly between levels)
        val frac = if (listening) ((now - waveLastAt) / wavePeriod).coerceIn(0f, 1f) else 0f
        // each point: level averaged with its neighbours
        val mags = FloatArray(count + 2)
        var loudest = 0f
        for (j in 0 until count + 2) {
            val sIdx = waveSerial - j
            val sm = 0.25f * levelAt(sIdx + 1) + 0.5f * levelAt(sIdx) + 0.25f * levelAt(sIdx - 1)
            mags[j] = sm
            if (j < count) loudest = max(loudest, sm)
        }
        // the floor: the quieter stretches on screen (breath, the room) sit low, so each
        // syllable stands out from the ones around it instead of every wave reaching the edges
        val floorNow = if (count > 6) mags.copyOf(count).also { it.sort() }[count / 5] else 0f
        waveFloor += (floorNow - waveFloor) * 0.08f
        val floor = min(waveFloor, loudest * 0.7f)
        // auto-gain: quick to make room for a louder voice, slow to grow back after it
        val target = 0.98f / max(loudest - floor, 0.22f)
        waveGain += (target - waveGain) * (if (target < waveGain) 0.35f else 0.05f)
        // then alternately up and down, the loud parts kept tall and the quiet ones eased down
        val vals = FloatArray(count + 2)
        for (j in 0 until count + 2) {
            val n = (max(0f, mags[j] - floor) * waveGain).coerceAtMost(1.15f)
            val shaped = n * sqrt(n)
            vals[j] = if ((waveSerial - j) % 2 == 0L) shaped else -shaped
        }
        val secs = (now - waveStart) / 1000f
        val split = mode == Mode.SPLIT && bands.size > 1
        val gapL = if (split) rowEnd[0] + dp(4f) else Float.MAX_VALUE
        val gapR = if (split) rowEnd[1] - dp(4f) else Float.MAX_VALUE
        val edge = dp(28f)
        val calmK = (2 * Math.PI / dp(56f)).toFloat()
        wavePath.reset()
        var pen = false
        var x = from
        val step = dp(1.5f)
        while (x <= drawn) {
            if (split && x > gapL && x < gapR) {
                pen = false
                x += step
                continue
            }
            // calm ends: it eases in from the ends of the space and from each side of the split
            var taper = min((x - from) / edge, (to - x) / edge)
            if (split) taper = min(taper, if (x <= gapL) (gapL - x) / edge else (x - gapR) / edge)
            taper = taper.coerceIn(0f, 1f)
            taper = taper * taper * (3f - 2f * taper)
            val bottom = if (banded) spaceBottom(x) else centerPill.bottom
            val mid = (top + bottom) / 2
            val half = max(0f, (bottom - top) / 2)
            val v = if (working) {
                0.12f * kotlin.math.sin(calmK * x - secs * 2.2f)
            } else {
                // the trace at x: a smooth curve through the points either side
                val u = (x - from) / spacing - frac
                if (u < -1f) 0f else catmull(vals, u.coerceAtLeast(0f))
            }
            val y = mid - half * v.coerceIn(-1f, 1f) * taper
            if (!pen) {
                wavePath.moveTo(x, y)
                pen = true
            } else {
                wavePath.lineTo(x, y)
            }
            x += step
        }
        val alpha = if (working) 0.55f else 1f
        if (split) {
            c.save()
            c.clipPath(shapePath)
        }
        // a soft glow under a crisp line
        wavePaint.color = t.accent
        wavePaint.alpha = (0.16f * alpha * 255).toInt()
        wavePaint.strokeWidth = dp(6f)
        c.drawPath(wavePath, wavePaint)
        wavePaint.alpha = (alpha * 255).toInt()
        wavePaint.strokeWidth = dp(2.2f)
        c.drawPath(wavePath, wavePaint)
        if (split) c.restore()
        postInvalidateOnAnimation()
    }

    /** The level with serial [s] (0 for none yet, or one already overwritten). */
    private fun levelAt(s: Long): Float {
        if (s <= 0L || s > waveSerial || waveSerial - s >= WAVE_RING - 1) return 0f
        return waveRing[(s % WAVE_RING).toInt()]
    }

    /** Catmull-Rom through the values of [a] at fractional index [t]. */
    private fun catmull(a: FloatArray, t: Float): Float {
        val n = a.size
        val i = t.toInt().coerceIn(0, n - 1)
        val f = (t - i).coerceIn(0f, 1f)
        val p0 = a[(i - 1).coerceIn(0, n - 1)]
        val p1 = a[i]
        val p2 = a[(i + 1).coerceIn(0, n - 1)]
        val p3 = a[(i + 2).coerceIn(0, n - 1)]
        return 0.5f * (2f * p1 + (-p0 + p2) * f + (2f * p0 - 5f * p1 + 4f * p2 - p3) * f * f + (-p0 + 3f * p1 - 3f * p2 + p3) * f * f * f)
    }

    private fun drawSideButtons(c: Canvas, t: KbTheme) {
        val p = t.pebble
        for ((action, r) in sideButtons) {
            paint.style = Paint.Style.FILL
            paint.color = p.funcBottom
            c.drawRoundRect(r, r.height() / 2, r.height() / 2, paint)
            keyStrokePaint.color = p.keyStroke
            c.drawRoundRect(r, r.height() / 2, r.height() / 2, keyStrokePaint)
            // vector icons (no font glyphs)
            icon.color = p.toolbarIcon
            icon.strokeWidth = iconStroke
            val s = r.height() * 0.6f
            if (action == StripAction.SWAP_SIDE) Icons.swapSides(c, r.centerX(), r.centerY(), s, icon)
            else Icons.twoThumbs(c, r.centerX(), r.centerY(), s, icon)
        }
    }

    private fun drawPreview(c: Canvas, k: RKey, p: Ptr, t: KbTheme) {
        val w = max(k.w * 1.2f, dp(40f))
        val h = k.h * 1.15f
        val cx = k.cx.coerceIn(w / 2, width - w / 2)
        val cy = max(h / 2, k.cy - k.h * 1.05f)
        rect.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        val pal = t.pebble
        paint.style = Paint.Style.FILL
        paint.color = pal.popup
        c.drawRoundRect(rect, dp(12f), dp(12f), paint)
        keyStrokePaint.color = pal.popupStroke
        c.drawRoundRect(rect, dp(12f), dp(12f), keyStrokePaint)
        val label = when {
            p.flick && k.cap.hint != null -> k.cap.hint
            shift != ShiftState.OFF -> k.upperLabel
            else -> k.cap.label
        }
        text.color = pal.legend
        text.typeface = medium
        text.textSize = h * 0.48f
        c.drawText(label, cx, cy + centredBaseline(), text)
    }

    private fun drawPopup(c: Canvas, p: Ptr, t: KbTheme) {
        val pop = p.popup ?: return
        val pal = t.pebble
        paint.style = Paint.Style.FILL
        paint.color = pal.popup
        c.drawRoundRect(pop.bounds, dp(12f), dp(12f), paint)
        keyStrokePaint.color = pal.popupStroke
        c.drawRoundRect(pop.bounds, dp(12f), dp(12f), keyStrokePaint)
        text.typeface = medium
        for (i in pop.items.indices) {
            val cell = pop.cell(i)
            if (i == pop.selected) {
                paint.color = t.accent
                rect.set(cell.left + dp(3f), cell.top + dp(3f), cell.right - dp(3f), cell.bottom - dp(3f))
                c.drawRoundRect(rect, dp(9f), dp(9f), paint)
            }
            text.color = if (i == pop.selected) t.accentText else pal.legend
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
            // the drawn keycap is the hit key; KeyGeometry works in display px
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
     * The key a tap means. A tap well inside a drawn key types that key. Nearer a border,
     * the touch decoder weighs where this person really hits each nearby letter against
     * which letter fits the word being typed.
     */
    private fun decideKey(x: Float, y: Float): RKey? {
        val geo = geometry ?: return legacyDecide(x, y)
        val mx = geo.pxToMmX(x + loc[0])
        val my = geo.pxToMmY(y)
        val entry = geo.hitTestMm(mx, my, useTiles) ?: return null
        val literal = keysBySlot[entry.slot] ?: return null
        val dk = decoderKeys
        val li = decoderIndex[entry.slot] ?: return literal
        if (!lettersPage || shift == ShiftState.LOCK || li >= dk.size || dk[li].ch == '\u0000') return literal
        val poly = if (useTiles) entry.tilePolygonMm else entry.capCornersMm
        val flat = DoubleArray(poly.size * 2) { if (it % 2 == 0) poly[it / 2][0] else poly[it / 2][1] }
        val depth = TouchDecoder.depth(flat, mx, my, min(entry.placed.w, entry.placed.h) / 2)
        if (depth >= TouchDecoder.CORE) return literal
        val prior = if (smartTouch) listener.letterPrior() else null
        val pick = TouchDecoder.decide(dk, li, depth, mx, my, prior, if (prior != null) LANGUAGE_WEIGHT else 0.0)
        return keysBySlot[dk[pick].slot] ?: literal
    }

    /** Without shared geometry: nearest key, border taps settled by letter trigrams. */
    private fun legacyDecide(x: Float, y: Float): RKey? {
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
    override fun onTouchEvent(e: MotionEvent): Boolean = try {
        handleTouch(e)
    } catch (t: Throwable) {
        failed("handling a touch", t)
        true
    }

    private fun handleTouch(e: MotionEvent): Boolean {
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
                var sx = 0f
                var sy = 0f
                for (i in 0 until tr.size / 2) { sx += tr[2 * i]; sy += tr[2 * i + 1] }
                val np = maxOf(1, tr.size / 2)
                listener.onSwipe(tr.toFloatArray(), letterCenters(sx / np, sy / np), letterKeyWidth())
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

    /**
     * Letter -> where a swipe aims for it: the key's label point, shifted by half of where this
     * person's taps on it really land (thumb contact lands off the visual target the same way in a
     * swipe as in a tap). A letter on both halves uses the key nearer the swipe ([tx], [ty]).
     */
    private fun letterCenters(tx: Float, ty: Float): Map<Char, FloatArray> {
        val m = HashMap<Char, FloatArray>()
        for (k in keys) {
            if (!isLetterKey(k)) continue
            val c = k.cap.label[0].lowercaseChar()
            val ax = k.labelX + SWIPE_AIM_SHARE * (k.hitCx - k.cx)
            val ay = k.labelY + SWIPE_AIM_SHARE * (k.hitCy - k.cy)
            val old = m[c]
            if (old == null || hypot(ax - tx, ay - ty) < hypot(old[0] - tx, old[1] - ty)) m[c] = floatArrayOf(ax, ay)
        }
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
