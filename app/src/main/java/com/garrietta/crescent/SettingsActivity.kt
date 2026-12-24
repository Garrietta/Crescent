package com.garrietta.crescent

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.garrietta.crescent.design.Hue
import com.garrietta.crescent.design.Motion
import com.garrietta.crescent.design.Space
import com.garrietta.crescent.design.Type
import com.garrietta.crescent.layout.LayoutEngine
import com.garrietta.crescent.layout.LayoutStore
import com.garrietta.crescent.panels.LayoutPanel
import com.garrietta.crescent.settings.Catalogue
import com.garrietta.crescent.settings.Columns
import com.garrietta.crescent.settings.Item
import com.garrietta.crescent.settings.Kit
import com.garrietta.crescent.settings.LiveKeyboard
import com.garrietta.crescent.settings.PageActivity
import com.garrietta.crescent.settings.Part
import com.garrietta.crescent.settings.Standing

/**
 * The app. Its map is the keyboard itself, at the bottom of the screen where it always is: touch
 * the part you want to change, and what can be changed about it opens above. Searching finds the
 * same controls by name.
 */
class SettingsActivity : PageActivity() {

    companion object {
        const val EXTRA_REQUEST_MIC = "request_mic"
        /** Opened from the keyboard's word about a new build. */
        const val EXTRA_SHOW_UPDATE = "show_update"
        private const val REQ_MIC = 7
        private const val REQ_FILE = 8
        private const val STATE_PART = "part"
        private const val STATE_FIND = "find"
        private const val STATE_SCROLL = "scroll"
    }

    private lateinit var bar: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var live: LiveKeyboard
    private var part: Part? = null
    /** What is being searched for; null when not searching. */
    private var query: String? = null
    private val items = HashMap<Item, View>()

    // ------------------------------------------------------------------ life

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        live = LiveKeyboard(this, prefs) { open(it) }
        part = state?.getString(STATE_PART)?.let { p -> Part.entries.firstOrNull { it.name == p } }
        query = state?.getString(STATE_FIND)
        frame()
        build(state?.getInt(STATE_SCROLL) ?: 0)
        live.show(false)
        if (state == null) arrived(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        arrived(intent)
    }

    private fun arrived(i: Intent?) {
        if (i?.getBooleanExtra(EXTRA_SHOW_UPDATE, false) == true) {
            prefs.updateLastCheck = 0 // look again as the page opens
            open(Part.ABOUT, "Updates")
        }
        if (i?.getBooleanExtra(EXTRA_REQUEST_MIC, false) == true) {
            open(Part.VOICE)
            askForMic()
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString(STATE_PART, part?.name)
        out.putString(STATE_FIND, query)
        out.putInt(STATE_SCROLL, scroll.scrollY)
    }

    private var seenVersion = -1

    override fun onResume() {
        super.onResume()
        // a typing test or a measurement may have changed the fit meanwhile
        if (seenVersion >= 0 && seenVersion != prefs.ergoVersion) live.refit()
        seenVersion = prefs.ergoVersion
        again()
    }

    override fun onPause() {
        seenVersion = prefs.ergoVersion
        super.onPause()
    }

    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        // back from the keyboard picker, which never pauses the page
        if (focused) again()
    }

    private var homeWas = ""

    /** What the first page reports may have changed while the app was away. */
    private fun again() {
        if (part != null || query != null) refresh() else if (homeWas != homeNow()) build(scroll.scrollY)
    }

    /** Folding, turning, or the phone going dark. */
    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        val y = scroll.scrollY
        live.close()
        live = LiveKeyboard(this, prefs) { open(it) }
        frame()
        build(y)
        live.show(false)
    }

    override fun onDestroy() {
        live.close()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ the frame: bar, page, keyboard

    private var typing = false

    private fun frame() {
        (live.parent as? ViewGroup)?.removeView(live)
        val root = freshRoot()
        val col = kit.column()
        bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }
        col.addView(bar, LinearLayout.LayoutParams(-1, kit.dp(56)))
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        col.addView(live, LinearLayout.LayoutParams(-1, -2))
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime = insets.getInsets(WindowInsets.Type.ime()).bottom
            col.setPadding(0, bars.top, 0, ime)
            bar.setPadding(kit.dp(if (part == null && query == null) Space.PAGE else 8f) + bars.left, 0, kit.dp(12) + bars.right, 0)
            // while something is being typed, the keyboard itself is there instead of its picture
            typing = ime > 0
            val gone = typing || part == Part.ABOUT
            live.visibility = if (gone) View.GONE else View.VISIBLE
            // with no keyboard under it, the page itself keeps clear of the navigation bar
            scroll.setPadding(bars.left, 0, bars.right, if (gone && !typing) bars.bottom else 0)
            insets
        }
        setContentView(root)
    }

    private fun build(at: Int = 0) {
        followers.clear()
        items.clear()
        bar.removeAllViews()
        scroll.removeAllViews()
        when {
            query != null -> buildFind()
            part != null -> buildPart(part!!)
            else -> buildHome()
        }
        val p = if (query != null) null else part
        live.focus(p, p == Part.WORDS || p == Part.VOICE || p == Part.PRIVACY)
        root.requestApplyInsets()
        takeBack(part != null || query != null)
        if (at > 0) scroll.post { scroll.scrollTo(0, at) }
        refresh()
    }

    private fun page(v: View) {
        val box = FrameLayout(this)
        box.setPadding(kit.dp(Space.PAGE), kit.dp(2), kit.dp(Space.PAGE), kit.dp(26))
        box.addView(v, FrameLayout.LayoutParams(-1, -2))
        scroll.addView(box, FrameLayout.LayoutParams(-1, -2))
    }

    override fun floor(): Int = root.height - (IntArray(2).also { scroll.getLocationInWindow(it) }[1] + scroll.height - scroll.paddingBottom)

    // ------------------------------------------------------------------ home

    private fun homeNow() = "${Standing.enabled(this)} ${Standing.chosen(this)} ${prefs.updateAvailableBuild} ${prefs.aiPendingSettings.isBlank()} ${prefs.ergoVersion} $measured"

    /** Whether this screen has been measured, once it has been looked up. */
    private var measured: Boolean? = null

    private fun buildHome() {
        homeWas = homeNow()
        val at = screen().posture.id
        later({ LayoutStore(this).isCalibrated(at) }) { r ->
            measured = r.getOrDefault(true)
            again()
        }
        bar.addView(heading("Crescent"), LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(kit.iconButton(R.drawable.ic_search, "Search settings") { find("") })
        val col = kit.column()
        nextStep()?.let { col.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.dp(18) }) }
        col.addView(kit.text("Touch the part you want to change", Type.TITLE, bold = true).apply { isAccessibilityHeading = true },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.dp(8) })
        val doors = Part.entries.map { p -> kit.door(p.title, state(p)) { open(p) } }
        // two columns of doors where there is room, each with its own hairlines
        val wide = kit.dp(640)
        val half = (doors.size + 1) / 2
        val roomy = resources.displayMetrics.widthPixels >= wide
        val grid = Columns(this, wide, kit.dp(44), 0)
        for (some in if (roomy) listOf(doors.take(half), doors.drop(half)) else listOf(doors)) grid.addView(kit.lines().apply { some.forEach { addView(it, LinearLayout.LayoutParams(-1, -2)) } })
        col.addView(grid)
        page(col)
    }

    /** The one thing worth doing next, if there is one. */
    private fun nextStep(): View? {
        fun step(title: String, why: String, verb: String, act: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = kit.shape(kit.pal.app2, 20f)
            setPadding(kit.dp(18), kit.dp(14), kit.dp(14), kit.dp(14))
            val words = kit.column()
            words.addView(kit.text(title, bold = true))
            words.addView(kit.note(why))
            addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = kit.dp(12) })
            addView(kit.button(verb, Kit.Look.GO) { act() })
        }
        if (!Standing.enabled(this)) return step("Turn on Crescent", "First of two steps. Android warns about every keyboard it didn't come with", "Turn on") { Standing.enable(this) }
        if (!Standing.chosen(this)) return step("Make it your keyboard", "Second of two steps", "Choose") { Standing.choose(this) }
        val build = prefs.updateAvailableBuild
        if (build > Updater.installedBuild(this)) return step("Build $build is out", "It installs over this one and keeps everything", "Update") { open(Part.ABOUT, "Updates") }
        if (prefs.aiPendingSettings.isNotBlank()) return step("The AI review has an idea", "It wants you to decide", "Look") { open(Part.FIT, "AI review") }
        if (measured == false) return step("Fit it to your thumbs", "Two sweeps with each thumb, about 30 seconds", "Start") { start(SetupActivity::class.java) }
        return null
    }

    /** What a door says about what is behind it. */
    private fun state(p: Part): String = when (p) {
        Part.WORDS -> if (prefs.autocorrect) "Typos fixed" else "No autocorrect"
        Part.KEYS -> {
            val light = when (prefs.theme) { "light" -> "Day"; "system" -> "Auto"; else -> if (prefs.oledBlack) "New moon" else "Night" }
            light + if (prefs.finish == "pebble") ", Pebble" else ", Moonstone"
        }
        Part.MOVES -> if (prefs.cursorSlide && prefs.deleteSlide) "Arc and slides" else "Arc"
        Part.VOICE -> when (prefs.dictEngine) { "gemini" -> "Gemini"; "whisper" -> "Whisper"; "gboard" -> "Gboard"; else -> "The phone" }
        Part.FIT -> screen().let { LayoutPanel.name(LayoutEngine.modeFor(prefs, it.posture, it.display)) + if (prefs.freeze) ", held still" else "" }
        Part.PRIVACY -> if (!prefs.clipboardHistory) "No clips kept" else when { prefs.clipKeepMinutes <= 0 -> "Clips kept"; prefs.clipKeepMinutes <= 360 -> "Clips for an hour"; else -> "Clips for a day" }
        Part.ABOUT -> "Build ${Updater.installedBuild(this)}"
    }

    // ------------------------------------------------------------------ a part

    private fun buildPart(p: Part) {
        bar.addView(kit.iconButton(R.drawable.ic_back, "Back") { back() })
        bar.addView(heading(p.title), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = kit.dp(6) })
        bar.addView(kit.iconButton(R.drawable.ic_search, "Search settings") { find("") })
        val cols = Columns(this, kit.dp(640), kit.dp(44), kit.dp(22))
        for (g in Catalogue.groups(p, this)) {
            val box = kit.column()
            if (g.title != null) box.addView(kit.heading(g.title), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.dp(2) })
            val lines = kit.lines()
            for (i in g.items) {
                val v = i.make(kit)
                items[i] = v
                lines.addView(v, LinearLayout.LayoutParams(-1, -2))
            }
            box.addView(lines)
            cols.addView(box)
        }
        page(cols)
    }

    override fun open(part: Part, item: String?) {
        val there = this.part == part && query == null
        this.part = part
        query = null
        hideKeyboard()
        if (!there) {
            build()
            scroll.getChildAt(0)?.let { arrive(it) }
        }
        if (item != null) scroll.post { point(item) }
    }

    /** Scrolls to a control and lets the light pass over it. */
    private fun point(name: String) {
        val v = items.entries.firstOrNull { it.key.title == name }?.value ?: return
        var y = 0
        var w: View? = v
        while (w != null && w !== scroll) {
            y += w.top
            w = w.parent as? View
        }
        scroll.smoothScrollTo(0, maxOf(0, y - kit.dp(40)))
        val was = v.foreground
        val glow = kit.shape(Hue.fade(kit.pal.live, 0.24f), 14f)
        v.foreground = glow
        if (Motion.on) android.animation.ObjectAnimator.ofInt(glow, "alpha", 255, 255, 0).apply {
            duration = 1400
            start()
        }
        v.postDelayed({ if (v.foreground === glow) v.foreground = was }, 1400)
    }

    // ------------------------------------------------------------------ search

    private fun find(q: String) {
        query = q
        build()
        bar.findViewWithTag<EditText>("find")?.let {
            it.requestFocus()
            it.post { getSystemService(InputMethodManager::class.java)?.showSoftInput(it, 0) }
        }
    }

    private fun buildFind() {
        val list = kit.lines()
        fun fill() {
            list.removeAllViews()
            val q = query ?: return
            val hits = Catalogue.find(q, this)
            for (f in hits.take(24)) list.addView(kit.door(f.item.title, f.part.title) { open(f.part, f.item.title) }, LinearLayout.LayoutParams(-1, -2))
            if (hits.isEmpty()) list.addView(kit.note(if (q.isBlank()) "Try “theme”, “key height” or “autocorrect”" else "Nothing by that name. Try another word for it").apply { setPadding(0, kit.dp(14), 0, 0) })
        }
        val field = kit.input("Search settings", query ?: "") { query = it; fill() }.apply {
            tag = "find"
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, _, _ ->
                query?.let { q -> Catalogue.find(q, this@SettingsActivity).firstOrNull() }?.let { open(it.part, it.item.title) }
                true
            }
        }
        bar.addView(kit.iconButton(R.drawable.ic_back, "Back") { back() })
        bar.addView(field, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = kit.dp(4); marginEnd = kit.dp(10) })
        fill()
        page(list)
    }

    private fun hideKeyboard() {
        val f = currentFocus ?: return
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(f.windowToken, 0)
        f.clearFocus()
    }

    override fun back() {
        when {
            query != null -> query = null
            part != null -> part = null
            else -> { finish(); return }
        }
        hideKeyboard()
        build()
        scroll.getChildAt(0)?.let { arrive(it) }
    }

    // ------------------------------------------------------------------ what the controls ask for

    override fun redraw() {
        val y = scroll.scrollY
        live.restyle()
        frame()
        build(y)
    }

    private val refitSoon = Runnable { live.refit() }

    /** A slider being dragged asks for this many times a second; the keys follow a breath behind. */
    override fun refit() {
        super.refit()
        seenVersion = prefs.ergoVersion
        live.removeCallbacks(refitSoon)
        live.postDelayed(refitSoon, 60)
    }

    override fun repaint() = live.restyle()

    override fun askForMic() { if (!Standing.mic(this)) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC) }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == REQ_MIC && part == Part.VOICE) redraw()
    }

    private var picked: ((Uri) -> Unit)? = null

    override fun choose(types: Array<String>, picked: (Uri) -> Unit) {
        this.picked = picked
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, types)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_FILE)
        } catch (_: Exception) {
            say("There is no app here to choose a file with")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(code, result, data)
        if (code == REQ_FILE && result == RESULT_OK) data?.data?.let { picked?.invoke(it) }
        picked = null
    }
}
