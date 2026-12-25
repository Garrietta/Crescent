package com.garrietta.crescent

import android.view.inputmethod.InputMethodManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.dictation.GeminiClient
import com.garrietta.crescent.layout.LayoutRepository
import com.garrietta.crescent.layout.Screen
import org.junit.After
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import kotlin.math.hypot

/** The AI review, with a server of our own on the phone in place of Gemini and Groq: asked, read, made, and taken back. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ReviewTour {
    private val d = Driver()
    private val p get() = Prefs(d.ctx)
    private lateinit var ear: Ear
    private val google = GeminiClient.base

    @Before fun ready() {
        d.choose()
        p.apply { markSeen("arc"); autoUpdateCheck = false; theme = "dark"; updateAvailableBuild = 0; aiTuneProvider = "auto" }
        ear = Ear()
        GeminiClient.base = ear.gemini
        d.folded()
    }

    @After fun put() {
        GeminiClient.base = google
        ear.close()
        p.apply { geminiKey = ""; oaiKey = ""; oaiBase = Prefs.GROQ_BASE; aiPendingSettings = ""; aiLastResult = ""; evenKeys = true; bumpErgo() }
        d.reset()
    }

    private fun keys() = LayoutRepository.engine(d.ctx, p, Screen.of(d.ctx)).layout.associate { it.slot to doubleArrayOf(it.x, it.y) }
    private fun moved(from: Map<String, DoubleArray>, to: Map<String, DoubleArray>, slot: String) =
        doubleArrayOf(to.getValue(slot)[0] - from.getValue(slot)[0], to.getValue(slot)[1] - from.getValue(slot)[1])

    @Test fun a_everydayTyping() {
        val lab = d.lab()
        val f = d.focus(lab, "multiline")
        repeat(4) { d.type("these trees need seven green leaves ") }
        d.onMain { lab.getSystemService(InputMethodManager::class.java)!!.hideSoftInputFromWindow(f.windowToken, 0) }
        d.pause(2500) // it saves as it goes away
        d.onMain { lab.finish() }

        // single keys only move by themselves where they needn't keep to one line
        p.evenKeys = false
        p.bumpErgo()
        p.geminiKey = "key-4"
        val a = d.open(SettingsActivity::class.java)
        d.pause(1500)
        d.press(a, "Fit")
        val before = keys()
        ear.willAsGemini("SUMMARY Your taps on e land high.\nMOVE r0c2/e 0.00 0.60")
        d.press(a, "Review my typing")
        d.check("review: what it found is read out", d.reads(a, "Your taps on e land high."))
        d.check("review: and what it would move", d.reads(a, "e: up 0.6 mm", 1000))
        d.shot("review_answer")
        val sent = ear.asked.single().text
        d.check("review: it was sent numbers", "test_taps" in sent && "r0c2 e " in sent) { sent.take(1500) }
        d.check("review: and none of the words", listOf("trees", "seven", "leaves").none { it in sent })
        d.press(a, "Make these changes")
        d.check("review: it says what was done", d.reads(a, "The review moved 1 key"))
        val after = keys()
        val e = moved(before, after, "r0c2")
        d.check("review: e went up", e[1] in 0.55..0.65 && kotlin.math.abs(e[0]) < 0.05) { "%.2f, %.2f mm".format(e[0], e[1]) }
        val rest = (before.keys - "r0c2").maxOf { k -> moved(before, after, k).let { hypot(it[0], it[1]) } }
        d.check("review: and nothing else moved", rest < 0.02) { "%.2f mm".format(rest) }
        d.press(a, "Undo")
        d.check("review: undo names it", d.reads(a, "This screen is as it was before the AI review"))
        val back = keys()
        val off = before.keys.maxOf { k -> moved(before, back, k).let { hypot(it[0], it[1]) } }
        d.check("review: and puts every key back", off < 0.02) { "%.2f mm".format(off) }

        p.geminiKey = ""
        p.oaiKey = "key-5"
        p.oaiBase = ear.openAi
        ear.asked.clear()
        ear.willAsChat("SUMMARY It all fits.")
        d.press(a, "Review my typing again")
        d.check("review: Groq can be asked as well", d.reads(a, "It all fits."))
        d.same("review: at its own address", "/v1/chat/completions", ear.asked.singleOrNull()?.path)
        d.check("review: with nothing to change there is nothing to press", !d.seen(a, "Make these changes"))
        d.onMain { a.finish() }

        // even keys: the keyboard goes as a whole or not at all
        p.evenKeys = true
        p.bumpErgo()
        p.oaiKey = ""
        p.geminiKey = "key-7"
        ear.asked.clear()
        val b = d.open(SettingsActivity::class.java)
        d.pause(1500)
        d.press(b, "Fit")
        val even = keys()
        ear.willAsGemini("SUMMARY Every key is hit high.\nMOVE r0c2/e 0.00 0.60\nSHIFT ALL 0.80 0.90")
        d.press(b, "Review my typing")
        d.check("review of even keys: what the keyboard can do is offered", d.reads(b, "Whole keyboard: up 0.9 mm"))
        d.check("review of even keys: and no single key", !d.reads(b, "e: up", 500))
        d.check("review of even keys: it was told so", "no MOVE" in (ear.asked.singleOrNull()?.text ?: ""))
        d.shot("review_even")
        d.press(b, "Make these changes")
        d.check("review of even keys: it says what was done", d.reads(b, "The review moved the keyboard"))
        val higher = keys()
        val all = even.keys.map { moved(even, higher, it) }
        d.check("review of even keys: all of them went up together", all.all { kotlin.math.abs(it[0]) < 0.02 && it[1] in 0.85..0.95 }) { "%.2f to %.2f mm".format(all.minOf { it[1] }, all.maxOf { it[1] }) }
        d.press(b, "Undo")
        d.check("review of even keys: undo names it", d.reads(b, "This screen is as it was before the AI review"))
        val again = keys()
        val far = even.keys.maxOf { k -> moved(even, again, k).let { hypot(it[0], it[1]) } }
        d.check("review of even keys: and puts them back", far < 0.02) { "%.2f mm".format(far) }
        d.onMain { b.finish() }
        d.finish()
    }

    /** The results of a typing test can be shown to it on the spot. */
    @Test fun b_aTypingTest() {
        val a = d.takeTest(8f, -20f)
        p.geminiKey = "key-6"
        ear.willAsGemini("SUMMARY In this test your thumbs land high.")
        d.press(a, "Review my typing")
        d.check("review of a test: what it found is read out", d.reads(a, "In this test your thumbs land high."))
        val sent = ear.asked.singleOrNull()?.text ?: ""
        d.check("review of a test: it was told about the test", "typing tests on this screen" in sent && "test offset by half" in sent) { sent.takeLast(1200) }
        d.shot("review_test")
        d.onMain { a.finish() }
        d.finish()
    }
}
