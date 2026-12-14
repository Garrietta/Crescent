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
import com.garrietta.crescent.core.TestHistory
import com.garrietta.crescent.core.Templates
import com.garrietta.crescent.core.ThumbClassifier
import com.garrietta.crescent.core.ReachFit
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
    private fun testsFile(postureId: String) = File(context.filesDir, "tests_$postureId.json")

    // ------------------------------------------------------------------ typing test history

    /** Every typing test kept for this screen, oldest first (at most [TestHistory.KEEP]). */
    fun tests(postureId: String): MutableList<TestHistory.Test> {
        val out = ArrayList<TestHistory.Test>()
        val a = try {
            val f = testsFile(postureId)
            if (f.exists()) JSONArray(f.readText()) else JSONArray()
        } catch (_: Exception) {
            JSONArray()
        }
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { testFromJson(it) }?.let { out.add(it) }
        return out
    }

    /** The raw stored test log for this screen (for the export). */
    fun testsJson(postureId: String): JSONArray = try {
        val f = testsFile(postureId)
        if (f.exists()) JSONArray(f.readText()) else JSONArray()
    } catch (_: Exception) {
        JSONArray()
    }

    fun addTest(postureId: String, t: TestHistory.Test) {
        val all = tests(postureId)
        all.add(t)
        while (all.size > TestHistory.KEEP) all.removeAt(0)
        writeTests(postureId, all)
    }

    /** Marks the test started at [time] as applied, with what it changed. */
    fun markApplied(postureId: String, time: Long, outcome: String) {
        val all = tests(postureId)
        val t = all.lastOrNull { it.time == time } ?: return
        t.applied = true
        t.outcome = outcome
        writeTests(postureId, all)
    }

    private fun writeTests(postureId: String, all: List<TestHistory.Test>) {
        val a = JSONArray()
        for (t in all) a.put(testToJson(t))
        try {
            testsFile(postureId).writeText(a.toString())
        } catch (_: Exception) {
        }
    }

    private fun r2(v: Double): Double = if (v.isNaN()) Double.NaN else Math.round(v * 100) / 100.0

    private fun testToJson(t: TestHistory.Test): JSONObject {
        val o = JSONObject()
        o.put("time", t.time)
        o.put("mode", t.mode)
        o.put("split", JSONArray().apply { t.split.forEach { put(it) } })
        o.put("shared", JSONArray().apply { t.shared.forEach { put(it) } })
        if (!t.wpm.isNaN()) o.put("wpm", r2(t.wpm))
        if (!t.accuracy.isNaN()) o.put("accuracy", r2(t.accuracy))
        o.put("hits", t.hits)
        o.put("misses", t.misses)
        o.put("slips", t.slips)
        o.put("reaches", t.reaches)
        o.put("applied", t.applied)
        o.put("outcome", t.outcome)
        // taps: [meant, kind, half, x, y, keyX, keyY, ms], keys: "meant>tapped"
        val taps = JSONArray()
        val keys = JSONArray()
        for (p in t.taps) {
            val row = JSONArray()
            row.put(p.meant.code)
            row.put(p.kind)
            row.put(p.half)
            for (v in doubleArrayOf(p.x, p.y, p.kx, p.ky)) row.put(if (v.isNaN()) JSONObject.NULL else r2(v))
            row.put(p.t)
            taps.put(row)
            keys.put(p.slot + ">" + p.tapped)
        }
        o.put("taps", taps)
        o.put("keys", keys)
        val pairs = JSONArray()
        for (pr in t.pairs) pairs.put(JSONArray().apply { put(pr[0]); put(pr[1]); put(pr[2]) })
        o.put("pairs", pairs)
        return o
    }

    private fun testFromJson(o: JSONObject): TestHistory.Test? = try {
        val t = TestHistory.Test()
        t.time = o.optLong("time")
        t.mode = o.optString("mode", "")
        o.optJSONArray("split")?.let { a -> if (a.length() == 3) t.split = IntArray(3) { a.optInt(it) } }
        o.optJSONArray("shared")?.let { a -> if (a.length() == 3) t.shared = BooleanArray(3) { a.optBoolean(it) } }
        t.wpm = o.optDouble("wpm", Double.NaN)
        t.accuracy = o.optDouble("accuracy", Double.NaN)
        t.hits = o.optInt("hits")
        t.misses = o.optInt("misses")
        t.slips = o.optInt("slips")
        t.reaches = o.optInt("reaches")
        t.applied = o.optBoolean("applied")
        t.outcome = o.optString("outcome", "")
        val taps = o.optJSONArray("taps") ?: JSONArray()
        val keys = o.optJSONArray("keys") ?: JSONArray()
        for (i in 0 until taps.length()) {
            val row = taps.optJSONArray(i) ?: continue
            val p = TestHistory.Tap()
            p.meant = row.optInt(0).toChar()
            p.kind = row.optInt(1)
            p.half = row.optInt(2, -1)
            p.x = row.optDouble(3, Double.NaN)
            p.y = row.optDouble(4, Double.NaN)
            p.kx = row.optDouble(5, Double.NaN)
            p.ky = row.optDouble(6, Double.NaN)
            p.t = row.optLong(7)
            val k = keys.optString(i, ">").split(">", limit = 2)
            p.slot = k.getOrElse(0) { "" }
            p.tapped = k.getOrElse(1) { "" }
            t.taps.add(p)
        }
        o.optJSONArray("pairs")?.let { a ->
            for (i in 0 until a.length()) {
                val pr = a.optJSONArray(i) ?: continue
                t.pairs.add(longArrayOf(pr.optLong(0), pr.optLong(1), pr.optLong(2)))
            }
        }
        t
    } catch (_: Exception) {
        null
    }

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
        // a fresh setup starts the typing tests' reach adjustments over
        o.remove("leftSetup")
        o.remove("rightSetup")
        o.remove("reachSummary")
        o.remove("reachRev")
        o.remove("reachMemory2")
        save(postureId, o)
    }

    /** What the last applied typing test measured and moved, per thumb, for this keyboard mode. */
    fun reachMemory(postureId: String, mode: String): Pair<ReachFit.Memory?, ReachFit.Memory?> {
        val m = load(postureId).optJSONObject("reachMemory2")?.optJSONObject(mode) ?: return null to null
        return ReachFit.Memory.fromArray(toDoubles(m.optJSONArray("left"))) to
            ReachFit.Memory.fromArray(toDoubles(m.optJSONArray("right")))
    }

    /** A thumb without a new memory (nothing to correct this time) keeps its last one. */
    fun saveReachMemory(postureId: String, mode: String, left: ReachFit.Memory?, right: ReachFit.Memory?) {
        val o = load(postureId)
        val all = o.optJSONObject("reachMemory2") ?: JSONObject()
        val m = all.optJSONObject(mode) ?: JSONObject()
        left?.let { m.put("left", fromDoubles(it.toArray())) }
        right?.let { m.put("right", fromDoubles(it.toArray())) }
        all.put(mode, m)
        o.put("reachMemory2", all)
        save(postureId, o)
    }

    /** How many times typing tests (or a reset) changed this posture's thumb profiles. */
    fun reachRev(postureId: String): Int = load(postureId).optInt("reachRev", 0)

    /** What the typing tests have changed about reach and position here, or "" (never changed). */
    fun reachSummary(postureId: String): String =
        load(postureId).let { if (it.has("leftSetup")) it.optString("reachSummary", "") else "" }

    /**
     * Stores thumb profiles corrected by a typing test. The profiles from setup are kept aside
     * the first time, so the adjustments can be reset. Returns the new revision.
     */
    fun saveReach(postureId: String, left: ThumbProfile, right: ThumbProfile, summary: String): Int {
        val o = load(postureId)
        if (!o.has("leftSetup")) {
            o.opt("left")?.let { o.put("leftSetup", it) }
            o.opt("right")?.let { o.put("rightSetup", it) }
        }
        o.put("left", fromDoubles(left.toArray()))
        o.put("right", fromDoubles(right.toArray()))
        val rev = o.optInt("reachRev", 0) + 1
        o.put("reachRev", rev)
        o.put("reachSummary", summary)
        o.put("reachAt", System.currentTimeMillis())
        save(postureId, o)
        return rev
    }

    /** Puts the profiles from setup back (layouts re-fit to them). False when nothing was adjusted. */
    fun resetReach(postureId: String): Boolean {
        val o = load(postureId)
        if (!o.has("leftSetup")) return false
        o.put("left", o.get("leftSetup"))
        o.opt("rightSetup")?.let { o.put("right", it) }
        o.remove("leftSetup")
        o.remove("rightSetup")
        o.remove("reachSummary")
        o.remove("reachMemory2")
        o.put("reachRev", o.optInt("reachRev", 0) + 1)
        save(postureId, o)
        return true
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
    /** Revision of the typing tests' reach adjustments (part of the layout signature once non-zero). */
    var reachRev = 0; private set
    /** Behaviour tracking for this layout: hits, misses and where they land, swipe outcomes (no text). */
    var behavior = TypingStats(); private set

    val pitchX: Double get() = params.pitchX
    val pitchY: Double get() = params.pitchY
    val canUndo: Boolean get() = prev != null

    /** Rebuilds state if the posture, mode, settings or reserved bottom area changed. */
    /**
     * Loads the layout for the current screen and mode. [force] reloads even when nothing
     * changed, without saving first: for going back after a layout failed to open (the engine
     * may hold half of the failed one, which must not be saved over anything).
     */
    fun refresh(reserveMm: Double, force: Boolean = false): Boolean {
        val p = Posture.current(context)
        val d = DisplayMm.of(context)
        val m = modeFor(prefs, p, d)
        val key = String.format(Locale.US, "%s|%s|%d|%.1f|%dx%d", p.id, m.name, prefs.ergoVersion, reserveMm, d.widthPx, d.heightPx)
        if (!force && key == loadedKey && layout.isNotEmpty()) return false
        // If settings or setup changed the data on disk (version bump), theirs wins: don't overwrite it.
        if (!force && loadedKey.isNotEmpty() && loadedVersion == prefs.ergoVersion) save()
        loadedKey = ""
        loadedVersion = prefs.ergoVersion
        posture = p
        display = d
        mode = m
        val (l, r) = store.profiles(p.id)
        reachRev = store.reachRev(p.id)
        calibrated = l != null && r != null && l.calibrated && r.calibrated
        left = l ?: ThumbProfile.defaults(false, d.widthMm, d.heightMm)
        right = r ?: ThumbProfile.defaults(true, d.widthMm, d.heightMm)
        classifier.setOrientations(left.touchOrientation, right.touchOrientation)
        classifier.reset()
        params = paramsFor(prefs, d, m, reserveMm)
        specs = Templates.forMode(m, prefs.splitRowsFor(p.id), prefs.splitSharedFor(p.id))
        loadModeData()
        loadedKey = key
        return true
    }

    // Covers the layout switches and Templates.VERSION in every mode, so a switch flip
    // or template change re-solves instead of restoring a layout made for the old one.
    private fun signature(): String = baseSignature() + (if (reachRev > 0) "|r$reachRev" else "") // thumb profiles adjusted by a typing test

    /** A saved signature without its reach revision. */
    private fun withoutReach(sig: String): String = sig.replace(Regex("\\|r\\d+$"), "")

    /**
     * Everything a signature says except key pitch, the split (which letters each thumb gets)
     * and the reach revision: what must match for a saved layout to be re-fitted rather than
     * solved afresh.
     */
    private fun shapeKey(sig: String): String = withoutReach(sig).split("|")
        .filterIndexed { i, f -> i >= 2 && i != 8 && !Regex("^b[01]+$").matches(f) }
        .joinToString("|")

    /** Pitch (x, y) a signature was made with. */
    private fun pitchOf(sig: String): DoubleArray? {
        val p = sig.split("|")
        if (p.size < 2) return null
        val x = p[0].toDoubleOrNull() ?: return null
        val y = p[1].toDoubleOrNull() ?: return null
        return if (x > 0 && y > 0) doubleArrayOf(x, y) else null
    }

    /**
     * The saved layout can be re-fitted rather than solved afresh: only the thumb profiles
     * changed (a typing test, or a reach reset), key size by at most 10% (a typing test's size
     * step), and/or a split letter changed halves. Learning is kept (for keys that stay on their
     * half).
     */
    private fun refittable(saved: String): Boolean {
        val now = signature()
        if (saved == now || shapeKey(saved) != shapeKey(now)) return false
        val p = pitchOf(saved) ?: return false
        val rx = params.pitchX / p[0]
        val ry = params.pitchY / p[1]
        return rx in 0.9..1.1 && ry in 0.9..1.1
    }

    private fun baseSignature(): String = String.format(
        Locale.US, "%.2f|%.2f|%.1f|%.1f|%.1f|%.1f|%.2f|%b|%s|t%d|s%d|c%b|v%b%s",
        params.pitchX, params.pitchY, params.xMin, params.xMax, params.yMin, params.yMax, params.comfortWeight, calibrated,
        prefs.splitRowsFor(posture.id).joinToString(","), Templates.VERSION, LayoutSolver.VERSION,
        params.convergingRows, params.verticalCenterSpace,
        // only a shared letter (split keyboard) changes it, so layouts saved before sharing still load
        prefs.splitSharedFor(posture.id).let { sh -> if (mode == Mode.SPLIT && sh.any { it }) "|b" + sh.joinToString("") { if (it) "1" else "0" } else "" },
    )

    /** The saved layout was made for other thumb profiles or key size (and is being re-fitted to these). */
    private var refit = false
    private var savedPitch: DoubleArray? = null

    /** Keys spread or drawn in by (sx, sy) about the centre of their half, as a warm start for a new key size. */
    private fun scaledAboutHalves(keys: Array<Placed>, sx: Double, sy: Double): Array<Placed> {
        val cx = HashMap<Int, Double>()
        val cy = HashMap<Int, Double>()
        val n = HashMap<Int, Int>()
        for (q in keys) {
            cx[q.cluster] = (cx[q.cluster] ?: 0.0) + q.x
            cy[q.cluster] = (cy[q.cluster] ?: 0.0) + q.y
            n[q.cluster] = (n[q.cluster] ?: 0) + 1
        }
        return keys.map { q ->
            val m = n[q.cluster] ?: 1
            val mx = (cx[q.cluster] ?: q.x) / m
            val my = (cy[q.cluster] ?: q.y) / m
            q.copy().also {
                it.x = mx + (q.x - mx) * sx
                it.y = my + (q.y - my) * sy
                it.w = q.w * sx
                it.h = q.h * sy
            }
        }.toTypedArray()
    }

    private fun loadModeData() {
        refit = false
        savedPitch = null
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
            val saved = md.optString("sig")
            // only the thumb profiles changed (a typing test elsewhere, or a reach reset): keep what was learned
            refit = refittable(saved)
            if (refit) savedPitch = pitchOf(saved)
            if (saved == signature() || refit) {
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
        if (restored != null && base != null && refit) {
            // re-fit to the changed reach / size / split from where the keys were: keys that stay
            // on their half start where they were (touches keep their place, learning kept); a
            // letter that changed halves (or a new second key) starts where a fresh fit puts it
            val sp = savedPitch
            val scaled = if (sp == null) restored else scaledAboutHalves(restored, params.pitchX / sp[0], params.pitchY / sp[1])
            val fl = if (model.fieldL.samples() > 50) model.fieldL else null
            val fr = if (model.fieldR.samples() > 50) model.fieldR else null
            val fresh = LayoutSolver.solve(specs, mode, left, right, fl, fr, params, null, null)
            val old = HashMap<String, Placed>()
            for (q in restored) old[q.slot] = q
            val start = LayoutSolver.carryOver(fresh, scaled)
            val refitted = LayoutSolver.solve(specs, mode, left, right, fl, fr, params, start, null)
            // when a letter changed halves, only its row (on both halves) makes room for it: every
            // other row stays exactly where it was learned. A reach or size change re-fits it all.
            val solved = if (LayoutSolver.splitChanged(fresh, restored)) LayoutSolver.keepUnchangedRows(refitted, scaled) else refitted
            // a key now typed by the other thumb starts its learning over
            for (q in solved) {
                val o = old[q.slot]
                if (o == null || o.cluster != q.cluster) model.stats.remove(q.slot)
            }
            val kept = restored.filter { o -> solved.any { it.slot == o.slot && it.cluster == o.cluster } }.toTypedArray()
            model.rebase(kept, solved)
            reexpress(old, solved)
            layout = solved
            base = solved.map { it.copy() }.toTypedArray()
            prev = null
        } else if (restored != null && restored.size == specs.size && base != null) {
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

    /**
     * Keeps this typing test in the screen's test history (every labelled tap with where its key
     * was, the timing pairs, the scores) so later tests and the AI review build on it. Returns it.
     */
    fun recordTest(results: List<TapLabeler.Result>, wpm: Double, accuracy: Double, startedAt: Long): TestHistory.Test {
        val t = TestHistory.Test()
        t.time = startedAt
        t.mode = mode.name
        t.split = prefs.splitRowsFor(posture.id)
        t.shared = prefs.splitSharedFor(posture.id)
        t.wpm = wpm
        t.accuracy = accuracy
        var t0 = Long.MAX_VALUE
        for (r in results) for (s in r.samples) if (s.time in 1 until t0) t0 = s.time
        for (r in results) {
            t.hits += r.hits
            t.misses += r.misses
            t.slips += r.slips
            t.reaches += r.reaches
            for (s in r.samples) {
                val p = TestHistory.Tap()
                p.meant = s.meant
                p.slot = s.slot ?: ""
                p.tapped = s.tapped ?: ""
                p.kind = s.kind
                p.x = s.x
                p.y = s.y
                bySlot[p.slot]?.let { k -> p.kx = k.x; p.ky = k.y }
                p.half = if (mode == Mode.SPLIT) bySlot[p.tapped]?.cluster?.coerceIn(0, 1) ?: -1 else -1
                p.t = if (t0 != Long.MAX_VALUE && s.time >= t0) s.time - t0 else 0
                t.taps.add(p)
            }
            for (pr in r.pairs) t.pairs.add(longArrayOf(pr.padA.toLong(), pr.padB.toLong(), pr.dt))
        }
        try { store.addTest(posture.id, t) } catch (_: Exception) {}
        return t
    }

    /** This screen's typing tests, oldest first. */
    fun testHistory(): List<TestHistory.Test> = try { store.tests(posture.id) } catch (_: Exception) { emptyList() }

    /**
     * Which half each split letter belongs on, from the recent split-keyboard tests on this screen
     * taken together ([TestHistory.WINDOW] of them), not one test.
     */
    fun padHistoryEvidence(): PadChoice.Evidence =
        TestHistory.padEvidence(testHistory(), TestHistory.WINDOW, prefs.splitRowsFor(posture.id))

    fun markTestApplied(time: Long, outcome: String) {
        try { store.markApplied(posture.id, time, outcome) } catch (_: Exception) {}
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

    // -------------------------------------------------------------- typing test: reach and position

    /** Which thumb types a key: the half it is on (split), the one thumb, or the learned mix (full width). */
    private fun pRightOf(q: Placed): Double = when (mode) {
        Mode.SPLIT -> if (q.cluster == 1) 1.0 else 0.0
        Mode.ONE_LEFT -> 0.0
        Mode.ONE_RIGHT -> 1.0
        Mode.FULL -> specs.firstOrNull { it.slot == q.slot }?.pRight ?: 0.5
    }

    /**
     * What a typing test's taps say about the whole hand (see [ReachFit]): each thumb's shift,
     * reach and turn, and key width / row height. Uses the aimed taps (hits and near misses).
     */
    fun reachFit(samples: List<TapLabeler.Sample>, currentTest: Long = 0L): ReachFit.Result {
        val taps = ArrayList<ReachFit.Tap>()
        for (s in samples) {
            if (!s.aim() || !s.x.isFinite() || !s.y.isFinite()) continue
            val k = bySlot[s.slot] ?: continue
            val pr = if (mode == Mode.FULL) s.pRight.coerceIn(0.0, 1.0) else pRightOf(k)
            taps.add(ReachFit.Tap(s.slot, k.x, k.y, s.x, s.y, pr))
        }
        val res = ReachFit.fit(taps, left, right, params.pitchX, params.pitchY)
        // compare with the last applied test: hold back what followed the keys when they moved -
        // judged by how far the keys really moved since then (from the test history), not by
        // what was planned (a move can be undone, or added to, in between)
        var (ml, mr) = try { store.reachMemory(posture.id, mode.name) } catch (_: Exception) { null to null }
        val moved = try { keysMovedSincePreviousTest(currentTest) } catch (_: Exception) { null }
        if (moved != null) {
            moved[0]?.let { a -> ml = ml?.realized(a[0], a[1]) }
            moved[1]?.let { a -> mr = mr?.realized(a[0], a[1]) }
        }
        res.left?.learnFrom(ml, left)
        res.right?.learnFrom(mr, right)
        return res
    }

    /**
     * How far each thumb's keys really moved (mean, mm) between the previous typing test in this
     * mode and now: from where each key was during that test (kept in the history) to where it is.
     * [left, right]; an entry is null when that test had no keys of that thumb.
     */
    private fun keysMovedSincePreviousTest(currentTest: Long): Array<DoubleArray?>? {
        val prev = testHistory().lastOrNull { it.mode == mode.name && it.time != currentTest } ?: return null
        val was = HashMap<String, DoubleArray>() // slot -> sum x, sum y, n
        for (p in prev.taps) {
            if (p.kx.isNaN() || p.ky.isNaN() || p.slot.isEmpty()) continue
            val a = was.getOrPut(p.slot) { DoubleArray(3) }
            a[0] += p.kx; a[1] += p.ky; a[2]++
        }
        val sum = Array(2) { DoubleArray(3) }
        for ((slot, a) in was) {
            val k = bySlot[slot] ?: continue
            val side = if (pRightOf(k) >= 0.5) 1 else 0
            sum[side][0] += k.x - a[0] / a[2]
            sum[side][1] += k.y - a[1] / a[2]
            sum[side][2]++
        }
        return Array(2) { i -> if (sum[i][2] > 0) doubleArrayOf(sum[i][0] / sum[i][2], sum[i][1] / sum[i][2]) else null }
    }

    /** The profiles, parameters and layout a reach fit gives (nothing is kept). */
    private class ReachPlan(val left: ThumbProfile, val right: ThumbProfile, val params: LayoutSolver.Params,
                            val keyWidth: Float, val keyHeight: Float, val layout: Array<Placed>)

    private fun planReach(fit: ReachFit.Result, damp: Boolean = true): ReachPlan? {
        if (layout.isEmpty()) return null
        val d = if (damp) fit.damped(params.pitchX) else fit
        if (d.isEmpty()) return null
        val nl = d.left?.apply(left) ?: left
        val nr = d.right?.apply(right) ?: right
        val kw = (prefs.keyWidth * d.widthScale.toFloat()).coerceIn(0.85f, 1.25f)
        val kh = (prefs.keyHeight * d.heightScale.toFloat()).coerceIn(0.85f, 1.25f)
        val oldW = prefs.keyWidth
        val oldH = prefs.keyHeight
        prefs.keyWidth = kw
        prefs.keyHeight = kh
        val np = try {
            paramsFor(prefs, display, mode, params.yMin)
        } finally {
            prefs.keyWidth = oldW
            prefs.keyHeight = oldH
        }
        // every key moves where its thumb's taps say, then the solver re-fits rows and spacing to
        // the corrected reach (with those positions as targets, so it keeps the move)
        val start = layout.map { q ->
            val m = d.move(left, right, q.x, q.y, pRightOf(q))
            q.copy().also { it.x += m[0]; it.y += m[1] }
        }.toTypedArray()
        val targets = HashMap<String, DoubleArray>()
        for (q in start) targets[q.slot] = doubleArrayOf(q.x, q.y)
        val fl = if (model.fieldL.samples() > 50) model.fieldL else null
        val fr = if (model.fieldR.samples() > 50) model.fieldR else null
        val solved = LayoutSolver.solve(specs, mode, nl, nr, fl, fr, np, start, targets)
        return ReachPlan(nl, nr, np, kw, kh, solved)
    }

    /**
     * Moves whole halves (or the whole keyboard) by the AI review's validated shifts: the thumb's
     * profile moves with them and the layout re-fits around it, as a typing test's reach fit does
     * (learning kept, touches keep their place). [0] left thumb, [1] right thumb, mm. Returns
     * whether anything moved.
     */
    fun applyShift(shifts: Map<Int, DoubleArray>): Boolean {
        if (prefs.freeze || layout.isEmpty() || shifts.isEmpty()) return false
        val r = ReachFit.Result()
        shifts[0]?.let { r.left = ReachFit.shiftOnly(false, it[0], it[1]) }
        shifts[1]?.let { r.right = ReachFit.shiftOnly(true, it[0], it[1]) }
        val plan = try { planReach(r, damp = false) } catch (_: Exception) { null } ?: return false
        val old = HashMap<String, Placed>()
        for (q in layout) old[q.slot] = q
        model.rebase(layout, plan.layout)
        reexpress(old, plan.layout)
        left = plan.left
        right = plan.right
        params = plan.params
        layout = plan.layout
        base = plan.layout.map { it.copy() }.toTypedArray()
        prev = null
        val parts = shifts.entries.joinToString("; ") { (h, d) ->
            String.format(Locale.US, "%s %.1f mm %s, %.1f mm %s", if (h == 0) "left" else "right",
                kotlin.math.abs(d[0]), if (d[0] >= 0) "right" else "left", kotlin.math.abs(d[1]), if (d[1] >= 0) "up" else "down")
        }
        reachRev = store.saveReach(posture.id, plan.left, plan.right, "AI review moved $parts")
        index()
        save()
        return true
    }

    /** Where the keys would be after this reach fit, for the typing test's preview. */
    fun previewReach(fit: ReachFit.Result): Array<Placed>? = try { planReach(fit)?.layout } catch (_: Exception) { null }

    /** Plain-language lines about what a reach fit changes (the damped amounts one test applies). */
    fun describeReach(fit: ReachFit.Result): List<String> {
        val d = fit.damped(params.pitchX)
        val out = ArrayList<String>()
        fun name(slot: String): String? {
            val cap = Pages.letters[slot] ?: return null
            return when (cap.kind) {
                KeyKind.SPACE -> "space"
                KeyKind.ENTER -> "enter"
                KeyKind.DELETE -> "backspace"
                KeyKind.CHAR -> if (cap.label.length == 1 && cap.label[0].isLetter()) cap.label.uppercase() else null
                else -> null
            }
        }
        // the far end names letters; the near end also space / enter / backspace, which sit closest to the thumb
        fun letters(f: ReachFit.ThumbFit, profile: ThumbProfile, far: Boolean): String {
            val mine = layout.filter { q ->
                val n = name(q.slot)
                n != null && (far.not() || n.length == 1) && (if (f.right) pRightOf(q) >= 0.5 else pRightOf(q) < 0.5)
            }.sortedBy { profile.radius(it.x, it.y) }
            val pick = (if (far) mine.takeLast(3).reversed() else mine.take(3)).mapNotNull { name(it.slot) }.distinct()
            return pick.joinToString(", ")
        }
        // aim that followed the keys when they last moved: the touch targets take a little of it
        // (up to ReachFit.heldCap); anything more moves the keys, whatever its cause
        for (m in listOfNotNull(fit.left, fit.right)) {
            val hx = m.heldX(params.pitchX)
            val hy = m.heldY(params.pitchX)
            val held = hypot(hx, hy)
            if (held < 0.3) continue
            val who = when (mode) {
                Mode.SPLIT -> if (m.right) "Right half" else "Left half"
                Mode.FULL -> if (m.right) "Right thumb" else "Left thumb"
                else -> "Keyboard"
            }
            val dirs = ArrayList<String>()
            if (kotlin.math.abs(m.dx) >= 0.3) dirs.add(if (m.dx > 0) "right" else "left")
            if (kotlin.math.abs(m.dy) >= 0.3) dirs.add(if (m.dy > 0) "high" else "low")
            val total = hypot(m.dx, m.dy)
            out.add(if (total - held < 0.3) String.format(Locale.US,
                "%s: taps land %.1f mm %s of the keys wherever they are, so the touch targets take it and the keys stay put",
                who, total, dirs.joinToString(" and ").ifEmpty { "off" })
            else String.format(Locale.US,
                "%s: taps land %.1f mm %s of the keys; %.1f mm of that followed the keys when they last moved (the touch " +
                    "targets take that part), the keys move for the rest",
                who, total, dirs.joinToString(" and ").ifEmpty { "off" }, held))
        }
        for (f in listOfNotNull(d.left, d.right)) {
            val profile = if (f.right) right else left
            val who = when (mode) {
                Mode.SPLIT -> if (f.right) "Right half" else "Left half"
                Mode.FULL -> if (f.right) "Right thumb" else "Left thumb"
                else -> "Keyboard"
            }
            val parts = ArrayList<String>()
            val sh = hypot(f.dx, f.dy)
            if (sh >= 0.3) {
                val dirs = ArrayList<String>()
                if (kotlin.math.abs(f.dx) >= 0.2) dirs.add(String.format(Locale.US, "%.1f mm %s", kotlin.math.abs(f.dx), if (f.dx > 0) "right" else "left"))
                if (kotlin.math.abs(f.dy) >= 0.2) dirs.add(String.format(Locale.US, "%.1f mm %s", kotlin.math.abs(f.dy), if (f.dy > 0) "up" else "down"))
                parts.add("moves " + dirs.joinToString(" and "))
            }
            val outer = f.outerChange()
            if (kotlin.math.abs(outer) >= 0.3) {
                parts.add(String.format(Locale.US, "reach %.1f mm %s at the far keys (%s)", kotlin.math.abs(outer),
                    if (outer < 0) "shorter" else "longer", letters(f, profile, true)))
            }
            val inner = f.innerChange()
            if (kotlin.math.abs(inner) >= 0.3) {
                parts.add(String.format(Locale.US, "near keys (%s) %.1f mm %s the thumb", letters(f, profile, false),
                    kotlin.math.abs(inner), if (inner > 0) "further from" else "closer to"))
            }
            val deg = Math.toDegrees(f.rot)
            if (kotlin.math.abs(deg) >= 0.75) {
                // local angles turn counter-clockwise for the left thumb, clockwise for the right
                val ccw = if (f.right) deg < 0 else deg > 0
                parts.add(String.format(Locale.US, "turns %.1f° %s", kotlin.math.abs(deg), if (ccw) "anticlockwise" else "clockwise"))
            }
            if (parts.isNotEmpty()) out.add("$who: " + parts.joinToString(", "))
        }
        if (d.widthScale != 1.0) out.add(String.format(Locale.US, "Keys %.0f%% %s: your taps spread %s along the rows",
            kotlin.math.abs(d.widthScale - 1) * 100, if (d.widthScale > 1) "wider" else "narrower", if (d.widthScale > 1) "wider" else "less"))
        if (d.heightScale != 1.0) out.add(String.format(Locale.US, "Rows %.0f%% %s: your reach band is %s",
            kotlin.math.abs(d.heightScale - 1) * 100, if (d.heightScale > 1) "taller" else "shorter", if (d.heightScale > 1) "deeper than the keys" else "narrower than the keys"))
        return out
    }

    /**
     * Applies a typing test's reach fit: corrects both thumb profiles (pivot, inner and outer
     * reach, swept angles) and key width / row height, moves every key where its thumb's taps
     * land, and re-solves rows and spacing around the corrected reach. Learned aim statistics and
     * fitted shapes are kept (re-expressed around the moved keys). The setup profiles stay aside
     * for Settings' reset. Returns what changed, or an empty list when nothing did.
     */
    fun applyReachFit(fit: ReachFit.Result): List<String> {
        val plan = try { planReach(fit) } catch (_: Exception) { null } ?: return emptyList()
        val lines = describeReach(fit).ifEmpty { listOf("Small reach and position adjustments (under 0.3 mm)") }
        // for the next test: what this one measured and moved, in the profiles it was measured against
        try {
            val d = fit.damped(params.pitchX)
            store.saveReachMemory(posture.id, mode.name, ReachFit.Memory.of(fit.left, d.left, left),
                ReachFit.Memory.of(fit.right, d.right, right))
        } catch (_: Exception) {
        }
        val old = HashMap<String, Placed>()
        for (q in layout) old[q.slot] = q
        model.rebase(layout, plan.layout)
        reexpress(old, plan.layout)
        prefs.keyWidth = plan.keyWidth
        prefs.keyHeight = plan.keyHeight
        left = plan.left
        right = plan.right
        params = plan.params
        layout = plan.layout
        base = plan.layout.map { it.copy() }.toTypedArray()
        prev = null
        reachRev = store.saveReach(posture.id, plan.left, plan.right, lines.joinToString("; "))
        index()
        save()
        return lines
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
        s.keyWidth = prefs.keyWidth.toDouble()
        s.sculpt = prefs.sculpt.toDouble()
        if (mode == Mode.SPLIT) s.splitRows = prefs.splitRowsFor(posture.id)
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
        // the typing tests on this screen: per key aim (from where the key was at the time), and
        // which half each split letter's presses land on
        try {
            val tests = testHistory()
            val aims = TestHistory.aims(tests, mode.name, TestHistory.WINDOW)
            val habit = if (mode == Mode.SPLIT) TestHistory.padEvidence(tests, TestHistory.WINDOW, null).sides else emptyMap()
            for (ki in s.keys) {
                aims[ki.slot]?.let { a ->
                    ki.testTaps = a.n.toDouble()
                    // from where the key is now (it may have moved since): only what is left to correct
                    ki.testDx = if (a.tx.isNaN()) a.dx else a.tx - ki.x
                    ki.testDy = if (a.ty.isNaN()) a.dy else a.ty - ki.y
                    ki.testSpread = a.spread
                    ki.testMissRate = if (a.presses > 0) a.misses.toDouble() / a.presses else 0.0
                    a.missedTo?.let { to -> ki.testMissedTo = to + "/" + (Pages.letters[to]?.label ?: "?") + "(" + a.missedToN + ")" }
                }
                habit[ki.label.lowercaseChar()]?.let { h -> ki.habitL = h[0]; ki.habitR = h[1] }
            }
            s.tests.addAll(TestHistory.summaries(tests, mode.name, TestHistory.WINDOW, System.currentTimeMillis()))
            // each half's letters together: where the half sits relative to where the taps go
            val acc = Array(2) { DoubleArray(3) }
            for (ki in s.keys) {
                if (ki.testTaps <= 0) continue
                val q = bySlot[ki.slot] ?: continue
                val h = if (mode == Mode.SPLIT) q.cluster.coerceIn(0, 1) else 0
                acc[h][0] += ki.testDx * ki.testTaps
                acc[h][1] += ki.testDy * ki.testTaps
                acc[h][2] += ki.testTaps
            }
            for (h in 0..1) if (acc[h][2] >= 20) s.halfOffset[h] = doubleArrayOf(acc[h][0] / acc[h][2], acc[h][1] / acc[h][2], acc[h][2])
        } catch (_: Exception) {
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
        if (loadedKey.isEmpty()) return // a load didn't finish: don't save half of it over anything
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
            val ws = prefs.keyWidth.toDouble()
            val narrow = w < 100
            // the most the screen's width allows per key, and the key size before width alone
            val cap = when (m) {
                Mode.FULL -> (w - 2.4) / 10.15
                Mode.SPLIT -> (w - 2.4 - 12) / 13.0
                Mode.ONE_LEFT, Mode.ONE_RIGHT -> if (narrow) (w - 2.4) / 10.6 else (w * 0.72) / 10.6
            }
            val size = when (m) {
                Mode.FULL -> 7.4 * s
                Mode.SPLIT -> 8.6 * s
                Mode.ONE_LEFT, Mode.ONE_RIGHT -> if (narrow) 6.8 * s else 7.6 * s
            }
            // height follows the key size (not the width setting), so width and height adjust independently
            val heightBase = Geo.clamp(min(size, cap), 4.5, 12.0)
            val px = Geo.clamp(min(size * ws, cap), 4.5, 12.0)
            var py = heightBase * (if (narrow) 1.34 else 1.16) * hs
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
