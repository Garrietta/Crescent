package com.garrietta.crescent

import android.graphics.Path
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.garrietta.crescent.core.Templates
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.design.StonePainter
import com.garrietta.crescent.keyboard.Board
import com.garrietta.crescent.keyboard.KeyKind
import com.garrietta.crescent.keyboard.Pages
import com.garrietta.crescent.layout.LayoutStore
import com.garrietta.crescent.layout.Mode
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Keyboards whose every key has gone its own way. The stones grow together all the same: no holes, one gap,
 * letters in line, and whoever taps where the keys went types what was meant.
 */
@RunWith(AndroidJUnit4::class)
class StoneTour {
    private val d = Driver()
    private val p get() = Prefs(d.ctx)

    @Before fun ready() {
        d.choose()
        p.apply { markSeen("arc"); autoUpdateCheck = false; updateAvailableBuild = 0; look("light", "pebble") }
    }

    @After fun put() {
        p.apply { numberRow = false; look("dark", "moonstone"); setSplitRowsFor("main_land", splitRows); setSplitSharedFor("main_land", splitShared) }
        for (s in listOf("cover_port", "main_land")) LayoutStore(d.ctx).forgetCalibration(s)
        p.bumpErgo()
        d.reset()
    }

    private fun Prefs.look(theme: String, finish: String) {
        this.theme = theme
        this.finish = finish
    }

    private fun see(name: String) {
        p.bumpErgo()
        val lab = d.lab()
        d.focus(lab, "text")
        d.pause(800) // a keyboard that comes up right after a setting was changed may still be the last one, about to be swapped
        d.type("tonigt")
        d.pause(400)
        d.same("$name: typed on the letters as they are drawn", "Tonigt", d.text(lab.fields.getValue("text")))
        d.portrait(name)
        rows(name)
        d.onMain { lab.finish() }
        d.pause(500)
    }

    /** Whatever a fit did to its keys, the letters of a row stand on one gentle curve, and from one stone to the next it is as far as to any other. */
    private fun rows(name: String) = d.onMain {
        val s = d.deckNow()!!.scene!!
        val dp = d.ctx.resources.displayMetrics.density
        var step = 0f
        val gaps = ArrayList<Float>()
        for (keys in s.keys.filter { !it.cap.kind.aside }.groupBy { (if (s.split) it.cluster else 0) to it.row }.values) {
            val r = keys.sortedBy { it.cx }
            if (r[0].row < 3) for (i in 1 until r.size - 1) {
                val between = r[i - 1].cy + (r[i + 1].cy - r[i - 1].cy) * (r[i].cx - r[i - 1].cx) / (r[i + 1].cx - r[i - 1].cx)
                step = maxOf(step, abs(r[i].cy - between) / dp)
            }
            for ((a, b) in r.zipWithNext()) gaps.add((-20..20).minOf { i ->
                val way = i * 0.03
                val far = a.stone.reach(way, 0.0)
                b.outside(a.cx + (far * cos(way)).toFloat(), a.cy + (far * sin(way)).toFloat())
            } / dp)
        }
        d.check("$name: none has a hollow side, which would get a rough edge", s.keys.all { k -> listOf(k.edge, k.body).all { Path().apply { StonePainter.trace(this, it) }.isConvex } })
        d.check("$name: the letters of a row stand on one line", step < 1.5f) { "one is %.1f dp off".format(step) }
        d.check("$name: one gap between all of them", gaps.min() > 2f && gaps.max() < 3.4f) { "%.1f to %.1f dp".format(gaps.min(), gaps.max()) }
    }

    /** Taps where each key had been put, in a field where nothing corrects what is typed. */
    private fun type(name: String, said: String, keys: Map<String, Fits.Key>, on: (Int, Char) -> String) {
        val lab = d.lab()
        val f = d.focus(lab, "password")
        said.forEachIndexed { i, c ->
            d.tap(keys.getValue(on(i, c)).let { floatArrayOf(it.x, it.y) })
            d.pause(40)
        }
        d.pause(500)
        d.same("$name: whoever taps where the keys went types what was meant", said, d.text(f))
        d.onMain { lab.finish() }
        d.pause(500)
    }

    private fun slotOf(c: Char) = Pages.letters.entries.first { it.value.label == c.toString() && !it.key.endsWith(Templates.TWIN) }.key

    @Test fun folded() {
        d.folded()
        Fits.plant(d, Mode.FULL, Fits.FOLDED)
        see("stones_folded")
        type("folded", "thequickbrownfoxjumpsoverthelazydog", Fits.FOLDED) { _, c -> slotOf(c) }
        p.look("dark", "pebble")
        see("stones_folded_dark")
        p.look("dark", "moonstone")
        see("stones_folded_moon")
        p.look("light", "pebble")
        p.numberRow = true
        see("stones_folded_numbers")
        p.numberRow = false
        val lab = d.lab()
        val f = d.focus(lab, "text")
        d.tap(d.key(KeyKind.SYMBOLS))
        d.pause(400)
        d.portrait("stones_folded_123")
        d.same("the symbols are up", Board.SYMBOLS, d.onMain { d.deckNow()?.scene?.board })
        d.type("1")
        d.same("and typed", "1", d.text(f))
        d.onMain { lab.finish() }
        val a = d.open(SettingsActivity::class.java)
        d.pause(1500)
        d.press(a, "Fit")
        d.pause(500)
        d.shot("stones_folded_settings")
        d.onMain { a.finish() }
        d.finish()
    }

    @Test fun unfolded() {
        d.unfolded()
        p.setSplitRowsFor("main_land", intArrayOf(5, 5, 4))
        p.setSplitSharedFor("main_land", booleanArrayOf(false, true, true))
        Fits.plant(d, Mode.SPLIT, Fits.UNFOLDED)
        see("stones_split")
        // the last two with the other thumb: V and G are on both halves
        val said = "thequickbrownfoxjumpsoverthelazydog"
        type("unfolded", said + "vg", Fits.UNFOLDED) { i, c -> slotOf(c) + if (i < said.length) "" else Templates.TWIN }
        p.look("dark", "pebble")
        see("stones_split_dark")
        p.look("dark", "moonstone")
        p.numberRow = true
        see("stones_split_moon_numbers")
        d.finish()
    }
}
