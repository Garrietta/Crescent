package com.garrietta.crescent

import com.garrietta.crescent.keyboard.Board
import com.garrietta.crescent.keyboard.KeyKind
import com.garrietta.crescent.keyboard.KeyScene
import com.garrietta.crescent.keyboard.StoneGap
import com.garrietta.crescent.keyboard.Tool
import com.garrietta.crescent.layout.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** What is drawn and touched, for every board in every layout on both screens. */
class SceneBuilderTest {

    private fun all(density: Float = 2.625f): List<Pair<String, KeyScene>> {
        val out = ArrayList<Pair<String, KeyScene>>()
        for (b in Board.entries) for (row in if (b == Board.LETTERS) listOf(false, true) else listOf(false)) {
            for (m in listOf(Mode.FULL, Mode.ONE_LEFT, Mode.ONE_RIGHT)) out.add(Pair("cover $m $b $row", Scenes.cover(m, b, row, density)))
            for (m in Mode.entries) out.add(Pair("main $m $b $row", Scenes.main(m, b, row, density)))
        }
        return out
    }

    @Test fun everyKeyIsWholeOnScreenAndUnderTheWordLine() {
        for ((name, s) in all()) for (k in s.keys) {
            val a = Math.toRadians(k.rot.toDouble())
            val ex = Math.abs(cos(a)) * k.hw + Math.abs(sin(a)) * k.hh
            val ey = Math.abs(sin(a)) * k.hw + Math.abs(cos(a)) * k.hh
            assertTrue("$name ${k.id} left ${k.cx - ex}", k.cx - ex > -1)
            assertTrue("$name ${k.id} right ${k.cx + ex} of ${s.width}", k.cx + ex < s.width + 1)
            assertTrue("$name ${k.id} bottom", k.cy + ey < s.height - 20)
            assertTrue("$name ${k.id} top ${k.cy - ey} under ${s.keysTop}", k.cy - ey >= s.keysTop - 1)
            assertTrue("$name line above keys", s.lineTop + 46 * 2.625f <= s.keysTop + 0.5f)
        }
    }

    @Test fun stonesNeverTouch() {
        for ((name, s) in all()) {
            val caps = s.keys.map { StoneGap.Cap(it.cx, it.cy, it.rot, it.hw, it.hh, 1000f, 0.86f, it.hw, it.hh) }
            val gap = StoneGap.smallestGap(caps, 40f) / 2.625f
            assertTrue("$name smallest gap $gap dp", gap >= 1.5f)
        }
    }

    @Test fun theMiddleOfEveryStoneTypesThatKey() {
        for ((name, s) in all()) for (k in s.keys) {
            for ((u, v) in listOf(0f to 0f, 0.45f to 0.45f, -0.45f to 0.45f, 0.45f to -0.45f, -0.45f to -0.45f)) {
                val a = Math.toRadians(k.rot.toDouble())
                val x = k.cx + (u * k.hw * cos(a) - v * k.hh * sin(a)).toFloat()
                val y = k.cy + (u * k.hw * sin(a) + v * k.hh * cos(a)).toFloat()
                assertEquals("$name at $u,$v", k.id, s.meant(x, y, 70f, emptyMap(), null)?.id)
            }
        }
    }

    @Test fun theLightComesFromTheThumbThatTypesTheKey() {
        val s = Scenes.main()
        for (k in s.keys) {
            // turn the light back into screen directions
            val a = Math.toRadians(k.rot.toDouble())
            val x = k.lightX * cos(a) - k.lightY * sin(a)
            val y = k.lightX * sin(a) + k.lightY * cos(a)
            assertEquals(1.0, hypot(x, y), 1e-3)
            assertTrue("${k.id}: the thumbs come from below", y > 0)
            assertTrue("${k.id}: and from its own side", if (k.cluster == 0) x < 0.05 else x > -0.05)
        }
        val near = s.keys.filter { it.cluster == 0 }.minByOrNull { hypot(it.cx, it.cy - s.height) }!!
        val far = s.keys.filter { it.cluster == 0 }.maxByOrNull { hypot(it.cx, it.cy - s.height) }!!
        assertTrue("near the thumb the crescent is fuller (${near.lit} > ${far.lit})", near.lit > 2 * far.lit)
    }

    @Test fun changingPageMovesNothing() {
        val a = Scenes.cover()
        val b = a.withCaps(Board.SYMBOLS, com.garrietta.crescent.keyboard.Pages.symbols)
        for ((k, n) in a.keys.zip(b.keys)) {
            assertEquals(k.id, n.id)
            assertEquals(k.cx, n.cx, 0f)
            assertEquals(k.hw, n.hw, 0f)
        }
        assertEquals("1", b.byId["r0c0"]!!.cap.label)
    }

    @Test fun boardsHaveWhatTheirFieldsNeed() {
        fun labels(s: KeyScene) = s.keys.filter { it.cap.kind == KeyKind.CHAR }.map { it.cap.label }.toSet()
        for (b in listOf(Board.NUMBER, Board.PHONE, Board.DATETIME, Board.PIN)) for (s in listOf(Scenes.cover(board = b), Scenes.main(board = b), Scenes.main(Mode.ONE_RIGHT, b))) {
            assertTrue("$b digits", labels(s).containsAll((0..9).map { it.toString() }))
            assertNotNull("$b enter", s.keys.firstOrNull { it.cap.kind == KeyKind.ENTER })
            assertNotNull("$b delete", s.keys.firstOrNull { it.cap.kind == KeyKind.DELETE })
        }
        assertTrue(labels(Scenes.cover(board = Board.PHONE)).containsAll(listOf("+", "*", "#")))
        assertTrue(labels(Scenes.cover(board = Board.DATETIME)).containsAll(listOf("/", ":")))
        for (s in listOf(Scenes.cover(board = Board.EDIT), Scenes.main(board = Board.EDIT))) {
            val c = s.keys.mapNotNull { it.cap.command }.toSet()
            for (n in listOf("UNDO", "REDO", "ALL", "CUT", "COPY", "PASTE", "SELECT", "LEFT", "RIGHT", "UP", "DOWN")) assertTrue("edit has $n", c.any { it.name == n })
        }
    }

    @Test fun theNumberRowSitsOverItsLetters() {
        val s = Scenes.main(numberRow = true)
        for (n in 0..9) {
            val d = s.byId["n$n"]!!
            val l = s.byId["r0c$n"]!!
            assertEquals(((n + 1) % 10).toString(), d.cap.label)
            assertTrue(d.cy < l.cy - l.hh)
            assertTrue(Math.abs(d.cx - l.cx) < l.hw)
        }
    }

    /** The 123 page once had its digits right under the number row's. */
    @Test fun withANumberRowEveryDigitIsThereOnce() {
        val digits = (0..9).map { it.toString() }
        for (cover in listOf(true, false)) for (m in Mode.entries) for (b in listOf(Board.LETTERS, Board.SYMBOLS, Board.SYMBOLS_MORE)) {
            if (cover && m == Mode.SPLIT) continue
            val s = if (cover) Scenes.cover(m, b, numberRow = true) else Scenes.main(m, b, numberRow = true)
            // the number row belongs to the letters' scene, which the other pages are drawn on
            val base = (if (cover) Scenes.cover(m, numberRow = true) else Scenes.main(m, numberRow = true)).withCaps(b, s.keys.filter { it.row >= 0 }.associate { it.id to it.cap })
            val typed = base.keys.filter { it.cap.kind == KeyKind.CHAR && !it.id.endsWith("d") } // not a letter's second key
            val what = "$m, $b, cover $cover"
            for (n in digits) assertEquals("$what: $n", listOf("n" + (n.toInt() + 9) % 10), typed.filter { it.cap.label == n }.map { it.id })
            assertEquals("$what: nothing twice", typed.size, typed.map { it.cap.label }.toSet().size)
            val corners = typed.mapNotNull { it.cap.hint }
            assertEquals("$what: nor in the corners", corners.size, corners.toSet().size)
            assertTrue("$what: no digit in a corner, or under a held letter", typed.filter { it.row >= 0 }.none { k -> k.cap.alts.any { it in digits } })
        }
        // without one, the digits are where they always were
        for (i in 0..9) {
            assertEquals(((i + 1) % 10).toString(), Scenes.cover(board = Board.SYMBOLS).byId["r0c$i"]!!.cap.label)
            assertEquals(((i + 1) % 10).toString(), Scenes.cover().byId["r0c$i"]!!.cap.hint)
        }
    }

    @Test fun aOneThumbLayoutHasItsTwoWaysOutInTheEmptySide() {
        for (cover in listOf(true, false)) for (m in Mode.entries) {
            if (cover && m == Mode.SPLIT) continue
            val s = if (cover) Scenes.cover(m) else Scenes.main(m)
            val out = s.keys.filter { it.cap.kind.aside }
            if (m == Mode.SPLIT || m == Mode.FULL) {
                assertTrue("$m needs none", out.isEmpty())
                continue
            }
            assertEquals("$m, cover $cover", setOf(KeyKind.FLIP, KeyKind.WIDE), out.map { it.cap.kind }.toSet())
            for (k in out) {
                if (m == Mode.ONE_RIGHT) assertTrue(k.cx < s.width * 0.1f) else assertTrue(k.cx > s.width * 0.9f)
                assertEquals("a touch right on it", k.id, s.literal(k.cx, k.cy, 26f)?.id)
                // a careless touch beside it is never a change of layout
                for ((dx, dy) in listOf(k.hw + 2f to 0f, -k.hw - 2f to 0f, 0f to k.hh + 2f, 0f to -k.hh - 2f)) {
                    val hit = s.literal(k.cx + dx, k.cy + dy, 26f)
                    assertTrue("beside ${k.id}: ${hit?.id}", hit == null || !hit.cap.kind.aside)
                }
            }
            // and it stays clear of the letters
            val room = out.minOf { k -> s.keys.filter { !it.cap.kind.aside }.minOf { maxOf(Math.abs(it.cx - k.cx) - it.hw - k.hw, Math.abs(it.cy - k.cy) - it.hh - k.hh) } }
            assertTrue("$m, cover $cover: $room dp to the nearest letter", room >= 12f)
        }
    }

    @Test fun splitPadsHoldTheirKeysAndLeaveTheMiddleOpen() {
        for (d in listOf(1f, 2.625f)) {
            val s = Scenes.main(density = d)
            assertEquals(2, s.pads.size)
            for (k in s.keys) assertTrue("${k.id} on its pad", KeyScene.inside(s.pads[k.cluster], k.cx, k.cy))
            for (y in listOf(0.02f, 0.3f, 0.6f, 0.9f)) for (x in listOf(0.4f, 0.5f, 0.6f)) assertTrue("open in the middle at $x,$y", s.pads.none { KeyScene.inside(it, s.width * x, s.height * y) })
            for ((i, sp) in s.spans.withIndex()) for (x in listOf(sp.left + 12 * d, sp.right - 12 * d))
                assertTrue("the word line is on the pad", KeyScene.inside(s.pads[i], x, s.lineTop + 23 * d))
            assertEquals(2, s.spans.size)
        }
    }

    @Test fun millimetresGoThereAndBack() {
        val s = Scenes.cover(density = 2.625f)
        val k = s.byId["r1c4"]!!
        val x = s.mmX(k.cx)
        val y = s.mmY(k.cy)
        assertTrue("$x $y", x in 30.0..45.0 && y in 20.0..45.0)
    }

    @Test fun theArcAlwaysHasFiveDifferentTools() {
        for (stored in listOf("", "clip", "clip,clip,clip", "nonsense,emoji", "voice,edit,layout,settings,switch", "a,b,c,d,e,f")) {
            val t = Tool.arc(stored)
            assertEquals(stored, 5, t.toSet().size)
        }
        assertEquals(listOf(Tool.VOICE, Tool.EDIT, Tool.LAYOUT, Tool.SETTINGS, Tool.SWITCH), Tool.arc("voice,edit,layout,settings,switch"))
    }
}
