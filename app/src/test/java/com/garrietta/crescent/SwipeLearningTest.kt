package com.garrietta.crescent

import com.garrietta.crescent.core.SwipeDecoder
import com.garrietta.crescent.core.SwipeMemory
import com.garrietta.crescent.core.WordDict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Personal swipe learning: SwipeMemory and the memory-aware SwipeDecoder (pure JVM). */
class SwipeLearningTest {

    /** QWERTY key centres, one key width = 1. */
    private val keys: Map<Char, FloatArray> = HashMap<Char, FloatArray>().apply {
        "qwertyuiop".forEachIndexed { i, c -> put(c, floatArrayOf(i.toFloat(), 0f)) }
        "asdfghjkl".forEachIndexed { i, c -> put(c, floatArrayOf(0.5f + i, 1f)) }
        "zxcvbnm".forEachIndexed { i, c -> put(c, floatArrayOf(1.5f + i, 2f)) }
    }

    private val dict: WordDict = WordDict.parse(
        listOf(
            "bell" to 450, "fir" to 380, "for" to 700, "hell" to 470, "hello" to 520, "help" to 560,
            "jello" to 300, "the" to 760, "there" to 640, "three" to 600, "tree" to 480,
        ).sortedBy { it.first }.joinToString("\n") { "${it.first}\t${it.second}" }
    )
    private val decoder = SwipeDecoder(dict)

    /** The word's key-to-key path, densely sampled, shifted by (dx, dy) key widths, with a little noise. */
    private fun path(word: String, dx: Float = 0f, dy: Float = 0f, noise: Float = 0f, seed: Long = 1): FloatArray {
        val r = Random(seed)
        val pts = ArrayList<Float>()
        var prev: FloatArray? = null
        for (c in word) {
            val k = keys.getValue(c)
            val p = prev
            if (p != null) {
                for (s in 1..8) {
                    val t = s / 8f
                    pts.add(p[0] + (k[0] - p[0]) * t + dx + (r.nextGaussian() * noise).toFloat())
                    pts.add(p[1] + (k[1] - p[1]) * t + dy + (r.nextGaussian() * noise).toFloat())
                }
            } else {
                pts.add(k[0] + dx)
                pts.add(k[1] + dy)
            }
            prev = k
        }
        return pts.toFloatArray()
    }

    private fun decode(p: FloatArray, mem: SwipeMemory? = null) = decoder.decode(p, keys, 1f, 4, mem)

    @Test
    fun emptyMemoryDecodesExactlyLikeNoMemory() {
        val empty = SwipeMemory()
        for (w in listOf("hello", "there", "three", "help", "for")) {
            for (seed in 1L..3L) {
                val p = path(w, noise = 0.12f, seed = seed)
                assertEquals("$w seed $seed", decoder.decode(p, keys, 1f, 4), decode(p, empty))
            }
        }
    }

    @Test
    fun pickingAnotherSuggestionTeachesThatSwipe() {
        val mem = SwipeMemory()
        val p = path("for")
        assertEquals("for", decode(p).first())
        // the person meant "fir" and picked it from the row
        assertTrue(mem.learn("fir", p, keys, 1f, "for", true, 1L))
        assertEquals("fir", decode(p, mem).first())
        assertEquals(1, mem.lostTo("for", "fir"))
        // a fresh swipe drawn the same way goes to "fir" too
        assertEquals("fir", decode(path("for", noise = 0.05f, seed = 7), mem).first())
    }

    @Test
    fun aConsistentPersonalHabitIsLearned() {
        // this person always swipes "hello" more than a key low: the plain decoder can't find it
        val habit = { seed: Long -> path("hello", dx = 0.1f, dy = 1.2f, noise = 0.06f, seed = seed) }
        assertNotEquals("hello", decode(habit(1)).firstOrNull())
        val mem = SwipeMemory()
        // deleted and retyped twice
        assertTrue(mem.learn("hello", habit(2), keys, 1f, decode(habit(2)).firstOrNull(), true, 2L))
        assertTrue(mem.learn("hello", habit(3), keys, 1f, null, true, 3L))
        assertEquals(1, mem.templateWords())
        // the third time it just works
        assertEquals("hello", decode(habit(4), mem).first())
        // and the ordinary way of swiping still works
        assertEquals("hello", decode(path("hello", noise = 0.05f, seed = 9), mem).first())
    }

    @Test
    fun aWordOutsideTheDictionaryBecomesSwipeable() {
        val mem = SwipeMemory()
        val p = path("garrietta", noise = 0.04f, seed = 3)
        assertFalse(decode(p).contains("garrietta"))
        assertTrue(mem.learn("Garrietta", p, keys, 1f, decode(p).firstOrNull(), true, 1L))
        assertEquals("garrietta", decode(path("garrietta", noise = 0.05f, seed = 11), mem).first())
    }

    @Test
    fun aChangeOfMindIsNotLearnedAsAHabit() {
        val mem = SwipeMemory()
        // swiped "hello", deleted it, then typed a completely different word
        assertFalse(mem.learn("tree", path("hello"), keys, 1f, "hello", true, 1L))
        assertEquals(0, mem.templateWords())
    }

    @Test
    fun acceptedSwipesMergeIntoOneTemplate() {
        val mem = SwipeMemory()
        for (s in 1L..6L) mem.learn("there", path("there", noise = 0.05f, seed = s), keys, 1f, null, false, s)
        assertEquals(1, mem.templateWords())
        assertTrue(mem.familiarity("there") < 0)
        assertEquals("there", decode(path("there", noise = 0.08f, seed = 20), mem).first())
    }

    @Test
    fun saveAndLoadKeepEverything() {
        val mem = SwipeMemory()
        mem.learn("fir", path("for"), keys, 1f, "for", true, 1L)
        mem.learn("hello", path("hello", dy = 1.2f), keys, 1f, null, true, 2L)
        mem.learn("garrietta", path("garrietta"), keys, 1f, null, true, 3L)
        val back = SwipeMemory.load(mem.save())
        assertEquals(mem.size(), back.size())
        assertEquals(mem.templateWords(), back.templateWords())
        assertEquals(1, back.lostTo("for", "fir"))
        for (p in listOf(path("for"), path("hello", dy = 1.2f, noise = 0.05f, seed = 4), path("garrietta", noise = 0.05f, seed = 5))) {
            assertEquals(decode(p, mem), decode(p, back))
        }
        // garbage never breaks loading
        assertEquals(0, SwipeMemory.load("swipememory\t1\nbad\tline\n\u0000").size())
    }

    @Test
    fun oldWordsAreForgottenFirst() {
        val mem = SwipeMemory()
        val r = Random(5)
        val letters = "qwertyuiopasdfghjklzxcvbnm"
        var t = 0L
        var first = ""
        while (mem.size() < SwipeMemory.MAX_WORDS) {
            val w = (0 until 6).map { letters[r.nextInt(letters.length)] }.joinToString("")
            if (mem.learn(w, path(w), keys, 1f, null, false, ++t) && first.isEmpty()) first = w
        }
        mem.learn("hello", path("hello"), keys, 1f, null, false, ++t)
        assertEquals(SwipeMemory.MAX_WORDS, mem.size())
        assertFalse(mem.knows(first))
        assertTrue(mem.knows("hello"))
    }
}
