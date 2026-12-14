package com.garrietta.crescent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Pebble theme resolution and palettes (pure JVM: KbTheme.resolve / KbTheme.of / recolor never touch
 * Android). Theme setting "system" is shown as Auto in Settings.
 */
class KbThemeTest {

    private fun hex(c: Int) = String.format("#%08X", c)
    private fun assertColor(msg: String, expected: Int, actual: Int) = assertEquals(msg, hex(expected), hex(actual))

    // ---------------------------------------------------------------- resolution: Auto/Light/Dark x OLED x system

    @Test
    fun autoFollowsTheSystem() {
        assertEquals(ThemeVariant.LIGHT, KbTheme.resolve("system", oledBlack = false, systemNight = false))
        assertEquals(ThemeVariant.DARK, KbTheme.resolve("system", oledBlack = false, systemNight = true))
    }

    @Test
    fun autoWithOledIsOledOnlyWhenTheSystemIsDark() {
        assertEquals(ThemeVariant.OLED, KbTheme.resolve("system", oledBlack = true, systemNight = true))
        // Auto + OLED while the system is light = C-Light, never black
        assertEquals(ThemeVariant.LIGHT, KbTheme.resolve("system", oledBlack = true, systemNight = false))
    }

    @Test
    fun lightIsAlwaysLightWhateverOledAndSystem() {
        for (oled in listOf(false, true)) for (night in listOf(false, true)) {
            assertEquals("light oled=$oled night=$night", ThemeVariant.LIGHT, KbTheme.resolve("light", oled, night))
        }
    }

    @Test
    fun darkIsDarkOrOledWhateverTheSystem() {
        for (night in listOf(false, true)) {
            assertEquals(ThemeVariant.DARK, KbTheme.resolve("dark", oledBlack = false, systemNight = night))
            assertEquals(ThemeVariant.OLED, KbTheme.resolve("dark", oledBlack = true, systemNight = night))
        }
    }

    @Test
    fun unknownStoredValueFallsBackToDarkLikeBefore() {
        assertEquals(ThemeVariant.DARK, KbTheme.resolve("", oledBlack = false, systemNight = false))
        assertEquals(ThemeVariant.OLED, KbTheme.resolve("auto", oledBlack = true, systemNight = false))
    }

    @Test
    fun fullMatrixPicksTheRightPalette() {
        val cases = listOf(
            Triple("system", false, false) to PebblePalettesLight,
            Triple("system", false, true) to PebblePalettes.DARK,
            Triple("system", true, false) to PebblePalettesLight,
            Triple("system", true, true) to PebblePalettes.OLED,
            Triple("light", false, false) to PebblePalettesLight,
            Triple("light", false, true) to PebblePalettesLight,
            Triple("light", true, false) to PebblePalettesLight,
            Triple("light", true, true) to PebblePalettesLight,
            Triple("dark", false, false) to PebblePalettes.DARK,
            Triple("dark", false, true) to PebblePalettes.DARK,
            Triple("dark", true, false) to PebblePalettes.OLED,
            Triple("dark", true, true) to PebblePalettes.OLED,
        )
        for ((input, expected) in cases) {
            val (theme, oled, night) = input
            val t = KbTheme.of(KbTheme.resolve(theme, oled, night), KbTheme.ORANGE)
            assertEquals("theme=$theme oled=$oled night=$night", expected, t.pebble)
        }
    }

    // ---------------------------------------------------------------- palettes

    @Test
    fun darkPaletteMatchesTheSpec() {
        val p = KbTheme.of(ThemeVariant.DARK, KbTheme.ORANGE).pebble
        assertColor("canvas", 0xFF14161A.toInt(), p.canvas)
        assertColor("letter top", 0xFF21252C.toInt(), p.letterTop)
        assertColor("letter bottom", 0xFF2B303A.toInt(), p.letterBottom)
        assertColor("func top", 0xFF1C2026.toInt(), p.funcTop)
        assertColor("stroke", 0xFF181B20.toInt(), p.keyStroke)
        assertColor("bevel", 0xFF3D4350.toInt(), p.bevel)
        assertColor("shadow #090B0E at 65%", 0xA6090B0E.toInt(), p.shadow)
        assertColor("center pill", 0xFF38271E.toInt(), p.pillFill)
        assertColor("caps", 0xFF38271E.toInt(), p.capsFill)
        assertColor("pressed", 0xFF191C22.toInt(), p.pressed)
        assertColor("search top", 0xFFF67335.toInt(), p.searchTop)
        assertColor("search bottom", 0xFFE85816.toInt(), p.searchBottom)
        assertColor("search bevel", 0xFFFF9866.toInt(), p.searchBevel)
        assertTrue(p.dark)
    }

    @Test
    fun oledPaletteIsTrueBlackWithNoGradientOrShadow() {
        val p = KbTheme.of(ThemeVariant.OLED, KbTheme.ORANGE).pebble
        val black = 0xFF000000.toInt()
        for ((name, c) in listOf("canvas" to p.canvas, "letterTop" to p.letterTop, "letterBottom" to p.letterBottom,
            "funcTop" to p.funcTop, "funcBottom" to p.funcBottom, "spaceTop" to p.spaceTop, "spaceBottom" to p.spaceBottom,
            "track" to p.track, "pill" to p.pillFill, "micIdle" to p.micIdle, "settingsBg" to p.settingsBg)) {
            assertColor(name, black, c)
        }
        assertEquals("no shadow", 0, p.shadow)
        assertColor("search solid", KbTheme.ORANGE, p.searchTop)
        assertEquals(p.searchTop, p.searchBottom)
        assertColor("pressed", 0xFF160D09.toInt(), p.pressed)
        assertColor("pressed stroke", KbTheme.ORANGE, p.pressedStroke)
        assertColor("caps", 0xFF1F110A.toInt(), p.capsFill)
        assertColor("popup stroke", KbTheme.ORANGE, p.popupStroke)
        assertTrue(p.dark)
    }

    @Test
    fun lightPaletteIsGeminisReworkedAlabaster() {
        val p = KbTheme.of(ThemeVariant.LIGHT, KbTheme.ORANGE).pebble
        assertColor("canvas", 0xFFE5E3DE.toInt(), p.canvas)
        assertColor("letter top", 0xFFFAF9F7.toInt(), p.letterTop)
        assertColor("letter bottom", 0xFFFFFFFF.toInt(), p.letterBottom)
        assertColor("func top", 0xFFF1F0EC.toInt(), p.funcTop)
        assertColor("func bottom", 0xFFF5F4F1.toInt(), p.funcBottom)
        assertColor("stroke", 0xFFD9D6CF.toInt(), p.keyStroke)
        assertColor("shadow #2C2620 at 14%", 0x242C2620, p.shadow)
        assertColor("legend", 0xFF18181B.toInt(), p.legend)
        assertColor("pill", 0xFFFFF1EB.toInt(), p.pillFill)
        assertColor("search bevel", 0xFFFF9D6E.toInt(), p.searchBevel)
        assertColor("pressed", 0xFFEFECE6.toInt(), p.pressed)
        assertColor("inner shadow #C9C3B8 at 45%", 0x73C9C3B8, p.pressedInner)
        assertColor("shift active", 0xFFFDEEE7.toInt(), p.shiftActive)
        assertColor("caps", 0xFFFADCD0.toInt(), p.capsFill)
        assertColor("popup stroke", 0xFFDCDAD4.toInt(), p.popupStroke)
        assertColor("settings screen", 0xFFF7F7F5.toInt(), p.settingsBg)
        assertColor("settings card", 0xFFFFFFFF.toInt(), p.settingsCard)
        assertColor("segmented track", 0xFFF2F1EE.toInt(), p.settingsTrack)
        assertColor("switch off track", 0xFFD4D2CC.toInt(), p.switchTrackOff)
        assertFalse(p.dark)
    }

    @Test
    fun lightKeysStandOutFromTheCanvasAtAGlance() {
        val p = LIGHT_PALETTE
        fun lum(c: Int): Double {
            fun ch(v: Int): Double { val x = v / 255.0; return if (x <= 0.04045) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }
            return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
        }
        fun contrast(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }
        for ((name, c) in listOf("letter top" to p.letterTop, "letter bottom" to p.letterBottom, "space top" to p.spaceTop)) {
            assertTrue("$name on the canvas: ${contrast(c, p.canvas)}", contrast(c, p.canvas) >= 1.2)
        }
        // function keys sit between the canvas and the letter keys
        assertTrue(lum(p.funcTop) > lum(p.canvas) && lum(p.funcTop) < lum(p.letterTop))
        // the outline is darker than the canvas, so a key's edge reads against it
        assertTrue("stroke ${hex(p.keyStroke)} vs canvas ${hex(p.canvas)}", lum(p.keyStroke) < lum(p.canvas))
        // the Settings screen keeps its own lighter background
        assertColor("settings screen", 0xFFF7F7F5.toInt(), p.settingsBg)
    }

    @Test
    fun lightKeysKeepTheirSkeuomorphicDepth() {
        val p = LIGHT_PALETTE
        fun lum(c: Int) = KbTheme.rgbToHsl(c)[2]
        // concave dish: every raised key's top a shade darker than its bottom
        for ((name, top, bottom) in listOf(Triple("letter", p.letterTop, p.letterBottom),
                Triple("function", p.funcTop, p.funcBottom), Triple("space", p.spaceTop, p.spaceBottom))) {
            assertTrue("$name gradient ${hex(top)} -> ${hex(bottom)}", lum(top) < lum(bottom))
        }
        // the white top bevel needs that darker top to show against
        assertTrue("bevel ${hex(p.bevel)} over letter top ${hex(p.letterTop)}", lum(p.bevel) > lum(p.letterTop))
        assertTrue("bevel over function top", lum(p.bevel) > lum(p.funcTop))
        // raised keys cast a shadow; a pressed key gets an inner shadow
        assertTrue("drop shadow", (p.shadow ushr 24) > 0)
        assertTrue("pressed inner shadow", (p.pressedInner ushr 24) > 0)
    }

    @Test
    fun lightModeHasNoDarkSurfacesOnlyDarkTextAndIcons() {
        val p = LIGHT_PALETTE
        val surfaces = listOf("canvas" to p.canvas, "letterTop" to p.letterTop, "letterBottom" to p.letterBottom,
            "funcTop" to p.funcTop, "funcBottom" to p.funcBottom, "spaceTop" to p.spaceTop, "spaceBottom" to p.spaceBottom,
            "track" to p.track, "pill" to p.pillFill, "micIdle" to p.micIdle, "pressed" to p.pressed,
            "shiftActive" to p.shiftActive, "capsFill" to p.capsFill, "popup" to p.popup, "surface" to p.surface,
            "surfaceFn" to p.surfaceFn, "settingsBg" to p.settingsBg, "settingsCard" to p.settingsCard,
            "settingsTrack" to p.settingsTrack, "switchThumb" to p.switchThumb)
        for ((name, c) in surfaces) {
            assertTrue("$name ${hex(c)} should be a light surface", KbTheme.rgbToHsl(c)[2] >= 0.85f)
        }
        for ((name, c) in listOf("legend" to p.legend, "toolbarIcon" to p.toolbarIcon)) {
            assertTrue("$name ${hex(c)} should be dark ink", KbTheme.rgbToHsl(c)[2] <= 0.2f)
        }
    }

    @Test
    fun legacyFieldsFollowThePalette() {
        for (v in ThemeVariant.values()) {
            val t = KbTheme.of(v, KbTheme.ORANGE)
            assertEquals(v, t.variant)
            assertEquals(t.pebble.canvas, t.panel)
            assertEquals(t.pebble.legend, t.text)
            assertEquals(t.pebble.secondary, t.textDim)
            assertEquals(t.pebble.popup, t.popup)
            assertEquals(t.pebble.dark, t.dark)
            assertEquals(v != ThemeVariant.LIGHT, t.dark)
        }
    }

    @Test
    fun sameInputsGiveAnEqualTheme() {
        val a = KbTheme.of(ThemeVariant.DARK, KbTheme.ORANGE)
        val b = KbTheme.of(ThemeVariant.DARK, KbTheme.ORANGE)
        assertEquals(a, b)
        assertNotEquals(a, KbTheme.of(ThemeVariant.OLED, KbTheme.ORANGE))
    }

    // ---------------------------------------------------------------- dynamic (Material You) accent

    private val blue = 0xFF4A7BD0.toInt()

    @Test
    fun orangeAccentKeepsThePaletteExactly() {
        for (v in ThemeVariant.values()) assertSame(KbTheme.palette(v), KbTheme.of(v, KbTheme.ORANGE).pebble)
    }

    @Test
    fun dynamicAccentReplacesTheOrangeItself() {
        assertColor("orange", blue, KbTheme.recolor(KbTheme.ORANGE, blue))
        assertColor("orange halo keeps its alpha", 0x594A7BD0, KbTheme.recolor(0x59F26422, blue))
        val t = KbTheme.of(ThemeVariant.DARK, blue)
        assertColor("accent", blue, t.accent)
        assertColor("pill text", blue, t.pebble.pillText)
        assertColor("mic ring", blue, t.pebble.micRing)
    }

    @Test
    fun dynamicAccentReHuesWarmTintsAndKeepsTheirLightness() {
        val accentHue = KbTheme.rgbToHsl(blue)[0]
        for (warm in listOf(0xFF38271E.toInt(), 0xFFFADCD0.toInt(), 0xFFFFF1EB.toInt(), 0xFFF67335.toInt(), 0xFF1F110A.toInt())) {
            val out = KbTheme.recolor(warm, blue)
            val hIn = KbTheme.rgbToHsl(warm)
            val hOut = KbTheme.rgbToHsl(out)
            assertTrue("${hex(warm)} -> ${hex(out)} hue", abs(hOut[0] - accentHue) < 6f)
            assertTrue("${hex(warm)} -> ${hex(out)} lightness", abs(hOut[2] - hIn[2]) < 0.03f)
        }
    }

    @Test
    fun dynamicAccentLeavesNeutralsAndWarmGreysAlone() {
        val neutrals = listOf(
            0xFF14161A.toInt(), 0xFF2B303A.toInt(), 0xFFF1F5F9.toInt(), 0xFFCBD5E1.toInt(), 0xFF000000.toInt(),
            0xFFFFFFFF.toInt(), 0xFFF7F7F5.toInt(), 0xFFE2E0DB.toInt(), 0xFFEFECE6.toInt(), 0xFF18181B.toInt(),
            0xFFE5E3DE.toInt(), 0xFFD9D6CF.toInt(), 0xFFFDFDFC.toInt(), 0x242C2620,
            0x73C9C3B8, 0x142C2620, 0xA6090B0E.toInt(),
        )
        for (c in neutrals) assertColor("neutral ${hex(c)}", c, KbTheme.recolor(c, blue))
        val dark = KbTheme.of(ThemeVariant.DARK, blue).pebble
        assertColor("dark canvas", PebblePalettes.DARK.canvas, dark.canvas)
        assertColor("dark letter", PebblePalettes.DARK.letterBottom, dark.letterBottom)
        val light = KbTheme.of(ThemeVariant.LIGHT, blue).pebble
        assertColor("light inner shadow", LIGHT_PALETTE.pressedInner, light.pressedInner)
        assertColor("light shadow", LIGHT_PALETTE.shadow, light.shadow)
    }

    @Test
    fun hslRoundTrips() {
        for (c in listOf(0xFFF26422.toInt(), 0xFF2B303A.toInt(), 0xFFFADCD0.toInt(), 0xFF4A7BD0.toInt(), 0xFF808080.toInt())) {
            val h = KbTheme.rgbToHsl(c)
            val back = KbTheme.hslToRgb(h[0], h[1], h[2])
            for (shift in listOf(16, 8, 0)) {
                assertTrue("${hex(c)} -> ${hex(back)}", abs(((c shr shift) and 0xFF) - ((back shr shift) and 0xFF)) <= 1)
            }
        }
    }

    @Test
    fun fadeAndMix() {
        assertColor("half alpha", 0x80FF0000.toInt(), KbTheme.fade(0xFFFF0000.toInt(), 0.5f + 0.5f / 255f))
        assertColor("mix midpoint", 0xFF808080.toInt(), KbTheme.mix(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0.5f + 0.5f / 255f))
    }

    private companion object {
        val PebblePalettesLight = LIGHT_PALETTE
    }
}
