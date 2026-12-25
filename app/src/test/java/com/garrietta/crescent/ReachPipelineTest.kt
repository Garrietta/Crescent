package com.garrietta.crescent

import com.garrietta.crescent.core.LayoutSolver
import com.garrietta.crescent.core.Moves
import com.garrietta.crescent.core.ReachFit
import com.garrietta.crescent.core.Templates
import com.garrietta.crescent.core.ThumbProfile
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.hypot

/**
 * The typing test's reach fit end to end, as LayoutEngine.planReach runs it: fit both thumbs from
 * the taps, correct the profiles and the size, and have every key go where its thumb goes
 * ([Moves.reach]). The person's thumbs differ from setup (pivots off, outer reach shorter); their
 * taps land where a layout solved for their real thumbs puts each key. Each applied test should
 * bring the split keyboard closer to that layout.
 */
class ReachPipelineTest {

    private val boardW = 132.0
    private val boardH = 116.0
    private fun params(px: Double = 8.6, py: Double = 8.6 * 1.16) = LayoutSolver.Params().apply {
        pitchX = px
        pitchY = py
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
        val ideal = LayoutSolver.solve(specs, LayoutSolver.Mode.SPLIT, realL, realR, null, null, params())
            .associateBy { it.slot }

        var left = copy(setupL)
        var right = copy(setupR)
        var now = params()
        var layout = LayoutSolver.solve(specs, LayoutSolver.Mode.SPLIT, left, right, null, null, now)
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
            val d = ReachFit.fit(taps, left, right, now.pitchX, now.pitchY).damped(now.pitchX)
            fun way(f: ReachFit.ThumbFit?, p: ThumbProfile) = if (f == null) Moves.STAY else Moves.Way { x, y -> f.offsetAt(p, x, y) }
            now = params(now.pitchX * d.widthScale, now.pitchY * d.heightScale)
            layout = Moves.reach(layout, LayoutSolver.Mode.SPLIT, now, d.widthScale, d.heightScale, way(d.left, left), way(d.right, right), false)
            left = d.left?.apply(left) ?: left
            right = d.right?.apply(right) ?: right
            errors.add(meanError(layout, ideal))
        }
        println("ReachPipelineTest mean letter-key error by round (mm): " + errors.joinToString { String.format("%.2f", it) })
        assertTrue("the first test should already help: $errors", errors[1] < 0.5 * errors[0])
        assertTrue("and each one more: $errors", errors[2] < 0.6 * errors[1] && errors[3] < 0.8 * errors[2])
        assertTrue("three tests close nearly all of the gap: $errors", errors[3] < 0.1 * errors[0])
        // and the corrected profiles moved toward the real thumbs
        assertTrue("left pivot moved inward: ${left.pivotX - setupL.pivotX}", left.pivotX - setupL.pivotX > 0.5)
        assertTrue("right pivot moved inward: ${right.pivotX - setupR.pivotX}", right.pivotX - setupR.pivotX < -0.5)
    }
}
