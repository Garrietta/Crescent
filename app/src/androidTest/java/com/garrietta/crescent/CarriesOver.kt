package com.garrietta.crescent

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.garrietta.crescent.core.Even
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.layout.DisplayMm
import com.garrietta.crescent.layout.LayoutEngine
import com.garrietta.crescent.layout.LayoutRepository
import com.garrietta.crescent.layout.LayoutStore
import com.garrietta.crescent.layout.Mode
import com.garrietta.crescent.layout.Posture
import com.garrietta.crescent.layout.Screen
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Two files written by build 45 itself, after a thousand taps on each layout: opened here, every
 * key has to be where it was with everything learned about it, and saved again they have to be
 * what build 45 would still recognise. Drawn to the standard instead, they lose nothing either, and
 * switching that off gives every key its place back.
 */
@RunWith(AndroidJUnit4::class)
class CarriesOver {
    private val inst = InstrumentationRegistry.getInstrumentation()

    /** The app, with files and settings of the test's own. */
    private class Elsewhere(base: Context, private val dir: File) : ContextWrapper(base) {
        override fun getFilesDir(): File = dir
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("carries_$name", mode)
    }

    @Test fun whatBuild45SavedOpensAsItWas() {
        val d = Driver()
        val perMm = 420 / 25.4f
        for (cover in listOf(true, false)) {
            val posture = Posture(cover, !cover)
            val text = inst.context.assets.open("build45_ergo_${posture.id}.json").bufferedReader().readText()
            val display = if (cover) DisplayMm(1248, 1972, perMm, perMm) else DisplayMm(2392, 1804, perMm, perMm)
            val home = LayoutEngine.defaultMode(display)
            for (nav in listOf(126, 0, 48, 63, 71, 95, 147)) {
                val dir = File(inst.targetContext.cacheDir, "carries").apply { deleteRecursively(); mkdirs() }
                val ctx = Elsewhere(inst.targetContext, dir)
                ctx.getSharedPreferences("crescent", Context.MODE_PRIVATE).edit().clear().commit()
                val was = JSONObject(text)
                val modes = was.getJSONObject("modes")
                for (m in modes.keys()) {
                    // the signature build 45 gives it above a navigation bar of this height
                    val room = (nav / perMm * (if (m == Mode.SPLIT.name) 2 else 1) + 1.5f).toDouble()
                    val f = modes.getJSONObject(m).getString("sig").split("|").toMutableList()
                    f[4] = String.format(Locale.US, "%.1f", room)
                    f[5] = String.format(Locale.US, "%.1f", room + LayoutEngine.areaMm(display))
                    modes.getJSONObject(m).put("sig", f.joinToString("|"))
                }
                File(dir, "ergo_${posture.id}.json").writeText(was.toString())
                val prefs = Prefs(ctx)
                prefs.evenKeys = false
                val screen = Screen(posture, display, display.widthPx, 0, nav, 420 / 160f)
                for (m in listOf(home, Mode.ONE_RIGHT)) {
                    val label = "${posture.id} $m above $nav px"
                    val stored = modes.getJSONObject(m.name)
                    val e = LayoutRepository.engine(ctx, prefs, screen, m)
                    val before = LayoutStore.placedFromJson(stored.getJSONArray("cur"))!!.associateBy { it.slot }
                    val off = e.layout.maxOf { q -> before[q.slot]?.let { hypot(it.x - q.x, it.y - q.y) } ?: 99.0 }
                    d.check("$label: every key is where it was", e.layout.size == before.size && off < 0.3) { "one is %.2f mm away".format(off) }
                    d.same("$label: what it learned about each key is there", stored.getJSONObject("stats").length(), e.model.stats.size)
                    d.same("$label: its history is there", stored.getInt("tunes") to true, e.tunes to e.canUndo)
                    e.save()
                    d.same("$label: build 45 would still recognise it", stored.getString("sig"), LayoutStore(ctx).load(posture.id).getJSONObject("modes").getJSONObject(m.name).getString("sig"))
                }
                // a navigation bar that comes and goes: above a taller one the keys are held higher, and then come back
                val e0 = LayoutRepository.engine(ctx, prefs, screen, home)
                val at = e0.layout.associate { it.slot to it.y }
                var held = 0.0
                for (bar in listOf(420, 0, nav, 300, nav)) {
                    val e = LayoutRepository.engine(ctx, prefs, screen.copy(navPx = bar), home)
                    held = maxOf(held, e.layout[0].y - at.getValue(e.layout[0].slot))
                    d.check("${posture.id} above $nav px, then $bar: the keys clear the bar", e.params.yMin >= bar / perMm)
                    e.save()
                }
                val e1 = LayoutRepository.engine(ctx, prefs, screen, home)
                d.check("${posture.id} above $nav px: the keys were held higher and came back", held > 5 && e1.layout.all { abs(it.y - at.getValue(it.slot)) < 1e-6 }) { "held %.2f mm".format(held) }
                d.same("${posture.id} above $nav px: and nothing was forgotten", e0.model.stats.size, e1.model.stats.size)
                d.same("${posture.id}: there is a way back to before the update", "the update", LayoutStore(ctx).undoable(posture.id)?.first)

                for (m in listOf(home, Mode.ONE_RIGHT)) {
                    val label = "${posture.id} $m above $nav px, even"
                    prefs.evenKeys = false
                    val own = LayoutRepository.engine(ctx, prefs, screen, m)
                    prefs.evenKeys = true
                    val e = LayoutRepository.engine(ctx, prefs, screen, m)
                    d.check("$label: it is", e.even && Even.of(e.layout, m, e.params) === e.layout)
                    d.same("$label: what it learned about each key is there", own.model.stats.size, e.model.stats.size)
                    d.same("$label: its history is there", own.tunes, e.tunes)
                    e.save()
                    d.same("$label: build 45 would still recognise it", modes.getJSONObject(m.name).getString("sig"), LayoutStore(ctx).load(posture.id).getJSONObject("modes").getJSONObject(m.name).getString("sig"))
                    val again = LayoutRepository.engine(ctx, prefs, screen, m)
                    d.check("$label: opened again it stays", again.layout.indices.all { hypot(again.layout[it].x - e.layout[it].x, again.layout[it].y - e.layout[it].y) < 1e-6 })
                    prefs.evenKeys = false
                    val back = LayoutRepository.engine(ctx, prefs, screen, m)
                    val far = own.layout.indices.maxOf { hypot(back.layout[it].x - own.layout[it].x, back.layout[it].y - own.layout[it].y) }
                    d.check("$label: switched off, every key is where it was", far < 0.05) { "one is %.2f mm away".format(far) }
                }
                dir.deleteRecursively()
            }
        }
        d.finish()
    }
}
