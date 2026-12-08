package com.garrietta.crescent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Clipboard history kept on the device: newest first, pinned items never expire. */
class ClipStore(context: Context) {
    data class Clip(val text: String, val time: Long, val pinned: Boolean)

    private val sp = context.applicationContext.getSharedPreferences("clips", Context.MODE_PRIVATE)

    fun all(): List<Clip> {
        val raw = sp.getString("items", null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            val out = ArrayList<Clip>()
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(Clip(o.getString("t"), o.optLong("at"), o.optBoolean("p")))
            }
            out.sortedWith(compareByDescending<Clip> { it.pinned }.thenByDescending { it.time })
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun save(list: List<Clip>) {
        val a = JSONArray()
        for (c in list) a.put(JSONObject().put("t", c.text).put("at", c.time).put("p", c.pinned))
        sp.edit().putString("items", a.toString()).apply()
    }

    fun add(text: String) {
        val t = text.take(5000)
        if (t.isBlank()) return
        val list = all().toMutableList()
        val existing = list.firstOrNull { it.text == t }
        list.removeAll { it.text == t }
        list.add(0, Clip(t, System.currentTimeMillis(), existing?.pinned ?: false))
        val pinned = list.filter { it.pinned }
        val rest = list.filter { !it.pinned }.sortedByDescending { it.time }.take(MAX_UNPINNED)
        save(pinned + rest)
    }

    fun togglePin(text: String) {
        save(all().map { if (it.text == text) it.copy(pinned = !it.pinned) else it })
    }

    fun remove(text: String) {
        save(all().filter { it.text != text })
    }

    fun clearUnpinned() {
        save(all().filter { it.pinned })
    }

    companion object {
        const val MAX_UNPINNED = 40
    }
}
