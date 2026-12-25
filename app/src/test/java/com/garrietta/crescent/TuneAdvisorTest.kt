package com.garrietta.crescent

import com.garrietta.crescent.core.TuneAdvisor
import com.garrietta.crescent.core.TypingStats
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/** The AI layout review's payload and the validation of its answers; behaviour stats; update helpers. */
class TuneAdvisorTest {

    private fun snapshot(split: Boolean = true): TuneAdvisor.Snapshot {
        val s = TuneAdvisor.Snapshot()
        s.posture = "unfolded"
        s.mode = if (split) "SPLIT" else "FULL"
        s.pitchX = 8.6
        s.pitchY = 10.0
        s.splitRows = if (split) intArrayOf(5, 5, 4) else null
        s.letters = 1200.0
        s.accuracy = 0.95
        fun key(slot: String, label: Char, taps: Double, half: Int) = TuneAdvisor.KeyInfo().apply {
            this.slot = slot
            this.label = label
            this.taps = taps
            this.half = half
            x = 20.0; y = 30.0; w = 8.0; h = 9.5; aimDx = 0.4; aimDy = -0.3; spread = 1.1
        }
        s.keys.add(key("r0c2", 'e', 80.0, 0))
        s.keys.add(key("r0c3", 'r', 60.0, 0))
        s.keys.add(key("r0c0", 'q', 3.0, 0)) // too little evidence to move
        s.keys.add(key("r1c4", 'g', 40.0, 0))
        s.keys.add(key("r1c4d", 'g', 30.0, 1)) // a shared letter on both halves
        return s
    }

    @Test
    fun payloadIsGeometryAndNumbersOnly() {
        val p = TuneAdvisor.payload(snapshot())
        assertTrue(p.contains("mode=SPLIT"))
        assertTrue(p.contains("splitRows=5,5,4"))
        assertTrue(p.lines().any { it.startsWith("r0c2 e L ") })
        // every key row is slot, letter, numbers: no free text can ride along
        val rows = p.lines().filter { it.startsWith("r") && it.contains(' ') && !it.startsWith("recent") }
        assertEquals(5, rows.size)
        for (r in rows) assertTrue(r, Regex("""^r\dc\d+d? [a-z] [LR-] [-+0-9. %()/_a-z]+$""").matches(r))
        assertTrue(TuneAdvisor.systemPrompt().contains("MOVE <slot> <dx_mm> <dy_mm>"))
    }

    @Test
    fun validMovesAreKeptAndBigOnesClamped() {
        val a = TuneAdvisor.parse("SUMMARY Your e taps land low and right.\nMOVE r0c2 0.4 -0.3\nMOVE r0c3 5 0", snapshot())
        assertEquals("Your e taps land low and right.", a.summary)
        assertArrayEquals(doubleArrayOf(0.4, -0.3), a.moves["r0c2"], 1e-9)
        val big = a.moves["r0c3"]!!
        assertEquals(1.2, hypot(big[0], big[1]), 1e-9) // min(1.2 mm, 15% of 8.6 mm = 1.29 mm)
    }

    @Test
    fun badMovesAreDropped() {
        val a = TuneAdvisor.parse(
            "MOVE r9c9 0.3 0.3\nMOVE r0c0 0.5 0\nMOVE r0c2 abc 0\nMOVE r0c2 0.2 0.1\nMOVE r0c2 0.3 0.3\nMOVE g 0.3 0\nDELETE everything",
            snapshot(),
        )
        assertEquals(setOf("r0c2"), a.moves.keys)
        assertArrayEquals(doubleArrayOf(0.2, 0.1), a.moves["r0c2"], 1e-9) // the first move of a key wins
        assertEquals(6, a.dropped.size) // unknown, low evidence, not a number, duplicate, ambiguous letter, unknown command
    }

    @Test
    fun chattyFormattingIsTolerated() {
        val reply = """
            ```
            - SUMMARY: Small tweaks only.
            * MOVE: r0c2/e +0.4mm, -0.2
            - move e 0.1 0.1
            MOVE r0c3(r) 0,3 0
            ```
        """.trimIndent()
        val a = TuneAdvisor.parse(reply, snapshot())
        assertEquals("Small tweaks only.", a.summary)
        assertArrayEquals(doubleArrayOf(0.4, -0.2), a.moves["r0c2"], 1e-9)
        assertArrayEquals(doubleArrayOf(0.3, 0.0), a.moves["r0c3"], 1e-9)
    }

    @Test
    fun atMostTenMoves() {
        val s = snapshot()
        for (i in 0 until 15) s.keys.add(TuneAdvisor.KeyInfo().apply { slot = "r2c$i"; label = 'z'; taps = 50.0 })
        val a = TuneAdvisor.parse((0 until 15).joinToString("\n") { "MOVE r2c$it 0.2 0" }, s)
        assertEquals(TuneAdvisor.MAX_MOVES, a.moves.size)
    }

    @Test
    fun settingsAreStepLimitedAndRanged() {
        val a = TuneAdvisor.parse("SET keyScale 2.0\nSET keyHeight=0.5\nSET sculpt 1.15\nSET colour red\nSET keyScale 1.0", snapshot())
        assertEquals(1.10, a.settings["keyScale"]!!, 1e-9) // +0.10 at most per review
        assertEquals(0.90, a.settings["keyHeight"]!!, 1e-9) // -0.10 at most per review
        assertEquals(1.15, a.settings["sculpt"]!!, 1e-9)
        val none = TuneAdvisor.parse("SET keyScale 1.004", snapshot())
        assertTrue(none.settings.isEmpty()) // too small to matter
    }

    @Test
    fun splitOnlyOnSplitLayoutsOneLetterPerRowAtATime() {
        val a = TuneAdvisor.parse("SPLIT 7 3 4", snapshot(split = true))
        assertArrayEquals(intArrayOf(6, 4, 4), a.splitRows)
        assertNull(TuneAdvisor.parse("SPLIT 5 5 4", snapshot(split = true)).splitRows) // unchanged
        assertNull(TuneAdvisor.parse("SPLIT 6 5 4", snapshot(split = false)).splitRows)
    }

    @Test
    fun emptyOrGarbageRepliesChangeNothing() {
        assertTrue(TuneAdvisor.parse("", snapshot()).isEmpty())
        assertTrue(TuneAdvisor.parse(null, snapshot()).isEmpty())
        assertTrue(TuneAdvisor.parse("I think your keyboard is great!\n{\"moves\": []}", snapshot()).isEmpty())
    }

    // ---------------------------------------------------------------- behaviour stats

    @Test
    fun typingStatsCountHitsMissesAndSlips() {
        val t = TypingStats()
        repeat(90) { t.hit("r0c2") }
        repeat(10) { t.miss("r0c2", "r0c3") }
        repeat(50) { t.hit("r0c3") }
        repeat(2) { t.miss("r0c3", "r0c2") }
        assertEquals(152.0, t.letters(), 1e-9)
        assertEquals(140.0 / 152.0, t.accuracy(), 1e-9)
        assertEquals(0.10, t.keys["r0c2"]!!.missRate(), 1e-9)
        val top = t.topConfusions(5, 2.0)
        assertEquals("r0c2", top[0].meant)
        assertEquals("r0c3", top[0].landed)
        assertEquals(listOf("r0c2", "r0c3"), t.worstKeys(5, 15.0))
        t.swipe(TypingStats.SWIPE_KEPT)
        t.swipe(TypingStats.SWIPE_KEPT)
        t.swipe(TypingStats.SWIPE_KEPT)
        t.swipe(TypingStats.SWIPE_PICKED)
        assertEquals(0.75, t.swipeAccuracy(), 1e-9)
        val back = TypingStats.load(t.save())
        assertEquals(t.letters(), back.letters(), 1e-6)
        assertEquals(t.swipeAccuracy(), back.swipeAccuracy(), 1e-9)
        assertEquals(10.0, back.keys["r0c2"]!!.missedTo["r0c3"]!!, 1e-9)
        t.fade(0.5)
        assertEquals(76.0, t.letters(), 1e-9)
        assertFalse(TypingStats().accuracy().isFinite())
        assertEquals(0.0, TypingStats.load("garbage\nk\tbad").letters(), 1e-9)
    }

    // ---------------------------------------------------------------- update helpers

    @Test
    fun updateHelpers() {
        assertEquals(37, UpdateCheck.buildOf("Crescent-37.apk"))
        assertEquals(1204, UpdateCheck.buildOf(" Crescent-1204.apk "))
        assertNull(UpdateCheck.buildOf("Crescent-latest.apk"))
        assertNull(UpdateCheck.buildOf("Other-37.apk"))
        assertNull(UpdateCheck.buildOf("Crescent-37.apk.sha256"))
        assertTrue(UpdateCheck.isNewer(38, 37L))
        assertFalse(UpdateCheck.isNewer(37, 37L))
        val notes = "Swipe learning and AI layout review\n\n- learns your swipes\n\nBuilt from abc123. Download the APK."
        assertEquals("Swipe learning and AI layout review\n- learns your swipes", UpdateCheck.whatsNew(notes))
        assertEquals("Fix the button\nOpening a layout saved at another size scaled it.\n- one\n- two and its rest",
            UpdateCheck.whatsNew("Fix the button\n\nOpening a layout saved\nat another size\r\nscaled it.\n\n- one\n- two\nand its rest\n\nBuilt from abc.\nSHA-256: 12"))
    }
}
