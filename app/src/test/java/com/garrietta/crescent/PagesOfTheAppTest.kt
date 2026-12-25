package com.garrietta.crescent

import com.garrietta.crescent.settings.Catalogue
import com.garrietta.crescent.studio.TypingTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Finding a setting by name, and following what is typed in the typing test. */
class PagesOfTheAppTest {
    private fun rank(q: String, title: String, words: String = "", around: String = "") = Catalogue.rank(q.split(' '), title, words, around)

    @Test fun aNameBeatsAnotherNameBeatsItsPart() {
        val byName = rank("key", "Key height", "taller", "Keys and look")
        val byWord = rank("taller", "Key height", "taller", "Keys and look")
        val byPart = rank("look", "Key height", "taller", "Keys and look")
        assertTrue(byName < byWord && byWord < byPart)
        assertEquals(-1, rank("purple", "Key height", "taller", "Keys and look"))
    }

    @Test fun everyWordHasToFit() {
        assertEquals(-1, rank("key purple", "Key height"))
        assertTrue(rank("height key", "Key height") >= 0)
        assertTrue("part of a word counts once there is enough of it", rank("dio", "Audio") >= 0)
        assertEquals(-1, rank("di", "Audio"))
    }

    @Test fun theLineTurnsAsItIsTyped() {
        assertEquals(0 to false, TypingTest.agree("pack my box", ""))
        assertEquals(4 to false, TypingTest.agree("pack my box", "Pack"))
        assertEquals(5 to true, TypingTest.agree("pack my box", "pack ny"))
        assertEquals(11 to false, TypingTest.agree("pack my box", "pack my box "))
    }

    @Test fun aTestIsEightDifferentLines() {
        val l = TypingTest.pick()
        assertEquals(TypingTest.LINES, l.toSet().size)
    }
}
