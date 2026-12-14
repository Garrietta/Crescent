package com.garrietta.crescent

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Which Pebble palette is showing. OLED is dark mode drawn on pure black, not a fourth theme setting. */
enum class ThemeVariant { LIGHT, DARK, OLED }

/**
 * One complete Pebble colour set ("C Soft Neumorphic / Pebble"). Every colour the keyboard and the
 * Settings screen draw comes from here, so a palette can be replaced without touching drawing code.
 *
 * All values are ARGB. "0" means "none" where a field says so (no shadow, no extra stroke, ...).
 * Palettes are written for the default orange accent ([KbTheme.ORANGE]); with the Material You
 * accent, every orange-tinted token is re-hued to the system accent by [KbTheme.recolor].
 *
 * The palettes: [PebblePalettes.DARK], [PebblePalettes.OLED] (below) and [LIGHT_PALETTE]
 * (LightPalette.kt, a file of its own so it can be swapped wholesale).
 */
data class PebblePalette(
    /** Keyboard background (pads / plate) and the folded keyboard's navigation bar. */
    val canvas: Int,
    /** Letter keys: concave gradient, top -> bottom (equal values = flat). */
    val letterTop: Int,
    val letterBottom: Int,
    /** Functional keys (shift, delete, emoji, ?123) and the one-thumb side buttons. */
    val funcTop: Int,
    val funcBottom: Int,
    /** Space bar fill (top -> bottom), its "Crescent" label and the 0.5dp deboss highlight under it (0 = none). */
    val spaceTop: Int,
    val spaceBottom: Int,
    val spaceLabel: Int,
    val spaceDeboss: Int,
    /** Hairline outline on every key. */
    val keyStroke: Int,
    /** Top bevel highlight on raised keys (0 = none). */
    val bevel: Int,
    /** Drop shadow under raised keys, alpha included (0 = none). */
    val shadow: Int,
    /** Key legends and key icons; secondary = long-press hints and dim text; toolbar icons. */
    val legend: Int,
    val secondary: Int,
    val toolbarIcon: Int,
    /** Suggestion stadium track and its outline (0 = no outline). */
    val track: Int,
    val trackStroke: Int,
    /** The highlighted suggestion's pill (the one a space would commit): fill, text, outline (0 = none). */
    val pillFill: Int,
    val pillText: Int,
    val pillStroke: Int,
    /** Mic button at rest: circle, ring, glyph. */
    val micIdle: Int,
    val micRing: Int,
    val micGlyph: Int,
    /** The finish button while listening: circle, the halo that pulses with the voice, glyph. */
    val micListening: Int,
    val micHalo: Int,
    val micListeningGlyph: Int,
    /** A pressed key: flat fill, inner top shadow (0 = none), outline (0 = [keyStroke]). */
    val pressed: Int,
    val pressedInner: Int,
    val pressedStroke: Int,
    /** Shift on (one capital): fill, arrow, bevel (0 = [bevel]), outline (0 = [keyStroke]). */
    val shiftActive: Int,
    val shiftArrow: Int,
    val shiftBevel: Int,
    val shiftStroke: Int,
    /** Caps lock: warm fill, solid arrow, outline (0 = [keyStroke]), the 2 x 14dp underline. */
    val capsFill: Int,
    val capsArrow: Int,
    val capsStroke: Int,
    val capsUnderline: Int,
    /** Search / enter key: gradient top -> bottom, top bevel, label, pressed (flat). */
    val searchTop: Int,
    val searchBottom: Int,
    val searchBevel: Int,
    val searchText: Int,
    val searchPressed: Int,
    /** Key preview bubble and long-press alternatives. */
    val popup: Int,
    val popupStroke: Int,
    /** Raised surfaces outside the key area: emoji / clipboard panel chips and cards, inline chips. */
    val surface: Int,
    val surfaceFn: Int,
    /** Settings screen: page, cards, card outline (0 = none), controls / segmented track, field hints. */
    val settingsBg: Int,
    val settingsCard: Int,
    val settingsCardStroke: Int,
    val settingsTrack: Int,
    val settingsHint: Int,
    /** Settings switches: thumb, and track when off (on = accent). */
    val switchThumb: Int,
    val switchTrackOff: Int,
    /** Dark surfaces: light status / navigation bar icons. */
    val dark: Boolean,
) {
    /** The same palette with every colour passed through [f] (used to re-hue for a dynamic accent). */
    fun map(f: (Int) -> Int): PebblePalette = copy(
        canvas = f(canvas), letterTop = f(letterTop), letterBottom = f(letterBottom),
        funcTop = f(funcTop), funcBottom = f(funcBottom),
        spaceTop = f(spaceTop), spaceBottom = f(spaceBottom), spaceLabel = f(spaceLabel), spaceDeboss = f(spaceDeboss),
        keyStroke = f(keyStroke), bevel = f(bevel), shadow = f(shadow),
        legend = f(legend), secondary = f(secondary), toolbarIcon = f(toolbarIcon),
        track = f(track), trackStroke = f(trackStroke),
        pillFill = f(pillFill), pillText = f(pillText), pillStroke = f(pillStroke),
        micIdle = f(micIdle), micRing = f(micRing), micGlyph = f(micGlyph),
        micListening = f(micListening), micHalo = f(micHalo), micListeningGlyph = f(micListeningGlyph),
        pressed = f(pressed), pressedInner = f(pressedInner), pressedStroke = f(pressedStroke),
        shiftActive = f(shiftActive), shiftArrow = f(shiftArrow), shiftBevel = f(shiftBevel), shiftStroke = f(shiftStroke),
        capsFill = f(capsFill), capsArrow = f(capsArrow), capsStroke = f(capsStroke), capsUnderline = f(capsUnderline),
        searchTop = f(searchTop), searchBottom = f(searchBottom), searchBevel = f(searchBevel),
        searchText = f(searchText), searchPressed = f(searchPressed),
        popup = f(popup), popupStroke = f(popupStroke),
        surface = f(surface), surfaceFn = f(surfaceFn),
        settingsBg = f(settingsBg), settingsCard = f(settingsCard), settingsCardStroke = f(settingsCardStroke),
        settingsTrack = f(settingsTrack), settingsHint = f(settingsHint),
        switchThumb = f(switchThumb), switchTrackOff = f(switchTrackOff),
    )
}

/** The dark palettes. The light one is [LIGHT_PALETTE] in LightPalette.kt. */
object PebblePalettes {
    private const val O = 0xFFF26422.toInt() // the default accent orange

    /** C-Dark "Charcoal Pebble". */
    val DARK = PebblePalette(
        canvas = 0xFF14161A.toInt(),
        letterTop = 0xFF21252C.toInt(), letterBottom = 0xFF2B303A.toInt(),
        funcTop = 0xFF1C2026.toInt(), funcBottom = 0xFF242932.toInt(),
        spaceTop = 0xFF252A33.toInt(), spaceBottom = 0xFF252A33.toInt(),
        spaceLabel = 0xFF6E7785.toInt(), spaceDeboss = 0xFF3D4350.toInt(),
        keyStroke = 0xFF181B20.toInt(),
        bevel = 0xFF3D4350.toInt(),
        shadow = 0xA6090B0E.toInt(), // #090B0E at 65%
        legend = 0xFFF1F5F9.toInt(), secondary = 0xFF8A94A3.toInt(), toolbarIcon = 0xFFCBD5E1.toInt(),
        track = 0xFF1B1E24.toInt(), trackStroke = 0xFF2A2F38.toInt(),
        pillFill = 0xFF38271E.toInt(), pillText = O, pillStroke = 0,
        micIdle = 0xFF242932.toInt(), micRing = O, micGlyph = O,
        micListening = 0xFF3A2419.toInt(), micHalo = 0x59F26422, micListeningGlyph = 0xFFFFFFFF.toInt(),
        pressed = 0xFF191C22.toInt(), pressedInner = 0xFF0D0F13.toInt(), pressedStroke = 0,
        shiftActive = 0xFF2E3440.toInt(), shiftArrow = O, shiftBevel = 0, shiftStroke = 0,
        capsFill = 0xFF38271E.toInt(), capsArrow = O, capsStroke = 0, capsUnderline = O,
        searchTop = 0xFFF67335.toInt(), searchBottom = 0xFFE85816.toInt(), searchBevel = 0xFFFF9866.toInt(),
        searchText = 0xFFFFFFFF.toInt(), searchPressed = 0xFFD14F14.toInt(),
        popup = 0xFF2D333E.toInt(), popupStroke = 0xFF454D5C.toInt(),
        surface = 0xFF2B303A.toInt(), surfaceFn = 0xFF242932.toInt(),
        settingsBg = 0xFF14161A.toInt(), settingsCard = 0xFF1B1E24.toInt(), settingsCardStroke = 0,
        settingsTrack = 0xFF2A2F38.toInt(), settingsHint = 0xFF5E6573.toInt(),
        switchThumb = 0xFFF1F5F9.toInt(), switchTrackOff = 0xFF3A404C.toInt(),
        dark = true,
    )

    /** C-OLED "True Black Pebble": dark mode with the OLED black switch on. No gradients, no shadows. */
    val OLED = PebblePalette(
        canvas = 0xFF000000.toInt(),
        letterTop = 0xFF000000.toInt(), letterBottom = 0xFF000000.toInt(),
        funcTop = 0xFF000000.toInt(), funcBottom = 0xFF000000.toInt(),
        spaceTop = 0xFF000000.toInt(), spaceBottom = 0xFF000000.toInt(),
        spaceLabel = 0xFF6E7785.toInt(), spaceDeboss = 0xFF464E59.toInt(),
        keyStroke = 0xFF262A30.toInt(),
        bevel = 0xFF464E59.toInt(),
        shadow = 0,
        legend = 0xFFF1F5F9.toInt(), secondary = 0xFF7C8594.toInt(), toolbarIcon = 0xFFCBD5E1.toInt(),
        track = 0xFF000000.toInt(), trackStroke = 0xFF262A30.toInt(),
        pillFill = 0xFF000000.toInt(), pillText = O, pillStroke = O,
        micIdle = 0xFF000000.toInt(), micRing = O, micGlyph = O,
        micListening = 0xFF1F110A.toInt(), micHalo = 0x59F26422, micListeningGlyph = 0xFFFFFFFF.toInt(),
        pressed = 0xFF160D09.toInt(), pressedInner = 0, pressedStroke = O,
        shiftActive = 0xFF000000.toInt(), shiftArrow = O, shiftBevel = O, shiftStroke = 0,
        capsFill = 0xFF1F110A.toInt(), capsArrow = O, capsStroke = O, capsUnderline = O,
        searchTop = O, searchBottom = O, searchBevel = 0xFFFF9866.toInt(),
        searchText = 0xFFFFFFFF.toInt(), searchPressed = 0xFFC94F18.toInt(),
        popup = 0xFF0D0F12.toInt(), popupStroke = O,
        // panels outside the key area keep a faint lift so their chips stay visible on black
        surface = 0xFF16191E.toInt(), surfaceFn = 0xFF0D0F12.toInt(),
        settingsBg = 0xFF000000.toInt(), settingsCard = 0xFF0D0F12.toInt(), settingsCardStroke = 0xFF1A1D23.toInt(),
        settingsTrack = 0xFF1A1D23.toInt(), settingsHint = 0xFF5A616C.toInt(),
        switchThumb = 0xFFF1F5F9.toInt(), switchTrackOff = 0xFF262A30.toInt(),
        dark = true,
    )
}

/**
 * Keyboard colours. The first block of fields is the older flat set that the emoji / clipboard panels,
 * the inline autofill chips and the navigation bar still read; [pebble] is the full Pebble palette the
 * keyboard view and Settings draw from.
 */
data class KbTheme(
    val panel: Int,
    val key: Int,
    val keyFn: Int,
    val keyPressed: Int,
    val enter: Int,
    val text: Int,
    val textDim: Int,
    val accent: Int,
    val accentText: Int,
    val popup: Int,
    val divider: Int,
    val dark: Boolean,
    val variant: ThemeVariant,
    val pebble: PebblePalette,
) {
    companion object {
        /** The default accent (Pebble orange). */
        const val ORANGE = 0xFFF26422.toInt()

        /**
         * Theme setting + OLED switch + system night mode -> palette.
         * "light" is always light; "system" (shown as Auto) follows the system; "dark" and anything
         * unknown are dark. OLED black only replaces dark, never light.
         */
        fun resolve(theme: String, oledBlack: Boolean, systemNight: Boolean): ThemeVariant {
            val dark = when (theme) {
                "light" -> false
                "system" -> systemNight
                else -> true
            }
            return when {
                !dark -> ThemeVariant.LIGHT
                oledBlack -> ThemeVariant.OLED
                else -> ThemeVariant.DARK
            }
        }

        fun palette(variant: ThemeVariant): PebblePalette = when (variant) {
            ThemeVariant.LIGHT -> LIGHT_PALETTE
            ThemeVariant.DARK -> PebblePalettes.DARK
            ThemeVariant.OLED -> PebblePalettes.OLED
        }

        @Volatile private var memo: KbTheme? = null

        /** The theme for a variant and accent colour. Pure (no Android calls), so it is unit-tested. */
        fun of(variant: ThemeVariant, accent: Int): KbTheme {
            memo?.let { if (it.variant == variant && it.accent == accent) return it }
            val base = palette(variant)
            val p = if (sameRgb(accent, ORANGE)) base else base.map { recolor(it, accent) }
            val t = KbTheme(
                panel = p.canvas,
                key = p.surface,
                keyFn = p.surfaceFn,
                keyPressed = p.pressed,
                enter = p.searchBottom,
                text = p.legend,
                textDim = p.secondary,
                accent = accent,
                accentText = p.searchText,
                popup = p.popup,
                divider = p.trackStroke,
                dark = p.dark,
                variant = variant,
                pebble = p,
            )
            memo = t
            return t
        }

        fun from(context: Context, prefs: Prefs): KbTheme {
            val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val variant = resolve(prefs.theme, prefs.oledBlack, night)
            val dark = variant != ThemeVariant.LIGHT
            val accent = if (prefs.accent == "dynamic") {
                try {
                    context.getColor(if (dark) android.R.color.system_accent1_300 else android.R.color.system_accent1_600)
                } catch (e: Exception) {
                    ORANGE
                }
            } else ORANGE
            return of(variant, accent)
        }

        private fun sameRgb(a: Int, b: Int) = (a and 0xFFFFFF) == (b and 0xFFFFFF)

        /**
         * Re-hues one palette colour for a dynamic accent. The palettes are written for orange, so:
         * the orange itself becomes the accent; any other orange-tinted colour (hue within 25 degrees
         * of the orange, saturation at least 0.25 and chroma at least 8/255 - warm fills, pastel
         * tints, the search gradient, halos) takes the accent's hue with its own lightness,
         * saturation scaled by accent/orange. Neutrals, warm greys (shadows, the light inner shadow)
         * and the cool slates are left alone. Alpha is always kept.
         */
        fun recolor(c: Int, accent: Int): Int {
            if (c == 0) return 0
            val alpha = c ushr 24
            if (sameRgb(c, ORANGE)) return (alpha shl 24) or (accent and 0xFFFFFF)
            val hsl = rgbToHsl(c)
            val chroma = chroma(c)
            val o = rgbToHsl(ORANGE)
            if (chroma < 8 || hsl[1] < 0.25f || hueDistance(hsl[0], o[0]) > 25f) return c
            val a = rgbToHsl(accent)
            val s = (hsl[1] * if (o[1] > 0f) a[1] / o[1] else 1f).coerceIn(0f, 1f)
            return (alpha shl 24) or (hslToRgb(a[0], s, hsl[2]) and 0xFFFFFF)
        }

        /** Colour a blended toward b by f (0..1), alpha included. */
        fun mix(a: Int, b: Int, f: Float): Int {
            fun ch(shift: Int): Int {
                val x = (a ushr shift) and 0xFF
                val y = (b ushr shift) and 0xFF
                return ((x + (y - x) * f).roundToInt().coerceIn(0, 255)) shl shift
            }
            return ch(24) or ch(16) or ch(8) or ch(0)
        }

        /** Same colour with alpha multiplied by f (0..1). */
        fun fade(c: Int, f: Float): Int {
            val a = (((c ushr 24) and 0xFF) * f.coerceIn(0f, 1f)).roundToInt()
            return (a shl 24) or (c and 0xFFFFFF)
        }

        private fun chroma(c: Int): Int {
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            return max(r, max(g, b)) - min(r, min(g, b))
        }

        private fun hueDistance(a: Float, b: Float): Float {
            val d = abs(a - b) % 360f
            return if (d > 180f) 360f - d else d
        }

        /** [h 0..360, s 0..1, l 0..1]. */
        fun rgbToHsl(c: Int): FloatArray {
            val r = ((c shr 16) and 0xFF) / 255f
            val g = ((c shr 8) and 0xFF) / 255f
            val b = (c and 0xFF) / 255f
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            val l = (mx + mn) / 2f
            val d = mx - mn
            if (d < 1e-6f) return floatArrayOf(0f, 0f, l)
            val s = d / (1f - abs(2f * l - 1f))
            var h = when (mx) {
                r -> 60f * (((g - b) / d) % 6f)
                g -> 60f * ((b - r) / d + 2f)
                else -> 60f * ((r - g) / d + 4f)
            }
            if (h < 0f) h += 360f
            return floatArrayOf(h, s.coerceIn(0f, 1f), l)
        }

        /** Opaque RGB from HSL. */
        fun hslToRgb(h: Float, s: Float, l: Float): Int {
            val c = (1f - abs(2f * l - 1f)) * s
            val hp = ((h % 360f) + 360f) % 360f / 60f
            val x = c * (1f - abs(hp % 2f - 1f))
            val (r1, g1, b1) = when {
                hp < 1f -> Triple(c, x, 0f)
                hp < 2f -> Triple(x, c, 0f)
                hp < 3f -> Triple(0f, c, x)
                hp < 4f -> Triple(0f, x, c)
                hp < 5f -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
            val m = l - c / 2f
            fun to8(v: Float) = ((v + m) * 255f).roundToInt().coerceIn(0, 255)
            return (0xFF shl 24) or (to8(r1) shl 16) or (to8(g1) shl 8) or to8(b1)
        }
    }
}

/** Hand-drawn vector icons, so nothing depends on emoji fonts. All sized to a box of side [s] centred on (cx, cy). */
object Icons {
    private val path = Path()
    private val rect = RectF()

    fun shift(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint, filled: Boolean, locked: Boolean) {
        path.reset()
        path.moveTo(cx, cy - 0.40f * s)
        path.lineTo(cx + 0.40f * s, cy + 0.02f * s)
        path.lineTo(cx + 0.19f * s, cy + 0.02f * s)
        path.lineTo(cx + 0.19f * s, cy + 0.30f * s)
        path.lineTo(cx - 0.19f * s, cy + 0.30f * s)
        path.lineTo(cx - 0.19f * s, cy + 0.02f * s)
        path.lineTo(cx - 0.40f * s, cy + 0.02f * s)
        path.close()
        val old = p.style
        p.style = if (filled) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
        c.drawPath(path, p)
        if (locked) {
            p.style = Paint.Style.FILL_AND_STROKE
            c.drawRect(cx - 0.19f * s, cy + 0.38f * s, cx + 0.19f * s, cy + 0.44f * s, p)
        }
        p.style = old
    }

    fun backspace(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint) {
        path.reset()
        path.moveTo(cx - 0.48f * s, cy)
        path.lineTo(cx - 0.20f * s, cy - 0.30f * s)
        path.lineTo(cx + 0.46f * s, cy - 0.30f * s)
        path.lineTo(cx + 0.46f * s, cy + 0.30f * s)
        path.lineTo(cx - 0.20f * s, cy + 0.30f * s)
        path.close()
        val old = p.style
        p.style = Paint.Style.STROKE
        c.drawPath(path, p)
        c.drawLine(cx - 0.02f * s, cy - 0.12f * s, cx + 0.24f * s, cy + 0.12f * s, p)
        c.drawLine(cx + 0.24f * s, cy - 0.12f * s, cx - 0.02f * s, cy + 0.12f * s, p)
        p.style = old
    }

    fun enter(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint) {
        val old = p.style
        p.style = Paint.Style.STROKE
        path.reset()
        path.moveTo(cx + 0.36f * s, cy - 0.30f * s)
        path.lineTo(cx + 0.36f * s, cy + 0.08f * s)
        path.lineTo(cx - 0.36f * s, cy + 0.08f * s)
        c.drawPath(path, p)
        c.drawLine(cx - 0.36f * s, cy + 0.08f * s, cx - 0.16f * s, cy - 0.12f * s, p)
        c.drawLine(cx - 0.36f * s, cy + 0.08f * s, cx - 0.16f * s, cy + 0.28f * s, p)
        p.style = old
    }

    fun mic(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint, filled: Boolean) {
        val old = p.style
        p.style = if (filled) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
        rect.set(cx - 0.13f * s, cy - 0.42f * s, cx + 0.13f * s, cy + 0.08f * s)
        c.drawRoundRect(rect, 0.13f * s, 0.13f * s, p)
        p.style = Paint.Style.STROKE
        rect.set(cx - 0.27f * s, cy - 0.22f * s, cx + 0.27f * s, cy + 0.26f * s)
        c.drawArc(rect, 0f, 180f, false, p)
        c.drawLine(cx, cy + 0.26f * s, cx, cy + 0.40f * s, p)
        c.drawLine(cx - 0.14f * s, cy + 0.40f * s, cx + 0.14f * s, cy + 0.40f * s, p)
        p.style = old
    }

    fun chevronDown(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint) {
        c.drawLine(cx - 0.28f * s, cy - 0.10f * s, cx, cy + 0.16f * s, p)
        c.drawLine(cx, cy + 0.16f * s, cx + 0.28f * s, cy - 0.10f * s, p)
    }

    fun check(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint) {
        c.drawLine(cx - 0.30f * s, cy, cx - 0.08f * s, cy + 0.22f * s, p)
        c.drawLine(cx - 0.08f * s, cy + 0.22f * s, cx + 0.32f * s, cy - 0.22f * s, p)
    }

    fun close(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint) {
        c.drawLine(cx - 0.24f * s, cy - 0.24f * s, cx + 0.24f * s, cy + 0.24f * s, p)
        c.drawLine(cx + 0.24f * s, cy - 0.24f * s, cx - 0.24f * s, cy + 0.24f * s, p)
    }

    fun gear(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint) {
        val old = p.style
        p.style = Paint.Style.STROKE
        c.drawCircle(cx, cy, 0.18f * s, p)
        c.drawCircle(cx, cy, 0.31f * s, p)
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            val ca = Math.cos(a).toFloat()
            val sa = Math.sin(a).toFloat()
            c.drawLine(cx + ca * 0.31f * s, cy + sa * 0.31f * s, cx + ca * 0.43f * s, cy + sa * 0.43f * s, p)
        }
        p.style = old
    }

    fun smiley(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint) {
        val old = p.style
        p.style = Paint.Style.STROKE
        c.drawCircle(cx, cy, 0.42f * s, p)
        rect.set(cx - 0.24f * s, cy - 0.18f * s, cx + 0.24f * s, cy + 0.26f * s)
        c.drawArc(rect, 25f, 130f, false, p)
        p.style = Paint.Style.FILL
        c.drawCircle(cx - 0.15f * s, cy - 0.12f * s, 0.05f * s, p)
        c.drawCircle(cx + 0.15f * s, cy - 0.12f * s, 0.05f * s, p)
        p.style = old
    }

    fun clipboard(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint) {
        val old = p.style
        p.style = Paint.Style.STROKE
        rect.set(cx - 0.3f * s, cy - 0.36f * s, cx + 0.3f * s, cy + 0.42f * s)
        c.drawRoundRect(rect, 0.08f * s, 0.08f * s, p)
        rect.set(cx - 0.14f * s, cy - 0.46f * s, cx + 0.14f * s, cy - 0.28f * s)
        c.drawRoundRect(rect, 0.05f * s, 0.05f * s, p)
        c.drawLine(cx - 0.16f * s, cy - 0.04f * s, cx + 0.16f * s, cy - 0.04f * s, p)
        c.drawLine(cx - 0.16f * s, cy + 0.14f * s, cx + 0.08f * s, cy + 0.14f * s, p)
        p.style = old
    }

    /** Two opposing arrows: move the one-thumb keyboard to the other side. */
    fun swapSides(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint) {
        val y1 = cy - 0.14f * s
        val y2 = cy + 0.14f * s
        val a = 0.32f * s
        val h = 0.12f * s
        c.drawLine(cx - a, y1, cx + a, y1, p)
        c.drawLine(cx + a, y1, cx + a - h, y1 - h, p)
        c.drawLine(cx + a, y1, cx + a - h, y1 + h, p)
        c.drawLine(cx + a, y2, cx - a, y2, p)
        c.drawLine(cx - a, y2, cx - a + h, y2 - h, p)
        c.drawLine(cx - a, y2, cx - a + h, y2 + h, p)
    }

    /** A double-headed arrow between two bars: back to both thumbs (split / full width). */
    fun twoThumbs(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint) {
        val a = 0.24f * s
        val h = 0.12f * s
        c.drawLine(cx - 0.40f * s, cy - 0.22f * s, cx - 0.40f * s, cy + 0.22f * s, p)
        c.drawLine(cx + 0.40f * s, cy - 0.22f * s, cx + 0.40f * s, cy + 0.22f * s, p)
        c.drawLine(cx - a, cy, cx + a, cy, p)
        c.drawLine(cx - a, cy, cx - a + h, cy - h, p)
        c.drawLine(cx - a, cy, cx - a + h, cy + h, p)
        c.drawLine(cx + a, cy, cx + a - h, cy - h, p)
        c.drawLine(cx + a, cy, cx + a - h, cy + h, p)
    }

    /** Icon for the layout button: shows what the current mode looks like. */
    fun layout(c: Canvas, cx: Float, cy: Float, s: Float, p: Paint, mode: Mode) {
        val old = p.style
        p.style = Paint.Style.STROKE
        fun tile(x: Float, y: Float, w: Float, h: Float, deg: Float) {
            c.save()
            c.rotate(deg, x, y)
            rect.set(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
            c.drawRoundRect(rect, 0.05f * s, 0.05f * s, p)
            c.restore()
        }
        when (mode) {
            Mode.SPLIT -> {
                tile(cx - 0.22f * s, cy, 0.34f * s, 0.42f * s, 14f)
                tile(cx + 0.22f * s, cy, 0.34f * s, 0.42f * s, -14f)
            }
            Mode.ONE_RIGHT -> tile(cx + 0.12f * s, cy, 0.5f * s, 0.46f * s, -16f)
            Mode.ONE_LEFT -> tile(cx - 0.12f * s, cy, 0.5f * s, 0.46f * s, 16f)
            Mode.FULL -> {
                rect.set(cx - 0.42f * s, cy - 0.6f * s, cx + 0.42f * s, cy + 0.2f * s)
                c.drawArc(rect, 20f, 140f, false, p)
                rect.set(cx - 0.42f * s, cy - 0.85f * s, cx + 0.42f * s, cy + 0.0f * s)
                c.drawArc(rect, 25f, 130f, false, p)
            }
        }
        p.style = old
    }
}
