package com.garrietta.crescent.design

import android.content.Context
import android.content.res.Configuration
import com.garrietta.crescent.data.Prefs

/** The look in use: a palette, how the keys are made, and the type. */
class Theme(val palette: Palette, val finish: Finish, val type: Type) {

    /** Two themes with the same key draw the same thing. */
    val key: Int = System.identityHashCode(palette) * 31 + finish.ordinal

    companion object {
        @Volatile private var last: Theme? = null
        @Volatile private var lastKey = ""

        /**
         * Theme setting + black switch + the phone's night mode. "light" is always day and "system"
         * follows the phone; "dark" and anything unknown are night. Black only ever replaces night.
         */
        fun isDark(setting: String, systemNight: Boolean): Boolean = when (setting) {
            "light" -> false
            "system" -> systemNight
            else -> true
        }

        fun from(context: Context, prefs: Prefs): Theme {
            val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val dark = isDark(prefs.theme, night)
            val finish = Finish.of(prefs.finish)
            val accent = if (prefs.accent == "dynamic") {
                try {
                    context.getColor(if (dark) android.R.color.system_accent1_300 else android.R.color.system_accent1_400)
                } catch (_: Exception) {
                    0
                }
            } else 0
            val key = "$finish|$dark|${prefs.oledBlack}|$accent"
            last?.let { if (key == lastKey) return it }
            val base = Palettes.of(finish, dark, prefs.oledBlack)
            val t = Theme(if (accent == 0) base else base.withAccent(accent), finish, Type.of(context))
            last = t
            lastKey = key
            return t
        }
    }
}
