package com.garrietta.crescent

import android.content.Context
import com.garrietta.crescent.core.AdaptiveModel
import com.garrietta.crescent.core.Geo
import com.garrietta.crescent.core.KeyCells
import com.garrietta.crescent.core.KeyFit
import com.garrietta.crescent.core.KeySpec
import com.garrietta.crescent.core.PadChoice
import com.garrietta.crescent.core.LayoutSolver
import com.garrietta.crescent.core.StrainField
import com.garrietta.crescent.core.TapLabeler
import com.garrietta.crescent.core.Templates
import com.garrietta.crescent.core.ThumbClassifier
import com.garrietta.crescent.core.ThumbProfile
import com.garrietta.crescent.core.TuneAdvisor
import com.garrietta.crescent.core.TypingStats
import com.garrietta.crescent.core.WordLearner
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.min

typealias Placed = LayoutSolver.Placed
typealias Mode = LayoutSolver.Mode

/**
 * One JSON file per posture: thumb profiles, layouts and learned typing data.
 *
 * The keyboard saves its learning in the background ([saveModeLater]) so hiding it never
 * waits on the disk; every other read or write first lets queued saves finish, so
 * nothing reads a file that is about to change or overwrites a save still in flight.
 */
class ErgoStore(private val context: Context) {
    private fun file(postureId: String) = File(context.filesDir, "ergo_$postureId.json")

    fun load(postureId: String): JSONObject {
        awaitWrites()
        return loadNow(postureId)
    }

    private fun loadNow(postureId: String): JSONObject = try {
        val f = file(postureId)
        if (f.exists()) JSONObject(f.readText()) else JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }

    fun save(postureId: String, o: JSONObject) {
        awaitWrites()
        saveNow(postureId, o)
    }

    /** Replaces one keyboard mode's data in the background; the rest of the file is kept. */
    fun saveModeLater(postureId: String, mode: String, data: JSONObject) {
        writer.execute {
            val o = loadNow(postureId)
            val modes = o.optJSONObject("modes") ?: JSONObject()
            modes.put(mode, data)
            o.put("modes", modes)
            saveNow(postureId, o)
        }
    }

    private fun saveNow(postureId: String, o: JSONObject) {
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
        awaitWrites()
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
        @Volatile private var writerThread: Thread? = null
        private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "crescent-fit-writer").also { writerThread = it }
        }

        /** Waits (briefly) for queued background saves; a no-op on the writer itself. */
        private fun awaitWrites() {
            if (Thread.currentThread() === writerThread) return
            try {
                writer.submit(Runnable {}).get(2, java.util.concurrent.TimeUnit.SECONDS)
            } catch (_: Exception) {
            }
        }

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
    /**
     * Typing-test taps per slot, in the key's own frame (u along the row, v up, mm pairs), for
     * the fitted key shapes. Kept across re-solves (an aim habit relative to a key outlives small
     * layout changes) and re-expressed whenever a key moves; dropped for a key that changes half.
     */
    private val fitSamples = HashMap<String, DoubleArray>()
    private val fitHalf = HashMap<String, Int>()
    /** Key shapes fitted to the typing test's taps; null when there are none. */
    var fitted: KeyFit.Result? = null; private set
    /** Behaviour tracking for this layout: hits, misses and where they land, swipe outcomes (no text). */
    var behavior = TypingStats(); private set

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
        specs = Templates.forMode(m, prefs.splitRows, prefs.splitShared)
        loadModeData()
        loadedKey = key
        return true
    }

    // Covers the layout switches and Templates.VERSION in every mode, so a switch flip
    // or template change re-solves instead of restoring a layout made for the old one.
    private fun signature(): String = String.format(
        Locale.US, "%.2f|%.2f|%.1f|%.1f|%.1f|%.1f|%.2f|%b|%s|t%d|s%d|c%b|v%b%s",
        params.pitchX, params.pitchY, params.xMin, params.xMax, params.yMin, params.yMax, params.comfortWeight, calibrated,
        prefs.splitRows.joinToString(","), Templates.VERSION, LayoutSolver.VERSION,
        params.convergingRows, params.verticalCenterSpace,
        // only a shared letter (split keyboard) changes it, so layouts saved before sharing still load
        if (mode == Mode.SPLIT && prefs.splitShared.any { it }) "|b" + prefs.splitShared.joinToString("") { if (it) "1" else "0" } else "",
    )

    private fun loadModeData() {
        val o = store.load(posture.id)
        val md = o.optJSONObject("modes")?.optJSONObject(mode.name)
        model = AdaptiveModel(left, right)
        // behaviour stats outlive re-solves: they describe the person, keyed by slot
        behavior = TypingStats.load(md?.optString("behavior", null))
        tunes = 0
        prev = null
        base = null
        var restored: Array<Placed>? = null
        fitSamples.clear()
        fitHalf.clear()
        md?.optJSONObject("fit")?.let { fit ->
            val it = fit.keys()
            while (it.hasNext()) {
                val slot = it.next()
                val a = ErgoStore.toDoubles(fit.optJSONArray(slot)) ?: continue
                if (a.size < 3) continue
                fitHalf[slot] = a[0].toInt()
                fitSamples[slot] = a.copyOfRange(1, a.size - (a.size - 1) % 2)
            }
        }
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
        // a key that moved to the other half starts over: its taps came from the other thumb
        for (q in layout) {
            val h = fitHalf[q.slot] ?: continue
            if (h != q.cluster) {
                fitSamples.remove(q.slot)
                fitHalf.remove(q.slot)
            }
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
        fitted = fitFor(fitSamples, freq)
        // tiles take the fitted shapes' positions and sizes, so the two key styles agree
        tiles = try {
            val gap = min(KeyGeometry.CAP_GAP_MM, 0.06 * params.pitchY)
            KeyCells.compute(KeyFit.effective(layout, fitted, gap), freq, mode == Mode.SPLIT, params.pitchX, params.pitchY)
        } catch (_: Exception) {
            null
        }
    }

    private fun fitFor(samples: Map<String, DoubleArray>, freq: Map<String, Double>): KeyFit.Result? {
        if (samples.isEmpty() || layout.isEmpty()) return null
        return try {
            val gap = min(KeyGeometry.CAP_GAP_MM, 0.06 * params.pitchY)
            KeyFit.fit(layout, samples, freq, mode == Mode.SPLIT, gap, params.pitchX)
        } catch (_: Exception) {
            null
        }
    }

    fun relativeFreq(): Map<String, Double> {
        val freq = HashMap<String, Double>()
        var total = 0.0
        for (k in specs) total += k.freq
        val mean = if (specs.isNotEmpty()) total / specs.size else 1.0
        for (k in specs) freq[k.slot] = k.freq / mean
        return freq
    }

    /** Moves the stored taps of every key that moved, so they stay where they physically landed. */
    private fun reexpress(old: Map<String, Placed>, now: Array<Placed>) {
        for (q in now) {
            val o = old[q.slot] ?: continue
            val uv = fitSamples[q.slot] ?: continue
            if (o.x == q.x && o.y == q.y && o.rot == q.rot) continue
            val out = DoubleArray(uv.size)
            var i = 0
            while (i + 1 < uv.size) {
                val w = KeyFit.toWorld(o, uv[i], uv[i + 1])
                val l = KeyFit.toLocal(q, w[0], w[1])
                out[i] = l[0]
                out[i + 1] = l[1]
                i += 2
            }
            fitSamples[q.slot] = out
        }
    }

    fun placed(slot: String): Placed? = bySlot[slot]

    /** What to draw. As keycaps, keys fan out around the thumb that types them. */
    fun visualLayout(caps: Boolean): Array<Placed> = layout

    /** Top edge of the keys (mm above the display bottom). */
    fun topEdgeMm(): Double = LayoutSolver.topEdge(layout)

    // -------------------------------------------------------------- reach-shaped pads
    //
    //  - a key's half is Placed.cluster in SPLIT mode, else the side of the board
    //    centre its centre is on;
    //  - keycap corners come from the full w x h rotated slot, so a pad encloses it;
    //  - the inner keys are, per row, the key nearest the board centre on that half;
    //  - the toolbar base is LayoutSolver.topEdge(layout); angles are the profile's
    //    local phi (radians).

    /** Reach-shaped pads for the engine's current layout. */
    fun reachArcs(): ReachArcs = reachArcs(layout, tiles)

    /** Reach-shaped pads for an explicit layout / tile set. */
    fun reachArcs(layout: Array<Placed>, tiles: KeyCells.Result?): ReachArcs {
        val w = display.widthMm
        val leftKeys = layout.filter { if (mode == Mode.SPLIT) it.cluster == 0 else it.x < w / 2 }
        val rightKeys = layout.filter { if (mode == Mode.SPLIT) it.cluster == 1 else it.x >= w / 2 }
        val leftPad = buildScaledReachPad(right = false, left, leftKeys)
        val rightPad = buildScaledReachPad(right = true, right, rightKeys)
        return ReachArcs(leftPad, rightPad)
    }

    /**
     * Smallest reach-shaped pad around [profile]'s pivot enclosing every key
     * in [halfKeys] — see [buildReachPadGeometry]. The outer edge hugs the
     * inner-column keys: it follows the inner keys' contour at ~4mm instead of leaving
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

    /** Where taps on this key centre and how they spread: {offX, offY, varXX, varYY, varXY, n} (mm). */
    fun touchModelMm(slot: String): DoubleArray = model.touchModel(slot, params.pitchX, params.pitchY)

    // -------------------------------------------------------------- learning
    //
    // Letters are learned a word at a time (WordLearner decides what each tap was
    // meant for); other keys - space, enter, punctuation - straight away.

    /**
     * Feeds a tap to the thumb classifier (in order, every tap) and returns the
     * probability the right thumb made it.
     */
    fun observe(slot: String, x: Double, y: Double, orientation: Double, timeMs: Long): Double =
        classify(slot, x, y, orientation, timeMs)

    /** A tap on a key that isn't a letter: it was meant for the key it hit. */
    fun learnKey(slot: String, x: Double, y: Double, pRight: Double, strainRaw: Double) {
        if (!prefs.learning) return
        val k = bySlot[slot] ?: return
        model.recordTap(slot, x, y, k.x, k.y, params.pitchX, params.pitchY, strainRaw, pRight, left, right)
        keepForShape(k, x, y)
    }

    /** New everyday taps the key shapes haven't been refitted to yet. */
    private var shapeTapsPending = 0

    /** Everyday taps shape the keys too, in every posture, not only the typing test's. */
    private fun keepForShape(k: Placed, x: Double, y: Double) {
        if (prefs.freeze || !x.isFinite() || !y.isFinite()) return
        var arr = (fitSamples[k.slot] ?: DoubleArray(0)) + KeyFit.toLocal(k, x, y)
        if (arr.size > 2 * FIT_KEEP) arr = arr.copyOfRange(arr.size - 2 * FIT_KEEP, arr.size)
        fitSamples[k.slot] = arr
        fitHalf[k.slot] = k.cluster
        shapeTapsPending++
    }

    /**
     * Refits the key shapes to everyday typing, off the main thread, once enough new taps
     * have come in (between typing sessions, so shapes never change under the thumbs).
     * [done] runs on the main thread when new shapes are in place.
     */
    fun refitShapes(exec: java.util.concurrent.Executor, done: () -> Unit) {
        if (shapeTapsPending < REFIT_EVERY || layout.isEmpty() || prefs.freeze) return
        shapeTapsPending = 0
        val lay = layout
        val samples = HashMap(fitSamples)
        val freq = relativeFreq()
        val split = mode == Mode.SPLIT
        val gap = min(KeyGeometry.CAP_GAP_MM, 0.06 * params.pitchY)
        val pitchX = params.pitchX
        val pitchY = params.pitchY
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        exec.execute {
            try {
                val f = KeyFit.fit(lay, samples, freq, split, gap, pitchX)
                val t = KeyCells.compute(KeyFit.effective(lay, f, gap), freq, split, pitchX, pitchY)
                main.post {
                    // only if nothing re-laid the keys meanwhile
                    if (layout === lay) {
                        fitted = f
                        tiles = t
                        done()
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    /** Labelled letter taps from finished words. */
    fun learnWords(samples: List<WordLearner.Sample>) {
        if (!prefs.learning || samples.isEmpty()) return
        for (s in samples) {
            val t = s.tap
            val hit = bySlot[t.slot] ?: continue
            if (!s.miss) {
                behavior.hit(t.slot)
                model.recordTap(t.slot, t.x, t.y, hit.x, hit.y, params.pitchX, params.pitchY, t.strain, t.pRight, left, right, s.weight)
                if (s.weight >= 0.5) keepForShape(hit, t.x, t.y)
                continue
            }
            val meant = slotForChar(s.intended, t.x)?.let { bySlot[it] } ?: continue
            behavior.miss(meant.slot, t.slot)
            // a tap that landed far from the key it was for is a slip, not evidence of aim
            if (hypot(meant.x - t.x, meant.y - t.y) > 1.7 * params.pitchX) continue
            if (hypot(meant.x - hit.x, meant.y - hit.y) > 1.7 * params.pitchX) continue
            model.recordMiss(meant.slot, t.x, t.y, meant.x, meant.y, params.pitchX, params.pitchY, s.weight)
            // the tap belongs to the key it was meant for: that key's shape grows toward it
            keepForShape(meant, t.x, t.y)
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
        // a letter on both halves: the key nearer the tap
        var best: Placed? = null
        for ((slot, cap) in Pages.letters) {
            if (cap.kind != KeyKind.CHAR || cap.label.length != 1 || cap.label[0] != c) continue
            val q = bySlot[slot] ?: continue
            if (best == null || kotlin.math.abs(x - q.x) < kotlin.math.abs(x - best.x)) best = q
        }
        return best?.slot
    }

    /**
     * The typing test's labeller for the current layout: which slot types each character, the
     * space slots, the pitch, and whether the keyboard is split.
     */
    fun labeler(): TapLabeler {
        val chars = HashMap<Char, String>()
        for ((slot, cap) in Pages.letters) {
            // a letter on both halves is listed by its first key; the labeler finds the twin
            if (cap.kind == KeyKind.CHAR && cap.label.length == 1 && bySlot.containsKey(slot) && !slot.endsWith(Templates.TWIN)) {
                chars[cap.label[0].lowercaseChar()] = slot
            }
        }
        val spaces = listOf(Templates.SPACE, Templates.SPACE_L, Templates.SPACE_R).filter { bySlot.containsKey(it) }.toTypedArray()
        return TapLabeler(HashMap(bySlot), chars, spaces, params.pitchX, mode == Mode.SPLIT)
    }

    /**
     * Adds the typing test's taps. Only aim evidence counts (hits, near misses, accidental
     * Backspaces beside the meant key); slips and reaches to the other half never do.
     */
    fun ingestTest(samples: List<TapLabeler.Sample>) {
        for (s in samples) {
            if (!s.aim() || !s.x.isFinite() || !s.y.isFinite()) continue
            val k = bySlot[s.slot] ?: continue
            model.recordTap(s.slot, s.x, s.y, k.x, k.y, params.pitchX, params.pitchY, s.strain, s.pRight, left, right)
            val uv = KeyFit.toLocal(k, s.x, s.y)
            var arr = (fitSamples[s.slot] ?: DoubleArray(0)) + uv
            if (arr.size > 2 * FIT_KEEP) arr = arr.copyOfRange(arr.size - 2 * FIT_KEEP, arr.size)
            fitSamples[s.slot] = arr
            fitHalf[s.slot] = k.cluster
        }
        index()
    }

    /** The fitted shapes the test's taps would give, without keeping them. */
    fun previewFit(samples: List<TapLabeler.Sample>): KeyFit.Result? {
        val all = HashMap<String, DoubleArray>()
        for ((k, v) in fitSamples) all[k] = v
        for (s in samples) {
            if (!s.aim() || !s.x.isFinite() || !s.y.isFinite()) continue
            val k = bySlot[s.slot] ?: continue
            all[s.slot] = (all[s.slot] ?: DoubleArray(0)) + KeyFit.toLocal(k, s.x, s.y)
        }
        return fitFor(all, relativeFreq())
    }

    /** What the test measured that bears on which half each split letter belongs on. */
    fun padEvidence(results: List<TapLabeler.Result>): PadChoice.Evidence {
        val reaches = HashMap<Char, Int>()
        val pm = HashMap<Char, IntArray>()
        val sides = HashMap<Char, IntArray>()
        val same = ArrayList<Long>()
        val cross = ArrayList<Long>()
        for (r in results) {
            for (s in r.samples) {
                val c = s.meant.lowercaseChar()
                if (!c.isLetter()) continue
                // which thumb went for it: the half the tap landed on
                if (s.kind == TapLabeler.HIT || s.kind == TapLabeler.MISS || s.kind == TapLabeler.REACH) {
                    bySlot[s.tapped]?.let { t -> sides.getOrPut(c) { IntArray(2) }[if (t.cluster == 1) 1 else 0]++ }
                }
                when (s.kind) {
                    TapLabeler.REACH -> reaches[c] = (reaches[c] ?: 0) + 1
                    TapLabeler.HIT -> {
                        val a = pm.getOrPut(c) { IntArray(2) }
                        a[0]++
                    }
                    TapLabeler.MISS, TapLabeler.BACKSPACE -> {
                        val a = pm.getOrPut(c) { IntArray(2) }
                        a[0]++
                        a[1]++
                    }
                }
            }
            for (p in r.pairs) if (p.padA == p.padB) same.add(p.dt) else cross.add(p.dt)
        }
        return PadChoice.Evidence(reaches, pm, same, cross, sides)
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
        reexpress(old, committed)
        tunes++
        behavior.fade(BEHAVIOR_FADE)
        index()
        save()
        return moved
    }

    // -------------------------------------------------------------- AI layout review

    /**
     * What the AI review is shown for this layout: geometry and per-key statistics only (see
     * [TuneAdvisor]); letters label the keys, no text or words are included.
     */
    fun reviewSnapshot(): TuneAdvisor.Snapshot {
        val s = TuneAdvisor.Snapshot()
        s.posture = posture.id
        s.mode = mode.name
        s.pitchX = params.pitchX
        s.pitchY = params.pitchY
        s.keyScale = prefs.keyScale.toDouble()
        s.keyHeight = prefs.keyHeight.toDouble()
        s.sculpt = prefs.sculpt.toDouble()
        if (mode == Mode.SPLIT) s.splitRows = prefs.splitRows
        s.letters = behavior.letters()
        s.accuracy = behavior.accuracy()
        s.swipes = behavior.swipes()
        s.swipeAccuracy = behavior.swipeAccuracy()
        var strainMean = 0.0
        var strainN = 0
        for (q in layout) {
            val k = model.stats[q.slot] ?: continue
            if (k.strainN >= 6) { strainMean += k.strainSum / k.strainN; strainN++ }
        }
        if (strainN > 0) strainMean /= strainN
        for (q in layout) {
            val cap = Pages.letters[q.slot] ?: continue
            if (cap.kind != KeyKind.CHAR || cap.label.length != 1 || !cap.label[0].isLetter()) continue
            val ki = TuneAdvisor.KeyInfo()
            ki.slot = q.slot
            ki.label = cap.label[0].lowercaseChar()
            ki.half = if (mode == Mode.SPLIT) q.cluster else -1
            ki.x = q.x
            ki.y = q.y
            ki.w = q.w
            ki.h = q.h
            ki.rotDeg = Math.toDegrees(q.rot)
            val st = model.stats[q.slot]
            if (st != null && st.n > 0) {
                ki.taps = st.n
                ki.aimDx = st.sx / st.n
                ki.aimDy = st.sy / st.n
                if (st.vn > 0) {
                    val vx = st.sxx / st.vn - ki.aimDx * ki.aimDx
                    val vy = st.syy / st.vn - ki.aimDy * ki.aimDy
                    ki.spread = kotlin.math.sqrt(kotlin.math.max(0.0, vx + vy))
                }
                if (st.strainN >= 6 && strainMean > 0) ki.strain = (st.strainSum / st.strainN) / strainMean
            }
            behavior.keys[q.slot]?.let { r ->
                ki.missRate = r.missRate()
                val n = r.hits + r.misses
                r.missedTo.maxByOrNull { it.value }?.let { (to, c) ->
                    if (n > 0 && c >= 2) {
                        // slot/letter, e.g. "r0c3/r"
                        ki.missedMostTo = to + "/" + (Pages.letters[to]?.label ?: "?")
                        ki.missedMostRate = c / n
                    }
                }
            }
            s.keys.add(ki)
        }
        return s
    }

    /**
     * Moves keys by the AI review's (already validated) offsets, through the same solver, step
     * limit and drift bound as everyday tuning, so it is undoable with [undoTune]. Returns how
     * many keys moved.
     */
    fun applyAdvice(moves: Map<String, DoubleArray>): Int {
        if (prefs.freeze || layout.isEmpty() || moves.isEmpty()) return 0
        val baseMap = HashMap<String, Placed>()
        base?.forEach { baseMap[it.slot] = it }
        val targets = HashMap<String, DoubleArray>()
        val lim = AdaptiveModel.MAX_DRIFT * params.pitchX
        for ((slot, d) in moves) {
            val q = bySlot[slot] ?: continue
            if (d.size < 2 || !d[0].isFinite() || !d[1].isFinite()) continue
            var tx = q.x + d[0]
            var ty = q.y + d[1]
            val b = baseMap[slot]
            if (b != null) {
                val dx = tx - b.x
                val dy = ty - b.y
                val dd = hypot(dx, dy)
                if (dd > lim) {
                    tx = b.x + dx * lim / dd
                    ty = b.y + dy * lim / dd
                }
            }
            targets[slot] = doubleArrayOf(tx, ty)
        }
        if (targets.isEmpty()) return 0
        val solved = LayoutSolver.solve(specs, mode, left, right, model.fieldL, model.fieldR, params, layout, targets)
        val old = HashMap<String, Placed>()
        for (q in layout) old[q.slot] = q
        val pinned = solved.map { q ->
            val o = old[q.slot]
            if (o != null && !targets.containsKey(q.slot)) o.copy() else q
        }.toTypedArray()
        val committed = model.commit(layout, pinned, params.pitchX)
        var moved = 0
        for (q in committed) {
            val o = old[q.slot] ?: continue
            if (hypot(q.x - o.x, q.y - o.y) > 0.05) moved++
        }
        if (moved == 0) return 0
        prev = layout
        layout = committed
        reexpress(old, committed)
        tunes++
        index()
        save()
        return moved
    }

    fun undoTune(): Boolean {
        val p = prev ?: return false
        reexpress(HashMap(bySlot), p)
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
        fitSamples.clear()
        fitHalf.clear()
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
        val fit = JSONObject()
        for ((k, v) in fitSamples) {
            val a = DoubleArray(v.size + 1)
            a[0] = (fitHalf[k] ?: bySlot[k]?.cluster ?: 0).toDouble()
            System.arraycopy(v, 0, a, 1, v.size)
            fit.put(k, ErgoStore.fromDoubles(a))
        }
        md.put("fit", fit)
        md.put("behavior", behavior.save())
        store.saveModeLater(posture.id, mode.name, md)
    }

    companion object {
        const val TUNE_EVERY = 150
        /** Typing-test taps kept per key for its fitted shape (the newest). */
        const val FIT_KEEP = 120
        /** Everyday taps between shape refits. */
        const val REFIT_EVERY = 60
        /** How much behaviour evidence is kept at each tune (older habits fade). */
        const val BEHAVIOR_FADE = 0.85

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
            // set here, not only on engine.params later, so signature() sees them
            p.convergingRows = prefs.convergingRows
            p.verticalCenterSpace = prefs.verticalCenterSpace
            return p
        }
    }
}

// ------------------------------------------------------------------ reach arcs
// Result types for ErgoEngine.reachArcs(). Coordinates are display-frame mm
// (origin bottom-left, y up), as [x, y] arrays, like LayoutSolver.Placed.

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

/** Both reach pads, built once per layout. */
data class ReachArcs(
    val leftPad: ReachPad,
    val rightPad: ReachPad,
)

/** Room kept around the keys by a pad's edge, mm; public because the view's toolbar band lines up with it. */
const val REACH_PAD_MARGIN_MM = 1.6
private const val REACH_PAD_SCALE_MIN = 1.00
private const val REACH_PAD_SCALE_MAX = 1.20
private const val REACH_ARC_SAMPLES = 32
private const val PAD_ANGLE_SAMPLES = 28
/** Hug-the-inner-keys (Dec 8): angular width of the envelope -> reach-arc
 *  blend above the inner column, and the key-envelope sampling window in
 *  units of the pad's angular sample spacing. */
private const val REACH_PAD_HUG_FADE_DEGREES = 10.0
private const val REACH_PAD_ENVELOPE_WINDOW_SPACINGS = 1.5

/** Pure result of [buildReachPadGeometry]: the pad outline plus the two numbers its tests check. */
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

/**
 * Builds one thumb's reach pad outline — the pure geometry behind
 * [ErgoEngine.reachArcs], shared with the JVM test so it checks the real
 * construction.
 *
 * Hug the inner keys: the pad's outer edge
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
