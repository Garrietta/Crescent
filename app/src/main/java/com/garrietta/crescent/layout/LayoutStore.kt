package com.garrietta.crescent.layout

import android.content.Context
import com.garrietta.crescent.core.LayoutSolver
import com.garrietta.crescent.core.TestHistory
import com.garrietta.crescent.core.ReachFit
import com.garrietta.crescent.core.ThumbProfile
import org.json.JSONArray
import org.json.JSONObject
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.data.SafeFile
import java.io.File
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.min

/**
 * One JSON file per posture: thumb profiles, layouts and learned typing data.
 *
 * The keyboard saves its learning in the background ([saveModeLater]) so hiding it never
 * waits on the disk; every other read or write first lets queued saves finish, so
 * nothing reads a file that is about to change or overwrites a save still in flight.
 */
class LayoutStore(private val context: Context) {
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
        SafeFile.write(testsFile(postureId), a.toString())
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

    private fun loadNow(postureId: String): JSONObject {
        val f = file(postureId)
        val text = SafeFile.read(f) ?: return JSONObject()
        return try {
            JSONObject(text)
        } catch (_: Exception) {
            // unreadable: start again, but keep what was there instead of writing over it
            f.renameTo(File(f.path + ".bad"))
            JSONObject()
        }
    }

    fun save(postureId: String, o: JSONObject) {
        awaitWrites()
        saveNow(postureId, o)
    }

    /** Replaces one keyboard mode's data in the background ([data] is built there too); the rest of the file is kept. */
    fun saveModeLater(postureId: String, mode: String, data: () -> JSONObject) {
        writer.execute {
            val o = loadNow(postureId)
            val modes = o.optJSONObject("modes") ?: JSONObject()
            modes.put(mode, try { data() } catch (_: Exception) { return@execute })
            o.put("modes", modes)
            saveNow(postureId, o)
        }
    }

    private fun saveNow(postureId: String, o: JSONObject) {
        SafeFile.write(file(postureId), o.toString())
    }

    /** The free height under the keys that a saved layout was made with, mm, if there is one. */
    fun savedReserve(postureId: String, mode: String, d: DisplayMm?): Double? =
        load(postureId).optJSONObject("modes")?.optJSONObject(mode)?.let { roomOf(it, d?.let(LayoutEngine::areaMm)) }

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

    // ------------------------------------------------------------------ as it was before

    private fun beforeFile(postureId: String) = File(context.filesDir, "before_$postureId.json")

    /**
     * Keeps a screen's whole fit, and the settings that belong to it, before [what] (a typing test,
     * an AI review) changes them. Such a change moves the thumbs' reach, every key, the key size and
     * the split at once; this makes undoing it one step.
     */
    fun keepBefore(postureId: String, what: String, prefs: Prefs) {
        val o = JSONObject()
        o.put("what", what)
        o.put("at", System.currentTimeMillis())
        o.put("fit", load(postureId))
        o.put("size", fromDoubles(doubleArrayOf(prefs.keyScaleFor(postureId).toDouble(), prefs.keyHeightFor(postureId).toDouble(), prefs.keyWidthFor(postureId).toDouble())))
        o.put("sculpt", prefs.sculpt.toDouble())
        o.put("split", JSONArray().apply { prefs.splitRowsFor(postureId).forEach { put(it) } })
        o.put("shared", JSONArray().apply { prefs.splitSharedFor(postureId).forEach { put(it) } })
        SafeFile.write(beforeFile(postureId), o.toString())
    }

    /**
     * Once per screen, for a fit made before each screen had a key size of its own. It keeps the
     * size it was last seen with, whatever a typing test on the other screen has done to the one
     * they shared. And it is put aside as it is: opening it is meant to change nothing, but if a
     * key does end up somewhere strange, the same Undo sends it back.
     */
    fun keepFromBefore(postureId: String, mode: LayoutSolver.Mode, d: DisplayMm, prefs: Prefs) {
        if (prefs.seen("kept_$postureId")) return
        prefs.markSeen("kept_$postureId")
        val sig = load(postureId).optJSONObject("modes")?.optJSONObject(mode.name)?.optString("sig") ?: return
        LayoutEngine.sizeOf(sig, prefs, postureId, d, mode)?.let { (width, height) ->
            prefs.setKeyWidthFor(postureId, width)
            prefs.setKeyHeightFor(postureId, height)
        }
        if (!beforeFile(postureId).exists()) keepBefore(postureId, "the update", prefs)
    }

    private fun before(postureId: String): JSONObject? = try {
        SafeFile.read(beforeFile(postureId))?.let { JSONObject(it) }?.takeIf { it.optJSONObject("fit") != null }
    } catch (_: Exception) {
        null
    }

    /** What [putBack] would undo, and when that was done; null when there is nothing to undo. */
    fun undoable(postureId: String): Pair<String, Long>? = before(postureId)?.let { it.optString("what") to it.optLong("at") }

    /** Everything as it was before the last test or review here. Returns what was undone, or null. The caller bumps the version. */
    fun putBack(postureId: String, prefs: Prefs): String? {
        val o = before(postureId) ?: return null
        save(postureId, o.getJSONObject("fit"))
        toDoubles(o.optJSONArray("size"))?.takeIf { it.size == 3 && it.all { v -> v.isFinite() } }?.let {
            prefs.setKeyScaleFor(postureId, it[0].toFloat())
            prefs.setKeyHeightFor(postureId, it[1].toFloat())
            prefs.setKeyWidthFor(postureId, it[2].toFloat())
        }
        o.optDouble("sculpt").takeIf { it.isFinite() }?.let { prefs.sculpt = it.toFloat() }
        o.optJSONArray("split")?.takeIf { it.length() == 3 }?.let { a -> prefs.setSplitRowsFor(postureId, IntArray(3) { a.optInt(it) }) }
        o.optJSONArray("shared")?.takeIf { it.length() == 3 }?.let { a -> prefs.setSplitSharedFor(postureId, BooleanArray(3) { a.optBoolean(it) }) }
        beforeFile(postureId).delete()
        return o.optString("what")
    }

    /**
     * Whether everyday tuning last moved keys of this layout, which the engine can undo by itself.
     * Not across the switch between even keys and keys of their own: there is no step back over that.
     */
    fun hasStep(postureId: String, mode: String, even: Boolean): Boolean =
        load(postureId).optJSONObject("modes")?.optJSONObject(mode)?.let { it.optJSONArray("prev") != null && it.has("own") == even } == true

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
        beforeFile(postureId).delete()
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
        beforeFile(postureId).delete()
        return true
    }

    fun forgetCalibration(postureId: String) {
        awaitWrites()
        file(postureId).delete()
        beforeFile(postureId).delete()
    }

    /** Drops learned typing data and tuned layouts, keeps the thumb calibration. */
    fun forgetLearning(postureId: String) {
        val o = load(postureId)
        o.remove("modes")
        save(postureId, o)
        beforeFile(postureId).delete()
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

        /**
         * The room under a saved layout: written out in full since the redesign, so a layout can go up
         * and down with a navigation bar for years without creeping; read from its signature before.
         */
        fun roomOf(mode: JSONObject, areaMm: Double?): Double? {
            val sig = mode.optString("sig")
            val room = mode.optDouble("room")
            if (room.isFinite() && sig.split("|").getOrNull(4) == String.format(Locale.US, "%.1f", room)) return room
            return LayoutEngine.reserveOf(sig, areaMm)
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
