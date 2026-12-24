package com.garrietta.crescent.design

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.SparseArray

/** The icon set (res/drawable/ic_*, generated from design/icons.py), kept ready to draw at any size and colour. */
class Icons(private val context: Context) {
    private val cache = SparseArray<Drawable>()

    fun get(id: Int): Drawable? = cache.get(id) ?: context.getDrawable(id)?.mutate()?.also { cache.put(id, it) }

    /** Draws icon [id] in a [size] px box centred on (cx, cy). */
    fun draw(c: Canvas, id: Int, cx: Float, cy: Float, size: Float, color: Int) {
        val d = get(id) ?: return
        val h = size / 2
        d.setTint(color)
        d.setBounds((cx - h).toInt(), (cy - h).toInt(), (cx + h).toInt(), (cy + h).toInt())
        d.draw(c)
    }
}
