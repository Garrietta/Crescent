package com.garrietta.crescent.layout

import android.content.Context
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.keyboard.KeyKind
import com.garrietta.crescent.keyboard.Pages
import com.garrietta.crescent.core.AdaptiveModel
import com.garrietta.crescent.core.Even
import com.garrietta.crescent.core.Geo
import com.garrietta.crescent.core.KeyFit
import com.garrietta.crescent.core.KeySpec
import com.garrietta.crescent.core.PadChoice
import com.garrietta.crescent.core.LayoutSolver
import com.garrietta.crescent.core.Moves
import com.garrietta.crescent.core.Place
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
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

typealias Placed = LayoutSolver.Placed
typealias Mode = LayoutSolver.Mode

/**
 * The ergonomic brain used by the keyboard: picks the posture & mode, builds or
 * restores the fitted layout, records taps, and tunes the layout between sessions.
 */
class LayoutEngine(context: Context, private val prefs: Prefs) {
    val store = LayoutStore(context)
    lateinit var posture: Posture; private set
    lateinit var display: DisplayMm; private set
    var mode: Mode = Mode.FULL; private set
    var left: ThumbProfile = ThumbProfile.defaults(false, 74.0, 118.0); private set
    var right: ThumbProfile = ThumbProfile.defaults(true, 74.0, 118.0); private set
    var calibrated = false; private set
    var specs: Array<KeySpec> = Templates.full(); private set
    var layout: Array<Placed> = emptyArray(); private set
    private var base: Array<Placed>? = null
    private var prev: Array<Placed>? = null
    /** Everyday typing took the last step, not an AI review. */
    private var typed = false
    /** This keyboard is drawn to the standard: see [Even]. */
    var even = false; private set
    /**
     * What each key had of its own when its keyboard was brought to the standard: how far it stood
     * from where it stands now, in keys sideways and up, and how much further it was turned. It
     * gets that back when the standard is switched off.
     */
    private val own = HashMap<String, DoubleArray>()
    var model: AdaptiveModel = AdaptiveModel(left, right); private set
    var params = LayoutSolver.Params(); private set
    var tunes = 0; private set
    val classifier = ThumbClassifier()
    private var loadedKey = ""
    private var loadedVersion = -1
    private val bySlot = HashMap<String, Placed>()
    /**
     * Typing-test taps per slot, in the key's own frame (u along the row, v up, mm pairs), for
     * the fitted key shapes. Kept while the layout changes (an aim habit relative to a key outlives
     * that) and re-expressed when a key goes to meet its taps; dropped for a key that changes half.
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

    /** Loads (or solves) the layout for a screen and mode. False when it was already the one loaded. */
    fun open(p: Posture, d: DisplayMm, want: Mode?, reserveMm: Double): Boolean {
        val m = want?.takeIf { it in modeCycle(d) } ?: modeFor(prefs, p, d)
        val key = String.format(Locale.US, "%s|%s|%d|%.1f|%dx%d", p.id, m.name, prefs.ergoVersion, reserveMm, d.widthPx, d.heightPx)
        if (key == loadedKey && layout.isNotEmpty()) return false
        // If settings or setup changed the data on disk (version bump), theirs wins: don't overwrite it.
        if (loadedKey.isNotEmpty() && loadedVersion == prefs.ergoVersion) save()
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
        params = paramsFor(prefs, p.id, d, m, reserveMm)
        specs = Templates.forMode(m, prefs.splitRowsFor(p.id), prefs.splitSharedFor(p.id))
        loadModeData()
        loadedKey = key
        return true
    }

    // Covers the layout switches and Templates.VERSION in every mode, so a switch flip
    // or template change re-solves instead of restoring a layout made for the old one.
    private fun signature(room: Double = params.yMin): String = baseSignature(room) + (if (reachRev > 0) "|r$reachRev" else "") // thumb profiles adjusted by a typing test

    /** A saved signature without its reach revision. */
    private fun withoutReach(sig: String): String = sig.replace(Regex("\\|r\\d+$"), "")

    /**
     * Everything a signature says except key pitch, the split (which letters each thumb gets)
     * and the reach revision: what must match for a saved layout to go along with a change rather
     * than be solved afresh.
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
     * The saved layout can go along with what changed, rather than be solved afresh: the thumbs (a
     * typing test, or a reach reset), the size of the keys, and/or a split letter that changed
     * halves. Learning is kept (for keys that stay on their half).
     */
    private fun refittable(saved: String): Boolean {
        val now = signature()
        return saved != now && shapeKey(saved) == shapeKey(now) && pitchOf(saved) != null
    }

    /**
     * How much higher than its own place a taller navigation bar holds the layout now, mm. What is
     * saved is its own place, so it comes back by itself when the bar is gone.
     */
    private var held = 0.0

    /**
     * The room under the keys belongs to the navigation bar, not to the fit: when it is all that
     * changed, the layout goes up or down as it is. How far, and the signature it then has.
     */
    private fun lifted(md: JSONObject): Pair<Double, String> {
        val saved = md.optString("sig")
        val was = saved.split("|").toMutableList()
        val now = signature().split("|")
        if (was.size < 6 || (was[4] == now[4] && was[5] == now[5])) return 0.0 to saved
        val from = LayoutStore.roomOf(md, params.yMax - params.yMin) ?: return 0.0 to saved
        was[4] = now[4]
        was[5] = now[5]
        return params.yMin - from to was.joinToString("|")
    }

    private fun baseSignature(room: Double): String = String.format(
        Locale.US, "%.2f|%.2f|%.1f|%.1f|%.1f|%.1f|%.2f|%b|%s|t%d|s%d|c%b|v%b%s",
        params.pitchX, params.pitchY, params.xMin, params.xMax, room, room + areaMm(display), params.comfortWeight, calibrated,
        prefs.splitRowsFor(posture.id).joinToString(","), Templates.VERSION, LayoutSolver.VERSION,
        params.convergingRows, params.verticalCenterSpace,
        // only a shared letter (split keyboard) changes it, so layouts saved before sharing still load
        prefs.splitSharedFor(posture.id).let { sh -> if (mode == Mode.SPLIT && sh.any { it }) "|b" + sh.joinToString("") { if (it) "1" else "0" } else "" },
    )

    /** The saved layout was made for other thumb profiles or key size, and goes along with these. */
    private var refit = false
    private var savedPitch: DoubleArray? = null

    private fun loadModeData() {
        refit = false
        savedPitch = null
        held = 0.0
        even = prefs.evenKeys
        own.clear()
        val o = store.load(posture.id)
        val md = o.optJSONObject("modes")?.optJSONObject(mode.name)
        model = AdaptiveModel(left, right)
        model.most = if (even) AdaptiveModel.LEAN_FAR else AdaptiveModel.LEAN
        // behaviour stats outlive re-solves: they describe the person, keyed by slot
        behavior = TypingStats.load(md?.optString("behavior", null))
        tunes = 0
        prev = null
        base = null
        var restored: Array<Placed>? = null
        // the saved layout is one that was brought to the standard, and one that somebody has typed on
        var evened = false
        var known = true
        fitSamples.clear()
        fitHalf.clear()
        md?.optJSONObject("fit")?.let { fit ->
            val it = fit.keys()
            while (it.hasNext()) {
                val slot = it.next()
                val a = LayoutStore.toDoubles(fit.optJSONArray(slot)) ?: continue
                if (a.size < 3) continue
                fitHalf[slot] = a[0].toInt()
                fitSamples[slot] = a.copyOfRange(1, a.size - (a.size - 1) % 2)
            }
        }
        if (md != null) {
            StrainField.fromArray(LayoutStore.toDoubles(md.optJSONArray("fieldL")))?.let { model.fieldL = it }
            StrainField.fromArray(LayoutStore.toDoubles(md.optJSONArray("fieldR")))?.let { model.fieldR = it }
            model.sensorMean = md.optDouble("sensorMean", Double.NaN)
            model.totalTaps = md.optInt("taps", 0)
            val (lift, saved) = lifted(md)
            fun placed(name: String) = LayoutStore.placedFromJson(md.optJSONArray(name))?.also { if (lift != 0.0) for (q in it) q.y += lift }
            refit = refittable(saved)
            if (refit) savedPitch = pitchOf(saved)
            if (saved == signature() || refit) {
                if (params.yMin - lift in ROOM) held = lift
                val stats = md.optJSONObject("stats")
                if (stats != null) {
                    val it = stats.keys()
                    while (it.hasNext()) {
                        val k = it.next()
                        model.stats[k] = AdaptiveModel.KeyStat.fromArray(LayoutStore.toDoubles(stats.optJSONArray(k)))
                    }
                }
                restored = placed("cur")
                base = placed("base")
                prev = placed("prev")
                typed = md.optBoolean("typed", false)
                tunes = md.optInt("tunes", 0)
                md.optJSONObject("own")?.let { kept ->
                    evened = true
                    for (slot in kept.keys()) LayoutStore.toDoubles(kept.optJSONArray(slot))?.takeIf { a -> a.size == 3 && a.all { it.isFinite() } }?.let { own[slot] = it }
                }
                md.optJSONObject("habit")?.let { kept ->
                    for (slot in kept.keys()) LayoutStore.toDoubles(kept.optJSONArray(slot))?.takeIf { a -> a.size == 2 && a.all { it.isFinite() } }?.let { model.habit[slot] = it }
                }
                val at = md.optJSONArray("place")
                for (g in 0..1) model.places[g] = Place.fromArray(LayoutStore.toDoubles(at?.optJSONArray(g)))
                if (refit) model.places.forEach { it.settle() }
            }
        }
        model.personalise(specs)
        if (restored != null && base != null && refit) {
            // the keys grow or shrink where they are, and go where their thumbs went: that and nothing more
            val sp = savedPitch ?: doubleArrayOf(params.pitchX, params.pitchY)
            fun sized(l: Moves.Way, r: Moves.Way) = Moves.reach(restored, mode, params, params.pitchX / sp[0], params.pitchY / sp[1], l, r, true)
            fun way(i: Int, now: ThumbProfile): Moves.Way {
                val was = ThumbProfile.fromArray(LayoutStore.toDoubles(md?.optJSONArray("thumbs")?.optJSONArray(i))) ?: return Moves.STAY
                return Moves.Way { x, y -> Moves.follow(was, now, x, y) }
            }
            // a thumb finds a key that grew or shrank where it now is, and lands beside it as before...
            val grown = sized(Moves.STAY, Moves.STAY)
            // ...but where the keys went to meet it, it was there already
            val moved = sized(way(0, left), way(1, right))
            val old = HashMap<String, Placed>()
            for (q in grown) old[q.slot] = q
            // a letter that changed halves joins its row there, and no other key makes way for it
            val solved = Moves.joined(moved, specs, mode) ?: solve()
            // a key now typed by the other thumb starts its learning over
            for (q in solved) {
                val o = old[q.slot]
                if (o == null || o.cluster != q.cluster) {
                    model.stats.remove(q.slot)
                    model.habit.remove(q.slot)
                    if (mode == Mode.SPLIT) own.remove(q.slot) // elsewhere it stays where it is
                }
            }
            val kept = grown.filter { o -> solved.any { it.slot == o.slot && it.cluster == o.cluster } }.toTypedArray()
            model.rebase(kept, solved)
            reexpress(old, solved)
            layout = solved
            base = solved.map { it.copy() }.toTypedArray()
            prev = null
        } else if (restored != null && restored.size == specs.size && base != null) {
            layout = restored
        } else {
            layout = solve()
            base = layout.map { it.copy() }.toTypedArray()
            prev = null
            tunes = 0
            model.stats.clear()
            model.places.forEach { it.settle() }
            evened = false
            known = false
            own.clear()
            model.habit.clear()
        }
        if (even != evened) if (even) straighten(known) else loosen()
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

    /** A layout made afresh for these thumbs and this size, away from where typing has strained them. */
    private fun solve(): Array<Placed> = LayoutSolver.solve(specs, mode, left, right,
        model.fieldL.takeIf { it.samples() > 50 }, model.fieldR.takeIf { it.samples() > 50 }, params)

    /**
     * What every key's stone grows from ([com.garrietta.crescent.core.Pebbles]): the layout itself where it keeps to the
     * standard, whose shapes are for touches only, else every key at the size and place that its taps have fitted.
     */
    var stones: Array<Placed> = emptyArray(); private set
    /** What the touch areas grow from: the same, unless the keys keep to the standard and their taps don't. */
    var ground: Array<Placed> = emptyArray(); private set

    /** As a keyboard may be: every row in order and on the screen, and drawn to the standard if this one is. */
    private fun sound(keys: Array<Placed>, p: LayoutSolver.Params = params): Array<Placed> {
        val inOrder = LayoutSolver.inOrder(keys, mode, p)
        return if (even) Even.of(inOrder, mode, p) else inOrder
    }

    /** The keys stand at [to] from now on. Taps stay where they landed, and so does what was learned from them. */
    private fun stand(to: Array<Placed>, from: Array<Placed> = layout) {
        model.rebase(from, to)
        reexpress(from.associateBy { it.slot }, to)
        layout = to
    }

    /**
     * Brings a fit made key by key to the standard, and remembers what each key had of its own.
     *
     * Thumbs that know the old places go half way with the keys, to begin with: some go on tapping
     * where a key was, others go by what they see, and a few hundred letters tell. If the whole
     * keyboard goes so far that nobody would tap where it used to be (a curved one on the wide
     * screen that stood off the middle), they all go that way with it. A keyboard made just now is
     * not [known] to anybody yet, and where nothing is learned any more nothing would tell: there
     * they go by what they see.
     */
    private fun straighten(known: Boolean) {
        val was = LayoutSolver.inOrder(layout, mode, params)
        val now = Even.of(was, mode, params)
        own.clear()
        var dx = now.indices.sumOf { now[it].x - was[it].x } / now.size
        var dy = now.indices.sumOf { now[it].y - was[it].y } / now.size
        if (hypot(dx, dy) < EYES_LEAD) { dx = 0.0; dy = 0.0 }
        val stay = if (known && prefs.learning) 0.5 else 0.0
        val looked = Array(now.size) { i ->
            val q = now[i]
            val o = was[i]
            own[q.slot] = doubleArrayOf((o.x - q.x) / params.pitchX, (o.y - q.y) / params.pitchY, o.rot - q.rot)
            Placed(q.slot, q.x + stay * (o.x + dx - q.x), q.y + stay * (o.y + dy - q.y), o.rot, o.w, o.h, q.cluster, q.row, q.gx)
        }
        model.habit.clear()
        for (q in now) model.habit[q.slot] = DoubleArray(2) // filled in as the keys go
        stand(now, looked)
        model.doubt()
        base = base?.let { sound(it) }
        prev = null
        model.places.forEach { it.settle() }
    }

    /** Gives every key back what it had of its own, on top of where the keyboard has gone since. */
    private fun loosen() {
        val size = specs.associateBy { it.slot }
        fun free(keys: Array<Placed>) = LayoutSolver.inOrder(Array(keys.size) { i ->
            val q = keys[i]
            val d = own[q.slot] ?: DoubleArray(3)
            // as wide as its template has it, and as many rows high as it is (a tall space key)
            val rows = Math.round(q.h / keys.minOf { it.h } * 20) / 20.0
            Placed(q.slot, q.x + d[0] * params.pitchX, q.y + d[1] * params.pitchY, q.rot + d[2],
                (size[q.slot]?.w ?: 1.0) * params.pitchX, rows * params.pitchY, q.cluster, q.row, q.gx)
        }, mode, params)
        stand(free(layout))
        base = base?.let { free(it) }
        prev = null
        own.clear()
        model.habit.clear()
        model.places.forEach { it.settle() }
    }

    private fun index() {
        val sound = sound(layout)
        if (sound !== layout) {
            // a layout saved by an older build, or one tuned a step too far: put right, and what was learned goes with it
            stand(sound)
            base = base?.let { sound(it) }
        }
        bySlot.clear()
        for (q in layout) bySlot[q.slot] = q
        val freq = HashMap<String, Double>()
        var total = 0.0
        for (k in specs) total += k.freq
        val mean = if (specs.isNotEmpty()) total / specs.size else 1.0
        for (k in specs) freq[k.slot] = k.freq / mean
        fitted = if (even) null else fitFor(fitSamples, freq)
        stones = if (even) layout else worn(layout, fitted, params.pitchY)
        ground = if (even) areas() else stones
    }

    /** Every key of [keys] at the size and place its taps have given it. */
    private fun worn(keys: Array<Placed>, fit: KeyFit.Result?, pitchY: Double): Array<Placed> = try {
        KeyFit.effective(keys, fit, min(STONE_GAP_MM, 0.06 * pitchY)).copyOf()
    } catch (_: Exception) {
        keys.copyOf()
    }

    /**
     * Every key where taps for it land. The touch areas of a keyboard drawn to the standard are made
     * of these: what one key has of its own can't be seen, so it has to be felt.
     */
    private fun areas(): Array<Placed> = Array(layout.size) { i ->
        layout[i].copy().apply {
            val d = model.area(this, params.pitchX, params.pitchY)
            x += d[0]
            y += d[1]
        }
    }

    private fun fitFor(samples: Map<String, DoubleArray>, freq: Map<String, Double>): KeyFit.Result? {
        if (samples.isEmpty() || layout.isEmpty()) return null
        return try {
            val gap = min(STONE_GAP_MM, 0.06 * params.pitchY)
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
    private fun reexpress(old: Map<String, Placed>, now: Array<Placed>) = fitSamples.putAll(carried(fitSamples, old, now))

    /** [taps] of keys that go from [old] to [now], each where it landed: in the frame its key has there. */
    private fun carried(taps: Map<String, DoubleArray>, old: Map<String, Placed>, now: Array<Placed>): Map<String, DoubleArray> {
        val out = HashMap(taps)
        for (q in now) {
            val o = old[q.slot] ?: continue
            val uv = taps[q.slot] ?: continue
            if (o.x == q.x && o.y == q.y && o.rot == q.rot) continue
            val to = DoubleArray(uv.size)
            var i = 0
            while (i + 1 < uv.size) {
                val w = KeyFit.toWorld(o, uv[i], uv[i + 1])
                val l = KeyFit.toLocal(q, w[0], w[1])
                to[i] = l[0]
                to[i + 1] = l[1]
                i += 2
            }
            out[q.slot] = to
        }
        return out
    }

    fun placed(slot: String): Placed? = bySlot[slot]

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

    /** Whether a tap can have hit this key where it is. One that can't was made on some other layout and says nothing here. */
    private fun landedOn(k: Placed, x: Double, y: Double): Boolean {
        val l = KeyFit.toLocal(k, x, y)
        return kotlin.math.abs(l[0]) <= k.w / 2 + 0.75 * params.pitchX && kotlin.math.abs(l[1]) <= k.h / 2 + 0.75 * params.pitchY
    }

    /** A tap on a key that isn't a letter: it was meant for the key it hit. */
    fun learnKey(slot: String, x: Double, y: Double, pRight: Double, strainRaw: Double) {
        if (!prefs.learning) return
        val k = bySlot[slot] ?: return
        if (!landedOn(k, x, y)) return
        model.recordTap(slot, x, y, k.x, k.y, params.pitchX, params.pitchY, strainRaw, pRight, left, right)
        if (k.w < AdaptiveModel.WIDE * params.pitchX) model.places[half(k)].landed(x - k.x, y - k.y, 1.0)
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
        if (even) {
            // only touch areas, and those take no working out
            ground = areas()
            done()
            return
        }
        val lay = layout
        val samples = HashMap(fitSamples)
        val freq = relativeFreq()
        val split = mode == Mode.SPLIT
        val gap = min(STONE_GAP_MM, 0.06 * params.pitchY)
        val pitchX = params.pitchX
        val pitchY = params.pitchY
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        exec.execute {
            try {
                val f = KeyFit.fit(lay, samples, freq, split, gap, pitchX)
                val worn = worn(lay, f, pitchY)
                main.post {
                    // only if nothing re-laid the keys meanwhile
                    if (layout === lay) {
                        fitted = f
                        stones = worn
                        ground = worn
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
            if (!landedOn(hit, t.x, t.y)) continue
            if (!s.miss) {
                behavior.hit(t.slot)
                model.recordTap(t.slot, t.x, t.y, hit.x, hit.y, params.pitchX, params.pitchY, t.strain, t.pRight, left, right, s.weight)
                model.places[half(hit)].landed(t.x - hit.x, t.y - hit.y, s.weight.coerceIn(0.0, 1.0))
                if (s.weight >= 0.5) keepForShape(hit, t.x, t.y)
                continue
            }
            val meant = slotForChar(s.intended, t.x)?.let { bySlot[it] } ?: continue
            behavior.miss(meant.slot, t.slot)
            // a tap that landed far from the key it was for is a slip, not evidence of aim
            if (hypot(meant.x - t.x, meant.y - t.y) > 1.7 * params.pitchX) continue
            if (hypot(meant.x - hit.x, meant.y - hit.y) > 1.7 * params.pitchX) continue
            model.recordMiss(meant.slot, t.x, t.y, meant.x, meant.y, params.pitchX, params.pitchY, s.weight)
            model.places[half(meant)].landed(t.x - meant.x, t.y - meant.y, s.weight.coerceIn(0.0, 1.0))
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

    /** Every tap that shapes the keys, those of a test among them that nothing has been kept of yet. */
    private fun tapsWith(samples: List<TapLabeler.Sample>): Map<String, DoubleArray> {
        val all = HashMap<String, DoubleArray>(fitSamples)
        for (s in samples) {
            if (!s.aim() || !s.x.isFinite() || !s.y.isFinite()) continue
            val k = bySlot[s.slot] ?: continue
            all[s.slot] = (all[s.slot] ?: DoubleArray(0)) + KeyFit.toLocal(k, s.x, s.y)
        }
        return all
    }

    /** The fitted shapes the test's taps would give, without keeping them. */
    fun previewFit(samples: List<TapLabeler.Sample>): KeyFit.Result? = fitFor(tapsWith(samples), relativeFreq())

    /**
     * The stones a typing test would leave, without keeping anything: the keys go where [reach] sends
     * them, and all taps, its own too, shape them there.
     */
    fun previewStones(samples: List<TapLabeler.Sample>, reach: ReachFit.Result?): Array<Placed> {
        val plan = reach?.let { try { planReach(it) } catch (_: Exception) { null } }
        val to = plan?.layout ?: layout
        val pitchY = plan?.params?.pitchY ?: params.pitchY
        val taps = if (plan == null) tapsWith(samples) else carried(tapsWith(samples), bySlot, to)
        val fit = try { KeyFit.fit(to, taps, relativeFreq(), mode == Mode.SPLIT, min(STONE_GAP_MM, 0.06 * pitchY), plan?.params?.pitchX ?: params.pitchX) } catch (_: Exception) { null }
        return worn(to, fit, pitchY)
    }

    /**
     * Keys whose touch area these taps would move so far that it matters (a tenth of a key), the
     * furthest first. Only for a keyboard drawn to the standard: on others the keys go themselves.
     */
    fun areasMoved(samples: List<TapLabeler.Sample>): List<String> {
        val by = samples.filter { it.aim() && it.x.isFinite() && it.y.isFinite() }.groupBy { it.slot }
        val far = HashMap<String, Double>()
        for ((slot, taps) in by) {
            val k = bySlot[slot] ?: continue
            if (taps.size < MIN_AIM || k.w >= AdaptiveModel.WIDE * params.pitchX) continue
            val now = model.area(k, params.pitchX, params.pitchY)
            val d = hypot(taps.sumOf { it.x } / taps.size - k.x - now[0], taps.sumOf { it.y } / taps.size - k.y - now[1])
            // the few taps of one test count for what they are
            val share = taps.size / (taps.size + 8.0)
            if (d * share > 0.1 * params.pitchX) far[k.slot] = d * share
        }
        return far.entries.sortedByDescending { it.value }.map { it.key }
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
        val by = model.creep(layout, base, mode, params.pitchX)
        val to = if (by == null) layout else sound(Moves.field(layout, mode, params, by))
        val old = HashMap<String, Placed>()
        for (q in layout) old[q.slot] = q
        if (to.none { q -> old.getValue(q.slot).let { hypot(q.x - it.x, q.y - it.y) } > 0.05 }) {
            // nothing to do, or the edge of the screen is in the way
            if (even) model.stay() else model.tapsSinceTune = 0
            save()
            return 0
        }
        val committed = model.commit(layout, to, params.pitchX)
        went(layout, committed)
        var moved = 0
        for (q in committed) {
            val o = old[q.slot] ?: continue
            if (hypot(q.x - o.x, q.y - o.y) > 0.25) moved++
        }
        prev = layout
        typed = true
        layout = committed
        reexpress(old, committed)
        tunes++
        behavior.fade(BEHAVIOR_FADE)
        index()
        save()
        return moved
    }

    /** Which of the model's places a key's taps count for. */
    private fun half(q: Placed) = if (mode == Mode.SPLIT) q.cluster else 0

    /** Tells each half how far its keys have gone, on average. */
    private fun went(from: Array<Placed>, to: Array<Placed>) {
        val was = from.associateBy { it.slot }
        for (g in 0..1) {
            val mine = to.filter { half(it) == g && was[it.slot] != null }
            if (mine.isNotEmpty()) model.places[g].went(mine.sumOf { it.x - was.getValue(it.slot).x } / mine.size, mine.sumOf { it.y - was.getValue(it.slot).y } / mine.size)
        }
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
            ml = ml?.realized(moved[0])
            mr = mr?.realized(moved[1])
        }
        res.left?.learnFrom(ml, left)
        res.right?.learnFrom(mr, right)
        return res
    }

    /**
     * How far each thumb's keys really moved between the previous typing test in this mode and now:
     * {x, y, dx, dy} mm for each key, where it was during that test (kept in the history) and how
     * far it has gone since. [left, right].
     */
    private fun keysMovedSincePreviousTest(currentTest: Long): List<Array<DoubleArray>>? {
        val prev = testHistory().lastOrNull { it.mode == mode.name && it.time != currentTest } ?: return null
        val was = HashMap<String, DoubleArray>() // slot -> sum x, sum y, n
        for (p in prev.taps) {
            if (p.kx.isNaN() || p.ky.isNaN() || p.slot.isEmpty()) continue
            val a = was.getOrPut(p.slot) { DoubleArray(3) }
            a[0] += p.kx; a[1] += p.ky; a[2]++
        }
        val went = List(2) { ArrayList<DoubleArray>() }
        for ((slot, a) in was) {
            val k = bySlot[slot] ?: continue
            val x = a[0] / a[2]
            val y = a[1] / a[2]
            went[if (pRightOf(k) >= 0.5) 1 else 0].add(doubleArrayOf(x, y, k.x - x, k.y - y))
        }
        return went.map { it.toTypedArray() }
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
        val kw = (prefs.keyWidthFor(posture.id) * d.widthScale.toFloat()).coerceIn(0.85f, 1.25f)
        val kh = (prefs.keyHeightFor(posture.id) * d.heightScale.toFloat()).coerceIn(0.85f, 1.25f)
        val np = paramsFor(prefs, posture.id, display, mode, params.yMin, kw, kh)
        // the keys grow or shrink where they are, and go where the taps say their thumbs go: that and nothing more
        fun way(f: ReachFit.ThumbFit?, p: ThumbProfile) = if (f == null) Moves.STAY else Moves.Way { x, y -> f.offsetAt(p, x, y) }
        val to = Moves.reach(layout, mode, np, np.pitchX / params.pitchX, np.pitchY / params.pitchY, way(d.left, left), way(d.right, right), false)
        return ReachPlan(nl, nr, np, kw, kh, sound(to, np))
    }

    private fun planShift(shifts: Map<Int, DoubleArray>): ReachPlan? {
        if (prefs.freeze || layout.isEmpty() || shifts.isEmpty()) return null
        val r = ReachFit.Result()
        shifts[0]?.let { r.left = ReachFit.shiftOnly(false, it[0], it[1]) }
        shifts[1]?.let { r.right = ReachFit.shiftOnly(true, it[0], it[1]) }
        return try { planReach(r, damp = false) } catch (_: Exception) { null }
    }

    /**
     * How far the keys of each half named in [shifts] go from here to [to], on average, mm: the edge
     * of the screen may be nearer than asked. Halves that mirror each other go together, so what
     * is asked of one is shared by both.
     */
    private fun taken(shifts: Map<Int, DoubleArray>, to: Array<Placed>): Map<Int, DoubleArray> = (if (even && mode == Mode.SPLIT) setOf(0, 1) else shifts.keys).associateWith { h ->
        val mine = to.filter { bySlot.containsKey(it.slot) && (mode != Mode.SPLIT || it.cluster == h) }
        if (mine.isEmpty()) DoubleArray(2) else doubleArrayOf(mine.sumOf { it.x - bySlot.getValue(it.slot).x } / mine.size, mine.sumOf { it.y - bySlot.getValue(it.slot).y } / mine.size)
    }

    /**
     * Moves whole halves (or the whole keyboard) by the AI review's validated shifts, as a typing
     * test's reach fit does: the thumb's profile moves with them, learning is kept, touches keep
     * their place. [0] left thumb, [1] right thumb, mm. Returns whether anything moved.
     */
    fun applyShift(shifts: Map<Int, DoubleArray>): Boolean {
        val plan = planShift(shifts) ?: return false
        val went = taken(shifts, plan.layout)
        if (went.values.all { ways(it[0], it[1]).isEmpty() }) return false // no room, or not this keyboard's thumb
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
        model.places.forEach { it.settle() }
        val parts = went.entries.filter { (_, d) -> ways(d[0], d[1]).isNotEmpty() }.joinToString("; ") { (h, d) ->
            (if (mode != Mode.SPLIT) "the keyboard " else if (h == 0) "the left half " else "the right half ") + ways(d[0], d[1])
        }
        reachRev = store.saveReach(posture.id, plan.left, plan.right, "AI review moved $parts")
        index()
        save()
        return true
    }

    /** A way in words, without the part that is nothing: "0.4 mm left and 1.2 mm up". */
    private fun ways(dx: Double, dy: Double, right: String = "right", left: String = "left"): String = listOfNotNull(
        if (abs(dx) >= 0.05) String.format(Locale.US, "%.1f mm %s", abs(dx), if (dx > 0) right else left) else null,
        if (abs(dy) >= 0.05) String.format(Locale.US, "%.1f mm %s", abs(dy), if (dy > 0) "up" else "down") else null,
    ).joinToString(" and ")

    /** What somebody sees change from one keyboard drawn to the standard to another: its place, its size, its curve. */
    private fun seen(from: Array<Placed>, to: Array<Placed>): List<String> {
        val was = from.associateBy { it.slot }
        // the halves mirror each other: the left one speaks for both
        val mine = to.filter { (mode != Mode.SPLIT || it.cluster == 0) && was.containsKey(it.slot) }
        if (mine.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        val dx = mine.sumOf { it.x - was.getValue(it.slot).x } / mine.size
        val dy = mine.sumOf { it.y - was.getValue(it.slot).y } / mine.size
        fun much(d: Double) = if (abs(d) >= 0.2) d else 0.0
        val way = if (mode == Mode.SPLIT) ways(much(dx), much(dy), "inward", "outward") else ways(much(dx), much(dy))
        if (way.isNotEmpty()) out.add((if (mode == Mode.SPLIT) "Both halves move " else "The keyboard moves ") + way)
        val q = mine.first { it.row == 0 }
        val o = was.getValue(q.slot)
        val wide = 100 * (q.w / o.w - 1)
        val tall = 100 * (q.h / o.h - 1)
        if (abs(wide) >= 1) out.add(String.format(Locale.US, "Keys get %.0f%% %s", abs(wide), if (wide > 0) "wider" else "narrower"))
        if (abs(tall) >= 1) out.add(String.format(Locale.US, "Rows get %.0f%% %s", abs(tall), if (tall > 0) "taller" else "lower"))
        fun bend(keys: Collection<Placed>) = keys.filter { it.row == 0 && (mode != Mode.SPLIT || it.cluster == 0) }.let { r -> abs(Math.toDegrees(r.maxOf { it.rot } - r.minOf { it.rot })) }
        val more = bend(mine) - bend(from.toList())
        if (abs(more) >= 1) out.add(if (more > 0) "Rows curve a little more" else "Rows curve a little less")
        return out
    }

    /** Where the keys would be after this reach fit, for the typing test's preview. */
    fun previewReach(fit: ReachFit.Result): Array<Placed>? = try { planReach(fit)?.layout } catch (_: Exception) { null }

    /**
     * Plain-language lines about what a reach fit changes (the damped amounts one test applies). A
     * keyboard drawn to the standard follows it as a whole, so there it is what will be seen.
     */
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
        if (even) return out + (previewReach(fit)?.let { seen(layout, it) } ?: emptyList())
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
     * reach, swept angles) and key width / row height, and moves every key where its thumb's taps
     * land ([Moves.reach]). Learned aim statistics and fitted shapes are kept (re-expressed around
     * the moved keys). The setup profiles stay aside for Settings' reset. Returns what changed, or
     * an empty list when nothing did.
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
        prefs.setKeyWidthFor(posture.id, plan.keyWidth)
        prefs.setKeyHeightFor(posture.id, plan.keyHeight)
        left = plan.left
        right = plan.right
        params = plan.params
        layout = plan.layout
        base = plan.layout.map { it.copy() }.toTypedArray()
        prev = null
        model.places.forEach { it.settle() }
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
        s.keyScale = prefs.keyScaleFor(posture.id).toDouble()
        s.keyHeight = prefs.keyHeightFor(posture.id).toDouble()
        s.keyWidth = prefs.keyWidthFor(posture.id).toDouble()
        s.sculpt = prefs.sculpt.toDouble()
        s.even = even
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

    /** Where single keys sent [moves] (slot, {dx, dy} mm) would really go: no further than their neighbours leave room for. */
    private fun advised(moves: Map<String, DoubleArray>): Array<Placed>? {
        // one key can't leave a keyboard drawn to the standard, and needn't: its touch area is where its taps land already
        if (even || prefs.freeze || layout.isEmpty() || moves.isEmpty()) return null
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
        return if (targets.isEmpty()) null else Moves.some(layout, mode, params, targets)
    }

    /** Halves and single keys, and how far each goes, {dx, dy} mm. */
    class Way(val shifts: Map<Int, DoubleArray>, val moves: Map<String, DoubleArray>)

    /** What of the AI review's ideas can be done here, so that no more is promised. */
    fun possible(shifts: Map<Int, DoubleArray>, moves: Map<String, DoubleArray>): Way {
        val halves = planShift(shifts)?.let { taken(shifts, it.layout) } ?: emptyMap()
        val keys = LinkedHashMap<String, DoubleArray>()
        advised(moves)?.let { to ->
            for (q in to) if (moves.containsKey(q.slot)) bySlot[q.slot]?.let { keys[q.slot] = doubleArrayOf(q.x - it.x, q.y - it.y) }
        }
        fun far(d: DoubleArray) = hypot(d[0], d[1]) > 0.05
        return Way(halves.filterValues(::far), keys.filterValues(::far))
    }

    /**
     * Moves single keys by the AI review's (already validated) offsets, within the drift bound and
     * no further than their neighbours leave room; no other key moves. Undoable with [undoTune].
     * Returns how many keys moved.
     */
    fun applyAdvice(moves: Map<String, DoubleArray>): Int {
        val to = advised(moves) ?: return 0
        val old = HashMap<String, Placed>()
        for (q in layout) old[q.slot] = q
        val committed = model.commit(layout, to, params.pitchX)
        var moved = 0
        for (q in committed) {
            val o = old[q.slot] ?: continue
            if (hypot(q.x - o.x, q.y - o.y) > 0.05) moved++
        }
        if (moved == 0) return 0
        prev = layout
        typed = false
        layout = committed
        reexpress(old, committed)
        tunes++
        index()
        save()
        return moved
    }

    fun undoTune(): Boolean {
        val p = prev ?: return false
        if (typed) {
            went(layout, p)
            model.places.forEach { it.refused() } // or the same taps would bring the same step tomorrow
        }
        stand(p)
        prev = null
        index()
        save()
        return true
    }

    /** A change made in several steps is undone in one, from the copy kept before it ([LayoutStore.putBack]), so none of its steps is offered alone. */
    fun forgetSteps() {
        prev = null
        save()
    }

    fun resetToBase() {
        base?.let { b -> layout = b.map { it.copy() }.toTypedArray() }
        prev = null
        model.stats.clear()
        model.habit.clear()
        model.places.forEach { it.settle() }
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

    /** Copies what is needed here and writes it out on the store's thread: turning thousands of numbers into text is not work for the main thread. */
    private fun saveUnchecked() {
        val up = held
        val room = params.yMin - up
        val sig = signature(room)
        fun down(l: Array<Placed>) = if (up == 0.0) l else Array(l.size) { l[it].copy().apply { y -= up } }
        val cur = down(layout)
        val base = base?.let(::down)
        val prev = prev?.let(::down)
        val tunes = tunes
        val typed = typed
        val taps = model.totalTaps
        val mean = model.sensorMean
        val fieldL = model.fieldL.toArray()
        val fieldR = model.fieldR.toArray()
        val places = model.places.map { it.toArray() }
        val thumbs = listOf(left.toArray(), right.toArray())
        val stats = model.stats.mapValues { it.value.toArray() }
        val halves = HashMap<String, Int>()
        for (k in fitSamples.keys) halves[k] = fitHalf[k] ?: bySlot[k]?.cluster ?: 0
        val samples = fitSamples.mapValues { it.value.copyOf() }
        val seen = behavior.save()
        val own = if (even) own.mapValues { it.value.copyOf() } else null
        val habit = model.habit.mapValues { it.value.copyOf() }
        store.saveModeLater(posture.id, mode.name) {
            val md = JSONObject()
            md.put("sig", sig)
            md.put("room", room)
            md.put("cur", LayoutStore.placedToJson(cur))
            base?.let { md.put("base", LayoutStore.placedToJson(it)) }
            prev?.let { md.put("prev", LayoutStore.placedToJson(it)).put("typed", typed) }
            md.put("tunes", tunes)
            md.put("taps", taps)
            if (!mean.isNaN()) md.put("sensorMean", mean)
            md.put("fieldL", LayoutStore.fromDoubles(fieldL))
            md.put("fieldR", LayoutStore.fromDoubles(fieldR))
            md.put("place", JSONArray().apply { for (a in places) put(LayoutStore.fromDoubles(a)) })
            md.put("thumbs", JSONArray().apply { for (a in thumbs) put(LayoutStore.fromDoubles(a)) })
            val st = JSONObject()
            for ((k, v) in stats) st.put(k, LayoutStore.fromDoubles(v))
            md.put("stats", st)
            val fit = JSONObject()
            for ((k, v) in samples) {
                val a = DoubleArray(v.size + 1)
                a[0] = (halves[k] ?: 0).toDouble()
                System.arraycopy(v, 0, a, 1, v.size)
                fit.put(k, LayoutStore.fromDoubles(a))
            }
            md.put("fit", fit)
            own?.let { kept -> md.put("own", JSONObject().apply { for ((k, v) in kept) put(k, LayoutStore.fromDoubles(v)) }) }
            if (habit.isNotEmpty()) md.put("habit", JSONObject().apply { for ((k, v) in habit) put(k, LayoutStore.fromDoubles(v)) })
            md.put("behavior", seen)
            md
        }
    }

    companion object {
        const val TUNE_EVERY = 150
        /** Room a fitted shape leaves round itself, mm (3 dp). */
        const val STONE_GAP_MM = 3.0 * 25.4 / 160.0
        /** Typing-test taps kept per key for its fitted shape (the newest). */
        const val FIT_KEEP = 120
        /** Everyday taps between shape refits. */
        const val REFIT_EVERY = 60
        /** A keyboard that moves further than this in one go (mm) is looked for where it is now, not where it was. */
        const val EYES_LEAD = 2.5
        /** Taps of a test on one key that say something about where it is aimed for. */
        const val MIN_AIM = 3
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

        /** [keyWidth] and [keyHeight] can be ones being tried out rather than the ones in the settings. */
        /** What can be the room under a keyboard, mm: two navigation bars and a little, at most. */
        val ROOM = 0.0..24.0

        /** The most height the keys may take, mm. */
        fun areaMm(d: DisplayMm): Double = d.heightMm * (if (d.heightMm > d.widthMm) 0.40 else 0.50)

        /**
         * The room under the keys that a layout was saved with. Its signature has it, and where the
         * keys may end, both rounded to a tenth of a millimetre; this is a height that rounds to both,
         * so the layout is recognised again, here and by the builds before this one. [areaMm] is the
         * room between the two, if it is known.
         */
        fun reserveOf(sig: String, areaMm: Double?): Double? {
            val f = sig.split("|")
            val low = f.getOrNull(4)?.toDoubleOrNull() ?: return null
            val high = f.getOrNull(5)?.toDoubleOrNull()
            if (high == null || areaMm == null) return low
            val from = maxOf(low - 0.05, high - areaMm - 0.05)
            val to = minOf(low + 0.05, high - areaMm + 0.05)
            return if (from < to) (from + to) / 2 else low
        }

        /**
         * The key width and height that give a saved layout the size it has, when the ones set now
         * would give another; null when there is nothing to change.
         */
        fun sizeOf(sig: String, prefs: Prefs, postureId: String, d: DisplayMm, m: Mode): Pair<Float, Float>? {
            val f = sig.split("|")
            val px = f.getOrNull(0)?.toDoubleOrNull() ?: return null
            val py = f.getOrNull(1)?.toDoubleOrNull() ?: return null
            val now = paramsFor(prefs, postureId, d, m, 0.0)
            fun same(a: Double, b: Double) = abs(a - b) < 0.0051
            if (same(now.pitchX, px) && same(now.pitchY, py)) return null
            // both only ever grow with their setting, so the one that gives this size is found by halving
            fun find(want: Double, stay: Float, pitch: (Float) -> Double): Float {
                for (plain in floatArrayOf(stay, 1f)) if (same(pitch(plain), want)) return plain
                var lo = 0.85f
                var hi = 1.25f
                repeat(24) { val mid = (lo + hi) / 2; if (pitch(mid) < want) lo = mid else hi = mid }
                return if (same(pitch(hi), want)) hi else stay
            }
            val width = find(px, prefs.keyWidthFor(postureId)) { paramsFor(prefs, postureId, d, m, 0.0, keyWidth = it).pitchX }
            val height = find(py, prefs.keyHeightFor(postureId)) { paramsFor(prefs, postureId, d, m, 0.0, keyHeight = it).pitchY }
            return width to height
        }

        fun paramsFor(prefs: Prefs, postureId: String, d: DisplayMm, m: Mode, reserveMm: Double,
                      keyWidth: Float = prefs.keyWidthFor(postureId), keyHeight: Float = prefs.keyHeightFor(postureId)): LayoutSolver.Params {
            val w = d.widthMm
            val s = prefs.keyScaleFor(postureId).toDouble()
            val hs = keyHeight.toDouble()
            val ws = keyWidth.toDouble()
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
            val areaH = areaMm(d)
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
