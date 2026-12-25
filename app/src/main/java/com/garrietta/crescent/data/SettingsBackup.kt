package com.garrietta.crescent.data

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * What goes into the phone's cloud backup. The settings live in the same file as the API keys, so
 * that file stays out (res/xml/data_extraction.xml) and a copy without the keys goes in its place.
 * Moving straight to a new phone takes everything, keys too: that never leaves one's hands.
 */
class SettingsBackup : BackupAgent() {
    override fun onBackup(old: ParcelFileDescriptor?, data: BackupDataOutput?, new: ParcelFileDescriptor?) {}
    override fun onRestore(data: BackupDataInput?, version: Int, new: ParcelFileDescriptor?) {}

    private fun prefs() = getSharedPreferences("crescent", Context.MODE_PRIVATE)
    private fun copy() = File(filesDir, COPY)

    override fun onFullBackup(data: FullBackupDataOutput) {
        val f = copy()
        if (data.transportFlags and FLAG_DEVICE_TO_DEVICE_TRANSFER == 0) SafeFile.write(f, SettingsCopy.pack(prefs().all))
        try {
            super.onFullBackup(data)
        } finally {
            f.delete()
        }
    }

    override fun onRestoreFinished() {
        val f = copy()
        val text = SafeFile.read(f) ?: return
        val e = prefs().edit()
        for ((k, v) in SettingsCopy.unpack(text)) when (v) {
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            is Long -> e.putLong(k, v)
            is Float -> e.putFloat(k, v)
            is String -> e.putString(k, v)
            is Set<*> -> e.putStringSet(k, v.filterIsInstance<String>().toSet())
        }
        e.commit()
        f.delete()
    }

    private companion object {
        const val COPY = "settings_copy.txt"
    }
}

/** Settings as lines of text and back, without the ones that open somebody's account. */
object SettingsCopy {
    /** Never written into a backup. */
    val SECRET = setOf("geminiKey", "oaiKey")
    /** About this phone at this moment: wrong on any other. */
    private val HERE = setOf("autofillLog", "updateStatus", "updateLastCheck", "updateAvailable", "updateNotified", "aiPendingSettings")

    fun pack(all: Map<String, Any?>): String {
        val sb = StringBuilder()
        for ((k, v) in all.toSortedMap()) {
            if (k in SECRET || k in HERE || k.startsWith("height_")) continue
            val line = when (v) {
                is Boolean -> "b\t$v"
                is Int -> "i\t$v"
                is Long -> "l\t$v"
                is Float -> "f\t$v"
                is String -> "s\t" + escape(v)
                is Set<*> -> "S" + v.filterIsInstance<String>().sorted().joinToString("") { "\t" + escape(it) }
                else -> continue
            }
            sb.append(escape(k)).append('\t').append(line).append('\n')
        }
        return sb.toString()
    }

    fun unpack(text: String): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        for (l in text.lineSequence()) {
            val p = l.split('\t')
            if (p.size < 2) continue
            val k = unescape(p[0])
            if (k in SECRET) continue
            val v = p.getOrNull(2)
            val value: Any? = when (p[1]) {
                "b" -> v?.toBooleanStrictOrNull()
                "i" -> v?.toIntOrNull()
                "l" -> v?.toLongOrNull()
                "f" -> v?.toFloatOrNull()
                "s" -> v?.let(::unescape)
                "S" -> p.drop(2).map(::unescape).toSet()
                else -> null
            }
            if (value != null) out[k] = value
        }
        return out
    }

    private fun escape(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

    private fun unescape(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i++]
            if (c != '\\' || i >= s.length) sb.append(c) else when (val e = s[i++]) {
                't' -> sb.append('\t')
                'n' -> sb.append('\n')
                'r' -> sb.append('\r')
                else -> sb.append(e)
            }
        }
        return sb.toString()
    }
}
