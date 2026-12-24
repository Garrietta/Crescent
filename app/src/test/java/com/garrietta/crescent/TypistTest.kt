package com.garrietta.crescent

import com.garrietta.crescent.core.Corrector
import com.garrietta.crescent.core.ShiftKey
import com.garrietta.crescent.core.WordDict
import com.garrietta.crescent.input.SwipeTrace
import com.garrietta.crescent.input.TextPort
import com.garrietta.crescent.input.Typist
import com.garrietta.crescent.suggest.Fix
import com.garrietta.crescent.suggest.Suggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every rule of typing, on a plain string and the real dictionary. */
class TypistTest {

    private class Text(var text: String = "", var caps: Boolean = true) : TextPort {
        var reads = 0
        var entered = 0
        /** What the app did to the text behind the keyboard's back. */
        var lies: String? = null
        override fun before(n: Int) = text.takeLast(n)
        override var hasSelection = false
        override fun commit(text: String) { this.text += text }
        override fun deleteBefore(n: Int) { text = text.dropLast(n) }
        override fun backspace(): String { val c = text.takeLast(1); text = text.dropLast(1); return c }
        override fun confirm(expected: String): Boolean { reads++; return (lies ?: text).endsWith(expected) }
        override fun wantsCapital() = caps && (text.isEmpty() || Regex("[.!?]\\s+$").containsMatchIn(text) || text.endsWith("\n"))
        override fun batch(edit: () -> Unit) = edit()
        override fun enter() { entered++ }
    }

    private class Bench(start: String = "", caps: Boolean = true, val prose: Boolean = true, val plain: Boolean = false) {
        val port = Text(start, caps)
        val mine = HashSet<String>()
        val log = ArrayList<String>()
        /** What the keys show, going by what they were told. */
        var shown = ShiftKey.State.OFF
        private fun t(): Typist = t
        val t: Typist = Typist(port, object : Typist.Rules {
            override val autocorrect = true
            override val autoCap = true
            override val doubleSpacePeriod = true
            override val wordField = prose
            override val capField = true
            override val plainField = plain
        }, object : Typist.Words {
            override fun fix(word: String, before: String): Fix? = CORRECTOR.autocorrect(word)?.let { Fix(it.word, it.cost) }
            override fun known(word: String) = DICT.contains(word)
            override fun mine(word: String) = word.lowercase() in mine
            override fun keep(word: String) { mine.add(word.lowercase()) }
        }, object : Typist.Listener {
            override fun onShift() { shown = t().shift.state() }
            override fun onEdited() {}
            override fun onWord(typed: String, result: String, before: String) { log.add("word:$typed>$result") }
            override fun onBreak() {}
            override fun onLetterDeleted(time: Long) {}
            override fun onReverted() { log.add("reverted") }
            override fun onSwipeOutcome(outcome: Typist.SwipeOutcome) { log.add("swipe:$outcome") }
            override fun onSwipeMeant(trace: SwipeTrace, word: String, rejected: String?, strong: Boolean) { log.add("meant:$word!$rejected") }
        })
        var clock = 10_000L

        init { t.begin() }

        fun keys(s: String): Bench {
            for (c in s) {
                clock += 200
                if (c == ' ') t.space(clock, clock) else if (c == '<') t.delete(clock, false, clock) else t.type(c.toString(), clock)
            }
            return this
        }

        val text get() = port.text
    }

    private fun trace() = SwipeTrace(floatArrayOf(0f, 0f, 9f, 9f), emptyMap(), 10f, "single")

    @Test fun sentencesStartWithACapital() = assertEquals("Hello there. How are you", Bench().keys("hello there. how are you").text)

    @Test fun aTypoIsFixedBySpaceAndByPunctuation() {
        assertEquals("Thanks for the ", Bench().keys("thnaks for teh ").text)
        assertEquals("That is great!", Bench().keys("that is graet!").text)
    }

    @Test fun deleteRightAfterACorrectionBringsBackWhatWasTyped() {
        val b = Bench().keys("say teh ")
        assertEquals("Say the ", b.text)
        b.keys("<")
        assertEquals("Say teh", b.text)
        assertTrue("reverted" in b.log)
        b.keys(" teh ")
        assertEquals("and that word is left alone from then on", "Say teh teh ", b.text)
    }

    @Test fun missingApostrophesComeBack() = assertEquals("I don't think it's here ", Bench().keys("i dont think it's here ").text)

    @Test fun twoSpacesEndASentence() {
        val b = Bench().keys("ok  ")
        assertEquals("Ok. ", b.text)
        b.keys("then")
        assertEquals("Ok. Then", b.text)
    }

    @Test fun twoSlowSpacesAreTwoSpaces() {
        val b = Bench().keys("ok ")
        b.clock += 5000
        b.keys(" ")
        assertEquals("Ok  ", b.text)
    }

    @Test fun punctuationSwallowsTheSpaceOfAPickedWord() {
        val b = Bench().keys("see you tomo")
        b.t.pick(Suggestion(Suggestion.Kind.WORD, "tomorrow"))
        assertEquals("See you tomorrow ", b.text)
        b.keys("!")
        assertEquals("See you tomorrow! ", b.text)
        b.keys("ok")
        assertEquals("See you tomorrow! Ok", b.text)
    }

    @Test fun spaceAfterAPickedWordIsNotDoubled() {
        val b = Bench().keys("tomo")
        b.t.pick(Suggestion(Suggestion.Kind.WORD, "Tomorrow"))
        assertEquals("Tomorrow then", b.keys(" then").text)
    }

    @Test fun namesInTheMiddleOfASentenceAreLeftAlone() {
        val b = Bench("meet ")
        b.t.tapShift(1)
        b.keys("jaxson ")
        assertEquals("meet Jaxson ", b.text)
    }

    @Test fun addressesTagsAndCodesAreNotCorrected() {
        assertEquals("foo_teh ", Bench("foo_").keys("teh ").text)
        assertEquals("mail a@teh ", Bench("mail a@").keys("teh ").text)
        assertEquals("#teh ", Bench("#").keys("teh ").text)
        assertEquals("site.com/teh ", Bench("site.com/").keys("teh ").text)
    }

    @Test fun aWordAfterAHyphenOrQuoteStillIs() {
        assertEquals("well-known ", Bench("well-").keys("knwon ").text)
        assertEquals("he said \"the ", Bench("he said \"").keys("teh ").text)
    }

    @Test fun nothingIsReplacedWhenTheAppDisagreesAboutTheText() {
        val b = Bench()
        b.keys("say teh")
        b.port.lies = "SAY TEH?"
        b.keys(" ")
        assertEquals("Say teh ", b.text)
        assertEquals("the app is asked only when something is about to be replaced", 1, b.port.reads)
    }

    @Test fun typingOrdinaryWordsNeverAsksTheApp() {
        val b = Bench().keys("this is a perfectly ordinary sentence with nothing wrong in it. ")
        assertEquals(0, b.port.reads)
    }

    @Test fun fieldsWithoutWordsAreTypedLiterally() {
        val b = Bench(prose = false, caps = false).keys("teh user ")
        assertEquals("teh user ", b.text)
    }

    @Test fun aPasswordNeverGetsAFullStopFromTwoSpaces() = assertEquals("ab  ", Bench(caps = false, prose = false, plain = true).keys("ab  ").text)

    @Test fun anUnknownWordIsLearnedOnlyTheThirdTime() {
        val b = Bench("x ", caps = false).keys("zorblax zorblax ")
        assertFalse("zorblax" in b.mine)
        b.keys("zorblax ")
        assertTrue("zorblax" in b.mine)
    }

    @Test fun capsLockAndOneCapital() {
        val b = Bench("a ", caps = false)
        b.t.tapShift(100)
        b.keys("bc")
        assertEquals("a Bc", b.text)
        b.t.tapShift(5000)
        b.t.tapShift(5100)
        assertEquals("a BcDEF", b.keys("def").text)
    }

    @Test fun theKeysAlwaysShowTheShiftThatIsOn() {
        val b = Bench()
        assertEquals("a sentence starts with a capital, and the keys say so", ShiftKey.State.ON, b.shown)
        for (c in "so. it is ok  then") {
            b.keys(c.toString())
            assertEquals("after \u201c${b.text}\u201d", b.t.shift.state(), b.shown)
        }
        b.t.tapShift(1); b.t.tapShift(200)
        assertEquals(ShiftKey.State.LOCK, b.shown)
        b.keys("abc")
        assertEquals(ShiftKey.State.LOCK, b.shown)
        b.t.tapShift(5000)
        assertEquals(ShiftKey.State.OFF, b.shown)
        b.t.begin()
        assertEquals("a new field", b.t.shift.state(), b.shown)
    }

    @Test fun aLongStringFromAKeyKeepsItsCase() {
        val b = Bench("", caps = true)
        b.t.type(".com")
        assertEquals(".com", b.text)
    }

    // ---- swiping

    @Test fun swipedWordsGetTheirSpaces() {
        val b = Bench()
        b.t.swipe(listOf("hello", "hollow"), trace())
        b.t.swipe(listOf("there"), trace())
        assertEquals("Hello there", b.text)
        b.keys("x")
        assertEquals("a letter after a swiped word starts a new one", "Hello there x", b.text)
    }

    @Test fun deletingASwipedWordTakesAllOfItAndTheRetryTeaches() {
        val b = Bench("so ", caps = false)
        b.t.swipe(listOf("form", "from"), trace(), 1000)
        b.t.delete(1100, false, 1100)
        assertEquals("so ", b.text)
        b.t.swipe(listOf("from"), trace(), System.currentTimeMillis())
        b.t.end()
        assertTrue(b.log.toString(), b.log.contains("swipe:REDONE"))
        assertTrue(b.log.toString(), b.log.contains("meant:from!null"))
    }

    @Test fun pickingAnotherSwipedWordReplacesAndTeaches() {
        val b = Bench("so ", caps = false)
        b.t.swipe(listOf("form", "from"), trace())
        b.t.pick(Suggestion(Suggestion.Kind.SWIPE, "from"))
        assertEquals("so from", b.text)
        assertTrue(b.log.toString(), b.log.contains("meant:from!form"))
        assertEquals("so from here", b.keys(" here").text)
    }

    @Test fun nothingFoundLeavesTheTextAlone() {
        val b = Bench("so ")
        assertFalse(b.t.swipe(emptyList(), trace()))
        assertEquals("so ", b.text)
    }

    // ---- sliding on delete

    @Test fun wordsAreCountedWithTheirSpaces() {
        val b = Bench("I can make it around eight or so ")
        assertEquals("so ".length, b.t.lengthOfWords(1))
        assertEquals("eight or so ".length, b.t.lengthOfWords(3))
        assertEquals(b.text.length, b.t.lengthOfWords(99))
        assertEquals(0, b.t.lengthOfWords(0))
    }

    @Test fun theCharacterTakenWhenTheSlideStartedComesBack() {
        val b = Bench("one two")
        b.t.delete(5, false)
        assertEquals("one tw", b.text)
        b.t.undoLastDelete()
        assertEquals("one two", b.text)
        b.t.undoLastDelete()
        assertEquals("only once", "one two", b.text)
    }

    @Test fun insertedTextIsSpacedLikeSpeech() {
        val b = Bench("Hello")
        b.t.insert("there friend", spaced = true)
        assertEquals("Hello there friend", b.text)
        b.t.insert(".", spaced = true)
        assertEquals("Hello there friend.", b.text)
    }

    @Test fun anEmojiFollowsTheWordItWasOfferedFor() {
        val b = Bench("x ", caps = false).keys("pizza")
        b.t.pick(Suggestion(Suggestion.Kind.EMOJI, "🍕"))
        assertEquals("x pizza 🍕", b.text)
    }

    @Test fun enterFinishesTheWordFirst() {
        val b = Bench("x ", caps = false).keys("teh")
        b.t.enter()
        assertEquals("x the", b.text)
        assertEquals(1, b.port.entered)
    }

    @Test fun aPickedAddressReplacesWhatIsTypedOfIt() {
        val b = Bench("write to ga", caps = false)
        b.t.pick(Suggestion(Suggestion.Kind.EMAIL, "garrett@example.com"))
        assertEquals("write to garrett@example.com", b.text)
    }

    private companion object {
        val DICT: WordDict = WordDict.parse((File("src/main/assets/words.txt").takeIf { it.exists() } ?: File("app/src/main/assets/words.txt")).readText())
        val CORRECTOR = Corrector(DICT)
    }
}
