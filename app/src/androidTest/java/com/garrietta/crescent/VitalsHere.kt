package com.garrietta.crescent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.layout.LayoutEngine
import com.garrietta.crescent.layout.Screen
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The timings on a real phone, folded or unfolded as it is held: see docs/redesign/VERIFY.md. It
 * types in a private field, which teaches the keyboard nothing, and leaves the layout that was up.
 */
@RunWith(AndroidJUnit4::class)
class VitalsHere {
    @Test fun here() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = Prefs(ctx)
        val s = Screen.of(ctx)
        val mode = LayoutEngine.modeFor(prefs, s.posture, s.display)
        val wide = prefs.wideModeFor(s.posture.id)
        try {
            Vitals().run("here", 0, 0, quiet = true)
        } finally {
            if (wide.isNotEmpty()) prefs.setModeFor(s.posture.id, wide)
            prefs.setModeFor(s.posture.id, mode.name)
        }
    }
}
