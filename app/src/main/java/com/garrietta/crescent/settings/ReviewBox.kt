package com.garrietta.crescent.settings

import android.annotation.SuppressLint
import android.view.View
import android.widget.LinearLayout
import com.garrietta.crescent.AiTuner
import com.garrietta.crescent.core.TuneAdvisor
import com.garrietta.crescent.layout.LayoutEngine
import com.garrietta.crescent.layout.LayoutRepository
import com.garrietta.crescent.layout.Posture
import java.util.Locale

/**
 * The Gemini or Groq review of how the keyboard fits: ask for one, see what it says, apply it or
 * not. It is sent numbers about keys and taps, never words, and shows them to whoever asks.
 */
@SuppressLint("ViewConstructor")
class ReviewBox(private val k: Kit, private val h: Host, private val inTest: Boolean = false, private val applied: (String) -> Unit = {}) : LinearLayout(k.context) {
    private val p = h.prefs
    private val said = k.text("", 16f)
    private val acts = k.column()
    private val ask = k.button("Review my typing") { review() }
    private val waiting = k.column()

    init {
        orientation = VERTICAL
        val who = k.note("")
        addView(who.apply { setPadding(0, k.dp(6), 0, k.dp(8)) })
        h.follow { who.text = "An AI looks at where your taps land and suggests small moves. " + AiTuner.providerStatus(p) }
        addView(waiting)
        addView(ask, LayoutParams(-1, -2))
        addView(said.apply { visibility = View.GONE; setPadding(0, k.dp(12), 0, k.dp(4)) })
        addView(acts)
        if (!inTest) {
            addView(k.choice("Ask", null, listOf("auto" to "Either", "gemini" to "Gemini", "groq" to "Groq"), { p.aiTuneProvider }) { p.aiTuneProvider = it; h.refresh() })
            addView(k.toggle("Review by itself", "", { p.aiTuneAuto }) { p.aiTuneAuto = it }.apply {
                // keys that keep to one line aren't moved one by one, so there is nothing to do without asking
                h.follow { say("About once a day, after 400 new letters. " + if (p.evenKeys) "What it suggests waits here for you" else "Key moves are made while the keyboard is away, and can be undone from it") }
            })
            val last = k.note("")
            addView(last.apply { setPadding(0, k.dp(4), 0, k.dp(6)) })
            h.follow {
                last.text = p.aiLastResult
                last.visibility = if (p.aiLastResult.isBlank()) View.GONE else View.VISIBLE
                showWaiting()
            }
            val sent = k.note("").apply { visibility = View.GONE; setTextIsSelectable(true); textSize = 13f }
            addView(k.button("Show what is sent", Kit.Look.BARE) {
                if (sent.visibility == View.VISIBLE) sent.visibility = View.GONE else h.later({ TuneAdvisor.payload(engine().reviewSnapshot()) }) { r ->
                    sent.text = r.getOrDefault("This screen's layout couldn't be read")
                    sent.visibility = View.VISIBLE
                }
            }, LayoutParams(-2, -2))
            addView(sent, LayoutParams(-1, -2).apply { bottomMargin = k.dp(10) })
        }
    }

    private fun engine() = LayoutRepository.engine(h.activity, p, h.screen())

    private fun line(s: String) = k.note(s).apply { setPadding(0, k.dp(4), 0, k.dp(6)) }

    private fun review() {
        val who = AiTuner.provider(p)
        if (who == null) {
            h.say(AiTuner.providerStatus(p), "Add a key") { h.open(Part.VOICE, "Gemini API key") }
            return
        }
        ask.isEnabled = false
        ask.text = "Asking ${who.label}…"
        acts.removeAllViews()
        said.visibility = View.GONE
        h.later({
            val snap = engine().reviewSnapshot()
            val advice = AiTuner.review(p, snap)
            Triple(snap, advice, engine().possible(advice.shifts, advice.moves))
        }) { r ->
            ask.isEnabled = true
            ask.text = "Review my typing again"
            r.onSuccess { (snap, advice, can) -> show(snap, advice, can) }
            r.onFailure {
                said.text = it.message ?: "The review didn't come through. Try again in a moment"
                said.visibility = View.VISIBLE
            }
        }
    }

    /** What the review says, and what of it can be done here ([can]): only that is promised. */
    private fun show(snap: TuneAdvisor.Snapshot, a: TuneAdvisor.Advice, can: LayoutEngine.Way) {
        val split = snap.mode == "SPLIT"
        val lines = ArrayList<String>()
        lines.add(a.summary.ifBlank { "It would leave everything as it is" })
        for ((half, d) in can.shifts) if (split || half == 0) lines.add(AiTuner.describeShift(half, d, split))
        if (can.moves.isNotEmpty()) lines.add(can.moves.entries.joinToString("; ") { (slot, d) -> AiTuner.describeMove(snap.key(slot)?.label ?: '?', d) })
        val stuck = a.moves.keys - can.moves.keys
        if (stuck.isNotEmpty()) lines.add("No room to move " + stuck.joinToString(", ") { (snap.key(it)?.label ?: '?').toString() })
        for ((name, v) in a.settings) lines.add(settingName(name) + " " + String.format(Locale.US, "%.0f%%", v * 100))
        a.splitRows?.let { lines.add("Left thumb types " + it.joinToString(", ") + " letters of the three rows") }
        said.text = lines.joinToString("\n")
        said.visibility = View.VISIBLE
        acts.removeAllViews()
        if (can.shifts.isEmpty() && can.moves.isEmpty() && a.settings.isEmpty() && a.splitRows == null) return
        acts.addView(k.button("Make these changes", Kit.Look.GO) {
            acts.removeAllViews()
            h.later({ make(a.shifts, a.moves, AiTuner.decodeSettings(AiTuner.encodeSettings(a, h.screen().posture.id))) }) { r ->
                p.aiPendingSettings = ""
                p.aiLastResult = r.getOrDefault("The last review couldn't be applied")
                h.say(p.aiLastResult)
                h.refit()
                h.refresh()
                applied(p.aiLastResult)
            }
        }, LayoutParams(-1, -2).apply { topMargin = k.dp(6); bottomMargin = k.dp(6) })
    }

    /** Whole halves first, then single keys on top, then sizes. Returns what was done, in words. */
    private fun make(shifts: Map<Int, DoubleArray>, moves: Map<String, DoubleArray>, settings: Map<String, String>): String {
        val e = engine()
        e.store.keepBefore(e.posture.id, "the AI review", p)
        val done = ArrayList<String>()
        if (shifts.isNotEmpty() && e.applyShift(shifts)) done.add("moved the keyboard")
        val n = if (moves.isEmpty()) 0 else e.applyAdvice(moves)
        if (n > 0) done.add("moved $n ${if (n == 1) "key" else "keys"}")
        e.forgetSteps()
        p.bumpErgo()
        if (AiTuner.applySettings(p, settings, h.screen().posture.id) > 0) done.add("changed the size")
        return when {
            done.isNotEmpty() -> "The review " + done.joinToString(", ")
            p.freeze -> "Nothing moved, because the keys are held still"
            else -> "Nothing needed to move"
        }
    }

    /** Ideas an automatic review left for a person to decide. */
    private fun showWaiting() {
        waiting.removeAllViews()
        val ideas = AiTuner.decodeSettings(p.aiPendingSettings)
        if (ideas.isEmpty()) return
        val where = ideas["posture"]?.let { Posture.fromId(it) }
        waiting.addView(line("The last review suggests: " + ideas.entries.filter { it.key != "posture" }
            .joinToString(", ") { settingName(it.key).lowercase() + " " + it.value.replace(",", " / ") } + (where?.let { " (${it.label.lowercase()})" } ?: "")))
        val row = LinearLayout(k.context)
        row.addView(k.button("No thanks") { p.aiPendingSettings = ""; h.refresh() }, LayoutParams(0, -2, 1f))
        row.addView(k.button("Do it", Kit.Look.GO) {
            val here = h.screen().posture.id
            h.later({ make(if ((ideas["posture"] ?: here) == here) AiTuner.shiftsOf(ideas) else emptyMap(), emptyMap(), ideas) }) { r ->
                p.aiPendingSettings = ""
                h.say(r.getOrDefault("That couldn't be applied"))
                h.refit()
                h.refresh()
            }
        }, LayoutParams(0, -2, 1f).apply { marginStart = k.dp(10) })
        waiting.addView(row, LayoutParams(-1, -2).apply { bottomMargin = k.dp(12) })
    }

    companion object {
        fun settingName(key: String) = when (key) {
            "keyScale" -> "Key size"
            "keyHeight" -> "Key height"
            "keyWidth" -> "Key width"
            "sculpt" -> "Curve"
            "splitRows" -> "Letters for the left thumb"
            "shift0" -> "Move the left half (mm)"
            "shift1" -> "Move the right half (mm)"
            else -> key
        }
    }
}
