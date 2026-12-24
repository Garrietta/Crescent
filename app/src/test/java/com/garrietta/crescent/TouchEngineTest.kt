package com.garrietta.crescent

import com.garrietta.crescent.keyboard.KeyKind
import com.garrietta.crescent.keyboard.KeyScene
import com.garrietta.crescent.keyboard.SceneKey
import com.garrietta.crescent.keyboard.Touch
import com.garrietta.crescent.keyboard.TouchEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every gesture, on the real folded layout at 1 px = 1 dp, with a clock the test moves. */
class TouchEngineTest {

    private class Clock : TouchEngine.Timers {
        var now = 0L
        private val due = ArrayList<Pair<Long, Runnable>>()
        override fun after(ms: Long, task: Runnable) { due.add(Pair(now + ms, task)) }
        override fun cancel(task: Runnable) { due.removeAll { it.second === task } }
        fun pass(ms: Long) {
            val end = now + ms
            while (true) {
                val next = due.filter { it.first <= end }.minByOrNull { it.first } ?: break
                due.remove(next)
                now = next.first
                next.second.run()
            }
            now = end
        }
    }

    private inner class Bench(val scene: KeyScene = Scenes.cover()) : TouchEngine.Host {
        val log = ArrayList<String>()
        val clock = Clock()
        val e = TouchEngine(this, clock, 1f).also { it.width = scene.width.toFloat() }
        override fun keyFor(x: Float, y: Float) = scene.literal(x, y, 26f)
        override fun keyAt(x: Float, y: Float) = scene.literal(x, y, 26f)
        override val swipeAllowed = true
        override fun onPress(key: SceneKey) {}
        override fun onTap(key: SceneKey, touch: Touch) { log.add(name(key)) }
        override fun onAlternate(key: SceneKey, text: String, touch: Touch) { log.add("alt:$text") }
        override fun onDelete(touch: Touch, repeat: Int) { log.add("del$repeat") }
        override fun onDeleteSlide(words: Int, done: Boolean) { log.add("words$words" + if (done) "!" else "") }
        override fun onCursor(dx: Int, dy: Int) { log.add("cur$dx,$dy") }
        override fun onCursorEnd() { log.add("curEnd") }
        override fun onSwipe(path: FloatArray) { log.add("swipe") }
        override fun onPeek(from: SceneKey) { log.add("peek") }
        override fun onPeekEnd(from: SceneKey, picked: SceneKey?, touch: Touch) { log.add("peeked:" + (picked?.let { name(it) } ?: "-")) }
        override fun onArcOpened() { log.add("arc") }
        override fun onArcMoved() {}
        override fun onTool(index: Int) { log.add("tool$index") }
        override fun changed() {}

        private fun name(k: SceneKey) = when (k.cap.kind) { KeyKind.CHAR -> k.cap.label; KeyKind.SPACE -> "_"; else -> k.cap.kind.name.lowercase() }
        fun at(s: String): SceneKey = scene.keys.first { name(it) == s }
        fun down(id: Int, s: String): SceneKey { val k = at(s); e.down(id, Touch(k.cx, k.cy, 0f, clock.now)); return k }
        fun slide(id: Int, x0: Float, y0: Float, x1: Float, y1: Float, steps: Int = 20) {
            for (i in 1..steps) e.move(id, x0 + (x1 - x0) * i / steps, y0 + (y1 - y0) * i / steps)
        }
        fun up(id: Int) { val f = e.find(id) ?: return; e.up(id, f.x, f.y) }
        fun tap(s: String, ms: Long = 60) { down(1, s); clock.pass(ms); up(1) }
        val said get() = log.joinToString(" ")
    }

    @Test fun tapsAreTaps() {
        val b = Bench()
        for (c in listOf("h", "i", "_", "enter", "shift")) b.tap(c)
        assertEquals("h i _ enter shift", b.said)
    }

    @Test fun rollingFromOneThumbToTheOtherKeepsTheOrder() {
        val b = Bench()
        b.down(1, "t")
        b.down(2, "h")
        b.up(1)
        b.down(3, "e")
        b.up(2)
        b.up(3)
        assertEquals("t h e", b.said)
    }

    @Test fun aSpaceStillDownWhenTheNextLetterLandsComesFirst() {
        val b = Bench()
        b.down(1, "_")
        b.clock.pass(90)
        b.down(2, "a")
        b.clock.pass(220) // held past the arc's time: it must not open under a typing thumb
        b.up(1)
        b.up(2)
        assertEquals("_ a", b.said)
        assertNull(b.e.arc)
    }

    @Test fun holdingSpaceOpensTheArcAndEveryToolCanBeReached() {
        for (i in 0 until 5) {
            val b = Bench()
            val k = b.down(1, "_")
            b.clock.pass(300)
            val a = b.e.arc!!
            val an = Math.toRadians(a.angle(i).toDouble())
            b.slide(1, k.cx, k.cy, k.cx + (Math.sin(an) * 92).toFloat(), k.cy - (Math.cos(an) * 92).toFloat())
            b.up(1)
            assertEquals("arc tool$i", b.said)
        }
    }

    @Test fun aFlickUpFromSpaceIsVoiceWithoutWaiting() {
        val b = Bench()
        val k = b.down(1, "_")
        b.slide(1, k.cx, k.cy, k.cx + 6, k.cy - 80, 5)
        b.up(1)
        assertEquals("arc tool2", b.said)
        assertEquals("no time passed", 0L, b.clock.now)
    }

    @Test fun lettingGoInTheMiddleOfTheArcIsStillASpace() {
        val b = Bench()
        val k = b.down(1, "_")
        b.clock.pass(300)
        b.slide(1, k.cx, k.cy, k.cx + 60, k.cy - 70)
        b.slide(1, k.cx + 60, k.cy - 70, k.cx + 4, k.cy - 6)
        b.up(1)
        assertEquals("arc _", b.said)
    }

    @Test fun nearAnEdgeTheArcLeansSoEveryToolStaysOnScreen() {
        for (mode in listOf(com.garrietta.crescent.layout.Mode.ONE_LEFT, com.garrietta.crescent.layout.Mode.ONE_RIGHT)) {
            val b = Bench(Scenes.cover(mode))
            val k = b.at("_")
            for (x in listOf(k.cx - k.hw + 4, k.cx, k.cx + k.hw - 4)) {
                b.e.down(1, Touch(x, k.cy, 0f, 0))
                b.clock.pass(300)
                val a = b.e.arc!!
                for (i in 0 until 5) {
                    val an = Math.toRadians(a.angle(i).toDouble())
                    val tx = a.x + Math.sin(an) * 92
                    assertTrue("$mode tool $i at $tx from $x", tx > 20 && tx < b.scene.width - 20)
                }
                b.e.cancelAll()
            }
        }
    }

    @Test fun slidingOnSpaceMovesTheCursorAStepAtATime() {
        val b = Bench()
        val k = b.down(1, "_")
        b.slide(1, k.cx, k.cy, k.cx - 62, k.cy, 62)
        b.up(1)
        val dx = b.log.filter { it.startsWith("cur") && it != "curEnd" }.sumOf { it.substring(3).substringBefore(',').toInt() }
        assertTrue(b.said, dx in -4..-3)
        assertEquals("curEnd", b.log.last())
    }

    @Test fun aCarelessSpaceIsStillASpace() {
        val b = Bench()
        val k = b.down(1, "_")
        b.slide(1, k.cx, k.cy, k.cx + 25, k.cy + 2)
        b.up(1)
        assertEquals("the cursor never moved, so it was a space", "_", b.log.last())
    }

    @Test fun deleteWorksOnTouchAndRepeatsWhileHeld() {
        val b = Bench()
        b.down(1, "delete")
        assertEquals("del0", b.said)
        b.clock.pass(399)
        assertEquals("del0", b.said)
        b.clock.pass(200)
        b.up(1)
        val n = b.log.size
        assertTrue(b.said, n in 4..6)
        b.clock.pass(1000)
        assertEquals("stops when let go", n, b.log.size)
    }

    @Test fun slidingLeftFromDeletePicksWordsAndSlidingBackLetsThemGo() {
        val b = Bench()
        val k = b.down(1, "delete")
        b.slide(1, k.cx, k.cy, k.cx - 90, k.cy, 90)
        assertEquals("words3", b.log.last())
        b.slide(1, k.cx - 90, k.cy, k.cx - 4, k.cy, 86)
        b.up(1)
        assertEquals("words0!", b.log.last())
        b.clock.pass(2000)
        assertEquals("and it doesn't repeat", "words0!", b.log.last())
    }

    @Test fun holdingALetterOffersAccentsPickedBySliding() {
        val b = Bench()
        val k = b.down(1, "e")
        b.clock.pass(340)
        val a = b.e.find(1)!!.alts!!
        assertEquals("the first one is what the key's corner shows", "3", a.items[a.index])
        b.e.move(1, a.left + a.cellW * 1.5f, k.cy)
        b.up(1)
        assertEquals("alt:é", b.said)
        assertTrue("on the screen", a.left >= 0 && a.left + a.width <= b.scene.width)
    }

    @Test fun pullingALetterDownTypesItsSecondCharacter() {
        val b = Bench()
        val k = b.down(1, "t")
        b.slide(1, k.cx, k.cy, k.cx + 2, k.cy + k.hh * 1.2f)
        b.up(1)
        assertEquals("alt:5", b.said)
    }

    @Test fun drawingThroughLettersIsASwipe() {
        val b = Bench()
        val h = b.down(1, "h")
        val e = b.at("e")
        b.slide(1, h.cx, h.cy, e.cx, e.cy, 30)
        b.up(1)
        assertEquals("swipe", b.said)
    }

    @Test fun aSmudgeOnOneKeyIsNotASwipe() {
        val b = Bench()
        val h = b.down(1, "h")
        b.slide(1, h.cx, h.cy, h.cx + h.hw * 0.7f, h.cy - 5)
        b.up(1)
        assertEquals("h", b.said)
    }

    @Test fun slidingFromShiftOr123PicksOneKey() {
        val b = Bench()
        val s = b.down(1, "shift")
        val g = b.at("g")
        b.slide(1, s.cx, s.cy, g.cx, g.cy, 30)
        b.up(1)
        assertEquals("peek peeked:g", b.said)
        val c = Bench()
        val n = c.down(1, "symbols")
        val r = c.at("r")
        c.slide(1, n.cx, n.cy, r.cx, r.cy, 30)
        c.up(1)
        assertEquals("peek peeked:r", c.said)
    }

    @Test fun cancellingLeavesNothingBehind() {
        val b = Bench()
        val k = b.down(1, "_")
        b.slide(1, k.cx, k.cy, k.cx - 60, k.cy)
        b.down(2, "a")
        b.e.cancelAll()
        assertEquals(0, b.e.fingers.size)
        assertNull(b.e.arc)
        b.clock.pass(5000)
        assertTrue(b.said, b.log.none { it == "a" || it == "arc" })
    }
}
