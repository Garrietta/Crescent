package com.garrietta.crescent

import com.garrietta.crescent.core.AdaptiveModel
import com.garrietta.crescent.core.LayoutSolver
import com.garrietta.crescent.core.ReachFit
import com.garrietta.crescent.core.ThumbProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.hypot

/**
 * Repeated typing tests: reach errors (taps land where the thumb goes, wherever the keys are)
 * converge; aim offsets relative to what you see (taps land the same way off every key, wherever
 * it is drawn) are recognised after one move and stop moving the keyboard.
 */
class ReachMemoryTest {

    private val pitchX = 8.6
    private val pitchY = 10.0

    private fun profile(right: Boolean) = ThumbProfile.defaults(right, 180.0, 150.0)

    /** One half: 3 rows x 5 keys in the thumb's band. */
    private fun keys(p: ThumbProfile): LinkedHashMap<String, DoubleArray> {
        val out = LinkedHashMap<String, DoubleArray>()
        val radii = doubleArrayOf(42.0, 53.0, 64.0)
        for ((ri, r) in radii.withIndex()) {
            for (ci in 0 until 5) out["r${ri}c$ci"] = p.pointAt(Math.toRadians(18.0 + ci * 15.0), r)
        }
        return out
    }

    /** How a person's taps land for a key drawn at (x, y). */
    private fun interface Hand {
        fun tap(slot: String, x: Double, y: Double): DoubleArray
    }

    /**
     * One round on the left thumb: taps from the hand, the fit (knowing the last round), and the
     * keys and profile after applying it. Returns the measured fit.
     */
    private class Round(var p: ThumbProfile, val keys: LinkedHashMap<String, DoubleArray>) {
        var memory: ReachFit.Memory? = null
        var lastApplied: ReachFit.ThumbFit? = null

        fun run(hand: Hand, rnd: Random, noise: Double, pitchX: Double, pitchY: Double, right: ThumbProfile): ReachFit.ThumbFit? {
            val taps = ArrayList<ReachFit.Tap>()
            for ((slot, c) in keys) {
                repeat(8) {
                    val t = hand.tap(slot, c[0], c[1])
                    taps.add(ReachFit.Tap(slot, c[0], c[1], t[0] + rnd.nextGaussian() * noise, t[1] + rnd.nextGaussian() * noise, 0.0))
                }
            }
            val res = ReachFit.fit(taps, p, right, pitchX, pitchY)
            val f = res.left ?: return null
            f.learnFrom(memory, p)
            val d = res.damped(pitchX).left!!
            memory = ReachFit.Memory.of(f, d, p)
            lastApplied = d
            for ((_, c) in keys) {
                val m = d.offsetAt(p, c[0], c[1])
                c[0] += m[0]
                c[1] += m[1]
            }
            p = d.apply(p)
            return f
        }
    }

    private fun centroid(keys: Map<String, DoubleArray>): DoubleArray {
        var x = 0.0
        var y = 0.0
        for (c in keys.values) { x += c[0]; y += c[1] }
        return doubleArrayOf(x / keys.size, y / keys.size)
    }

    @Test
    fun aReachErrorKeepsBeingCorrected() {
        // the thumb lands 2.5 mm right and 1.5 mm up of where setup put every key, wherever they are drawn
        val start = profile(false)
        val keys = keys(start)
        val goal = keys.mapValues { (_, c) -> doubleArrayOf(c[0] + 2.5, c[1] + 1.5) }
        val hand = Hand { slot, _, _ -> goal.getValue(slot) }
        val round = Round(start, keys)
        val rnd = Random(3)
        val r1 = round.run(hand, rnd, 1.2, pitchX, pitchY, profile(true))!!
        assertEquals(0.0, r1.followShift(), 1e-9)
        val r2 = round.run(hand, rnd, 1.2, pitchX, pitchY, profile(true))!!
        assertTrue("world-fixed taps don't follow the keys: ${r2.followShift()}", r2.followShift() < 0.3)
        // the keys end up close to where the thumb lands
        round.run(hand, rnd, 1.2, pitchX, pitchY, profile(true))
        var err = 0.0
        for ((slot, c) in keys) err += hypot(c[0] - goal.getValue(slot)[0], c[1] - goal.getValue(slot)[1])
        err /= keys.size
        assertTrue("keys should converge on the taps, mean error $err", err < 0.5)
    }

    @Test
    fun anAimOffsetThatFollowsTheKeysStopsMovingThem() {
        // fingers land 1.8 mm low and 0.6 mm right of every key, wherever it is drawn
        val start = profile(false)
        val keys = keys(start)
        val hand = Hand { _, x, y -> doubleArrayOf(x + 0.6, y - 1.8) }
        val round = Round(start, keys)
        val rnd = Random(5)
        val c0 = centroid(keys)
        val r1 = round.run(hand, rnd, 1.2, pitchX, pitchY, profile(true))!!
        val first = hypot(round.lastApplied!!.dx, round.lastApplied!!.dy)
        assertTrue("first round has no history and moves: $first", first > 0.8)
        assertEquals(0.0, r1.followShift(), 1e-9)
        val r2 = round.run(hand, rnd, 1.2, pitchX, pitchY, profile(true))!!
        assertTrue("the same offset came back after the move: ${r2.followShift()}", r2.followShift() > 0.7)
        val second = hypot(round.lastApplied!!.dx, round.lastApplied!!.dy)
        assertTrue("second round holds the shift back: $second vs $first", second < 0.35 * first)
        // many more rounds: the keyboard doesn't walk away
        repeat(8) { round.run(hand, rnd, 1.2, pitchX, pitchY, profile(true)) }
        val c1 = centroid(keys)
        val drift = hypot(c1[0] - c0[0], c1[1] - c0[1])
        assertTrue("bounded drift after 10 rounds: $drift mm", drift < 1.6 * hypot(0.6, 1.8))
    }

    @Test
    fun aNewGripIsCorrectedAfterTheKeyboardLearnedToHoldStill() {
        // four tests of fingers landing low (held back), then the thumb sits 3 mm further right for real
        val start = profile(false)
        val keys = keys(start)
        val orig = keys.mapValues { it.value.clone() }
        var round = 0
        val hand = Hand { slot, x, y -> if (round <= 4) doubleArrayOf(x, y - 1.8) else doubleArrayOf(orig.getValue(slot)[0] + 3.0, y - 1.8) }
        val r = Round(start, keys)
        val rnd = Random(21)
        repeat(4) { round++; r.run(hand, rnd, 1.2, pitchX, pitchY, profile(true)) }
        val before = centroid(keys)[0] - centroid(orig)[0]
        repeat(5) { round++; r.run(hand, rnd, 1.2, pitchX, pitchY, profile(true)) }
        val after = centroid(keys)[0] - centroid(orig)[0]
        assertTrue("sideways reach corrected after the grip changed: ${after - before} of 3 mm", after - before > 2.0)
    }

    @Test
    fun aMixOfReachAndAimMovesOnlyTheReachShare() {
        // half the offset is where the thumb lands (world), half follows the keys
        val start = profile(false)
        val keys = keys(start)
        val goal = keys.mapValues { (_, c) -> doubleArrayOf(c[0] + 1.5, c[1]) }
        val hand = Hand { slot, x, y -> doubleArrayOf(goal.getValue(slot)[0] + 0.0 * x, y - 1.5) }
        val round = Round(start, keys)
        val rnd = Random(11)
        repeat(6) { round.run(hand, rnd, 1.0, pitchX, pitchY, profile(true)) }
        val dx = keys.entries.sumOf { (s, c) -> c[0] - goal.getValue(s)[0] } / keys.size
        assertTrue("x (world reach) converges: $dx", kotlin.math.abs(dx) < 0.5)
    }

    @Test
    fun aRadialUndershootRelativeToTheKeysIsHeldBack() {
        // taps fall short of every key by up to 1.8 mm at the far end, wherever the key is drawn
        // (within what the touch targets can take: bigger offsets are corrected whatever their cause)
        val start = profile(false)
        val keys = keys(start)
        val pivot = doubleArrayOf(start.pivotX, start.pivotY)
        val hand = Hand { _, x, y ->
            val r = hypot(x - pivot[0], y - pivot[1])
            val k = 1 - 0.028 * (r - 42.0) / 22.0
            doubleArrayOf(pivot[0] + (x - pivot[0]) * k, pivot[1] + (y - pivot[1]) * k)
        }
        val round = Round(start, keys)
        val rnd = Random(9)
        round.run(hand, rnd, 1.0, pitchX, pitchY, profile(true))
        val outer1 = round.lastApplied!!.outerChange()
        val r2 = round.run(hand, rnd, 1.0, pitchX, pitchY, profile(true))!!
        assertTrue("reach error came back after the move: ${r2.followShape}", r2.followShape > 0.6)
        val outer2 = round.lastApplied!!.outerChange()
        assertTrue("second round shortens reach much less: $outer2 vs $outer1", kotlin.math.abs(outer2) < 0.5 * kotlin.math.abs(outer1))
    }

    @Test
    fun aNewGripHalvesTheHeldShare() {
        val m = ReachFit.Memory()
        m.followX = 1.0
        m.followY = 1.0
        m.followShape = 1.0
        val p = profile(false)
        val keys = keys(p)
        val taps = ArrayList<ReachFit.Tap>()
        val rnd = Random(2)
        for ((slot, c) in keys) repeat(8) {
            taps.add(ReachFit.Tap(slot, c[0], c[1], c[0] + 2 + rnd.nextGaussian(), c[1] + rnd.nextGaussian(), 0.0))
        }
        val f = ReachFit.fit(taps, p, profile(true), pitchX, pitchY).left!!
        f.learnFrom(m, p)
        // sideways, taps now land 2 mm off where they used to: a new grip, so the share halves
        assertEquals(ReachFit.FOLLOW_FADE, f.followX, 1e-9)
        assertEquals(ReachFit.FOLLOW_FADE, f.followShape, 1e-9)
        // up/down nothing changed: still held
        assertEquals(1.0, f.followY, 1e-9)
    }

    @Test
    fun memoryRoundTrips() {
        val p = profile(true)
        val keys = keys(p)
        val taps = ArrayList<ReachFit.Tap>()
        val rnd = Random(4)
        for ((slot, c) in keys) repeat(8) {
            taps.add(ReachFit.Tap(slot, c[0], c[1], c[0] - 1.5 + rnd.nextGaussian(), c[1] + 1 + rnd.nextGaussian(), 1.0))
        }
        val res = ReachFit.fit(taps, profile(false), p, pitchX, pitchY)
        val f = res.right!!
        val m = ReachFit.Memory.of(f, res.damped(pitchX).right, p)!!
        val back = ReachFit.Memory.fromArray(m.toArray())!!
        assertTrue(back.right)
        assertEquals(m.sdx, back.sdx, 1e-12)
        assertEquals(m.mdy, back.mdy, 1e-12)
        assertEquals(keys.size, back.px.size)
        for (i in back.px.indices) {
            assertEquals(m.px[i], back.px[i], 1e-12)
            assertEquals(m.my[i], back.my[i], 1e-12)
        }
        assertEquals(null, ReachFit.Memory.fromArray(doubleArrayOf(1.0, 2.0)))
    }

    // ------------------------------------------------------------------ learned stats

    @Test
    fun rebaseKeepsTouchesWhereTheyWere() {
        val l = profile(false)
        val r = profile(true)
        val model = AdaptiveModel(l, r)
        val rnd = Random(7)
        val kx = 50.0
        val ky = 40.0
        val pts = ArrayList<DoubleArray>()
        repeat(30) {
            val p = doubleArrayOf(kx + 1.2 + rnd.nextGaussian() * 0.8, ky - 0.7 + rnd.nextGaussian() * 0.5)
            pts.add(p)
            model.recordTap("q", p[0], p[1], kx, ky, pitchX, pitchY, 0.0, 0.0, l, r)
        }
        val k0 = model.stats["q"]!!
        val mean0x = k0.sx / k0.n
        val mean0y = k0.sy / k0.n
        val var0x = k0.sxx / k0.vn - (k0.sx / k0.n) * (k0.sx / k0.n)
        val var0y = k0.syy / k0.vn - (k0.sy / k0.n) * (k0.sy / k0.n)
        val cov0 = k0.sxy / k0.vn - (k0.sx / k0.n) * (k0.sy / k0.n)
        val before = arrayOf(LayoutSolver.Placed("q", kx, ky, 0.0, 8.6, 10.0, 0, 0, 0.0))
        val after = arrayOf(LayoutSolver.Placed("q", kx + 2.0, ky - 1.0, 0.0, 8.6, 10.0, 0, 0, 0.0))
        model.rebase(before, after)
        val k = model.stats["q"]!!
        // mean touch in the world: unchanged
        assertEquals(kx + mean0x, kx + 2.0 + k.sx / k.n, 1e-9)
        assertEquals(ky + mean0y, ky - 1.0 + k.sy / k.n, 1e-9)
        // spread around the mean: unchanged
        assertEquals(var0x, k.sxx / k.vn - (k.sx / k.n) * (k.sx / k.n), 1e-9)
        assertEquals(var0y, k.syy / k.vn - (k.sy / k.n) * (k.sy / k.n), 1e-9)
        assertEquals(cov0, k.sxy / k.vn - (k.sx / k.n) * (k.sy / k.n), 1e-9)
    }

    @Test
    fun aMissingKeyIsLeftAlone() {
        val model = AdaptiveModel(profile(false), profile(true))
        model.rebase(arrayOf(LayoutSolver.Placed("z", 1.0, 1.0, 0.0, 8.0, 8.0, 0, 0, 0.0)),
            arrayOf(LayoutSolver.Placed("z", 3.0, 3.0, 0.0, 8.0, 8.0, 0, 0, 0.0)))
        assertNotNull(model)
    }
}
