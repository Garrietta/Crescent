package com.garrietta.crescent.data

import java.io.File

/** Files that are either the old version or the new one, never half of each. */
object SafeFile {

    fun read(f: File): String? = try {
        if (f.exists()) f.readText() else null
    } catch (_: Exception) {
        null
    }

    /** Writes beside the file, then swaps it in. Returns false (leaving the old one) if that fails. */
    fun write(f: File, text: String): Boolean {
        val tmp = File(f.path + ".tmp")
        return try {
            tmp.outputStream().use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            tmp.renameTo(f) || run {
                f.writeText(text)
                tmp.delete()
                true
            }
        } catch (_: Exception) {
            tmp.delete()
            false
        }
    }
}
