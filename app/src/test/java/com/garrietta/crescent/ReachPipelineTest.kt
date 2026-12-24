package com.garrietta.crescent

import com.garrietta.crescent.layout.LayoutEngine

import com.garrietta.crescent.core.LayoutSolver
import com.garrietta.crescent.core.ReachFit
import com.garrietta.crescent.core.Templates
import com.garrietta.crescent.core.ThumbProfile
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.hypot

/**
 * The typing test's reach fit end to end with the real solver, as LayoutEngine.planReach runs it:
 * fit both thumbs from the taps, correct the profiles, move every key by its thumb's fitted
 * offset, re-solve with those positions as targets. The person's thumbs differ from setup (pivots
 * off, outer reach shorter); their taps land where a layout solved for their real thumbs puts
 * each key. Each applied test should bring the split keyboard closer to that layout.
 */
class ReachPipelineTest {

    private val boardW = 132.0
    private val boardH = 116.0
    private val pitchX = 8.6
    private val pitchY = 8.6 * 1.16

    private fun params() = LayoutSolver.Params().apply {
        pitchX = this@ReachPipelineTest.pitchX
        pitchY = this@ReachPipelineTest.pitchY
        xMin = 1.2
        xMax = boardW - 1.2
        yMin = 2.0
        yMax = 2.0 + boardH * 0.5
        comfortWeight = 1.0
        strainWeight = 1.0
        convergingRows = false
        verticalCenterSpace = false
    }

    private fun copy(p: ThumbProfile): ThumbProfile = ThumbProfile.fromArray(p.toArray())

    private fun meanError(a: Array<LayoutSolver.Placed>, b: Map<String, LayoutSolver.Placed>): Double {
        var e = 0.0
        var n = 0
        for (q in a) {
            if (q.slot.length != 4 || !q.slot.startsWith("r") || q.slot[1] == '3') continue // letter rows only
            val t = b[q.slot] ?: continue
            e += hypot(q.x - t.x, q.y - t.y)
            n++
        }
        return e / n
    }

    @Test
    fun appliedTestsBringTheLayoutToTheRealThumbs() {
        val specs = Templates.split()
        val setupL = ThumbProfile.defaults(false, boardW, boardH)
        val setupR = ThumbProfile.defaults(true, boardW, boardH)
        // the real thumbs: pivots 3 mm inward and 2 mm down, outer reach 10% shorter
        val realL = copy(setupL).apply { pivotX += 3.0; pivotY -= 2.0; for (i in 0 until ThumbProfile.BINS) rOut[i] *= 0.9 }
        val realR = copy(setupR).apply { pivotX -= 3.0; pivotY -= 2.0; for (i in 0 until ThumbProfile.BINS) rOut[i] *= 0.9 }
        val ideal = LayoutSolver.solve(specs, LayoutSolver.Mode.SPLIT, realL, realR, null, null, params(), null, null)
            .associateBy { it.slot }

        var left = copy(setupL)
        var right = copy(setupR)
        var layout = LayoutSolver.solve(specs, LayoutSolver.Mode.SPLIT, left, right, null, null, params(), null, null)
        val errors = arrayListOf(meanError(layout, ideal))
        val rnd = Random(13)
        repeat(3) {
            val taps = ArrayList<ReachFit.Tap>()
            for (q in layout) {
                val t = ideal[q.slot] ?: continue
                if (q.slot.length != 4 || q.slot[1] == '3') continue
                val pr = if (q.cluster == 1) 1.0 else 0.0
                repeat(8) { taps.add(ReachFit.Tap(q.slot, q.x, q.y, t.x + rnd.nextGaussian() * 1.2, t.y + rnd.nextGaussian() * 1.2, pr)) }
            }
            val fit = ReachFit.fit(taps, left, right, pitchX, pitchY)
            val d = fit.damped(pitchX)
            val nl = d.left?.apply(left) ?: left
            val nr = d.right?.apply(right) ?: right
            val start = layout.map { q ->
                val m = d.move(left, right, q.x, q.y, if (q.cluster == 1) 1.0 else 0.0)
                q.copy().also { it.x += m[0]; it.y += m[1] }
            }.toTypedArray()
            val targets = HashMap<String, DoubleArray>()
            for (q in start) targets[q.slot] = doubleArrayOf(q.x, q.y)
            layout = LayoutSolver.solve(specs, LayoutSolver.Mode.SPLIT, nl, nr, null, null, params(), start, targets)
            left = nl
            right = nr
            errors.add(meanError(layout, ideal))
        }
        println("ReachPipelineTest mean letter-key error by round (mm): " + errors.joinToString { String.format("%.2f", it) })
        assertTrue("the first test should already help: $errors", errors[1] < 0.75 * errors[0])
        assertTrue("three tests close most of the gap: $errors", errors[3] < 0.5 * errors[0])
        // and the corrected profiles moved toward the real thumbs
        assertTrue("left pivot moved inward: ${left.pivotX - setupL.pivotX}", left.pivotX - setupL.pivotX > 0.5)
        assertTrue("right pivot moved inward: ${right.pivotX - setupR.pivotX}", right.pivotX - setupR.pivotX < -0.5)
    }
}
