package com.garrietta.crescent

import android.content.Context
import com.garrietta.crescent.core.AdaptiveModel
import com.garrietta.crescent.core.Geo
import com.garrietta.crescent.core.KeyCells
import com.garrietta.crescent.core.KeySpec
import com.garrietta.crescent.core.LayoutSolver
import com.garrietta.crescent.core.StrainField
import com.garrietta.crescent.core.Templates
import com.garrietta.crescent.core.ThumbClassifier
import com.garrietta.crescent.core.ThumbProfile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.min

typealias Placed = LayoutSolver.Placed
typealias Mode = LayoutSolver.Mode

/** One JSON file per posture: thumb profiles, layouts and learned typing data. */
class ErgoStore(private val context: Context) {
    private fun file(postureId: String) = File(context.filesDir, "ergo_$postureId.json")

    fun load(postureId: String): JSONObject = try {
        val f = file(postureId)
        if (f.exists()) JSONObject(f.readText()) else JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }

    fun save(postureId: String, o: JSONObject) {
        try {
            val f = file(postureId)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(o.toString())
            if (!tmp.renameTo(f)) {
                f.writeText(o.toString())
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    fun profiles(postureId: String): Pair<ThumbProfile?, ThumbProfile?> {
        val o = load(postureId)
        return Pair(
            ThumbProfile.fromArray(toDoubles(o.optJSONArray("left"))),
            ThumbProfile.fromArray(toDoubles(o.optJSONArray("right"))),
        )
    }

    fun isCalibrated(postureId: String): Boolean {
        val (l, r) = profiles(postureId)
        return l != null && r != null && l.calibrated && r.calibrated
    }

    /** New calibration: stores the profiles and discards layouts built for the old ones. */
    fun saveProfiles(postureId: String, left: ThumbProfile, right: ThumbProfile) {
        val o = load(postureId)
        o.put("left", fromDoubles(left.toArray()))
        o.put("right", fromDoubles(right.toArray()))
        o.put("calibratedAt", System.currentTimeMillis())
        o.remove("modes")
        save(postureId, o)
    }

    fun forgetCalibration(postureId: String) {
        file(postureId).delete()
    }

    /** Drops learned typing data and tuned layouts, keeps the thumb calibration. */
    fun forgetLearning(postureId: String) {
        val o = load(postureId)
        o.remove("modes")
        save(postureId, o)
    }

    fun summary(postureId: String): String {
        val o = load(postureId)
        val calibrated = isCalibrated(postureId)
        val modes = o.optJSONObject("modes")
        var taps = 0
        var tunes = 0
        if (modes != null) {
            val it = modes.keys()
            while (it.hasNext()) {
                val m = modes.optJSONObject(it.next()) ?: continue
                taps += m.optInt("taps", 0)
                tunes += m.optInt("tunes", 0)
            }
        }
        val c = if (calibrated) "Fitted to your thumbs" else "Not set up yet (using a generic fit)"
        return if (taps > 0) "$c · learned from $taps taps · tuned $tunes×" else c
    }

    companion object {
        fun fromDoubles(a: DoubleArray): JSONArray {
            val j = JSONArray()
            for (v in a) if (v.isNaN() || v.isInfinite()) j.put(JSONObject.NULL) else j.put(v)
            return j
        }

        fun toDoubles(j: JSONArray?): DoubleArray? {
            if (j == null) return null
            return DoubleArray(j.length()) { j.optDouble(it, Double.NaN) }
        }

        fun placedToJson(p: Array<Placed>): JSONArray {
            val a = JSONArray()
            for (q in p) {
                val r = JSONArray()
                r.put(q.slot); r.put(q.x); r.put(q.y); r.put(q.rot); r.put(q.w); r.put(q.h)
                r.put(q.cluster); r.put(q.row); r.put(q.gx)
                a.put(r)
            }
            return a
        }

        fun placedFromJson(a: JSONArray?): Array<Placed>? {
            if (a == null || a.length() == 0) return null
            return try {
                Array(a.length()) { i ->
                    val r = a.getJSONArray(i)
                    Placed(r.getString(0), r.getDouble(1), r.getDouble(2), r.getDouble(3), r.getDouble(4),
                        r.getDouble(5), r.getInt(6), r.getInt(7), r.getDouble(8))
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}

/**
 * The ergonomic brain used by the keyboard: picks the posture & mode, builds or
 * restores the fitted layout, records taps, and tunes the layout between sessions.
 */
class ErgoEngine(private val context: Context, private val prefs: Prefs) {
    val store = ErgoStore(context)
    var posture: Posture = Posture.current(context); private set
    var display: DisplayMm = DisplayMm.of(context); private set
    var mode: Mode = Mode.FULL; private set
    var left: ThumbProfile = ThumbProfile.defaults(false, 74.0, 118.0); private set
    var right: ThumbProfile = ThumbProfile.defaults(true, 74.0, 118.0); private set
    var calibrated = false; private set
    var specs: Array<KeySpec> = Templates.full(); private set
    var layout: Array<Placed> = emptyArray(); private set
    private var base: Array<Placed>? = null
    private var prev: Array<Placed>? = null
    var model: AdaptiveModel = AdaptiveModel(left, right); private set
    var params = LayoutSolver.Params(); private set
    var tunes = 0; private set
    val classifier = ThumbClassifier()
    private var loadedKey = ""
    private var loadedVersion = -1
    private val bySlot = HashMap<String, Placed>()

    val pitchX: Double get() = params.pitchX
    val pitchY: Double get() = params.pitchY
    val canUndo: Boolean get() = prev != null

    /** Rebuilds state if the posture, mode, settings or reserved bottom area changed. */
    fun refresh(reserveMm: Double): Boolean {
        val p = Posture.current(context)
        val d = DisplayMm.of(context)
        val m = modeFor(prefs, p, d)
        val key = String.format(Locale.US, "%s|%s|%d|%.1f|%dx%d", p.id, m.name, prefs.ergoVersion, reserveMm, d.widthPx, d.heightPx)
        if (key == loadedKey && layout.isNotEmpty()) return false
        // If settings or setup changed the data on disk (version bump), theirs wins: don't overwrite it.
        if (loadedKey.isNotEmpty() && loadedVersion == prefs.ergoVersion) save()
        loadedVersion = prefs.ergoVersion
        posture = p
        display = d
        mode = m
        val (l, r) = store.profiles(p.id)
        calibrated = l != null && r != null && l.calibrated && r.calibrated
        left = l ?: ThumbProfile.defaults(false, d.widthMm, d.heightMm)
        right = r ?: ThumbProfile.defaults(true, d.widthMm, d.heightMm)
        classifier.setOrientations(left.touchOrientation, right.touchOrientation)
        classifier.reset()
        params = paramsFor(prefs, d, m, reserveMm)
        specs = Templates.forMode(m, prefs.splitRows)
        loadModeData()
        loadedKey = key
        return true
    }

    // Build 15: the signature covers the solver toggles and Templates.VERSION for
    // ALL modes (not only SPLIT — full() also changed with the {5,5,4} split rows),
    // so a toggle flip or template change forces a fresh solve instead of silently
    // restoring a layout solved under the old settings.
    private fun signature(): String = String.format(
        Locale.US, "%.2f|%.2f|%.1f|%.1f|%.1f|%.1f|%.2f|%b|%s|t%d|s%d|c%b|v%b",
        params.pitchX, params.pitchY, params.xMin, params.xMax, params.yMin, params.yMax, params.comfortWeight, calibrated,
        prefs.splitRows.joinToString(","), Templates.VERSION, LayoutSolver.VERSION,
        params.convergingRows, params.verticalCenterSpace,
    )

    private fun loadModeData() {
        val o = store.load(posture.id)
        val md = o.optJSONObject("modes")?.optJSONObject(mode.name)
        model = AdaptiveModel(left, right)
        tunes = 0
        prev = null
        base = null
        var restored: Array<Placed>? = null
        if (md != null) {
            StrainField.fromArray(ErgoStore.toDoubles(md.optJSONArray("fieldL")))?.let { model.fieldL = it }
            StrainField.fromArray(ErgoStore.toDoubles(md.optJSONArray("fieldR")))?.let { model.fieldR = it }
            model.sensorMean = md.optDouble("sensorMean", Double.NaN)
            model.totalTaps = md.optInt("taps", 0)
            if (md.optString("sig") == signature()) {
                val stats = md.optJSONObject("stats")
                if (stats != null) {
                    val it = stats.keys()
                    while (it.hasNext()) {
                        val k = it.next()
                        model.stats[k] = AdaptiveModel.KeyStat.fromArray(ErgoStore.toDoubles(stats.optJSONArray(k)))
                    }
                }
                restored = ErgoStore.placedFromJson(md.optJSONArray("cur"))
                base = ErgoStore.placedFromJson(md.optJSONArray("base"))
                prev = ErgoStore.placedFromJson(md.optJSONArray("prev"))
                tunes = md.optInt("tunes", 0)
            }
        }
        model.personalise(specs)
        if (restored != null && restored.size == specs.size && base != null) {
            layout = restored
        } else {
            val fl = if (model.fieldL.samples() > 50) model.fieldL else null
            val fr = if (model.fieldR.samples() > 50) model.fieldR else null
            layout = LayoutSolver.solve(specs, mode, left, right, fl, fr, params, null, null)
            base = layout.map { it.copy() }.toTypedArray()
            prev = null
            model.stats.clear()
        }
        index()
    }

    /** Key tiles (filling the space without overlaps), display mm. */
    var tiles: KeyCells.Result? = null; private set
    val cells: Map<String, DoubleArray> get() = tiles?.tiles ?: emptyMap()

    private fun index() {
        bySlot.clear()
        for (q in layout) bySlot[q.slot] = q
        val freq = HashMap<String, Double>()
        var total = 0.0
        for (k in specs) total += k.freq
        val mean = if (specs.isNotEmpty()) total / specs.size else 1.0
        for (k in specs) freq[k.slot] = k.freq / mean
        tiles = try {
            KeyCells.compute(layout, freq, mode == Mode.SPLIT, params.pitchX, params.pitchY)
        } catch (_: Exception) {
            null
        }
    }

    fun placed(slot: String): Placed? = bySlot[slot]

    /** What to draw. As keycaps, keys fan out around the thumb that types them. */
    fun visualLayout(caps: Boolean): Array<Placed> = layout

    /** Top edge of the keys (mm above the display bottom). */
    fun topEdgeMm(): Double = LayoutSolver.topEdge(layout)

    // -------------------------------------------------------------- reach-shaped pads (Build 15, item 2)
    //
    // Port of Gemini's Ergo.reachArcs / buildScaledReachPad / buildToolbarCurve
    // into the real ErgoEngine. Gemini's inputs do not exist in the real code
    // (no SolvedLayout, no Cell list, no Templates.Half / FingerZone), so:
    //  - layout is the real Array<Placed>; a key's half is Placed.cluster in
    //    SPLIT mode, else whichever side of the board centre its centre is on.
    //  - keycap corners come from the Placed slot itself (full w x h rotated
    //    rect, capCornersMm) — Gemini's Cell.capQuad was the same full-size
    //    rotated rect, so the pad still encloses the whole slot.
    //  - INNER_THUMB has no real equivalent: the inner keys are approximated
    //    per row by the key nearest the board centre on that half.
    //  - Gemini's layout.toolbarBottomYMm / keyboardHeightMm / options do not
    //    exist: the toolbar base is LayoutSolver.topEdge(layout) and the
    //    screen bounds are display.widthMm / display.heightMm.
    //  - Angles are the real ThumbProfile's LOCAL phi (radians), via
    //    profile.localPhi / reachRadius / pointAt — no world-angle degrees.

    /** Reach-shaped pads + toolbar curve + canopy wave for the engine's current layout. */
    fun reachArcs(): ReachArcs = reachArcs(layout, tiles)

    /** Reach-shaped pads + toolbar curve + canopy wave for an explicit layout / tile set. */
    fun reachArcs(layout: Array<Placed>, tiles: KeyCells.Result?): ReachArcs {
        val w = display.widthMm
        val leftKeys = layout.filter { if (mode == Mode.SPLIT) it.cluster == 0 else it.x < w / 2 }
        val rightKeys = layout.filter { if (mode == Mode.SPLIT) it.cluster == 1 else it.x >= w / 2 }
        val leftPad = buildScaledReachPad(right = false, left, leftKeys)
        val rightPad = buildScaledReachPad(right = true, right, rightKeys)
        return ReachArcs(leftPad, rightPad, buildToolbarCurve(layout), buildCanopyWave(layout))
    }

    /**
     * Smallest reach-shaped pad around [profile]'s pivot enclosing every key
     * in [halfKeys] — see [buildReachPadGeometry]. The outer edge hugs the
     * inner-column keys (Build 15 item 2, hug-the-inner-keys decision,
     * Dec 8): it follows the inner keys' contour at ~4mm instead of leaving
     * the reach arc 10-20mm outside them, and blends back to the reach arc
     * above the inner column. The inner edge is a smaller concentric hub
     * curve near the pivot, so the pad follows the key curvature with no
     * flat top strip.
     */
    private fun buildScaledReachPad(right: Boolean, profile: ThumbProfile, halfKeys: List<Placed>): ReachPad {
        val baseArc = profile.reachArc(REACH_ARC_SAMPLES)
        if (halfKeys.isEmpty()) {
            val outline = baseArc.map { doubleArrayOf(it.x, it.y) }
            return ReachPad(right, profile.pivotX, profile.pivotY, 1.0, outline, 0.0)
        }
        // Inner column = per row, the key nearest the board centre on this
        // half (no FingerZone in real code).
        val innerKeys = halfKeys.groupBy { it.row }.values.mapNotNull { row ->
            if (right) row.minByOrNull { it.x } else row.maxByOrNull { it.x }
        }
        val geo = buildReachPadGeometry(
            profile, baseArc, halfKeys, innerKeys, display.widthMm, display.heightMm,
        )
        return ReachPad(right, profile.pivotX, profile.pivotY, geo.scaleFactor, geo.outlineMm, geo.innerEdgeMaxDistMm)
    }

    /**
     * Toolbar lower boundary: [TOOLBAR_CURVE_SAMPLES] samples from x = 0 to
     * the board width, each following the nearest top-row key's top edge
     * (rotation-aware) + [TOOLBAR_CURVE_GAP_MM], so the toolbar rides the key
     * curvature with zero gap at the screen edges.
     */
    private fun buildToolbarCurve(layout: Array<Placed>): List<DoubleArray> {
        val w = display.widthMm
        val baseY = LayoutSolver.topEdge(layout)
        val topRow = layout.filter { it.row == 0 }.sortedBy { it.x }
        if (topRow.isEmpty()) {
            return listOf(doubleArrayOf(0.0, baseY), doubleArrayOf(w, baseY))
        }
        val pts = ArrayList<DoubleArray>(TOOLBAR_CURVE_SAMPLES)
        for (i in 0 until TOOLBAR_CURVE_SAMPLES) {
            val x = w * i.toDouble() / (TOOLBAR_CURVE_SAMPLES - 1)
            val nearest = topRow.minByOrNull { kotlin.math.abs(it.x - x) }!!
            val c = kotlin.math.abs(kotlin.math.cos(nearest.rot))
            val s = kotlin.math.abs(kotlin.math.sin(nearest.rot))
            val keyTop = nearest.y + 0.5 * (nearest.w * s + nearest.h * c)
            val curvedY = Geo.clamp(keyTop + TOOLBAR_CURVE_GAP_MM, baseY - 2.5, display.heightMm - 3.5)
            pts.add(doubleArrayOf(x, curvedY))
        }
        return pts
    }

    fun hitOffsetMm(slot: String): DoubleArray = model.hitOffset(slot, params.pitchX, params.pitchY)

    /**
     * Canopy upper edge (C1 wave): [TOOLBAR_CURVE_SAMPLES] samples from x = 0
     * to the board width, each LayoutSolver.topEdge(layout) +
     * [canopyWaveHeightMm]. The lower edge is the toolbar curve; together
     * they bound the wave canopy. The upper edge is a clean wave, independent
     * of the key contour — only the lower edge follows the keys.
     */
    private fun buildCanopyWave(layout: Array<Placed>): List<DoubleArray> {
        val w = display.widthMm
        val top = LayoutSolver.topEdge(layout)
        return (0 until TOOLBAR_CURVE_SAMPLES).map { i ->
            val x = w * i.toDouble() / (TOOLBAR_CURVE_SAMPLES - 1)
            doubleArrayOf(x, top + canopyWaveHeightMm(x / w))
        }
    }

    // -------------------------------------------------------------- learning

    private data class Tap(val slot: String, val x: Double, val y: Double, val time: Long)
    private var lastTap: Tap? = null
    private var deletedTap: Tap? = null

    /**
     * A character key was pressed. [ownerPrior]: 0 left half, 1 right half, -1 unknown.
     * [strainRaw] comes from the motion sensors (NaN if unavailable).
     */
    fun recordTap(slot: String, x: Double, y: Double, orientation: Double, timeMs: Long, strainRaw: Double, isLetter: Boolean) {
        if (!prefs.learning) return
        val k = bySlot[slot] ?: return
        val owner = when (mode) {
            Mode.SPLIT -> k.cluster
            Mode.ONE_LEFT -> 0
            Mode.ONE_RIGHT -> 1
            Mode.FULL -> -1
        }
        val pR = classify(slot, x, y, orientation, timeMs)
        model.recordTap(slot, x, y, k.x, k.y, params.pitchX, params.pitchY, strainRaw, pR, left, right)
        if (isLetter) {
            val d = deletedTap
            if (d != null && timeMs - d.time < 3000 && d.slot != slot) {
                val dk = bySlot[d.slot]
                if (dk != null && hypot(dk.x - k.x, dk.y - k.y) <= 1.7 * params.pitchX) {
                    // they meant THIS key when they hit the other one
                    model.recordMiss(slot, d.x, d.y, k.x, k.y, params.pitchX, params.pitchY)
                }
            }
            deletedTap = null
            lastTap = Tap(slot, x, y, timeMs)
        } else {
            lastTap = null
        }
    }

    /** Probability that the right thumb made this tap. */
    fun classify(slot: String, x: Double, y: Double, orientation: Double, timeMs: Long): Double {
        val k = bySlot[slot]
        val owner = when (mode) {
            Mode.SPLIT -> k?.cluster ?: -1
            Mode.ONE_LEFT -> 0
            Mode.ONE_RIGHT -> 1
            Mode.FULL -> -1
        }
        val w = display.widthMm
        return classifier.classify(x, y, timeMs.toDouble(), orientation, w / 2, w, owner)
    }

    /** The slot that types [ch] (for space in split mode, the half nearer [x]). */
    fun slotForChar(ch: Char, x: Double): String? {
        val c = ch.lowercaseChar()
        if (c == ' ') {
            if (bySlot.containsKey(Templates.SPACE)) return Templates.SPACE
            val l = bySlot[Templates.SPACE_L]
            val r = bySlot[Templates.SPACE_R]
            if (l == null || r == null) return l?.slot ?: r?.slot
            return if (kotlin.math.abs(x - l.x) <= kotlin.math.abs(x - r.x)) l.slot else r.slot
        }
        for ((slot, cap) in Pages.letters) if (cap.kind == KeyKind.CHAR && cap.label.length == 1 && cap.label[0] == c && bySlot.containsKey(slot)) return slot
        return null
    }

    /** Adds typing-test taps, each already labelled with the key that was meant. */
    fun ingestLabeled(samples: List<TrainActivity.Labeled>) {
        for (s in samples) {
            val k = bySlot[s.slot] ?: continue
            model.recordTap(s.slot, s.x, s.y, k.x, k.y, params.pitchX, params.pitchY, s.strain, s.pRight, left, right)
        }
    }

    /** Runs up to [steps] tuning passes right away (after a typing test). Returns keys moved. */
    fun tuneNow(steps: Int): Int {
        var moved = 0
        for (i in 0 until steps) {
            val m = tuneIfDue(force = true)
            if (m == 0) break
            moved = maxOf(moved, m)
        }
        save()
        return moved
    }

    /** Backspace pressed: the previous letter was probably a miss. */
    fun noteDelete(timeMs: Long) {
        val l = lastTap
        if (l != null && timeMs - l.time < 2500) {
            model.undoLast(l.slot)
            deletedTap = l.copy(time = timeMs)
        }
        lastTap = null
    }

    /** Tunes the visible layout if enough evidence piled up. Returns how many keys moved. */
    fun tuneIfDue(force: Boolean = false): Int {
        if (!prefs.learning || prefs.freeze || layout.isEmpty()) return 0
        if (!force && model.tapsSinceTune < TUNE_EVERY) return 0
        model.personalise(specs)
        val targets = model.proposeTargets(layout, base, mode, left, right, params.pitchX, params.pitchY)
        if (targets.isEmpty()) {
            model.tapsSinceTune = 0
            return 0
        }
        val solved = LayoutSolver.solve(specs, mode, left, right, model.fieldL, model.fieldR, params, layout, targets)
        val old = HashMap<String, Placed>()
        for (q in layout) old[q.slot] = q
        // Only keys with evidence move; everything else stays exactly where the user knows it is.
        val pinned = solved.map { q ->
            val o = old[q.slot]
            if (o != null && !targets.containsKey(q.slot)) o.copy() else q
        }.toTypedArray()
        val committed = model.commit(layout, pinned, params.pitchX)
        var moved = 0
        for (q in committed) {
            val o = old[q.slot] ?: continue
            if (hypot(q.x - o.x, q.y - o.y) > 0.25) moved++
        }
        prev = layout
        layout = committed
        tunes++
        index()
        save()
        return moved
    }

    fun undoTune(): Boolean {
        val p = prev ?: return false
        layout = p
        prev = null
        index()
        save()
        return true
    }

    fun resetToBase() {
        base?.let { b -> layout = b.map { it.copy() }.toTypedArray() }
        prev = null
        model.stats.clear()
        index()
        save()
    }

    fun save() {
        if (layout.isEmpty()) return
        if (loadedVersion != prefs.ergoVersion) return // stale: someone else changed the fit
        try {
            saveUnchecked()
        } catch (_: Exception) {
            // never let persistence problems break typing
        }
    }

    private fun saveUnchecked() {
        val o = store.load(posture.id)
        val modes = o.optJSONObject("modes") ?: JSONObject()
        val md = JSONObject()
        md.put("sig", signature())
        md.put("cur", ErgoStore.placedToJson(layout))
        base?.let { md.put("base", ErgoStore.placedToJson(it)) }
        prev?.let { md.put("prev", ErgoStore.placedToJson(it)) }
        md.put("tunes", tunes)
        md.put("taps", model.totalTaps)
        if (!model.sensorMean.isNaN()) md.put("sensorMean", model.sensorMean)
        md.put("fieldL", ErgoStore.fromDoubles(model.fieldL.toArray()))
        md.put("fieldR", ErgoStore.fromDoubles(model.fieldR.toArray()))
        val stats = JSONObject()
        for ((k, v) in model.stats) stats.put(k, ErgoStore.fromDoubles(v.toArray()))
        md.put("stats", stats)
        modes.put(mode.name, md)
        o.put("modes", modes)
        store.save(posture.id, o)
    }

    companion object {
        const val TUNE_EVERY = 150

        fun defaultMode(d: DisplayMm): Mode = if (d.widthMm < 100) Mode.FULL else Mode.SPLIT

        fun modeFor(prefs: Prefs, p: Posture, d: DisplayMm): Mode {
            val name = prefs.modeFor(p.id, defaultMode(d).name)
            val m = try { Mode.valueOf(name) } catch (e: Exception) { defaultMode(d) }
            // a split keyboard needs room for two halves
            return if (m == Mode.SPLIT && d.widthMm < 95) Mode.FULL else m
        }

        /** Modes offered by the layout button, in cycling order. */
        fun modeCycle(d: DisplayMm): List<Mode> =
            if (d.widthMm < 95) listOf(Mode.FULL, Mode.ONE_RIGHT, Mode.ONE_LEFT)
            else listOf(Mode.SPLIT, Mode.ONE_RIGHT, Mode.ONE_LEFT, Mode.FULL)

        fun paramsFor(prefs: Prefs, d: DisplayMm, m: Mode, reserveMm: Double): LayoutSolver.Params {
            val w = d.widthMm
            val h = d.heightMm
            val s = prefs.keyScale.toDouble()
            val hs = prefs.keyHeight.toDouble()
            val narrow = w < 100
            var px = when (m) {
                Mode.FULL -> min(7.4 * s, (w - 2.4) / 10.15)
                Mode.SPLIT -> min(8.6 * s, (w - 2.4 - 12) / 13.0)
                Mode.ONE_LEFT, Mode.ONE_RIGHT ->
                    if (narrow) min(6.8 * s, (w - 2.4) / 10.6) else min(7.6 * s, (w * 0.72) / 10.6)
            }
            px = Geo.clamp(px, 4.5, 12.0)
            var py = px * (if (narrow) 1.34 else 1.16) * hs
            val maxFrac = if (h > w) 0.40 else 0.50
            val areaH = h * maxFrac
            py = min(py, areaH / 4.35)
            val p = LayoutSolver.Params()
            p.pitchX = px
            p.pitchY = py
            p.xMin = 1.2
            p.xMax = w - 1.2
            p.yMin = reserveMm
            p.yMax = reserveMm + areaH
            p.comfortWeight = prefs.sculpt.toDouble()
            p.strainWeight = 1.0
            // Build 15: solver toggles from Prefs (convergingRows / verticalCenterSpace).
            // These MUST be set here (not only on engine.params after the fact) so
            // signature() sees them and a toggle change invalidates the stored layout.
            p.convergingRows = prefs.convergingRows
            p.verticalCenterSpace = prefs.verticalCenterSpace
            return p
        }
    }
}

// ------------------------------------------------------------------ reach arcs (Build 15, item 2)
// Public result types for ErgoEngine.reachArcs(). Coordinates are display-frame
// mm (origin bottom-left, y up), as [x, y] double arrays — the same convention
// as LayoutSolver.Placed and KeyCells.Result. These replace Gemini's
// Ergo.PadHull / Ergo.ReachArcsResult, which were built on Gemini's SolvedLayout,
// Cell and Templates.Half types and cannot be used with the real code.

/** One thumb's reach-shaped pad outline. */
data class ReachPad(
    /** True = right thumb's pad. */
    val right: Boolean,
    /** Thumb pivot, mm. */
    val pivotXMm: Double,
    val pivotYMm: Double,
    /** Radial scale applied to the smoothed reach arc (clamped 1.00–1.20). */
    val scaleFactor: Double,
    /** Closed outline, mm: outer reach curve out, inner hub curve back. */
    val outlineMm: List<DoubleArray>,
    /** Largest distance from an inner-column key centre to the pad edge, mm
     *  (done-criterion target <= ~4.0mm, about 25dp at 6.3px/mm). */
    val innerEdgeMaxDistMm: Double,
)

/** Both reach pads plus the toolbar curve and canopy wave, built once per layout. */
data class ReachArcs(
    val leftPad: ReachPad,
    val rightPad: ReachPad,
    /** Toolbar lower boundary, mm, sampled x = 0..board width. */
    val toolbarCurveMm: List<DoubleArray>,
    /** Canopy upper boundary (C1 wave), mm, sampled x = 0..board width:
     *  LayoutSolver.topEdge(layout) + [canopyWaveHeightMm]. */
    val canopyWaveMm: List<DoubleArray>,
)

/** Reach-pad tuning constants (Gemini's values, ported verbatim). */
private const val REACH_PAD_MARGIN_MM = 1.6
private const val REACH_PAD_SCALE_MIN = 1.00
private const val REACH_PAD_SCALE_MAX = 1.20
private const val REACH_ARC_SAMPLES = 32
private const val PAD_ANGLE_SAMPLES = 28
private const val TOOLBAR_CURVE_SAMPLES = 25
private const val TOOLBAR_CURVE_GAP_MM = 1.2
/** Wave-canopy profile (C1, Dec 8): height of the canopy's upper edge above
 *  the top-row top edge, mm, at fractions of the board width. One long
 *  asymmetric sweep — crest left of centre, dipping right of centre,
 *  lifting again at the right edge — traced from the top-shape mockups'
 *  shape C ("wave canopy"). Not a straight line, not a plain curve, not a
 *  quadratic with a centre and stems: the sweep is the shape's signature.
 *  Shared by split and folded; the folded wave keeps the same asymmetry. */
private val CANOPY_WAVE_T = doubleArrayOf(0.0, 0.14, 0.32, 0.53, 0.74, 0.89, 1.0)
private val CANOPY_WAVE_H_MM = doubleArrayOf(10.0, 20.0, 23.0, 16.0, 9.0, 13.0, 6.0)
/** Highest canopy point + 1mm margin; the view sizes the top space from
 *  this so the crest always fits. */
const val CANOPY_PEAK_MM = 24.0
/** How far the canopy's lower edge extends below the toolbar curve, mm —
 *  the canopy overlaps the pads by this much so no slit of app shows at
 *  the junction (replaces the old bridge rects). */
const val CANOPY_OVERLAP_MM = 1.3
/** Hug-the-inner-keys (Dec 8): angular width of the envelope -> reach-arc
 *  blend above the inner column, and the key-envelope sampling window in
 *  units of the pad's angular sample spacing. */
private const val REACH_PAD_HUG_FADE_DEGREES = 10.0
private const val REACH_PAD_ENVELOPE_WINDOW_SPACINGS = 1.5

/** Pure result of [buildReachPadGeometry]: the pad outline plus the two
 *  numbers the item-2 done criteria assert on. */
data class ReachPadGeometry(
    /** Unclamped radial scale the reach arc needs (design band 1.00-1.20).
     *  The clamped value is vacuous (always in range by construction), so
     *  the test asserts this one. */
    val requiredScale: Double,
    /** Clamped scale actually applied to the reach arc. */
    val scaleFactor: Double,
    /** Closed outline, mm: outer curve out, inner hub curve back. */
    val outlineMm: List<DoubleArray>,
    /** Largest distance from an inner-column key centre to the pad edge, mm
     *  (done-criterion target <= 4.5mm, about 25dp at 6.3px/mm). */
    val innerEdgeMaxDistMm: Double,
)

/** Full-size rotated-rect corners of a Placed slot, mm, y-up (BL, BR, TR, TL). */
fun capCornersMm(q: Placed): List<DoubleArray> {
    val c = kotlin.math.cos(q.rot)
    val s = kotlin.math.sin(q.rot)
    val hw = q.w / 2
    val hh = q.h / 2
    val local = arrayOf(
        doubleArrayOf(-hw, -hh), doubleArrayOf(hw, -hh),
        doubleArrayOf(hw, hh), doubleArrayOf(-hw, hh),
    )
    return local.map { (lx, ly) -> doubleArrayOf(q.x + lx * c - ly * s, q.y + lx * s + ly * c) }
}

/** Linear interpolation of a reach arc's radius at local angle phi (radians). */
private fun interpolateArcRadius(arc: List<ThumbProfile.ArcPoint>, phi: Double, fallback: Double): Double {
    if (arc.isEmpty()) return fallback
    if (phi <= arc.first().phi) return arc.first().radius
    if (phi >= arc.last().phi) return arc.last().radius
    for (i in 0 until arc.lastIndex) {
        val a0 = arc[i]
        val a1 = arc[i + 1]
        if (phi in a0.phi..a1.phi) {
            val span = a1.phi - a0.phi
            val u = if (kotlin.math.abs(span) < 1e-6) 0.0 else (phi - a0.phi) / span
            return a0.radius + u * (a1.radius - a0.radius)
        }
    }
    return fallback
}

/** Height of the canopy's upper edge above the top-row top edge, mm, at
 *  board fraction [t] (0 = left edge, 1 = right edge). Catmull-Rom through
 *  the shape-C control points, so the sweep is smooth with no straight
 *  segments and no kinks at the control points. */
fun canopyWaveHeightMm(t: Double): Double {
    val tc = t.coerceIn(0.0, 1.0)
    val n = CANOPY_WAVE_T.size
    if (tc <= CANOPY_WAVE_T[0]) return CANOPY_WAVE_H_MM[0]
    if (tc >= CANOPY_WAVE_T[n - 1]) return CANOPY_WAVE_H_MM[n - 1]
    var i = 0
    while (i < n - 2 && tc > CANOPY_WAVE_T[i + 1]) i++
    val t0 = CANOPY_WAVE_T[i]
    val t1 = CANOPY_WAVE_T[i + 1]
    val u = (tc - t0) / (t1 - t0)
    val p0 = CANOPY_WAVE_H_MM[(i - 1).coerceAtLeast(0)]
    val p1 = CANOPY_WAVE_H_MM[i]
    val p2 = CANOPY_WAVE_H_MM[i + 1]
    val p3 = CANOPY_WAVE_H_MM[(i + 2).coerceAtMost(n - 1)]
    // Catmull-Rom.
    val u2 = u * u
    val u3 = u2 * u
    return 0.5 * ((2 * p1) + (-p0 + p2) * u + (2 * p0 - 5 * p1 + 4 * p2 - p3) * u2 +
        (-p0 + 3 * p1 - 3 * p2 + p3) * u3)
}

/**
 * Builds one thumb's reach pad outline — the pure geometry behind
 * [ErgoEngine.reachArcs], shared with the JVM item-2 test so the test
 * asserts the real construction instead of a mirror of it.
 *
 * Hug-the-inner-keys (Garrett's Dec 8 decision): the pad's outer edge
 * follows the inner-column keys' contour at ~4mm instead of leaving the
 * smoothed reach arc 10-20mm outside them. The pad is an annular sector
 * around the pivot, and the inner keys sit mid-annulus, so a pure reach
 * arc can never meet the <= 4.5mm inner-clearance target. The edge is
 * therefore the key envelope (farthest key corner + [REACH_PAD_MARGIN_MM]
 * near each sample angle) below the inner column, blended back to the
 * scaled reach arc above it over [REACH_PAD_HUG_FADE_DEGREES] with a
 * smoothstep, and never allowed to cut inside the envelope — the pad
 * still encloses every key with at least the margin to spare. The hub
 * curve and the valley between the pads are unchanged.
 *
 * The scale is redefined to match: it sizes ONLY the reach-arc portion,
 * from the corners above the hug zone. Hug-zone corners are enclosed by
 * the envelope, so they no longer size the arc — under the old definition
 * the inner keys forced scales of 1.22-1.23 on narrow-reach profiles,
 * outside the 1.00-1.20 design band; the redefined scale is 1.02-1.09
 * across the three test profile variants.
 *
 * @param profile the thumb's profile (pivot + local angles via
 *  [ThumbProfile.localPhi] / [ThumbProfile.pointAt]).
 * @param baseArc the smoothed reach arc ([ThumbProfile.reachArc]).
 * @param halfKeys every key of this half.
 * @param innerKeys per row, the key nearest the board centre (the inner
 *  column: T/G/B on the left, Y/H/N on the right).
 */
fun buildReachPadGeometry(
    profile: ThumbProfile,
    baseArc: List<ThumbProfile.ArcPoint>,
    halfKeys: List<Placed>,
    innerKeys: List<Placed>,
    boardW: Double,
    boardH: Double,
): ReachPadGeometry {
    val meanBaseRadius = baseArc.map { it.radius }.average().coerceAtLeast(1.0)
    if (halfKeys.isEmpty()) {
        val outline = baseArc.map { doubleArrayOf(it.x, it.y) }
        return ReachPadGeometry(1.0, 1.0, outline, 0.0)
    }
    // Per-corner radius (+margin) and local angle.
    var minPhi = Double.POSITIVE_INFINITY
    var maxPhi = Double.NEGATIVE_INFINITY
    val cornerD = ArrayList<Double>()
    val cornerPhi = ArrayList<Double>()
    for (q in halfKeys) {
        for (c in capCornersMm(q)) {
            cornerD.add(Geo.hypot(c[0] - profile.pivotX, c[1] - profile.pivotY) + REACH_PAD_MARGIN_MM)
            cornerPhi.add(profile.localPhi(c[0], c[1]))
            minPhi = minOf(minPhi, cornerPhi.last())
            maxPhi = maxOf(maxPhi, cornerPhi.last())
        }
    }
    // Hug-zone top: highest angle reached by any inner-key corner. The
    // farthest corner sits ~2 deg above its centre angle, so the centre
    // angle alone would leave that corner in the reach zone.
    val phiHugHi = innerKeys.flatMap { capCornersMm(it) }
        .maxOfOrNull { profile.localPhi(it[0], it[1]) } ?: minPhi
    // Scale sizes only the reach-arc portion: corners above the hug zone.
    var requiredScale = 1.02
    for (i in cornerD.indices) {
        if (cornerPhi[i] > phiHugHi) {
            requiredScale = maxOf(requiredScale, cornerD[i] / interpolateArcRadius(baseArc, cornerPhi[i], meanBaseRadius))
        }
    }
    val scale = Geo.clamp(requiredScale, REACH_PAD_SCALE_MIN, REACH_PAD_SCALE_MAX)
    // Sample angles over the keys' angular span (+/- pad angle slack).
    val padAngleSlack = Math.toRadians(3.5)
    val aStart = minPhi - padAngleSlack
    val aEnd = maxPhi + padAngleSlack
    val spacing = (aEnd - aStart) / (PAD_ANGLE_SAMPLES - 1)
    val phis = DoubleArray(PAD_ANGLE_SAMPLES) { aStart + (aEnd - aStart) * it / (PAD_ANGLE_SAMPLES - 1) }
    // Key envelope per sample: farthest key corner (+margin) within
    // +/-1.5 sample spacings. Samples with no corner nearby take the
    // nearest defined value, so the edge never steps out to the reach arc
    // where there are no keys to cover.
    val env = DoubleArray(PAD_ANGLE_SAMPLES) { Double.NEGATIVE_INFINITY }
    for (i in 0 until PAD_ANGLE_SAMPLES) {
        for (j in cornerD.indices) {
            if (kotlin.math.abs(cornerPhi[j] - phis[i]) <= REACH_PAD_ENVELOPE_WINDOW_SPACINGS * spacing) {
                env[i] = maxOf(env[i], cornerD[j])
            }
        }
    }
    for (i in 0 until PAD_ANGLE_SAMPLES) {
        if (env[i] == Double.NEGATIVE_INFINITY) {
            var best = Double.NEGATIVE_INFINITY
            var bestD = Double.POSITIVE_INFINITY
            for (j in 0 until PAD_ANGLE_SAMPLES) {
                if (env[j] != Double.NEGATIVE_INFINITY) {
                    val d = kotlin.math.abs(j - i).toDouble()
                    if (d < bestD) { bestD = d; best = env[j] }
                }
            }
            env[i] = if (best == Double.NEGATIVE_INFINITY) Double.NaN else best
        }
    }
    // Blend envelope -> reach arc above the inner column (smoothstep over
    // the fade), and never let the blend cut inside the envelope: the pad
    // must enclose every key.
    val fade = Math.toRadians(REACH_PAD_HUG_FADE_DEGREES)
    val outerCurve = ArrayList<DoubleArray>(PAD_ANGLE_SAMPLES)
    for (i in 0 until PAD_ANGLE_SAMPLES) {
        val rReach = interpolateArcRadius(baseArc, phis[i], meanBaseRadius) * scale
        val rEnv = if (env[i].isNaN()) rReach else env[i]
        val t = ((phis[i] - phiHugHi) / fade).coerceIn(0.0, 1.0)
        val w = 1.0 - (t * t * (3.0 - 2.0 * t))
        val r = maxOf(w * rEnv + (1.0 - w) * rReach, rEnv)
        val p = profile.pointAt(phis[i], r)
        outerCurve.add(doubleArrayOf(Geo.clamp(p[0], 0.0, boardW), Geo.clamp(p[1], 0.0, boardH)))
    }
    // Inner hub curve near the pivot, traced back so the outline closes
    // along the bottom instead of cutting straight across the top.
    val innerRadius = maxOf(10.0, meanBaseRadius * scale * 0.34)
    val innerCurve = ArrayList<DoubleArray>(PAD_ANGLE_SAMPLES)
    for (i in PAD_ANGLE_SAMPLES - 1 downTo 0) {
        val p = profile.pointAt(phis[i], innerRadius)
        innerCurve.add(doubleArrayOf(Geo.clamp(p[0], 0.0, boardW), Geo.clamp(p[1], 0.0, boardH)))
    }
    val hull = ArrayList<DoubleArray>(outerCurve.size + innerCurve.size)
    hull.addAll(outerCurve)
    hull.addAll(innerCurve)
    // Max distance from the inner-column keys to the nearest pad edge
    // (done-criterion target <= ~4.0mm).
    var maxInnerClearance = 0.0
    for (k in innerKeys) {
        var nearest = Double.POSITIVE_INFINITY
        for (hPt in hull) {
            val d = Geo.hypot(hPt[0] - k.x, hPt[1] - k.y) - k.w * 0.5
            if (d < nearest) nearest = d
        }
        if (nearest > maxInnerClearance) maxInnerClearance = nearest
    }
    return ReachPadGeometry(requiredScale, scale, hull, maxOf(0.0, maxInnerClearance))
}
