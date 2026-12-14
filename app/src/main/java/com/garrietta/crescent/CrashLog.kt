package com.garrietta.crescent

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Crash reports, kept on the phone so a crash can be diagnosed without a computer (Garrett,
 * Dec 14: the keyboard crashed when switching layouts, with no way to see why).
 *
 * Two kinds of entry, newest first in one small file:
 *  - a crash the app could not survive (from the process-wide uncaught-exception handler,
 *    written before Android ends the process);
 *  - a failure Crescent caught and recovered from (for example a layout that failed to open,
 *    after which the keyboard went back to the one that worked).
 * Each has the time, the app build, the device, the last few things the keyboard did, and the
 * full stack trace. Settings shows and shares it; the typing log export includes it. Never text
 * that was typed.
 */
object CrashLog {
    private const val FILE = "crash_log.txt"
    /** The file is trimmed to about this many characters (several reports). */
    private const val MAX_CHARS = 60_000
    private const val CRUMBS = 25

    private val crumbs = ArrayDeque<String>()
    @Volatile private var installed = false
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    /** Catches crashes anywhere in the app's process (keyboard, Settings, typing test). Idempotent. */
    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                write(app, "CRASH - Crescent stopped (thread ${thread.name})", e)
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** Remembers what the keyboard just did (no typed text), for the next report. */
    fun note(what: String) {
        synchronized(crumbs) {
            crumbs.addLast(SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date()) + "  " + what)
            while (crumbs.size > CRUMBS) crumbs.removeFirst()
        }
    }

    /** A failure Crescent caught and recovered from. */
    fun record(context: Context, what: String, e: Throwable) {
        try {
            write(context.applicationContext, "RECOVERED - $what", e)
        } catch (_: Throwable) {
        }
    }

    fun read(context: Context): String = try {
        val f = File(context.applicationContext.filesDir, FILE)
        if (f.exists()) f.readText() else ""
    } catch (_: Throwable) {
        ""
    }

    fun clear(context: Context) {
        try {
            File(context.applicationContext.filesDir, FILE).delete()
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    private fun write(context: Context, title: String, e: Throwable) {
        val sb = StringBuilder()
        sb.append("=== ").append(title).append(" ===\n")
        sb.append("When: ").append(stamp.format(Date())).append('\n')
        try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            sb.append("App: ").append(pi.versionName).append(" (").append(pi.longVersionCode).append(")\n")
        } catch (_: Throwable) {
        }
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append(", Android ").append(Build.VERSION.RELEASE).append('\n')
        val recent = synchronized(crumbs) { crumbs.toList() }
        if (recent.isNotEmpty()) {
            sb.append("Just before:\n")
            for (c in recent) sb.append("  ").append(c).append('\n')
        }
        sb.append(e.stackTraceToString()).append('\n')
        val f = File(context.filesDir, FILE)
        val old = if (f.exists()) f.readText() else ""
        var all = sb.toString() + old
        if (all.length > MAX_CHARS) all = all.substring(0, MAX_CHARS) + "\n[older reports trimmed]\n"
        f.writeText(all)
    }
}
