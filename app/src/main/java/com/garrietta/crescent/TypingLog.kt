package com.garrietta.crescent

import com.garrietta.crescent.data.Prefs
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import com.garrietta.crescent.layout.LayoutStore
import com.garrietta.crescent.layout.Posture
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The typing log: everything Crescent has learned about how you type, as one JSON file to look
 * at or hand to someone reviewing the fit (Garrett, Dec 14: "if there's a log of my typing,
 * especially the typing tests ... it would be nice to have it reviewed").
 *
 * Per screen: the thumb profiles (and the ones from setup), each keyboard mode's layout, learned
 * aim per key, fitted shapes, behaviour counts, the reach adjustments, and every kept typing test
 * tap by tap (the phrases are the test's own). Plus the layout settings. Never included: API
 * keys, anything typed outside the typing test, swipe memory.
 */
object TypingLog {

    fun build(context: Context, prefs: Prefs): JSONObject {
        val store = LayoutStore(context)
        val o = JSONObject()
        o.put("format", "crescent-typing-log/1")
        o.put("exportedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
        try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            o.put("app", "${pi.versionName} (${pi.longVersionCode})")
        } catch (_: Exception) {
        }
        o.put("device", "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        o.put("currentScreen", try { Posture.current(context).id } catch (_: Exception) { "" })
        o.put("settings", JSONObject().apply {
            put("keyScale", prefs.keyScale.toDouble())
            put("keyHeight", prefs.keyHeight.toDouble())
            put("keyWidth", prefs.keyWidth.toDouble())
            put("sculpt", prefs.sculpt.toDouble())
            put("evenKeys", prefs.evenKeys)
            put("learning", prefs.learning)
            put("freeze", prefs.freeze)
            put("tileKeys", prefs.tileKeys)
            put("backdrop", prefs.backdrop)
            put("theme", prefs.theme)
        })
        val screens = JSONObject()
        for (p in Posture.ALL) {
            val s = JSONObject()
            s.put("label", p.label)
            s.put("split", JSONArray().apply { prefs.splitRowsFor(p.id).forEach { put(it) } })
            s.put("splitShared", JSONArray().apply { prefs.splitSharedFor(p.id).forEach { put(it) } })
            val mode = prefs.modeFor(p.id, if (p.cover) "FULL" else "SPLIT")
            s.put("keyScale", prefs.keyScaleFor(p.id).toDouble())
            s.put("keyHeight", prefs.keyHeightFor(p.id).toDouble())
            s.put("keyWidth", prefs.keyWidthFor(p.id).toDouble())
            s.put("reserveMm", store.savedReserve(p.id, mode, null) ?: prefs.reserveMm(p.id).toDouble())
            s.put("fit", store.load(p.id))
            s.put("tests", store.testsJson(p.id))
            screens.put(p.id, s)
        }
        o.put("screens", screens)
        o.put("crashLog", CrashLog.read(context))
        return o
    }

    /** Writes the log to Downloads/Crescent and returns its address (null if it could not be written). */
    fun save(context: Context, prefs: Prefs): Uri? {
        val name = "crescent-typing-log-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".json"
        val bytes = build(context, prefs).toString(1).toByteArray()
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Crescent")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IllegalStateException("no stream")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (_: Exception) {
            try { resolver.delete(uri, null, null) } catch (_: Exception) {}
            null
        }
    }

    /** Opens the share sheet for a saved log. */
    fun share(activity: Activity, uri: Uri) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Crescent typing log")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(Intent.createChooser(send, "Share typing log"))
    }
}
