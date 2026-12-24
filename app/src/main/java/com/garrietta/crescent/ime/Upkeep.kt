package com.garrietta.crescent.ime

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.garrietta.crescent.AiTuner
import com.garrietta.crescent.UpdateCheck
import com.garrietta.crescent.Updater
import com.garrietta.crescent.core.TuneAdvisor
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.layout.LayoutEngine
import com.garrietta.crescent.layout.Placed
import java.util.concurrent.Executors

/** Network work that happens between typing sessions: the AI layout review and looking for a new build. */
class Upkeep(private val context: Context, private val prefs: Prefs) {
    private val main = Handler(Looper.getMainLooper())
    private val net = Executors.newSingleThreadExecutor()

    /** A review that came back while the keyboard was showing, with the layout it looked at. */
    private var waiting: Pair<TuneAdvisor.Advice, Array<Placed>>? = null

    /** Applies a review that came back while typing; returns how many keys it moved. */
    fun applyWaiting(e: LayoutEngine): Int {
        val a = waiting ?: return 0
        waiting = null
        return if (a.second !== e.layout) 0 else try { e.applyAdvice(a.first.moves) } catch (_: Exception) { 0 }
    }

    /** Runs the automatic review when it is switched on, a key is set, and it is due. */
    fun review(engine: () -> LayoutEngine?, showing: () -> Boolean, moved: (Int) -> Unit) {
        val e = engine() ?: return
        if (!prefs.aiTuneAuto || prefs.freeze || !prefs.learning || AiTuner.provider(prefs) == null || e.layout.isEmpty()) return
        val now = System.currentTimeMillis()
        if (now - prefs.aiLastRun < AiTuner.AUTO_EVERY_MS || now - prefs.aiLastAttempt < AiTuner.RETRY_MS) return
        val key = e.posture.id + "_" + e.mode.name
        val taps = e.model.totalTaps
        if (taps - prefs.aiTapsAt(key) < AiTuner.AUTO_MIN_TAPS) return
        val snap = e.reviewSnapshot()
        val at = e.layout
        prefs.aiLastAttempt = now
        net.execute {
            val advice = try {
                AiTuner.review(prefs, snap)
            } catch (x: Exception) {
                main.post { prefs.aiLastResult = "Automatic review failed: " + (x.message ?: "error") }
                return@execute
            }
            main.post {
                prefs.aiLastRun = System.currentTimeMillis()
                prefs.setAiTapsAt(key, taps)
                // size, shape, split and whole-half shifts wait in Settings for a tap
                if (advice.settings.isNotEmpty() || advice.splitRows != null || advice.shifts.isNotEmpty())
                    prefs.aiPendingSettings = AiTuner.encodeSettings(advice, e.posture.id)
                val whenText = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date())
                val summary = advice.summary.ifBlank { "no changes needed" }
                prefs.aiLastResult = "Automatic review ($whenText): $summary"
                val cur = engine()
                when {
                    advice.moves.isEmpty() -> {}
                    cur == null || cur.layout !== at -> prefs.aiLastResult = "Automatic review ($whenText): the layout changed meanwhile, nothing applied"
                    showing() -> waiting = Pair(advice, at) // never move keys under the thumbs
                    else -> {
                        val n = try { cur.applyAdvice(advice.moves) } catch (_: Exception) { 0 }
                        if (n > 0) {
                            prefs.aiLastResult = "Automatic review ($whenText): $summary ($n keys moved)"
                            moved(n)
                        }
                    }
                }
            }
        }
    }

    /** Looks for a newer build on GitHub now and then (Settings can switch it off). */
    fun checkForUpdate() {
        if (!prefs.autoUpdateCheck) return
        val now = System.currentTimeMillis()
        if (now - prefs.updateLastCheck < Updater.CHECK_EVERY_MS) return
        prefs.updateLastCheck = now
        net.execute {
            try {
                val r = Updater.fetchLatest()
                if (UpdateCheck.isNewer(r.build, Updater.installedBuild(context))) prefs.updateAvailableBuild = r.build
            } catch (_: Exception) {
                // no network is not news
            }
        }
    }

    /** A newer build the person hasn't been told about yet; telling them once is enough. */
    fun updateToMention(): Int? {
        val b = prefs.updateAvailableBuild
        if (!prefs.autoUpdateCheck || b <= prefs.updateNotifiedBuild || !UpdateCheck.isNewer(b, Updater.installedBuild(context))) return null
        prefs.updateNotifiedBuild = b
        return b
    }

    fun close() = net.shutdownNow()
}
