package com.garrietta.crescent

import android.widget.EditText
import androidx.test.ext.junit.runners.AndroidJUnit4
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
        d.shot("${label}_first")
        bottom("$label first")
        val modes = if (label == "cover") listOf("Right thumb", "Left thumb", "Curved") else listOf("Curved", "Right thumb", "Left thumb", "Split")
        for (m in modes) {
            // the moon, then the layout tool, then the layout
            d.tap(d.spot("MOON")); d.pause(250)
            d.tap(d.spot("TOOL", 3)); d.pause(500)
            d.check("$label: the layout panel opens", d.onMain { d.deckNow()?.panelOpen == true })
            if (m == modes[0]) d.shot("${label}_panel_layout")
            val host = d.onMain { d.deckNow()!! }
            val v = d.onMain { find(host, m) }
            d.check("$label: $m is offered", v != null)
            if (v == null) continue
            val at = d.onMain { IntArray(2).also { v.getLocationOnScreen(it) }.let { floatArrayOf(it[0] + v.width / 2f, it[1] + v.height / 2f) } }
            d.tap(at)
            d.pause(900)
            val now = d.onMain { d.deckNow()?.scene?.mode }
            val want = mapOf("Right thumb" to Mode.ONE_RIGHT, "Left thumb" to Mode.ONE_LEFT, "Curved" to Mode.FULL, "Split" to Mode.SPLIT)[m]
            d.same("$label: $m is up", want, now)
            bottom("$label $m")
            d.shot("${label}_layout_$now")
            d.clear(f)
            d.type("hello ")
            d.same("$label: typing on $m", "Hello ", d.text(f))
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
            d.tap(s); d.tap(s); d.pause(500)
            d.tap(s); d.tap(s)
            d.type("abc")
            d.tap(d.key(KeyKind.SHIFT))
        }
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

        // a tap on space stays a space, however slow the arc is
        d.clear(f)
        d.type("a b")
        d.same("$label: space is still a space", "A b", d.text(f))

        arc(3)
        d.same("$label: the arc opens the edit board", Board.EDIT, d.onMain { d.deckNow()?.scene?.board })
        d.shot("${label}_board_edit")
        d.onMain { a.getSystemService(android.content.ClipboardManager::class.java)!!.setPrimaryClip(android.content.ClipData.newPlainText("t", "a copied line")) }
        d.pause(500)
        d.focus(a, "multiline")
        d.shot("${label}_clip_offer")
        arc(0)
        d.shot("${label}_panel_clip")
        d.check("$label: the arc opens the clipboard", d.onMain { d.deckNow()?.panelOpen == true })
        d.onMain { a.finish() }
    }

    @Test fun e_toolsFolded() { d.folded(); tools("cover"); d.finish() }
    @Test fun e_toolsUnfolded() { d.unfolded(); tools("main"); d.finish() }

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
                d.shot("look_${label}_$name")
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

    /** What build 44 left behind on a phone still opens, and the keys are where they were. */
    @Test fun g_savedLayoutSurvivesASizeChange() {
        d.unfolded()
        val p = Prefs(d.ctx)
        val a = d.lab()
        d.focus(a, "text")
        val id = Posture.current(d.ctx).id
        val before = d.onMain { d.deckNow()!!.scene!!.keys.associate { it.id to it.cx } }
        for (scale in listOf(1.06f, 0.97f, 1f)) {
            p.keyScale = scale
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
