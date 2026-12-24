package com.garrietta.crescent

import android.graphics.RectF
import android.view.View

/** Where things are on this version of the keyboard view, in screen pixels. */
object VitalsProbe {
    fun spots(v: View, chars: Set<Char>): Map<Char, FloatArray> {
        val k = v as KeyboardView
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        val out = HashMap<Char, FloatArray>()
        for (c in chars) {
            val key = k.keys.firstOrNull { it.cap.label.equals(c.toString(), true) || (c == ' ' && it.cap.kind == KeyKind.SPACE) } ?: continue
            out[c] = floatArrayOf(loc[0] + key.labelX, loc[1] + key.labelY)
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    fun layoutButton(v: View): FloatArray? {
        val f = KeyboardView::class.java.getDeclaredField("stripRects").apply { isAccessible = true }
        val r = (f.get(v) as Map<KeyboardView.StripAction, RectF>)[KeyboardView.StripAction.MODE] ?: return null
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return floatArrayOf(loc[0] + r.centerX(), loc[1] + r.centerY())
    }

    /** Changes layout the way the button does. */
    fun nextLayout(v: View): Boolean {
        val ime = generateSequence(v.context) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<CrescentIME>().firstOrNull() ?: return false
        CrescentIME::class.java.getDeclaredMethod("cycleMode").apply { isAccessible = true }.invoke(ime)
        return true
    }
}
