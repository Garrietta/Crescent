package com.garrietta.crescent

import com.garrietta.crescent.core.LayoutSolver
import com.garrietta.crescent.core.Templates
import com.garrietta.crescent.core.ThumbProfile
import com.garrietta.crescent.core.TuneAdvisor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/**
 * The AI review sees the typing tests, and a letter changing halves re-fits the layout from where
 * the keys were instead of starting over (Garrett, Dec 14).
 */
class TestHistoryReviewTest {

    private fun snapshot(): TuneAdvisor.Snapshot {
        val s = TuneAdvisor.Snapshot()
        s.posture = "cover_port"
        s.mode = "SPLIT"
        s.pitchX = 7.0
        s.pitchY = 9.0
        s.splitRows = intArrayOf(5, 5, 4)
        fun key(slot: String, label: Char, taps: Double, half: Int) = TuneAdvisor.KeyInfo().apply {
            this.slot = slot
            this.label = label
            this.taps = taps
            this.half = half
            x = 20.0; y = 30.0; w = 7.0; h = 9.0
        }
        // t: no everyday typing on this layout yet, but 24 test taps landing 0.9 mm right
        s.keys.add(key("r0c4", 't', 0.0, 0).apply {
            testTaps = 24.0; testDx = 0.9; testDy = -0.2; testSpread = 1.3; testMissRate = 0.08; testMissedTo = "r0c5/y(2)"
            habitL = 30; habitR = 2
        })
        s.keys.add(key("r0c5", 'y', 40.0, 1).apply { habitL = 1; habitR = 25 })
        s.tests.add("2d ago: 31 wpm, accuracy 91.0%, hits 140, misses 9, slips 3, reaches 2, split 5/5/4, applied")
        return s
    }

    @Test
    fun theReviewIsShownTheTests() {
        val p = TuneAdvisor.payload(snapshot())
        assertTrue(p, p.contains("typing tests on this screen"))
        assertTrue(p, p.contains("31 wpm"))
        assertTrue(p, p.contains("test_taps test_dx test_dy"))
        assertTrue(p, p.contains("habit_L habit_R"))
        // t's row carries its test aim and its habit
        val t = p.lines().first { it.startsWith("r0c4 ") }
        assertTrue(t, t.contains(" 24 +0.90 -0.20 1.30 8.0 r0c5/y(2) 30 2"))
        assertTrue(TuneAdvisor.systemPrompt().contains("typing tests"))
    }

    @Test
    fun testTapsAloneAreEnoughToMoveAKey() {
        val a = TuneAdvisor.parse("SUMMARY t lands right\nMOVE r0c4 0.6 0", snapshot())
        assertTrue(a.moves.containsKey("r0c4"))
    }

    @Test
    fun aSplitChangeAgainstTheThumbThatTypesALetterIsRefused() {
        // moving t to the right half: its presses land on the left 30 times out of 32
        val a = TuneAdvisor.parse("SPLIT 4 5 4", snapshot())
        assertNull(a.splitRows)
        assertTrue(a.dropped.joinToString(), a.dropped.any { it.contains("against the thumb") })
        // y to the left: the right thumb types it - refused too
        assertNull(TuneAdvisor.parse("SPLIT 6 5 4", snapshot()).splitRows)
        // a row with no habit evidence can still change
        assertArrayEquals(intArrayOf(5, 6, 4), TuneAdvisor.parse("SPLIT 5 6 4", snapshot()).splitRows)
    }

    // ------------------------------------------------------------------ re-fit after a split change

    private val boardW = 132.0
    private val boardH = 116.0

    private fun params() = LayoutSolver.Params().apply {
        pitchX = 8.6
        pitchY = 8.6 * 1.16
        xMin = 1.2
        xMax = boardW - 1.2
        yMin = 2.0
        yMax = 2.0 + boardH * 0.5
        comfortWeight = 1.0
        strainWeight = 1.0
        convergingRows = false
        verticalCenterSpace = false
    }

    @Test
    fun aLetterChangingHalvesKeepsEveryOtherKeyNearlyWhereItWas() {
        val l = ThumbProfile.defaults(false, boardW, boardH)
        val r = ThumbProfile.defaults(true, boardW, boardH)
        val mode = LayoutSolver.Mode.SPLIT
        // the learned layout: the solved one, nudged the way a person's typing would (keys moved 1-2 mm)
        val before = LayoutSolver.solve(Templates.split(intArrayOf(5, 5, 4)), mode, l, r, null, null, params(), null, null)
        val learned = before.map { q -> q.copy().also { it.x += if (q.cluster == 0) 1.2 else -1.0; it.y += 0.8 } }.toTypedArray()
        // t moves to the right half
        val specs = Templates.split(intArrayOf(4, 5, 4))
        val fresh = LayoutSolver.solve(specs, mode, l, r, null, null, params(), null, null)
        val start = LayoutSolver.carryOver(fresh, learned)
        // as the engine does: re-fit from there, then rows where nothing changed halves stay put
        val refit = LayoutSolver.keepUnchangedRows(LayoutSolver.solve(specs, mode, l, r, null, null, params(), start, null), learned)

        val was = learned.associateBy { it.slot }
        fun drift(layout: Array<LayoutSolver.Placed>): Double {
            var d = 0.0
            var n = 0
            for (q in layout) {
                val o = was[q.slot] ?: continue
                if (o.cluster != q.cluster) continue
                d += hypot(q.x - o.x, q.y - o.y)
                n++
            }
            return d / n
        }
        val tNow = refit.first { it.slot == "r0c4" }
        assertEquals("t is on the right half now", 1, tNow.cluster)
        // the home and bottom rows didn't change halves: exactly where they were learned
        for (q in refit) if (q.row == 1 || q.row == 2) {
            val o = was.getValue(q.slot)
            assertEquals(q.slot, o.x, q.x, 1e-9)
            assertEquals(q.slot, o.y, q.y, 1e-9)
        }
        assertTrue("keys that stay with their thumb stay close to where they were: ${drift(refit)} vs a fresh solve ${drift(fresh)}",
            drift(refit) < 0.6 * drift(fresh))
        // and nothing ends up on top of anything else
        var closest = Double.MAX_VALUE
        for (i in refit.indices) for (j in i + 1 until refit.size) {
            closest = minOf(closest, hypot(refit[i].x - refit[j].x, refit[i].y - refit[j].y))
        }
        assertTrue("closest key centres $closest mm", closest > 0.6 * 8.6)
    }
}
