package com.garrietta.crescent

import com.garrietta.crescent.core.ReachFit
import com.garrietta.crescent.core.ThumbProfile
import com.garrietta.crescent.core.TuneAdvisor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Garrett's Dec 14 recording: both halves sat about 6 mm right of where his thumbs land, ~40% of
 * taps typed the key to the left, and the typing test kept the keyboard still because it judged
 * the offset to "follow what you see". An offset that big lands on the neighbouring key whatever
 * its cause: the keys must move; and whether taps follow the keys is judged by how far the keys
 * really moved, not by what was planned.
 */
class ReachHoldCapTest {

    private val pitchX = 7.6
    private val pitchY = 9.0

    private fun profile(right: Boolean) = ThumbProfile.defaults(right, 180.0, 150.0)

    private fun keys(p: ThumbProfile): LinkedHashMap<String, DoubleArray> {
        val out = LinkedHashMap<String, DoubleArray>()
        for ((ri, r) in doubleArrayOf(42.0, 53.0, 64.0).withIndex()) {
            for (ci in 0 until 5) out["r${ri}c$ci"] = p.pointAt(Math.toRadians(18.0 + ci * 15.0), r)
        }
        return out
    }

    private fun taps(keys: Map<String, DoubleArray>, at: (String, DoubleArray) -> DoubleArray, rnd: Random): List<ReachFit.Tap> {
        val out = ArrayList<ReachFit.Tap>()
        for ((slot, c) in keys) repeat(8) {
            val t = at(slot, c)
            out.add(ReachFit.Tap(slot, c[0], c[1], t[0] + rnd.nextGaussian() * 1.2, t[1] + rnd.nextGaussian() * 1.2, 0.0))
        }
        return out
    }

    @Test
    fun onlyAboutTwoMillimetresCanBeHeldBackAsAim() {
        val p = profile(false)
        val k = keys(p)
        val res = ReachFit.fit(taps(k, { _, c -> doubleArrayOf(c[0] - 6.0, c[1]) }, Random(1)), p, profile(true), pitchX, pitchY)
        val f = res.left!!
        f.followX = 1.0 // judged (wrongly) to follow what you see
        f.followY = 1.0
        f.followShape = 1.0
        val cap = ReachFit.heldCap(pitchX)
        assertEquals(1.9, cap, 1e-9) // a quarter of a 7.6 mm key
        assertEquals(cap, hypot(f.heldX(pitchX), f.heldY(pitchX)), 1e-9)
        assertTrue(f.heldX(pitchX) < -1.8)
        val d = res.damped(pitchX).left!!
        val moved = meanMove(d, p, k)
        assertTrue("the keys still move most of the way: $moved", moved[0] < -2.5 && moved[0] > -ReachFit.DAMPING * 6.0 - 0.3)
        // a small offset that follows the keys is still held back completely
        val small = ReachFit.fit(taps(k, { _, c -> doubleArrayOf(c[0], c[1] - 1.5) }, Random(2)), p, profile(true), pitchX, pitchY)
        small.left!!.followX = 1.0
        small.left!!.followY = 1.0
        small.left!!.followShape = 1.0
        val smallMove = meanMove(small.damped(pitchX).left!!, p, k)
        assertTrue("a 1.5 mm offset that follows the keys stays held: ${smallMove.toList()}", hypot(smallMove[0], smallMove[1]) < 0.2)
    }

    @Test
    fun aPlannedMoveThatNeverHappenedIsNotEvidence() {
        // last test: taps 6 mm left, the keys were to move 4.2 mm left - but that move was undone
        val p = profile(false)
        val k = keys(p)
        val first = ReachFit.fit(taps(k, { _, c -> doubleArrayOf(c[0] - 6.0, c[1]) }, Random(3)), p, profile(true), pitchX, pitchY)
        val applied = first.damped(pitchX).left!!
        assertTrue("planned to move about 4 mm left: ${meanMove(applied, p, k).toList()}", meanMove(applied, p, k)[0] < -3.5)
        val memory = ReachFit.Memory.of(first.left!!, applied, p)!!
        // this test: the keys are where they were, the taps where they were
        val second = ReachFit.fit(taps(k, { _, c -> doubleArrayOf(c[0] - 6.0, c[1]) }, Random(4)), p, profile(true), pitchX, pitchY)
        val judgedByPlan = second.left!!.copyForTest()
        judgedByPlan.learnFrom(memory, p)
        assertTrue("judged by the plan, the offset seems to follow the keys: ${judgedByPlan.followX}", judgedByPlan.followX > 0.7)
        val judgedByWhatHappened = second.left!!
        judgedByWhatHappened.learnFrom(memory.realized(0.0, 0.0), p)
        assertTrue("judged by what really moved, nothing says so: ${judgedByWhatHappened.followX}", judgedByWhatHappened.followX < 0.3)
    }

    /**
     * The recording, played forward: the thumbs land 6 mm left of the keys (where the keys used to
     * be), and a stale memory says that follows the keys. Each test the keys move by what was
     * applied; the next test judges by that real move. Within three tests the keys are under the
     * thumbs.
     */
    @Test
    fun theKeyboardComesBackUnderTheThumbs() {
        var p = profile(false)
        val k = keys(p)
        val thumbs = k.mapValues { (_, c) -> doubleArrayOf(c[0] - 6.0, c[1]) }
        val rnd = Random(5)
        // stale: "follows what you see", from a move that was undone
        var memory: ReachFit.Memory? = ReachFit.Memory().apply { followX = 1.0; followY = 1.0; followShape = 1.0; sdx = -6.0 }
        var lastKeys = k.mapValues { it.value.clone() }
        val errors = ArrayList<Double>()
        repeat(4) {
            val res = ReachFit.fit(taps(k, { s, _ -> thumbs.getValue(s) }, rnd), p, profile(true), pitchX, pitchY)
            val f = res.left ?: return@repeat
            // how far the keys really moved since the last test
            var ax = 0.0
            var ay = 0.0
            for ((s, c) in k) { ax += c[0] - lastKeys.getValue(s)[0]; ay += c[1] - lastKeys.getValue(s)[1] }
            ax /= k.size
            ay /= k.size
            f.learnFrom(memory?.realized(ax, ay), p)
            val d = res.damped(pitchX).left!!
            memory = ReachFit.Memory.of(f, d, p)
            lastKeys = k.mapValues { it.value.clone() }
            for ((_, c) in k) { val m = d.offsetAt(p, c[0], c[1]); c[0] += m[0]; c[1] += m[1] }
            p = d.apply(p)
            var e = 0.0
            for ((s, c) in k) e += hypot(c[0] - thumbs.getValue(s)[0], c[1] - thumbs.getValue(s)[1])
            errors.add(e / k.size)
        }
        assertTrue("first test already moves well over 2 mm: $errors", errors[0] < 6.0 - 2.5)
        assertTrue("under the thumbs within three tests: $errors", errors[2] < 1.2)
    }

    private fun ReachFit.ThumbFit.copyForTest(): ReachFit.ThumbFit = scaled(1.0)

    /** Mean move of the keys under a correction, mm. */
    private fun meanMove(f: ReachFit.ThumbFit, p: ThumbProfile, k: Map<String, DoubleArray>): DoubleArray {
        var x = 0.0
        var y = 0.0
        for (c in k.values) { val m = f.offsetAt(p, c[0], c[1]); x += m[0]; y += m[1] }
        return doubleArrayOf(x / k.size, y / k.size)
    }

    // ------------------------------------------------------------------ the AI review

    private fun snapshot(): TuneAdvisor.Snapshot {
        val s = TuneAdvisor.Snapshot()
        s.mode = "SPLIT"
        s.pitchX = pitchX
        s.pitchY = pitchY
        s.splitRows = intArrayOf(5, 5, 4)
        s.halfOffset[0] = doubleArrayOf(-5.3, 0.8, 140.0)
        s.halfOffset[1] = doubleArrayOf(-6.0, 0.1, 120.0)
        s.keys.add(TuneAdvisor.KeyInfo().apply { slot = "r0c2"; label = 'e'; taps = 40.0; half = 0 })
        return s
    }

    @Test
    fun theReviewSeesWhereEachHalfSitsAndCanShiftIt() {
        val p = TuneAdvisor.payload(snapshot())
        assertTrue(p, p.contains("test offset by half: L dx=-5.30 dy=+0.80 (n=140); R dx=-6.00 dy=+0.10 (n=120);"))
        assertTrue(TuneAdvisor.systemPrompt().contains("SHIFT <L|R|ALL>"))
        val a = TuneAdvisor.parse("SUMMARY both halves sit right of your thumbs\nSHIFT L -4.5 0.5\nSHIFT R -9 0", snapshot())
        assertEquals(-4.5, a.shifts[0]!![0], 1e-9)
        // capped at 5 mm
        assertEquals(-5.0, a.shifts[1]!![0], 1e-9)
        val all = TuneAdvisor.parse("SHIFT ALL -2 0", snapshot())
        assertEquals(2, all.shifts.size)
        // a full-width keyboard has no halves to shift on their own
        val full = snapshot().apply { mode = "FULL"; splitRows = null }
        assertTrue(TuneAdvisor.parse("SHIFT L -2 0", full).shifts.isEmpty())
        assertEquals(2, TuneAdvisor.parse("SHIFT ALL -2 0", full).shifts.size)
        assertNull(TuneAdvisor.parse("SHIFT L nope 0", snapshot()).shifts[0])
    }
}
