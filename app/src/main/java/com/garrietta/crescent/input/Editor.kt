package com.garrietta.crescent.input

import android.text.InputType
import android.text.TextUtils
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import java.text.BreakIterator

/**
 * The text field, seen through a local copy of what is before the cursor.
 *
 * Every question to the app ("what is before the cursor?") waits for the app's own main thread, and
 * typing used to ask four or five of them per key. This keeps the answer instead: it starts from
 * what the app hands over with the field, follows our own edits, and checks itself against the
 * cursor positions the app reports. When they disagree the copy is dropped and read again.
 *
 * Main thread only.
 */
class Editor(private val connection: () -> InputConnection?) : TextPort {
    private val text = StringBuilder()
    /** [text] goes back to the very start of the field. */
    private var whole = false
    private var stale = true
    private var start = -1
    private var end = -1
    private var info: EditorInfo? = null
    private var capTypes = 0
    /** Fields without a text model (terminals): plain key events only. */
    private var raw = false

    /** Blocking questions asked of the app since the field was opened; tests and the debug page watch it. */
    var reads = 0; private set

    fun begin(i: EditorInfo) {
        info = i
        capTypes = i.inputType and (InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        if (i.inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) capTypes = 0
        raw = i.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL
        reads = 0
        start = i.initialSelStart
        end = i.initialSelEnd
        text.setLength(0)
        whole = false
        val seed = try { i.getInitialTextBeforeCursor(KEEP, 0) } catch (_: Exception) { null }
        if (seed != null && start >= 0) {
            text.append(seed)
            whole = seed.length >= start || seed.length < KEEP
            stale = false
        } else stale = true
        endMove()
    }

    /** The app says where the cursor is. True if that was somebody else's doing (a tap in the text, say). */
    fun onSelection(oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int): Boolean {
        if (newStart == start && newEnd == end) return false
        // an older edit of ours being reported while newer ones are on their way
        val ours = !(oldStart == start && oldEnd == end) && newStart == newEnd && start == end &&
            (newStart - oldStart).toLong() * (start - newStart) >= 0
        if (ours) return false
        start = newStart
        end = newEnd
        stale = true
        return true
    }

    private fun ic(): InputConnection? = connection()

    private fun load() {
        val got = try {
            reads++
            ic()?.getTextBeforeCursor(KEEP, 0)
        } catch (_: Exception) {
            null
        }
        text.setLength(0)
        if (got != null) text.append(got)
        whole = got != null && got.length < KEEP
        stale = false
    }

    override fun before(n: Int): String {
        if (stale) load()
        else if (text.length < n && !whole) load()
        return if (text.length <= n) text.toString() else text.substring(text.length - n)
    }

    override val hasSelection: Boolean get() = start != end && start >= 0

    override fun commit(text: String) {
        val c = ic() ?: return
        c.commitText(text, 1)
        if (start >= 0) {
            start = minOf(start, end) + text.length
            end = start
        }
        if (stale) return // read again when somebody asks; the app will have this text by then
        this.text.append(text)
        trim()
    }

    override fun deleteBefore(n: Int) {
        if (n <= 0) return
        val c = ic() ?: return
        c.deleteSurroundingText(n, 0)
        forget(n)
    }

    private fun forget(n: Int) {
        if (stale) text.setLength(0) else if (n <= text.length) text.setLength(text.length - n) else {
            text.setLength(0)
            if (!whole) stale = true
        }
        if (start >= 0) {
            start = maxOf(0, start - n)
            end = start
        }
    }

    override fun backspace(): String {
        val c = ic() ?: return ""
        if (hasSelection) {
            c.commitText("", 1)
            start = minOf(start, end)
            end = start
            stale = true
            return ""
        }
        val tail = before(MAX_CLUSTER)
        if (raw || tail.isEmpty()) {
            // nothing we know of to remove: let the app decide what the key means here
            key(KeyEvent.KEYCODE_DEL)
            if (!raw) stale = true
            return ""
        }
        val n = lastCluster(tail)
        val gone = tail.substring(tail.length - n)
        // not a key event: those are queued separately and can overtake or fall behind typed text
        c.deleteSurroundingText(n, 0)
        forget(n)
        return gone
    }

    override fun confirm(expected: String): Boolean {
        val c = ic() ?: return false
        reads++
        val got = try { c.getTextBeforeCursor(expected.length, 0)?.toString() } catch (_: Exception) { null }
        if (got == expected) return true
        stale = true
        return false
    }

    override fun wantsCapital(): Boolean {
        if (capTypes == 0) return false
        if (stale) load()
        return TextUtils.getCapsMode(text, text.length, capTypes) != 0
    }

    override fun batch(edit: () -> Unit) {
        val c = ic()
        c?.beginBatchEdit()
        try {
            edit()
        } finally {
            c?.endBatchEdit()
        }
    }

    override fun enter() {
        val c = ic() ?: return
        val i = info
        val action = i?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
        if (i != null && i.actionLabel != null && i.actionId != 0) {
            c.performEditorAction(i.actionId)
            return
        }
        val plain = i == null || (i.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0 ||
            action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED
        if (!plain) {
            c.performEditorAction(action)
            return
        }
        val multi = i != null && (i.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
        if (multi) commit("\n") else {
            key(KeyEvent.KEYCODE_ENTER)
            stale = true
        }
    }

    // ------------------------------------------------------------------ moving, selecting, commands

    private var around: CharSequence? = null
    private var aroundFrom = 0
    private var anchor = -1

    /** Moves the cursor by characters; [extend] keeps the other end of the selection where it is. */
    fun moveBy(steps: Int, extend: Boolean) {
        val c = ic() ?: return
        if (start < 0) {
            repeat(kotlin.math.abs(steps)) { key(if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT, extend) }
            stale = true
            return
        }
        val t = around ?: extracted(c)
        if (t == null) {
            repeat(kotlin.math.abs(steps)) { key(if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT, extend) }
            stale = true
            return
        }
        // a plain move out of a selection goes on from its moving end
        val marks = BreakIterator.getCharacterInstance().apply { setText(t.toString()) }
        var p = (end - aroundFrom).coerceIn(0, t.length)
        for (i in 0 until kotlin.math.abs(steps)) {
            if (if (steps > 0) p >= t.length else p <= 0) break
            val q = if (steps > 0) marks.following(p) else marks.preceding(p)
            if (q != BreakIterator.DONE) p = q
        }
        val to = p + aroundFrom
        if (extend && anchor < 0) anchor = start
        c.setSelection(if (extend) anchor else to, to)
        start = if (extend) anchor else to
        end = to
        stale = true
    }

    /** Up or down a line, which only the app can work out. */
    fun moveLine(lines: Int, extend: Boolean) {
        repeat(kotlin.math.abs(lines)) { key(if (lines > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP, extend) }
        stale = true
    }

    fun moveToLineEdge(toEnd: Boolean, extend: Boolean) {
        key(if (toEnd) KeyEvent.KEYCODE_MOVE_END else KeyEvent.KEYCODE_MOVE_HOME, extend)
        stale = true
    }

    private fun extracted(c: InputConnection): CharSequence? {
        reads++
        val e = try {
            c.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = 20_000 }, 0)
        } catch (_: Exception) {
            null
        }
        val t = e?.text ?: return null
        around = t
        aroundFrom = e.startOffset
        start = e.startOffset + minOf(e.selectionStart, e.selectionEnd)
        end = e.startOffset + maxOf(e.selectionStart, e.selectionEnd)
        return t
    }

    fun endMove() {
        around = null
        anchor = -1
    }

    /** Marks the last [n] characters before [from], so the app shows what a slide on delete would take. */
    fun markBack(from: Int, n: Int) {
        val c = ic() ?: return
        if (from < 0) return
        start = maxOf(0, from - n)
        end = from
        c.setSelection(start, end)
        stale = true
    }

    /** Where the cursor is, or -1 if the app doesn't say. */
    val cursor: Int get() = if (start < 0) -1 else maxOf(start, end)

    fun menu(id: Int): Boolean {
        val c = ic() ?: return false
        stale = true
        endMove()
        return c.performContextMenuAction(id)
    }

    fun undo() = menuOrKey(android.R.id.undo, KeyEvent.KEYCODE_Z, 0)
    fun redo() = menuOrKey(android.R.id.redo, KeyEvent.KEYCODE_Z, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON)

    private fun menuOrKey(id: Int, code: Int, meta: Int) {
        if (!raw && menu(id)) return
        send(code, meta or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)
        stale = true
    }

    fun selected(): String = try {
        reads++
        ic()?.getSelectedText(0)?.toString() ?: ""
    } catch (_: Exception) {
        ""
    }

    /** Everything in the field, for remembering an address; null if the app won't say. */
    fun all(): String? = try {
        reads++
        ic()?.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString()
    } catch (_: Exception) {
        null
    }

    private fun key(code: Int, shift: Boolean = false) = send(code, if (shift) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0)

    private fun send(code: Int, meta: Int) {
        val c = ic() ?: return
        val t = android.os.SystemClock.uptimeMillis()
        val flags = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        c.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0, meta, -1, 0, flags))
        c.sendKeyEvent(KeyEvent(t, android.os.SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0, meta, -1, 0, flags))
    }

    private fun trim() {
        if (text.length > 2 * KEEP) {
            text.delete(0, text.length - KEEP)
            whole = false
        }
    }

    companion object {
        /** Characters kept before the cursor: enough for context, small enough to read in one go. */
        const val KEEP = 512
        private const val MAX_CLUSTER = 32

        /** Length of the last thing a person would call one character: a letter, or a whole emoji. */
        fun lastCluster(tail: String): Int {
            if (tail.isEmpty()) return 0
            val it = BreakIterator.getCharacterInstance()
            it.setText(tail)
            val end = it.last()
            val prev = it.previous()
            return if (prev == BreakIterator.DONE) end else end - prev
        }
    }
}
