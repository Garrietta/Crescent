package com.garrietta.crescent

import android.graphics.RectF
import android.view.View
import com.garrietta.crescent.keyboard.KeyKind
import com.garrietta.crescent.keyboard.KeyboardView

/** Where things are on this version of the keyboard view, in screen pixels. */
object VitalsProbe {
    fun spots(v: View, chars: Set<Char>): Map<Char, FloatArray> {
        val at = IntArray(2)
        v.getLocationOnScreen(at)
        val out = HashMap<Char, FloatArray>()
        for (c in chars) {
            val key = (v as KeyboardView).scene!!.keys.firstOrNull { it.cap.label.equals(c.toString(), true) || (c == ' ' && it.cap.kind == KeyKind.SPACE) } ?: continue
            out[c] = floatArrayOf(at[0] + key.cx, at[1] + key.cy)
        }
        return out
    }

    /** Changes layout the way the panel does, without the walk through it. */
    fun nextLayout(v: View): Boolean {
        val ime = v.context as? CrescentIME ?: return false
        val r = CrescentIME::class.java.getDeclaredField("ready").apply { isAccessible = true }.get(ime) as com.garrietta.crescent.layout.Ready
        val all = com.garrietta.crescent.layout.LayoutEngine.modeCycle(r.screen.display)
        val m = all[(all.indexOf(r.engine.mode) + 1) % all.size]
        CrescentIME::class.java.getDeclaredMethod("setMode", com.garrietta.crescent.layout.Mode::class.java).apply { isAccessible = true }.invoke(ime, m)
        return true
    }
}
