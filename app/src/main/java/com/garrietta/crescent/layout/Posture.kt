package com.garrietta.crescent.layout

import android.content.Context
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlin.math.abs

/**
 * How the phone is being held right now: folded (cover screen) or unfolded
 * (main screen), portrait or landscape. Each posture gets its own thumb
 * calibration and its own learned layout.
 */
data class Posture(val cover: Boolean, val landscape: Boolean) {
    val id: String get() = (if (cover) "cover" else "main") + (if (landscape) "_land" else "_port")

    val label: String
        get() = when {
            cover && !landscape -> "Folded"
            cover && landscape -> "Folded, sideways"
            !cover && landscape -> "Unfolded"
            else -> "Unfolded, rotated"
        }

    companion object {
        val ALL = listOf(Posture(true, false), Posture(false, true), Posture(false, false), Posture(true, true))

        fun current(context: Context): Posture {
            val d = DisplayMm.of(context)
            val sw = context.resources.configuration.smallestScreenWidthDp
            return Posture(cover = sw in 1 until 560, landscape = d.widthPx > d.heightPx)
        }

        fun fromId(id: String): Posture? = ALL.firstOrNull { it.id == id }
    }
}

/** Physical size of the display, so thumb geometry can be stored in millimetres. */
data class DisplayMm(val widthPx: Int, val heightPx: Int, val pxPerMmX: Float, val pxPerMmY: Float) {
    val widthMm: Double get() = widthPx / pxPerMmX.toDouble()
    val heightMm: Double get() = heightPx / pxPerMmY.toDouble()

    companion object {
        fun of(context: Context): DisplayMm {
            val dm: DisplayMetrics = context.resources.displayMetrics
            var w = dm.widthPixels
            var h = dm.heightPixels
            try {
                val wm = context.getSystemService(WindowManager::class.java)
                val b = wm?.maximumWindowMetrics?.bounds
                if (b != null && b.width() > 0 && b.height() > 0) {
                    w = b.width()
                    h = b.height()
                }
            } catch (_: Throwable) {
                // some contexts are not associated with a display; keep DisplayMetrics
            }
            val density = dm.densityDpi.toFloat()
            fun sane(dpi: Float): Float = if (dpi <= 0f || abs(dpi - density) > 0.6f * density) density else dpi
            val xdpi = sane(dm.xdpi)
            val ydpi = sane(dm.ydpi)
            return DisplayMm(w, h, xdpi / 25.4f, ydpi / 25.4f)
        }
    }
}
