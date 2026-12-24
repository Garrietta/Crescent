package com.garrietta.crescent.ime

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import com.garrietta.crescent.data.Clip
import com.garrietta.crescent.data.Clips
import com.garrietta.crescent.data.Prefs
import java.io.File
import java.util.concurrent.Executors

/**
 * Notices what is copied, offers it for a minute, and keeps it in the history. What a password
 * manager marks as sensitive is only ever offered as dots, and never kept.
 */
class ClipWatch(private val context: Context, private val prefs: Prefs, val clips: Clips, private val changed: () -> Unit) {

    class Fresh(val text: String, val sensitive: Boolean, val picture: Clip?, val at: Long)

    private val manager = context.getSystemService(ClipboardManager::class.java)
    private var fresh: Fresh? = null
    private val copier = Executors.newSingleThreadExecutor()
    private val listener = ClipboardManager.OnPrimaryClipChangedListener { read() }

    fun start() { manager?.addPrimaryClipChangedListener(listener) }
    fun stop() {
        manager?.removePrimaryClipChangedListener(listener)
        copier.shutdown()
    }

    /** What was copied in the last minute, if it hasn't been used. */
    fun current(now: Long = System.currentTimeMillis()): Fresh? = fresh?.takeIf { now - it.at < FRESH_MS }

    fun used() { fresh = null }

    private fun read() {
        try {
            val c = manager?.primaryClip ?: return
            if (c.itemCount == 0) return
            val sensitive = Clips.isSensitive(c)
            val item = c.getItemAt(0)
            val mime = c.description?.let { d -> (0 until d.mimeTypeCount).map { d.getMimeType(it) }.firstOrNull { it.startsWith("image/") } }
            val now = System.currentTimeMillis()
            if (mime != null && item.uri != null) {
                if (!prefs.clipboardHistory) return
                clips.setPicture(item.uri, mime, now)
                fresh = Fresh("Picture", false, clips.picture, now)
            } else {
                val text = item.coerceToText(context)?.toString() ?: return
                if (text.isBlank()) return
                if (!prefs.clipboardHistory && !sensitive) return
                fresh = Fresh(text, sensitive && prefs.hideSensitive, null, now)
                if (!sensitive) clips.add(text, now)
            }
            changed()
        } catch (_: Exception) {
            // the clipboard can be refused at any time; nothing copied is lost by not noticing
        }
    }

    /** What is on the clipboard this moment, for Paste. */
    fun now(): CharSequence? = try {
        manager?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)
    } catch (_: Exception) {
        null
    }

    /**
     * Gives a copied picture to the app. The clipboard's own address can't be passed on, so the
     * picture is copied into our cache and offered from there (PictureProvider).
     */
    fun paste(picture: Clip, accepts: Array<String>, ic: () -> InputConnection?, done: (Boolean) -> Unit) {
        val uri = picture.image ?: return done(false)
        val mime = picture.mime ?: "image/png"
        if (accepts.none { ClipDescription.compareMimeTypes(mime, it) }) return done(false)
        copier.execute {
            val ok = try {
                val dir = File(context.cacheDir, PictureProvider.DIR).apply { mkdirs() }
                dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() }
                val f = File(dir, "clip-" + System.currentTimeMillis() + "." + mime.substringAfter('/').take(5))
                context.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
                val ours = Uri.Builder().scheme("content").authority(context.packageName + PictureProvider.AUTHORITY).appendPath(f.name).build()
                val info = InputContentInfo(ours, ClipDescription("Picture", arrayOf(mime)))
                context.mainExecutor.execute { done(ic()?.commitContent(info, InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null) == true) }
                true
            } catch (_: Exception) {
                false
            }
            if (!ok) context.mainExecutor.execute { done(false) }
        }
    }

    private companion object {
        const val FRESH_MS = 60_000L
    }
}
