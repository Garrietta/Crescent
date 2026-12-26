package com.garrietta.crescent

import com.garrietta.crescent.core.Convex
import com.garrietta.crescent.keyboard.Board
import com.garrietta.crescent.keyboard.KeyKind
import com.garrietta.crescent.keyboard.KeyScene
import com.garrietta.crescent.keyboard.SceneKey
import com.garrietta.crescent.keyboard.Tool
import com.garrietta.crescent.layout.Mode
import com.garrietta.crescent.layout.Placed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/** What is drawn and touched, for every board in every layout on both screens. */
class SceneBuilderTest {

    private fun all(density: Float = 2.625f): List<Pair<String, KeyScene>> {
        val out = ArrayList<Pair<String, KeyScene>>()
        for (even in listOf(true, false)) for (b in Board.entries) for (row in if (b == Board.LETTERS) listOf(false, true) else listOf(false)) {
            for (m in listOf(Mode.FULL, Mode.ONE_LEFT, Mode.ONE_RIGHT)) out.add(Pair("cover $m $b $row $even", Scenes.cover(m, b, row, density, even)))
            for (m in Mode.entries) out.add(Pair("main $m $b $row $even", Scenes.main(m, b, row, density, even)))
        }
        return out
    }

    /** Points all along the edge of a stone. */
    private fun edge(k: SceneKey, per: Int = 4): List<Pair<Double, Double>> {
        val v = k.edge
        val out = ArrayList<Pair<Double, Double>>()
        var x = v[0].toDouble()
        var y = v[1].toDouble()
        for (i in 2 until v.size step 6) {
            for (j in 1..per) {
                val t = j / per.toDouble()
                val m = 1 - t
                fun at(p: Double, o: Int) = m * m * m * p + 3 * m * m * t * v[i + o] + 3 * m * t * t * v[i + 2 + o] + t * t * t * v[i + 4 + o]
                out.add(k.cx + at(x, 0) to k.cy + at(y, 1))
            }
            x = v[i + 4].toDouble()
            y = v[i + 5].toDouble()
        }
        return out
    }

    @Test fun everyKeyIsWholeOnScreenAndUnderTheWordLine() {
        for ((name, s) in all()) for (k in s.keys) {
            val e = edge(k)
            assertTrue("$name ${k.id} left ${e.minOf { it.first }}", e.minOf { it.first } >= 1)
            assertTrue("$name ${k.id} right ${e.maxOf { it.first }} of ${s.width}", e.maxOf { it.first } <= s.width - 1)
            assertTrue("$name ${k.id} bottom", e.maxOf { it.second } < s.height - 20)
            assertTrue("$name ${k.id} top ${e.minOf { it.second }} under ${s.keysTop}", e.minOf { it.second } >= s.keysTop - 1)
            assertTrue("$name line above keys", s.lineTop + 46 * 2.625f <= s.keysTop + 0.5f)
        }
    }

    @Test fun stonesNeverTouch() {
        for ((name, s) in all()) {
            val edges = s.keys.associateWith { edge(it) }
            for (a in s.keys) for (b in s.keys) {
                if (a === b || a.stone.left > b.stone.right + 9 || b.stone.left > a.stone.right + 9 || a.stone.top > b.stone.bottom + 9 || b.stone.top > a.stone.bottom + 9) continue
                // straight out from its flat sides it can only be nearer than it is, never further
                if (edges.getValue(a).all { (x, y) -> b.outside(x.toFloat(), y.toFloat()) >= 1.9f * 2.625f }) continue
                val gap = edges.getValue(a).minOf { (x, y) -> edges.getValue(b).minOf { (u, v) -> hypot(x - u, y - v) } } / 2.625
                assertTrue("$name ${a.id} and ${b.id} are $gap dp apart", gap >= 1.9)
            }
        }
    }

    /** Android has its smoothest edges for shapes without a hollow side only. All stones are to be such, on every board. */
    @Test fun noStoneHasAHollowSide() {
        for ((name, s) in all()) for (k in s.keys) assertTrue("$name ${k.id}", Convex.`is`(k.edge) && Convex.`is`(k.body))
    }

    @Test fun theMiddleOfEveryStoneTypesThatKey() {
        for ((name, s) in all()) for (k in s.keys) for ((u, v) in listOf(0f to 0f, 0.45f to 0.45f, -0.45f to 0.45f, 0.45f to -0.45f, -0.45f to -0.45f))
            assertEquals("$name at $u,$v", k.id, s.meant(k.cx + u * k.hw, k.cy + v * k.hh, 70f, emptyMap(), null)?.id)
    }

    /** The folded keyboard with its rows bent up at both ends, as thumbs that sit low have it. */
    private fun smile(numberRow: Boolean = false, density: Float = 2.625f) = Scenes.cover(Mode.FULL, Board.LETTERS, numberRow, density, shape = { q ->
        val x = q.x - 475.4 / 160 * 25.4 / 2
        Placed(q.slot, q.x * 0.95 + 0.05 * 475.4 / 160 * 25.4 / 2, q.y + 0.0016 * x * x, q.rot + 0.0032 * x, q.w, q.h, q.cluster, q.row, q.gx)
    })

    /** The height of a stone's edge over or under [x], px. */
    private fun edgeAt(k: SceneKey, x: Double, top: Boolean): Double {
        val e = edge(k, 12).filter { (it.second < k.cy) == top }.sortedBy { it.first }
        val i = e.indexOfFirst { it.first >= x }
        val (x0, y0) = e[i - 1]
        val (x1, y1) = e[i]
        return y0 + (y1 - y0) * (x - x0) / (x1 - x0)
    }

    @Test fun theSpaceBarBendsWithItsRow() {
        val s = smile()
        val space = s.keys.first { it.cap.kind == KeyKind.SPACE }
        assertTrue("its ends stand up", edgeAt(space, space.cx - 0.75 * space.hw, true) < edgeAt(space, space.cx.toDouble(), true) - 2)
        // the room between it and the letters over it is the same at its ends as at its middle
        val gaps = s.keys.filter { it.row == 2 && it.cap.isLetter && Math.abs(it.cx - space.cx) < space.hw - it.hw / 2 }.map { edgeAt(space, it.cx.toDouble(), true) - edgeAt(it, it.cx.toDouble(), false) }
        assertEquals(4, gaps.size)
        assertTrue("the room above it is even: $gaps", gaps.max() - gaps.min() < 0.8 * 2.625)
    }

    @Test fun digitsStandOverTheirLettersWithTheSameRoomBetween() {
        val s = smile(numberRow = true)
        val digits = s.keys.filter { it.row == -1 }.sortedBy { it.cx }
        val letters = s.keys.filter { it.row == 0 }.sortedBy { it.cx }
        assertEquals(10, digits.size)
        for ((n, l) in digits.zip(letters)) assertEquals("${n.cap.label} is right over ${l.cap.label}", l.cx, n.cx, 0.2f * l.hw)
        val room = digits.zip(letters).map { (n, l) -> edgeAt(l, l.cx.toDouble(), true) - edgeAt(n, l.cx.toDouble(), false) }
        assertTrue("the same room between any two: $room", room.max() - room.min() < 2.625)
    }

    /** "The keys can disform even more to sort of follow a consistent row": whatever each key had of its own. */
    @Test fun aRowIsOneLineHoweverUnevenTheFit() {
        val r = java.util.Random(12)
        for (m in listOf(Mode.FULL, Mode.ONE_LEFT)) repeat(8) {
            val s = Scenes.cover(m, density = 2.625f, shape = { q ->
                Placed(q.slot, q.x + r.nextGaussian() * 0.5, q.y + (r.nextGaussian() * 0.6).coerceIn(-1.0, 1.0), q.rot + r.nextGaussian() * 0.08, q.w * (0.85 + 0.3 * r.nextDouble()), q.h * (0.9 + 0.2 * r.nextDouble()), q.cluster, q.row, q.gx)
            })
            for (row in 0..2) {
                val keys = s.keys.filter { it.row == row && it.cap.isLetter }.sortedBy { it.cx }
                // on one gentle curve each is where the ones beside it say: exactly the letters, and nearly so the tops and bottoms, which also settle between their neighbours
                for ((most, what) in listOf<Pair<Double, (SceneKey) -> Double>>(1.2 to { it.cy.toDouble() }, 4.5 to { edgeAt(it, it.cx.toDouble(), true) }, 4.5 to { edgeAt(it, it.cx.toDouble(), false) })) {
                    val y = keys.map(what)
                    val step = (1 until y.size - 1).maxOf { Math.abs(y[it] - (y[it - 1] + (y[it + 1] - y[it - 1]) * (keys[it].cx - keys[it - 1].cx) / (keys[it + 1].cx - keys[it - 1].cx))) } / 2.625
                    assertTrue("$m row $row: a step of $step dp, no more than $most", step < most)
                }
            }
            // and no two letters have the same shape
            val wide = s.keys.filter { it.cap.isLetter }.map { it.stone.right - it.stone.left }
            assertTrue("widths differ: ${wide.min()} to ${wide.max()}", wide.max() > 1.2 * wide.min())
        }
    }

    /**
     * What can't be seen has to be felt: where keys keep to one line, a touch goes to the key whose
     * taps land there. It may take the rim of the stone beside it, but never its middle.
     */
    @Test fun touchAreasGoWhereTheTapsLand() {
        // somebody who hits every key 1.8 mm to the right of its middle
        val s = Scenes.cover(density = 2.625f, even = true, lean = { 1.8 to 0.0 })
        val f = s.keys.first { it.id == "r1c3" }
        val g = s.keys.first { it.id == "r1c4" }
        fun hit(k: SceneKey, u: Float) = s.literal(k.cx + u * k.hw, k.cy, 70f)?.id
        assertEquals("the near rim of G is where F is tapped", f.id, hit(g, -0.85f))
        assertEquals("the middle of G is G", g.id, hit(g, -0.5f))
        assertEquals("the middle of F is F", f.id, hit(f, -0.5f))
        // and wherever somebody's taps may land, what is plainly hit is typed
        val r = java.util.Random(3)
        for (m in listOf(Mode.FULL, Mode.ONE_LEFT)) repeat(12) {
            val any = Scenes.cover(m, density = 2.625f, numberRow = true, even = true, lean = { q -> (r.nextDouble() - 0.5) * q.w.coerceAtMost(7.0) to (r.nextDouble() - 0.5) * q.h })
            for (k in any.keys) for ((u, v) in listOf(0f to 0f, 0.5f to 0f, -0.5f to 0f, 0f to 0.5f, 0f to -0.5f))
                assertEquals("$m ${k.id} at $u, $v", k.id, any.literal(k.cx + u * k.hw, k.cy + v * k.hh, 70f)?.id)
        }
    }

    @Test fun theLightComesFromTheThumbThatTypesTheKey() {
        val s = Scenes.main()
        for (k in s.keys) {
            assertEquals(1f, hypot(k.lightX, k.lightY), 1e-3f)
            assertTrue("${k.id}: the thumbs come from below", k.lightY > 0)
            assertTrue("${k.id}: and from its own side", if (k.cluster == 0) k.lightX < 0.05 else k.lightX > -0.05)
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
