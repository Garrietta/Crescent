package com.garrietta.crescent

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.garrietta.crescent.data.Prefs
import org.junit.Test
import org.junit.runner.RunWith

/** Writes down where the keys are on a phone that has just installed Crescent, so the release build can be typed on from outside. */
@RunWith(AndroidJUnit4::class)
class KeyMap {
    @Test fun print() {
        val d = Driver()
        d.choose()
        Prefs(d.ctx).markSeen("arc")
        d.folded()
        val a = d.lab()
        d.focus(a, "text")
        android.util.Log.i("KEYMAP", ('a'..'z').mapNotNull { c -> d.char(c)?.let { "$c:${it[0].toInt()},${it[1].toInt()}" } }.joinToString(" ") +
            " space:" + d.char(' ')!!.let { "${it[0].toInt()},${it[1].toInt()}" })
        d.onMain { a.finish() }
    }
}
