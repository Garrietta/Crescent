package com.garrietta.crescent

import com.garrietta.crescent.layout.DisplayMm
import com.garrietta.crescent.layout.LayoutEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale
import java.util.Random

/** A saved layout is only recognised if the room under it reads back as it was written: to a tenth of a millimetre, twice. */
class ReserveTest {
    private val perMm = (420 / 25.4).toFloat()

    private fun sig(reserve: Double, area: Double) =
        String.format(Locale.US, "8.60|9.98|1.2|143.5|%.1f|%.1f|1.00|false|6,5,4|t3|s3|cfalse|vfalse", reserve, reserve + area)

    @Test fun theRoomUnderAStoredLayoutReadsBackToTheSameText() {
        val r = Random(4)
        for (d in listOf(DisplayMm(1248, 1972, perMm, perMm), DisplayMm(2392, 1804, perMm, perMm), DisplayMm(1804, 2392, perMm, perMm))) {
            val area = LayoutEngine.areaMm(d)
            var plain = 0
            repeat(20000) {
                val reserve = 1.5 + r.nextDouble() * 20
                val s = sig(reserve, area)
                val back = LayoutEngine.reserveOf(s, area)!!
                assertEquals("$reserve", s, sig(back, area))
                assertEquals(reserve, back, 0.1)
                if (sig(LayoutEngine.reserveOf(s, null)!!, area) != s) plain++
            }
            // what went wrong before: the rounded number alone gives another text for some of them
            assert(plain > 100) { "$plain" }
        }
    }

    @Test fun odditiesAreLeftAsTheyAre() {
        assertNull(LayoutEngine.reserveOf("", 50.0))
        assertNull(LayoutEngine.reserveOf("8.60|9.98|1.2", 50.0))
        assertEquals("another screen's height", 9.1, LayoutEngine.reserveOf("8.60|9.98|1.2|143.5|9.1|63.7", 20.0)!!, 0.0)
        assertEquals(9.1, LayoutEngine.reserveOf("8.60|9.98|1.2|143.5|9.1", 50.0)!!, 0.0)
    }
}
