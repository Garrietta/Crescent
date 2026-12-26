package com.garrietta.crescent

import android.content.res.Configuration
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.garrietta.crescent.core.Even
import com.garrietta.crescent.core.LayoutSolver
import com.garrietta.crescent.core.Templates
import com.garrietta.crescent.core.ThumbProfile
import com.garrietta.crescent.design.Finish
import com.garrietta.crescent.design.Icons
import com.garrietta.crescent.design.Theme
import com.garrietta.crescent.design.Type
import com.garrietta.crescent.keyboard.Board
import com.garrietta.crescent.keyboard.KeyScene
import com.garrietta.crescent.keyboard.KeyboardView
import com.garrietta.crescent.keyboard.Pages
import com.garrietta.crescent.keyboard.SceneBuilder
import com.garrietta.crescent.keyboard.SceneSpec
import com.garrietta.crescent.keyboard.Tool
import com.garrietta.crescent.layout.LayoutEngine
import com.garrietta.crescent.layout.LayoutRepository
import com.garrietta.crescent.layout.LayoutStore
import com.garrietta.crescent.layout.Posture
import com.garrietta.crescent.layout.Screen
import com.garrietta.crescent.settings.Kit
import com.garrietta.crescent.settings.PageActivity
import com.garrietta.crescent.settings.StillKeys
import com.garrietta.crescent.studio.SweepView
import kotlin.math.hypot

/**
 * Measures both thumbs on the screen that is open: the farthest easy arc twice, the nearest one,
 * then where the thumb rests. Shows the keyboard that comes of it, at its real size and place,
 * before anything is saved.
 */
class SetupActivity : PageActivity(), SweepView.Host {

    private enum class Step(val right: Boolean, val ask: SweepView.Ask, val near: Boolean, val need: Int) {
        HELLO(false, SweepView.Ask.NOTHING, false, 0),
        RIGHT_FAR(true, SweepView.Ask.SWEEP, false, 2), RIGHT_NEAR(true, SweepView.Ask.SWEEP, true, 1), RIGHT_REST(true, SweepView.Ask.TAPS, false, 3),
        LEFT_FAR(false, SweepView.Ask.SWEEP, false, 2), LEFT_NEAR(false, SweepView.Ask.SWEEP, true, 1), LEFT_REST(false, SweepView.Ask.TAPS, false, 3),
        DONE(false, SweepView.Ask.NOTHING, false, 0),
    }

    /** What one thumb did, in millimetres. */
    private class Thumb {
        val far = ArrayList<DoubleArray>()
        val near = ArrayList<DoubleArray>()
        val rest = ArrayList<DoubleArray>()
        val lean = ArrayList<Double>()
        val width = ArrayList<Double>()
    }

    private lateinit var glass: SweepView
    private lateinit var title: TextView
    private lateinit var body: TextView
    private lateinit var go: TextView
    private lateinit var other: TextView
    private lateinit var where: Screen
    private var thumbs = arrayOf(Thumb(), Thumb())
    private var step = Step.HELLO
    private var count = 0
    private var fit: Pair<ThumbProfile, ThumbProfile>? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        where = screen()
        build()
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        val now = screen()
        val moved = now.posture != where.posture
        where = now
        if (moved) {
            restart(Step.HELLO)
            say("This is the ${now.posture.label.lowercase()} screen, which has a fit of its own")
        }
        build()
    }

    private fun build() {
        val root = freshRoot()
        glass = SweepView(kit, where.display, this)
        root.addView(glass, FrameLayout.LayoutParams(-1, -1))
        val panel = kit.column()
        title = kit.text("", Type.TITLE, bold = true).apply { isAccessibilityHeading = true }
        body = kit.text("", color = kit.pal.ink2)
        go = kit.button("", Kit.Look.GO) { press() }
        other = kit.button("", Kit.Look.BARE) { second() }
        panel.addView(title)
        panel.addView(body, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(6); bottomMargin = kit.dp(12) })
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(go)
        row.addView(other, LinearLayout.LayoutParams(-2, -2).apply { marginStart = kit.dp(14) })
        panel.addView(row)
        root.addView(panel, FrameLayout.LayoutParams(minOf(resources.displayMetrics.widthPixels, kit.dp(640)), -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        root.setOnApplyWindowInsetsListener { _, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            panel.setPadding(kit.dp(22) + b.left, kit.dp(18) + b.top, kit.dp(22) + b.right, 0)
            insets
        }
        setContentView(root)
        // the bottom edge belongs to the thumbs while they are measured
        window.decorView.windowInsetsController?.let {
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(WindowInsets.Type.navigationBars())
        }
        show()
    }

    private fun restart(at: Step) {
        thumbs = arrayOf(Thumb(), Thumb())
        fit = null
        step = at
        count = 0
        if (this::glass.isInitialized) glass.clear()
    }

    private fun mine() = thumbs[if (step.right) 1 else 0]

    // ------------------------------------------------------------------ steps

    private fun show() {
        glass.step = step.ordinal
        glass.ask = step.ask
        glass.right = step.right
        glass.near = step.near
        val thumb = if (step.right) "right" else "left"
        other.visibility = View.VISIBLE
        // nothing to do again before the first sweep
        go.visibility = if (step == Step.RIGHT_FAR && count == 0) View.GONE else View.VISIBLE
        kit.dress(go, if (step == Step.HELLO || step == Step.DONE) Kit.Look.GO else Kit.Look.QUIET)
        when (step) {
            Step.HELLO -> {
                title.text = "Fit Crescent to your thumbs"
                body.text = "Hold the phone just as you do when you type with both thumbs, and don't let go. This is for the ${where.posture.label.lowercase()} screen. " +
                    "The ${if (where.posture.cover) "unfolded" else "folded"} one gets its own"
                go.text = "Start"
                other.text = "Not now"
            }
            Step.DONE -> result()
            else -> {
                title.text = when {
                    step.ask == SweepView.Ask.TAPS -> "Rest your $thumb thumb"
                    step.near -> "The closest arc for your $thumb thumb"
                    else -> "The farthest easy arc for your $thumb thumb"
                }
                body.text = when {
                    step.ask == SweepView.Ask.TAPS -> if (count == 0) "Tap three times where it lies when you are about to type" else if (count == 1) "Two more" else "One more"
                    step.near -> "Curl it in and sweep as near its base as is still comfortable"
                    count == 0 -> "Sweep up from the bottom edge and across, like a wiper. As far as it goes without a stretch"
                    else -> "Once more, the same way"
                }
                go.text = if (count == 0) "Do the last one again" else "Do this one again"
                other.text = "Stop"
            }
        }
        glass.invalidate()
    }

    private fun press() {
        when (step) {
            Step.HELLO -> { restart(Step.RIGHT_FAR); show() }
            Step.DONE -> if (fit == null) { restart(Step.RIGHT_FAR); show() } else keep()
            else -> {
                // with nothing done here yet, it is the one before that went wrong
                if (count == 0) step = Step.entries[step.ordinal - 1]
                when {
                    step.ask == SweepView.Ask.TAPS -> mine().rest.clear()
                    step.near -> mine().near.clear()
                    else -> mine().far.clear()
                }
                glass.clearStep(step.ordinal)
                count = 0
                show()
            }
        }
    }

    private fun second() {
        if (step == Step.DONE && fit != null) {
            restart(Step.RIGHT_FAR)
            build()
        } else finish()
    }

    override fun back() {
        if (step.ordinal in Step.RIGHT_FAR.ordinal..Step.DONE.ordinal) {
            restart(Step.HELLO)
            build()
        } else finish()
    }

    private fun next() {
        step = Step.entries[step.ordinal + 1]
        count = 0
        show()
    }

    override fun onSweep(points: List<DoubleArray>, orientation: Double, majorPx: Double) {
        var length = 0.0
        for (i in 1 until points.size) length += hypot(points[i][0] - points[i - 1][0], points[i][1] - points[i - 1][1])
        if (points.size < 12 || length < SHORTEST_MM) {
            glass.dropLast()
            body.text = "That was too short. Sweep one long, slow arc"
            return
        }
        val m = mine()
        (if (step.near) m.near else m.far).addAll(evenly(points, 1.5))
        if (!orientation.isNaN() && orientation != 0.0) m.lean.add(orientation)
        if (majorPx > 0) m.width.add(majorPx / where.display.pxPerMmX)
        count++
        if (count >= step.need) next() else show()
    }

    override fun onRest(x: Double, y: Double) {
        mine().rest.add(doubleArrayOf(x, y))
        count++
        if (count >= step.need) next() else show()
    }

    /** Points a fixed way apart, so the slow and fast stretches of a sweep count the same. */
    private fun evenly(p: List<DoubleArray>, every: Double): List<DoubleArray> {
        val out = arrayListOf(p[0])
        var run = 0.0
        for (i in 1 until p.size) {
            run += hypot(p[i][0] - p[i - 1][0], p[i][1] - p[i - 1][1])
            if (run >= every) {
                out.add(p[i])
                run = 0.0
            }
        }
        return out
    }

    // ------------------------------------------------------------------ the result

    private fun result() {
        title.text = "One moment"
        body.text = ""
        go.visibility = View.GONE
        other.visibility = View.GONE
        val s = where
        val (left, right) = thumbs
        later({ solve(s, left, right) }) { r ->
            go.visibility = View.VISIBLE
            other.visibility = View.VISIBLE
            val got = r.getOrNull()
            if (got == null) {
                title.text = "That didn't measure up"
                body.text = "The sweeps were too short to tell your reach. Long, smooth arcs work best"
                go.text = "Start over"
                other.text = "Not now"
                return@later
            }
            val (l, rt, scene) = got
            fit = l to rt
            glass.showReach(l, rt)
            title.text = "Your fit"
            body.text = "The shaded ground is what each thumb covers without a stretch. The keys you use most sit in the middle of it, and typing keeps refining them"
            go.text = "Keep it"
            other.text = "Measure again"
            showKeys(scene)
        }
    }

    private fun solve(s: Screen, left: Thumb, right: Thumb): Triple<ThumbProfile, ThumbProfile, KeyScene>? {
        fun one(isRight: Boolean, t: Thumb) = ThumbProfile.fit(isRight, t.far, t.near, t.rest, s.display.widthMm, s.display.heightMm)?.apply {
            if (t.lean.isNotEmpty()) touchOrientation = t.lean.average()
            if (t.width.isNotEmpty()) touchMajor = t.width.average()
        }
        val l = one(false, left) ?: return null
        val r = one(true, right) ?: return null
        val mode = LayoutEngine.modeFor(prefs, s.posture, s.display)
        val params = LayoutEngine.paramsFor(prefs, s.posture.id, s.display, mode, LayoutRepository.reserve(LayoutStore(this), s, mode))
        val specs = Templates.forMode(mode, prefs.splitRowsFor(s.posture.id), prefs.splitSharedFor(s.posture.id))
        val solved = LayoutSolver.solve(specs, mode, l, r, null, null, params)
        val keys = if (prefs.evenKeys) Even.of(solved, mode, params) else solved
        val scene = SceneBuilder.build(SceneSpec(
            Board.LETTERS, mode, keys, keys, keys, emptyMap(), emptyMap(), if (prefs.numberRow) Pages.underDigits(Pages.letters) else Pages.letters,
            s.display, params.pitchX, params.pitchY,
            l.pivotX, l.pivotY, r.pivotX, r.pivotY, s.widthPx, s.originX, s.navPx, s.density,
            numberRow = prefs.numberRow, lightAbove = Finish.of(prefs.finish) == Finish.PEBBLE, open = prefs.background != "solid",
        ))
        return Triple(l, r, scene)
    }

    private fun showKeys(scene: KeyScene) {
        val v = KeyboardView(this, StillKeys, Icons(this)).apply {
            arcTools = Tool.arc(prefs.arcTools)
            showHints = prefs.showHints
            setTheme(Theme.from(this@SetupActivity, prefs))
            picker = {}
            show(scene, false)
            alpha = 0.92f
        }
        // under the reach, which stays visible over the keys
        root.addView(v, 0, FrameLayout.LayoutParams(-1, scene.height, Gravity.BOTTOM))
        arrive(v)
    }

    private fun keep() {
        val (l, r) = fit ?: return
        go.isEnabled = false
        later({ LayoutStore(this).saveProfiles(where.posture.id, l, r); prefs.bumpErgo() }) {
            if (it.isFailure) {
                go.isEnabled = true
                say("The fit couldn't be saved")
            } else finish()
        }
    }

    private companion object {
        const val SHORTEST_MM = 25.0
    }
}
