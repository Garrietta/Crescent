package com.garrietta.crescent

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.layout.LayoutRepository
import com.garrietta.crescent.layout.Screen
import com.garrietta.crescent.layout.LayoutStore
import com.garrietta.crescent.layout.Posture
import com.garrietta.crescent.settings.Part
import org.junit.After
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import kotlin.math.cos
import kotlin.math.sin

/** The app's own screens: the map of settings, a whole typing test, and a measurement of both thumbs. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class AppTour {
    private val d = Driver()
    private val dp get() = d.ctx.resources.displayMetrics.density

    @Before fun ready() {
        d.choose()
        Prefs(d.ctx).apply { markSeen("arc"); autoUpdateCheck = false; theme = "dark"; updateAvailableBuild = 0 }
    }

    @After fun put() = d.reset()

    private fun settings(label: String) {
        val a = d.open(SettingsActivity::class.java)
        d.pause(1500)
        d.shot("app_${label}_home")
        for (p in Part.entries) {
            if (!d.seen(a, "Touch the part you want to change")) d.press(a, "Back")
            d.press(a, p.title)
            d.pause(500)
            d.check("$label: ${p.title} opens", d.seen(a, "Back"))
            d.shot("app_${label}_${p.name.lowercase()}")
            d.press(a, "Back")
        }
        // the picture of the keyboard is the way in
        val deck = d.onMain { d.deckNow() }
        d.check("$label: the keyboard is on the page", deck != null)
        d.tap(d.char(' '))
        d.pause(500)
        d.check("$label: touching space opens Space and delete", d.seen(a, "Tools on the arc"))
        d.press(a, "Back")
        d.press(a, "Search settings")
        d.pause(900)
        d.type("dark")
        d.pause(500)
        d.shot("app_${label}_search")
        d.check("$label: “dark” finds the theme", d.seen(a, "Theme"))
        d.press(a, "Theme")
        d.pause(700)
        d.press(a, "Day")
        d.pause(900)
        d.same("$label: the theme is day", "light", Prefs(d.ctx).theme)
        d.shot("app_${label}_keys_day")
        d.onMain { a.finish() }
        Prefs(d.ctx).theme = "dark"
    }

    @Test fun a_settingsFolded() { d.folded(); settings("cover"); d.finish() }
    @Test fun a_settingsUnfolded() { d.unfolded(); settings("main"); d.finish() }

    /** Sweeps an arc round a pivot in the corner, as a thumb does. */
    private fun sweep(right: Boolean, radiusMm: Double, w: Int, h: Int) {
        val px = 420 / 25.4
        val cx = if (right) w + 4 * px else -4 * px
        val cy = h - 6 * px
        val pts = (0..14).map { i ->
            val a = Math.toRadians(8.0 + 74.0 * i / 14)
            floatArrayOf((cx + (if (right) -1 else 1) * cos(a) * radiusMm * px).toFloat(), (cy - sin(a) * radiusMm * px).toFloat())
        }.map { floatArrayOf(it[0].coerceIn(3f, w - 3f), it[1].coerceIn(3f, h - 3f)) }
        d.slide(pts, each = 5)
        d.pause(250)
    }

    @Test fun b_measure() {
        d.folded()
        val a = d.open(SetupActivity::class.java)
        d.pause(1200)
        d.shot("measure_hello")
        d.press(a, "Start")
        val w = 1248
        val h = 1972
        for (right in listOf(true, false)) {
            sweep(right, 62.0, w, h)
            if (right) d.shot("measure_sweep")
            sweep(right, 60.0, w, h)
            sweep(right, 26.0, w, h)
            repeat(3) { d.tap(floatArrayOf(if (right) w - 28f * 16.5f else 28f * 16.5f, h - 34f * 16.5f)); d.pause(150) }
        }
        d.check("the fit is worked out", d.comes(a, "Your fit"))
        d.pause(600)
        d.shot("measure_result")
        d.press(a, "Keep it")
        d.pause(1200)
        d.check("the measurements are saved", d.onMain { LayoutStore(d.ctx).isCalibrated(Posture.current(d.ctx).id) })
        d.finish()
    }

    @Test fun c_typingTest() = typingTest(false)

    /** Where all keys keep to one standard only the keyboard as a whole can move, and touch areas do the rest. */
    @Test fun d_typingTestEvenKeys() = try { typingTest(true) } finally { Prefs(d.ctx).apply { evenKeys = false; bumpErgo() } }

    private fun typingTest(even: Boolean) {
        val name = if (even) "test_even" else "test"
        d.folded()
        Prefs(d.ctx).apply { evenKeys = even; bumpErgo() }
        val kept = LayoutStore(d.ctx).tests(Posture.current(d.ctx).id).size
        // a person whose thumbs land high and to the right
        val a = d.takeTest(21f, -18f)
        d.pause(600)
        d.shot("${name}_results")
        if (even) d.check("it says what will be seen", d.reads(a, "The keyboard moves ", 1000))
        fun keys() = LayoutRepository.engine(d.ctx, Prefs(d.ctx), Screen.of(d.ctx)).layout.associateBy { it.slot }
        val before = keys()
        d.press(a, "Make these changes")
        d.check("the changes are made", d.comes(a, "Done"))
        d.pause(600)
        d.shot("${name}_applied")
        d.same("the test is kept", kept + 1, LayoutStore(d.ctx).tests(Posture.current(d.ctx).id).size)
        val after = keys()
        val right = before.keys.map { after.getValue(it).x - before.getValue(it).x }.average()
        val up = before.keys.map { after.getValue(it).y - before.getValue(it).y }.average()
        if (even) {
            d.check("the keyboard went up to where the taps land, and stayed in the middle", kotlin.math.abs(right) < 0.01 && up > 0.15) { "%.2f mm right, %.2f mm up".format(right, up) }
            val lean = LayoutRepository.engine(d.ctx, Prefs(d.ctx), Screen.of(d.ctx)).let { e -> listOf("r0c2", "r0c4", "r1c0", "r0c8").map { e.touchModelMm(it)[0] }.average() }
            d.check("touch areas went to the right, where it can't", lean > 0.3) { "%.2f mm".format(lean) }
        } else d.check("the keys went to where the taps land", right > 0.25 && up > 0.15) { "%.2f mm right, %.2f mm up".format(right, up) }
        d.log("the test moved the keys %.2f mm right, %.2f mm up".format(right, up))
        d.press(a, "Undo")
        d.check("the changes are offered again", d.comes(a, "Make these changes"))
        d.pause(600)
        d.shot("${name}_undone")
        val back = keys()
        val off = before.keys.maxOf { kotlin.math.hypot(back.getValue(it).x - before.getValue(it).x, back.getValue(it).y - before.getValue(it).y) }
        d.check("undo puts every key back", off < 0.05) { "one is $off mm away" }
        d.onMain { a.finish() }
        d.finish()
    }
}
