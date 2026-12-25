package com.garrietta.crescent.settings

import android.content.Context
import android.net.Uri
import android.provider.UserDictionary
import com.garrietta.crescent.core.Phrases
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.suggest.Language
import java.io.File
import java.util.zip.ZipInputStream

/** Words, shortcuts and phrases from elsewhere. Everything here reads files or other apps: call it off the main thread. */
object Imports {
    /** What a person is told when it is done. */
    class Outcome(val words: Int, val shortcuts: Int, val phrases: Int) {
        val nothing get() = words + shortcuts + phrases == 0
        override fun toString(): String {
            fun n(c: Int, one: String) = if (c == 1) "1 $one" else "$c ${one}s"
            return listOfNotNull(
                if (words > 0) n(words, "word") else null,
                if (shortcuts > 0) n(shortcuts, "shortcut") else null,
                if (phrases > 0) n(phrases, "phrase") else null,
            ).joinToString(", ")
        }
    }

    /** Gboard's exported PersonalDictionary.zip, or the dictionary.txt inside it. */
    fun gboard(context: Context, prefs: Prefs, uri: Uri): Outcome {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
        val zip = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        val text = if (!zip) bytes.toString(Charsets.UTF_8) else {
            val sb = StringBuilder()
            ZipInputStream(bytes.inputStream()).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    if (!e.isDirectory && e.name.endsWith(".txt")) sb.append(z.readBytes().toString(Charsets.UTF_8)).append('\n')
                    e = z.nextEntry
                }
            }
            sb.toString()
        }
        val got = Phrases.parseGboard(text)
        prefs.addPersonalWords(got.words)
        queue(context, got.shortcuts, got.phrases)
        return Outcome(got.words.size, got.shortcuts.size, got.phrases.size)
    }

    /** Android's own personal dictionary, which only the keyboard in use may read. */
    fun android(context: Context, prefs: Prefs): Outcome {
        val words = ArrayList<String>()
        val shortcuts = HashMap<String, String>()
        context.contentResolver.query(
            UserDictionary.Words.CONTENT_URI, arrayOf(UserDictionary.Words.WORD, UserDictionary.Words.SHORTCUT), null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val w = c.getString(0)?.trim() ?: continue
                if (w.isEmpty()) continue
                val short = c.getString(1)?.trim()
                if (!short.isNullOrEmpty()) shortcuts[short] = w else if (!w.contains(' ')) words.add(w)
            }
        }
        prefs.addPersonalWords(words)
        queue(context, shortcuts, emptyList())
        return Outcome(words.size, shortcuts.size, 0)
    }

    /** For the keyboard to take in the next time it opens. */
    private fun queue(context: Context, shortcuts: Map<String, String>, phrases: List<String>) {
        if (shortcuts.isEmpty() && phrases.isEmpty()) return
        fun flat(s: String) = s.replace('\t', ' ').replace('\n', ' ')
        val sb = StringBuilder()
        for ((k, v) in shortcuts) sb.append("S\t").append(flat(k)).append('\t').append(flat(v)).append('\n')
        for (p in phrases) sb.append("P\t").append(flat(p)).append('\n')
        synchronized(this) { File(context.filesDir, Language.PHRASES_IMPORT_FILE).appendText(sb.toString()) }
    }
}
