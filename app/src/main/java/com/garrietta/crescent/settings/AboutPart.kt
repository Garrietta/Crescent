package com.garrietta.crescent.settings

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import com.garrietta.crescent.CrashLog
import com.garrietta.crescent.TypingLog
import com.garrietta.crescent.UpdateCheck
import com.garrietta.crescent.Updater
import java.io.IOException

/** Whether Android has Crescent switched on, and in use. */
object Standing {
    fun enabled(c: Context): Boolean = try {
        c.getSystemService(InputMethodManager::class.java)?.enabledInputMethodList?.any { it.packageName == c.packageName } == true
    } catch (_: Exception) {
        false
    }

    fun chosen(c: Context): Boolean = try {
        Settings.Secure.getString(c.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith(c.packageName + "/") == true
    } catch (_: Exception) {
        false
    }

    fun mic(c: Context): Boolean = c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun enable(h: Host) { h.start(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
    fun choose(a: Activity) { a.getSystemService(InputMethodManager::class.java)?.showInputMethodPicker() }
}

internal fun aboutPart(h: Host): List<Group> {
    val p = h.prefs
    return listOf(
        Group("Updates",
            Item("Updates", "new version build install download") { k -> UpdateBox(k, h) },
            Item("Look for updates by itself", "automatic check") { k ->
                k.toggle("Look for updates by itself", "Twice a day, on GitHub. The keyboard mentions a new build once", { p.autoUpdateCheck }) { p.autoUpdateCheck = it }
            },
        ),
        Group("Being your keyboard",
            Item("Turned on in Android", "enable activate input method") { k ->
                val on = Standing.enabled(h.activity)
                k.action("Turned on in Android", if (on) "Yes" else "Not yet", if (on) "Open" else "Turn on") { Standing.enable(h) }
            },
            Item("Your keyboard now", "default select switch gboard samsung") { k ->
                val on = Standing.chosen(h.activity)
                k.action("Your keyboard now", if (on) "Crescent" else "Another one", if (on) "Switch" else "Choose") { Standing.choose(h.activity) }
            },
            Item("Try it here", "test type field") { k ->
                k.field("Try it here", "Type something", "", Kit.Entry.SEVERAL) {}
            },
        ),
        Group("If something is wrong",
            Item("Crash reports", "bug error log share") { k -> crashes(k, h) },
            Item("Export my typing log", "share download review tests json") { k ->
                k.action("Export my typing log", "Your measurements, layouts and typing tests, tap by tap. Never your keys or anything you typed elsewhere", "Export") {
                    h.later({ TypingLog.save(h.activity, p) ?: throw IOException() }) { r ->
                        r.onSuccess { uri -> h.say("Saved in Downloads/Crescent", "Share") { try { TypingLog.share(h.activity, uri) } catch (_: Exception) {} } }
                        r.onFailure { h.say("The log couldn't be written") }
                    }
                }
            },
        ),
        Group("Made with",
            Item("Made with", "licences licenses credits open source") { k ->
                Kit.Line(k, "Atkinson Hyperlegible Next", "By the Braille Institute, under the SIL Open Font License. The word list comes from wordfreq (CC BY-SA 4.0), next words from Google Books Ngram lists by orgtre (CC BY 3.0), emoji names from GitHub's gemoji (MIT)")
            },
        ),
    )
}

private fun crashes(k: Kit, h: Host): View {
    val box = k.column()
    val line = Kit.Line(k, "Crash reports", "")
    val row = LinearLayout(k.context).apply { visibility = View.GONE }
    row.addView(k.button("Clear") { CrashLog.clear(h.activity); h.refresh() }, LinearLayout.LayoutParams(0, -2, 1f))
    row.addView(k.button("Share") {
        h.later({ CrashLog.read(h.activity) }) { r ->
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Crescent crash report").putExtra(Intent.EXTRA_TEXT, r.getOrDefault(""))
            h.start(Intent.createChooser(send, "Share crash report"))
        }
    }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = k.dp(10) })
    box.addView(line)
    box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = k.dp(12) })
    h.follow { h.later({ CrashLog.read(h.activity) }) { r ->
        val log = r.getOrDefault("")
        val n = log.lineSequence().count { it.startsWith("===") }
        val when_ = log.lineSequence().firstOrNull { it.startsWith("When: ") }?.removePrefix("When: ")
        val cause = log.lineSequence().drop(1).firstOrNull { it.contains("Exception") || it.contains("Error") }?.trim()?.take(140)
        line.say(if (n == 0) "None" else "$n, the latest on $when_" + (cause?.let { "\n$it" } ?: ""))
        row.visibility = if (n == 0) View.GONE else View.VISIBLE
    } }
    return box
}

/** Looks for a newer build, says what is new in it, downloads it, checks it, and hands it to Android to install. */
@SuppressLint("ViewConstructor")
class UpdateBox(private val k: Kit, private val h: Host) : LinearLayout(k.context) {
    private val p = h.prefs
    private val installed = Updater.installedBuild(h.activity)
    private val state = k.note("")
    private val news = k.text("", 16f)
    private val meter = k.meter()
    private val act = k.button("Check now") { press() }
    private var busy = false

    init {
        orientation = VERTICAL
        setPadding(0, k.dp(8), 0, k.dp(12))
        addView(k.text("You have build $installed"))
        addView(state, LayoutParams(-1, -2).apply { topMargin = k.dp(2) })
        addView(news.apply { visibility = View.GONE }, LayoutParams(-1, -2).apply { topMargin = k.dp(10) })
        addView(meter.apply { visibility = View.GONE }, LayoutParams(-1, -2).apply { topMargin = k.dp(6) })
        addView(act, LayoutParams(-1, -2).apply { topMargin = k.dp(12) })
        h.follow { if (p.updateStatus.isNotBlank() && !busy) state.text = p.updateStatus; paint() }
        // a quiet look when the page opens, if the last one was a while ago
        if (fresh == null && p.autoUpdateCheck && System.currentTimeMillis() - p.updateLastCheck > HOUR) check()
        else if (fresh == null && p.updateAvailableBuild > installed) state.text = "Build ${p.updateAvailableBuild} is out"
        paint()
    }

    private fun newer() = fresh?.takeIf { UpdateCheck.isNewer(it.build, installed) }

    private fun paint() {
        val r = newer()
        act.isEnabled = !busy
        act.alpha = if (busy) 0.6f else 1f
        if (busy) return
        act.text = when {
            r == null -> "Check now"
            !Updater.canInstall(h.activity) -> "Let Crescent install updates"
            else -> "Install build ${r.build}"
        }
        val said = r?.let { UpdateCheck.whatsNew(it.notes) } ?: ""
        news.text = said
        news.visibility = if (said.isBlank()) View.GONE else View.VISIBLE
        if (r != null && p.updateStatus.isBlank()) state.text = "Build ${r.build} is out"
    }

    private fun press() { if (newer() != null) install() else check() }

    fun check() {
        if (busy) return
        busy = true
        act.text = "Checking…"
        p.updateStatus = ""
        paint()
        h.later({ Updater.fetchLatest() }) { r ->
            busy = false
            p.updateLastCheck = System.currentTimeMillis()
            r.onSuccess {
                fresh = it
                if (UpdateCheck.isNewer(it.build, installed)) p.updateAvailableBuild = it.build
                state.text = if (newer() != null) "Build ${it.build} is out" else "That is the newest"
            }
            r.onFailure {
                val away = it is java.net.UnknownHostException || it is java.net.ConnectException || it is java.net.SocketTimeoutException
                state.text = "Couldn't look for a newer one: " + if (away) "GitHub can't be reached just now" else it.message ?: "no connection"
            }
            paint()
        }
    }

    private fun install() {
        val r = newer() ?: return
        if (!Updater.canInstall(h.activity)) {
            state.text = "Switch on “Allow from this source”, then come back and press install"
            h.start(Updater.allowInstallIntent(h.activity))
            return
        }
        busy = true
        p.updateStatus = ""
        act.text = "Downloading…"
        meter.part = 0f
        meter.visibility = View.VISIBLE
        paint()
        val a = h.activity
        h.later({
            val apk = Updater.download(a, r, { n -> a.runOnUiThread { meter.part = n / 100f } }, { a.isDestroyed })
            Updater.verify(a, apk)?.let { throw IOException(it) }
            a.runOnUiThread { state.text = "Android asks you to confirm. Crescent restarts once it is in" }
            Updater.install(a, apk)
        }) { out ->
            busy = false
            meter.visibility = View.GONE
            out.onFailure { state.text = "The update didn't work: " + (it.message ?: "unknown error") }
            paint()
        }
    }

    private companion object {
        const val HOUR = 60 * 60 * 1000L
        /** The newest release seen since the app started. */
        var fresh: Updater.Release? = null
    }
}
