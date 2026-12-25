package com.garrietta.crescent.suggest

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.garrietta.crescent.core.Corrector
import com.garrietta.crescent.core.Emails
import com.garrietta.crescent.core.EmojiSearch
import com.garrietta.crescent.core.LetterModel
import com.garrietta.crescent.core.NextLetter
import com.garrietta.crescent.core.Phrases
import com.garrietta.crescent.core.SwipeDecoder
import com.garrietta.crescent.core.SwipeMemory
import com.garrietta.crescent.core.WordDict
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.data.SafeFile
import com.garrietta.crescent.input.SwipeTrace
import com.garrietta.crescent.input.Typist
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.hypot

/** Where each letter of the word being typed was tapped, so a near miss counts for the key it nearly hit. */
class TapTrail(private val xs: DoubleArray, private val ys: DoubleArray, private val keys: Map<Char, List<DoubleArray>>,
               private val pitchX: Double, private val pitchY: Double) : Corrector.Taps {
    override fun slip(i: Int, c: Char): Double {
        if (i >= xs.size) return 1.0
        val at = keys[c] ?: return 1.0
        val d = at.minOf { hypot((xs[i] - it[0]) / pitchX, (ys[i] - it[1]) / pitchY) }
        return if (d < 0.6) 0.22 else if (d < 0.75) 0.34 else if (d < 0.95) 0.48 else 1.0
    }

    val size get() = xs.size
}

/** What the word line should show, as asked by the keyboard after every edit. */
class Request(
    val before: String,
    /** The word being typed, as it stands. */
    val word: String,
    val words: Boolean,
    val wantsEmail: Boolean,
    val emailsAllowed: Boolean,
    val nextWord: Boolean,
    val emoji: Boolean,
    val autocorrect: Boolean,
    val swiped: List<String>?,
    val swipedWord: String,
    val hintWords: List<String>,
    val taps: TapTrail?,
    val leftAlone: Boolean,
)

/**
 * Words: the dictionary, corrections, next words, swipes and emoji, with what this person taught
 * them. Loading, decoding, suggesting, learning and saving all happen on one worker thread;
 * the main thread only posts work and gets answers. Nothing here is sent anywhere.
 */
class Language(private val context: Context, private val prefs: Prefs) {

    private class Data(val words: Lexicon, val corrector: Corrector, val letters: NextLetter, val swipes: SwipeDecoder) {
        val dict: WordDict get() = words.dict
        val names: Map<String, String> get() = words.names
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
            r.run()
        }, "words")
    }
    @Volatile private var data: Data? = null
    @Volatile var emoji: EmojiSearch? = null; private set
    @Volatile private var emojiWords: Map<String, String> = emptyMap()
    @Volatile private var neighbours: Corrector.Neighbours? = null

    /** Learned next words and shortcuts. Used on the worker; the main thread may only try the lock. */
    private val phrases = Phrases()
    private val phraseLock = ReentrantLock()
    private var phrasesDirty = false

    val ready: Boolean get() = data != null

    fun load(done: () -> Unit) = run {
        try {
            val words = Lexicon.of(context)
            val letters = LetterModel(asset("lm3.bin"))
            val corrector = Corrector(words.dict)
            neighbours?.let { corrector.setNeighbours(it) }
            data = Data(words, corrector, NextLetter(words.dict, letters), SwipeDecoder(words.dict))
            main.post(done)
            phraseLock.lock()
            try {
                phrases.loadSeed(String(asset("phrases.tsv"), Charsets.UTF_8))
                phrases.load(SafeFile.read(File(context.filesDir, PHRASES_FILE)))
            } finally {
                phraseLock.unlock()
            }
            takeImports()
            loadEmoji()
            main.post(done)
        } catch (_: Exception) {
        }
    }

    private fun asset(name: String): ByteArray = context.assets.open(name).use { it.readBytes() }

    /** The emoji set, without any this phone's font can't draw. */
    private fun loadEmoji() {
        if (emoji != null) return
        val paint = android.graphics.Paint()
        val e = EmojiSearch.parse(String(asset("emoji.tsv"), Charsets.UTF_8)) { paint.hasGlyph(it) }
        emoji = e
        // one word -> one emoji, for the word line; everyday words would make it flicker
        val d = data?.dict
        val map = HashMap<String, String>()
        for (rank in 0 until 5) for (x in e.entries()) {
            val w = x.words.getOrNull(rank)?.lowercase() ?: continue
            if (w.length < 3 || w.contains(' ') || (d?.frequency(w) ?: 0) > 590) continue
            map.putIfAbsent(w, x.emoji)
        }
        emojiWords = map
    }

    private fun run(task: () -> Unit) {
        try {
            worker.execute {
                try {
                    task()
                } catch (_: Exception) {
                    // a word that can't be worked out is a missing suggestion, never a dead keyboard
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
    }

    /** Which letters neighbour which on the keyboard now showing. */
    fun setNeighbours(n: Corrector.Neighbours?) {
        neighbours = n
        data?.corrector?.setNeighbours(n)
    }

    /** Log-probability of each next letter, for deciding taps between two keys. Main thread. */
    fun letterPrior(before: String): DoubleArray? {
        val d = data ?: return null
        val word = Typist.wordAtEnd(before)
        val c2 = before.lastOrNull() ?: ' '
        val c1 = if (before.length >= 2) before[before.length - 2] else ' '
        return try {
            d.letters.logProbs(word, c1, c2)
        } catch (_: Exception) {
            null
        }
    }

    fun known(word: String): Boolean = data?.dict?.contains(word.lowercase()) == true

    private class Quiet(val blocked: Set<String>, val own: Set<String>, val allowed: Boolean, val words: Set<String>)

    @Volatile private var quietNow: Quiet? = null

    /** What is never offered. Put together again only when one of its parts has changed. */
    private fun quiet(d: Data): Set<String> {
        val blocked = prefs.blockedWords()
        val own = prefs.personalWords()
        val allowed = prefs.strongWords
        quietNow?.let { if (it.blocked === blocked && it.own === own && it.allowed == allowed) return it.words }
        return Quiet(blocked, own, allowed, d.words.quiet(blocked, own, allowed)).also { quietNow = it }.words
    }

    /** The way a word is written, if it has one of its own ("friday" -> "Friday"). */
    private fun written(w: String): String = data?.names?.get(w) ?: if (w == "i" || w.startsWith("i'")) "I" + w.substring(1) else w

    // ------------------------------------------------------------------ correcting

    private class Answer(val word: String, val before: String, val fix: Fix?)

    @Volatile private var answer: Answer? = null

    /**
     * The correction for a finished word. Normally it was worked out while the word was still on
     * the word line; if space came first, it is worked out here (a few milliseconds).
     */
    fun fix(word: String, before: String, taps: TapTrail?): Fix? {
        answer?.let { if (it.word == word && it.before == before.takeLast(CONTEXT)) return it.fix }
        return correct(word, before, taps, wait = false)
    }

    private fun correct(word: String, before: String, taps: TapTrail?, wait: Boolean): Fix? {
        val d = data ?: return null
        val lower = word.lowercase()
        d.names[lower]?.let { return if (it == word) null else Fix(it, 0.1) }
        val ctx = Phrases.context(before)
        val have = if (wait) { phraseLock.lock(); true } else phraseLock.tryLock()
        val c = try {
            d.corrector.autocorrect(word, taps?.takeIf { it.size == word.length }, if (have) Corrector.Context { w -> phrases.fit(ctx[0], ctx[1], w) } else null)
        } finally {
            if (have) phraseLock.unlock()
        } ?: return null
        // the next best guess would be a guess at something they didn't mean: what was typed stays
        if (c.word in quiet(d)) return null
        return Fix(written(c.word), c.cost)
    }

    // ------------------------------------------------------------------ suggesting

    private val latest = AtomicReference<Request?>()

    /** Works out the word line for [r]. Only the newest request is ever answered. */
    fun suggest(r: Request, show: (Suggestions) -> Unit) {
        if (latest.getAndSet(r) != null) return // the worker hasn't picked the last one up yet: it will take this one
        run {
            val now = latest.getAndSet(null) ?: return@run
            val s = compute(now)
            main.post { if (latest.get() == null) show(s) }
        }
    }

    private fun compute(r: Request): Suggestions {
        if (r.swiped != null) {
            val items = r.swiped.map { Suggestion(Suggestion.Kind.SWIPE, it) }
            // the word written sits in the middle, like any other best guess
            val i = r.swiped.indexOf(r.swipedWord).coerceAtLeast(0)
            val order = listOfNotNull(items.getOrNull(if (i == 1) 0 else 1), items[i], items.getOrNull(if (i == 2) 0 else 2)).distinct()
            return Suggestions(order, -1, r.swipedWord)
        }
        if (r.emailsAllowed) {
            val token = Emails.token(r.before)
            if (r.wantsEmail || token.contains('@')) {
                val list = Emails.suggest(token, prefs.rememberedEmails(), r.wantsEmail, 3)
                if (list.isNotEmpty()) return Suggestions(list.map { Suggestion(Suggestion.Kind.EMAIL, it) })
            }
        }
        if (!r.words) return Suggestions.NONE
        return if (r.word.isEmpty()) next(r) else complete(r)
    }

    /** After a space: what usually comes next, and a phrase this person clearly types. */
    private fun next(r: Request): Suggestions {
        if (!r.nextWord || (r.before.isNotEmpty() && !r.before.last().isWhitespace())) return Suggestions.NONE
        val quiet = quiet(data ?: return Suggestions.NONE)
        val ctx = Phrases.context(r.before)
        val start = ctx[1] == Phrases.START
        val list = ArrayList<Suggestion>()
        phraseLock.lock()
        try {
            phrases.phrase(ctx[0], ctx[1])?.takeIf { p -> p.split(' ').none { it in quiet } }?.let { list.add(Suggestion(Suggestion.Kind.PHRASE, cased(it, start))) }
            for (w in phrases.predict(ctx[0], ctx[1], "", 6)) {
                if (list.size >= 3) break
                if (w in quiet || list.any { it.text.equals(w, true) || it.text.startsWith("$w ", true) }) continue
                list.add(Suggestion(Suggestion.Kind.NEXT, cased(w, start)))
            }
        } finally {
            phraseLock.unlock()
        }
        val out = centred(list)
        if (r.emoji) emojiFor(ctx[1])?.let { out.add(Suggestion(Suggestion.Kind.EMOJI, it)) }
        return Suggestions(out)
    }

    private fun cased(phrase: String, start: Boolean): String =
        phrase.split(' ').mapIndexed { i, w -> written(w).let { if (start && i == 0) it.replaceFirstChar { c -> c.uppercase() } else it } }.joinToString(" ")

    /** Best in the middle, second to its right, third to its left. */
    private fun centred(l: List<Suggestion>): ArrayList<Suggestion> = when (l.size) {
        0, 1 -> ArrayList(l)
        2 -> arrayListOf(l[0], l[1])
        else -> arrayListOf(l[2], l[0], l[1])
    }

    private fun emojiFor(word: String): String? = emojiWords[word.lowercase()] ?: emojiWords[word.lowercase().removeSuffix("s")]

    private fun complete(r: Request): Suggestions {
        val d = data ?: return Suggestions.NONE
        val word = r.word
        val lower = word.lowercase()
        val before = r.before.dropLast(word.length)
        val mine = prefs.personalWords()
        val quiet = quiet(d)
        val ctx = Phrases.context(before)
        val known = d.dict.contains(lower) || lower in mine
        val fix = if (!r.autocorrect || r.leftAlone || lower in mine) null else correct(word, before, r.taps, wait = true)
        answer = Answer(word, before.takeLast(CONTEXT), fix)

        phraseLock.lock()
        val shortcut: String?
        val likely: List<String>
        try {
            shortcut = phrases.expand(word)
            likely = phrases.predict(ctx[0], ctx[1], lower, 3).filter { it != lower && d.dict.contains(it) }
        } finally {
            phraseLock.unlock()
        }
        val more = LinkedHashSet<String>()
        fun offer(w: String) {
            val shown = Typist.matchCase(written(w), word)
            if (w != lower && w !in quiet && more.none { it.equals(shown, true) } && !shown.equals(fix?.word, true)) more.add(shown)
        }
        likely.forEach(::offer)
        mine.filter { it.length > lower.length && it.startsWith(lower) }.sortedBy { it.length }.take(2).forEach(::offer)
        r.hintWords.filter { it.startsWith(lower) }.take(1).forEach(::offer)
        d.dict.complete(lower, 4).forEach(::offer)
        if (more.size < 2 && word.length >= 3) d.corrector.top(word, 4, Math.min(1.2, Corrector.maxCostFor(word.length))).forEach { offer(it.word) }
        val extra = more.toList()

        val out = ArrayList<Suggestion>(4)
        val commit: Int
        when {
            shortcut != null -> {
                out.add(Suggestion(Suggestion.Kind.TYPED, "“$word”", word))
                out.add(Suggestion(Suggestion.Kind.SHORTCUT, shortcut))
                extra.firstOrNull()?.let { out.add(Suggestion(Suggestion.Kind.WORD, it)) }
                commit = -1 // a phrase is only written when it is touched
            }
            fix != null -> {
                out.add(Suggestion(Suggestion.Kind.TYPED, "“$word”", word))
                out.add(Suggestion(Suggestion.Kind.FIX, Typist.matchCase(fix.word, word)))
                extra.firstOrNull()?.let { out.add(Suggestion(Suggestion.Kind.WORD, it)) }
                commit = 1
            }
            else -> {
                extra.getOrNull(1)?.let { out.add(Suggestion(Suggestion.Kind.WORD, it)) }
                out.add(Suggestion(if (known) Suggestion.Kind.WORD else Suggestion.Kind.TYPED, word))
                extra.getOrNull(0)?.let { out.add(Suggestion(Suggestion.Kind.WORD, it)) }
                commit = -1
            }
        }
        if (r.emoji) emojiFor(lower)?.let { out.add(Suggestion(Suggestion.Kind.EMOJI, it)) }
        return Suggestions(out, commit, word)
    }

    // ------------------------------------------------------------------ learning

    /** Counts a finished word after the words before it, for next words. */
    fun learn(result: String, before: String) {
        if (result.isBlank() || Emails.isEmail(result)) return
        run {
            val ctx = Phrases.context(before)
            var p2 = ctx[0]
            var p1 = ctx[1]
            phraseLock.lock()
            try {
                for (w in result.trim().split(' ')) {
                    val n = Phrases.norm(w)
                    if (n.isEmpty()) continue
                    phrases.learn(p2, p1, n, 1.0)
                    p2 = p1
                    p1 = n
                }
                phrasesDirty = true
            } finally {
                phraseLock.unlock()
            }
        }
    }

    /** Words, shortcuts and phrases brought in by Settings (from Gboard, say), and a "forget" asked for there. */
    fun refresh() = run { takeImports() }

    private fun takeImports() {
        if (prefs.forgetPhrases) {
            phraseLock.lock()
            try { phrases.forgetLearned() } finally { phraseLock.unlock() }
            prefs.forgetPhrases = false
            phrasesDirty = true
            savePhrases()
        }
        val f = File(context.filesDir, PHRASES_IMPORT_FILE)
        val text = SafeFile.read(f) ?: return
        phraseLock.lock()
        try {
            for (line in text.lineSequence()) {
                val p = line.split('\t')
                when {
                    p.size >= 3 && p[0] == "S" -> phrases.putShortcut(p[1], p[2])
                    p.size >= 2 && p[0] == "P" -> phrases.learnPhrase(p[1], 5.0)
                }
            }
        } finally {
            phraseLock.unlock()
        }
        f.delete()
        phrasesDirty = true
        savePhrases()
    }

    private fun savePhrases() {
        if (!phrasesDirty) return
        phraseLock.lock()
        val text = try { phrases.save() } finally { phraseLock.unlock() }
        if (SafeFile.write(File(context.filesDir, PHRASES_FILE), text)) phrasesDirty = false
    }

    // ------------------------------------------------------------------ swipes

    private var memory: SwipeMemory? = null
    private var memoryClass = ""
    private var memoryVersion = -1
    private var memoryDirty = false
    private var swipeSeq = 0

    /** Decodes a swipe; [done] gets the words, best first (empty: none fit). Only the last swipe is answered. */
    fun swipe(t: SwipeTrace, personal: Boolean, done: (List<String>) -> Unit) {
        val d = data ?: return
        val seq = ++swipeSeq
        run {
            val quiet = quiet(d)
            val words = d.swipes.decode(t.path, t.keys, t.keyWidth, 8, if (personal) memoryFor(t.layoutClass) else null)
                .filter { it !in quiet }.map { written(it) }.distinct().take(3)
            main.post { if (seq == swipeSeq) done(words) }
        }
    }

    fun learnSwipe(t: SwipeTrace, word: String, rejected: String?, strong: Boolean) {
        val now = System.currentTimeMillis()
        run { if (memoryFor(t.layoutClass).learn(word, t.path, t.keys, t.keyWidth, rejected, strong, now)) memoryDirty = true }
    }

    private fun memoryFor(cls: String): SwipeMemory {
        val ver = prefs.swipeMemoryVersion
        val cur = memory
        if (cur != null && cls == memoryClass && ver == memoryVersion) return cur
        // switching class: keep what was learned (unless Settings just forgot everything)
        if (cur != null && memoryDirty && ver == memoryVersion) SafeFile.write(swipeFile(context, memoryClass), cur.save())
        val m = try {
            SafeFile.read(swipeFile(context, cls))?.let { SwipeMemory.load(it) } ?: SwipeMemory()
        } catch (_: Exception) {
            SwipeMemory()
        }
        memory = m
        memoryClass = cls
        memoryVersion = ver
        memoryDirty = false
        return m
    }

    /** Writes what was learned since the last time. */
    fun save() = run {
        savePhrases()
        val m = memory
        if (m != null && memoryDirty && prefs.swipeMemoryVersion == memoryVersion &&
            SafeFile.write(swipeFile(context, memoryClass), m.save())) memoryDirty = false
    }

    fun close() {
        save()
        worker.shutdown()
    }

    companion object {
        /** This person's learned next words and shortcuts, and imports waiting to be taken in. */
        const val PHRASES_FILE = "phrases.txt"
        const val PHRASES_IMPORT_FILE = "phrases_import.txt"
        /** Learned swipe habits, one file per layout class. */
        val SWIPE_CLASSES = listOf("split", "single")
        fun swipeFile(context: Context, cls: String) = File(context.filesDir, "swipe_$cls.txt")
        private const val CONTEXT = 60
    }
}
