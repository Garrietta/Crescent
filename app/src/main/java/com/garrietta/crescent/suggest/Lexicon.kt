package com.garrietta.crescent.suggest

import android.content.Context
import com.garrietta.crescent.core.Corrector
import com.garrietta.crescent.core.WordDict
import com.garrietta.crescent.input.Typist
import java.lang.ref.WeakReference

/** The English word list, and the names that are always written with a capital. Several megabytes, so the keyboard and the spell checker share one. */
class Lexicon private constructor(val dict: WordDict, val names: Map<String, String>) {

    /** What the spell checker says about one word. [ideas] are best first. */
    class Verdict(val typo: Boolean, val ideas: List<String>)

    /**
     * Is [word] spelled wrong, and what could it have been? Numbers, addresses, initials and
     * unknown names are left alone: a red line under somebody's name is worse than a missed typo.
     */
    fun check(word: String, corrector: Corrector, own: Set<String>, limit: Int): Verdict {
        val w = word.trim('\'', '’').replace('’', '\'')
        val lower = w.lowercase()
        val fine = Verdict(false, emptyList())
        if (w.length < 2 || w.any { !it.isLetter() && it != '\'' && it != '-' } || lower in own) return fine
        if (w.length <= 6 && w == w.uppercase()) return fine
        if ('-' in w) return if (w.split('-').all { it.length < 2 || !check(it, corrector, own, 1).typo }) fine else Verdict(true, emptyList())
        val base = lower.removeSuffix("'s")
        val fix = corrector.autocorrect(lower)
        // words the list has by mistake ("teh"), or that only lack their apostrophe ("dont")
        val listed = dict.contains(lower) || dict.contains(base) || base in own || base in names
        if (listed && (fix == null || fix.cost > 0.11)) return fine
        val ideas = LinkedHashSet<String>()
        fix?.let { ideas.add(it.word) }
        for (c in corrector.top(lower, limit, Corrector.maxCostFor(lower.length))) if (c.freq > 200) ideas.add(c.word)
        val capital = w[0].isUpperCase()
        if (capital && (fix == null || fix.cost > 0.9)) return fine
        return Verdict(true, ideas.take(limit).map { Typist.matchCase(names[it] ?: it, w) })
    }

    companion object {
        private var shared = WeakReference<Lexicon>(null)

        /** Reads it the first time (about a tenth of a second); kept as long as anybody uses it. */
        @Synchronized
        fun of(context: Context): Lexicon = shared.get() ?: load { name -> context.assets.open(name).use { String(it.readBytes(), Charsets.UTF_8) } }.also { shared = WeakReference(it) }

        fun load(read: (String) -> String): Lexicon {
            val names = HashMap<String, String>()
            for (l in read("names.txt").lineSequence()) if (l.isNotBlank() && !l.startsWith("#")) names[l.lowercase()] = l
            return Lexicon(WordDict.parse(read("words.txt")), names)
        }
    }
}
