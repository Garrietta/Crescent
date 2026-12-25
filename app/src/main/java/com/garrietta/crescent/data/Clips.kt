package com.garrietta.crescent.data

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** One thing that was copied. [image] is set for pictures (which are only kept while the phone keeps them). */
data class Clip(val text: String, val time: Long, val pinned: Boolean, val image: Uri? = null, val mime: String? = null)

/**
 * Clipboard history, on the phone only: pinned first, then newest. Held in memory and written
 * behind, so opening the panel or copying something never parses or waits on storage.
 *
 * Stored in preferences file "clips" under "items", as [{"t": text, "at": time, "p": pinned}],
 * the format it always had.
 */
class Clips private constructor(context: Context, private val prefs: Prefs) {
    private val sp = context.applicationContext.getSharedPreferences("clips", Context.MODE_PRIVATE)
    private var items: List<Clip>? = null

    /** The last copied picture; not stored, its address stops working when the next thing is copied. */
    var picture: Clip? = null; private set

    @Synchronized
    fun all(now: Long = System.currentTimeMillis()): List<Clip> {
        val list = items ?: parse(sp.getString("items", null)).also { items = it }
        val keep = expire(list, prefs.clipKeepMinutes, now)
        if (keep.size != list.size) store(keep)
        return keep
    }

    @Synchronized
    fun add(text: String, now: Long = System.currentTimeMillis()) {
        val t = text.take(MAX_CHARS)
        if (t.isBlank()) return
        store(withAdded(all(now), t, now))
    }

    @Synchronized fun togglePin(text: String) = store(sort(all().map { if (it.text == text) it.copy(pinned = !it.pinned) else it }))
    @Synchronized fun remove(text: String) = store(all().filter { it.text != text })
    @Synchronized fun clearUnpinned() { store(all().filter { it.pinned }); picture = null }

    fun setPicture(uri: Uri?, mime: String?, now: Long = System.currentTimeMillis()) {
        picture = if (uri == null) null else Clip("", now, false, uri, mime)
    }

    private fun store(list: List<Clip>) {
        items = list
        val a = JSONArray()
        for (c in list) a.put(JSONObject().put("t", c.text).put("at", c.time).put("p", c.pinned))
        sp.edit().putString("items", a.toString()).apply()
    }

    @Synchronized fun clearAll() { store(emptyList()); picture = null }

    companion object {
        @Volatile private var one: Clips? = null

        /** The keyboard and the app share one, so clearing it in one place clears it in the other. */
        fun of(context: Context, prefs: Prefs): Clips = one ?: synchronized(this) { one ?: Clips(context, prefs).also { one = it } }

        const val MAX_UNPINNED = 40
        const val MAX_CHARS = 5000

        fun sort(l: List<Clip>): List<Clip> = l.sortedWith(compareByDescending<Clip> { it.pinned }.thenByDescending { it.time })

        /** [list] with [text] copied again or for the first time; only the newest unpinned ones are kept. */
        fun withAdded(list: List<Clip>, text: String, now: Long): List<Clip> {
            val was = list.firstOrNull { it.text == text }
            val rest = list.filter { it.text != text } + Clip(text, now, was?.pinned ?: false)
            val (pinned, loose) = rest.partition { it.pinned }
            return sort(pinned) + loose.sortedByDescending { it.time }.take(MAX_UNPINNED)
        }

        fun expire(list: List<Clip>, keepMinutes: Int, now: Long): List<Clip> =
            if (keepMinutes <= 0) list else list.filter { it.pinned || now - it.time < keepMinutes * 60_000L }

        private fun parse(raw: String?): List<Clip> = try {
            val a = JSONArray(raw ?: "[]")
            sort((0 until a.length()).map { i -> a.getJSONObject(i).let { Clip(it.getString("t"), it.optLong("at"), it.optBoolean("p")) } })
        } catch (_: Exception) {
            emptyList()
        }

        /** Password managers mark what they copy; it is never kept, and shown only as dots. */
        fun isSensitive(clip: ClipData): Boolean =
            clip.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
    }
}
