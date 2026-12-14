package com.garrietta.crescent

import com.garrietta.crescent.core.ReachFit
import com.garrietta.crescent.core.ThumbProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The typing test's whole-hand fit, on synthetic hands whose true error is known: a half that
 * sits too far over, a reach that is shorter at the far keys than setup measured, a thumb that
 * sweeps a couple of degrees turned.
 */
class ReachFitTest {

    private val pitchX = 8.6
    private val pitchY = 10.0

    /** A left or right thumb profile on an unfolded-size screen. */
    private fun profile(right: Boolean) = ThumbProfile.defaults(right, 180.0, 150.0)

    /** Key centres in the thumb's comfortable band: 3 rows x 5 keys, like one half of a split layout. */
    private fun keys(p: ThumbProfile): List<Pair<String, DoubleArray>> {
        val out = ArrayList<Pair<String, DoubleArray>>()
        val radii = doubleArrayOf(42.0, 53.0, 64.0)
        for ((ri, r) in radii.withIndex()) {
            for (ci in 0 until 5) {
                val phi = Math.toRadians(18.0 + ci * 15.0)
                out.add("r${ri}c$ci" to p.pointAt(phi, r))
            }
        }
        return out
    }

    /** The true hand: where taps for a key really land relative to it. */
    private class Truth(
        val dx: Double = 0.0, val dy: Double = 0.0,
        /** radial change per mm of distance from rRef (negative: far keys fall short, near keys overshoot) */
        val b: Double = 0.0, val rRef: Double = 53.0,
        val a: Double = 0.0,
        val rotDeg: Double = 0.0,
    ) {
        fun offset(p: ThumbProfile, x: Double, y: Double): DoubleArray {
            val r = p.radius(x, y)
            val ux = (x - p.pivotX) / r
            val uy = (y - p.pivotY) / r
            val side = if (p.right) -1.0 else 1.0
            val tx = -uy * side
            val ty = ux * side
            val rad = a + b * (r - rRef)
            val tan = Math.toRadians(rotDeg) * r
            return doubleArrayOf(dx + rad * ux + tan * tx, dy + rad * uy + tan * ty)
        }
    }

    private fun taps(p: ThumbProfile, keys: List<Pair<String, DoubleArray>>, truth: Truth, noise: Double,
                     perKey: Int = 8, seed: Long = 1): List<ReachFit.Tap> {
        val rnd = Random(seed)
        val pr = if (p.right) 1.0 else 0.0
        val out = ArrayList<ReachFit.Tap>()
        for ((slot, c) in keys) {
            val o = truth.offset(p, c[0], c[1])
            repeat(perKey) {
                out.add(ReachFit.Tap(slot, c[0], c[1], c[0] + o[0] + rnd.nextGaussian() * noise,
                    c[1] + o[1] + rnd.nextGaussian() * noise, pr))
            }
        }
        return out
    }

    private fun fitLeft(t: List<ReachFit.Tap>, p: ThumbProfile) = ReachFit.fit(t, p, profile(true), pitchX, pitchY)

    @Test
    fun aWholeHalfShiftIsAShiftNotKeyByKey() {
        val p = profile(false)
        val k = keys(p)
        // A, Z and Y all land 2 mm right and 1 mm low: the whole half belongs there
        val f = fitLeft(taps(p, k, Truth(dx = 2.0, dy = -1.0), noise = 1.0), p).left
        assertNotNull(f)
        f!!
        assertEquals(2.0, f.dx, 0.5)
        assertEquals(-1.0, f.dy, 0.5)
        assertEquals(0.0, f.b, 0.03)
        assertTrue("rms ${f.rmsBefore} -> ${f.rmsAfter}", f.rmsAfter < 0.5 * f.rmsBefore)
    }

    @Test
    fun farKeysFallingShortMeanAShorterReach() {
        val p = profile(false)
        val k = keys(p)
        // far keys (Y, G, B) land short toward the thumb, near keys (space, enter) overshoot outward
        val f = fitLeft(taps(p, k, Truth(b = -0.12), noise = 1.0), p).left
        assertNotNull(f)
        f!!
        assertTrue("outer reach change ${f.outerChange()}", f.outerChange() < -1.0)
        assertTrue("inner edge change ${f.innerChange()}", f.innerChange() > 0.5)
        assertEquals(-0.12, f.b, 0.04)
        // the corrected profile: shorter comfortable reach, inner edge further out
        val q = f.scaled(ReachFit.DAMPING).apply(p)
        val phi = Math.toRadians(48.0)
        assertTrue(q.bandOut(phi) < p.bandOut(phi) - 1.0)
        assertTrue(q.bandIn(phi) > p.bandIn(phi))
        assertTrue(q.calibrated == p.calibrated)
    }

    @Test
    fun aTurnedThumbIsFollowed() {
        val p = profile(false)
        val truth = Truth(rotDeg = 3.0)
        val k = keys(p)
        val f = fitLeft(taps(p, k, truth, noise = 0.8), p).left
        assertNotNull(f)
        f!!
        // over a 60-degree arc a turn about a far pivot looks almost like a sideways shift, so the
        // fit may split it between the two; what matters is that every key moves where its taps land
        assertTrue("rotation ${Math.toDegrees(f.rot)}", f.rot > Math.toRadians(0.5))
        val err = k.map { (_, c) ->
            val want = truth.offset(p, c[0], c[1])
            val got = f.offsetAt(p, c[0], c[1])
            hypot(want[0] - got[0], want[1] - got[1])
        }.average()
        assertTrue("field error $err mm", err < 0.4)
    }

    @Test
    fun theRightThumbIsMirroredCorrectly() {
        val r = profile(true)
        val k = keys(r)
        val res = ReachFit.fit(taps(r, k, Truth(dx = -1.8, b = -0.08), noise = 1.0), profile(false), r, pitchX, pitchY)
        assertNull(res.left) // no left-thumb taps at all
        val f = res.right!!
        assertEquals(-1.8, f.dx, 0.5)
        // truth: -0.88 mm at the farthest keys; the ridge keeps estimates a little conservative
        assertTrue("outer ${f.outerChange()}", f.outerChange() < -0.4)
    }

    @Test
    fun noiseAloneChangesNothing() {
        val p = profile(false)
        val res = fitLeft(taps(p, keys(p), Truth(), noise = 1.2, perKey = 8, seed = 4), p)
        assertNull(res.left)
        assertEquals(1.0, res.widthScale, 0.0)
        assertEquals(1.0, res.heightScale, 0.0)
    }

    @Test
    fun tooFewKeysChangesNothing() {
        val p = profile(false)
        val res = fitLeft(taps(p, keys(p).take(4), Truth(dx = 3.0), noise = 0.5), p)
        assertNull(res.left)
    }

    @Test
    fun rowsShortenWhenTheBandIsNarrower() {
        val p = profile(false)
        val res = fitLeft(taps(p, keys(p), Truth(b = -0.12), noise = 0.8), p)
        // 70% of a 12% compression, capped at 6% per round
        assertEquals(1 - ReachFit.MAX_SIZE_STEP, res.heightScale, 1e-9)
        assertEquals(1.0, res.widthScale, 0.0)
    }

    @Test
    fun repeatedTestsConverge() {
        val p = profile(false)
        val truth = Truth(dx = 2.5, dy = -1.5, b = -0.08, rotDeg = 2.0)
        // the true targets never change; each round moves the keys by the damped fit
        val targets = keys(p).map { (s, c) -> s to doubleArrayOf(c[0] + truth.offset(p, c[0], c[1])[0], c[1] + truth.offset(p, c[0], c[1])[1]) }
        var keys = keys(p)
        var profileNow = p
        val errors = ArrayList<Double>()
        for (round in 0 until 4) {
            val rnd = Random(10L + round)
            val taps = ArrayList<ReachFit.Tap>()
            for ((i, kc) in keys.withIndex()) {
                val t = targets[i].second
                repeat(8) { taps.add(ReachFit.Tap(kc.first, kc.second[0], kc.second[1], t[0] + rnd.nextGaussian() * 0.8, t[1] + rnd.nextGaussian() * 0.8, 0.0)) }
            }
            errors.add(keys.indices.map { hypot(targets[it].second[0] - keys[it].second[0], targets[it].second[1] - keys[it].second[1]) }.average())
            val res = ReachFit.fit(taps, profileNow, profile(true), pitchX, pitchY).damped(pitchX)
            val f = res.left ?: break
            keys = keys.map { (s, c) ->
                val m = res.move(profileNow, profile(true), c[0], c[1], 0.0)
                s to doubleArrayOf(c[0] + m[0], c[1] + m[1])
            }
            profileNow = f.apply(profileNow)
        }
        assertTrue("errors $errors", errors.size >= 3)
        assertTrue("errors $errors", errors[1] < 0.5 * errors[0])
        assertTrue("errors $errors", errors.last() < 0.3 * errors[0])
    }

    @Test
    fun correctionsAreClampedPerRound() {
        val p = profile(false)
        val res = fitLeft(taps(p, keys(p), Truth(dx = 15.0), noise = 0.5), p).damped(pitchX)
        val f = res.left!!
        assertTrue(hypot(f.dx, f.dy) <= 0.7 * pitchX + 1e-9)
        // and the pivot moves by exactly the applied shift
        val q = f.apply(p)
        assertEquals(p.pivotX + f.dx, q.pivotX, 1e-9)
        assertEquals(p.pivotY + f.dy, q.pivotY, 1e-9)
        assertTrue(cos(0.0) == 1.0 && sin(0.0) == 0.0)
    }
}
