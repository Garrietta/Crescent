package com.garrietta.crescent.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeProvider
import com.garrietta.crescent.R
import com.garrietta.crescent.design.Icons
import com.garrietta.crescent.design.Motion
import com.garrietta.crescent.design.Theme
import com.garrietta.crescent.design.Type
import com.garrietta.crescent.suggest.Suggestion
import com.garrietta.crescent.suggest.Suggestions
import kotlin.math.sin

/**
 * The line above the keys. Its job is words; everything else is a visitor: a message, a clip just
 * copied, the voice while it listens. On the split keyboard it comes in two, one over each thumb,
 * with nothing in the middle where no thumb reaches.
 */
@SuppressLint("ViewConstructor")
class WordLineView(context: Context, private val icons: Icons, private val actions: Actions) : View(context) {

    interface Actions {
        fun onWord(s: Suggestion)
        fun onWordHeld(s: Suggestion)
        fun onTool(t: Tool)
        fun onMic(down: Boolean, heldMs: Long)
        fun onNotice()
        fun onClip()
        fun onVoiceCancel()
        fun onVoiceDone()
        fun onLineTouched()
    }

    enum class Voice { OFF, LISTENING, WORKING }
    enum class Tone { PLAIN, LIVE, BAD, OFFER }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private var theme: Theme? = null
    private var spans: List<LineSpan> = emptyList()

    private var words = Suggestions.NONE
    private var notice: String? = null
    private var tone = Tone.PLAIN
    private var clip: String? = null
    private var clipIcon = 0
    private var tools = false
    private var voice = Voice.OFF
    private var voiceText = ""
    var micOff = false
        set(v) { if (v != field) { field = v; invalidate() } }
    /** Saved logins, or the emoji found, have the middle: nothing of ours is drawn or touched there. */
    var chipsShown = false
        set(v) { if (v != field) { field = v; layoutSpots() } }
    /** They step aside while the tools are open or the voice listens. */
    val chipsFit get() = chipsShown && !tools && voice == Voice.OFF
    var onChips: () -> Unit = {}
    /** Parts that stand out in the app's settings map ("words", "voice", "tools"). */
    var focus: String? = null
        set(v) { if (v != field) { field = v; invalidate() } }
    var picker: ((String) -> Unit)? = null

    private enum class What { MOON, MIC, WORD, TOOL, NOTICE, CLIP, CANCEL, DONE, VOICE }
    private class Spot(val what: What, val r: RectF, val index: Int = 0, val tool: Tool? = null)

    private val spots = ArrayList<Spot>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val path = Path()
    private val box = RectF()

    // ------------------------------------------------------------------ what to show

    fun setTheme(t: Theme) { theme = t; invalidate() }

    fun setSpans(s: List<LineSpan>) {
        spans = s
        layoutSpots()
    }

    fun setWords(s: Suggestions) {
        if (s.isEmpty && words.isEmpty) return
        words = s
        layoutSpots()
    }

    fun setNotice(s: String?, t: Tone = Tone.PLAIN) {
        notice = s
        tone = t
        layoutSpots()
        if (s != null) announceForAccessibility(s)
    }

    val hasNotice get() = notice != null

    fun setClip(s: String?, icon: Int = 0) {
        if (s == clip) return
        clip = s
        clipIcon = icon
        layoutSpots()
    }

    fun setTools(open: Boolean) {
        if (tools == open) return
        tools = open
        layoutSpots()
    }

    fun setVoice(v: Voice, text: String) {
        val was = voice
        voice = v
        voiceText = text
        if (was == Voice.OFF && v != Voice.OFF) level = 0f
        layoutSpots()
    }

    private var level = 0f
    private var shown = 0f
    fun setLevel(l: Float) { level = l.coerceIn(0f, 1f) }

    // ------------------------------------------------------------------ where things are

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = layoutSpots()

    private fun layoutSpots() {
        onChips()
        putSpots()
        nodes.changed()
    }

    private fun putSpots() {
        spots.clear()
        val h = height.toFloat()
        if (h <= 0f || spans.isEmpty()) return
        val b = dp(BUTTON)
        val first = spans.first()
        val last = spans.last()
        val split = spans.size > 1
        if (voice != Voice.OFF) {
            spots.add(Spot(What.CANCEL, RectF(first.left, 0f, first.left + b, h)))
            val doneW = dp(78f)
            spots.add(Spot(What.DONE, RectF(last.right - doneW, 0f, last.right, h)))
            spots.add(Spot(What.VOICE, RectF(first.left + b + dp(4f), 0f, (if (split) first.right else last.right - doneW - dp(8f)), h)))
            invalidate()
            return
        }
        spots.add(Spot(What.MOON, RectF(first.left, 0f, first.left + b, h)))
        spots.add(Spot(What.MIC, RectF(last.right - b, 0f, last.right, h)))
        if (chipsFit) {
            invalidate()
            return
        }
        // the free stretches, left to right
        val free = if (split) listOf(RectF(first.left + b, 0f, first.right, h), RectF(last.left, 0f, last.right - b, h))
        else listOf(RectF(first.left + b, 0f, last.right - b, h))
        when {
            notice != null -> spots.add(Spot(What.NOTICE, free.last()))
            tools -> {
                val list = TRAY
                val per = if (split) (list.size + 1) / 2 else list.size
                for ((i, t) in list.withIndex()) {
                    val f = free[if (split && i >= per) 1 else 0]
                    val n = if (split) (if (i >= per) list.size - per else per) else per
                    val w = f.width() / n
                    val x = f.left + w * (if (split && i >= per) i - per else i)
                    spots.add(Spot(What.TOOL, RectF(x, 0f, x + w, h), tool = t))
                }
            }
            words.isEmpty && clip != null -> spots.add(Spot(What.CLIP, free.last()))
            else -> placeWords(free)
        }
        invalidate()
    }

    private fun placeWords(free: List<RectF>) {
        val items = words.items
        if (items.isEmpty()) return
        val emoji = items.indexOfFirst { it.kind == Suggestion.Kind.EMOJI }
        val list = items.indices.filter { it != emoji }
        val eW = if (emoji >= 0) dp(48f) else 0f
        if (free.size == 1) {
            val f = free[0]
            row(list, f.left, f.right - eW)
            if (emoji >= 0) spots.add(Spot(What.WORD, RectF(f.right - eW, 0f, f.right, f.bottom), emoji))
        } else {
            // left thumb: the alternative; right thumb: the best word, then the next one
            val l = free[0]
            val r = free[1]
            if (list.size >= 3) {
                row(listOf(list[0]), l.left, l.right - eW)
                row(list.drop(1), r.left, r.right)
            } else row(list, r.left, r.right)
            if (emoji >= 0) spots.add(Spot(What.WORD, RectF(l.right - eW, 0f, l.right, l.bottom), emoji))
        }
    }

    /** Words side by side, each as wide as it needs before the rest is shared out. */
    private fun row(list: List<Int>, left: Float, right: Float) {
        if (list.isEmpty()) return
        val t = theme ?: return
        text.typeface = t.type.medium
        text.textSize = dp(Type.WORD)
        val need = list.map { (text.measureText(words.items[it].text) + dp(20f)).coerceAtLeast(dp(52f)) }
        val room = right - left
        val sum = need.sum()
        var x = left
        for ((k, i) in list.withIndex()) {
            val w = if (sum <= room) need[k] + (room - sum) / list.size else {
                // too much to show in full: long ones give way first
                val even = room / list.size
                if (need[k] <= even) need[k] else even + (room - need.sumOf { minOf(it, even).toDouble() }.toFloat()) / list.indices.count { need[it] > even }
            }
            spots.add(Spot(What.WORD, RectF(x, 0f, x + w, height.toFloat()), i))
            x += w
        }
    }

    /** The middle, for the chips. On a split line that is the right half's. */
    fun chipArea(): RectF? {
        if (spans.isEmpty()) return null
        val b = dp(BUTTON)
        // the pad under it is round at the top, so its corner stays free
        return if (spans.size > 1) RectF(spans[1].left + dp(15f), 0f, spans[1].right - b, height.toFloat())
        else RectF(spans[0].left + b, 0f, spans[0].right - b, height.toFloat())
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(c: Canvas) {
        val t = theme ?: return
        val p = t.palette
        for (s in spots) {
            val faded = focus != null && focus != part(s.what)
            if (s === down) {
                fill.color = p.line
                box.set(s.r)
                box.inset(dp(1.5f), dp(2f))
                if (s.what != What.DONE && s.what != What.VOICE) c.drawRoundRect(box, dp(14f), dp(14f), fill)
            }
            val a = if (faded) 0.26f else 1f
            when (s.what) {
                What.MOON -> icon(c, if (tools) R.drawable.ic_close else R.drawable.ic_moon, s.r, p.legend, a)
                What.MIC -> icon(c, R.drawable.ic_mic, s.r, if (micOff) p.hint else p.commit, if (micOff) 0.45f else a)
                What.CANCEL -> icon(c, R.drawable.ic_close, s.r, p.legend, a)
                What.TOOL -> icon(c, s.tool!!.icon, s.r, p.legend, a)
                What.WORD -> word(c, s, t)
                What.NOTICE -> say(c, notice!!, s.r, when (tone) { Tone.PLAIN -> p.hint; Tone.LIVE -> p.live; Tone.BAD -> p.danger; Tone.OFFER -> p.commit }, tone != Tone.PLAIN, t)
                What.CLIP -> clip(c, s.r, t)
                What.DONE -> done(c, s.r, t)
                What.VOICE -> tide(c, s.r, t)
            }
        }
    }

    private fun part(w: What) = when (w) { What.MOON, What.CLIP -> "tools"; What.MIC -> "voice"; else -> "words" }

    private fun icon(c: Canvas, id: Int, r: RectF, color: Int, alpha: Float) {
        icons.draw(c, id, r.centerX(), r.centerY(), dp(24f), com.garrietta.crescent.design.Hue.fade(color, alpha))
    }

    private fun word(c: Canvas, s: Spot, t: Theme) {
        val p = t.palette
        val w = words.items.getOrNull(s.index) ?: return
        val emoji = w.kind == Suggestion.Kind.EMOJI
        val will = s.index == words.commit
        val best = will || (words.commit < 0 && !emoji && words.items.size > 1 && s.index == bestIndex())
        text.typeface = if (best) t.type.bold else t.type.medium
        text.textSize = dp(if (emoji) 22f else Type.WORD)
        text.color = if (will) p.commit else p.legend
        val room = s.r.width() - dp(14f)
        val str = if (emoji) w.text else TextUtils.ellipsize(w.text, text, room, TextUtils.TruncateAt.END).toString()
        val tw = text.measureText(str)
        c.drawText(str, s.r.centerX() - tw / 2, s.r.centerY() + dp(Type.WORD) * 0.35f, text)
        if (will) {
            // the word a space will write is cradled by a crescent
            line.color = p.goBottom
            line.strokeWidth = dp(2.4f)
            val x = s.r.centerX()
            val y = s.r.bottom - dp(9f)
            path.rewind()
            path.moveTo(x - dp(16f), y)
            path.quadTo(x, y + dp(8f), x + dp(16f), y)
            c.drawPath(path, line)
        }
        // a hairline between neighbours
        val next = spots.firstOrNull { it.what == What.WORD && it.r.left == s.r.right }
        if (next != null && s !== down && next !== down) {
            line.color = p.edge
            line.strokeWidth = dp(1f)
            c.drawLine(s.r.right, s.r.centerY() - dp(8f), s.r.right, s.r.centerY() + dp(8f), line)
        }
    }

    private fun bestIndex(): Int {
        val list = words.items.indices.filter { words.items[it].kind != Suggestion.Kind.EMOJI }
        return if (list.size >= 3) list[1] else words.items.indexOfFirst { it.text == words.word || it.insert == words.word }.takeIf { it >= 0 } ?: list.firstOrNull() ?: 0
    }

    private fun say(c: Canvas, s: String, r: RectF, color: Int, strong: Boolean, t: Theme) {
        text.typeface = if (strong) t.type.bold else t.type.medium
        text.textSize = dp(15.5f)
        text.color = color
        val str = TextUtils.ellipsize(s, text, r.width() - dp(12f), TextUtils.TruncateAt.END).toString()
        c.drawText(str, r.centerX() - text.measureText(str) / 2, r.centerY() + dp(15.5f) * 0.35f, text)
    }

    private fun clip(c: Canvas, r: RectF, t: Theme) {
        val p = t.palette
        text.typeface = t.type.medium
        text.textSize = dp(15.5f)
        text.color = p.legend
        val max = r.width() - dp(60f)
        val str = TextUtils.ellipsize(clip!!, text, max, TextUtils.TruncateAt.END).toString()
        val w = text.measureText(str) + dp(50f)
        box.set(r.centerX() - w / 2, r.centerY() - dp(19f), r.centerX() + w / 2, r.centerY() + dp(19f))
        fill.color = p.stoneTop
        c.drawRoundRect(box, dp(13f), dp(13f), fill)
        line.color = p.edge
        line.strokeWidth = dp(1f)
        c.drawRoundRect(box, dp(13f), dp(13f), line)
        icons.draw(c, if (clipIcon != 0) clipIcon else R.drawable.ic_paste, box.left + dp(20f), r.centerY(), dp(20f), p.live)
        c.drawText(str, box.left + dp(36f), r.centerY() + dp(15.5f) * 0.35f, text)
    }

    private fun done(c: Canvas, r: RectF, t: Theme) {
        val p = t.palette
        box.set(r)
        box.inset(0f, dp(2f))
        fill.color = p.goBottom
        c.drawRoundRect(box, dp(14f), dp(14f), fill)
        text.typeface = t.type.bold
        text.textSize = dp(16f)
        text.color = p.onGo
        val s = "Done"
        c.drawText(s, r.centerX() - text.measureText(s) / 2, r.centerY() + dp(16f) * 0.35f, text)
    }

    /** Listening: the line fills with water that rises and falls with the voice. */
    private fun tide(c: Canvas, r: RectF, t: Theme) {
        val p = t.palette
        shown += ((if (voice == Voice.LISTENING) level else 0.12f) - shown) * 0.14f
        box.set(r)
        box.inset(0f, dp(1f))
        c.save()
        path.rewind()
        path.addRoundRect(box, dp(14f), dp(14f), Path.Direction.CW)
        c.clipPath(path)
        fill.color = p.line
        c.drawRect(box, fill)
        val time = SystemClock.uptimeMillis()
        fill.color = p.sheen
        val h = box.height()
        for (l in 0 until 3) {
            path.rewind()
            path.moveTo(box.left, box.bottom)
            var x = box.left
            while (x <= box.right) {
                val e = sin(Math.PI * (x - box.left) / box.width()).toFloat()
                val y = box.bottom - h * (0.14f + 0.55f * shown * e) +
                    sin(x / dp(24f + 9 * l) + time / (420f - 90 * l) + l * 2f) * h * 0.11f * (shown + 0.25f)
                path.lineTo(x, y)
                x += dp(4f)
            }
            path.lineTo(box.right, box.bottom)
            path.close()
            fill.alpha = TIDE[l]
            c.drawPath(path, fill)
        }
        fill.alpha = 255
        c.restore()
        text.typeface = t.type.bold
        text.textSize = dp(15f)
        text.color = p.legend
        val s = TextUtils.ellipsize(voiceText, text, r.width() - dp(24f), TextUtils.TruncateAt.START).toString()
        c.drawText(s, r.left + dp(13f), r.centerY() + dp(15f) * 0.35f, text)
        if (voice != Voice.OFF && isShown && Motion.on) postInvalidateOnAnimation()
    }

    // ------------------------------------------------------------------ touch

    private var down: Spot? = null
    private var downAt = 0L
    private var held = false
    private val hold = Runnable {
        val s = down ?: return@Runnable
        if (s.what == What.WORD) {
            held = true
            words.items.getOrNull(s.index)?.let { actions.onWordHeld(it) }
            down = null
            invalidate()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val s = spots.firstOrNull { it.r.contains(e.x, e.y) } ?: return inSpan(e.x)
                down = s
                downAt = e.eventTime
                held = false
                actions.onLineTouched()
                if (picker == null) {
                    if (s.what == What.MIC) actions.onMic(true, 0)
                    if (s.what == What.WORD) postDelayed(hold, 420L)
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> down?.let {
                if (it.what != What.MIC && (e.x < it.r.left - dp(16f) || e.x > it.r.right + dp(16f) || e.y < -dp(30f) || e.y > height + dp(24f))) {
                    removeCallbacks(hold)
                    down = null
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold)
                val s = down
                down = null
                invalidate()
                if (s != null && !held) release(s, e.eventTime - downAt)
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                if (down?.what == What.MIC && picker == null) actions.onMic(false, e.eventTime - downAt)
                down = null
                invalidate()
            }
        }
        return true
    }

    /** Between the two halves of a split line there is nothing, and touches there are not ours. */
    private fun inSpan(x: Float) = spans.any { x >= it.left && x <= it.right }

    private fun release(s: Spot, heldMs: Long) {
        picker?.let {
            it(part(s.what))
            return
        }
        when (s.what) {
            What.MOON -> setTools(!tools)
            What.MIC -> actions.onMic(false, heldMs)
            What.WORD -> words.items.getOrNull(s.index)?.let { actions.onWord(it) }
            What.TOOL -> {
                setTools(false)
                actions.onTool(s.tool!!)
            }
            What.NOTICE -> actions.onNotice()
            What.CLIP -> actions.onClip()
            What.CANCEL -> actions.onVoiceCancel()
            What.DONE, What.VOICE -> actions.onVoiceDone()
        }
    }

    // ------------------------------------------------------------------ TalkBack

    val nodes = object : DrawnNodes(this@WordLineView) {
        override val count get() = spots.size
        override fun place(id: Int) = spots[id].r
        override fun at(x: Float, y: Float) = spots.indexOfFirst { it.r.contains(x, y) }
        override fun name(id: Int): String = spots[id].let { s ->
            when (s.what) {
                What.MOON -> if (tools) "Close the tools" else "Tools"
                What.MIC -> "Voice typing"
                What.WORD -> words.items.getOrNull(s.index)?.let { if (s.index == words.commit) "${it.text}, a space writes it" else "${it.text}, suggestion" } ?: ""
                What.TOOL -> s.tool!!.label
                What.NOTICE -> notice ?: ""
                What.CLIP -> "Paste what you copied"
                What.CANCEL -> "Cancel voice typing"
                What.DONE -> "Done"
                What.VOICE -> voiceText.ifBlank { "Listening" }
            }
        }
        override fun canHold(id: Int) = spots[id].what == What.WORD && picker == null
        override fun hold(id: Int) {
            words.items.getOrNull(spots[id].index)?.let { actions.onWordHeld(it) }
        }
        override fun press(id: Int) {
            val s = spots[id]
            actions.onLineTouched()
            if (s.what == What.MIC && picker == null) actions.onMic(true, 0)
            release(s, 0)
        }
    }

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = nodes

    companion object {
        private const val BUTTON = 46f
        private val TIDE = intArrayOf(70, 105, 190)
        /** Behind the moon: every tool, whatever is on the arc. */
        val TRAY = listOf(Tool.CLIPBOARD, Tool.EMOJI, Tool.EDIT, Tool.LAYOUT, Tool.SETTINGS, Tool.HIDE)
    }
}
