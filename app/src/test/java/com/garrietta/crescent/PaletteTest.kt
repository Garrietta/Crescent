package com.garrietta.crescent

import com.garrietta.crescent.design.Finish
import com.garrietta.crescent.design.Hue
import com.garrietta.crescent.design.Palette
import com.garrietta.crescent.design.Palettes
import com.garrietta.crescent.design.Theme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The looks, held to numbers: what must be readable is, and keys stand clear of what is behind them. */
class PaletteTest {
    private val all = mapOf("day" to Palettes.DAY, "night" to Palettes.NIGHT, "new moon" to Palettes.NEW_MOON,
        "pebble day" to Palettes.PEBBLE_DAY, "pebble night" to Palettes.PEBBLE_NIGHT, "pebble new moon" to Palettes.PEBBLE_NEW_MOON)
    private val moonstone = listOf("day", "night", "new moon")

    private fun atLeast(what: String, min: Double, a: Int, b: Int) {
        val c = Hue.contrast(a, b)
        assertTrue("$what: %.2f, needs %.1f".format(c, min), c >= min)
    }

    @Test fun lettersReadAtAGlance() {
        for ((n, p) in all) {
            for (b in listOf(p.stoneTop, p.stoneBottom, p.fnTop, p.fnBottom, p.downTop, p.canvas)) atLeast("$n legend", 7.0, p.legend, b)
            for (b in listOf(p.stoneTop, p.stoneBottom, p.fnTop)) atLeast("$n hint", 4.5, p.hint, b)
            atLeast("$n hint on canvas", 4.0, p.hint, p.canvas)
        }
    }

    @Test fun meaningIsReadableToo() {
        for ((n, p) in all) {
            atLeast("$n commit", 4.5, p.commit, p.canvas)
            atLeast("$n live", 3.0, p.live, p.canvas)
            atLeast("$n danger", 3.5, p.danger, p.canvas)
            atLeast("$n ink", 7.0, p.ink, p.app)
            atLeast("$n ink2", 4.5, p.ink2, p.app)
            atLeast("$n live on app", 4.5, p.live, p.app)
        }
        // white on orange was 3:1 at best; dark on peach is more than twice that
        for (n in moonstone) atLeast("$n enter", 7.0, all[n]!!.onGo, all[n]!!.goBottom)
    }

    @Test fun keysStandClearOfTheBoard() {
        atLeast("day", 1.35, Palettes.DAY.stoneBottom, Palettes.DAY.canvas)
        atLeast("night", 1.3, Palettes.NIGHT.stoneBottom, Palettes.NIGHT.canvas)
        for (n in moonstone) atLeast("$n crescent", if (n == "day") 1.3 else 4.0, all[n]!!.sheen, all[n]!!.canvas)
    }

    /** What Garrett asked to keep on Dec 14: each key's depth, not just its outline. */
    @Test fun pebbleKeepsItsDepth() {
        val p = Palettes.PEBBLE_DAY
        assertTrue("concave: darker at the top", Hue.luminance(p.stoneTop) < Hue.luminance(p.stoneBottom))
        assertTrue("a shadow under it", p.shade ushr 24 >= 0x24)
        assertTrue("sinks when pressed", Hue.luminance(p.downTop) < Hue.luminance(p.stoneTop))
        atLeast("and clear of the canvas", 1.2, p.stoneTop, p.canvas)
        assertEquals("the canvas tuned that day", 0xFFE5E3DE.toInt(), p.canvas)
    }

    @Test fun themeSettingsMeanWhatTheyAlwaysDid() {
        assertFalse(Theme.isDark("light", true))
        assertTrue(Theme.isDark("dark", false))
        assertTrue(Theme.isDark("system", true))
        assertFalse(Theme.isDark("system", false))
        assertTrue(Theme.isDark("anything else", false))
        assertTrue(Palettes.of(Finish.MOONSTONE, false, true) === Palettes.DAY)
        assertTrue(Palettes.of(Finish.MOONSTONE, true, true) === Palettes.NEW_MOON)
        assertTrue(Palettes.of(Finish.PEBBLE, true, false) === Palettes.PEBBLE_NIGHT)
        assertEquals(Finish.MOONSTONE, Finish.of("whatever"))
    }

    @Test fun aBorrowedAccentMovesOnlyThePeach() {
        val green = 0xFF4CAF50.toInt()
        val p = Palettes.DAY.withAccent(green)
        assertEquals(Palettes.DAY.canvas, p.canvas)
        assertEquals(Palettes.DAY.sheen, p.sheen)
        assertTrue(Math.abs(Hue.toHsl(p.goBottom)[0] - Hue.toHsl(green)[0]) < 12)
        assertTrue("same lightness", Math.abs(Hue.toHsl(p.goBottom)[2] - Hue.toHsl(Palettes.DAY.goBottom)[2]) < 0.02)
        assertEquals("grey has no hue to turn", 0xFF808080.toInt(), Hue.shift(0xFF808080.toInt(), Palette.PEACH, green))
    }
}
