package com.garrietta.crescent

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Region
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import com.garrietta.crescent.core.Emails
import com.garrietta.crescent.core.ShiftKey
import com.garrietta.crescent.core.TypingStats
import com.garrietta.crescent.data.Clip
import com.garrietta.crescent.data.Clips
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.design.Theme
import com.garrietta.crescent.dictation.Dictation
import com.garrietta.crescent.dictation.DictationContext
import com.garrietta.crescent.ime.ClipWatch
import com.garrietta.crescent.ime.InlineAutofill
import com.garrietta.crescent.ime.Upkeep
import com.garrietta.crescent.input.Editor
import com.garrietta.crescent.input.Feedback
import com.garrietta.crescent.input.Field
import com.garrietta.crescent.input.Learning
import com.garrietta.crescent.input.MotionSensor
import com.garrietta.crescent.input.SwipeTrace
import com.garrietta.crescent.input.Typist
import com.garrietta.crescent.keyboard.Board
import com.garrietta.crescent.keyboard.Command
import com.garrietta.crescent.keyboard.KeyKind
import com.garrietta.crescent.keyboard.KeyboardDeck
import com.garrietta.crescent.keyboard.KeyboardView
import com.garrietta.crescent.keyboard.SceneKey
import com.garrietta.crescent.keyboard.Tool
import com.garrietta.crescent.keyboard.Touch
import com.garrietta.crescent.keyboard.WordLineView
import com.garrietta.crescent.layout.LayoutEngine
import com.garrietta.crescent.layout.LayoutRepository
import com.garrietta.crescent.layout.Mode
import com.garrietta.crescent.layout.Ready
import com.garrietta.crescent.layout.Screen
import com.garrietta.crescent.panels.ClipPanel
import com.garrietta.crescent.panels.EmojiPanel
import com.garrietta.crescent.panels.LayoutPanel
import com.garrietta.crescent.panels.Panel
import com.garrietta.crescent.panels.Tones
import com.garrietta.crescent.suggest.Fix
import com.garrietta.crescent.suggest.Language
import com.garrietta.crescent.suggest.Request
import com.garrietta.crescent.suggest.Suggestion
import com.garrietta.crescent.suggest.Suggestions

/**
 * The keyboard service. It owns the parts and passes things between them:
 *
 *  touches -> [KeyboardView] -> [Typist] -> [Editor] -> the app
 *                 |                |
 *             [Learning]      [Language] -> the word line
 *
 * and [LayoutRepository] hands it a keyboard for each screen and layout, made in the background.
 * What each part decides is in that part; what is here is only who talks to whom.
 */
class CrescentIME : InputMethodService(), KeyboardView.Keys, WordLineView.Actions, Dictation.Host {

    private lateinit var prefs: Prefs
    private lateinit var repo: LayoutRepository
    private lateinit var language: Language
    private lateinit var sensors: MotionSensor
    private lateinit var learning: Learning
    private lateinit var dictation: Dictation
    private lateinit var clipboard: ClipWatch
    private lateinit var feedback: Feedback
    private lateinit var autofill: InlineAutofill
    private lateinit var upkeep: Upkeep

    private val main = Handler(Looper.getMainLooper())
    private val editor = Editor { currentInputConnection }
    private var deck: KeyboardDeck? = null
    private var ready: Ready? = null
    private var field = Field.NONE
    private var board = Board.LETTERS

    // ------------------------------------------------------------------ typing, wired up

    private val typist: Typist = Typist(editor, object : Typist.Rules {
        override val autocorrect get() = prefs.autocorrect
        override val autoCap get() = prefs.autoCap && board == Board.LETTERS
        override val doubleSpacePeriod get() = prefs.doubleSpacePeriod
        override val wordField get() = field.words
        override val capField get() = field.autoCap
        override val plainField get() = field.password || field.training
    }, object : Typist.Words {
        override fun fix(word: String, before: String): Fix? = language.fix(word, before, learning.trail(word))
        override fun known(word: String) = language.known(word) || mine(word)
        override fun mine(word: String) = word.lowercase() in prefs.personalWords()
        override fun keep(word: String) { if (!field.secret) prefs.addPersonalWord(word) }
    }, object : Typist.Listener {
        override fun onShift() { deck?.keys?.shift = shiftState() }
        override fun onEdited() = refreshWords()
        override fun onWord(typed: String, result: String, before: String) {
            if (field.password || field.training) return
            if (!field.secret) language.learn(result, before)
            if (typed.isNotEmpty()) learning.word(typed, result, language.known(result) || result.lowercase() in prefs.personalWords())
        }
        override fun onBreak() = learning.broken()
        override fun onLetterDeleted(time: Long) = learning.deletedLetter(deck?.scene, lastDelete, time, field)
        override fun onReverted() = learning.reverted()
        override fun onSwipeOutcome(outcome: Typist.SwipeOutcome) {
            if (field.secret || field.training) return
            ready?.engine?.behavior?.swipe(when (outcome) {
                Typist.SwipeOutcome.KEPT -> TypingStats.SWIPE_KEPT
                Typist.SwipeOutcome.PICKED -> TypingStats.SWIPE_PICKED
                Typist.SwipeOutcome.REDONE -> TypingStats.SWIPE_REDONE
            })
        }
        override fun onSwipeMeant(trace: SwipeTrace, word: String, rejected: String?, strong: Boolean) {
            if (prefs.swipeLearning && !field.secret && !field.training) language.learnSwipe(trace, word, rejected, strong)
        }
    })

    /** What shift shows: only letters have capitals. */
    /** Looking for an emoji is no sentence: there the letters are small, and the text's own shift waits. */
    private fun shiftState(): ShiftKey.State = if (emojiQuery != null) ShiftKey.State.OFF else typist.shift.state()

    // ------------------------------------------------------------------ life

    /** How the very first keyboard went, ms, for anyone measuring: adb logcat -s Crescent. */
    private var serviceMs = 0L
    private var viewMs = 0L
    private var askedAt = 0L

    override fun onCreate() {
        val t = SystemClock.elapsedRealtime()
        super.onCreate()
        CrashLog.install(this)
        prefs = Prefs(this)
        repo = LayoutRepository(this, prefs)
        language = Language(this, prefs)
        sensors = MotionSensor(this)
        learning = Learning(sensors, { ready?.engine }) { deck?.keys?.setModels(it) }
        dictation = Dictation(this, prefs, this)
        clipboard = ClipWatch(this, prefs, Clips.of(this, prefs)) { main.post { refreshWords() } }
        feedback = Feedback(this, prefs)
        autofill = InlineAutofill(this, prefs, { deck }, ::loginRoom, { emojiQuery == null }) { shown ->
            if (!shown) refreshWords() else deck?.line?.setWords(Suggestions.NONE)
        }
        upkeep = Upkeep(this, prefs)
        clipboard.start()
        // both start now, side by side, so they are ready by the time the window is
        language.load { refreshWords() }
        screen().let { repo.warm(it, repo.modeFor(it)) }
        serviceMs = SystemClock.elapsedRealtime() - t
    }

    override fun onDestroy() {
        clipboard.stop()
        dictation.release()
        sensors.stop()
        ready?.engine?.save()
        language.close()
        repo.close()
        upkeep.close()
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode() = false

    /** The glass as it is now. */
    private fun screen(): Screen = deck?.let { Screen.of(this, it.navPx, it.placedWidth, it.placedX) } ?: Screen.of(this)

    override fun onCreateInputView(): View {
        val t = SystemClock.elapsedRealtime()
        val d = KeyboardDeck(this, this, this)
        deck = d
        edgeToEdge()
        d.setTheme(Theme.from(this, prefs))
        d.keys.arcTools = Tool.arc(prefs.arcTools)
        d.onGlass = { main.post { if (deck === d) open(travel = false) } }
        val s = screen()
        d.expectedHeight = prefs.lastHeight(s.posture.id)
        val mode = repo.modeFor(s)
        val r = repo.cached(s, mode) ?: repo.openNow(s, mode, FIRST_WAIT_MS)
        if (r != null) use(r, false) else open(travel = false)
        autofill.viewReady()
        if (viewMs == 0L) {
            viewMs = SystemClock.elapsedRealtime() - t
            askedAt = t
        }
        return d
    }

    private fun timeFirst(d: View) {
        val asked = askedAt
        if (asked == 0L) return
        askedAt = 0L
        d.viewTreeObserver.registerFrameCommitCallback {
            Log.i("Crescent", "first keyboard: service $serviceMs ms, view $viewMs ms, on the glass ${SystemClock.elapsedRealtime() - asked} ms after it was asked for")
        }
    }

    /**
     * One window mode, set before the window is ever shown: the keyboard runs down behind the
     * navigation bar on every layout. (Switching this per layout used to leave the whole window
     * hanging below the screen's edge.)
     */
    private fun edgeToEdge() {
        val w = window?.window ?: return
        try {
            w.setDecorFitsSystemWindows(false)
            @Suppress("DEPRECATION")
            w.navigationBarColor = Color.TRANSPARENT
            w.isNavigationBarContrastEnforced = false
        } catch (_: Exception) {
        }
        navIcons()
    }

    private fun navIcons() {
        try {
            window?.window?.insetsController?.setSystemBarsAppearance(
                if (Theme.from(this, prefs).palette.dark) 0 else WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            )
        } catch (_: Exception) {
        }
    }

    private var openedVersion = -1

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val was = field
        field = Field.of(info, packageName)
        editor.begin(info)
        feedback.refresh()
        val d = deck ?: return
        val theme = Theme.from(this, prefs)
        if (d.theme?.key != theme.key) {
            d.setTheme(theme)
            navIcons()
        }
        d.keys.apply {
            arcTools = Tool.arc(prefs.arcTools)
            showHints = prefs.showHints
            smartTouch = prefs.smartTouch
            swipeTyping = prefs.swipeTyping && !field.password
            touch.arcHoldMs = prefs.arcHoldMs.toLong()
            touch.cursorOn = prefs.cursorSlide
            touch.deleteOn = prefs.deleteSlide && !field.password
            selecting = false
            setEnter(field.enterText, field.enterIcon)
        }
        d.overlay.showPressed = prefs.keyPopup && !field.password
        d.line.apply {
            setTools(false)
            micOff = field.password
            setVoice(WordLineView.Voice.OFF, "")
        }
        endEmojiSearch()
        // the same field asking again (its action changed, say) keeps the page that is open
        if (!restarting || was.board != field.board) {
            board = field.board
            d.closePanel()
        }
        typist.begin()
        language.refresh()
        if (openedVersion != prefs.ergoVersion) {
            // Settings, setup or a typing test changed the fit
            if (openedVersion >= 0) repo.forget()
            openedVersion = prefs.ergoVersion
        }
        open(travel = false)
        greet()
        sensors.wanted = field.training || prefs.learning && !field.secret
        sensors.wake()
        refreshWords()
        timeFirst(d)
    }

    override fun onFinishInput() {
        super.onFinishInput()
        autofill.clear()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        typist.end()
        rememberAddress()
        dictation.cancel()
        sensors.stop()
        endEmojiSearch()
        deck?.apply {
            keys.touch.cancelAll()
            closePanel()
        }
        // hidden, not moving on: the chips go with the keyboard (Android sends them again when it is back)
        if (!finishingInput) autofill.clear()
        val r = ready
        learning.close {
            r ?: return@close
            val moved = upkeep.applyWaiting(r.engine)
            if (moved > 0) offer("AI review moved $moved keys", "Undo") { undoFit() }
            r.engine.refitShapes(repo.executor) {}
            r.engine.save()
            if (moved == 0) repo.tune(r) { now, n ->
                if (ready === r && !isInputViewShown) ready = now
                if (n > 0) offer(if (now.engine.even) "Fit tuned: the keyboard moved a little" else "Fit tuned: $n keys nudged", "Undo") { undoFit() }
            }
        }
        language.save()
        if (!field.training) upkeep.review({ ready?.engine }, { isInputViewShown }) { n -> offer("AI review moved $n keys", "Undo") { undoFit() } }
        upkeep.checkForUpdate()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        // folding makes new views; what was learned on the old screen is kept first
        ready?.engine?.save()
        super.onConfigurationChanged(newConfig)
    }

    override fun onUpdateSelection(os: Int, oe: Int, ns: Int, ne: Int, cs: Int, ce: Int) {
        super.onUpdateSelection(os, oe, ns, ne, cs, ce)
        if (sliding || movingCursor) {
            editor.onSelection(os, oe, ns, ne)
            return
        }
        if (editor.onSelection(os, oe, ns, ne)) {
            typist.cursorMoved()
            learning.broken()
            refreshWords()
        }
    }

    /** Between the pads of the split keyboard, touches go to the app behind. */
    override fun onComputeInsets(out: Insets) {
        super.onComputeInsets(out)
        val d = deck ?: return
        if (!d.isLaidOut) return
        val r: Region = d.touchRegion() ?: return
        val at = IntArray(2)
        d.getLocationInWindow(at)
        r.translate(at[0], at[1])
        out.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        out.touchableRegion.set(r)
    }

    // ------------------------------------------------------------------ which keyboard is showing

    /** Puts up the keyboard for this screen and [mode]; until it is made, the one showing stays usable. */
    private fun open(mode: Mode? = null, travel: Boolean, then: () -> Unit = {}) {
        val s = screen()
        val m = mode ?: repo.modeFor(s)
        // whatever is read from storage now has to find there what this one has learned
        ready?.let { if (repo.cached(s, m) !== it) it.engine.save() }
        repo.open(s, m, { r ->
            use(r, travel)
            then()
        }, { say("That layout couldn't be opened. A report is in Settings", WordLineView.Tone.BAD, 3500) })
    }

    private fun use(r: Ready, travel: Boolean) {
        val was = ready
        if (was !== r) {
            was?.engine?.save()
            ready = r
            language.setNeighbours(r.neighbours())
        }
        present(travel)
        deck?.scene?.let { prefs.setLastHeightIfChanged(r.screen.posture.id, it.height) }
        warmNext(r)
    }

    private fun Prefs.setLastHeightIfChanged(key: String, px: Int) { if (lastHeight(key) != px) setLastHeight(key, px) }

    /** The other layouts of this screen, made while nothing else is going on, so switching is instant. */
    private fun warmNext(r: Ready) {
        main.removeCallbacksAndMessages(WARM)
        var delay = 900L
        for (m in LayoutEngine.modeCycle(r.screen.display)) if (m != r.engine.mode) {
            main.postAtTime({ if (ready === r && isInputViewShown) repo.warm(r.screen, m) }, WARM, SystemClock.uptimeMillis() + delay)
            delay += 400
        }
    }

    private fun present(travel: Boolean = false) {
        val d = deck ?: return
        val r = ready ?: return
        try {
            d.show(r.scene(board, field.address), travel)
            d.keys.shift = shiftState()
            failures = 0
        } catch (e: Throwable) {
            CrashLog.record(this, "showing the ${r.engine.mode} layout failed", e)
        }
    }

    private fun setBoard(b: Board) {
        if (board == Board.EDIT && b != Board.EDIT) {
            deck?.keys?.selecting = false
            editor.endMove()
        }
        board = b
        deck?.closePanel()
        present()
        typist.updateShift()
        refreshWords()
    }

    private fun setMode(m: Mode) {
        val s = screen()
        CrashLog.note("layout: ${ready?.engine?.mode} -> $m")
        deck?.closePanel()
        open(m, travel = true) {
            // remembered only once it is really up
            prefs.setModeFor(s.posture.id, m.name)
            say(LayoutPanel.name(m), WordLineView.Tone.PLAIN, 1200)
        }
    }

    private var failures = 0

    /** Drawing or a touch failed: report it and go back to a keyboard made from scratch, never crash. */
    override fun onFailure(where: String, e: Throwable) {
        CrashLog.record(this, "the keyboard failed $where in the ${ready?.engine?.mode} layout", e)
        if (++failures > 2) return
        main.post {
            ready = null // whatever is wrong with it must not be saved over the one in storage
            repo.forget()
            open(travel = false)
        }
    }

    private fun undoFit() {
        val r = ready ?: return
        if (!r.engine.canUndo || !r.engine.undoTune()) return
        repo.forget()
        open(travel = true)
        say("Back to how it was", WordLineView.Tone.PLAIN, 1800)
    }

    // ------------------------------------------------------------------ messages

    private var noticeAction: (() -> Unit)? = null
    private var offered: Triple<String, String, () -> Unit>? = null

    private fun say(text: String, tone: WordLineView.Tone = WordLineView.Tone.PLAIN, ms: Long = 1600, action: (() -> Unit)? = null) {
        main.removeCallbacksAndMessages(NOTICE)
        noticeAction = action
        deck?.line?.setNotice(text, tone)
        main.postAtTime({ quiet() }, NOTICE, SystemClock.uptimeMillis() + ms)
    }

    private fun quiet() {
        main.removeCallbacksAndMessages(NOTICE)
        noticeAction = null
        if (deck?.line?.hasNotice == true) deck?.line?.setNotice(null)
    }

    /** Something to say the next time the keyboard opens. */
    private fun offer(text: String, verb: String, act: () -> Unit) { offered = Triple(text, verb, act) }

    private fun greet() {
        quiet()
        if (field.password || field.training) return
        val o = offered
        offered = null
        if (o != null) {
            say("${o.first}. ${o.second}", WordLineView.Tone.OFFER, 6000, o.third)
            return
        }
        upkeep.updateToMention()?.let { b ->
            say("Build $b is ready. Update", WordLineView.Tone.OFFER, 8000) { openActivity(SettingsActivity::class.java, SettingsActivity.EXTRA_SHOW_UPDATE) }
            return
        }
        if (!prefs.seen("arc")) {
            prefs.markSeen("arc")
            say("Hold space for your tools", WordLineView.Tone.LIVE, 6000)
        }
    }

    override fun onNotice() {
        val a = noticeAction
        quiet()
        a?.invoke()
    }

    // ------------------------------------------------------------------ the word line

    private fun refreshWords() {
        val d = deck ?: return
        if (emojiQuery != null || autofill.showing) return
        val word = if (field.password) "" else typist.word()
        val before = if (field.password) "" else editor.before(80)
        val sw = typist.swiped
        val fresh = clipboard.current()
        d.line.setClip(if (fresh != null && word.isEmpty() && (fresh.sensitive || !field.password)) preview(fresh) else null,
            if (fresh?.sensitive == true) R.drawable.ic_secret else R.drawable.ic_paste)
        if (d.line.hasNotice && word.isNotEmpty() && noticeAction == null && !sliding && !movingCursor) quiet()
        if (editor.hasSelection || board != Board.LETTERS || field.training) {
            d.line.setWords(Suggestions.NONE)
            return
        }
        // a fresh clip comes first in an empty spot; the next words come once it is used or old
        val clipFirst = fresh != null && word.isEmpty()
        language.suggest(Request(
            before = before, word = word,
            words = field.words && prefs.suggestions && !clipFirst,
            wantsEmail = field.wantsEmail, emailsAllowed = !field.password && !field.training && !clipFirst,
            nextWord = prefs.nextWord, emoji = prefs.emojiSuggestions, autocorrect = prefs.autocorrect,
            swiped = if (sw != null && word == sw.word) sw.options else null, swipedWord = sw?.word ?: "",
            hintWords = field.hintWords, taps = learning.trail(word), leftAlone = false,
        )) { s -> if (deck === d && emojiQuery == null) d.line.setWords(s) }
    }

    private fun preview(f: ClipWatch.Fresh): String = if (f.sensitive) "••••••••" else f.text.replace('\n', ' ').take(40)

    override fun onLineTouched() { deck?.keys?.let { feedback.key(it, KeyKind.CHAR) } }

    override fun onWord(s: Suggestion) {
        if (emojiQuery != null) return
        typist.pick(s)
    }

    /** Held: never offer it again, or keep it as a word of one's own. */
    override fun onWordHeld(s: Suggestion) {
        val w = s.insert
        when (s.kind) {
            Suggestion.Kind.EMAIL, Suggestion.Kind.EMOJI -> return
            Suggestion.Kind.TYPED -> {
                prefs.addPersonalWord(w)
                say("Kept “$w” as your word", WordLineView.Tone.PLAIN)
            }
            else -> if (!w.contains(' ')) say("Tap to stop suggesting “$w”", WordLineView.Tone.BAD, 4000) {
                prefs.blockWord(w)
                refreshWords()
            }
        }
        deck?.keys?.let { feedback.step(it) }
    }

    override fun onClip() {
        val f = clipboard.current() ?: return
        clipboard.used()
        val pic = f.picture
        if (pic != null) paste(pic) else typist.insert((if (f.sensitive) clipboard.now()?.toString() else f.text) ?: "")
        refreshWords()
    }

    private fun paste(c: Clip) {
        if (c.image == null) {
            typist.insert(c.text)
            return
        }
        clipboard.paste(c, field.pictures, { currentInputConnection }) { ok -> if (!ok) say("This app doesn't take pictures", WordLineView.Tone.PLAIN, 2200) }
    }

    // ------------------------------------------------------------------ keys

    private var lastDelete: Touch? = null
    /** Typed a symbol since the symbols page opened: space goes back to letters, as after a finished thought. */
    private var symbolTyped = false

    override fun onPress(key: SceneKey) { deck?.keys?.let { feedback.key(it, key.cap.kind) } }
    override fun onStep() { deck?.keys?.let { feedback.step(it) } }

    override fun letterPrior(): DoubleArray? = if (field.words || field.autoCap) language.letterPrior(editor.before(48)) else null

    override fun onTap(key: SceneKey, touch: Touch) {
        val cap = key.cap
        if (emojiSearchKey(cap.kind, cap.label)) return
        when (cap.kind) {
            KeyKind.CHAR -> {
                teach(key, touch, cap.label[0], board == Board.LETTERS && cap.isLetter)
                typist.type(cap.label)
                if (board != Board.LETTERS) symbolTyped = true
            }
            KeyKind.SPACE -> {
                teach(key, touch, ' ', false)
                typist.space(touch.time)
                if ((board == Board.SYMBOLS || board == Board.SYMBOLS_MORE) && symbolTyped && field.board == Board.LETTERS) setBoard(Board.LETTERS)
            }
            KeyKind.ENTER -> {
                teach(key, touch, '\n', false)
                rememberAddress()
                typist.enter()
            }
            KeyKind.SHIFT -> typist.tapShift(touch.time)
            KeyKind.SYMBOLS -> {
                symbolTyped = false
                setBoard(if (!field.board.fitted && board == Board.LETTERS) field.board else Board.SYMBOLS)
            }
            KeyKind.SYMBOLS_MORE -> setBoard(Board.SYMBOLS_MORE)
            KeyKind.LETTERS -> setBoard(Board.LETTERS)
            KeyKind.EMOJI -> openEmoji()
            KeyKind.COMMAND -> command(cap.command!!)
            KeyKind.FLIP -> setMode(if (ready?.engine?.mode == Mode.ONE_RIGHT) Mode.ONE_LEFT else Mode.ONE_RIGHT)
            KeyKind.WIDE -> setMode(LayoutRepository.wideMode(prefs, screen()))
            KeyKind.DELETE -> onDelete(touch, 0) // from TalkBack, which has no finger down
        }
    }

    private fun teach(key: SceneKey, touch: Touch, typed: Char, letter: Boolean) {
        deck?.scene?.let { learning.tap(it, key, touch, typed, letter, field) }
    }

    override fun onAlternate(key: SceneKey, text: String, touch: Touch) {
        if (emojiSearchKey(KeyKind.CHAR, text)) return
        teach(key, touch, text.firstOrNull() ?: ' ', false)
        typist.type(text)
    }

    override fun onDelete(touch: Touch, repeat: Int) {
        if (emojiSearchKey(KeyKind.DELETE, null)) return
        lastDelete = touch
        val now = SystemClock.uptimeMillis()
        if (repeat > 0) onStep()
        if (repeat > WORDS_AFTER) {
            // held this long, whole words go
            if (repeat % 3 == 0) editor.deleteBefore(maxOf(1, typist.lengthOfWords(1)))
            return refreshWords()
        }
        typist.delete(if (repeat == 0) touch.time else now, repeat > 0)
    }

    // sliding left from delete: words are marked in the app as they are picked
    private var sliding = false
    private var slideText = ""
    private var slideFrom = -1

    override fun onDeleteSlide(words: Int, done: Boolean) {
        if (!sliding) {
            sliding = true
            typist.undoLastDelete()
            slideText = editor.before(400)
            slideFrom = editor.cursor
            learning.broken()
        }
        val n = tailOfWords(slideText, words)
        if (!done) {
            editor.markBack(slideFrom, n)
            onStep()
            deck?.line?.setNotice(if (words == 0) "Slide left to pick words" else "Let go to delete $words ${if (words == 1) "word" else "words"}",
                if (words == 0) WordLineView.Tone.PLAIN else WordLineView.Tone.BAD)
            return
        }
        sliding = false
        editor.markBack(slideFrom, n)
        if (n > 0) {
            if (slideFrom >= 0) editor.backspace() else editor.deleteBefore(n)
            val gone = slideText.takeLast(n)
            say("Deleted. Undo", WordLineView.Tone.OFFER, 3500) { typist.insert(gone) }
        } else quiet()
        typist.cursorMoved()
        refreshWords()
    }

    private fun tailOfWords(t: String, words: Int): Int {
        var i = t.length
        repeat(words) {
            while (i > 0 && t[i - 1].isWhitespace()) i--
            while (i > 0 && !t[i - 1].isWhitespace()) i--
        }
        return t.length - i
    }

    private var movingCursor = false

    override fun onCursor(dx: Int, dy: Int) {
        if (!movingCursor) {
            movingCursor = true
            learning.broken()
            deck?.line?.setNotice("Moving the cursor", WordLineView.Tone.LIVE)
        }
        val extend = deck?.keys?.selecting == true
        if (dx != 0) editor.moveBy(dx, extend)
        if (dy != 0) editor.moveLine(dy, extend)
        if (dx != 0 || dy != 0) onStep()
    }

    override fun onCursorEnd() {
        movingCursor = false
        if (deck?.keys?.selecting != true) editor.endMove()
        quiet()
        typist.cursorMoved()
        refreshWords()
    }

    override fun onSwipe(path: FloatArray) {
        val s = deck?.scene ?: return
        var sx = 0f
        var sy = 0f
        val n = path.size / 2
        for (i in 0 until n) { sx += path[2 * i]; sy += path[2 * i + 1] }
        val trace = SwipeTrace(path, s.letterCentres(sx / n, sy / n), s.letterWidth, if (s.split) "split" else "single")
        language.swipe(trace, prefs.swipeLearning) { words ->
            if (!typist.swipe(words, trace)) say("No word there. Try it slower", WordLineView.Tone.PLAIN)
        }
    }

    // sliding from shift or 123 to one key and back
    private var peeked = Board.LETTERS

    override fun onPeek(kind: KeyKind) {
        peeked = board
        if (kind == KeyKind.SHIFT) deck?.keys?.shift = ShiftKey.State.ON else {
            board = Board.SYMBOLS
            present()
        }
    }

    override fun onPeekEnd(kind: KeyKind, picked: SceneKey?, touch: Touch) {
        if (picked != null) {
            onPress(picked)
            if (kind == KeyKind.SHIFT && picked.cap.isLetter && typist.shift.state() == ShiftKey.State.OFF) typist.tapShift(touch.time)
            if (picked.cap.kind == KeyKind.CHAR || picked.cap.kind == KeyKind.SPACE) onTap(picked, touch)
        }
        board = peeked
        present()
        deck?.keys?.shift = shiftState()
        refreshWords()
    }

    private fun command(c: Command) {
        val keys = deck?.keys ?: return
        val extend = keys.selecting
        when (c) {
            Command.LEFT -> editor.moveBy(-1, extend)
            Command.RIGHT -> editor.moveBy(1, extend)
            Command.UP -> editor.moveLine(-1, extend)
            Command.DOWN -> editor.moveLine(1, extend)
            Command.HOME -> editor.moveToLineEdge(false, extend)
            Command.END -> editor.moveToLineEdge(true, extend)
            Command.SELECT -> {
                keys.selecting = !keys.selecting
                if (!keys.selecting) editor.endMove()
            }
            Command.ALL -> {
                editor.menu(android.R.id.selectAll)
                keys.selecting = true
            }
            Command.CUT, Command.COPY -> {
                if (editor.selected().isEmpty()) say("Select something first") else {
                    editor.menu(if (c == Command.CUT) android.R.id.cut else android.R.id.copy)
                    say(if (c == Command.CUT) "Cut" else "Copied")
                    keys.selecting = false
                }
            }
            Command.PASTE -> {
                val t = clipboard.now()
                if (t.isNullOrEmpty()) say("Nothing to paste") else typist.insert(t.toString())
                keys.selecting = false
            }
            Command.UNDO -> editor.undo()
            Command.REDO -> editor.redo()
            Command.DELETE_WORD -> {
                if (editor.hasSelection) editor.backspace() else editor.deleteBefore(maxOf(1, typist.lengthOfWords(1)))
                typist.cursorMoved()
            }
        }
    }

    /** An email address typed into a field is offered at the next sign-in. Never from passwords or private fields. */
    private fun rememberAddress() {
        if (!field.wantsEmail || field.secret || field.training) return
        val t = editor.all()?.trim() ?: return
        if (Emails.isEmail(t)) prefs.rememberEmail(t)
    }

    // ------------------------------------------------------------------ tools and panels

    /** From the arc or from the word line's tray: the same tools, the same doors. */
    override fun onTool(tool: Tool) {
        endEmojiSearch()
        when (tool) {
            Tool.VOICE -> voice()
            Tool.CLIPBOARD -> openClips()
            Tool.EMOJI -> openEmoji()
            Tool.EDIT -> setBoard(if (board == Board.EDIT) field.board else Board.EDIT)
            Tool.LAYOUT -> openLayouts()
            Tool.SETTINGS -> openActivity(SettingsActivity::class.java, null)
            Tool.SWITCH -> if (!switchToNextInputMethod(false)) getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
            Tool.HIDE -> requestHideSelf(0)
        }
    }

    private fun panel(p: Panel) { deck?.openPanel(p) }

    private fun back() {
        deck?.closePanel()
        refreshWords()
    }

    private fun panelDelete(held: Boolean) { onDelete(Touch(0f, 0f, 0f, SystemClock.uptimeMillis()), if (held) 1 else 0) }

    private fun nav() = deck?.navPx?.coerceAtLeast(0) ?: 0

    private fun openEmoji() {
        val d = deck ?: return
        val data = language.emoji
        if (data == null) {
            say("Emoji are still loading")
            return
        }
        panel(EmojiPanel(this, Theme.from(this, prefs), d.icons, nav(), data, recentEmoji(), prefs.emojiTone, d.scene?.split == true,
            onEmoji = ::typeEmoji, onTone = { prefs.emojiTone = it }, onBack = ::back, onDelete = ::panelDelete, onSearch = ::startEmojiSearch))
    }

    private fun recentEmoji() = prefs.emojiRecent.split(' ').filter { it.isNotEmpty() }

    private fun typeEmoji(e: String) {
        typist.insert(e)
        prefs.emojiRecent = (listOf(e) + recentEmoji().filter { it != e }).take(32).joinToString(" ")
        deck?.keys?.let { feedback.key(it, KeyKind.CHAR) }
    }

    private fun openClips() {
        val d = deck ?: return
        val list = listOfNotNull(clipboard.clips.picture?.takeIf { field.pictures.isNotEmpty() }) + clipboard.clips.all()
        panel(ClipPanel(this, Theme.from(this, prefs), d.icons, nav(), if (field.password) emptyList() else list, d.scene?.split == true, prefs.clipboardHistory,
            onPaste = { back(); paste(it) },
            onPin = { clipboard.clips.togglePin(it.text); openClips() },
            onRemove = { if (it.image != null) clipboard.clips.setPicture(null, null) else clipboard.clips.remove(it.text); openClips() },
            onClear = { clipboard.clips.clearUnpinned(); openClips() },
            onBack = ::back, onDelete = ::panelDelete))
    }

    private fun openLayouts() {
        val d = deck ?: return
        val r = ready ?: return
        panel(LayoutPanel(this, Theme.from(this, prefs), d.icons, nav(), LayoutEngine.modeCycle(r.screen.display), r.engine.mode,
            onPick = ::setMode,
            onMeasure = { openActivity(SetupActivity::class.java, null) },
            onTest = { openActivity(TrainActivity::class.java, null) },
            onBack = ::back, onDelete = ::panelDelete))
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

    // ------------------------------------------------------------------ emoji search: the keys type into the word line

    private var emojiQuery: StringBuilder? = null
    private var emojiFirst: String? = null

    private fun startEmojiSearch() {
        deck?.closePanel()
        autofill.clear()
        emojiQuery = StringBuilder()
        board = Board.LETTERS
        present()
        deck?.keys?.swipeTyping = false
        showEmojiSearch()
    }

    private fun showEmojiSearch() {
        val d = deck ?: return
        val q = emojiQuery?.toString() ?: return
        val pal = Theme.from(this, prefs)
        val den = resources.displayMetrics.density
        val found = if (q.isBlank()) recentEmoji().take(24) else language.emoji?.search(q, 40) ?: emptyList()
        emojiFirst = found.firstOrNull()
        d.chipRow.removeAllViews()
        fun add(s: String, size: Float, color: Int, act: () -> Unit) = d.chipRow.addView(TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            typeface = pal.type.medium
            gravity = Gravity.CENTER
            setPadding((8 * den).toInt(), 0, (8 * den).toInt(), 0)
            setOnClickListener { act() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        add(if (q.isEmpty()) "Search emoji" else q, 16f, pal.palette.live) { endEmojiSearch(); openEmoji() }
        for (e in found) add(Tones.with(e, prefs.emojiTone), 24f, pal.palette.legend) { typeEmoji(Tones.with(e, prefs.emojiTone)) }
        if (found.isEmpty() && q.isNotBlank()) add("Nothing by that name", 15f, pal.palette.hint) {}
        d.chips.scrollTo(0, 0)
        d.showChips(true)
    }

    /** True when emoji search took the key. */
    private fun emojiSearchKey(kind: KeyKind, text: String?): Boolean {
        val q = emojiQuery ?: return false
        when (kind) {
            KeyKind.CHAR -> q.append((text ?: "").lowercase())
            KeyKind.SPACE -> if (q.isNotEmpty() && q.last() != ' ') q.append(' ')
            KeyKind.DELETE -> if (q.isEmpty()) { endEmojiSearch(); return true } else q.setLength(q.length - 1)
            KeyKind.ENTER -> emojiFirst?.let { typeEmoji(Tones.with(it, prefs.emojiTone)) }
            KeyKind.EMOJI -> {
                endEmojiSearch()
                openEmoji()
                return true
            }
            else -> return false
        }
        showEmojiSearch()
        return true
    }

    private fun endEmojiSearch() {
        if (emojiQuery == null) return
        emojiQuery = null
        emojiFirst = null
        deck?.showChips(false)
        deck?.keys?.swipeTyping = prefs.swipeTyping && !field.password
        deck?.keys?.shift = shiftState()
        refreshWords()
    }

    // ------------------------------------------------------------------ autofill

    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? = autofill.request(Theme.from(this, prefs))

    /** Android asks before the first keyboard is up, so the place for logins may have to be worked out from the screen. */
    private fun loginRoom(): Float = deck?.line?.chipArea()?.width() ?: screen().let {
        val dp = resources.displayMetrics.density
        if (repo.modeFor(it) == Mode.SPLIT) 205f * dp else it.widthPx - 92f * dp
    }

    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean = autofill.answer(response)

    // ------------------------------------------------------------------ voice

    private var micPressed = false
    private var voiceLine = ""

    private fun voice() {
        if (field.password) {
            say("Voice is off in password fields", WordLineView.Tone.PLAIN, 2200)
            return
        }
        if (dictation.active) dictation.finish() else dictation.start()
    }

    /** Hold to talk, or tap to start and tap Done. */
    override fun onMic(down: Boolean, heldMs: Long) {
        if (down) {
            micPressed = !dictation.active
            voice()
        } else {
            if (micPressed && heldMs > 450 && dictation.state == Dictation.State.LISTENING) dictation.finish()
            micPressed = false
        }
    }

    override fun onVoiceCancel() = dictation.cancel()
    override fun onVoiceDone() = dictation.finish()

    override fun dictationState(state: Dictation.State, line: String?) {
        val l = deck?.line ?: return
        if (line != null) voiceLine = line
        when (state) {
            Dictation.State.LISTENING -> {
                if (deck?.panelOpen == true) deck?.closePanel()
                l.setVoice(WordLineView.Voice.LISTENING, voiceLine)
            }
            Dictation.State.WORKING -> l.setVoice(WordLineView.Voice.WORKING, voiceLine)
            Dictation.State.ERROR -> {
                l.setVoice(WordLineView.Voice.OFF, "")
                val why = line ?: "Voice didn't work"
                // what was said is still there: one touch sends it again
                if (dictation.canRetry) say("$why. Try again", WordLineView.Tone.BAD, 12000) { dictation.retry() }
                else say(why, WordLineView.Tone.BAD, 4000)
            }
            Dictation.State.IDLE -> {
                l.setVoice(WordLineView.Voice.OFF, "")
                refreshWords()
            }
        }
    }

    override fun dictationLevel(level: Float) { deck?.line?.setLevel(level) }

    override fun dictationResult(text: String, replaceSelection: Boolean) = typist.insert(text, spaced = !replaceSelection)

    /** What the transcriber may know about the text around the cursor: nothing at all from private fields. */
    override fun dictationContext(): DictationContext {
        val before = if (field.secret) "" else currentInputConnection?.getTextBeforeCursor(800, 0)?.toString() ?: ""
        return DictationContext(before, editor.selected(), if (field.secret) "" else field.packageName, if (field.secret) "" else field.hint)
    }

    /** Hands over to another keyboard's own voice typing (Gboard's), which comes back by itself. */
    override fun switchToVoiceIme(): Boolean {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return false
        try {
            @Suppress("DEPRECATION")
            for ((info, subtypes) in imm.shortcutInputMethodsAndSubtypes) for (st in subtypes) if (st.mode == "voice") {
                switchInputMethod(info.id, st)
                return true
            }
            for (info in imm.enabledInputMethodList) for (st in imm.getEnabledInputMethodSubtypeList(info, true)) if (st.mode == "voice") {
                switchInputMethod(info.id, st)
                return true
            }
        } catch (_: Exception) {
        }
        return false
    }

    override fun requestMicPermission() = openActivity(SettingsActivity::class.java, SettingsActivity.EXTRA_REQUEST_MIC)

    private companion object {
        /** The most the very first keyboard may hold up the window for; it is already being made by then. */
        const val FIRST_WAIT_MS = 180L
        /** Repeats of a held delete before it takes whole words. */
        const val WORDS_AFTER = 22
        val NOTICE = Any()
        val WARM = Any()
    }
}
