package com.garrietta.crescent.settings

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.view.View
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.layout.Screen
import java.util.concurrent.ExecutorService

/** The parts of the keyboard that can be touched to change them, and the one that isn't on it. */
enum class Part(val title: String, val words: String) {
    WORDS("Words", "typing text autocorrect suggestions swipe dictionary"),
    KEYS("Keys and look", "theme size colours vibration sound appearance"),
    MOVES("Space and delete", "arc gestures cursor tools shortcuts"),
    VOICE("Voice", "dictation microphone ai speech"),
    FIT("Fit", "layout thumbs ergonomic test position learning"),
    PRIVACY("Clipboard and privacy", "passwords autofill data"),
    ABOUT("Updates and help", "version crash report about"),
}

/** One thing that can be changed. [words] is what else someone might call it when they search. */
class Item(val title: String, val words: String = "", val make: (Kit) -> View)

class Group(val title: String?, vararg items: Item?) {
    val items: List<Item> = items.filterNotNull()
}

/** What the page a control sits on does for it. */
interface Host {
    val activity: Activity
    val prefs: Prefs
    /** For anything that reads storage or the network. One thing at a time, in order. */
    val io: ExecutorService

    fun screen(): Screen
    /** A few words at the bottom of the page, with something to do about them. */
    fun say(text: String, verb: String? = null, act: () -> Unit = {})
    /** Colours, or which controls there are, changed: make the page again. */
    fun redraw()
    /** The keys' places or sizes changed. */
    fun refit()
    /** The keys look different but stay where they are. */
    fun repaint()
    /** Something happened that lines reporting a state should know about. */
    fun refresh()
    /** Called now and at every [refresh] while the page is up. */
    fun follow(update: () -> Unit)
    fun open(part: Part, item: String? = null)
    fun start(intent: Intent): Boolean
    fun start(screen: Class<out Activity>)
    fun choose(types: Array<String>, picked: (Uri) -> Unit)
    fun askForMic()
    /** Runs [work] on [io], then [done] on the main thread if the page is still there. */
    fun <T> later(work: () -> T, done: (Result<T>) -> Unit)
}

object Catalogue {
    fun groups(part: Part, h: Host): List<Group> = when (part) {
        Part.WORDS -> wordsPart(h)
        Part.KEYS -> keysPart(h)
        Part.MOVES -> movesPart(h)
        Part.VOICE -> voicePart(h)
        Part.FIT -> fitPart(h)
        Part.PRIVACY -> privacyPart(h)
        Part.ABOUT -> aboutPart(h)
    }.filter { it.items.isNotEmpty() }

    class Found(val part: Part, val item: Item)

    /** Everything whose name, other names or part has every word of [query], best matches first. */
    fun find(query: String, h: Host): List<Found> {
        val want = query.lowercase().split(' ', '-', '/').filter { it.isNotEmpty() }
        if (want.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Int, Found>>()
        for (p in Part.entries) for (g in groups(p, h)) for (i in g.items) {
            val rank = rank(want, i.title, i.words, (g.title ?: "") + " " + p.title + " " + p.words)
            if (rank >= 0) out.add(rank to Found(p, i))
        }
        return out.sortedBy { it.first }.map { it.second }
    }

    /** 0 = every word starts a word of the title; higher = found further away; -1 = not found. */
    internal fun rank(want: List<String>, title: String, words: String, around: String): Int {
        fun starts(s: String, w: String) = s.lowercase().split(' ', '-', '/', ',').any { it.startsWith(w) }
        var r = 0
        for (w in want) r += when {
            starts(title, w) -> 0
            starts(words, w) -> 1
            w.length >= 3 && (title.contains(w, true) || words.contains(w, true)) -> 2
            starts(around, w) -> 4
            else -> return -1
        }
        return r
    }
}
