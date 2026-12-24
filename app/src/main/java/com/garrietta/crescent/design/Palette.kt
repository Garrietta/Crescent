package com.garrietta.crescent.design

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Every colour in the app, by role. Three of them carry meaning and are used for nothing else:
 *
 *  - go / commit (peach): what is about to be put in the text - Enter, the word a space will write;
 *  - sheen / live (blue): what is happening now - the light on the keys, voice, the cursor, a swipe;
 *  - danger (garnet): what is about to be deleted.
 *
 * All values are ARGB.
 */
class Palette(
    val dark: Boolean,
    /** Behind the keys, and a touched spot on the word line. */
    val canvas: Int,
    val line: Int,
    /** A letter's stone and a function key's, top to bottom. */
    val stoneTop: Int,
    val stoneBottom: Int,
    val fnTop: Int,
    val fnBottom: Int,
    /** The far edge of a stone, the lit crescent facing the thumb, and its brightest point. */
    val edge: Int,
    val sheen: Int,
    val sheenBright: Int,
    /** The light inside a stone (alpha included) and the contact shadow under it (alpha included). */
    val glow: Int,
    val shade: Int,
    val legend: Int,
    val hint: Int,
    /** The key that commits: body, far edge, lit edge, and what is written on it. */
    val goTop: Int,
    val goBottom: Int,
    val goEdge: Int,
    val goLit: Int,
    val onGo: Int,
    /** Peach and blue as text or icons on [canvas]. */
    val commit: Int,
    val live: Int,
    val liveSoft: Int,
    val danger: Int,
    val dangerSoft: Int,
    /** A pressed stone. */
    val downTop: Int,
    val downBottom: Int,
    /** The app's own screens: page, raised, fields, text, second text, hairlines. */
    val app: Int,
    val app2: Int,
    val app3: Int,
    val ink: Int,
    val ink2: Int,
    val hair: Int,
) {
    /** The same palette with its peach family moved to the hue of [accent] (Material You). */
    fun withAccent(accent: Int): Palette {
        fun f(c: Int) = Hue.shift(c, PEACH, accent)
        return Palette(
            dark, canvas, line, stoneTop, stoneBottom, fnTop, fnBottom, edge, sheen, sheenBright, glow, shade, legend, hint,
            f(goTop), f(goBottom), f(goEdge), f(goLit), onGo, f(commit), live, liveSoft, danger, dangerSoft, downTop, downBottom,
            app, app2, app3, ink, ink2, hair,
        )
    }

    companion object {
        /** The hue every peach tone in the palettes is written for. */
        const val PEACH = 0xFFFF9D68.toInt()
    }
}

/** How a key is made: where its light comes from. */
enum class Finish {
    /** Milky stones lit from the thumb that types them, so the light shows whose key it is. */
    MOONSTONE,

    /** The keys Crescent had before: lit from above, warm neutrals and orange. */
    PEBBLE;

    companion object {
        fun of(name: String) = if (name == "pebble") PEBBLE else MOONSTONE
    }
}

private fun c(rgb: Long) = (0xFF000000 or rgb).toInt()
private fun ca(argb: Long) = argb.toInt()

/** The palettes, one file so a look can be changed without touching any drawing. */
object Palettes {
    val DAY = Palette(
        dark = false, canvas = c(0xC9D1DE), line = c(0xD6DDE8), stoneTop = c(0xFFFFFF), stoneBottom = c(0xEDF1F8),
        fnTop = c(0xDCE3EF), fnBottom = c(0xCFD8E7), edge = c(0xA3B0C8), sheen = c(0x8DB0FF), sheenBright = c(0xC3D5FF),
        glow = ca(0x8C9DBBFF), shade = ca(0x3D26345A), legend = c(0x172033), hint = c(0x4F5B76),
        goTop = c(0xFFC09A), goBottom = c(0xFF9D68), goEdge = c(0xC9652F), goLit = c(0xFFE6D6), onGo = c(0x2B1407),
        commit = c(0x8E3808), live = c(0x2857C8), liveSoft = c(0xC7D7FF), danger = c(0xB3263F), dangerSoft = c(0xF6CDD4),
        downTop = c(0xC9D6F2), downBottom = c(0xDCE6FB),
        app = c(0xF5F6F9), app2 = c(0xE7EAF1), app3 = c(0xFFFFFF), ink = c(0x172033), ink2 = c(0x55617C), hair = c(0xD3D9E5),
    )
    val NIGHT = Palette(
        dark = true, canvas = c(0x0E1423), line = c(0x1B2439), stoneTop = c(0x2F3B57), stoneBottom = c(0x232D45),
        fnTop = c(0x1D263B), fnBottom = c(0x192134), edge = c(0x3E4C6C), sheen = c(0x7FA3FF), sheenBright = c(0xA9C2FF),
        glow = ca(0x577FA3FF), shade = ca(0x80000000), legend = c(0xF3F1EC), hint = c(0x9AA8C6),
        goTop = c(0xFFC09A), goBottom = c(0xFF9D68), goEdge = c(0xC9652F), goLit = c(0xFFE6D6), onGo = c(0x2B1407),
        commit = c(0xFFB78D), live = c(0xA6C0FF), liveSoft = c(0x2A3C68), danger = c(0xFF8494), dangerSoft = c(0x4D2030),
        downTop = c(0x1A2338), downBottom = c(0x1D2740),
        app = c(0x121829), app2 = c(0x1B2338), app3 = c(0x1B2338), ink = c(0xEEF1F7), ink2 = c(0x9AA8C6), hair = c(0x2A3550),
    )
    /** True black for OLED: no fills to light up, only the crescents. */
    val NEW_MOON = Palette(
        dark = true, canvas = c(0x000000), line = c(0x10151F), stoneTop = c(0x05070B), stoneBottom = c(0x030408),
        fnTop = c(0x000000), fnBottom = c(0x000000), edge = c(0x28324A), sheen = c(0x6F97FF), sheenBright = c(0xA9C2FF),
        glow = ca(0x336F97FF), shade = 0, legend = c(0xF3F1EC), hint = c(0x8E9CBA),
        goTop = c(0xFFC09A), goBottom = c(0xFF9D68), goEdge = c(0xC9652F), goLit = c(0xFFE6D6), onGo = c(0x2B1407),
        commit = c(0xFFB78D), live = c(0xA6C0FF), liveSoft = c(0x1B2A50), danger = c(0xFF8494), dangerSoft = c(0x3D1724),
        downTop = c(0x101A33), downBottom = c(0x0C142A),
        app = c(0x000000), app2 = c(0x0E121C), app3 = c(0x0E121C), ink = c(0xEEF1F7), ink2 = c(0x8E9CBA), hair = c(0x1F283B),
    )

    /** The earlier look (C-Light, C-Dark, C-OLED), kept as a finish. Its canvas and key contrast are as tuned on Dec 14. */
    val PEBBLE_DAY = Palette(
        dark = false, canvas = c(0xE5E3DE), line = c(0xEFEDE9), stoneTop = c(0xFAF9F7), stoneBottom = c(0xFFFFFF),
        fnTop = c(0xF1F0EC), fnBottom = c(0xF5F4F1), edge = c(0xD9D6CF), sheen = c(0xFFFFFF), sheenBright = c(0xFFFFFF),
        glow = 0, shade = ca(0x332C2620), legend = c(0x18181B), hint = c(0x62626A),
        goTop = c(0xF67335), goBottom = c(0xE85816), goEdge = c(0xC2470F), goLit = c(0xFF9D6E), onGo = c(0xFFFFFF),
        commit = c(0xB23E08), live = c(0x2857C8), liveSoft = c(0xD6E1FF), danger = c(0xB3263F), dangerSoft = c(0xF6CDD4),
        downTop = c(0xEFECE6), downBottom = c(0xEFECE6),
        app = c(0xF7F7F5), app2 = c(0xECEBE7), app3 = c(0xFFFFFF), ink = c(0x18181B), ink2 = c(0x62626A), hair = c(0xE2E0DB),
    )
    val PEBBLE_NIGHT = Palette(
        dark = true, canvas = c(0x14161A), line = c(0x23272F), stoneTop = c(0x21252C), stoneBottom = c(0x2B303A),
        fnTop = c(0x1C2026), fnBottom = c(0x242932), edge = c(0x181B20), sheen = c(0x4A5160), sheenBright = c(0x4A5160),
        glow = 0, shade = ca(0xA6090B0E), legend = c(0xF1F5F9), hint = c(0x98A1B0),
        goTop = c(0xF67335), goBottom = c(0xE85816), goEdge = c(0xB8430E), goLit = c(0xFF9866), onGo = c(0xFFFFFF),
        commit = c(0xFF8A52), live = c(0xA6C0FF), liveSoft = c(0x2A3C68), danger = c(0xFF8494), dangerSoft = c(0x4D2030),
        downTop = c(0x191C22), downBottom = c(0x191C22),
        app = c(0x14161A), app2 = c(0x1F232B), app3 = c(0x1F232B), ink = c(0xF1F5F9), ink2 = c(0x98A1B0), hair = c(0x2A2F38),
    )
    val PEBBLE_NEW_MOON = Palette(
        dark = true, canvas = c(0x000000), line = c(0x14161A), stoneTop = c(0x000000), stoneBottom = c(0x000000),
        fnTop = c(0x000000), fnBottom = c(0x000000), edge = c(0x262A30), sheen = c(0x464E59), sheenBright = c(0x464E59),
        glow = 0, shade = 0, legend = c(0xF1F5F9), hint = c(0x8A93A2),
        goTop = c(0xF26422), goBottom = c(0xF26422), goEdge = c(0xB8430E), goLit = c(0xFF9866), onGo = c(0xFFFFFF),
        commit = c(0xFF8A52), live = c(0xA6C0FF), liveSoft = c(0x1B2A50), danger = c(0xFF8494), dangerSoft = c(0x3D1724),
        downTop = c(0x160D09), downBottom = c(0x160D09),
        app = c(0x000000), app2 = c(0x101216), app3 = c(0x101216), ink = c(0xF1F5F9), ink2 = c(0x8A93A2), hair = c(0x22262D),
    )

    fun of(finish: Finish, dark: Boolean, black: Boolean): Palette = when (finish) {
        Finish.MOONSTONE -> if (!dark) DAY else if (black) NEW_MOON else NIGHT
        Finish.PEBBLE -> if (!dark) PEBBLE_DAY else if (black) PEBBLE_NEW_MOON else PEBBLE_NIGHT
    }
}

/** Colour arithmetic, free of Android so it can be tested. */
object Hue {
    /** [c] with its hue turned by the angle from [from] to [to]; greys stay put, alpha is kept. */
    fun shift(c: Int, from: Int, to: Int): Int {
        val hsl = toHsl(c)
        if (hsl[1] < 0.05f) return c
        val a = toHsl(from)
        val b = toHsl(to)
        val s = (hsl[1] * if (a[1] > 0f) max(0.35f, b[1] / a[1]).coerceAtMost(1f) else 1f).coerceIn(0f, 1f)
        return (c and 0xFF000000.toInt()) or (toRgb(hsl[0] + (b[0] - a[0]), s, hsl[2]) and 0xFFFFFF)
    }

    fun mix(a: Int, b: Int, f: Float): Int {
        fun ch(shift: Int): Int {
            val x = (a ushr shift) and 0xFF
            val y = (b ushr shift) and 0xFF
            return (x + (y - x) * f).roundToInt().coerceIn(0, 255) shl shift
        }
        return ch(24) or ch(16) or ch(8) or ch(0)
    }

    /** The same colour with its alpha multiplied by [f]. */
    fun fade(c: Int, f: Float): Int = (((c ushr 24) * f.coerceIn(0f, 1f)).roundToInt() shl 24) or (c and 0xFFFFFF)

    /** WCAG contrast ratio of two opaque colours. */
    fun contrast(a: Int, b: Int): Double {
        val x = luminance(a)
        val y = luminance(b)
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }

    fun luminance(c: Int): Double {
        fun ch(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.04045) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
    }

    /** [hue 0..360, saturation 0..1, lightness 0..1]. */
    fun toHsl(c: Int): FloatArray {
        val r = ((c shr 16) and 0xFF) / 255f
        val g = ((c shr 8) and 0xFF) / 255f
        val b = (c and 0xFF) / 255f
        val hi = max(r, max(g, b))
        val lo = min(r, min(g, b))
        val l = (hi + lo) / 2f
        val d = hi - lo
        if (d < 1e-6f) return floatArrayOf(0f, 0f, l)
        val h = when (hi) {
            r -> 60f * (((g - b) / d) % 6f)
            g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        return floatArrayOf(if (h < 0f) h + 360f else h, (d / (1f - abs(2f * l - 1f))).coerceIn(0f, 1f), l)
    }

    fun toRgb(h: Float, s: Float, l: Float): Int {
        val c = (1f - abs(2f * l - 1f)) * s
        val hp = ((h % 360f) + 360f) % 360f / 60f
        val x = c * (1f - abs(hp % 2f - 1f))
        val m = l - c / 2f
        fun to8(v: Float) = ((v + m) * 255f).roundToInt().coerceIn(0, 255)
        val (r, g, b) = when (hp.toInt()) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return (0xFF shl 24) or (to8(r) shl 16) or (to8(g) shl 8) or to8(b)
    }
}
