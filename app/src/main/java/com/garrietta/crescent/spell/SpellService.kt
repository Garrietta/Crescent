package com.garrietta.crescent.spell

import android.service.textservice.SpellCheckerService
import android.view.textservice.SuggestionsInfo
import android.view.textservice.TextInfo
import com.garrietta.crescent.core.Corrector
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.suggest.Lexicon

/**
 * Android's spell checker, with Crescent's dictionary: the red line under typos in other apps,
 * and what to replace them with. Everything happens on the phone.
 */
class SpellService : SpellCheckerService() {
    override fun createSession(): Session = Checker()

    private inner class Checker : Session() {
        private val prefs by lazy { Prefs(this@SpellService) }
        private val words by lazy { Lexicon.of(this@SpellService) }
        private val corrector by lazy { Corrector(words.dict) }
        private var english = true

        override fun onCreate() {
            english = locale.isNullOrEmpty() || locale.startsWith("en")
        }

        /** One word; Android cuts sentences up itself. Called on its own thread. */
        override fun onGetSuggestions(info: TextInfo, limit: Int): SuggestionsInfo {
            val none = SuggestionsInfo(SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY, emptyArray())
            if (!english) return none
            return try {
                val own = prefs.personalWords()
                val v = words.check(info.text ?: "", corrector, own, limit.coerceIn(1, 5), words.quiet(prefs.blockedWords(), own, prefs.strongWords))
                if (!v.typo) none else SuggestionsInfo(
                    SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO or (if (v.ideas.isNotEmpty()) SuggestionsInfo.RESULT_ATTR_HAS_RECOMMENDED_SUGGESTIONS else 0),
                    v.ideas.toTypedArray(),
                )
            } catch (_: Exception) {
                none
            }
        }
    }
}
