package com.garrietta.crescent

import com.garrietta.crescent.core.Corrector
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
}
