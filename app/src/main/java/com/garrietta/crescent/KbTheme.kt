package com.garrietta.crescent

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/** Keyboard colours. Dark by default, matching the look of the FLKB video. */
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
) {
    companion object {
        fun from(context: Context, prefs: Prefs): KbTheme {
            val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val dark = when (prefs.theme) {
                "light" -> false
                "system" -> night
                else -> true
            }
            val orange = 0xFFF26B3A.toInt()
            val accent = if (prefs.accent == "dynamic") {
                try {
                    context.getColor(if (dark) android.R.color.system_accent1_300 else android.R.color.system_accent1_600)
                } catch (e: Exception) {
                    orange
                }
            } else orange
            return if (dark) KbTheme(
                panel = 0xFF1A1A1E.toInt(),
                key = 0xFF3A3A40.toInt(),
                keyFn = 0xFF2A2A30.toInt(),
                keyPressed = 0xFF5C5C66.toInt(),
                enter = 0xFF5E5E66.toInt(),
                text = 0xFFF2F2F5.toInt(),
                textDim = 0xFF8E8E98.toInt(),
                accent = accent,
                accentText = 0xFFFFFFFF.toInt(),
                popup = 0xFF4A4A53.toInt(),
                divider = 0x33FFFFFF,
                dark = true,
            ) else KbTheme(
                panel = 0xFFE4E5EA.toInt(),
                key = 0xFFFFFFFF.toInt(),
                keyFn = 0xFFCACDD4.toInt(),
                keyPressed = 0xFFB4B8C0.toInt(),
                enter = 0xFFADB1BA.toInt(),
                text = 0xFF121215.toInt(),
                textDim = 0xFF6A6D75.toInt(),
                accent = accent,
                accentText = 0xFFFFFFFF.toInt(),
                popup = 0xFFFFFFFF.toInt(),
                divider = 0x22000000,
                dark = false,
            )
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
