package com.garrietta.crescent.input

import com.garrietta.crescent.core.Emails
import com.garrietta.crescent.core.ShiftKey
import com.garrietta.crescent.suggest.Fix
import com.garrietta.crescent.suggest.Suggestion

/** A swipe's path with the keys it was drawn over, kept until it is known what it meant. */
class SwipeTrace(val path: FloatArray, val keys: Map<Char, FloatArray>, val keyWidth: Float, val layoutClass: String)

/**
 * What each key does to the text: capitals, spaces, autocorrect and taking it back, swiped words,
 * picked suggestions. Knows nothing of Android; it edits through a [TextPort] and tells a
 * [Listener] what happened, so all of it is tested on a plain string.
 */
class Typist(private val port: TextPort, private val rules: Rules, private val words: Words, private val listener: Listener) {

    interface Rules {
        val autocorrect: Boolean
        val autoCap: Boolean
        val doubleSpacePeriod: Boolean
        /** The field takes dictionary words / wants capitals / is a password or the typing test. */
        val wordField: Boolean
        val capField: Boolean
        val plainField: Boolean
    }

    interface Words {
        /** The correction for a finished word, given the text before it; null to leave it. */
        fun fix(word: String, before: String): Fix?
        fun known(word: String): Boolean
        /** Words this person added, or put back after a correction. */
        fun mine(word: String): Boolean
        fun keep(word: String)
    }

    interface Listener {
        fun onShift()
        /** The text changed by our own hand. */
        fun onEdited()
        /** A word is finished: what was typed, what stands there now, and the text before it. */
        fun onWord(typed: String, result: String, before: String)
        /** The letters typed so far can't be followed one by one any more. */
        fun onBreak()
        fun onLetterDeleted(time: Long)
        fun onReverted()
        fun onSwipeOutcome(outcome: SwipeOutcome)
        /** Teach the swipe memory that this path means [word] and not [rejected]. */
        fun onSwipeMeant(trace: SwipeTrace, word: String, rejected: String?, strong: Boolean)
    }

    enum class SwipeOutcome { KEPT, PICKED, REDONE }

    private class Correction(val typed: String, val now: String, val after: String)

    /** A swiped word that was deleted: whatever replaces it is what the swipe meant. */
    private class SwipeFix(val trace: SwipeTrace, val rejected: String, val at: Long)

    /** The last swiped word while the cursor is still right after it. */
    class Swiped internal constructor(
        val word: String,
        val options: List<String>,
        internal val trace: SwipeTrace?,
        internal val offered: String,
        internal val settled: Boolean,
        internal val fixes: List<Any>,
    )

    val shift = ShiftKey()
    var swiped: Swiped? = null; private set
    private var correction: Correction? = null
    private var autoSpace = false
    private var lastSpace = -10_000L
    private var fixes: List<SwipeFix> = emptyList()
    private val leftAlone = HashSet<String>()
    private val unknown = HashMap<String, Int>()
    /** What the last press of delete took, while a slide could still put it back. */
    private var lastDeleted = ""

    fun begin() {
        shift.reset()
        swiped = null
        correction = null
        autoSpace = false
        lastSpace = -10_000L
        lastDeleted = ""
        leftAlone.clear()
        updateShift()
    }

    /** The keyboard is going away: a swiped word still standing was kept. */
    fun end() {
        settleSwipe()
        swiped = null
        correction = null
    }

    // ------------------------------------------------------------------ keys

    /** A character (or a short string like ".com") from a key. */
    fun type(raw: String, now: Long = System.currentTimeMillis()) {
        val t = if (shift.state() != ShiftKey.State.OFF && raw.length == 1) raw.uppercase() else raw
        val c = t.firstOrNull() ?: return
        settleSwipe()
        port.batch {
            if (swiped != null && c.isLetterOrDigit()) port.commit(" ")
            swiped = null
            if (t.length == 1 && !c.isLetterOrDigit() && c != '\'' && c != '-') {
                // the word before it is finished
                finishWord(t, now)
                if (autoSpace && c in ".,!?;:)") {
                    // the space came with a picked word: the mark goes before it
                    if (port.before(1) == " ") port.deleteBefore(1)
                    port.commit(if (c == ')') t else "$t ")
                    autoSpace = c != ')'
                } else {
                    port.commit(t)
                    autoSpace = false
                }
            } else {
                port.commit(t)
                autoSpace = false
                correction = null
            }
        }
        shift.typed()
        edited()
    }

    fun space(at: Long, now: Long = System.currentTimeMillis()) {
        settleSwipe()
        swiped = null
        port.batch {
            val two = port.before(2)
            if (rules.doubleSpacePeriod && !rules.plainField && at - lastSpace < DOUBLE_SPACE_MS && two.length == 2 && two[1] == ' ' &&
                (two[0].isLetterOrDigit() || two[0] in ")\"'”’")) {
                port.deleteBefore(1)
                port.commit(". ")
                lastSpace = -10_000L
                autoSpace = true
                correction = null
            } else if (autoSpace && two.endsWith(" ")) {
                autoSpace = false // the space already came with a picked word
                lastSpace = at
            } else {
                finishWord(" ", now)
                port.commit(" ")
                lastSpace = at
                autoSpace = false
            }
        }
        edited()
    }

    fun enter(now: Long = System.currentTimeMillis()) {
        settleSwipe()
        swiped = null
        autoSpace = false
        port.batch { finishWord("", now) }
        correction = null
        port.enter()
        edited()
    }

    /** Delete, [held] when it is repeating. */
    fun delete(time: Long, held: Boolean, now: Long = System.currentTimeMillis()) {
        if (held) listener.onBreak() else listener.onLetterDeleted(time)
        lastDeleted = ""
        val sw = swiped
        swiped = null
        autoSpace = false
        val fix = correction
        correction = null
        if (!held && sw != null && port.before(sw.word.length) == sw.word) {
            // a swiped word goes as one; whatever replaces it is what the swipe meant
            port.deleteBefore(sw.word.length)
            listener.onSwipeOutcome(SwipeOutcome.REDONE)
            if (sw.trace != null) {
                @Suppress("UNCHECKED_CAST")
                fixes = ((sw.fixes as List<SwipeFix>) + SwipeFix(sw.trace, sw.word.lowercase(), now)).takeLast(3)
            }
            listener.onBreak()
            edited()
            return
        }
        if (!held && fix != null) {
            val there = fix.now + fix.after
            if (port.before(there.length) == there && port.confirm(there)) {
                // take the correction back, and leave that word alone from now on
                port.batch {
                    port.deleteBefore(there.length)
                    port.commit(fix.typed)
                }
                listener.onReverted()
                leftAlone.add(fix.typed.lowercase())
                words.keep(fix.typed)
                edited()
                return
            }
        }
        lastDeleted = port.backspace()
        edited()
    }

    /** The press that started a slide on delete had already taken a character: put it back before counting words. */
    fun undoLastDelete() {
        if (lastDeleted.isNotEmpty()) port.commit(lastDeleted)
        lastDeleted = ""
    }

    /** How many characters the last [n] words before the cursor take, spaces after them included. */
    fun lengthOfWords(n: Int): Int {
        val t = port.before(400)
        var i = t.length
        repeat(n) {
            while (i > 0 && t[i - 1].isWhitespace()) i--
            while (i > 0 && !t[i - 1].isWhitespace()) i--
        }
        return t.length - i
    }

    /** Text from elsewhere: an emoji, a clip, dictation. Nothing is corrected or learned from it. */
    fun insert(text: String, spaced: Boolean = false) {
        if (text.isEmpty()) return
        settleSwipe()
        swiped = null
        val lead = if (!spaced || port.hasSelection) "" else port.before(1).let { b ->
            if (b.isNotEmpty() && !b[0].isWhitespace() && b[0] !in "([{\"'“‘/" && (text[0].isLetterOrDigit() || text[0] in "([{\"'“‘")) " " else ""
        }
        port.commit(lead + text)
        autoSpace = false
        correction = null
        listener.onBreak()
        edited()
    }

    // ------------------------------------------------------------------ swiping

    /** The decoder's answer for a swipe, best first. False when nothing matched. */
    fun swipe(found: List<String>, trace: SwipeTrace?, now: Long = System.currentTimeMillis()): Boolean {
        // another swipe means the one before it was right
        settleSwipe()
        if (found.isEmpty()) return false
        val s = shift.state()
        val options = found.map { w ->
            when {
                s == ShiftKey.State.LOCK -> w.uppercase()
                w == "i" || w.startsWith("i'") || s == ShiftKey.State.ON -> w.replaceFirstChar { it.uppercase() }
                else -> w
            }
        }
        val word = options[0]
        port.batch {
            val b = port.before(1)
            if (b.isNotEmpty() && !b[0].isWhitespace() && b[0] !in "([{\"“'‘/@#-") {
                // finish the word before it, the way a space would
                if (b[0].isLetterOrDigit()) finishWord(" ", now)
                port.commit(" ")
            }
            port.commit(word)
        }
        autoSpace = false
        correction = null
        swiped = Swiped(word, options, trace, word, false, fixes)
        fixes = emptyList()
        listener.onBreak()
        shift.typed()
        edited()
        return true
    }

    /** The swiped word before the cursor was kept: learn it as it stands. */
    private fun settleSwipe() {
        val sw = swiped ?: return
        if (sw.settled || port.before(sw.word.length) != sw.word) return
        meant(sw, sw.word, false)
        listener.onSwipeOutcome(SwipeOutcome.KEPT)
        swiped = Swiped(sw.word, sw.options, sw.trace, sw.offered, true, emptyList())
    }

    /** [word] is what swipe [sw] meant, and what any swipes deleted just before it meant too. */
    private fun meant(sw: Swiped, word: String, strong: Boolean) {
        val lower = word.lowercase()
        val offered = sw.offered.lowercase()
        sw.trace?.let { listener.onSwipeMeant(it, lower, if (lower != offered) offered else null, strong || lower != offered) }
        teachFixes(sw.fixes, lower)
    }

    private fun teachFixes(list: List<Any>, word: String, now: Long = System.currentTimeMillis()) {
        for (f in list) if (f is SwipeFix && now - f.at < SWIPE_FIX_MS) listener.onSwipeMeant(f.trace, word, f.rejected, true)
    }

    /** The cursor went somewhere else: what was swiped is no longer under it. */
    fun cursorMoved() {
        val sw = swiped
        if (sw != null && (port.hasSelection || port.before(sw.word.length) != sw.word)) swiped = null
        if (correction != null && !port.before(80).endsWith(correction!!.now + correction!!.after)) correction = null
        autoSpace = autoSpace && port.before(1) == " "
        updateShift()
    }

    // ------------------------------------------------------------------ suggestions

    fun pick(s: Suggestion, now: Long = System.currentTimeMillis()) {
        when (s.kind) {
            Suggestion.Kind.EMAIL -> {
                // the address replaces what is typed of it
                val token = Emails.token(port.before(80))
                port.batch {
                    port.deleteBefore(token.length)
                    port.commit(s.insert)
                }
                listener.onBreak()
                autoSpace = false
            }
            Suggestion.Kind.NEXT, Suggestion.Kind.PHRASE -> {
                val before = port.before(80)
                port.commit(s.insert + " ")
                listener.onWord("", s.insert, before)
                listener.onBreak()
                autoSpace = true
            }
            Suggestion.Kind.EMOJI -> {
                val b = port.before(1)
                port.commit((if (b.isEmpty() || b[0].isWhitespace()) "" else " ") + s.insert)
                listener.onBreak()
                autoSpace = false
            }
            Suggestion.Kind.SWIPE -> pickSwipe(s.insert)
            else -> {
                val w = word()
                val before = port.before(80 + w.length).dropLast(w.length)
                if (s.kind == Suggestion.Kind.TYPED) {
                    leftAlone.add(s.insert.lowercase())
                    words.keep(s.insert)
                }
                port.batch {
                    port.deleteBefore(w.length)
                    port.commit(s.insert + " ")
                }
                finished(w, s.insert, before, now)
                autoSpace = true
            }
        }
        correction = null
        edited()
    }

    private fun pickSwipe(choice: String) {
        val sw = swiped ?: return
        listener.onBreak()
        port.batch {
            port.deleteBefore(sw.word.length)
            port.commit(choice)
        }
        if (!sw.settled) {
            val changed = !choice.equals(sw.offered, ignoreCase = true)
            meant(sw, choice, changed)
            listener.onSwipeOutcome(if (changed) SwipeOutcome.PICKED else SwipeOutcome.KEPT)
        } else if (!choice.equals(sw.word, ignoreCase = true) && sw.trace != null) {
            // picked again: the earlier pick was wrong too
            listener.onSwipeMeant(sw.trace, choice.lowercase(), sw.word.lowercase(), true)
        }
        swiped = Swiped(choice, sw.options, sw.trace, sw.offered, true, emptyList())
    }

    /** The word being typed: letters and apostrophes right before the cursor. */
    fun word(): String = wordAtEnd(port.before(48))

    // ------------------------------------------------------------------ finishing words

    private fun finishWord(separator: String, now: Long) {
        correction = null
        val text = port.before(80)
        val w = wordAtEnd(text)
        if (w.isEmpty()) return
        val before = text.dropLast(w.length)
        val result = if (rules.autocorrect && rules.wordField && correctable(before)) correct(w, before, separator) else w
        finished(w, result, before, now)
    }

    private fun finished(typed: String, result: String, before: String, now: Long) {
        if (fixes.isNotEmpty()) {
            // typed in place of swiped words that were deleted: that is what they meant
            val list = fixes
            fixes = emptyList()
            if (result.isNotEmpty()) teachFixes(list, result.lowercase(), now)
        }
        listener.onWord(typed, result, before)
    }

    /** Part of something that isn't prose (an address, a tag, a file name, a code) is left as typed. */
    private fun correctable(before: String): Boolean {
        val c = before.lastOrNull() ?: return true
        return c.isWhitespace() || c in "([{\"'“‘—–-*"
    }

    /** Replaces the word before the cursor if it should be; returns the word that now stands there. */
    private fun correct(w: String, before: String, separator: String): String {
        val lower = w.lowercase()
        if (lower in leftAlone || words.mine(lower)) return w
        val fix = words.fix(w, before)
        if (fix == null) {
            noteUnknown(lower)
            return w
        }
        if (w[0].isUpperCase() && fix.cost > 0.15 && before.trimEnd().let { it.isNotEmpty() && it.last() !in ".!?\n" }) {
            return w // a capital in the middle of a sentence is probably a name
        }
        val now = matchCase(fix.word, w)
        // the one place a wrong guess about the text would do damage, so the app is asked
        if (now == w || !port.confirm(w)) return w
        port.deleteBefore(w.length)
        port.commit(now)
        correction = Correction(w, now, separator + if (autoSpace && separator.isNotEmpty() && separator != " ") " " else "")
        return now
    }

    /** A word nobody knows, finished on purpose three times, is this person's own. */
    private fun noteUnknown(lower: String) {
        if (lower.length < 2 || words.known(lower)) return
        val n = (unknown[lower] ?: 0) + 1
        unknown[lower] = n
        if (n >= 3) words.keep(lower)
    }

    // ------------------------------------------------------------------ shift

    /** What the keys were last told. A letter uses a capital up by itself, so comparing before and after one step isn't enough. */
    private var told = ShiftKey.State.OFF

    private fun tell() {
        if (shift.state() == told) return
        told = shift.state()
        listener.onShift()
    }

    fun tapShift(time: Long) {
        shift.tap(time)
        tell()
    }

    private fun edited() {
        // our own edit: a tap on shift has done its job, the sentence decides again
        shift.edited()
        updateShift()
        listener.onEdited()
    }

    fun updateShift() {
        if (shift.state() != ShiftKey.State.LOCK) shift.auto(rules.autoCap && rules.capField && port.wantsCapital())
        tell()
    }

    companion object {
        private const val DOUBLE_SPACE_MS = 1500L
        /** A swiped word deleted and replaced within this long teaches the swipe what was meant. */
        const val SWIPE_FIX_MS = 45_000L

        fun wordAtEnd(text: String): String {
            var i = text.length
            while (i > 0 && (text[i - 1].isLetter() || text[i - 1] == '\'' || text[i - 1] == '’')) i--
            // a quote in front is not part of the word
            while (i < text.length && !text[i].isLetter()) i++
            return text.substring(i)
        }

        fun matchCase(s: String, like: String): String = when {
            s.startsWith("I'") || s == "I" || s.any { it.isUpperCase() } -> s
            like.length > 1 && like.all { !it.isLetter() || it.isUpperCase() } -> s.uppercase()
            like.firstOrNull()?.isUpperCase() == true -> s.replaceFirstChar { it.uppercase() }
            else -> s
        }
    }
}
