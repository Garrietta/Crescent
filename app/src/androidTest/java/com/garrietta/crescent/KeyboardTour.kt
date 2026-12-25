package com.garrietta.crescent

import android.view.textservice.SentenceSuggestionsInfo
import android.view.textservice.SpellCheckerSession
import android.view.textservice.SuggestionsInfo
import android.view.textservice.TextInfo
import android.view.textservice.TextServicesManager
import android.widget.EditText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.garrietta.crescent.core.ShiftKey
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.keyboard.Board
import com.garrietta.crescent.keyboard.KeyKind
import com.garrietta.crescent.layout.Mode
import com.garrietta.crescent.layout.Posture
import org.junit.After
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.sin

/** Goes through everything the keyboard does, by touch, on both screens, and reads the text that comes of it. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class KeyboardTour {
    private val d = Driver()
    private val dp get() = d.ctx.resources.displayMetrics.density

    @Before fun ready() {
        d.choose()
        Prefs(d.ctx).apply { markSeen("arc"); autoUpdateCheck = false; theme = "dark" }
    }

    @After fun put() = d.reset()

    /** The keyboard ends exactly where the glass does: hanging lower made whole rows untouchable. */
    private fun bottom(label: String) {
        val (low, want) = d.onMain {
            val k = d.deckNow()!!
            val at = IntArray(2).also { k.getLocationOnScreen(it) }
            (at[1] + k.height) to k.context.getSystemService(android.view.WindowManager::class.java)!!.maximumWindowMetrics.bounds.height()
        }
        d.same("$label: the keyboard ends at the bottom of the screen", want, low)
    }

    private fun layouts(label: String) {
        val a = d.lab()
        val f = d.focus(a, "text")
        d.portrait("${label}_first")
        bottom("$label first")
        val modes = if (label == "cover") listOf("Right thumb", "Left thumb", "Curved") else listOf("Curved", "Right thumb", "Left thumb", "Split")
        val was = HashMap<Mode, Map<String, FloatArray>>()
        fun places() = d.onMain { d.deckNow()!!.scene!!.let { s -> s.mode to s.keys.associate { it.id to floatArrayOf(it.cx, it.cy, it.hw, it.hh) } } }
        for (round in 0..1) for (m in modes) {
            // the moon, then the layout tool, then the layout
            d.tap(d.spot("MOON")); d.pause(250)
            d.tap(d.spot("TOOL", 3)); d.pause(500)
            d.check("$label: the layout panel opens", d.onMain { d.deckNow()?.panelOpen == true })
            if (round == 0 && m == modes[0]) d.shot("${label}_panel_layout")
            val v = d.onMain { find(d.deckNow()!!, m) }
            d.check("$label: $m is offered", v != null)
            if (v == null) continue
            d.tap(d.onMain { IntArray(2).also { v.getLocationOnScreen(it) }.let { floatArrayOf(it[0] + v.width / 2f, it[1] + v.height / 2f) } })
            d.pause(900)
            val (now, keys) = places()
            val want = mapOf("Right thumb" to Mode.ONE_RIGHT, "Left thumb" to Mode.ONE_LEFT, "Curved" to Mode.FULL, "Split" to Mode.SPLIT)[m]
            d.same("$label: $m is up", want, now)
            bottom("$label $m")
            if (round == 0) {
                was[now] = keys
                d.portrait("${label}_layout_$now")
            } else {
                // words typed on the other layouts since must not have moved anything here
                val first = was.getValue(now)
                val moved = first.maxByOrNull { (id, p) -> keys[id]?.let { kotlin.math.hypot(it[0] - p[0], it[1] - p[1]) } ?: 1e6f }!!
                val by = keys[moved.key]?.let { kotlin.math.hypot(it[0] - moved.value[0], it[1] - moved.value[1]) / dp } ?: 1e6f
                val grown = first.maxOf { (id, p) -> keys[id]?.let { maxOf(it[2] / p[2], it[3] / p[3]) } ?: 9f }
                d.check("$label: $m is as it was", by < 6f && grown < 1.2f) { "${moved.key} moved $by dp, one grew $grown times" }
            }
            d.clear(f)
            d.type("hello ")
            d.same("$label: typing on $m", "Hello ", d.text(f))
        }
        // the two keys beside a one-thumb layout
        d.tap(d.spot("MOON")); d.pause(250)
        d.tap(d.spot("TOOL", 3)); d.pause(500)
        val one = d.onMain { find(d.deckNow()!!, "Right thumb") }
        if (one != null) {
            d.tap(d.onMain { IntArray(2).also { one.getLocationOnScreen(it) }.let { floatArrayOf(it[0] + one.width / 2f, it[1] + one.height / 2f) } })
            d.pause(900)
            d.tap(d.key(KeyKind.FLIP)); d.pause(900)
            d.same("$label: the keys come over to the left thumb", Mode.ONE_LEFT, d.onMain { d.deckNow()?.scene?.mode })
            d.tap(d.key(KeyKind.WIDE)); d.pause(900)
            d.same("$label: and back to both thumbs", if (label == "cover") Mode.FULL else Mode.SPLIT, d.onMain { d.deckNow()?.scene?.mode })
        }
        d.onMain { a.finish() }
    }

    private fun find(v: android.view.View, s: String): android.view.View? {
        if (v is android.widget.TextView && v.text.toString() == s && v.isShown) return v
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), s)?.let { return it }
        return null
    }

    @Test fun a_layoutsFolded() { d.folded(); layouts("cover"); d.finish() }
    @Test fun a_layoutsUnfolded() { d.unfolded(); layouts("main"); d.finish() }

    private fun typing(label: String) {
        Prefs(d.ctx).clearPersonalWords()
        val a = d.lab()
        val f = d.focus(a, "text")
        fun case(name: String, want: String, act: () -> Unit) {
            d.clear(f)
            act()
            d.pause(350)
            d.same("$label: $name", want, d.text(f))
        }
        case("autocorrect and capitals", "The quick ") { d.type("teh quick ") }
        case("delete takes a correction back", "Say teh") {
            d.type("say teh ")
            d.tap(d.key(KeyKind.DELETE))
        }
        case("two spaces make a full stop", "Hello. ") { d.type("hello "); d.tap(d.char(' ')); }
        case("words run together", "In the ") { d.type("inthe ") }
        case("apostrophes", "Don't ") { d.type("dont ") }
        case("a suggestion is taken", "Tomorrow ") {
            d.type("tomorr")
            d.pause(400)
            d.check("$label: suggestions for “tomorr”", d.words().any { it.equals("tomorrow", true) }) { d.words().toString() }
            d.shot("${label}_suggestions")
            d.tap(d.word("tomorrow"))
        }
        case("delete, held, keeps deleting", "") {
            d.type("one two")
            d.tap(d.key(KeyKind.DELETE), 2600)
        }
        case("slide left on delete", "One ") {
            d.type("one two three")
            val p = d.key(KeyKind.DELETE)
            d.slide(listOf(p, floatArrayOf(p[0] - 62 * dp, p[1]))) { d.shot("${label}_delete_slide") }
        }
        d.clear(f)
        d.type("hello")
        val bar = d.char(' ')!!
        d.slide(listOf(bar, floatArrayOf(bar[0] - 60 * dp, bar[1]))) { d.shot("${label}_cursor") }
        d.type("x")
        d.check("$label: slide on space moves the cursor", d.text(f).let { it.length == 6 && !it.endsWith("x") && it.replace("x", "") == "Hello" }) { d.text(f) }
        case("pull a letter down", "3") {
            val p = d.char('e')!!
            d.slide(listOf(p, floatArrayOf(p[0], p[1] + 34 * dp)))
        }
        case("hold a letter for accents", "É") {
            val p = d.char('e')!!
            // the first is the symbol in the corner, right over the thumb; the accents run on from it
            d.slide(listOf(p, floatArrayOf(p[0] + 47 * dp, p[1])), first = 520) { d.shot("${label}_accents") }
        }
        case("caps lock", "ABC") {
            val s = d.key(KeyKind.SHIFT)
            d.tap(s); d.tap(s)
            d.type("abc")
            d.tap(d.key(KeyKind.SHIFT))
        }
        case("one capital, then small letters again", "Ab") {
            d.same("$label: an empty field starts with a capital", ShiftKey.State.ON, d.onMain { d.deckNow()?.keys?.shift })
            d.type("a")
            d.same("$label: the keys go back to small letters", ShiftKey.State.OFF, d.onMain { d.deckNow()?.keys?.shift })
            d.type("b")
        }
        case("a word left off early", "Tomorrow ") { d.type("tomorr ") }
        case("slide off 123 to one symbol", "Ab1") {
            d.type("ab")
            val from = d.key(KeyKind.SYMBOLS)
            val to = d.char('q')!!
            d.slide(listOf(from, to), last = 200)
        }
        case("the symbols page", "A1 b") {
            d.type("a")
            d.tap(d.key(KeyKind.SYMBOLS)); d.pause(200)
            d.shot("${label}_symbols")
            d.type("1 ")
            d.type("b")
        }
        d.onMain { a.finish() }
    }

    @Test fun b_typingFolded() { d.folded(); typing("cover"); d.finish() }
    @Test fun b_typingUnfolded() { d.unfolded(); typing("main"); d.finish() }

    private fun swipe(label: String) {
        val a = d.lab()
        val f = d.focus(a, "text")
        for (w in listOf("hello", "there", "world")) {
            d.slide(w.map { d.char(it)!! }.let { pts -> pts.filterIndexed { i, p -> i == 0 || p[0] != pts[i - 1][0] || p[1] != pts[i - 1][1] } }, each = 14) {
                if (w == "hello") d.shot("${label}_swipe")
            }
            d.pause(500)
        }
        d.same("$label: three swiped words", "Hello there world", d.text(f).trim())
        d.onMain { a.finish() }
    }

    /** On the split keyboard a word crosses the gap, so only the folded screen is swiped across. */
    @Test fun c_swipe() { d.folded(); swipe("cover"); d.finish() }

    private fun fields(label: String) {
        val a = d.lab()
        val want = mapOf("text" to Board.LETTERS, "email" to Board.LETTERS, "url" to Board.LETTERS, "password" to Board.LETTERS, "number" to Board.NUMBER,
            "decimal" to Board.NUMBER, "phone" to Board.PHONE, "pin" to Board.PIN, "date" to Board.DATETIME, "search" to Board.LETTERS, "incognito" to Board.LETTERS)
        for ((name, board) in want) {
            val f = d.focus(a, name)
            d.pause(300)
            d.same("$label: the board for $name", board, d.onMain { d.deckNow()?.scene?.board })
            bottom("$label $name")
            if (board != Board.LETTERS || name == "email" || name == "password") d.shot("${label}_field_$name")
            if (!board.fitted) {
                d.type("120")
                d.tap(d.key(KeyKind.DELETE))
                d.pause(200)
                d.same("$label: digits in $name", "12", d.text(f).filter { it.isDigit() })
            }
            if (name == "text" || name == "password" || name == "incognito") {
                val before = d.taught()
                d.type("well then ")
                d.pause(700)
                val now = d.taught()
                if (name == "text") d.check("$label: everyday typing teaches it", now > before) { "$before taps before, $now after" }
                else d.same("$label: typing in $name teaches it nothing", before, now)
                d.clear(f)
            }
            if (name == "password") {
                d.type("teh ")
                d.pause(200)
                d.same("$label: nothing is corrected in a password", "teh ", d.text(f))
                d.same("$label: nothing is suggested for a password", emptyList<String>(), d.words())
            }
            if (name == "email") {
                d.tap(d.char('@'))
                d.pause(200)
                d.same("$label: @ is on the first page for email", "@", d.text(f))
            }
        }
        d.onMain { a.finish() }
    }

    @Test fun d_fieldsFolded() { d.folded(); fields("cover"); d.finish() }
    @Test fun d_fieldsUnfolded() { d.unfolded(); fields("main"); d.finish() }

    /** Holds space, slides to place [i] of the arc and lets go there. */
    private fun arc(i: Int, look: () -> Unit = {}) {
        val p = d.char(' ')!!
        val tilt = d.onMain {
            // the arc leans towards the middle near an edge; ask where it would open
            val k = d.deckNow()!!.keys
            val at = IntArray(2).also { k.getLocationOnScreen(it) }
            val x = p[0] - at[0]
            val near = minOf(x, k.width - x)
            val lean = if (near < 132 * dp) 32f * (1f - (near / (132 * dp)).coerceIn(0f, 1f)) + 6f else 0f
            if (x < k.width / 2) lean else -lean
        }
        val an = Math.toRadians((tilt + (i - 2) * 33f).toDouble())
        d.slide(listOf(p, floatArrayOf(p[0] + (sin(an) * 92 * dp).toFloat(), p[1] - (cos(an) * 92 * dp).toFloat())), first = 420, last = 260) { look() }
        d.pause(500)
    }

    private fun tools(label: String) {
        val a = d.lab()
        val f: EditText = d.focus(a, "text")
        d.type("hi ")
        arc(1) { d.shot("${label}_arc") }
        d.check("$label: the arc opens emoji", d.onMain { d.deckNow()?.panelOpen == true })
        d.shot("${label}_panel_emoji")
        d.tap(d.onMain { d.deckNow()!!.panel.let { v -> IntArray(2).also { v.getLocationOnScreen(it) }.let { floatArrayOf(it[0] + 60 * dp, it[1] + 110 * dp) } } })
        d.pause(300)
        d.check("$label: an emoji is typed", d.text(f).length > 3) { d.text(f) }
        val abc = d.onMain { find(d.deckNow()!!, "ABC") }
        d.check("$label: ABC is there", abc != null)
        abc?.let { v -> d.tap(d.onMain { IntArray(2).also { v.getLocationOnScreen(it) }.let { floatArrayOf(it[0] + v.width / 2f, it[1] + v.height / 2f) } }) }
        d.pause(300)
        d.check("$label: ABC brings the letters back", d.onMain { d.deckNow()?.panelOpen == false })
        d.whole("$label after the emoji panel")

        // a tap on space stays a space, however slow the arc is
        d.clear(f)
        d.type("a b")
        d.same("$label: space is still a space", "A b", d.text(f))

        arc(3)
        d.same("$label: the arc opens the edit board", Board.EDIT, d.onMain { d.deckNow()?.scene?.board })
        d.portrait("${label}_board_edit")
        d.onMain { a.getSystemService(android.content.ClipboardManager::class.java)!!.setPrimaryClip(android.content.ClipData.newPlainText("t", "a copied line")) }
        d.pause(500)
        d.focus(a, "multiline")
        d.portrait("${label}_clip_offer")
        arc(0)
        d.shot("${label}_panel_clip")
        d.check("$label: the arc opens the clipboard", d.onMain { d.deckNow()?.panelOpen == true })
        d.onMain { a.finish() }
    }

    @Test fun e_toolsFolded() { d.folded(); tools("cover"); d.finish() }
    @Test fun e_toolsUnfolded() { d.unfolded(); tools("main"); d.finish() }

    /** Whatever was over the keys, or hid them, or changed what they say: they are all there again afterwards. */
    private fun comeBack(label: String) {
        val a = d.lab()
        d.focus(a, "text")
        for (round in 1..2) {
            d.tap(d.key(KeyKind.SYMBOLS)); d.pause(300)
            d.whole("$label $round: symbols")
            d.tap(d.key(KeyKind.LETTERS)); d.pause(300)
            d.whole("$label $round: letters again")
            // hidden for a while, and Android wanting its memory back
            d.onMain { a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)!!.hideSoftInputFromWindow(a.fields.getValue("text").windowToken, 0) }
            d.pause(1200)
            d.sh("am send-trim-memory ${d.ctx.packageName} RUNNING_CRITICAL")
            d.pause(300)
            d.focus(a, if (round == 1) "search" else "text")
            d.whole("$label $round: shown again")
            d.tap(d.key(KeyKind.SHIFT)); d.pause(250)
            d.whole("$label $round: a capital")
            d.type("a")
            d.whole("$label $round: and small letters")
            // both views made anew, as folding the phone does
            d.sh("wm density 400"); d.pause(1800)
            d.sh("wm density 420"); d.pause(1800)
            d.focus(a, "multiline")
            d.whole("$label $round: after the screen changed and changed back")
            d.focus(a, "text")
        }
        d.onMain { a.finish() }
    }

    @Test fun e_comeBackFolded() { d.folded(); comeBack("cover"); d.finish() }
    @Test fun e_comeBackUnfolded() { d.unfolded(); comeBack("main"); d.finish() }

    /** Every look, on both screens, as a person would see it. */
    @Test fun f_looks() {
        val p = Prefs(d.ctx)
        for ((label, open) in listOf<Pair<String, () -> Unit>>("cover" to d::folded, "main" to d::unfolded)) {
            open()
            for ((name, set) in listOf<Pair<String, () -> Unit>>(
                "day" to { p.theme = "light" }, "night" to { p.theme = "dark"; p.oledBlack = false }, "newmoon" to { p.theme = "dark"; p.oledBlack = true },
                "pebble_day" to { p.theme = "light"; p.finish = "pebble" }, "pebble_night" to { p.theme = "dark"; p.oledBlack = false },
                "numbers" to { p.finish = "moonstone"; p.numberRow = true; p.bumpErgo() },
            )) {
                set()
                val a = d.lab()
                d.focus(a, "text")
                d.type("se")
                d.pause(300)
                d.portrait("look_${label}_$name")
                if (name == "numbers") {
                    d.pressNamed("Numbers and symbols")
                    d.pause(500)
                    val on = d.onMain { d.deckNow()!!.scene!!.keys.map { it.cap.label } }
                    d.check("$label: with a number row the 123 page has every digit once", (0..9).all { n -> on.count { it == "$n" } == 1 }) { on.joinToString(" ") }
                    d.portrait("look_${label}_numbers_123")
                }
                d.onMain { a.finish() }
                d.pause(500)
            }
            p.numberRow = false
            p.finish = "moonstone"
            p.oledBlack = false
            p.bumpErgo()
        }
        d.finish()
    }

    /** Typing, choosing a word, the tools and the emoji, all by name: what TalkBack and switch access do. */
    @Test fun h_byName() {
        d.folded()
        val a = d.lab()
        val f = d.focus(a, "text")
        // not “teh”, which an earlier test taught it by taking the correction back
        d.pressNamed("capital t")
        for (c in "hsi") d.pressNamed(c.toString())
        d.pause(400)
        d.pressNamed("This, a space writes it")
        d.same("by name: a word is typed and corrected", "This ", d.text(f))
        d.pressNamed("Tools")
        d.pressNamed("Emoji")
        d.pause(1200)
        d.pressNamed("\uD83D\uDE00")
        d.pressNamed("Back to letters")
        d.pressNamed("Delete")
        d.same("by name: an emoji is chosen and deleted again", "This ", d.text(f))
        d.check("by name: the microphone is there", d.named("Voice typing") != null)
        d.check("by name: a key under a panel is not", run {
            d.pressNamed("Emoji")
            d.pause(900)
            d.named("q") == null
        })
        d.onMain { a.finish() }
        d.finish()
    }

    /** Android's spell checker, asked as another app would. */
    @Test fun i_spellChecker() {
        val ours = listOf("spell_checker_enabled" to "1", "selected_spell_checker" to "com.garrietta.crescent/.spell.SpellService", "selected_spell_checker_subtype" to "0")
        val before = ours.associate { it.first to d.sh("settings get secure ${it.first}") }
        for ((k, v) in ours) d.sh("settings put secure $k $v")
        val tsm = d.ctx.getSystemService(TextServicesManager::class.java)!!
        d.check("spelling: Android has a spell checker switched on", tsm.isSpellCheckerEnabled)
        d.same("spelling: it is Crescent's", "com.garrietta.crescent/.spell.SpellService", tsm.currentSpellCheckerInfo?.id)
        val said = LinkedBlockingQueue<Array<SentenceSuggestionsInfo>>()
        val s = d.onMain {
            tsm.newSpellCheckerSession(null, null, object : SpellCheckerSession.SpellCheckerSessionListener {
                @Deprecated("Android's old way of asking") override fun onGetSuggestions(r: Array<SuggestionsInfo>?) {}
                override fun onGetSentenceSuggestions(r: Array<SentenceSuggestionsInfo>?) { said.add(r ?: emptyArray()) }
            }, true)
        }
        d.check("spelling: it can be asked", s != null)
        s?.getSentenceSuggestions(arrayOf(TextInfo("I came wiht a dog")), 5)
        val r = said.poll(15, TimeUnit.SECONDS)?.firstOrNull()
        val marked = if (r == null) null else (0 until r.suggestionsCount).map { r.getSuggestionsInfoAt(it) to r.getOffsetAt(it) }
            .filter { it.first.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO != 0 }
            .map { (i, at) -> "$at " + (0 until i.suggestionsCount).joinToString(" ") { i.getSuggestionAt(it) } }
        d.check("spelling: only the typo is marked, and the word is known", marked?.size == 1 && marked[0].startsWith("7 with")) { "$marked" }
        s?.close()
        for ((k, v) in before) d.sh(if (v == "null") "settings delete secure $k" else "settings put secure $k $v")
        d.finish()
    }

    /** What build 44 left behind on a phone still opens, and the keys are where they were. */
    @Test fun g_savedLayoutSurvivesASizeChange() {
        d.unfolded()
        val p = Prefs(d.ctx)
        val a = d.lab()
        d.focus(a, "text")
        val id = Posture.current(d.ctx).id
        val before = d.onMain { d.deckNow()!!.scene!!.keys.associate { it.id to it.cx } }
        for (scale in listOf(1.06f, 0.97f, 1f)) {
            p.setKeyScaleFor(id, scale)
            p.bumpErgo()
            d.focus(a, "multiline")
            d.focus(a, "text")
            d.type("ok ")
        }
        val after = d.onMain { d.deckNow()!!.scene!!.keys.associate { it.id to it.cx } }
        val off = before.keys.maxOf { kotlin.math.abs((after[it] ?: 1e6f) - before.getValue(it)) } / dp
        d.check("after three size changes on $id every key is back", off < 6f) { "one is $off dp away" }
        d.onMain { a.finish() }
        d.finish()
    }
}
