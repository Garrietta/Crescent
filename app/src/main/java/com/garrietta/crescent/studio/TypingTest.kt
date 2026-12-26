package com.garrietta.crescent.studio

import com.garrietta.crescent.core.PadChoice
import com.garrietta.crescent.core.ReachFit
import com.garrietta.crescent.core.TapLabeler
import com.garrietta.crescent.core.Templates
import com.garrietta.crescent.core.TestHistory
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.keyboard.KeyKind
import com.garrietta.crescent.keyboard.Pages
import com.garrietta.crescent.layout.LayoutEngine
import com.garrietta.crescent.layout.Mode
import com.garrietta.crescent.layout.Placed
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One typing test. Because the lines are known, every tap can be matched to the letter that was
 * meant, hits and misses alike, which says far more about a hand than everyday typing does.
 */
class TypingTest(private val engine: LayoutEngine, val lines: List<String>, val startedAt: Long) {
    var index = 0; private set
    private val events = ArrayList<TapLabeler.Event>()
    val samples = ArrayList<TapLabeler.Sample>()
    val results = ArrayList<TapLabeler.Result>()
    private var letters = 0
    private var spent = 0L
    private var lineStart = 0L

    val done get() = index >= lines.size
    val line get() = lines[min(index, lines.size - 1)]

    fun typing(now: Long) { if (lineStart == 0L) lineStart = now }
    fun tap(e: TapLabeler.Event) { events.add(e) }

    /**
     * Ends the line. Its taps are labelled with checks (see [TapLabeler]): a far-off key is a slip
     * and teaches nothing, and a delete counts only when it was an accident beside the key due next.
     */
    fun finishLine(now: Long, skipped: Boolean) {
        if (!skipped) {
            val r = engine.labeler().label(line, ArrayList(events))
            results.add(r)
            samples.addAll(r.samples)
            if (lineStart > 0) spent += now - lineStart
            letters += line.length
        }
        events.clear()
        lineStart = 0L
        index++
    }

    val taps get() = samples.count { it.kind != TapLabeler.BACKSPACE }
    val hits get() = samples.count { it.kind == TapLabeler.HIT }
    val accuracy get() = if (taps == 0) 0.0 else 100.0 * hits / taps
    val wpm get() = if (spent <= 0) 0.0 else (letters / 5.0) / (spent / 60000.0)

    companion object {
        const val LINES = 8

        val ALL = listOf(
            "the quick brown fox jumps over the lazy dog",
            "pack my box with five dozen liquor jugs",
            "how vexingly quick daft zebras jump",
            "sphinx of black quartz judge my vow",
            "we should grab dinner after the game tonight",
            "please send me the photos from the weekend",
            "the meeting moved to thursday afternoon",
            "can you pick up milk and bread on the way home",
            "i just finished the first draft of the report",
            "my phone keyboard finally fits my thumbs",
            "let me know when you are free to talk",
            "the weather looks great for a long walk",
            "jazz musicians often improvise quickly",
            "thanks again for your help yesterday",
            "remind me to water the plants tomorrow",
            "she typed every word without a single mistake",
            "we are running a few minutes late",
            "happy birthday hope you have an amazing year",
            "excited to try the new taco place downtown",
            "could you review this before friday",
            "the kids built a fort from old boxes",
            "every key should sit right under my thumb",
        )

        fun pick(): List<String> = ALL.shuffled().take(LINES)

        /** How far [typed] agrees with [line], and whether something after that is wrong. */
        fun agree(line: String, typed: String): Pair<Int, Boolean> {
            var i = 0
            while (i < line.length && i < typed.length && line[i].equals(typed[i], ignoreCase = true)) i++
            return i to (i < typed.length && typed.trimEnd().length > i)
        }
    }
}

/** What a finished test found and what it would change. Working it out solves layouts: off the main thread. */
class TestReport(private val engine: LayoutEngine, private val prefs: Prefs, private val test: TypingTest) {
    private val screen = engine.posture.id
    val split = engine.mode == Mode.SPLIT
    private val record = engine.recordTest(test.results, test.wpm, test.accuracy, test.startedAt)
    val history: List<TestHistory.Test> = engine.testHistory().filter { it.mode == engine.mode.name }
    /** The whole hand first: how each thumb's taps land as a group. */
    private val reach: ReachFit.Result? = try { engine.reachFit(test.samples, record.time) } catch (_: Exception) { null }
    private val verdicts: List<PadChoice.Verdict> =
        if (split) PadChoice.decide(prefs.splitRowsFor(screen), prefs.splitSharedFor(screen), engine.padHistoryEvidence()) else emptyList()

    /** Keys whose touch area goes to where they were tapped, where the keys themselves keep to one line. */
    private val areas: List<String> = if (engine.even) engine.areasMoved(test.samples) else emptyList()

    /** How much each key is used, where that shows in its size. */
    val use: Map<String, Double> = if (engine.even) emptyMap() else engine.relativeFreq()
    /** The keys as they are drawn now, and as they would be. */
    val now: Array<Placed> = engine.stones
    val then: Array<Placed>
    /** What it changes, a line for each thing. */
    val changes: List<String>

    init {
        val fit = if (engine.even) null else engine.previewFit(test.samples)
        val said = ArrayList<String>()
        val hand = reach?.let { engine.describeReach(it) } ?: emptyList()
        said.addAll(hand)
        val moves = verdicts.filter { it.moves() }
        for (v in moves) said.add(v.why)
        val sized = fit?.change?.entries?.sortedByDescending { abs(it.value) }?.filter { abs(it.value) >= SEEN } ?: emptyList()
        for ((slot, by) in sized.take(5)) {
            val pct = abs(by * 100).roundToInt()
            said.add(if (by > 0) "${name(slot)} grows $pct% where your taps for it land" else "${name(slot)} gives $pct% to a neighbour your taps land on")
        }
        if (sized.size > 5) said.add("${sized.size - 5} more keys change size a little")
        // nobody sees a touch area, so it isn't promised as something to look for
        if (areas.isNotEmpty()) said.add("The keys stay in line. Out of sight, " + when {
            areas.size == 1 -> "the touch area of ${name(areas[0])} goes to where you tap"
            areas.size <= 5 -> "the touch areas of ${listed(areas)} go to where you tap"
            else -> "${areas.size} touch areas go to where you tap, ${listed(areas.take(3))} the furthest"
        })
        val moved = if (hand.isNotEmpty() && reach != null) engine.previewReach(reach) else null
        if (moved != null && !engine.even) {
            // said plainly, or it reads as a promise the screen can't keep
            val d = reach!!.damped(engine.pitchX)
            val low = listOfNotNull(d.left?.dy, d.right?.dy).minOrNull() ?: 0.0
            if (low <= -0.5 && moved.map { k -> k.y - (engine.placed(k.slot)?.y ?: k.y) }.average() > 0.4 * low)
                said.add("The bottom row already stands on the navigation bar, so the keys can't go much lower. Your touches count as if they had")
            for ((half, who) in if (split) listOf(0 to "The left half", 1 to "The right half") else listOf(-1 to "The keyboard")) {
                val asked = listOfNotNull(if (half != 1) d.left?.dx else null, if (half != 0) d.right?.dx else null)
                if (asked.isEmpty()) continue
                val aside = asked.average()
                val went = moved.filter { !split || it.cluster == half }.map { k -> k.x - (engine.placed(k.slot)?.x ?: k.x) }.average()
                if (abs(aside) >= 0.5 && went / aside < 0.4)
                    said.add("$who already reaches the edge of the screen, so it can't go much further ${if (aside > 0) "right" else "left"}. Your touches count as if it had")
            }
        }
        changes = said
        then = if (engine.even) moved ?: now else engine.previewStones(test.samples, reach)
    }

    /** The letters that were missed most. */
    val worst: List<Pair<String, Int>> = test.samples.filter { it.kind != TapLabeler.HIT && it.kind != TapLabeler.BACKSPACE && it.slot != null }
        .groupingBy { it.slot }.eachCount().entries.sortedByDescending { it.value }.take(4).map { name(it.key) to it.value }

    /** What was kept out of the fit, and why. */
    val aside: String = run {
        val slips = test.samples.count { it.kind == TapLabeler.SLIP }
        val over = test.samples.count { it.kind == TapLabeler.REACH }
        val meant = test.results.sumOf { it.ignoredBackspaces }
        val parts = ArrayList<String>()
        if (slips > 0) parts.add(if (slips == 1) "1 slip far from its key" else "$slips slips far from their keys")
        if (over > 0) parts.add(if (over == 1) "1 reach to the other half" else "$over reaches to the other half")
        if (meant > 0) parts.add(if (meant == 1) "1 delete you meant" else "$meant deletes you meant")
        if (parts.isEmpty()) "" else "Left out, because they say nothing about your aim: " + parts.joinToString(", ")
    }

    /** Makes the changes and saves them. Returns what was done, in words, and the keys as they are now. */
    fun apply(): Pair<String, Array<Placed>> {
        engine.store.keepBefore(screen, "the typing test", prefs)
        engine.ingestTest(test.samples)
        val hand = reach?.let { try { engine.applyReachFit(it) } catch (_: Exception) { emptyList() } } ?: emptyList()
        val nudged = engine.tuneNow(3)
        val moves = verdicts.filter { it.moves() }
        if (moves.isNotEmpty()) {
            val rows = prefs.splitRowsFor(screen)
            val both = prefs.splitSharedFor(screen)
            for (v in moves) {
                rows[v.row] = v.newSplit
                both[v.row] = v.newShared
            }
            prefs.setSplitRowsFor(screen, rows)
            prefs.setSplitSharedFor(screen, both)
        }
        engine.forgetSteps()
        prefs.bumpErgo()
        // read back what was saved: the moved keys, a fresh solve if a letter changed halves, the fitted shapes
        reopen()
        val done = ArrayList<String>()
        val keys = engine.stones
        // keys that keep to one line go together, or not at all
        val went = if (engine.even) differ(now, keys) else hand.isNotEmpty()
        if (went) done.add("moved the keyboard to your reach")
        for (v in moves) done.add("put ${v.letter.uppercase()} on " + when (v.to) { PadChoice.BOTH -> "both halves"; PadChoice.LEFT -> "the left half"; else -> "the right half" })
        val shaped = engine.fitted?.change?.count { abs(it.value) >= SEEN } ?: 0
        if (shaped > 0) done.add("fitted ${keys(shaped)} to your taps")
        if (areas.isNotEmpty()) done.add("fitted ${if (areas.size == 1) "1 touch area" else "${areas.size} touch areas"} to your taps")
        if (nudged > 0 && !engine.even) done.add("nudged ${keys(nudged)}")
        engine.markTestApplied(record.time, done.joinToString("; "))
        return (if (done.isEmpty()) "Not enough to go on yet. Another round will tell" else sentence(done)) to keys
    }

    /** Everything as it was before [apply], the test's own taps kept for the next one to build on. Returns the keys. */
    fun undo(): Array<Placed> {
        if (engine.store.putBack(screen, prefs) != null) {
            prefs.bumpErgo()
            reopen()
            engine.markTestApplied(record.time, "undone")
        }
        return engine.stones
    }

    private fun reopen() { engine.open(engine.posture, engine.display, engine.mode, engine.params.yMin) }

    private fun keys(n: Int) = if (n == 1) "1 key" else "$n keys"

    /** Whether somebody would see a difference between two pictures of the keyboard. */
    private fun differ(a: Array<Placed>, b: Array<Placed>): Boolean {
        val was = a.associateBy { it.slot }
        return b.any { q -> was[q.slot]?.let { hypot(q.x - it.x, q.y - it.y) > 0.2 || abs(q.w - it.w) > 0.1 || abs(q.h - it.h) > 0.1 } ?: true }
    }

    private fun listed(slots: List<String>): String {
        val all = slots.map { name(it) }.distinct() // a letter on both halves is one name
        return if (all.size == 1) all[0] else all.dropLast(1).joinToString(", ") + " and " + all.last()
    }

    private fun sentence(l: List<String>): String {
        val s = if (l.size == 1) l[0] else l.dropLast(1).joinToString(", ") + " and " + l.last()
        return s.replaceFirstChar { it.uppercase() }
    }

    val headline get() = String.format(Locale.US, "%.0f of 100 taps on the key", test.accuracy)
    val speed get() = String.format(Locale.US, "%.0f words a minute", test.wpm)

    companion object {
        /** A key that grew or shrank by less than this looks the same, so it isn't worth a line. */
        private const val SEEN = 0.08

        /** A key's name for people. */
        fun name(slot: String): String {
            if (slot.startsWith(Templates.SPACE)) return "Space"
            val cap = Pages.letters[slot] ?: return slot
            return if (cap.kind == KeyKind.CHAR && cap.isLetter) cap.label.uppercase() else if (cap.kind == KeyKind.CHAR) "“${cap.label}”" else cap.name
        }
    }
}
