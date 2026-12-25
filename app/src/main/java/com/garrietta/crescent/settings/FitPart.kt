package com.garrietta.crescent.settings

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.garrietta.crescent.SetupActivity
import com.garrietta.crescent.TrainActivity
import com.garrietta.crescent.core.TypingStats
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.keyboard.Pages
import com.garrietta.crescent.layout.LayoutEngine
import com.garrietta.crescent.layout.LayoutRepository
import com.garrietta.crescent.layout.LayoutStore
import com.garrietta.crescent.layout.Mode
import com.garrietta.crescent.layout.Posture
import com.garrietta.crescent.layout.Screen
import com.garrietta.crescent.panels.LayoutPanel
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Where the keys are, and why. Everything here is about the screen the phone is showing now. */
internal fun fitPart(h: Host): List<Group> {
    val p = h.prefs
    val here = h.screen()
    val id = here.posture.id
    val modes = LayoutEngine.modeCycle(here.display)
    fun mode() = LayoutEngine.modeFor(p, here.posture, here.display)

    /** Changes the saved fit in the background, then shows it. [act] says what to tell the person. */
    fun change(act: (LayoutEngine) -> String) = h.later({
        val e = LayoutRepository.engine(h.activity, p, here)
        val said = act(e)
        p.bumpErgo()
        said
    }) { r ->
        h.say(r.getOrDefault("That didn't work"))
        h.refit()
        h.refresh()
    }

    fun store(act: (LayoutStore) -> String) = h.later({
        val said = act(LayoutStore(h.activity))
        p.bumpErgo()
        said
    }) { r ->
        h.say(r.getOrDefault("That didn't work"))
        h.refit()
        h.refresh()
    }

    return listOf(
        Group("${here.posture.label} screen",
            Item("Layout", "split curved one hand handed thumb floating mode") { k ->
                k.choice("Layout", null, modes.map { it.name to LayoutPanel.name(it) }, { mode().name }) {
                    p.setModeFor(id, it)
                    h.refit()
                    h.redraw()
                }
            },
            Item("Typing test", "train tune accuracy speed practice learn") { k ->
                val line = k.action("Typing test", null, "Start") { h.start(TrainActivity::class.java) }
                h.follow { h.later({ LayoutStore(h.activity).tests(id).size }) { r ->
                    val n = r.getOrDefault(0)
                    line.say(if (n == 0) "Type eight short lines and the keys move to where your thumbs land" else "$n so far on this screen. Each one adds to the ones before")
                } }
                line
            },
            Item("Measure my thumbs", "setup reach calibrate sweep arc") { k ->
                val line = k.action("Measure my thumbs", null, "Start") { h.start(SetupActivity::class.java) }
                h.follow { h.later({ LayoutStore(h.activity).isCalibrated(id) }) { r ->
                    line.say(if (r.getOrDefault(false)) "Measured. Do it again if you hold the phone differently now" else "Two sweeps with each thumb, about 30 seconds")
                } }
                line
            },
            Item("Undo the last change to my keys", "revert automatic adjustment tune back typing test review") { k ->
                val line = k.action("Undo the last change to my keys", null, "Undo") {
                    change { e ->
                        if (e.undoTune()) "The keys are back where they were"
                        else e.store.putBack(id, p)?.let { "This screen is as it was before $it" } ?: "There is nothing to undo yet"
                    }
                }
                h.follow { h.later({
                    val s = LayoutStore(h.activity)
                    if (s.hasStep(id, mode().name, p.evenKeys)) "The last small move from everyday typing"
                    else s.undoable(id)?.let { (what, at) -> "Back to before $what of ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(at))}" }
                }) { r ->
                    val step = r.getOrNull()
                    line.say(step ?: "Nothing to undo yet")
                    line.can(step != null)
                } }
                line
            },
        ),
        Group("As you type",
            Item("Keep learning", "adapt touch targets everyday typing tune") { k ->
                k.toggle("Keep learning", "Between typing sessions, keys creep a fraction of a millimetre toward where you hit them, for as long as that helps", { p.learning }) { p.learning = it }
            },
            Item("Hold the keys still", "freeze lock layout position") { k ->
                k.toggle("Hold the keys still", "It still learns what you mean, but nothing you see moves", { p.freeze }) { p.freeze = it }
            },
            Item("How you type", "insights statistics accuracy missed keys slips") { k ->
                val line = Kit.Line(k, "How you type", "")
                h.follow { h.later({ insight(h.activity, p, here) }) { r -> line.say(r.getOrDefault("Nothing measured yet")) } }
                line
            },
        ),
        Group("AI review", Item("AI review", "gemini groq suggestion layout analysis automatic") { k -> ReviewBox(k, h) }),
        Group("Shape",
            Item("Even, mirrored keys", "aesthetic symmetry symmetrical design tidy neat uniform consistent align straight own size") { k ->
                k.toggle("Even, mirrored keys", "One key size and one curve, with both sides alike. Your taps shape each key's touch area instead, out of sight. Off, every key has a size and place of its own", { p.evenKeys }) { p.evenKeys = it; h.refit(); h.refresh() }
            },
            Item("Curve", "sculpt shape grid classic ergonomic") { k ->
                fun move(v: Int) { p.sculpt = v / 100f; h.refit() }
                k.slider("Curve", 0, 160, 5, { (p.sculpt * 100).toInt() },
                    { when { it < 15 -> "Straight grid"; it < 70 -> "Gentle"; it < 120 -> "Fitted"; else -> "Strong" } }, ::move, ::move).also { v ->
                    // rows that run straight across have no curve to set
                    h.follow { v.visibility = if (p.evenKeys && mode() != Mode.FULL && !p.convergingRows) View.GONE else View.VISIBLE }
                }
            },
            Item("Rows fan round each thumb", "converging rows curve") { k ->
                k.toggle("Rows fan round each thumb", "Off, each row runs straight across", { p.convergingRows }) { p.convergingRows = it; h.refit(); h.refresh() }.also { v ->
                    // one curve goes right across the curved keyboard
                    h.follow { v.visibility = if (mode() == Mode.FULL) View.GONE else View.VISIBLE }
                }
            },
            if (Mode.SPLIT !in modes) null else Item("Tall space keys", "split bigger vertical space bar") { k ->
                k.toggle("Tall space keys", "On the split keyboard", { p.verticalCenterSpace }) { p.verticalCenterSpace = it; h.refit() }
            },
            if (Mode.SPLIT !in modes) null else Item("Show the app between the halves", "background solid plate transparent split") { k ->
                k.toggle("Show the app between the halves", "Off, one plate runs across the screen", { p.background != "solid" }) { p.background = if (it) "pads" else "solid"; h.refit() }
            },
            if (Mode.SPLIT !in modes) null else Item("Which thumb types what", "split letters halves left right t y b both") { k -> SplitEditor(k, h, id) },
        ),
        Group("Start over",
            Item("Put keys back to my measured fit", "reset undo adjustments") { k ->
                k.confirm("Put keys back to my measured fit", null, "Put back", "Drop every small move it made on this layout?") {
                    change { it.resetToBase(); "The keys are back to your measured fit" }
                }
            },
            Item("Put reach and position back", "reset typing test shift reach") { k ->
                k.confirm("Put reach and position back", null, "Put back", "Undo how far typing tests moved the whole keyboard on this screen?") {
                    store { if (it.resetReach(id)) "Reach and position are as you measured them" else "Typing tests haven't moved the keyboard here" }
                }
            },
            Item("Forget learned typing", "reset clear delete touch") { k ->
                k.confirm("Forget learned typing", null, "Forget", "Forget where your thumbs land on this screen? Your measurements and typing tests stay") {
                    store { it.forgetLearning(id); "Forgotten on this screen" }
                }
            },
            Item("Remove my measurements", "reset thumb setup calibration delete generic") { k ->
                k.confirm("Remove my measurements", null, "Remove", "Go back to a keyboard made for nobody in particular on this screen?") {
                    store { it.forgetCalibration(id); "This screen has the general fit again" }
                }
            },
        ),
        Group("Every screen", Item("Every screen", "folded unfolded status fits") { k ->
            k.column().apply {
                for (q in Posture.ALL) {
                    val line = Kit.Line(k, q.label, "").apply { minimumHeight = k.dp(48); setPadding(0, k.dp(4), 0, k.dp(4)) }
                    addView(line)
                    h.follow { h.later({
                        val s = LayoutStore(h.activity)
                        val reach = s.reachSummary(q.id)
                        s.summary(q.id).replace(" · ", ", ") + if (reach.isEmpty()) "" else ". Last change: " + reach.replace(NOTHING, "")
                    }) { r -> line.say(r.getOrDefault("")) } }
                }
            }
        }),
    )
}

/** The part of a move that is no move, as builds before 49 wrote it down: "0.0 mm right, 3.0 mm up". */
private val NOTHING = Regex("0\\.0 mm (left|right|up|down)(, | and )")

/** A letter's own name for people, from its slot. */
internal fun letterOf(slot: String): String = Pages.letters[slot]?.let { if (it.isLetter) it.label.uppercase() else it.name.lowercase() } ?: slot

/** What typing on this screen's layout has shown lately, in words. Reads storage. */
private fun insight(c: Context, prefs: Prefs, s: Screen): String {
    val mode = LayoutEngine.modeFor(prefs, s.posture, s.display)
    val t = TypingStats.load(LayoutStore(c).load(s.posture.id).optJSONObject("modes")?.optJSONObject(mode.name)?.optString("behavior", null))
    val n = t.letters()
    val out = ArrayList<String>()
    if (n < 20) return "Nothing to show until you have typed a few sentences on this layout"
    out.add(String.format(Locale.US, "%.0f of 100 taps land on the key you meant", 100 * t.accuracy()))
    val worst = t.worstKeys(4, 15.0)
    if (worst.isNotEmpty()) out.add("Missed most: " + worst.joinToString(", ") { String.format(Locale.US, "%s %.0f%%", letterOf(it), 100 * t.keys[it]!!.missRate()) })
    val slips = t.topConfusions(4, 2.0)
    if (slips.isNotEmpty()) out.add("Usual slips: " + slips.joinToString(", ") { "${letterOf(it.landed)} for ${letterOf(it.meant)}" })
    if (t.swipes() >= 5) out.add(String.format(Locale.US, "%.0f of 100 swipes give the word you wanted first time", 100 * t.swipeAccuracy()))
    return out.joinToString("\n")
}

/**
 * The letters of the split keyboard, each in the colour of the thumb that types it. Touching one
 * near the gap sends it across; holding the last one before the gap puts it on both halves.
 */
private class SplitEditor(private val k: Kit, private val h: Host, private val posture: String) : LinearLayout(k.context) {
    private val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val keys = rows.map { ArrayList<TextView>() }

    init {
        orientation = VERTICAL
        setPadding(0, k.dp(11), 0, k.dp(12))
        addView(k.text("Which thumb types what"))
        addView(k.note("Touch a letter by the gap to send it to the other half. Hold it to have it on both"), LayoutParams(-1, -2).apply { bottomMargin = k.dp(8); topMargin = k.dp(2) })
        for (r in rows.indices) {
            val line = LinearLayout(k.context).apply { gravity = Gravity.CENTER }
            for ((i, ch) in rows[r].withIndex()) {
                val v = k.text(ch.toString(), 18f).apply {
                    typeface = k.theme.type.medium
                    gravity = Gravity.CENTER
                    setPadding(0, 0, 0, 0)
                    setOnClickListener { move(r, i) }
                    setOnLongClickListener { share(r, i); true }
                }
                keys[r].add(v)
                line.addView(v, LayoutParams(0, k.dp(46), 1f).apply { setMargins(k.dp(2), k.dp(2.5f), k.dp(2), k.dp(2.5f)) })
            }
            addView(line, LayoutParams(-1, -2).apply { val pad = k.dp(13f * (10 - rows[r].length) / 2 * 1.2f); marginStart = pad; marginEnd = pad })
        }
        paint()
    }

    private fun most(r: Int) = rows[r].length - if (r == 2) 1 else 2
    private fun least(r: Int) = if (r == 2) 1 else 2

    private fun paint() {
        val split = h.prefs.splitRowsFor(posture)
        val both = h.prefs.splitSharedFor(posture)
        val p = k.pal
        val gap = k.dp(9)
        for (r in rows.indices) for ((i, v) in keys[r].withIndex()) {
            val shared = both[r] && i == split[r] - 1
            val left = i < split[r]
            v.setTextColor(if (left || shared) p.ink else p.onGo)
            val body = when {
                shared -> GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(p.liveSoft, p.liveSoft, p.goBottom, p.goBottom)).apply { cornerRadius = k.dp(12).toFloat() }
                left -> k.shape(p.liveSoft, 12f)
                else -> k.shape(p.goTop, 12f)
            }
            v.background = k.pressed(body, 12f)
            v.contentDescription = rows[r][i].uppercase() + if (shared) ", both thumbs" else if (left) ", left thumb" else ", right thumb"
            (v.layoutParams as LayoutParams).let {
                it.marginEnd = if (i == split[r] - 1) gap else k.dp(2)
                it.marginStart = if (i == split[r]) gap else k.dp(2)
                v.layoutParams = it
            }
        }
    }

    private fun save(split: IntArray, both: BooleanArray) {
        h.prefs.setSplitRowsFor(posture, split)
        h.prefs.setSplitSharedFor(posture, both)
        paint()
        h.refit()
    }

    private fun move(r: Int, i: Int) {
        val split = h.prefs.splitRowsFor(posture)
        val both = h.prefs.splitSharedFor(posture)
        split[r] = (if (i < split[r]) i else i + 1).coerceIn(least(r), most(r))
        both[r] = false // a gap that moved starts unshared
        save(split, both)
    }

    private fun share(r: Int, i: Int) {
        val split = h.prefs.splitRowsFor(posture)
        val both = h.prefs.splitSharedFor(posture)
        when {
            i == split[r] - 1 -> both[r] = !both[r]
            i == split[r] && !both[r] && split[r] + 1 <= most(r) -> {
                split[r]++
                both[r] = true
            }
            else -> {
                h.say("Only a letter next to the gap can be on both halves")
                return
            }
        }
        save(split, both)
    }
}
