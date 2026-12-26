package com.garrietta.crescent

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.garrietta.crescent.core.Even
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.keyboard.Pages
import com.garrietta.crescent.layout.LayoutRepository
import com.garrietta.crescent.layout.LayoutStore
import com.garrietta.crescent.layout.Mode
import com.garrietta.crescent.layout.Placed
import com.garrietta.crescent.layout.Screen
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.hypot

/** Even, mirrored keys: a keyboard fitted key by key is drawn to the standard, typed on by thumbs that know the old one, and given back. */
@RunWith(AndroidJUnit4::class)
class EvenTour {
    private val d = Driver()
    private val p get() = Prefs(d.ctx)

    @Before fun ready() {
        d.choose()
        p.apply { markSeen("arc"); autoUpdateCheck = false; updateAvailableBuild = 0; theme = "light"; finish = "pebble" }
        d.folded()
        LayoutStore(d.ctx).forgetCalibration("cover_port")
        p.setModeFor("cover_port", Mode.FULL.name)
    }

    @After fun put() {
        p.apply { evenKeys = false; theme = "dark"; finish = "moonstone" }
        LayoutStore(d.ctx).forgetCalibration("cover_port")
        p.bumpErgo()
        d.reset()
    }

    private fun keys(): Array<Placed> = LayoutRepository.engine(d.ctx, p, Screen.of(d.ctx)).layout

    private fun look(name: String) {
        val lab = d.lab()
        d.focus(lab, "text")
        d.type("tonigt")
        d.pause(400)
        d.portrait(name)
        d.onMain { lab.finish() }
        d.pause(500)
    }

    @Test fun theKeyboardInTheScreenshot() {
        Fits.plant(d, Mode.FULL, Fits.FOLDED, sized = false)
        val own = keys()
        val a = d.open(SettingsActivity::class.java)
        d.pause(1500)
        d.press(a, "Fit")
        d.pause(500)
        d.press(a, "Even, mirrored keys")
        d.pause(1500)
        d.check("the switch is on", p.evenKeys)
        d.shot("even_switched_on")
        val even = keys()
        val e = LayoutRepository.engine(d.ctx, p, Screen.of(d.ctx))
        val q = even.first { it.slot == "r0c0" }
        val letters = even.filter { Pages.letters[it.slot]?.isLetter == true }
        d.check("every letter is one size", letters.all { abs(it.w - q.w) < 1e-6 && abs(it.h - q.h) < 1e-6 })
        val mid = (e.params.xMin + e.params.xMax) / 2
        val sides = (0..4).map { "r0c$it" to "r0c${9 - it}" } + (0..3).map { "r1c$it" to "r1c${8 - it}" } + (0..3).map { "r2c$it" to "r2c${8 - it}" } + ("r3c0" to "r3c5")
        val bySlot = even.associateBy { it.slot }
        d.check("both sides are alike", sides.all { (l, r) ->
            val x = bySlot.getValue(l)
            val y = bySlot.getValue(r)
            abs(x.x + y.x - 2 * mid) < 1e-6 && abs(x.y - y.y) < 1e-6 && abs(x.rot + y.rot) < 1e-9 && abs(x.w - y.w) < 1e-6
        })
        d.check("it is at rest", Even.of(even, e.mode, e.params) === even)
        val was = own.associateBy { it.slot }
        val far = even.map { hypot(it.x - was.getValue(it.slot).x, it.y - was.getValue(it.slot).y) }
        d.check("keys go no further than they have to", far.average() < 1.2) { "%.2f mm on average, %.2f at most".format(far.average(), far.max()) }
        d.onMain { a.finish() }
        d.pause(500)
        look("even_even_keys")

        // thumbs that still go to where every key used to be, where nothing corrects what they type
        val lab = d.lab()
        val f = d.focus(lab, "password")
        val said = "thequickbrownfoxjumpsoverthelazydog"
        for (c in said) {
            val k = Fits.FOLDED.entries.first { Pages.letters[it.key]?.label == c.toString() }.value
            d.tap(floatArrayOf(k.x, k.y))
            d.pause(40)
        }
        d.pause(500)
        d.same("the old places still type the same letters", said, d.text(f))
        d.onMain { lab.finish() }

        val b = d.open(SettingsActivity::class.java)
        d.pause(1500)
        d.press(b, "Fit")
        d.pause(500)
        d.press(b, "Even, mirrored keys")
        d.pause(1500)
        d.check("the switch is off", !p.evenKeys)
        val back = keys().associateBy { it.slot }
        val off = own.maxOf { hypot(back.getValue(it.slot).x - it.x, back.getValue(it.slot).y - it.y) }
        d.check("off, every key is back where it was", off < 0.05) { "one is %.2f mm away".format(off) }
        d.check("as large and as turned as it was", own.all { abs(back.getValue(it.slot).w - it.w) < 0.02 && abs(back.getValue(it.slot).h - it.h) < 0.02 && abs(back.getValue(it.slot).rot - it.rot) < 0.002 })
        d.onMain { b.finish() }
        d.finish()
    }

    /** The split keyboard, its rows straight and fanned, with a number row and tall space keys. */
    @Test fun unfolded() {
        d.unfolded()
        LayoutStore(d.ctx).forgetCalibration("main_land")
        p.setModeFor("main_land", Mode.SPLIT.name)
        for ((name, set) in listOf<Pair<String, () -> Unit>>(
            "split" to {}, "split_fan" to { p.convergingRows = true }, "split_numbers" to { p.convergingRows = false; p.numberRow = true }, "split_tall" to { p.numberRow = false; p.verticalCenterSpace = true },
        )) {
            p.evenKeys = true
            set()
            p.bumpErgo()
            val e = LayoutRepository.engine(d.ctx, p, Screen.of(d.ctx))
            d.check("$name: it is at rest", Even.of(e.layout, e.mode, e.params) === e.layout)
            look("even_$name")
        }
        p.verticalCenterSpace = false
        p.convergingRows = false
        p.numberRow = false
        p.bumpErgo()
        d.finish()
    }
}
