package com.garrietta.crescent

import android.content.Context
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.view.textservice.SentenceSuggestionsInfo
import android.view.textservice.SpellCheckerSession
import android.view.textservice.SuggestionsInfo
import android.view.textservice.TextInfo
import android.view.textservice.TextServicesManager
import com.garrietta.crescent.dictation.Dictation
import com.garrietta.crescent.dictation.DictationContext
import kotlin.math.abs

/**
 * The keyboard service. Connects the fitted layout (ErgoEngine), the view,
 * text editing, spelling suggestions, motion sensing and AI dictation.
 */
class CrescentIME : InputMethodService(), KeyboardView.Listener, Dictation.Host,
    SpellCheckerSession.SpellCheckerSessionListener {

    private lateinit var prefs: Prefs
    private lateinit var engine: ErgoEngine
    private lateinit var sensors: MotionSensor
    private lateinit var dictation: Dictation
    private var kv: KeyboardView? = null
    private val main = Handler(Looper.getMainLooper())

    private var page = Page.LETTERS
    private var shift = KeyboardView.ShiftState.OFF
    private var lastShiftTap = 0L
    private var reserveMm = 2.0
    private var bottomGapMm = 0f
    private var micPressStart = 0L
    private var micStartedByPress = false

    // text features
    private var allowSuggestions = true
    private var allowAutoCap = true
    private var isPassword = false
    private var lastSpaceTime = 0L
    private var autoSpace = false
    private var spell: SpellCheckerSession? = null
    private var spellSeq = 0
    private var spellWord = ""
    private var spellResult: List<String> = emptyList()
    private var spellRecommended = false
    private var spellTypo = false
    private val rejected = HashSet<String>()
    private data class Revert(val original: String, val corrected: String, val separator: String)
    private var revert: Revert? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        engine = ErgoEngine(this, prefs)
        sensors = MotionSensor(this)
        dictation = Dictation(this, prefs, this)
    }

    override fun onDestroy() {
        dictation.release()
        sensors.stop()
        spell?.close()
        engine.save()
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onCreateInputView(): View {
        val v = KeyboardView(this, this)
        kv = v
        refreshLayout(force = true)
        return v
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        reserveMm = prefs.reserveMm(Posture.current(this).id).toDouble()
        bottomGapMm = prefs.bottomGapMm(Posture.current(this).id)
        configureForField(info)
        refreshLayout(force = true)
        kv?.let { v ->
            v.showPopup = prefs.keyPopup
            v.showHints = prefs.showHints
            v.micState = if (isPassword) KeyboardView.MicState.DISABLED else KeyboardView.MicState.IDLE
            v.enterLabel = enterLabelFor(info)
            v.setDictation(null, 0f)
            val n = pendingNotice
            pendingNotice = null
            noticeIsUndo = n != null
            v.setNotice(n)
            if (n != null) main.postDelayed({ if (noticeIsUndo) { noticeIsUndo = false; kv?.setNotice(null) } }, 6000)
            else v.setNotice(null)
        }
        sensors.start()
        if (allowSuggestions && prefs.suggestions && spell == null) {
            try {
                val tsm = getSystemService(Context.TEXT_SERVICES_MANAGER_SERVICE) as? TextServicesManager
                spell = tsm?.newSpellCheckerSession(null, null, this, true)
            } catch (_: Exception) {
                spell = null
            }
        }
        updateShiftAuto()
        requestSuggestions()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        dictation.cancel()
        sensors.stop()
        kv?.cancelAllPointers()
        // Between typing sessions is the only time the visible layout may move.
        val moved = try { engine.tuneIfDue() } catch (_: Exception) { 0 }
        if (moved > 0) pendingNotice = "Fit tuned: $moved keys nudged · tap to undo"
        engine.save()
        revert = null
    }

    private var pendingNotice: String? = null
    private var noticeIsUndo = false
    private var dictLine = ""

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
                                   candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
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
        allowSuggestions = cls == InputType.TYPE_CLASS_TEXT && !isPassword && !noSuggest
        allowAutoCap = cls == InputType.TYPE_CLASS_TEXT && !isPassword && !noSuggest
        page = when (cls) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME -> Page.SYMBOLS
            else -> Page.LETTERS
        }
        shift = KeyboardView.ShiftState.OFF
        rejected.clear()
        spellResult = emptyList()
        autoSpace = false
        revert = null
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

    // ------------------------------------------------------------------ layout

    private fun refreshLayout(force: Boolean) {
        val v = kv ?: return
        val changed = engine.refresh(reserveMm)
        if (!changed && !force) {
            v.setCaps(Pages.forPage(page))
            return
        }
        pushLayout()
    }

    private fun pushLayout() {
        val v = kv ?: return
        val hits = HashMap<String, DoubleArray>()
        for (q in engine.layout) hits[q.slot] = engine.hitOffsetMm(q.slot)
        v.setLayout(engine.layout, Pages.forPage(page), hits, engine.display, engine.topEdgeMm(), bottomGapMm,
            engine.mode, KbTheme.from(this, prefs), engine.calibrated)
        v.shift = shift
    }

    override fun onGeometryChanged(bottomGapMm: Float, navInsetMm: Float) {
        val pid = engine.posture.id
        val newReserve = (bottomGapMm + navInsetMm + 1.5f).toDouble()
        var dirty = false
        if (abs(bottomGapMm - this.bottomGapMm) > 0.3f) {
            this.bottomGapMm = bottomGapMm
            prefs.setBottomGapMm(pid, bottomGapMm)
            dirty = true
        }
        if (abs(newReserve - reserveMm) > 0.8) {
            reserveMm = newReserve
            prefs.setReserveMm(pid, newReserve.toFloat())
            engine.refresh(reserveMm)
            dirty = true
        }
        if (dirty) pushLayout()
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

    private fun learn(key: KeyboardView.RKey, touch: KeyboardView.Touch, isLetter: Boolean) {
        val v = kv ?: return
        val mm = v.toMm(touch.x, touch.y)
        val orientation = touch.orientation.toDouble()
        val time = touch.eventTime
        val tapNs = SystemClock.elapsedRealtimeNanos() - (SystemClock.uptimeMillis() - time) * 1_000_000L
        val slot = key.slot
        // wait a moment so the phone's reaction to the reach is captured too
        main.postDelayed({
            val strain = sensors.strainAt(tapNs)
            engine.recordTap(slot, mm[0], mm[1], orientation, time, strain, isLetter)
        }, 130)
    }

    override fun onKeyCommit(key: KeyboardView.RKey, touch: KeyboardView.Touch) {
        val cap = key.cap
        when (cap.kind) {
            KeyKind.CHAR -> {
                learn(key, touch, page == Page.LETTERS && cap.label.length == 1 && cap.label[0].isLetter())
                typeText(cap.label, fromShiftable = true)
            }
            KeyKind.SPACE -> {
                learn(key, touch, false)
                typeSpace()
            }
            KeyKind.ENTER -> {
                learn(key, touch, false)
                pressEnter()
            }
            KeyKind.SHIFT -> {
                val now = SystemClock.uptimeMillis()
                shift = when {
                    shift == KeyboardView.ShiftState.LOCK -> KeyboardView.ShiftState.OFF
                    shift == KeyboardView.ShiftState.ON && now - lastShiftTap < 350 -> KeyboardView.ShiftState.LOCK
                    shift == KeyboardView.ShiftState.ON -> KeyboardView.ShiftState.OFF
                    else -> KeyboardView.ShiftState.ON
                }
                lastShiftTap = now
                kv?.shift = shift
            }
            KeyKind.SYMBOLS -> {
                page = if (page == Page.LETTERS) Page.SYMBOLS else Page.LETTERS
                kv?.setCaps(Pages.forPage(page))
                updateShiftAuto()
            }
            KeyKind.SYMBOLS_MORE -> {
                page = if (page == Page.SYMBOLS_MORE) Page.SYMBOLS else Page.SYMBOLS_MORE
                kv?.setCaps(Pages.forPage(page))
            }
            KeyKind.DELETE, KeyKind.MIC -> {}
        }
    }

    override fun onAltCommit(key: KeyboardView.RKey, text: String, touch: KeyboardView.Touch) {
        learn(key, touch, false)
        typeText(text, fromShiftable = true)
    }

    override fun onDelete(touch: KeyboardView.Touch?, repeat: Boolean) {
        val ic = currentInputConnection ?: return
        if (!repeat) engine.noteDelete(touch?.eventTime ?: SystemClock.uptimeMillis())
        if (repeat) feedback(KeyKind.DELETE)
        autoSpace = false
        val r = revert
        revert = null
        if (!repeat && r != null) {
            // undo autocorrect: put back exactly what was typed
            val expected = r.corrected + r.separator
            val before = ic.getTextBeforeCursor(expected.length, 0)?.toString()
            if (before == expected) {
                ic.beginBatchEdit()
                ic.deleteSurroundingText(expected.length, 0)
                ic.commitText(r.original, 1)
                ic.endBatchEdit()
                rejected.add(r.original.lowercase())
                afterEdit()
                return
            }
        }
        val sel = ic.getSelectedText(0)
        if (!sel.isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
        afterEdit()
    }

    override fun onCursor(steps: Int) {
        val code = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        repeat(abs(steps)) { sendDownUpKeyEvents(code) }
        if (prefs.haptics) kv?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    override fun onSpaceLongPress() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showInputMethodPicker()
    }

    // ------------------------------------------------------------------ text editing

    private val sentenceEnd = setOf('.', '!', '?')

    private fun typeText(raw: String, fromShiftable: Boolean) {
        val ic = currentInputConnection ?: return
        var t = raw
        if (fromShiftable && shift != KeyboardView.ShiftState.OFF && t.length == 1) t = t.uppercase()
        val c = t.firstOrNull()
        ic.beginBatchEdit()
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
        if (shift == KeyboardView.ShiftState.ON) {
            shift = KeyboardView.ShiftState.OFF
            kv?.shift = shift
        }
        afterEdit()
    }

    private fun typeSpace() {
        val ic = currentInputConnection ?: return
        val now = SystemClock.uptimeMillis()
        ic.beginBatchEdit()
        val before2 = ic.getTextBeforeCursor(2, 0)?.toString() ?: ""
        if (prefs.doubleSpacePeriod && allowAutoCap && now - lastSpaceTime < 1200 && before2.length == 2 &&
            before2[1] == ' ' && before2[0].isLetterOrDigit()) {
            ic.deleteSurroundingText(1, 0)
            ic.commitText(". ", 1)
            lastSpaceTime = 0
            autoSpace = true
        } else if (autoSpace && before2.endsWith(" ")) {
            // the space was already added after a suggestion
            autoSpace = false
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
        val info = currentInputEditorInfo
        autoSpace = false
        revert = null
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
        updateShiftAuto()
        main.removeCallbacks(suggestRunnable)
        main.postDelayed(suggestRunnable, 40)
    }

    private fun updateShiftAuto() {
        if (shift == KeyboardView.ShiftState.LOCK) return
        val ic = currentInputConnection
        val info = currentInputEditorInfo
        val want = prefs.autoCap && allowAutoCap && page == Page.LETTERS && ic != null && info != null &&
            ic.getCursorCapsMode(info.inputType) != 0
        val s = if (want) KeyboardView.ShiftState.ON else KeyboardView.ShiftState.OFF
        if (s != shift) {
            shift = s
            kv?.shift = s
        }
    }

    private fun currentWord(ic: InputConnection): String {
        val before = ic.getTextBeforeCursor(48, 0)?.toString() ?: return ""
        var i = before.length
        while (i > 0 && (before[i - 1].isLetter() || before[i - 1] == '\'')) i--
        return before.substring(i)
    }

    private fun matchCase(s: String, like: String): String = when {
        like.length > 1 && like.all { !it.isLetter() || it.isUpperCase() } -> s.uppercase()
        like.firstOrNull()?.isUpperCase() == true -> s.replaceFirstChar { it.uppercase() }
        else -> s
    }

    private fun maybeAutocorrect(ic: InputConnection, separator: String) {
        revert = null
        if (!prefs.autocorrect || !allowSuggestions || page != Page.LETTERS) return
        val word = currentWord(ic)
        if (word.length < 2 || word != spellWord || !spellRecommended || !spellTypo) return
        val best = spellResult.firstOrNull() ?: return
        if (best.equals(word, ignoreCase = true) || rejected.contains(word.lowercase())) return
        val fixed = matchCase(best, word)
        ic.deleteSurroundingText(word.length, 0)
        ic.commitText(fixed, 1)
        revert = Revert(word, fixed, separator + if (autoSpace && separator != " ") " " else "")
    }

    // ------------------------------------------------------------------ suggestions (system spell checker)

    private val suggestRunnable = Runnable { requestSuggestions() }

    private fun requestSuggestions() {
        val v = kv ?: return
        if (!allowSuggestions || !prefs.suggestions || page != Page.LETTERS) {
            v.setSuggestions(emptyList(), -1)
            return
        }
        val ic = currentInputConnection ?: return
        val word = currentWord(ic)
        if (word.isEmpty()) {
            spellWord = ""
            spellResult = emptyList()
            v.setSuggestions(emptyList(), -1)
            return
        }
        val s = spell ?: return
        spellSeq++
        spellWord = word
        try {
            s.getSentenceSuggestions(arrayOf(TextInfo(word, 0, spellSeq)), 3)
        } catch (_: Exception) {
        }
    }

    override fun onGetSuggestions(results: Array<out SuggestionsInfo>?) {}

    override fun onGetSentenceSuggestions(results: Array<out SentenceSuggestionsInfo>?) {
        val r = results?.firstOrNull() ?: return
        if (r.suggestionsCount == 0) return
        val info = r.getSuggestionsInfoAt(0) ?: return
        if (info.sequence != spellSeq) return
        val attrs = info.suggestionsAttributes
        val inDict = (attrs and SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY) != 0
        spellTypo = (attrs and SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO) != 0 && !inDict
        spellRecommended = (attrs and SuggestionsInfo.RESULT_ATTR_HAS_RECOMMENDED_SUGGESTIONS) != 0
        val list = ArrayList<String>()
        for (i in 0 until maxOf(0, info.suggestionsCount)) {
            val s = info.getSuggestionAt(i) ?: continue
            if (!list.any { it.equals(s, ignoreCase = true) }) list.add(matchCase(s, spellWord))
        }
        spellResult = list
        val shown = ArrayList<String>()
        if (spellTypo) shown.add("\"$spellWord\"") else shown.add(spellWord)
        for (s in list) if (shown.size < 3 && !s.equals(spellWord, ignoreCase = true)) shown.add(s)
        val bold = if (spellTypo && spellRecommended && list.isNotEmpty() && prefs.autocorrect) 1 else 0
        kv?.setSuggestions(if (shown.size > 1 || spellTypo) shown else emptyList(), bold)
    }

    private fun pickSuggestion(index: Int) {
        val ic = currentInputConnection ?: return
        val word = currentWord(ic)
        val shown = ArrayList<String>()
        if (spellTypo) shown.add(spellWord) else shown.add(spellWord)
        for (s in spellResult) if (shown.size < 3 && !s.equals(spellWord, ignoreCase = true)) shown.add(s)
        val choice = shown.getOrNull(index) ?: return
        if (index == 0) rejected.add(spellWord.lowercase())
        ic.beginBatchEdit()
        if (word.isNotEmpty()) ic.deleteSurroundingText(word.length, 0)
        ic.commitText("$choice ", 1)
        ic.endBatchEdit()
        autoSpace = true
        revert = null
        afterEdit()
    }

    // ------------------------------------------------------------------ strip

    override fun onStrip(action: KeyboardView.StripAction, index: Int) {
        feedback(KeyKind.CHAR)
        when (action) {
            KeyboardView.StripAction.MODE -> cycleMode()
            KeyboardView.StripAction.SUGGESTION -> pickSuggestion(index)
            KeyboardView.StripAction.SETTINGS -> openActivity(SettingsActivity::class.java, null)
            KeyboardView.StripAction.HIDE -> requestHideSelf(0)
            KeyboardView.StripAction.DICT_CANCEL -> dictation.cancel()
            KeyboardView.StripAction.DICT_DONE -> dictation.finish()
            KeyboardView.StripAction.NOTICE -> {
                kv?.setNotice(null)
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

    private fun setMode(m: Mode) {
        engine.save()
        prefs.setModeFor(engine.posture.id, m.name)
        engine.refresh(reserveMm)
        pushLayout()
        val name = when (m) {
            Mode.FULL -> "Curved"
            Mode.SPLIT -> "Split"
            Mode.ONE_RIGHT -> "Right thumb"
            Mode.ONE_LEFT -> "Left thumb"
        }
        kv?.setNotice("$name layout")
        main.postDelayed({ kv?.setNotice(null) }, 1500)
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
            micPressStart = SystemClock.uptimeMillis()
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
        v.requestLayout() // strip buttons change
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
}
