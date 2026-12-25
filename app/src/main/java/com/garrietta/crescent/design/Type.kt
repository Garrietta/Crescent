package com.garrietta.crescent.design

import android.content.Context
import android.graphics.Typeface
import com.garrietta.crescent.R

/**
 * Atkinson Hyperlegible Next (Braille Institute, SIL OFL 1.1). A keyboard is read out of the
 * corner of the eye, and this face is drawn so I, l and 1, or O and 0, can't be mistaken there.
 *
 * Sizes are dp on the keyboard (its keys don't grow with the system font) and sp in the app.
 */
class Type private constructor(val regular: Typeface, val medium: Typeface, val bold: Typeface) {

    companion object {
        // keyboard, dp
        const val LEGEND = 23f
        const val LEGEND_SMALL = 18f
        const val LEGEND_PAD = 27f
        const val LABEL = 15.5f
        const val HINT = 11f
        const val COMMAND = 12f
        const val WORD = 17f

        // app, sp
        const val TITLE = 24f
        const val HEAD = 20f
        const val BODY = 17f
        const val SMALL = 14.5f

        @Volatile private var one: Type? = null

        fun of(context: Context): Type = one ?: load(context.applicationContext ?: context).also { one = it }

        private fun load(context: Context): Type {
            fun face(id: Int, fallback: Typeface): Typeface = try {
                context.resources.getFont(id)
            } catch (_: Exception) {
                fallback
            }
            return Type(
                face(R.font.hyperlegible_regular, Typeface.DEFAULT),
                face(R.font.hyperlegible_medium, Typeface.create("sans-serif-medium", Typeface.NORMAL)),
                face(R.font.hyperlegible_bold, Typeface.DEFAULT_BOLD),
            )
        }
    }
}
