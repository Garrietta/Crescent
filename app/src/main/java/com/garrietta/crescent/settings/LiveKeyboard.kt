package com.garrietta.crescent.settings

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.garrietta.crescent.CrashLog
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.design.Motion
import com.garrietta.crescent.design.Theme
import com.garrietta.crescent.input.Feedback
import com.garrietta.crescent.input.Field
import com.garrietta.crescent.keyboard.Board
import com.garrietta.crescent.keyboard.KeyKind
import com.garrietta.crescent.keyboard.KeyboardDeck
import com.garrietta.crescent.keyboard.KeyboardView
import com.garrietta.crescent.keyboard.SceneKey
import com.garrietta.crescent.keyboard.Tool
import com.garrietta.crescent.keyboard.Touch
import com.garrietta.crescent.keyboard.WordLineView
import com.garrietta.crescent.layout.LayoutRepository
import com.garrietta.crescent.layout.Screen
import com.garrietta.crescent.suggest.Suggestion
import com.garrietta.crescent.suggest.Suggestions

/**
 * The real keyboard, at its real size and place, as the map of the app: touching a part of it
 * opens what can be changed about that part, and every change shows on it at once.
 */
@SuppressLint("ViewConstructor")
class LiveKeyboard(private val activity: Activity, private val prefs: Prefs, private val onPart: (Part) -> Unit) : FrameLayout(activity) {
    private val repo = LayoutRepository(activity, prefs)
    private val feel = Feedback(activity, prefs)
    private val deck = KeyboardDeck(activity, StillKeys, StillKeys)
    private var part: Part? = null
    private var peek = false
    /** How much of the keyboard is up, from its top, px; -1 is all of it. */
    private var shown = -1f
    private var moving: ValueAnimator? = null

    init {
        clipChildren = true
        deck.keys.arcTools = Tool.arc(prefs.arcTools)
        deck.keys.picker = { key ->
            pick(when (key?.cap?.kind) {
                null -> null
                KeyKind.SPACE, KeyKind.DELETE -> Part.MOVES
                KeyKind.EMOJI -> Part.WORDS
                KeyKind.SYMBOLS, KeyKind.FLIP, KeyKind.WIDE -> Part.FIT
                else -> Part.KEYS
            })
        }
        deck.line.picker = { pick(when (it) { "voice" -> Part.VOICE; "tools" -> Part.PRIVACY; else -> Part.WORDS }) }
        deck.line.setWords(SAMPLE)
        deck.onGlass = { post { show(false) } }
        val s = Screen.of(activity)
        deck.expectedHeight = prefs.lastHeight(s.posture.id)
        addView(deck, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        contentDescription = "Your keyboard. Touch a part of it to change it"
        restyle()
    }

    private fun pick(p: Part?) {
        p ?: return
        feel.key(this, KeyKind.CHAR)
        onPart(p)
    }

    fun restyle() {
        feel.refresh()
        deck.setTheme(Theme.from(activity, prefs))
        deck.keys.showHints = prefs.showHints
        deck.keys.arcTools = Tool.arc(prefs.arcTools)
        deck.line.setWords(if (prefs.suggestions) SAMPLE else Suggestions.NONE)
    }

    /** Settings that move keys changed: everything made before is stale. */
    fun refit() {
        repo.forget()
        show(true)
    }

    fun show(travel: Boolean) {
        val s = Screen.of(activity, deck.navPx)
        // in half a screen the keyboard would be drawn for the whole one
        val part = activity.windowManager.currentWindowMetrics.bounds.width()
        if (part < s.widthPx * 0.96f) {
            visibility = GONE
            return
        }
        repo.open(s, repo.modeFor(s), { r ->
            try {
                deck.show(r.scene(Board.LETTERS, Field.Address.NONE), travel)
                focus(this.part, this.peek, false)
            } catch (e: Exception) {
                CrashLog.record(activity, "showing the keyboard in Settings failed", e)
            }
        }, {})
    }

    /** Lights the keys [p] is about. With [peek], only the top of the keyboard stays up, to leave room for the page. */
    fun focus(p: Part?, peek: Boolean, animate: Boolean = true) {
        part = p
        this.peek = peek
        val keys = deck.scene?.keys ?: emptyList()
        deck.keys.focus = when (p) {
            null, Part.KEYS, Part.FIT, Part.ABOUT -> null
            Part.MOVES -> keys.filter { it.cap.kind == KeyKind.SPACE || it.cap.kind == KeyKind.DELETE }.map { it.id }.toSet()
            Part.WORDS, Part.VOICE, Part.PRIVACY -> emptySet()
        }
        deck.line.focus = when (p) {
            Part.WORDS -> "words"
            Part.VOICE -> "voice"
            Part.PRIVACY -> "tools"
            Part.MOVES -> "none"
            else -> null
        }
        val full = deck.scene?.height ?: return
        val to = if (peek) minOf(full.toFloat(), peekHeight()) else full.toFloat()
        val from = if (shown < 0) to else shown
        moving?.cancel()
        if (!animate || !Motion.on || !isShown || from == to) {
            shown = to
            requestLayout()
            return
        }
        moving = ValueAnimator.ofFloat(from, to).apply {
            duration = 240
            interpolator = Motion.rise
            addUpdateListener { shown = it.animatedValue as Float; requestLayout() }
            start()
        }
    }

    /** The word line and most of the first row. */
    private fun peekHeight() = (deck.scene?.keysTop ?: 0f) + 64 * resources.displayMetrics.density + maxOf(0, deck.navPx)

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        deck.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val h = if (shown < 0) deck.measuredHeight else shown.toInt()
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = deck.layout(0, 0, r - l, deck.measuredHeight)

    fun close() {
        moving?.cancel()
        repo.close()
    }

    private companion object {
        val SAMPLE = Suggestions(listOf(
            Suggestion(Suggestion.Kind.TYPED, "tonigt"), Suggestion(Suggestion.Kind.FIX, "tonight"), Suggestion(Suggestion.Kind.WORD, "tonight's"),
        ), 1, "tonigt")
    }
}

/** A keyboard that is only looked at: nothing here types. */
internal object StillKeys : KeyboardView.Keys, WordLineView.Actions {
    override fun onPress(key: SceneKey) {}
    override fun onTap(key: SceneKey, touch: Touch) {}
    override fun onAlternate(key: SceneKey, text: String, touch: Touch) {}
    override fun onDelete(touch: Touch, repeat: Int) {}
    override fun onDeleteSlide(words: Int, done: Boolean) {}
    override fun onCursor(dx: Int, dy: Int) {}
    override fun onCursorEnd() {}
    override fun onSwipe(path: FloatArray) {}
    override fun onPeek(kind: KeyKind) {}
    override fun onPeekEnd(kind: KeyKind, picked: SceneKey?, touch: Touch) {}
    override fun onTool(tool: Tool) {}
    override fun onStep() {}
    override fun letterPrior(): DoubleArray? = null
    override fun onFailure(where: String, e: Throwable) {}
    override fun onWord(s: Suggestion) {}
    override fun onWordHeld(s: Suggestion) {}
    override fun onMic(down: Boolean, heldMs: Long) {}
    override fun onNotice() {}
    override fun onClip() {}
    override fun onVoiceCancel() {}
    override fun onVoiceDone() {}
    override fun onLineTouched() {}
}
