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

    private fun signature(): String = String.format(
        Locale.US, "%.2f|%.2f|%.1f|%.1f|%.1f|%.1f|%.2f|%b|%s|t%d",
        params.pitchX, params.pitchY, params.xMin, params.xMax, params.yMin, params.yMax, params.comfortWeight, calibrated,
        prefs.splitRows.joinToString(","), if (mode == Mode.SPLIT) Templates.VERSION else 0,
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
    fun visualLayout(caps: Boolean): Array<Placed> =
        if (caps) LayoutSolver.fanned(layout, mode, left, right) else layout

    /** Top edge of the keys (mm above the display bottom). */
    fun topEdgeMm(): Double = LayoutSolver.topEdge(layout)

    fun hitOffsetMm(slot: String): DoubleArray = model.hitOffset(slot, params.pitchX, params.pitchY)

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
            return p
        }
    }
}
