package com.garrietta.crescent.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import com.garrietta.crescent.R
import com.garrietta.crescent.core.SwipeMemory
import com.garrietta.crescent.data.SafeFile
import com.garrietta.crescent.suggest.Language

/** What the keyboard does with words. */
internal fun wordsPart(h: Host): List<Group> {
    val p = h.prefs
    return listOf(
        Group(null,
            Item("Fix typos", "autocorrect auto correct correction spelling") { k ->
                k.toggle("Fix typos", "Delete right after a fix puts your own word back, and it is left alone from then on", { p.autocorrect }) { p.autocorrect = it }
            },
            Item("Suggest words", "suggestions predictions completion strip") { k ->
                k.toggle("Suggest words", null, { p.suggestions }) { p.suggestions = it; h.repaint() }
            },
            Item("Suggest the next word", "prediction phrases") { k ->
                k.toggle("Suggest the next word", "And phrases you often use", { p.nextWord }) { p.nextWord = it }
            },
            Item("Suggest emoji", "smiley") { k ->
                k.toggle("Suggest emoji", null, { p.emojiSuggestions }) { p.emojiSuggestions = it }
            },
            Item("Suggest strong words", "offensive swear swearing profanity block filter curse rude") { k ->
                k.toggle("Suggest strong words", "Off, a swear word stays when you type it, but is never suggested, swiped or corrected to. Slurs never are", { p.strongWords }) { p.strongWords = it }
            },
            Item("Start sentences with a capital", "auto capitalise capitalize shift uppercase") { k ->
                k.toggle("Start sentences with a capital", null, { p.autoCap }) { p.autoCap = it }
            },
            Item("Smart touch", "near miss tap accuracy border between letters") { k ->
                k.toggle("Smart touch", "A tap on the border of two letters goes to the one that fits the word", { p.smartTouch }) { p.smartTouch = it }
            },
        ),
        Group("Swiping",
            Item("Swipe to type", "glide gesture typing slide") { k ->
                k.toggle("Swipe to type", "Slide from letter to letter without lifting", { p.swipeTyping }) { p.swipeTyping = it }
            },
            Item("Learn how I swipe", "swipe style shortcuts pattern") { k ->
                val line = k.toggle("Learn how I swipe", null, { p.swipeLearning }) { p.swipeLearning = it }
                h.follow { h.later({ learnedSwipes(h.activity) }) { r ->
                    val n = r.getOrDefault(0)
                    line.say("Picking another word, or swiping one again, teaches it your way" + if (n > 0) ". It knows $n words so far" else "")
                } }
                line
            },
            Item("Forget how I swipe", "reset clear delete learned swipes") { k ->
                k.confirm("Forget how I swipe", null, "Forget", "Forget every swipe it has learned?") {
                    p.swipeMemoryVersion = p.swipeMemoryVersion + 1
                    h.later({ Language.SWIPE_CLASSES.forEach { Language.swipeFile(h.activity, it).delete() } }) { h.refresh() }
                    h.say("Your swipes are forgotten")
                }
            },
        ),
        Group("Your words",
            Item("Your words", "personal dictionary add word names remove learned") { k -> yourWords(k, h) },
            Item("Words it never suggests", "blocked hide remove suggestion") { k -> blockedWords(k, h) },
            Item("Bring words from Gboard", "import personal dictionary shortcuts google") { k ->
                k.action("Bring words from Gboard", "In Gboard, open Settings, Dictionary, Personal dictionary and export it. Then choose that file here", "Choose") {
                    h.choose(arrayOf("application/zip", "text/plain", "application/octet-stream")) { uri ->
                        h.later({ Imports.gboard(h.activity, p, uri) }) { r -> report(h, r, "That file has nothing to bring in", "That file couldn't be read") }
                    }
                }
            },
            Item("Bring words from Android", "import system personal dictionary user") { k ->
                k.action("Bring words from Android", "From the phone's own personal dictionary", "Bring in") {
                    h.later({ Imports.android(h.activity, p) }) { r ->
                        report(h, r, "Android's dictionary is empty, or Crescent isn't your keyboard yet", "Android keeps that dictionary closed until Crescent is your keyboard")
                    }
                }
            },
            Item("Check spelling in other apps", "spell checker underline red squiggle") { k ->
                k.action("Check spelling in other apps", "Crescent can underline typos with the same dictionary. Choose it as Android's spell checker", "Open") {
                    if (!h.start(Intent("com.android.settings.SPELL_CHECKERS_SETTINGS"))) h.start(Intent(Settings.ACTION_LOCALE_SETTINGS))
                }
            },
            Item("Forget all my words", "reset clear delete personal dictionary") { k ->
                k.confirm("Forget all my words", null, "Forget", "Forget every word you taught it?") {
                    p.clearPersonalWords()
                    h.say("Your words are forgotten")
                    h.refresh()
                }
            },
            Item("Forget which words follow which", "reset clear phrases next word learned shortcuts") { k ->
                k.confirm("Forget which words follow which", null, "Forget", "Forget the phrases it learned from you?") {
                    p.forgetPhrases = true
                    h.say("Forgotten the next time the keyboard opens")
                }
            },
        ),
    )
}

private fun report(h: Host, r: Result<Imports.Outcome>, empty: String, failed: String) {
    val o = r.getOrNull()
    h.say(if (o == null) failed else if (o.nothing) empty else "Brought in $o")
    h.refresh()
}

private fun learnedSwipes(c: Context): Int = Language.SWIPE_CLASSES.sumOf { cls ->
    try {
        SafeFile.read(Language.swipeFile(c, cls))?.let { SwipeMemory.load(it).templateWords() } ?: 0
    } catch (_: Exception) {
        0
    }
}

/** Every word it was taught, narrowed by what is in the field; touch one to forget it. */
private fun yourWords(k: Kit, h: Host): View {
    val p = h.prefs
    val box = k.column()
    val list = Flow(k.context)
    val count = k.note("")
    lateinit var field: Kit.FieldBox
    fun show() {
        val q = field.input.text.toString().trim().lowercase()
        val all = p.personalWords()
        val hits = all.filter { it.startsWith(q) }.sorted()
        list.removeAllViews()
        for (w in hits.take(SHOWN)) list.addView(k.chip(w, R.drawable.ic_close) {
            p.removePersonalWord(w)
            show()
            h.say("Forgot “$w”", "Undo") { p.addPersonalWord(w); show() }
        })
        count.text = when {
            all.isEmpty() -> "None yet. A word it doesn't know is kept once you have typed it three times"
            hits.isEmpty() -> "Not one of your ${all.size} words"
            hits.size > SHOWN -> "${hits.size - SHOWN} more. Type to find one"
            else -> ""
        }
        count.visibility = if (count.text.isEmpty()) View.GONE else View.VISIBLE
    }
    fun add() {
        val w = field.input.text.toString().trim()
        if (w.isEmpty()) return
        p.addPersonalWord(w)
        field.input.setText("")
        h.say("“$w” is one of your words")
    }
    field = k.field("Add or find a word", "A name, a street, slang", "") { show() }
    field.input.imeOptions = EditorInfo.IME_ACTION_DONE
    field.input.setOnEditorActionListener { _, _, _ -> add(); true }
    // the field and Add side by side
    val row = LinearLayout(k.context)
    field.removeView(field.input)
    row.addView(field.input, LinearLayout.LayoutParams(0, -2, 1f))
    row.addView(k.button("Add") { add() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = k.dp(8) })
    field.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = k.dp(6) })
    box.addView(field)
    box.addView(list, LinearLayout.LayoutParams(-1, -2))
    box.addView(count.apply { setPadding(0, k.dp(4), 0, k.dp(12)) })
    h.follow { show() }
    return box
}

private fun blockedWords(k: Kit, h: Host): View {
    val p = h.prefs
    val box = k.column()
    val line = Kit.Line(k, "Words it never suggests", "")
    val list = Flow(k.context)
    box.addView(line)
    box.addView(list, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = k.dp(12) })
    h.follow {
        val all = p.blockedWords().sorted()
        line.say(if (all.isEmpty()) "Hold a suggestion on the keyboard to put it here" else "Touch one to allow it again")
        list.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        list.removeAllViews()
        for (w in all) list.addView(k.chip(w, R.drawable.ic_close) {
            p.unblockWord(w)
            h.refresh()
            h.say("“$w” may be suggested again")
        })
    }
    return box
}

private const val SHOWN = 24
