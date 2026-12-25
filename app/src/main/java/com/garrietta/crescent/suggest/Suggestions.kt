package com.garrietta.crescent.suggest

/** One thing offered on the word line. [text] is shown; [insert] is what choosing it writes. */
class Suggestion(val kind: Kind, val text: String, val insert: String = text) {
    enum class Kind {
        /** What was typed, offered when a space would change it (or it isn't a known word). */
        TYPED,
        /** What a space will write instead. */
        FIX,
        WORD, SHORTCUT, NEXT, PHRASE, EMAIL, SWIPE, EMOJI
    }
}

/** The word line's words. [commit] is the one a space writes, or -1 when a space leaves the text as it is. */
class Suggestions(val items: List<Suggestion>, val commit: Int = -1, val word: String = "") {
    val isEmpty get() = items.isEmpty()

    companion object {
        val NONE = Suggestions(emptyList())
    }
}

/** A correction: the word to write and how sure (0 = certain, 2 = a long shot). */
class Fix(val word: String, val cost: Double)
