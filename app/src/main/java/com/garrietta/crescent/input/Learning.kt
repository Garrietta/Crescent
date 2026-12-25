package com.garrietta.crescent.input

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.garrietta.crescent.TrainingBus
import com.garrietta.crescent.core.WordLearner
import com.garrietta.crescent.keyboard.KeyKind
import com.garrietta.crescent.keyboard.KeyScene
import com.garrietta.crescent.keyboard.Pages
import com.garrietta.crescent.keyboard.SceneKey
import com.garrietta.crescent.keyboard.Touch
import com.garrietta.crescent.layout.LayoutEngine
import com.garrietta.crescent.layout.Placed
import com.garrietta.crescent.suggest.TapTrail

/**
 * Teaches the layout from everyday typing: which key each tap was meant for (known once its word
 * is finished), and what the phone did in the hand at that moment.
 *
 * Each step runs a moment after the event it is about, so the phone's motion after a tap is in the
 * sensors by then; everything goes through [later], so events stay in order.
 */
class Learning(private val sensors: MotionSensor, private val engine: () -> LayoutEngine?, private val aimed: (Map<String, DoubleArray>) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val learner = WordLearner()

    /** Letters of the word being typed and where each was tapped, mm; kept in step with the text. */
    private val letters = StringBuilder()
    private var xs = DoubleArray(24)
    private var ys = DoubleArray(24)
    /** The layout [letters] were tapped on, and the one the taps the learner holds back were made on. */
    private var typedOn: LayoutEngine? = null
    private var heldFor: LayoutEngine? = null

    private fun later(step: () -> Unit) {
        main.postDelayed({ try { step() } catch (_: Exception) { } }, DELAY_MS)
    }

    /** A key was typed. In a password or private field that teaches nothing, not even how the key was hit. */
    fun tap(scene: KeyScene, key: SceneKey, touch: Touch, typed: Char, letter: Boolean, field: Field) {
        sensors.wake()
        val e = engine()
        if (e !== typedOn) {
            clear()
            typedOn = e
        }
        val x = scene.mmX(touch.x)
        val y = scene.mmY(touch.y)
        if (letter && !field.password) push(typed, x, y) else clear() // where a word was tapped, for correcting it; gone with the word
        if (field.secret && !field.training) return
        if (e == null || !scene.board.fitted || key.row < 0) return // grids and the number row aren't fitted
        val at = SystemClock.elapsedRealtimeNanos() - (SystemClock.uptimeMillis() - touch.time) * 1_000_000L
        val inTest = field.training && TrainingBus.listener != null
        later {
            if (heldFor !== e) {
                // the last word was typed on another layout: it teaches that one, never this one
                learner.breakWord()
                learn(learner.flush())
                heldFor = e
            }
            val strain = sensors.strainAt(at)
            val right = e.observe(key.id, x, y, touch.orientation.toDouble(), touch.time)
            when {
                inTest -> TrainingBus.post(TrainingBus.Event(TrainingBus.CHAR, key.id, typed, x, y, strain, right, touch.time, e.mode))
                letter -> learn(learner.letter(WordLearner.Tap(key.id, typed, x, y, strain, right, touch.time)))
                else -> e.learnKey(key.id, x, y, right, strain)
            }
        }
    }

    fun deletedLetter(scene: KeyScene?, touch: Touch?, time: Long, field: Field) {
        if (letters.isNotEmpty()) letters.setLength(letters.length - 1)
        if (field.training && TrainingBus.listener != null) {
            // where delete was pressed, so the test can tell an accident from a correction
            val x = if (scene != null && touch != null) scene.mmX(touch.x) else Double.NaN
            val y = if (scene != null && touch != null) scene.mmY(touch.y) else Double.NaN
            val mode = engine()?.mode
            later { TrainingBus.post(TrainingBus.Event(TrainingBus.DELETE, "r2c8", '\b', x, y, 0.0, 0.5, time, mode)) }
        } else later { learner.delete(time) }
    }

    fun broken() {
        clear()
        later { learner.breakWord() }
    }

    fun reverted() {
        clear()
        later { learner.revert() }
    }

    fun word(typed: String, result: String, known: Boolean) {
        clear()
        later { learner.commit(typed, result, known) }
    }

    /** The keyboard is closing: what is still pending is learned as it stands. */
    fun close(then: () -> Unit) {
        clear()
        later {
            learner.breakWord()
            learn(learner.flush())
            then()
        }
    }

    private fun learn(samples: List<WordLearner.Sample>) {
        val e = heldFor ?: return
        if (samples.isEmpty()) return
        e.learnWords(samples)
        if (e !== engine()) return
        val models = HashMap<String, DoubleArray>()
        for (s in samples) for (slot in listOf(s.tap.slot, e.slotForChar(s.intended, s.tap.x))) {
            if (slot != null && slot !in models) models[slot] = e.touchModelMm(slot)
        }
        aimsFor = null
        aimed(models)
    }

    private fun push(c: Char, x: Double, y: Double) {
        val n = letters.length
        if (n >= xs.size) {
            xs = xs.copyOf(n * 2)
            ys = ys.copyOf(n * 2)
        }
        xs[n] = x
        ys[n] = y
        letters.append(c.lowercaseChar())
    }

    private fun clear() = letters.setLength(0)

    /** Where the letters of [word] were tapped, if every one of them was typed key by key just now. */
    fun trail(word: String): TapTrail? {
        val e = engine() ?: return null
        val n = word.length
        if (n == 0 || n != letters.length || !letters.contentEquals(word.lowercase())) return null
        return TapTrail(xs.copyOf(n), ys.copyOf(n), aims(e), e.pitchX, e.pitchY)
    }

    private var aimsFor: Array<Placed>? = null
    private var aims: Map<Char, List<DoubleArray>> = emptyMap()

    /** Where taps for each letter land, mm; worked out again when the layout or what was learned changes. */
    private fun aims(e: LayoutEngine): Map<Char, List<DoubleArray>> {
        if (aimsFor === e.layout) return aims
        val keys = HashMap<Char, MutableList<DoubleArray>>()
        for (q in e.layout) {
            val cap = Pages.letters[q.slot] ?: continue
            if (cap.kind != KeyKind.CHAR || !cap.isLetter) continue
            val aim = e.touchModelMm(q.slot)
            keys.getOrPut(cap.label[0]) { ArrayList(1) }.add(doubleArrayOf(q.x + aim[0], q.y + aim[1]))
        }
        aimsFor = e.layout
        aims = keys
        return keys
    }

    private companion object {
        const val DELAY_MS = 130L
    }
}
