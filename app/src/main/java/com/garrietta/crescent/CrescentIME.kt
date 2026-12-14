package com.garrietta.crescent

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Region
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.Size
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.inline.InlinePresentationSpec
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.garrietta.crescent.core.Corrector
import com.garrietta.crescent.core.LetterModel
import com.garrietta.crescent.core.Emails
import com.garrietta.crescent.core.EmojiSearch
import com.garrietta.crescent.core.NextLetter
import com.garrietta.crescent.core.Phrases
import com.garrietta.crescent.core.ShiftKey
import com.garrietta.crescent.core.SwipeDecoder
import com.garrietta.crescent.core.SwipeMemory
import com.garrietta.crescent.core.TuneAdvisor
import com.garrietta.crescent.core.TypingStats
import com.garrietta.crescent.core.WordDict
import com.garrietta.crescent.core.WordLearner
import com.garrietta.crescent.dictation.Dictation
import com.garrietta.crescent.dictation.DictationContext
import java.util.concurrent.Executors
import kotlin.math.abs

/** How long after an event learning looks at it: long enough to catch the phone's motion around a tap. */
private const val LEARN_DELAY_MS = 130L
/** This person's learned next words and shortcuts, and imports waiting to be taken in. */
private const val PHRASES_FILE = "phrases.txt"
/** A swiped word deleted and replaced within this long teaches the swipe what was meant. */
private const val SWIPE_FIX_WINDOW_MS = 45_000L

/** Learned swipe habits, one file per layout class ("split" or "single"). */
internal fun swipeMemoryFile(ctx: Context, cls: String) = java.io.File(ctx.filesDir, "swipe_$cls.txt")
internal val SWIPE_CLASSES = listOf("split", "single")
/** Height of an autofill chip on the toolbar. */
private const val INLINE_CHIP_DP = 38f
const val PHRASES_IMPORT_FILE = "phrases_import.txt"

/**
 * The keyboard service. Connects the fitted layout (ErgoEngine), the view,
 * text editing, autocorrect & suggestions, clipboard, emoji, autofill,
 * motion sensing, AI dictation and the typing test.
 */
class CrescentIME : InputMethodService(), KeyboardView.Listener, Dictation.Host {

    private lateinit var prefs: Prefs
    private lateinit var engine: ErgoEngine
    private lateinit var sensors: MotionSensor
    private lateinit var dictation: Dictation
    private lateinit var clips: ClipStore
    private var kv: KeyboardView? = null
    private var panelHost: FrameLayout? = null
    private var inlineScroll: HorizontalScrollView? = null
    private var inlineRow: LinearLayout? = null
    @Volatile private var emojiData: EmojiSearch? = null
    /** Emoji search: the words typed so far, or null when not searching. */
    private var emojiQuery: StringBuilder? = null
    private var emojiBar: LinearLayout? = null
    private var emojiBarQuery: TextView? = null
    private var emojiBarResults: LinearLayout? = null
    private var emojiBarScroll: HorizontalScrollView? = null
    private var emojiFirst: String? = null
    /** Bumped on each new answer or clear, so chips still inflating for an old one are dropped. */
    private var inlineSeq = 0
    /** An answer that came before the keyboard's views were made. */
    private var inlinePending: List<InlineSuggestion>? = null
    private var panelOpen = false
    private val main = Handler(Looper.getMainLooper())
    private val bg = Executors.newSingleThreadExecutor()
    /** Network work (AI layout review, update checks), so swipes on [bg] never wait on it. */
    private val net = Executors.newSingleThreadExecutor()

    // language data (loaded in the background)
    @Volatile private var dict: WordDict? = null
    @Volatile private var corrector: Corrector? = null
    @Volatile private var nextLetter: NextLetter? = null
    /** Next-word predictions, phrases and shortcuts (touched on the main thread only). */
    private var phrases: Phrases? = null
    /** The field asks for an email address or a sign-in name. */
    private var emailField = false
    /** The app asked not to learn from this field (incognito tabs and the like). */
    private var noLearning = false
    /** What the suggestion row is showing right now, so a tap on it does the right thing. */
    private var shownIsNext = false
    private var shownIsEmail = false
    /** Labels everyday letter taps by the word they ended up in (main thread only). */
    private val learner = WordLearner()
    @Volatile private var letterModel: LetterModel? = null
    @Volatile private var swipeDecoder: SwipeDecoder? = null

    private var page = Page.LETTERS
    /** Shift / caps lock (see core.ShiftKey: double tap locks, auto-cap never undoes a tap). */
    private val shiftKey = ShiftKey()
    private val shift: KeyboardView.ShiftState
        get() = when (shiftKey.state()) {
            ShiftKey.State.LOCK -> KeyboardView.ShiftState.LOCK
            ShiftKey.State.ON -> KeyboardView.ShiftState.ON
            else -> KeyboardView.ShiftState.OFF
        }
    private var reserveMm = 2.0
    private var bottomGapMm = 0f
    /** What pushLayout last handed to the view, so refreshLayout can skip an identical push.
     *  A tune replaces the layout array, so it still pushes; a fresh view needs a full push. */
    private var lastPushedLayout: Array<Placed>? = null
    private var lastPushedTaps = -1
    private var micStartedByPress = false
    private var training = false

    // text features
    private var allowSuggestions = true
    private var allowAutoCap = true
    private var isPassword = false
    private var lastSpaceTime = 0L
    private var autoSpace = false
    private val rejected = HashSet<String>()
    private val unknownCounts = HashMap<String, Int>()
    private data class Revert(val original: String, val corrected: String, val separator: String)
    private var revert: Revert? = null
    private var suggestSeq = 0
    private var shown: List<String> = emptyList()
    private var shownIsClip = false
    private var shownIsSwipe = false
    private var cachedWord = ""
    private var cachedAuto: Corrector.Candidate? = null
    /** A swipe's path with the keys it was drawn over, kept until it is known what it meant. */
    private class SwipeTrace(val path: FloatArray, val keys: Map<Char, FloatArray>, val keyW: Float, val cls: String)
    /** A swiped word that was deleted: whatever replaces it is what the swipe meant. */
    private class SwipeFix(val trace: SwipeTrace, val rejected: String, val at: Long)
    /**
     * The last swiped word (as committed) and its alternatives, while the cursor is still right
     * after it; [offered] is the decoder's first choice, [settled] once it has been learned from.
     */
    private data class Swiped(
        val word: String,
        val options: List<String>,
        val trace: SwipeTrace? = null,
        val offered: String = word,
        val settled: Boolean = false,
        val fixes: List<SwipeFix> = emptyList(),
    )
    private var swiped: Swiped? = null
    private var swipeSeq = 0
    private var swipeFixes: List<SwipeFix> = emptyList()
    // learned swipe habits for the layout class in use; touched on [bg] only
    private var swipeMemory: SwipeMemory? = null
    private var swipeMemoryClass = ""
    private var swipeMemoryVersion = -1
    private var swipeMemoryDirty = false
    /** An AI review that came back while the keyboard was showing, with the layout it looked at. */
    private var pendingAdvice: Pair<TuneAdvisor.Advice, Array<Placed>>? = null
    private var noticeIsUpdate = false

    // clipboard
    private var clipText: String? = null
    private var clipTime = 0L
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { onClipChanged() }

    private var pendingNotice: String? = null
    private var noticeIsUndo = false
    private var dictLine = ""

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        prefs = Prefs(this)
        engine = ErgoEngine(this, prefs)
        sensors = MotionSensor(this)
        dictation = Dictation(this, prefs, this)
        clips = ClipStore(this)
        getSystemService(ClipboardManager::class.java)?.addPrimaryClipChangedListener(clipListener)
        bg.execute {
            try {
                val lm = LetterModel(assets.open("lm3.bin").use { it.readBytes() })
                val d = WordDict.parse(assets.open("words.txt").use { it.readBytes().toString(Charsets.UTF_8) })
                letterModel = lm
                dict = d
                nextLetter = NextLetter(d, lm)
                val ph = Phrases()
                ph.loadSeed(assets.open("phrases.tsv").use { it.readBytes().toString(Charsets.UTF_8) })
                val saved = java.io.File(filesDir, PHRASES_FILE)
                if (saved.exists()) ph.load(saved.readText())
                main.post {
                    phrases = ph
                    takeImports()
                }
                corrector = Corrector(d).also { c -> main.post { c.setNeighbours(neighbours()) } }
                swipeDecoder = SwipeDecoder(d)
                main.post { kv?.letterModel = lm }
            } catch (_: Exception) {
            }
        }
        bg.execute { loadEmoji() }
    }

    /** The emoji set, without any this phone's font can't draw. */
    private fun loadEmoji(): EmojiSearch? {
        emojiData?.let { return it }
        return try {
            val paint = android.graphics.Paint()
            val e = EmojiSearch.parse(assets.open("emoji.tsv").use { it.readBytes().toString(Charsets.UTF_8) }) { paint.hasGlyph(it) }
            emojiData = e
            e
        } catch (_: Exception) {
            null
        }
    }

    override fun onDestroy() {
        getSystemService(ClipboardManager::class.java)?.removePrimaryClipChangedListener(clipListener)
        dictation.release()
        sensors.stop()
        engine.save()
        bg.execute { saveSwipeMemory() }
        bg.shutdown()
        net.shutdownNow()
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onCreateInputView(): View {
        val root = FrameLayout(this)
        val v = KeyboardView(this, this)
        v.letterModel = letterModel
        kv = v
        root.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val host = FrameLayout(this)
        host.visibility = View.GONE
        root.addView(host, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
            topMargin = v.stripH.toInt()
        })
        panelHost = host

        val scroll = HorizontalScrollView(this)
        scroll.isHorizontalScrollBarEnabled = false
        scroll.visibility = View.GONE
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        scroll.addView(row)
        val side = (v.stripH * 2.2f).toInt()
        root.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, v.stripH.toInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            leftMargin = side
            rightMargin = (v.stripH * 3.3f).toInt()
        })
        inlineScroll = scroll
        inlineRow = row
        emojiBar = buildEmojiBar(v).also { bar ->
            root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, v.stripH.toInt(), Gravity.TOP))
        }
        inlinePending?.let { list ->
            inlinePending = null
            main.post { showInline(list, inlineSeq) }
        }

        panelOpen = false
        // a fresh view has had nothing pushed to it yet
        lastPushedLayout = null
        lastPushedTaps = -1
        refreshLayout(force = true)
        return root
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        swiped = null
        swipeFixes = emptyList()
        val pid = Posture.current(this).id
        reserveMm = prefs.reserveMm(pid).toDouble()
        bottomGapMm = prefs.bottomGapMm(pid)
        configureForField(info)
        endEmojiSearch(backToPanel = false)
        hidePanel()
        // not forced: an unchanged layout, theme and taps (the common re-show) skips the
        // full push; the view props below are re-applied either way
        refreshLayout(force = false)
        applyNavBarColor()
        kv?.let { v ->
            v.showPopup = prefs.keyPopup
            v.showHints = prefs.showHints
            v.smartTouch = prefs.smartTouch
            v.shaped = prefs.shapedBackground
            v.swipeTyping = prefs.swipeTyping && !isPassword
            v.tileKeys = prefs.tileKeys
            v.freeform = prefs.freeform
            v.backdrop = prefs.backdrop
            v.lettersPage = page == Page.LETTERS
            v.micState = if (isPassword) KeyboardView.MicState.DISABLED else KeyboardView.MicState.IDLE
            v.enterLabel = enterLabelFor(info)
            v.setDictation(null, 0f)
            val n = pendingNotice
            pendingNotice = null
            noticeIsUndo = n != null
            noticeIsUpdate = false
            v.setNotice(n)
            if (n != null) main.postDelayed({ if (noticeIsUndo) { noticeIsUndo = false; kv?.setNotice(null) } }, 6000)
            else offerUpdate(v)
        }
        sensors.start()
        updateShiftAuto()
        requestSuggestions()
    }

    override fun onFinishInput() {
        super.onFinishInput()
        clearInline()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        // a swiped word still standing when the keyboard goes was kept
        settleSwipe()
        currentInputConnection?.let { rememberEmail(it) }
        savePhrases()
        dictation.cancel()
        sensors.stop()
        kv?.cancelAllPointers()
        endEmojiSearch(backToPanel = false)
        // hidden, not moving on: the chips go with the keyboard (Android sends them again when
        // it comes back); moving to another field clears them in onFinishInput
        if (!finishingInput) clearInline()
        // Between typing sessions is the only time the visible layout may move. An AI review that
        // came back while typing goes first (instead of the everyday tune, so Undo undoes it).
        val advice = pendingAdvice
        pendingAdvice = null
        val aiMoved = if (advice != null && advice.second === engine.layout) {
            try { engine.applyAdvice(advice.first.moves) } catch (_: Exception) { 0 }
        } else 0
        if (aiMoved > 0) {
            pendingNotice = "AI review moved $aiMoved keys · tap to undo"
        } else {
            val moved = try { engine.tuneIfDue() } catch (_: Exception) { 0 }
            if (moved > 0) pendingNotice = "Fit tuned: $moved keys nudged · tap to undo"
        }
        later {
            learner.breakWord()
            learnFrom(learner.flush())
            // shapes follow everyday typing too; the next show pushes them
            engine.refitShapes(bg) { lastPushedLayout = null }
            engine.save()
        }
        bg.execute { saveSwipeMemory() }
        maybeReview()
        maybeCheckUpdate()
        revert = null
    }

    // ------------------------------------------------------------------ swipe learning

    private fun swipeClass(): String = if (engine.mode == Mode.SPLIT) "split" else "single"

    /** Swipes are learned from everywhere except passwords, incognito fields and the typing test. */
    private fun canLearnSwipes(): Boolean = prefs.swipeLearning && canTrack()

    /** Behaviour counts are kept everywhere except passwords, incognito fields and the typing test. */
    private fun canTrack(): Boolean = !noLearning && !isPassword && !training

    /** The learned swipe habits for [cls], loaded on first use ([bg] only). */
    private fun memoryFor(cls: String): SwipeMemory {
        val ver = prefs.swipeMemoryVersion
        val cur = swipeMemory
        if (cur != null && cls == swipeMemoryClass && ver == swipeMemoryVersion) return cur
        // switching class: keep what was learned (unless Settings just forgot everything)
        if (cur != null && swipeMemoryDirty && ver == swipeMemoryVersion) writeSwipeMemory(swipeMemoryClass, cur)
        val m = try {
            val f = swipeMemoryFile(this, cls)
            if (f.exists()) SwipeMemory.load(f.readText()) else SwipeMemory()
        } catch (_: Exception) {
            SwipeMemory()
        }
        swipeMemory = m
        swipeMemoryClass = cls
        swipeMemoryVersion = ver
        swipeMemoryDirty = false
        return m
    }

    private fun saveSwipeMemory() {
        val m = swipeMemory ?: return
        if (!swipeMemoryDirty || prefs.swipeMemoryVersion != swipeMemoryVersion) return
        writeSwipeMemory(swipeMemoryClass, m)
        swipeMemoryDirty = false
    }

    private fun writeSwipeMemory(cls: String, m: SwipeMemory) {
        try {
            val f = swipeMemoryFile(this, cls)
            val tmp = java.io.File(f.path + ".tmp")
            tmp.writeText(m.save())
            if (!tmp.renameTo(f)) {
                f.writeText(m.save())
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    /** Teaches the swipe memory, on [bg] (where decoding reads it). */
    private fun learnSwipe(trace: SwipeTrace, word: String, rejected: String?, strong: Boolean) {
        val now = System.currentTimeMillis()
        bg.execute {
            try {
                if (memoryFor(trace.cls).learn(word, trace.path, trace.keys, trace.keyW, rejected, strong, now)) swipeMemoryDirty = true
            } catch (_: Exception) {
            }
        }
    }

    /** [word] is what swipe [sw] meant (and what any swipes deleted before it meant too). */
    private fun teachSwipe(sw: Swiped, word: String, strong: Boolean) {
        if (!canLearnSwipes()) return
        val lower = word.lowercase()
        val offered = sw.offered.lowercase()
        sw.trace?.let { learnSwipe(it, lower, if (lower != offered) offered else null, strong || lower != offered) }
        val now = System.currentTimeMillis()
        for (f in sw.fixes) if (now - f.at < SWIPE_FIX_WINDOW_MS) learnSwipe(f.trace, lower, f.rejected, true)
    }

    /** The swiped word before the cursor was kept: learn it as it stands. */
    private fun settleSwipe() {
        val sw = swiped ?: return
        if (sw.settled) return
        val before = currentInputConnection?.getTextBeforeCursor(sw.word.length, 0)?.toString()
        if (before != sw.word) return
        teachSwipe(sw, sw.word, strong = false)
        if (canTrack()) engine.behavior.swipe(TypingStats.SWIPE_KEPT)
        swiped = sw.copy(settled = true, fixes = emptyList())
    }

    // ------------------------------------------------------------------ AI review and updates

    /** Runs the automatic AI layout review when it is switched on, a key is set, and it is due. */
    private fun maybeReview() {
        if (!prefs.aiTuneAuto || training || prefs.freeze || !prefs.learning) return
        if (AiTuner.provider(prefs) == null || engine.layout.isEmpty()) return
        val now = System.currentTimeMillis()
        if (now - prefs.aiLastRun < AiTuner.AUTO_EVERY_MS || now - prefs.aiLastAttempt < AiTuner.RETRY_MS) return
        val key = engine.posture.id + "_" + engine.mode.name
        val taps = engine.model.totalTaps
        if (taps - prefs.aiTapsAt(key) < AiTuner.AUTO_MIN_TAPS) return
        val snap = engine.reviewSnapshot()
        val layoutAt = engine.layout
        prefs.aiLastAttempt = now
        net.execute {
            val advice = try {
                AiTuner.review(prefs, snap)
            } catch (e: Exception) {
                main.post { prefs.aiLastResult = "Automatic review failed: " + (e.message ?: "error") }
                return@execute
            }
            main.post {
                prefs.aiLastRun = System.currentTimeMillis()
                prefs.setAiTapsAt(key, taps)
                // size, shape, split and whole-half shifts wait in Settings for a tap
                if (advice.settings.isNotEmpty() || advice.splitRows != null || advice.shifts.isNotEmpty())
                    prefs.aiPendingSettings = AiTuner.encodeSettings(advice, Posture.current(this).id)
                val when_ = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                    .format(java.util.Date())
                val summary = advice.summary.ifBlank { "no changes needed" }
                when {
                    advice.moves.isEmpty() -> prefs.aiLastResult = "Automatic review ($when_): $summary"
                    engine.layout !== layoutAt -> prefs.aiLastResult = "Automatic review ($when_): the layout changed meanwhile, nothing applied"
                    isInputViewShown -> {
                        // never move keys under the thumbs: applied when the keyboard next hides
                        pendingAdvice = Pair(advice, layoutAt)
                        prefs.aiLastResult = "Automatic review ($when_): $summary"
                    }
                    else -> {
                        val moved = try { engine.applyAdvice(advice.moves) } catch (_: Exception) { 0 }
                        if (moved > 0) pendingNotice = "AI review moved $moved keys · tap to undo"
                        prefs.aiLastResult = "Automatic review ($when_): $summary" + if (moved > 0) " ($moved keys moved)" else ""
                    }
                }
            }
        }
    }

    /** Looks for a newer build on GitHub now and then (Settings can switch it off). */
    private fun maybeCheckUpdate() {
        if (!prefs.autoUpdateCheck) return
        val now = System.currentTimeMillis()
        if (now - prefs.updateLastCheck < Updater.CHECK_EVERY_MS) return
        prefs.updateLastCheck = now
        net.execute {
            try {
                val r = Updater.fetchLatest()
                if (UpdateCheck.isNewer(r.build, Updater.installedBuild(this))) prefs.updateAvailableBuild = r.build
            } catch (_: Exception) {
            }
        }
    }

    /** Mentions a newer build once, in the notice spot; tapping it opens the update in Settings. */
    private fun offerUpdate(v: KeyboardView) {
        val b = prefs.updateAvailableBuild
        if (!prefs.autoUpdateCheck || b <= prefs.updateNotifiedBuild || isPassword || training) return
        if (!UpdateCheck.isNewer(b, Updater.installedBuild(this))) return
        prefs.updateNotifiedBuild = b
        noticeIsUpdate = true
        v.setNotice("Crescent build $b is ready · tap to update")
        main.postDelayed({ if (noticeIsUpdate) { noticeIsUpdate = false; kv?.setNotice(null) } }, 8000)
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
                                   candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        swiped?.let { sw ->
            // the cursor moved away from the swiped word: the next letter starts fresh
            val before = currentInputConnection?.getTextBeforeCursor(sw.word.length, 0)?.toString()
            if (newSelStart != newSelEnd || before != sw.word) swiped = null
        }
        updateShiftAuto()
        main.removeCallbacks(suggestRunnable)
        main.postDelayed(suggestRunnable, 60)
    }

    private fun configureForField(info: EditorInfo) {
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        val flags = info.inputType and InputType.TYPE_MASK_FLAGS
        isPassword = cls == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) ||
            (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        val noSuggest = (flags and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0 ||
            variation == InputType.TYPE_TEXT_VARIATION_URI || variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS || variation == InputType.TYPE_TEXT_VARIATION_FILTER
        training = info.packageName == packageName && info.privateImeOptions == TrainingBus.MARKER
        allowSuggestions = cls == InputType.TYPE_CLASS_TEXT && !isPassword && !noSuggest && !training
        val label = ((info.hintText?.toString() ?: "") + " " + (info.fieldName ?: "")).lowercase()
        emailField = !isPassword && cls == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
            listOf("email", "e-mail", "username", "user name", "sign in", "login", "log in", "account").any { label.contains(it) })
        noLearning = (info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
        takeImports()
        allowAutoCap = cls == InputType.TYPE_CLASS_TEXT && !isPassword && !noSuggest
        page = when (cls) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME -> Page.SYMBOLS
            else -> Page.LETTERS
        }
        shiftKey.reset()
        rejected.clear()
        later { learner.breakWord() }
        autoSpace = false
        revert = null
        cachedWord = ""
        cachedAuto = null
    }

    private fun enterLabelFor(info: EditorInfo): String {
        if ((info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) return "↵"
        return when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_GO -> "Go"
            EditorInfo.IME_ACTION_SEARCH -> "Search"
            EditorInfo.IME_ACTION_SEND -> "Send"
            EditorInfo.IME_ACTION_NEXT -> "Next"
            EditorInfo.IME_ACTION_DONE -> "Done"
            EditorInfo.IME_ACTION_PREVIOUS -> "Back"
            else -> "↵"
        }
    }

    /**
     * The strip under the keyboard (navigation bar).
     *
     * Folded: the keyboard's colour, as before — the strip is system UI
     * below the keyboard and colouring it makes the keyboard look
     * continuous.
     *
     * Unfolded (split, Dec 8): edge-to-edge. The IME window draws behind
     * the nav bar (decorFitsSystemWindows false, transparent nav bar
     * colour) so the pads run down into the bottom corners under the nav
     * bar; the valley between the pads stays transparent so the app
     * behind shows through — no solid fill anywhere in the nav strip.
     * KeyboardView grows by the nav inset in split mode (onMeasure) and
     * onGeometryChanged keeps the keys' reserve against the old gap, so
     * the keys do not move; only the pads extend down.
     */
    private fun applyNavBarColor() {
        val w = window?.window ?: return
        val t = KbTheme.from(this, prefs)
        try {
            if (engine.mode == Mode.SPLIT) {
                @Suppress("DEPRECATION")
                w.navigationBarColor = Color.TRANSPARENT
                w.setDecorFitsSystemWindows(false)
            } else {
                @Suppress("DEPRECATION")
                w.navigationBarColor = t.panel
                w.setDecorFitsSystemWindows(true)
            }
            w.isNavigationBarContrastEnforced = false
        } catch (_: Exception) {
        }
        try {
            w.insetsController?.setSystemBarsAppearance(
                if (t.dark) 0 else WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            )
        } catch (_: Exception) {
        }
    }

    /** Outside the keyboard's shape, touches go straight to the app underneath. */
    override fun onComputeInsets(outInsets: InputMethodService.Insets) {
        super.onComputeInsets(outInsets)
        val v = kv ?: return
        if (!v.isLaidOut || panelOpen || !prefs.shapedBackground) return
        val loc = IntArray(2)
        v.getLocationInWindow(loc)
        val region = v.touchRegion()
        region.translate(loc[0], loc[1])
        for (s in listOfNotNull(inlineScroll, emojiBar)) {
            if (s.visibility == View.VISIBLE) {
                val l = IntArray(2)
                s.getLocationInWindow(l)
                region.op(l[0], l[1], l[0] + s.width, l[1] + s.height, Region.Op.UNION)
            }
        }
        outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(region)
    }

    // ------------------------------------------------------------------ layout

    private fun refreshLayout(force: Boolean) {
        val v = kv ?: return
        val changed = engine.refresh(reserveMm)
        // Runs on every show. When nothing changed, skip the full push (setLayout rebuilds
        // the whole view) and only re-apply the cheap props. A tune replaces the layout
        // array, and a theme change or new taps (fresher aim) push too.
        if (!changed && !force && engine.layout === lastPushedLayout &&
            KbTheme.from(this, prefs) == v.theme &&
            engine.model.totalTaps == lastPushedTaps) {
            v.setCaps(Pages.forPage(page))
            v.tileKeys = prefs.tileKeys
            v.freeform = prefs.freeform
            v.backdrop = prefs.backdrop
            v.baseplate = prefs.baseplate
            v.trapezoidShape = prefs.trapezoidShape
            v.shift = shift
            v.lettersPage = page == Page.LETTERS
            applyNavBarColor()
            return
        }
        pushLayout()
    }

    private fun pushLayout() {
        val v = kv ?: return
        val hits = HashMap<String, DoubleArray>()
        for (q in engine.layout) hits[q.slot] = engine.touchModelMm(q.slot)
        corrector?.setNeighbours(neighbours())
        syncGeometryFlags()
        v.tileKeys = prefs.tileKeys
        v.freeform = prefs.freeform
        v.backdrop = prefs.backdrop
        v.setLayout(engine.visualLayout(!prefs.tileKeys), Pages.forPage(page), hits, engine.display, engine.topEdgeMm(),
            bottomGapMm, engine.mode, KbTheme.from(this, prefs), engine.calibrated, engine.tiles,
            // the view builds its shared KeyGeometry from the reach arcs
            try { engine.reachArcs() } catch (_: Exception) { null },
            // key shapes fitted to the typing test's taps (keycap mode)
            engine.fitted)
        // remembered so refreshLayout can skip a repeat push
        lastPushedLayout = engine.layout
        lastPushedTaps = engine.model.totalTaps
        // Settings may have changed these while the keyboard was alive
        v.baseplate = prefs.baseplate
        v.trapezoidShape = prefs.trapezoidShape
        v.shift = shift
        v.lettersPage = page == Page.LETTERS
        // A fold mid-session changes the mode (and the nav-bar treatment)
        // without a fresh onStartInputView; re-apply the window mode here.
        applyNavBarColor()
    }

    /**
     * Copies the two layout switches from Settings onto the live solver params (refresh()
     * rebuilds them). The layout signature includes both, so flipping one re-solves.
     */
    private fun syncGeometryFlags() {
        engine.params.convergingRows = prefs.convergingRows
        engine.params.verticalCenterSpace = prefs.verticalCenterSpace
    }

    override fun onGeometryChanged(bottomGapMm: Float, navInsetMm: Float) {
        val pid = engine.posture.id
        // Split edge-to-edge (Dec 8): the view now runs to the screen bottom
        // so the pads draw under the nav bar, and the measured gap is 0 —
        // but the keys were solved against the old gap (one nav inset above
        // the screen bottom). Reserve against that gap or the layout
        // re-solves one nav inset lower and the bottom row slides under the
        // nav bar. The stored bottom gap itself still takes the measured 0,
        // which is what keeps the keys' on-screen position (view height grew
        // by the inset, gap shrank by the same amount).
        val gapForReserve = if (engine.mode == Mode.SPLIT) navInsetMm else bottomGapMm
        val newReserve = (gapForReserve + navInsetMm + 1.5f).toDouble()
        var dirty = false
        if (abs(bottomGapMm - this.bottomGapMm) > 0.3f) {
            this.bottomGapMm = bottomGapMm
            prefs.setBottomGapMm(pid, bottomGapMm)
            dirty = true
        }
        if (abs(newReserve - reserveMm) > 0.8 || !prefs.hasReserve(pid)) {
            reserveMm = newReserve
            prefs.setReserveMm(pid, newReserve.toFloat())
            engine.refresh(reserveMm)
            dirty = true
        }
        if (dirty) pushLayout()
    }

    override fun textBeforeCursor(): String =
        currentInputConnection?.getTextBeforeCursor(2, 0)?.toString() ?: ""

    override fun letterPrior(): DoubleArray? {
        val nl = nextLetter ?: return null
        val before = currentInputConnection?.getTextBeforeCursor(48, 0)?.toString() ?: return null
        var i = before.length
        while (i > 0 && (before[i - 1].isLetter() || before[i - 1] == '\'' || before[i - 1] == '\u2019')) i--
        val c2 = if (before.isNotEmpty()) before[before.length - 1] else ' '
        val c1 = if (before.length >= 2) before[before.length - 2] else ' '
        return try { nl.logProbs(before.substring(i), c1, c2) } catch (_: Exception) { null }
    }

    // ------------------------------------------------------------------ predictions, phrases, addresses

    /** Counts a finished word after the words before it, for next-word predictions. */
    private fun learnPhrase(typed: String, result: String) {
        val ph = phrases ?: return
        if (training || isPassword || noLearning || result.isBlank() || Emails.isEmail(result)) return
        val ic = currentInputConnection ?: return
        // the text before the word just finished: its context
        val before = ic.getTextBeforeCursor(80, 0)?.toString() ?: return
        // (autocorrect may already have put the corrected word there)
        val head = when {
            before.endsWith(result) -> before.dropLast(result.length)
            typed.isNotEmpty() && before.endsWith(typed) -> before.dropLast(typed.length)
            else -> before
        }
        val ctx = Phrases.context(head)
        var p2 = ctx[0]
        var p1 = ctx[1]
        for (w in result.trim().split(Regex("\\s+"))) {
            val n = Phrases.norm(w)
            if (n.isEmpty()) continue
            ph.learn(p2, p1, n, 1.0)
            p2 = p1
            p1 = n
        }
    }

    private fun savePhrases() {
        val ph = phrases ?: return
        val text = ph.save()
        bg.execute {
            try {
                val f = java.io.File(filesDir, PHRASES_FILE)
                val tmp = java.io.File(filesDir, "$PHRASES_FILE.tmp")
                tmp.writeText(text)
                tmp.renameTo(f)
            } catch (_: Exception) {
            }
        }
    }

    /** Words, shortcuts and phrases imported in Settings (from Gboard, say), and a "forget" asked for there. */
    private fun takeImports() {
        val ph = phrases ?: return
        if (prefs.forgetPhrases) {
            ph.forgetLearned()
            prefs.forgetPhrases = false
            savePhrases()
        }
        val f = java.io.File(filesDir, PHRASES_IMPORT_FILE)
        if (!f.exists()) return
        try {
            for (line in f.readLines()) {
                val parts = line.split('\t')
                when {
                    parts.size >= 3 && parts[0] == "S" -> ph.putShortcut(parts[1], parts[2])
                    parts.size >= 2 && parts[0] == "P" -> ph.learnPhrase(parts[1], 5.0)
                }
            }
            f.delete()
            savePhrases()
        } catch (_: Exception) {
        }
    }

    /** The field holds exactly an email address: remember it for the next sign-in. */
    private fun rememberEmail(ic: InputConnection) {
        if (isPassword || training || noLearning) return
        val text = try {
            ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)?.text?.toString()
        } catch (_: Exception) {
            null
        } ?: return
        val t = text.trim()
        if (Emails.isEmail(t)) prefs.rememberEmail(t)
    }

    /** First letter up at the start of a sentence; "i" is always "I". */
    private fun casedForContext(w: String, sentenceStart: Boolean): String {
        if (w == "i" || w.startsWith("i'")) return "I" + w.substring(1)
        return if (sentenceStart && w.isNotEmpty()) w.substring(0, 1).uppercase() + w.substring(1) else w
    }

    /** Next-word predictions (and a phrase this person clearly types) for an empty word. */
    private fun showPredictions(): Boolean {
        val ph = phrases ?: return false
        val ic = currentInputConnection ?: return false
        if (!prefs.suggestions || !allowSuggestions || page != Page.LETTERS) return false
        val before = ic.getTextBeforeCursor(80, 0)?.toString() ?: ""
        // only right after a space, or at the very start
        if (before.isNotEmpty() && !before.last().isWhitespace()) return false
        val ctx = Phrases.context(before)
        val start = ctx[1] == Phrases.START
        val list = ArrayList<String>()
        ph.phrase(ctx[0], ctx[1])?.let { list.add(it) }
        for (w in ph.predict(ctx[0], ctx[1], "", 4)) {
            if (list.size >= 3) break
            if (list.none { it == w || it.startsWith("$w ") }) list.add(w)
        }
        if (list.isEmpty()) return false
        val shownList = list.map { phrase -> phrase.split(' ').mapIndexed { i, w -> casedForContext(w, start && i == 0) }.joinToString(" ") }
        shown = shownList
        shownIsClip = false
        shownIsSwipe = false
        shownIsEmail = false
        shownIsNext = true
        kv?.setSuggestions(shownList, -1)
        return true
    }

    /** Addresses for an email or sign-in field, or for a word with an "@" in it. */
    private fun showEmails(): Boolean {
        val ic = currentInputConnection ?: return false
        if (isPassword || training || page != Page.LETTERS) return false
        val before = ic.getTextBeforeCursor(80, 0)?.toString() ?: ""
        val token = Emails.token(before)
        if (!emailField && !token.contains('@')) return false
        val list = Emails.suggest(token, prefs.rememberedEmails(), emailField, 3)
        if (list.isEmpty()) return false
        shown = list
        shownIsClip = false
        shownIsSwipe = false
        shownIsNext = false
        shownIsEmail = true
        kv?.setSuggestions(list, -1)
        return true
    }

    /** Which letters neighbour which on the keyboard as it is now, for autocorrect. */
    private fun neighbours(): Corrector.Neighbours? {
        val lay = engine.layout
        if (lay.isEmpty()) return null
        val ch = ArrayList<Char>()
        val x = ArrayList<Double>()
        val y = ArrayList<Double>()
        val half = ArrayList<Int>()
        for (q in lay) {
            val cap = Pages.letters[q.slot] ?: continue
            if (cap.kind != KeyKind.CHAR || cap.label.length != 1) continue
            val c = cap.label[0].lowercaseChar()
            if (c !in 'a'..'z') continue
            ch.add(c)
            x.add(q.x)
            y.add(q.y)
            half.add(if (engine.mode == Mode.SPLIT) q.cluster else -1)
        }
        return Corrector.Neighbours.build(ch.toCharArray(), x.toDoubleArray(), y.toDoubleArray(), half.toIntArray(), engine.params.pitchX)
    }

    /**
     * Learning runs a moment after each event, so the phone's motion around a tap is
     * captured; everything learning-related goes through here to stay in order.
     */
    private fun later(step: () -> Unit) {
        main.postDelayed({ try { step() } catch (_: Exception) { } }, LEARN_DELAY_MS)
    }

    /** Teaches the engine from finished words and hands the keyboard the updated aim. */
    private fun learnFrom(samples: List<WordLearner.Sample>) {
        if (samples.isEmpty()) return
        engine.learnWords(samples)
        val models = HashMap<String, DoubleArray>()
        for (s in samples) {
            for (slot in listOf(s.tap.slot, engine.slotForChar(s.intended, s.tap.x))) {
                if (slot != null && !models.containsKey(slot)) models[slot] = engine.touchModelMm(slot)
            }
        }
        kv?.setTouchModels(models)
    }

    /** A word just ended: [typed] as it was before any correction, [result] what's in the text now. */
    private fun wordDone(typed: String, result: String) {
        learnPhrase(typed, result)
        if (swipeFixes.isNotEmpty()) {
            // typed in place of swiped words that were deleted: that is what they meant
            val now = System.currentTimeMillis()
            val fixes = swipeFixes
            swipeFixes = emptyList()
            if (canLearnSwipes() && result.isNotEmpty()) {
                for (f in fixes) if (now - f.at < SWIPE_FIX_WINDOW_MS) learnSwipe(f.trace, result.lowercase(), f.rejected, true)
            }
        }
        if (training || isPassword || typed.isEmpty()) return
        val d = dict
        val lower = result.lowercase()
        val known = d?.contains(lower) == true || prefs.personalWords().contains(lower)
        later { learner.commit(typed, result, known) }
    }

    // ------------------------------------------------------------------ keys

    private fun feedback(kind: KeyKind) {
        val v = kv ?: return
        if (prefs.haptics) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (prefs.sound) {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.playSoundEffect(when (kind) {
                KeyKind.DELETE -> AudioManager.FX_KEYPRESS_DELETE
                KeyKind.SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR
                KeyKind.ENTER -> AudioManager.FX_KEYPRESS_RETURN
                else -> AudioManager.FX_KEYPRESS_STANDARD
            }, -1f)
        }
    }

    override fun onKeyDown(key: KeyboardView.RKey) {
        feedback(key.cap.kind)
    }

    /** Records the tap for learning (or reports it to the typing test). */
    private fun learn(key: KeyboardView.RKey, touch: KeyboardView.Touch, isLetter: Boolean, typed: Char) {
        val v = kv ?: return
        val mm = v.toMm(touch.x, touch.y)
        val orientation = touch.orientation.toDouble()
        val time = touch.eventTime
        val tapNs = SystemClock.elapsedRealtimeNanos() - (SystemClock.uptimeMillis() - time) * 1_000_000L
        val slot = key.slot
        val inTest = training && TrainingBus.listener != null
        val secret = isPassword
        // wait a moment so the phone's reaction to the reach is captured too
        later {
            val strain = sensors.strainAt(tapNs)
            val pR = engine.observe(slot, mm[0], mm[1], orientation, time)
            when {
                inTest -> TrainingBus.post(TrainingBus.Event(TrainingBus.CHAR, slot, typed, mm[0], mm[1], strain, pR, time))
                isLetter && !secret -> learnFrom(learner.letter(WordLearner.Tap(slot, typed, mm[0], mm[1], strain, pR, time)))
                isLetter -> {} // nothing typed in a password field is kept, not even which word it was
                else -> engine.learnKey(slot, mm[0], mm[1], pR, strain)
            }
        }
    }

    override fun onKeyCommit(key: KeyboardView.RKey, touch: KeyboardView.Touch) {
        val cap = key.cap
        // (Backspace comes through onDelete too, so it's left to that)
        if (cap.kind != KeyKind.DELETE && emojiSearchKey(cap.kind, cap.label)) return
        when (cap.kind) {
            KeyKind.CHAR -> {
                learn(key, touch, page == Page.LETTERS && cap.label.length == 1 && cap.label[0].isLetter(), cap.label[0])
                typeText(cap.label, fromShiftable = true)
            }
            KeyKind.SPACE -> {
                learn(key, touch, false, ' ')
                typeSpace()
            }
            KeyKind.ENTER -> {
                learn(key, touch, false, '\n')
                pressEnter()
            }
            KeyKind.SHIFT -> {
                // measured finger-down to finger-down, so how long each press is held doesn't matter
                shiftKey.tap(touch.eventTime)
                kv?.shift = shift
            }
            KeyKind.SYMBOLS -> {
                page = if (page == Page.LETTERS) Page.SYMBOLS else Page.LETTERS
                kv?.setCaps(Pages.forPage(page))
                kv?.lettersPage = page == Page.LETTERS
                updateShiftAuto()
            }
            KeyKind.SYMBOLS_MORE -> {
                page = if (page == Page.SYMBOLS_MORE) Page.SYMBOLS else Page.SYMBOLS_MORE
                kv?.setCaps(Pages.forPage(page))
                kv?.lettersPage = false
            }
            KeyKind.EMOJI -> showEmojiPanel()
            KeyKind.DELETE -> {}
        }
    }

    override fun onAltCommit(key: KeyboardView.RKey, text: String, touch: KeyboardView.Touch) {
        if (emojiSearchKey(KeyKind.CHAR, text)) return
        learn(key, touch, false, text.firstOrNull() ?: ' ')
        typeText(text, fromShiftable = true)
    }

    override fun onDelete(touch: KeyboardView.Touch?, repeat: Boolean) {
        if (emojiSearchKey(KeyKind.DELETE, null)) return
        val ic = currentInputConnection ?: return
        if (!repeat) {
            val now = touch?.eventTime ?: SystemClock.uptimeMillis()
            if (training && TrainingBus.listener != null) {
                // where Backspace was pressed, so the test can tell an accident (a thumb going for
                // the key beside it) from a deliberate correction
                val mm = touch?.let { t -> kv?.toMm(t.x, t.y) }
                val bx = mm?.get(0) ?: Double.NaN
                val by = mm?.get(1) ?: Double.NaN
                // same delay as taps, so the test sees events in the order they happened
                later { TrainingBus.post(TrainingBus.Event(TrainingBus.DELETE, "r2c8", '\b', bx, by, 0.0, 0.5, now)) }
            } else {
                later { learner.delete(now) }
            }
        }
        if (repeat) {
            feedback(KeyKind.DELETE)
            later { learner.breakWord() } // held down: too much gone to follow letter by letter
        }
        val sw = swiped
        swiped = null
        if (!repeat && sw != null) {
            val before = ic.getTextBeforeCursor(sw.word.length, 0)?.toString()
            if (before == sw.word) {
                ic.deleteSurroundingText(sw.word.length, 0)
                // whatever replaces it (swiped again or typed) is what this swipe meant
                val trace = sw.trace
                if (canTrack()) engine.behavior.swipe(TypingStats.SWIPE_REDONE)
                if (trace != null && canLearnSwipes()) {
                    swipeFixes = (sw.fixes + SwipeFix(trace, sw.word.lowercase(), System.currentTimeMillis())).takeLast(3)
                }
                later { learner.breakWord() }
                autoSpace = false
                revert = null
                afterEdit()
                return
            }
        }
        autoSpace = false
        val r = revert
        revert = null
        if (!repeat && r != null) {
            // undo autocorrect: put back exactly what was typed, and stop correcting that word
            val expected = r.corrected + r.separator
            val before = ic.getTextBeforeCursor(expected.length, 0)?.toString()
            if (before == expected) {
                ic.beginBatchEdit()
                ic.deleteSurroundingText(expected.length, 0)
                ic.commitText(r.original, 1)
                ic.endBatchEdit()
                later { learner.revert() }
                rejected.add(r.original.lowercase())
                prefs.addPersonalWord(r.original)
                afterEdit()
                return
            }
        }
        val sel = ic.getSelectedText(0)
        if (!sel.isNullOrEmpty()) ic.commitText("", 1) else sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        afterEdit()
    }

    override fun onSwipe(path: FloatArray, keys: Map<Char, FloatArray>, keyW: Float) {
        val dec = swipeDecoder ?: return
        val seq = ++swipeSeq
        val trace = SwipeTrace(path, keys, keyW, swipeClass())
        val personal = prefs.swipeLearning
        bg.execute {
            val words = try {
                dec.decode(path, keys, keyW, 4, if (personal) memoryFor(trace.cls) else null)
            } catch (_: Exception) {
                emptyList()
            }
            main.post { if (seq == swipeSeq) commitSwipe(words, trace) }
        }
    }

    private fun commitSwipe(found: List<String>, trace: SwipeTrace?) {
        val ic = currentInputConnection ?: return
        // the swiped word before this one was kept
        settleSwipe()
        if (found.isEmpty()) {
            kv?.setNotice("No word matched that swipe")
            main.postDelayed({ kv?.setNotice(null) }, 1500)
            return
        }
        val upper = shift == KeyboardView.ShiftState.LOCK
        val cap = shift == KeyboardView.ShiftState.ON
        fun shape(w: String): String = when {
            upper -> w.uppercase()
            w == "i" || w.startsWith("i'") -> w.replaceFirstChar { it.uppercase() }
            cap -> w.replaceFirstChar { it.uppercase() }
            else -> w
        }
        val options = found.map { shape(it) }
        val word = options[0]
        ic.beginBatchEdit()
        val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
        if (before.isNotEmpty() && !before[0].isWhitespace() && before[0] !in "([{\"“'‘/@#-") {
            // finish the word before it, the way a space would
            if (before[0].isLetterOrDigit()) maybeAutocorrect(ic, " ")
            ic.commitText(" ", 1)
        }
        ic.commitText(word, 1)
        ic.endBatchEdit()
        autoSpace = false
        revert = null
        swiped = Swiped(word, options, trace, word, fixes = swipeFixes)
        swipeFixes = emptyList()
        later { learner.breakWord() }
        shiftKey.typed()
        kv?.shift = shift
        feedback(KeyKind.CHAR)
        afterEdit()
    }

    override fun onCursor(steps: Int) {
        val code = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        repeat(abs(steps)) { sendDownUpKeyEvents(code) }
        later { learner.breakWord() }
        if (prefs.haptics) kv?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    override fun onSpaceLongPress() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showInputMethodPicker()
    }

    // ------------------------------------------------------------------ text editing

    private fun typeText(raw: String, fromShiftable: Boolean) {
        val ic = currentInputConnection ?: return
        var t = raw
        if (fromShiftable && shift != KeyboardView.ShiftState.OFF && t.length == 1) t = t.uppercase()
        val c = t.firstOrNull()
        settleSwipe()
        ic.beginBatchEdit()
        if (swiped != null && c != null && c.isLetterOrDigit()) ic.commitText(" ", 1)
        swiped = null
        if (c != null && t.length == 1 && !c.isLetterOrDigit() && c != '\'' && c != '-') {
            // a separator: autocorrect the finished word first
            maybeAutocorrect(ic, t)
            if (autoSpace && c in ".,!?;:)") {
                val before = ic.getTextBeforeCursor(1, 0)?.toString()
                if (before == " ") ic.deleteSurroundingText(1, 0)
                ic.commitText(t, 1)
                if (c != ')') ic.commitText(" ", 1)
                autoSpace = c != ')'
            } else {
                ic.commitText(t, 1)
                autoSpace = false
            }
        } else {
            ic.commitText(t, 1)
            autoSpace = false
            revert = null
        }
        ic.endBatchEdit()
        shiftKey.typed()
        kv?.shift = shift
        afterEdit()
    }

    private fun typeSpace() {
        val ic = currentInputConnection ?: return
        settleSwipe()
        swiped = null
        val now = SystemClock.uptimeMillis()
        ic.beginBatchEdit()
        val before2 = ic.getTextBeforeCursor(2, 0)?.toString() ?: ""
        // double-tap space -> ". " (works in every field except passwords and the typing test)
        if (prefs.doubleSpacePeriod && !isPassword && !training && now - lastSpaceTime < 1500 && before2.length == 2 &&
            before2[1] == ' ' && (before2[0].isLetterOrDigit() || before2[0] in ")\"'”’")) {
            ic.deleteSurroundingText(1, 0)
            ic.commitText(". ", 1)
            lastSpaceTime = 0
            autoSpace = true
            revert = null
        } else if (autoSpace && before2.endsWith(" ")) {
            autoSpace = false // the space was already added after a suggestion
            lastSpaceTime = now
        } else {
            maybeAutocorrect(ic, " ")
            ic.commitText(" ", 1)
            lastSpaceTime = now
            autoSpace = false
        }
        ic.endBatchEdit()
        afterEdit()
    }

    private fun pressEnter() {
        val ic = currentInputConnection ?: return
        settleSwipe()
        swiped = null
        val info = currentInputEditorInfo
        autoSpace = false
        maybeAutocorrect(ic, "")
        revert = null
        rememberEmail(ic)
        val action = info?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
        val noAction = info == null || (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0 ||
            action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED
        if (noAction) {
            val multi = info != null && (info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
            if (multi) ic.commitText("\n", 1) else sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        } else {
            ic.performEditorAction(action)
        }
        afterEdit()
    }

    private fun afterEdit() {
        // our own edit: a tap on shift has done its job, auto-capitalisation decides again
        shiftKey.edited()
        updateShiftAuto()
        main.removeCallbacks(suggestRunnable)
        main.postDelayed(suggestRunnable, 30)
    }

    /**
     * Auto-capitalisation. Also runs from onUpdateSelection, which the app can send at any time —
     * including between the two taps of a double tap — so it never overrides a tap on shift
     * (ShiftKey ignores it until something is typed), or caps lock could never be reached.
     */
    private fun updateShiftAuto() {
        if (shiftKey.state() == ShiftKey.State.LOCK) return
        val ic = currentInputConnection
        val info = currentInputEditorInfo
        val want = prefs.autoCap && allowAutoCap && page == Page.LETTERS && ic != null && info != null &&
            ic.getCursorCapsMode(info.inputType) != 0
        val before = shift
        shiftKey.auto(want)
        if (shift != before) kv?.shift = shift
    }

    private fun currentWord(ic: InputConnection): String {
        val before = ic.getTextBeforeCursor(48, 0)?.toString() ?: return ""
        var i = before.length
        while (i > 0 && (before[i - 1].isLetter() || before[i - 1] == '\'')) i--
        return before.substring(i)
    }

    private fun matchCase(s: String, like: String): String = when {
        s.startsWith("I'") || s == "I" -> s
        like.length > 1 && like.all { !it.isLetter() || it.isUpperCase() } -> s.uppercase()
        like.firstOrNull()?.isUpperCase() == true -> s.replaceFirstChar { it.uppercase() }
        else -> s
    }

    private fun autocorrectFor(word: String): Corrector.Candidate? {
        val c = corrector ?: return null
        if (word == cachedWord) return cachedAuto
        return try { c.autocorrect(word) } catch (_: Exception) { null }
    }

    /** The word before the cursor is finished: correct it if it should be, and learn from it. */
    private fun maybeAutocorrect(ic: InputConnection, separator: String) {
        revert = null
        if (page != Page.LETTERS) return
        val word = currentWord(ic)
        if (word.isEmpty()) return
        val result = if (prefs.autocorrect && allowSuggestions) correctWord(ic, word, separator) else word
        wordDone(word, result)
    }

    /** Replaces [word] (just before the cursor) if autocorrect should; returns the word now in the text. */
    private fun correctWord(ic: InputConnection, word: String, separator: String): String {
        val lower = word.lowercase()
        if (rejected.contains(lower) || prefs.personalWords().contains(lower)) return word
        val best = autocorrectFor(word)
        if (best == null) {
            noteUnknown(lower)
            return word
        }
        // Capitalised mid-sentence words are probably names: leave them alone.
        if (word[0].isUpperCase() && best.cost > 0.15) {
            val beforeWord = (ic.getTextBeforeCursor(word.length + 3, 0)?.toString() ?: "").dropLast(word.length).trimEnd()
            if (beforeWord.isNotEmpty() && beforeWord.last() !in ".!?\n") return word
        }
        val fixed = matchCase(best.word, word)
        if (fixed == word) return word
        ic.deleteSurroundingText(word.length, 0)
        ic.commitText(fixed, 1)
        revert = Revert(word, fixed, separator + if (autoSpace && separator != " " && separator.isNotEmpty()) " " else "")
        return fixed
    }

    /** A word the dictionary doesn't know, typed on purpose twice, becomes a personal word. */
    private fun noteUnknown(lower: String) {
        val d = dict ?: return
        if (lower.length < 2 || d.contains(lower)) return
        val n = (unknownCounts[lower] ?: 0) + 1
        unknownCounts[lower] = n
        if (n >= 2) prefs.addPersonalWord(lower)
    }

    // ------------------------------------------------------------------ suggestions

    private val suggestRunnable = Runnable { requestSuggestions() }

    private fun requestSuggestions() {
        val v = kv ?: return
        if (inlineScroll?.visibility == View.VISIBLE) return
        shownIsNext = false
        shownIsEmail = false
        if (showEmails()) return
        if (!allowSuggestions || !prefs.suggestions || page != Page.LETTERS) {
            showClipOrNothing()
            return
        }
        val ic = currentInputConnection ?: return
        val word = currentWord(ic)
        val sw = swiped
        if (sw != null && word == sw.word) {
            shown = sw.options
            shownIsClip = false
            shownIsSwipe = true
            v.setSuggestions(sw.options, sw.options.indexOf(sw.word))
            return
        }
        shownIsSwipe = false
        if (word.isEmpty()) {
            // a fresh clipboard first, then what usually comes next
            val clip = clipText
            if (clip != null && System.currentTimeMillis() - clipTime < 60_000 && !isPassword) showClipOrNothing()
            else if (!showPredictions()) showClipOrNothing()
            return
        }
        val d = dict
        val c = corrector
        if (d == null || c == null) {
            v.setSuggestions(emptyList(), -1)
            return
        }
        val seq = ++suggestSeq
        val personal = prefs.personalWords()
        // a shortcut ("omw") offers its phrase; context puts the likely next words first
        val expansion = phrases?.expand(word)
        val beforeWord = (ic.getTextBeforeCursor(80, 0)?.toString() ?: "").let { if (it.endsWith(word)) it.dropLast(word.length) else it }
        val ctx = Phrases.context(beforeWord)
        val likely = phrases?.predict(ctx[0], ctx[1], word, 2) ?: emptyList()
        // words from the field's hint text (what the app shows on screen), 3+ letters;
        // read here because EditorInfo must not be touched from the background thread
        val hintWords = currentInputEditorInfo?.hintText?.toString()
            ?.split(Regex("\\W+"))
            ?.filter { it.length >= 3 }
            ?.map { it.lowercase() }
            ?: emptyList()
        bg.execute {
            val lower = word.lowercase()
            val known = d.contains(lower) || personal.contains(lower)
            val auto = if (personal.contains(lower)) null else try { c.autocorrect(word) } catch (_: Exception) { null }
            val comps = d.complete(lower, 3)
            // suggestions matching the prefix, top 3: personal words, then hint-text
            // words, then the dictionary
            val extra = (likely.filter { it != lower && d.contains(it) } + personal.filter { it.startsWith(lower) } +
                hintWords.filter { it.startsWith(lower) })
            main.post {
                if (seq != suggestSeq) return@post
                cachedWord = word
                cachedAuto = auto
                val list = ArrayList<String>()
                list.add(if (known || auto == null) word else "\"$word\"")
                var bold = -1
                if (expansion != null) {
                    list.add(expansion)
                    bold = 1
                } else if (auto != null && prefs.autocorrect && !rejected.contains(lower)) {
                    list.add(matchCase(auto.word, word))
                    bold = 1
                }
                for (s in extra + comps) {
                    val m = matchCase(s, word)
                    if (list.size < 3 && list.none { it.equals(m, ignoreCase = true) }) list.add(m)
                }
                shown = list
                shownIsClip = false
                kv?.setSuggestions(if (list.size > 1 || auto != null || expansion != null) list else emptyList(), bold)
            }
        }
    }

    private fun showClipOrNothing() {
        val v = kv ?: return
        val clip = clipText
        if (clip != null && System.currentTimeMillis() - clipTime < 60_000 && !isPassword) {
            shown = listOf(clip)
            shownIsClip = true
            val preview = clip.replace('\n', ' ').take(28)
            v.setSuggestions(listOf("📋 $preview"), -1)
        } else {
            shownIsClip = false
            v.setSuggestions(emptyList(), -1)
        }
    }

    private fun pickSuggestion(index: Int) {
        val ic = currentInputConnection ?: return
        if (shownIsClip) {
            shown.firstOrNull()?.let { ic.commitText(it, 1) }
            clipTime = 0
            afterEdit()
            return
        }
        val choice = shown.getOrNull(index)?.removeSurrounding("\"") ?: return
        if (shownIsEmail) {
            // the address replaces what's typed of it
            val token = Emails.token(ic.getTextBeforeCursor(80, 0)?.toString() ?: "")
            ic.beginBatchEdit()
            if (token.isNotEmpty()) ic.deleteSurroundingText(token.length, 0)
            ic.commitText(choice, 1)
            ic.endBatchEdit()
            later { learner.breakWord() }
            afterEdit()
            return
        }
        if (shownIsNext) {
            // a predicted word or phrase after the space already typed
            learnPhrase("", choice)
            later { learner.breakWord() }
            ic.commitText("$choice ", 1)
            autoSpace = true
            revert = null
            afterEdit()
            return
        }
        val word = currentWord(ic)
        if (shownIsSwipe) {
            later { learner.breakWord() }
            ic.beginBatchEdit()
            if (word.isNotEmpty()) ic.deleteSurroundingText(word.length, 0)
            ic.commitText(choice, 1)
            ic.endBatchEdit()
            val sw = swiped
            if (sw != null && !sw.settled) {
                // picked from the row: what this swipe (and any it replaced) meant
                val changed = !choice.equals(sw.offered, ignoreCase = true)
                teachSwipe(sw, choice, strong = changed)
                if (canTrack()) engine.behavior.swipe(if (changed) TypingStats.SWIPE_PICKED else TypingStats.SWIPE_KEPT)
            } else if (sw != null && !choice.equals(sw.word, ignoreCase = true) && canLearnSwipes()) {
                // picked again: the earlier pick was wrong too
                sw.trace?.let { learnSwipe(it, choice.lowercase(), sw.word.lowercase(), true) }
            }
            swiped = sw?.copy(word = choice, settled = true, fixes = emptyList())
            afterEdit()
            return
        }
        if (index == 0) {
            rejected.add(choice.lowercase())
            prefs.addPersonalWord(choice)
        }
        wordDone(word, choice)
        ic.beginBatchEdit()
        if (word.isNotEmpty()) ic.deleteSurroundingText(word.length, 0)
        ic.commitText("$choice ", 1)
        ic.endBatchEdit()
        autoSpace = true
        revert = null
        afterEdit()
    }

    // ------------------------------------------------------------------ clipboard

    private fun onClipChanged() {
        if (!prefs.clipboardHistory) return
        try {
            val cm = getSystemService(ClipboardManager::class.java) ?: return
            val clip = cm.primaryClip ?: return
            val desc = clip.description
            val sensitive = desc?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
            if (clip.itemCount == 0) return
            val text = clip.getItemAt(0).coerceToText(this)?.toString() ?: return
            if (text.isBlank()) return
            clipText = text
            clipTime = System.currentTimeMillis()
            if (!sensitive) clips.add(text)
            main.post { requestSuggestions() }
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------ panels

    /**
     * A panel is never taller than the keyboard: it sits below the toolbar and gets
     * keyboard height minus toolbar height explicitly (MATCH_PARENT before the first
     * measure), so the cap holds even if the root is measured taller.
     */
    private fun showPanel(view: View) {
        val host = panelHost ?: return
        host.removeAllViews()
        val v = kv
        val cappedH = if (v != null && v.height > 0) (v.height - v.stripH.toInt()).coerceAtLeast(1) else null
        host.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            cappedH ?: ViewGroup.LayoutParams.MATCH_PARENT,
        ).apply { topMargin = v?.stripH?.toInt() ?: 0 }
        host.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        host.visibility = View.VISIBLE
        panelOpen = true
        kv?.keysHidden = true
        kv?.requestLayout()
    }

    private fun hidePanel() {
        val host = panelHost ?: return
        if (!panelOpen && host.visibility != View.VISIBLE) return
        host.removeAllViews()
        host.visibility = View.GONE
        panelOpen = false
        kv?.keysHidden = false
        kv?.requestLayout()
    }

    private fun emojiRecents(): List<String> =
        prefs.sp.getString("emojiRecent", "")!!.split(' ').filter { it.isNotEmpty() }

    /** The emoji picker in place of the keys: every kind of emoji in one grid, with search. */
    private fun showEmojiPanel() {
        endEmojiSearch(backToPanel = false)
        val data = loadEmoji() ?: return
        val t = KbTheme.from(this, prefs)
        showPanel(EmojiPanel(this, t, data, emojiRecents(),
            onEmoji = { e -> typeEmoji(e) },
            onBack = { hidePanel() },
            onDelete = { onDelete(null, false) },
            onSpace = { currentInputConnection?.commitText(" ", 1) },
            onSearch = { startEmojiSearch() },
        ))
    }

    private fun typeEmoji(e: String) {
        currentInputConnection?.commitText(e, 1)
        val list = (listOf(e) + emojiRecents().filter { it != e }).take(32)
        prefs.sp.edit().putString("emojiRecent", list.joinToString(" ")).apply()
        feedback(KeyKind.CHAR)
    }

    /**
     * The bar over the toolbar while searching emoji: ✕ (back to the picker), the words typed so
     * far, and the matches, best first, to tap. The keys type into it.
     */
    private fun buildEmojiBar(v: KeyboardView): LinearLayout {
        val dens = resources.displayMetrics.density
        fun px(f: Float) = (f * dens).toInt()
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(px(4f), px(3f), px(4f), px(3f))
            isClickable = true // nothing under it gets the taps
        }
        val close = TextView(this).apply {
            text = "✕"
            textSize = 17f
            gravity = Gravity.CENTER
            setOnClickListener { endEmojiSearch(backToPanel = true) }
        }
        bar.addView(close, LinearLayout.LayoutParams((v.stripH * 0.9f).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))
        val query = TextView(this).apply {
            textSize = 15f
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.START
            setPadding(px(12f), 0, px(12f), 0)
        }
        bar.addView(query, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.36f))
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val results = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        scroll.addView(results, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        bar.addView(scroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.64f).apply { leftMargin = px(4f) })
        emojiBarQuery = query
        emojiBarResults = results
        emojiBarScroll = scroll
        return bar
    }

    private fun startEmojiSearch() {
        val bar = emojiBar ?: return
        if (loadEmoji() == null) return
        hidePanel()
        emojiQuery = StringBuilder()
        if (page != Page.LETTERS) {
            page = Page.LETTERS
            kv?.setCaps(Pages.forPage(page))
            kv?.lettersPage = true
        }
        kv?.swipeTyping = false
        // the bar sits over the toolbar; autofill chips (drawn above everything) step aside
        inlineScroll?.visibility = View.GONE
        val t = KbTheme.from(this, prefs)
        val dens = resources.displayMetrics.density
        bar.background = GradientDrawable().apply {
            setColor(t.panel)
            cornerRadius = 14 * dens
        }
        (bar.getChildAt(0) as? TextView)?.setTextColor(t.text)
        emojiBarQuery?.background = GradientDrawable().apply {
            setColor(t.key)
            cornerRadius = 12 * dens
        }
        bar.visibility = View.VISIBLE
        updateEmojiSearch()
        kv?.requestLayout()
    }

    private fun updateEmojiSearch() {
        val q = emojiQuery ?: return
        val data = emojiData ?: return
        val t = KbTheme.from(this, prefs)
        val words = q.toString()
        emojiBarQuery?.apply {
            text = if (words.isEmpty()) "🔍 Search emoji" else "$words▏"
            setTextColor(if (words.isEmpty()) t.textDim else t.text)
        }
        val found = if (words.isBlank()) emojiRecents().take(24) else data.search(words, 48)
        emojiFirst = found.firstOrNull()
        val row = emojiBarResults ?: return
        row.removeAllViews()
        val dens = resources.displayMetrics.density
        if (found.isEmpty()) {
            row.addView(TextView(this).apply {
                text = if (words.isBlank()) "Type to search" else "No emoji for \u201c${words.trim()}\u201d"
                textSize = 13.5f
                setTextColor(t.textDim)
                setPadding((8 * dens).toInt(), 0, 0, 0)
            })
        }
        for (e in found) {
            row.addView(TextView(this).apply {
                text = e
                textSize = 25f
                gravity = Gravity.CENTER
                setPadding((7 * dens).toInt(), 0, (7 * dens).toInt(), 0)
                setOnClickListener { typeEmoji(e) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        emojiBarScroll?.scrollTo(0, 0)
    }

    /** Leaves emoji search: back to the picker, or (the field changed, say) just away. */
    private fun endEmojiSearch(backToPanel: Boolean) {
        if (emojiQuery == null) return
        emojiQuery = null
        emojiFirst = null
        emojiBar?.visibility = View.GONE
        kv?.swipeTyping = prefs.swipeTyping && !isPassword
        if ((inlineRow?.childCount ?: 0) > 0) inlineScroll?.visibility = View.VISIBLE
        kv?.requestLayout()
        if (backToPanel) showEmojiPanel()
    }

    /** A key while searching emoji: letters type the words; true when it was used. */
    private fun emojiSearchKey(kind: KeyKind, text: String?): Boolean {
        val q = emojiQuery ?: return false
        when (kind) {
            KeyKind.CHAR -> q.append((text ?: "").lowercase())
            KeyKind.SPACE -> if (q.isNotEmpty() && q.last() != ' ') q.append(' ')
            KeyKind.ENTER -> emojiFirst?.let { typeEmoji(it) }
            KeyKind.EMOJI -> {
                endEmojiSearch(backToPanel = true)
                return true
            }
            KeyKind.DELETE -> if (q.isNotEmpty()) q.setLength(q.length - 1)
            else -> return false
        }
        updateEmojiSearch()
        return true
    }

    private fun toggleClipboardPanel() {
        if (panelOpen) {
            hidePanel()
            return
        }
        endEmojiSearch(backToPanel = false)
        val t = KbTheme.from(this, prefs)
        // pastes what's on the clipboard now (not offered in a password field)
        val pasteNow: (() -> Unit)? = if (isPassword) null else fun() { if (pasteClipboardNow()) hidePanel() }
        showPanel(ClipboardPanel(this, t, clips,
            onPick = { text ->
                currentInputConnection?.commitText(text, 1)
                hidePanel()
            },
            onPasteNow = pasteNow,
            onBack = { hidePanel() },
        ))
    }

    /**
     * Paste the current clipboard text straight from the ClipboardManager (not
     * the cached clipText, so it is fresh). Refuses password fields, blank
     * clips, and clips marked sensitive; never touches ClipStore history.
     * Returns false when there is nothing safe to paste.
     */
    private fun pasteClipboardNow(): Boolean {
        if (isPassword) return false
        val ic = currentInputConnection ?: return false
        val text = try {
            val cm = getSystemService(ClipboardManager::class.java) ?: return false
            val clip = cm.primaryClip ?: return false
            if (clip.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true) return false
            if (clip.itemCount == 0) return false
            clip.getItemAt(0).coerceToText(this)?.toString()
        } catch (_: Exception) {
            null
        } ?: return false
        if (text.isBlank()) return false
        ic.commitText(text, 1)
        clipTime = 0 // the strip clip suggestion goes away once pasted
        afterEdit()
        return true
    }

    // ------------------------------------------------------------------ autofill (passwords, addresses…)

    /**
     * Android asks this when a field the autofill service (a password manager) can fill gets
     * focus: the size and look of the chips it should send for the toolbar. Null (the setting
     * off) tells it the keyboard shows none, so Android shows its own pop-up under the field.
     */
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (!prefs.inlineAutofill) {
            noteAutofill("autofill field · chips off in Settings, so Android's pop-up is used")
            return null
        }
        val t = KbTheme.from(this, prefs)
        val dens = resources.displayMetrics.density
        fun px(v: Float) = (v * dens).toInt()
        return try {
            // chips look like keys: white on the light theme, key grey on the dark one
            val chipBg = Icon.createWithResource(this, if (t.dark) R.drawable.chip_bg else R.drawable.chip_bg_light)
            val style = InlineSuggestionUi.newStyleBuilder()
                .setSingleIconChipStyle(ViewStyle.Builder().setBackground(chipBg).setPadding(px(8f), 0, px(8f), 0).build())
                .setChipStyle(ViewStyle.Builder().setBackground(chipBg).setPadding(px(12f), 0, px(12f), 0).build())
                .setStartIconStyle(ImageViewStyle.Builder().setLayoutMargin(0, 0, px(6f), 0).build())
                .setTitleStyle(TextViewStyle.Builder().setLayoutMargin(0, 0, px(4f), 0).setTextColor(t.text).setTextSize(15f).build())
                .setSubtitleStyle(TextViewStyle.Builder().setLayoutMargin(0, 0, px(4f), 0).setTextColor(t.textDim).setTextSize(12f).build())
                .setEndIconStyle(ImageViewStyle.Builder().setLayoutMargin(0, 0, 0, 0).build())
                .build()
            val styles = UiVersions.newStylesBuilder().addStyle(style).build()
            val h = px(INLINE_CHIP_DP)
            val spec = InlinePresentationSpec.Builder(Size(px(48f), h), Size(px(420f), h)).setStyle(styles).build()
            val req = InlineSuggestionsRequest.Builder(listOf(spec)).setMaxSuggestionCount(6).build()
            noteAutofill("autofill field · chips requested, no answer from the service")
            req
        } catch (e: Exception) {
            noteAutofill("autofill field · couldn't set up the chips (${e.javaClass.simpleName})")
            null
        }
    }

    /**
     * The autofill service's answer. Every chip is drawn by the service; they are all inflated
     * first and then shown together, in the order sent (saved logins first, the service's own
     * pinned button last). An answer that arrives before the keyboard's views exist waits for them.
     */
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        val list = response.inlineSuggestions
        if (list.isEmpty()) {
            clearInline()
            return true
        }
        val seq = ++inlineSeq
        val pinned = list.count { it.info.isPinned }
        val n = list.size - pinned
        val what = if (n == 0) "only its own button" else "$n suggestion${if (n == 1) "" else "s"}"
        noteAutofill("autofill field · the service sent $what", replace = true)
        if (inlineRow == null) {
            inlinePending = list
            return true
        }
        showInline(list, seq)
        return true
    }

    private fun showInline(list: List<InlineSuggestion>, seq: Int) {
        val row = inlineRow ?: return
        val scroll = inlineScroll ?: return
        val h = (INLINE_CHIP_DP * resources.displayMetrics.density).toInt()
        val ordered = list.filter { !it.info.isPinned } + list.filter { it.info.isPinned }
        val views = arrayOfNulls<View>(ordered.size)
        var waiting = ordered.size
        var done = false
        fun attach() {
            if (done || seq != inlineSeq) return
            done = true
            row.removeAllViews()
            val m = (3 * resources.displayMetrics.density).toInt()
            val shown = views.filterNotNull()
            for (v in shown) {
                row.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h).apply { setMargins(m, 0, m, 0) })
            }
            if (shown.isEmpty()) {
                noteAutofill("autofill field · the service sent ${ordered.size}, but none could be drawn", replace = true)
                scroll.visibility = View.GONE
                return
            }
            scroll.scrollTo(0, 0)
            scroll.visibility = View.VISIBLE
            kv?.setSuggestions(emptyList(), -1)
            kv?.requestLayout()
        }
        for ((i, s) in ordered.withIndex()) {
            try {
                s.inflate(this, Size(ViewGroup.LayoutParams.WRAP_CONTENT, h), mainExecutor) { view ->
                    views[i] = view
                    if (--waiting <= 0) attach()
                }
            } catch (_: Exception) {
                if (--waiting <= 0) attach()
            }
        }
        // a chip the service never draws doesn't hold up the others
        main.postDelayed({ attach() }, 1500)
    }

    private fun clearInline() {
        inlineSeq++
        inlinePending = null
        inlineRow?.removeAllViews()
        if (inlineScroll?.visibility == View.VISIBLE) {
            inlineScroll?.visibility = View.GONE
            kv?.requestLayout()
        }
    }

    /** One line in Settings' autofill check: when, which app, what happened. */
    private fun noteAutofill(what: String, replace: Boolean = false) {
        try {
            val pkg = currentInputEditorInfo?.packageName
            val app = pkg?.let {
                try {
                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(it, 0)).toString()
                } catch (_: Exception) {
                    it
                }
            } ?: "an app"
            val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())
            prefs.noteAutofill("$time · $app · $what", replace)
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------ strip

    override fun onStrip(action: KeyboardView.StripAction, index: Int) {
        feedback(KeyKind.CHAR)
        when (action) {
            KeyboardView.StripAction.MODE -> {
                hidePanel()
                cycleMode()
            }
            KeyboardView.StripAction.CLIPBOARD -> toggleClipboardPanel()
            // the view sends the mic through onMicDown/onMicUp; this arm is a fallback
            KeyboardView.StripAction.MIC -> onMicDown()
            KeyboardView.StripAction.SUGGESTION -> pickSuggestion(index)
            KeyboardView.StripAction.SETTINGS -> openActivity(SettingsActivity::class.java, null)
            KeyboardView.StripAction.HIDE -> requestHideSelf(0)
            KeyboardView.StripAction.DICT_CANCEL -> dictation.cancel()
            KeyboardView.StripAction.DICT_DONE -> dictation.finish()
            KeyboardView.StripAction.NOTICE -> {
                kv?.setNotice(null)
                if (noticeIsUpdate) {
                    noticeIsUpdate = false
                    openActivity(SettingsActivity::class.java, SettingsActivity.EXTRA_SHOW_UPDATE)
                    return
                }
                val wasUndo = noticeIsUndo
                noticeIsUndo = false
                if (wasUndo && engine.canUndo && engine.undoTune()) {
                    pushLayout()
                    kv?.setNotice("Restored the previous fit")
                    main.postDelayed({ kv?.setNotice(null) }, 2000)
                }
            }
            KeyboardView.StripAction.CALIBRATE -> openActivity(SetupActivity::class.java, null)
            KeyboardView.StripAction.SWAP_SIDE -> setMode(if (engine.mode == Mode.ONE_RIGHT) Mode.ONE_LEFT else Mode.ONE_RIGHT)
            KeyboardView.StripAction.TWO_THUMBS -> setMode(ErgoEngine.defaultMode(engine.display))
        }
    }

    private fun cycleMode() {
        val cycle = ErgoEngine.modeCycle(engine.display)
        val i = cycle.indexOf(engine.mode)
        setMode(cycle[(i + 1) % cycle.size])
    }

    private fun modeLabel(m: Mode) = when (m) {
        Mode.FULL -> "Curved"
        Mode.SPLIT -> "Split"
        Mode.ONE_RIGHT -> "Right thumb"
        Mode.ONE_LEFT -> "Left thumb"
    }

    /** The layout to go back to if the one just opened fails to lay out, draw or take a touch. */
    private var fallbackMode: Mode? = null
    private var recovering = false

    private fun setMode(m: Mode) {
        val before = engine.mode
        CrashLog.note("layout button: ${before.name} -> ${m.name}")
        try {
            engine.save()
            prefs.setModeFor(engine.posture.id, m.name)
            engine.refresh(reserveMm)
            pushLayout()
            fallbackMode = before
        } catch (e: Throwable) {
            // never take the keyboard down: report it and go back to the layout that worked
            CrashLog.record(this, "opening the ${modeLabel(m)} layout failed; went back to ${modeLabel(before)}", e)
            restoreMode(before)
            return
        }
        kv?.setNotice("${modeLabel(m)} layout")
        noticeIsUndo = false
        main.postDelayed({ kv?.setNotice(null) }, 1500)
    }

    /** Back to [m] after a layout failed, reloading it from what was saved. */
    private fun restoreMode(m: Mode) {
        recovering = true
        try {
            prefs.setModeFor(engine.posture.id, m.name)
            engine.refresh(reserveMm, force = true)
            pushLayout()
        } catch (e: Throwable) {
            CrashLog.record(this, "going back to the ${modeLabel(m)} layout failed too", e)
        } finally {
            recovering = false
        }
        kv?.setNotice("That layout hit an error - went back. Report saved in Settings")
        noticeIsUndo = false
        main.postDelayed({ kv?.setNotice(null) }, 3500)
    }

    override fun onViewFailure(where: String, e: Throwable) {
        CrashLog.record(this, "the keyboard failed $where in the ${modeLabel(engine.mode)} layout", e)
        val back = fallbackMode
        if (!recovering && back != null && back != engine.mode) {
            fallbackMode = null
            main.post { restoreMode(back) }
        }
    }

    private fun openActivity(cls: Class<*>, extra: String?) {
        val i = Intent(this, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (extra != null) i.putExtra(extra, true)
        try {
            startActivity(i)
        } catch (_: Exception) {
        }
        requestHideSelf(0)
    }

    // ------------------------------------------------------------------ dictation

    override fun onMicDown() {
        if (isPassword) {
            kv?.setNotice("Voice input is off in password fields")
            main.postDelayed({ kv?.setNotice(null) }, 2000)
            return
        }
        if (dictation.active) {
            micStartedByPress = false
            dictation.finish()
        } else {
            micStartedByPress = true
            dictation.start()
        }
    }

    override fun onMicUp(heldMs: Long) {
        // press-and-hold = push to talk; a quick tap keeps listening until tapped again
        if (micStartedByPress && heldMs > 450 && dictation.state == Dictation.State.LISTENING) dictation.finish()
        micStartedByPress = false
    }

    override fun dictationState(state: Dictation.State, line: String?) {
        val v = kv ?: return
        v.micState = when (state) {
            Dictation.State.LISTENING -> KeyboardView.MicState.LISTENING
            Dictation.State.WORKING -> KeyboardView.MicState.WORKING
            else -> if (isPassword) KeyboardView.MicState.DISABLED else KeyboardView.MicState.IDLE
        }
        if (line != null) dictLine = line
        when (state) {
            Dictation.State.LISTENING, Dictation.State.WORKING -> v.setDictation(dictLine, 0f)
            Dictation.State.ERROR -> {
                v.setDictation(null, 0f)
                v.setNotice(line)
            }
            Dictation.State.IDLE -> {
                v.setDictation(null, 0f)
                v.setNotice(null)
            }
        }
        v.requestLayout()
    }

    override fun dictationLevel(level: Float) {
        val v = kv ?: return
        if (dictation.state == Dictation.State.LISTENING) v.setDictation(dictLine, level)
    }

    override fun dictationResult(text: String, replaceSelection: Boolean) {
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        if (replaceSelection) {
            ic.commitText(text, 1)
        } else {
            val sel = ic.getSelectedText(0)
            val before = if (sel.isNullOrEmpty()) ic.getTextBeforeCursor(1, 0)?.toString() ?: "" else ""
            val needsSpace = before.isNotEmpty() && !before[0].isWhitespace() && before[0] !in "([{\"'“‘/" &&
                text.firstOrNull()?.let { it.isLetterOrDigit() || it in "([{\"'“‘" } == true
            ic.commitText((if (needsSpace) " " else "") + text, 1)
        }
        ic.endBatchEdit()
        autoSpace = false
        revert = null
        afterEdit()
    }

    override fun dictationContext(): DictationContext {
        val ic = currentInputConnection
        val info = currentInputEditorInfo
        val before = ic?.getTextBeforeCursor(800, 0)?.toString() ?: ""
        val sel = ic?.getSelectedText(0)?.toString() ?: ""
        return DictationContext(before, sel, info?.packageName ?: "", info?.hintText?.toString() ?: "")
    }

    override fun switchToVoiceIme(): Boolean {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return false
        try {
            @Suppress("DEPRECATION")
            val map = imm.shortcutInputMethodsAndSubtypes
            for ((info, subtypes) in map) {
                for (st in subtypes) {
                    if (st.mode == "voice") {
                        switchInputMethod(info.id, st)
                        return true
                    }
                }
            }
            for (info in imm.enabledInputMethodList) {
                for (st in imm.getEnabledInputMethodSubtypeList(info, true)) {
                    if (st.mode == "voice") {
                        switchInputMethod(info.id, st)
                        return true
                    }
                }
            }
        } catch (_: Exception) {
        }
        return false
    }

    override fun requestMicPermission() {
        openActivity(SettingsActivity::class.java, SettingsActivity.EXTRA_REQUEST_MIC)
    }

    @Suppress("unused")
    private val transparent = Color.TRANSPARENT
}
