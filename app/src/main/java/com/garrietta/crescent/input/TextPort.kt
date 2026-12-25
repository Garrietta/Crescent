package com.garrietta.crescent.input

/** What typing needs from a text field. [Editor] is the real one; tests use a plain string. */
interface TextPort {
    /** Up to [n] characters before the cursor. */
    fun before(n: Int): String
    val hasSelection: Boolean
    fun commit(text: String)
    /** Removes [n] characters before the cursor. */
    fun deleteBefore(n: Int)
    /** Removes the selection, or one character (a whole emoji counts as one). Returns what went, if known. */
    fun backspace(): String
    /** Asks the app itself whether the text before the cursor ends with [expected]. */
    fun confirm(expected: String): Boolean
    /** Would the next letter start a sentence (or word, if the field asks for that)? */
    fun wantsCapital(): Boolean
    fun batch(edit: () -> Unit)
    /** Runs the field's action, or breaks the line. */
    fun enter()
}
