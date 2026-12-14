package com.garrietta.crescent

/**
 * C-Light "Alabaster Pebble" - the light theme, in one self-contained definition.
 *
 * This file is the only place the light colours live: KeyboardView and SettingsActivity read every
 * colour through [PebblePalette] fields, so the light look can be changed (or this whole value
 * replaced) without touching drawing code. Field meanings are documented on [PebblePalette].
 *
 * Gemini's reworked palette (Dec 13): warm alabaster canvas (not pure white, so white caps and
 * bevels still read), white pebble keys, no dark surfaces except text and icons.
 *
 * Dec 14, more separation at a glance: the canvas went from #F7F7F5 to a warm light grey
 * (#E5E3DE; key tops on it about 1.22:1 and key bottoms 1.28:1, instead of 1.07:1), the key outline from #E2E0DB to
 * #D9D6CF (a little darker than the canvas, so every key edge reads) and the drop shadow from 8%
 * to 14%. Function keys (#F1F0EC) now sit between the two. The Settings screen keeps its own
 * lighter background.
 *
 * Keep the skeuomorphic detail when changing colours: each key's concave gradient (top a shade
 * darker than the bottom, #FAF9F7 to white), the white top bevel that only shows against that
 * darker top, the drop shadow, and the pressed key's inner shadow. KbThemeTest checks all four.
 */
val LIGHT_PALETTE = PebblePalette(
    canvas = 0xFFE5E3DE.toInt(),
    letterTop = 0xFFFAF9F7.toInt(), letterBottom = 0xFFFFFFFF.toInt(),
    funcTop = 0xFFF1F0EC.toInt(), funcBottom = 0xFFF5F4F1.toInt(),
    spaceTop = 0xFFFAF9F7.toInt(), spaceBottom = 0xFFFFFFFF.toInt(),
    spaceLabel = 0xFF9CA3AF.toInt(), spaceDeboss = 0xFFFFFFFF.toInt(),
    keyStroke = 0xFFD9D6CF.toInt(),
    bevel = 0xFFFFFFFF.toInt(),
    shadow = 0x242C2620, // #2C2620 at 14%
    legend = 0xFF18181B.toInt(), secondary = 0xFF71717A.toInt(), toolbarIcon = 0xFF27272A.toInt(),
    track = 0xFFFFFFFF.toInt(), trackStroke = 0xFFD9D6CF.toInt(),
    pillFill = 0xFFFFF1EB.toInt(), pillText = KbTheme.ORANGE, pillStroke = KbTheme.ORANGE,
    micIdle = 0xFFFFFFFF.toInt(), micRing = KbTheme.ORANGE, micGlyph = KbTheme.ORANGE,
    micListening = KbTheme.ORANGE, micHalo = 0x59F26422, micListeningGlyph = 0xFFFFFFFF.toInt(),
    pressed = 0xFFEFECE6.toInt(), pressedInner = 0x73C9C3B8, pressedStroke = 0, // inner: #C9C3B8 at 45%
    shiftActive = 0xFFFDEEE7.toInt(), shiftArrow = KbTheme.ORANGE, shiftBevel = 0, shiftStroke = KbTheme.ORANGE,
    capsFill = 0xFFFADCD0.toInt(), capsArrow = KbTheme.ORANGE, capsStroke = KbTheme.ORANGE, capsUnderline = KbTheme.ORANGE,
    searchTop = 0xFFF67335.toInt(), searchBottom = 0xFFE85816.toInt(), searchBevel = 0xFFFF9D6E.toInt(),
    searchText = 0xFFFFFFFF.toInt(), searchPressed = 0xFFD14F14.toInt(),
    popup = 0xFFFFFFFF.toInt(), popupStroke = 0xFFDCDAD4.toInt(),
    surface = 0xFFFFFFFF.toInt(), surfaceFn = 0xFFF1F0EC.toInt(),
    settingsBg = 0xFFF7F7F5.toInt(), settingsCard = 0xFFFFFFFF.toInt(), settingsCardStroke = 0xFFE2E0DB.toInt(),
    settingsTrack = 0xFFF2F1EE.toInt(), settingsHint = 0xFFA1A1AA.toInt(),
    switchThumb = 0xFFFFFFFF.toInt(), switchTrackOff = 0xFFD4D2CC.toInt(),
    dark = false,
)
