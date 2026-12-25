package com.garrietta.crescent

import com.garrietta.crescent.core.LayoutSolver
import com.garrietta.crescent.core.Moves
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
    fun aLetterThatChangesHalvesJoinsItsRowAndNoOtherKeyMoves() {
        val l = ThumbProfile.defaults(false, boardW, boardH)
        val r = ThumbProfile.defaults(true, boardW, boardH)
        val mode = LayoutSolver.Mode.SPLIT
        // the learned layout: the solved one, nudged the way a person's typing would (keys moved 1-2 mm)
        val before = LayoutSolver.solve(Templates.split(intArrayOf(5, 5, 4)), mode, l, r, null, null, params())
        val learned = before.map { q -> q.copy().also { it.x += if (q.cluster == 0) 1.2 else -1.0; it.y += 0.8 } }.toTypedArray()
        fun check(now: Array<LayoutSolver.Placed>, was: Array<LayoutSolver.Placed>, vararg new: String) {
            val old = was.associateBy { it.slot }
            for (q in now) if (q.slot !in new) {
                val o = old.getValue(q.slot)
                assertEquals(q.slot, o.x, q.x, 0.0)
                assertEquals(q.slot, o.y, q.y, 0.0)
                assertEquals(q.slot, o.cluster, q.cluster)
            }
            var closest = Double.MAX_VALUE
            for (i in now.indices) for (j in i + 1 until now.size) closest = minOf(closest, hypot(now[i].x - now[j].x, now[i].y - now[j].y))
            assertTrue("closest key centres $closest mm", closest > 0.6 * 8.6)
        }
        // t goes to the right half: one key inward of y, along the line of its row
        val right = Moves.joined(learned, Templates.split(intArrayOf(4, 5, 4)), mode)!!
        check(right, learned, "r0c4")
        val (t, y, u) = listOf("r0c4", "r0c5", "r0c6").map { s -> right.first { it.slot == s } }
        assertEquals(1, t.cluster)
        assertEquals(y.x - (u.x - y.x), t.x, 1e-9)
        assertEquals(y.y - (u.y - y.y), t.y, 1e-9)
        assertEquals(y.w, t.w, 1e-9)
        // and back again, to within a hair of where it was
        val back = Moves.joined(right, Templates.split(intArrayOf(5, 5, 4)), mode)!!
        check(back, learned, "r0c4")
        val home = learned.first { it.slot == "r0c4" }
        val again = back.first { it.slot == "r0c4" }
        assertTrue(hypot(again.x - home.x, again.y - home.y) < 0.8)
        // a second key for b, on the other half as well, and two letters at once
        val both = Moves.joined(learned, Templates.split(intArrayOf(5, 5, 4), booleanArrayOf(false, false, true)), mode)!!
        check(both, learned, "r2c4" + Templates.TWIN)
        assertEquals(both.first { it.slot == "r2c5" }.x > both.first { it.slot == "r2c4" + Templates.TWIN }.x, true)
        val two = Moves.joined(learned, Templates.split(intArrayOf(3, 5, 4)), mode)!!
        check(two, learned, "r0c4", "r0c3")
        assertTrue(two.first { it.slot == "r0c3" }.x < two.first { it.slot == "r0c4" }.x)
        assertTrue(two.first { it.slot == "r0c4" }.x < two.first { it.slot == "r0c5" }.x)
    }
}
