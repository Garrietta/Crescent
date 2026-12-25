package com.garrietta.crescent

import com.garrietta.crescent.core.Corrector
import com.garrietta.crescent.core.SwipeDecoder
import com.garrietta.crescent.suggest.Lexicon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The spell checker other apps use. */
class LexiconTest {
    companion object {
        private val words by lazy { Lexicon.load { File("src/main/assets/$it").readText() } }
        private val corrector by lazy { Corrector(words.dict) }
    }

    private fun check(w: String, own: Set<String> = emptySet()) = words.check(w, corrector, own, 5)

    @Test fun typosAreMarkedAndTheRightWordIsOffered() {
        for ((typo, right) in listOf("recieve" to "receive", "teh" to "the", "tomorow" to "tomorrow", "Seperate" to "Separate", "dont" to "don't", "freind" to "friend")) {
            val v = check(typo)
            assertTrue("$typo is a typo", v.typo)
            assertEquals(right, v.ideas.first())
        }
    }

    @Test fun wordsAreNot() {
        for (w in listOf("receive", "The", "don't", "don’t", "friend's", "well-known", "I", "friday", "Friday", "gonna", "keyboard"))
            assertFalse(w, check(w).typo)
    }

    @Test fun namesCodesAndAddressesAreLeftAlone() {
        for (w in listOf("NASA", "Garrietta", "Zxqwv", "h264", "a@b.com", "x", "")) assertFalse(w, check(w).typo)
        assertTrue(check("jaxsonn").typo)
        assertFalse(check("jaxsonn", setOf("jaxsonn")).typo)
    }

    @Test fun strongWordsAreOnlyEverTyped() {
        val never = words.quiet(emptySet(), emptySet(), allowed = false)
        val some = words.quiet(emptySet(), emptySet(), allowed = true)
        assertTrue("the switch lets some through, not all", some.isNotEmpty() && some.size < never.size && never.containsAll(some))
        for (w in never) assertFalse("$w is a word when it is typed", check(w).typo)
        // one slip from "white", which is a hundred times commoner; delete puts it back
        assertEquals(listOf("shite"), never.filter { corrector.autocorrect(it) != null })
        val everyday = listOf("shut", "duck", "count", "tips", "as", "class", "sex", "hell", "damn", "breast", "canal", "annual")
        for (w in everyday) assertFalse(w, w in never)
    }

    @Test fun aTypoIsNeverSpelledOutAsASwearWord() {
        val quiet = words.quiet(emptySet(), emptySet(), allowed = false)
        for (typo in listOf("shti", "fukc", "bithc", "assholr", "dikc", "cunr")) {
            val ideas = words.check(typo, corrector, emptySet(), 5, quiet).ideas
            assertTrue("$typo: $ideas", ideas.none { it.lowercase() in quiet })
        }
        assertTrue("with the switch on", words.check("shti", corrector, emptySet(), 5, words.quiet(emptySet(), emptySet(), true)).ideas.contains("shit"))
    }

    @Test fun whatSomebodyBlocksIsNeverOfferedAndWhatTheyKeepIsTheirs() {
        assertTrue("moist" in words.quiet(setOf("moist"), emptySet(), false))
        val kept = words.quiet(emptySet(), setOf("bugger"), false)
        assertFalse("bugger" in kept)
        assertTrue("bollocks" in kept)
        assertTrue("blocked beats kept", "bugger" in words.quiet(setOf("bugger"), setOf("bugger"), true))
    }

    @Test fun aSwipeStillHasEnoughToOfferWithoutThem() {
        val keys = HashMap<Char, FloatArray>()
        listOf("qwertyuiop" to 0f, "asdfghjkl" to 0.5f, "zxcvbnm" to 1.5f).forEachIndexed { row, (letters, indent) ->
            letters.forEachIndexed { i, c -> keys[c] = floatArrayOf(indent + i, row.toFloat()) }
        }
        val quiet = words.quiet(emptySet(), emptySet(), allowed = false)
        val decoder = SwipeDecoder(words.dict)
        var met = 0
        for (w in listOf("as", "shut", "count", "duck", "tips", "class", "back", "sick")) {
            val path = w.zipWithNext().flatMap { (a, b) -> (0..8).flatMap { s ->
                val (p, q) = keys.getValue(a) to keys.getValue(b)
                listOf(p[0] + (q[0] - p[0]) * s / 8f, p[1] + (q[1] - p[1]) * s / 8f)
            } }.toFloatArray()
            val all = decoder.decode(path, keys, 1f, 8, null)
            met += all.count { it in quiet }
            val left = all.filter { it !in quiet }
            assertEquals("$w: $all", w, left.first())
            assertTrue("$w: $left", left.size >= 3)
        }
        assertTrue("the decoder by itself does come up with them", met > 0)
    }
}
