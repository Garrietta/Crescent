package com.garrietta.crescent.settings

/** How the keys look, and how they feel. */
internal fun keysPart(h: Host): List<Group> {
    val p = h.prefs
    val id = h.screen().posture.id
    fun percent(v: Float) = Math.round(v * 100)
    return listOf(
        Group(null,
            Item("Theme", "dark light colour color day night mode auto") { k ->
                k.choice("Theme", null, listOf("system" to "Auto", "light" to "Day", "dark" to "Night"), { p.theme }) { p.theme = it; h.redraw() }
            },
            Item("New moon", "oled black amoled dark battery pure") { k ->
                k.toggle("New moon", "True black instead of night blue", { p.oledBlack }) { p.oledBlack = it; h.redraw() }
            },
            Item("Finish", "moonstone pebble keycaps style look skeuomorphic") { k ->
                k.choice("Finish", null, listOf("moonstone" to "Moonstone", "pebble" to "Pebble"), { p.finish }) { p.finish = it; h.redraw() }
            },
            Item("Enter's colour", "accent color material you wallpaper orange peach dynamic") { k ->
                k.choice("Enter's colour", null, listOf("orange" to "Peach", "dynamic" to "From wallpaper"), { p.accent }) { p.accent = it; h.redraw() }
            },
        ),
        Group("Size on this screen",
            Item("Key height", "taller shorter keyboard height resize") { k ->
                k.slider("Key height", 85, 125, 1, { percent(p.keyHeightFor(id)) }, { "$it%" }, { p.setKeyHeightFor(id, it / 100f); h.refit() }) { p.setKeyHeightFor(id, it / 100f); h.refit() }
            },
            Item("Key width", "wider narrower resize") { k ->
                k.slider("Key width", 85, 125, 1, { percent(p.keyWidthFor(id)) }, { "$it%" }, { p.setKeyWidthFor(id, it / 100f); h.refit() }) { p.setKeyWidthFor(id, it / 100f); h.refit() }
            },
            Item("Key size", "bigger smaller scale resize") { k ->
                k.slider("Key size", 80, 130, 1, { percent(p.keyScaleFor(id)) }, { "$it%" }, { p.setKeyScaleFor(id, it / 100f); h.refit() }) { p.setKeyScaleFor(id, it / 100f); h.refit() }
            },
        ),
        Group("On the keys",
            Item("Symbols on the letters", "hints long press corner characters") { k ->
                k.toggle("Symbols on the letters", "Hold a letter, or pull it down, to type the one in its corner", { p.showHints }) { p.showHints = it; h.repaint() }
            },
            Item("Number row", "digits numbers top row") { k ->
                k.toggle("Number row", "With it, the 123 page and the corners of the top letters have symbols in place of digits", { p.numberRow }) { p.numberRow = it; h.refit() }
            },
            Item("Show the key I press", "popup preview bubble") { k ->
                k.toggle("Show the key I press", null, { p.keyPopup }) { p.keyPopup = it }
            },
        ),
        Group("Feel",
            Item("Vibration", "haptic feedback buzz tap") { k ->
                k.toggle("Vibration", null, { p.haptics }) { p.haptics = it; h.repaint() }
            },
            Item("Vibration strength", "haptic feedback buzz stronger weaker") { k ->
                k.slider("Vibration strength", 0, 100, 5, { p.hapticLevel }, { if (it == 0) "Phone's own" else "$it%" }) { p.hapticLevel = it; h.repaint() }
            },
            Item("Key sound", "click audio") { k ->
                k.toggle("Key sound", null, { p.sound }) { p.sound = it; h.repaint() }
            },
        ),
    )
}
