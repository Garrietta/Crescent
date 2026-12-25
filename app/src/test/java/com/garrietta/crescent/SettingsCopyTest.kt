package com.garrietta.crescent

import com.garrietta.crescent.data.SettingsCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** What goes into a cloud backup: the settings, and never a key. */
class SettingsCopyTest {
    private val all = mapOf<String, Any?>(
        "theme" to "dark", "keyScale" to 1.05f, "haptics" to true, "arcHold" to 260, "aiLastRun" to 1766500000000L,
        "personal" to setOf("jaxson", "tab\there", "back\\slash"), "dictionary" to "Garrietta,\nCrescent", "empty" to "",
        "geminiKey" to "AIza-secret", "oaiKey" to "gsk_secret", "updateLastCheck" to 5L, "height_cover_port" to 900,
    )

    @Test fun keysNeverLeaveThePhone() {
        val text = SettingsCopy.pack(all)
        assertFalse(text.contains("secret"))
        assertFalse(text.contains("geminiKey"))
        // nor come in from somewhere else
        assertEquals(emptyMap<String, Any>(), SettingsCopy.unpack("geminiKey\ts\tplanted\n"))
    }

    @Test fun everythingElseComesBackAsItWas() {
        val back = SettingsCopy.unpack(SettingsCopy.pack(all))
        assertEquals(setOf("theme", "keyScale", "haptics", "arcHold", "aiLastRun", "personal", "dictionary", "empty"), back.keys)
        for ((k, v) in back) assertEquals(k, all[k], v)
    }

    @Test fun nonsenseIsSkipped() = assertEquals(mapOf<String, Any>("a" to 1), SettingsCopy.unpack("a\ti\t1\nb\ti\tx\nc\nd\t?\t1\n\n"))
}
