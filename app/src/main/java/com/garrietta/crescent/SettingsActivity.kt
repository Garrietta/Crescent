package com.garrietta.crescent

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.garrietta.crescent.core.Phrases
import com.garrietta.crescent.core.SwipeMemory
import com.garrietta.crescent.core.TuneAdvisor
import com.garrietta.crescent.core.TypingStats
import java.util.Locale
import java.util.concurrent.Executors

/** Setup checklist, fit controls, typing, AI dictation and appearance - all in one scrolling page. */
class SettingsActivity : Activity() {

    companion object {
        const val EXTRA_REQUEST_MIC = "request_mic"
        /** Opened from the keyboard's "new build" notice: jump to Updates and check. */
        const val EXTRA_SHOW_UPDATE = "show_update"
        private const val REQ_MIC = 7
        private const val REQ_GBOARD = 8
        private const val KEY_SCROLL = "scrollY"
    }

    private lateinit var prefs: Prefs
    private lateinit var list: LinearLayout
    private val refreshers = ArrayList<() -> Unit>()

    // The page follows the keyboard's theme (Auto / Light / Dark, OLED black): every colour here
    // comes from the resolved Pebble palette (see KbTheme / LightPalette.kt).
    private lateinit var kbTheme: KbTheme
    private var bg = 0
    private var card = 0
    private var cardStroke = 0
    private var control = 0
    private var hintColor = 0
    private var textMain = 0
    private var textDim = 0
    private var accent = 0
    private lateinit var scroll: ScrollView
    /** Background work for this page (AI review, update check and download). */
    private val io = Executors.newSingleThreadExecutor()
    private var updatesCard: View? = null
    private var checkUpdateNow: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        CrashLog.install(this)
        prefs = Prefs(this)
        kbTheme = KbTheme.from(this, prefs)
        val pal = kbTheme.pebble
        // light page: the light framework theme, so text handles, ripples and dialogs match
        if (!pal.dark) setTheme(android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(savedInstanceState)
        bg = pal.settingsBg
        card = pal.settingsCard
        cardStroke = pal.settingsCardStroke
        control = pal.settingsTrack
        hintColor = pal.settingsHint
        textMain = pal.legend
        textDim = pal.secondary
        accent = kbTheme.accent
        window.setBackgroundDrawable(ColorDrawable(bg))
        scroll = ScrollView(this)
        scroll.setBackgroundColor(bg)
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(18), dp(12), dp(18), dp(40))
        scroll.addView(list)
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        setContentView(scroll)
        try {
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (pal.dark) 0 else light, light)
        } catch (_: Exception) {
        }
        build()
        // back where it was after a theme switch recreated the page
        val y = savedInstanceState?.getInt(KEY_SCROLL, 0) ?: 0
        if (y > 0) scroll.post { scroll.scrollTo(0, y) }
        // (only on a fresh start: a theme switch recreates the page with the same intent)
        if (savedInstanceState == null && intent?.getBooleanExtra(EXTRA_REQUEST_MIC, false) == true) requestMic()
        if (savedInstanceState == null && intent?.getBooleanExtra(EXTRA_SHOW_UPDATE, false) == true) showUpdates()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    /** Scrolls to Updates and checks right away. */
    private fun showUpdates() {
        scroll.post {
            updatesCard?.let { scroll.smoothScrollTo(0, maxOf(0, it.top - dp(40))) }
            checkUpdateNow?.invoke()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::scroll.isInitialized) outState.putInt(KEY_SCROLL, scroll.scrollY)
    }

    /** Auto follows the device: when night mode flips while this page is open, redraw it in the new theme. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        restyle()
    }

    /** Recreates the page if the theme, OLED switch or accent now resolve to different colours. */
    private fun restyle() {
        if (KbTheme.from(this, prefs) != kbTheme) recreate()
    }

    override fun onResume() {
        super.onResume()
        refreshers.forEach { it() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_REQUEST_MIC, false)) requestMic()
        if (intent.getBooleanExtra(EXTRA_SHOW_UPDATE, false)) showUpdates()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshers.forEach { it() }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // ------------------------------------------------------------------ page

    private fun build() {
        list.addView(TextView(this).apply {
            text = "Crescent"
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textMain)
            setPadding(dp(4), dp(18), 0, 0)
        })
        list.addView(TextView(this).apply {
            text = "A keyboard shaped around your thumbs."
            textSize = 15f
            setTextColor(textDim)
            setPadding(dp(4), dp(2), 0, dp(8))
        })

        // ---------------- get started
        section("Get started")
        val start = card()
        statusRow(start, "1. Turn on Crescent", { isEnabled() }, "Open") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        statusRow(start, "2. Make it your keyboard", { isSelected() }, "Choose") {
            getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
        }
        statusRow(start, "3. Allow the microphone (voice typing)", { hasMic() }, "Allow") { requestMic() }

        // ---------------- fit
        section("Fit to your hands")
        val fit = card()
        val here = TextView(this).apply { textSize = 14f; setTextColor(textDim) }
        fit.addView(here)
        refreshers.add {
            val p = Posture.current(this)
            here.text = "You're on: ${p.label}. Each way of holding the phone keeps its own fit - set up folded and unfolded separately."
        }
        fit.addView(button("Fit to my thumbs on this screen") {
            startActivity(Intent(this, SetupActivity::class.java))
        })
        fit.addView(button("Typing test - tune key positions") {
            startActivity(Intent(this, TrainActivity::class.java))
        })
        val statusBox = TextView(this).apply {
            textSize = 13.5f
            setTextColor(textMain)
            setPadding(0, dp(10), 0, dp(4))
            setLineSpacing(0f, 1.25f)
        }
        fit.addView(statusBox)
        refreshers.add {
            val store = ErgoStore(this)
            statusBox.text = Posture.ALL.joinToString("\n") { p ->
                val reach = store.reachSummary(p.id)
                "• ${p.label}: ${store.summary(p.id)}" + (if (reach.isNotEmpty()) "\n   Typing test adjusted reach & position: $reach" else "")
            }
        }

        switchRow(fit, "Keep learning as I type",
            "Touch targets adjust after every word you finish; visible keys move a fraction of a millimetre between typing sessions, toward where your thumbs actually land and away from strain.",
            { prefs.learning }) { prefs.learning = it }
        switchRow(fit, "Freeze layout", "Keep learning touch targets, but never move the keys you see.", { prefs.freeze }) { prefs.freeze = it }

        sliderRow(fit, "Key size", 80, 130, { (prefs.keyScale * 100).toInt() }, { "$it%" }) {
            prefs.keyScale = it / 100f; prefs.bumpErgo()
        }
        sliderRow(fit, "Key height", 85, 125, { (prefs.keyHeight * 100).toInt() }, { "$it%" }) {
            prefs.keyHeight = it / 100f; prefs.bumpErgo()
        }
        sliderRow(fit, "Key width", 85, 125, { (prefs.keyWidth * 100).toInt() }, { "$it%" }) {
            prefs.keyWidth = it / 100f; prefs.bumpErgo()
        }
        sliderRow(fit, "Shape", 0, 160, { (prefs.sculpt * 100).toInt() },
            { when { it < 15 -> "Classic grid"; it < 70 -> "Gentle"; it < 120 -> "Fitted"; else -> "Sculpted" } }) {
            prefs.sculpt = it / 100f; prefs.bumpErgo()
        }

        splitEditor(fit)
        switchRow(fit, "Rows fan toward each thumb",
            "Off: each row runs straight across both halves. On: rows curve around the thumb that types them.",
            { prefs.convergingRows }) { prefs.convergingRows = it; prefs.bumpErgo() }
        switchRow(fit, "Tall space keys",
            "Split keyboard: make the space key on each half taller, for an easier thumb press.",
            { prefs.verticalCenterSpace }) { prefs.verticalCenterSpace = it; prefs.bumpErgo() }

        val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        actions.addView(button("Undo last automatic adjustment") {
            val e = engineHere()
            val ok = e.undoTune()
            prefs.bumpErgo()
            toast(if (ok) "Restored the previous fit" else "Nothing to undo yet")
            refreshers.forEach { it() }
        })
        actions.addView(button("Reset keys to my setup fit") {
            val e = engineHere()
            e.resetToBase()
            prefs.bumpErgo()
            toast("Keys reset to your setup fit for this screen")
            refreshers.forEach { it() }
        })
        actions.addView(button("Export typing log") {
            toast("Writing your typing log…")
            io.execute {
                val uri = try { TypingLog.save(this, prefs) } catch (_: Exception) { null }
                runOnUiThread {
                    if (uri == null) {
                        toast("Could not write the typing log")
                    } else {
                        toast("Saved to Downloads/Crescent")
                        try { TypingLog.share(this, uri) } catch (_: Exception) {}
                    }
                }
            }
        })
        hint(actions, "The log holds your thumb setup, each screen's layout and what it learned, every typing test tap by tap, and any crash reports - never your API keys or anything you typed outside the test. Share it (e.g. into a chat) to have the fit reviewed.")
        // crash reports: what failed, where, with the full trace (kept on the phone)
        val crash = TextView(this).apply {
            textSize = 12.5f
            setTextColor(textDim)
            setPadding(0, dp(6), 0, dp(2))
        }
        actions.addView(crash)
        val crashRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        crashRow.addView(smallButton("Share crash report") {
            val log = CrashLog.read(this)
            if (log.isBlank()) {
                toast("No crash reports")
            } else {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "Crescent crash report")
                    putExtra(android.content.Intent.EXTRA_TEXT, log)
                }
                try { startActivity(android.content.Intent.createChooser(send, "Share crash report")) } catch (_: Exception) {}
            }
        })
        crashRow.addView(smallButton("Clear") {
            CrashLog.clear(this)
            refreshers.forEach { it() }
        })
        actions.addView(crashRow)
        refreshers.add {
            val log = CrashLog.read(this)
            val first = log.lineSequence().firstOrNull { it.startsWith("===") }?.trim('=', ' ')
            val cause = log.lineSequence().drop(1).firstOrNull { it.contains("Exception") || it.contains("Error") }?.trim()
            val count = log.lineSequence().count { it.startsWith("===") }
            crash.text = if (log.isBlank()) "Crash reports: none" else
                "Crash reports: $count. Latest: ${first ?: "?"}" + (cause?.let { "\n$it" } ?: "")
            crashRow.visibility = if (log.isBlank()) View.GONE else View.VISIBLE
        }
        actions.addView(button("Reset reach & position to my setup (this screen)") {
            val ok = ErgoStore(this).resetReach(Posture.current(this).id)
            prefs.bumpErgo()
            toast(if (ok) "Thumb reach and keyboard position back to your setup (key width and height stay as set above)"
                  else "The typing test hasn't adjusted reach here yet")
            refreshers.forEach { it() }
        })
        actions.addView(button("Forget learned typing (this screen)") {
            ErgoStore(this).forgetLearning(Posture.current(this).id)
            prefs.bumpErgo()
            toast("Learned typing data cleared")
            refreshers.forEach { it() }
        })
        actions.addView(button("Remove thumb setup (this screen)") {
            ErgoStore(this).forgetCalibration(Posture.current(this).id)
            prefs.bumpErgo()
            toast("Back to the generic fit")
            refreshers.forEach { it() }
        })
        fit.addView(actions)

        buildInsights()
        buildAiReview()

        // ---------------- typing
        section("Typing")
        val typing = card()
        switchRow(typing, "Haptic feedback", null, { prefs.haptics }) { prefs.haptics = it }
        switchRow(typing, "Key sound", null, { prefs.sound }) { prefs.sound = it }
        switchRow(typing, "Key preview bubble", null, { prefs.keyPopup }) { prefs.keyPopup = it }
        switchRow(typing, "Show long-press hints", "Hold a key - or flick it down - for the character in its corner.", { prefs.showHints }) { prefs.showHints = it }
        switchRow(typing, "Auto-capitalise", null, { prefs.autoCap }) { prefs.autoCap = it }
        switchRow(typing, "Double-space for period", null, { prefs.doubleSpacePeriod }) { prefs.doubleSpacePeriod = it }
        switchRow(typing, "Suggestions", "Corrections and completions while you type, and the next word or a phrase you often use after a space.", { prefs.suggestions }) { prefs.suggestions = it }
        switchRow(typing, "Autocorrect", "Backspace right after a correction undoes it and remembers the word.", { prefs.autocorrect }) { prefs.autocorrect = it }
        switchRow(typing, "Swipe typing", "Slide across the letters to type a word; other matches show above the keys, and backspace removes the whole word.", { prefs.swipeTyping }) { prefs.swipeTyping = it }
        switchRow(typing, "Learn my swipe style",
            "When you pick another suggestion, or delete a swiped word and swipe or type it again, Crescent learns how you swipe that word - your shortcuts, overshoots and names it didn't know. Stays on this phone; never in password or incognito fields.",
            { prefs.swipeLearning }) { prefs.swipeLearning = it }
        val swipeCount = TextView(this).apply { textSize = 12.5f; setTextColor(textDim); setPadding(0, dp(2), 0, 0) }
        typing.addView(swipeCount)
        refreshers.add {
            io.execute {
                val n = SWIPE_CLASSES.sumOf { cls ->
                    try {
                        val f = swipeMemoryFile(this, cls)
                        if (f.exists()) SwipeMemory.load(f.readText()).templateWords() else 0
                    } catch (_: Exception) {
                        0
                    }
                }
                runOnUiThread { swipeCount.text = if (n > 0) "Swipe styles learned for $n words." else "No swipe styles learned yet." }
            }
        }
        typing.addView(button("Forget learned swipes") {
            prefs.swipeMemoryVersion = prefs.swipeMemoryVersion + 1
            SWIPE_CLASSES.forEach { swipeMemoryFile(this, it).delete() }
            toast("Learned swipe styles cleared")
            refreshers.forEach { it() }
        })
        switchRow(typing, "Smart touch", "Taps near the border between two letters go to the one that fits the word you're typing.", { prefs.smartTouch }) { prefs.smartTouch = it }
        switchRow(typing, "Clipboard history", "Keeps things you copy (not passwords) for the clipboard button.", { prefs.clipboardHistory }) { prefs.clipboardHistory = it }
        typing.addView(button("Forget learned words") {
            prefs.clearPersonalWords()
            toast("Personal words cleared")
        })
        // personal words: never autocorrected, and offered as suggestions
        val wordEdit = editRow(typing, "Add a personal word", "A word the keyboard should never autocorrect", false, { "" }) {}
        typing.addView(button("Save personal word") {
            val w = wordEdit.text.toString().trim()
            if (w.isNotEmpty()) {
                prefs.addPersonalWord(w)
                wordEdit.setText("")
                toast("Added \"$w\" to personal words")
            } else {
                toast("Type a word first")
            }
        })
        hint(typing, "Tips: slide along the space bar to move the cursor · hold space to switch keyboards · top-left buttons switch layout and open the clipboard · the smiley key opens emoji (🔍 there searches them by name).")

        // ---------------- words, phrases and sign-in
        section("Words, phrases & sign-in")
        val words = card()
        hint(words, "Crescent learns which words and phrases you use after which, on this phone only (never in password or incognito fields), and remembers email addresses you type so sign-in fields can offer them.")
        words.addView(button("Import from Gboard") {
            toast("In Gboard: Settings > Dictionary > Personal dictionary > ⋮ > Export, then pick the file here")
            try {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "text/plain", "application/octet-stream"))
                }, REQ_GBOARD)
            } catch (_: Exception) {
                toast("No file picker found")
            }
        })
        words.addView(button("Import Android's personal dictionary") { importSystemDictionary() })
        words.addView(button("Forget learned phrases") {
            prefs.forgetPhrases = true
            toast("Learned phrases will be forgotten the next time the keyboard opens")
        })
        words.addView(button("Forget saved email addresses") {
            prefs.forgetEmails()
            toast("Saved addresses forgotten")
        })
        hint(words, "Gboard's personal dictionary brings your words, shortcuts (\"omw\" for \"on my way\") and phrases; what Gboard learned on its own stays inside Gboard.")
        hint(words, "Next-word data: Google Books Ngram frequency lists by orgtre (CC BY 3.0). Emoji names for search: gemoji by GitHub (MIT).")

        // ---------------- passwords and autofill
        section("Passwords & autofill")
        val fill = card()
        switchRow(fill, "Sign-ins on the keyboard toolbar",
            "Your password manager's saved logins show as chips above the keys. Off: Android shows them in a pop-up under the field instead.",
            { prefs.inlineAutofill }, { prefs.inlineAutofill = it })
        val fillStatus = TextView(this).apply {
            textSize = 13f
            setTextColor(textDim)
            setPadding(0, dp(6), 0, dp(6))
            setLineSpacing(0f, 1.15f)
        }
        fill.addView(fillStatus)
        refreshers.add { fillStatus.text = AutofillCheck.summary(this, prefs) }
        fill.addView(button("Choose the autofill service") {
            val tries = listOf(
                Intent("android.settings.CREDENTIAL_PROVIDER"),
                Intent(android.provider.Settings.ACTION_SETTINGS),
            )
            for (i in tries) {
                try {
                    startActivity(i)
                    break
                } catch (_: Exception) {
                }
            }
        })
        hint(fill, "If a field shows nothing, the list above says whether the service answered. Changing the setting takes effect at the next field you tap.")

        // ---------------- voice
        section("Voice & AI dictation")
        val voice = card()
        hint(voice, "Tap the mic (top right of the keyboard) to talk and tap again to finish, or hold it while you speak. Select text first, then speak an instruction (\"make this friendlier\", \"translate to Spanish\") to rewrite it.")
        choiceRow(voice, "Engine", listOf(
            "gemini" to "Gemini (Flow-style)",
            "whisper" to "Whisper",
            "google" to "Google speech (free)",
            "gboard" to "Gboard voice",
        ), { prefs.dictEngine }) { prefs.dictEngine = it }

        sub(voice, "Gemini")
        editRow(voice, "Gemini API key", "Paste your key", true, { prefs.geminiKey }) { prefs.geminiKey = it }
        voice.addView(linkButton("Get a free Gemini API key", "https://aistudio.google.com/apikey"))
        editRow(voice, "Model", Prefs.DEFAULT_GEMINI_MODEL, false, { prefs.geminiModel }) { prefs.geminiModel = it.ifBlank { Prefs.DEFAULT_GEMINI_MODEL } }
        hint(voice, "gemini-3.5-flash-lite is fastest; gemini-3.8-flash is smarter. Audio goes to Google only while you dictate.")

        sub(voice, "Whisper (any OpenAI-compatible service)")
        val presets = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val baseEdit = editRow(voice, "Server", Prefs.GROQ_BASE, false, { prefs.oaiBase }) { prefs.oaiBase = it }
        val sttEdit = editRow(voice, "Transcription model", "whisper-large-v3-turbo", false, { prefs.oaiSttModel }) { prefs.oaiSttModel = it }
        val chatEdit = editRow(voice, "Clean-up model (blank = none)", "openai/gpt-oss-20b", false, { prefs.oaiChatModel }) { prefs.oaiChatModel = it }
        presets.addView(smallButton("Use Groq") {
            baseEdit.setText(Prefs.GROQ_BASE); sttEdit.setText("whisper-large-v3-turbo"); chatEdit.setText("openai/gpt-oss-20b")
        })
        presets.addView(smallButton("Use OpenAI") {
            baseEdit.setText(Prefs.OPENAI_BASE); sttEdit.setText("gpt-transcribe"); chatEdit.setText("")
        })
        voice.addView(presets, voice.childCount - 6) // above the three fields (label + box each)
        editRow(voice, "API key", "Paste your key", true, { prefs.oaiKey }) { prefs.oaiKey = it }
        voice.addView(linkButton("Get a free Groq API key", "https://console.groq.com/keys"))
        switchRow(voice, "Clean up the transcript", "Removes ums and false starts, fixes punctuation (needs a clean-up model).", { prefs.oaiCleanup }) { prefs.oaiCleanup = it }

        sub(voice, "Google speech")
        switchRow(voice, "Prefer on-device recognition", "Private and works offline when the language pack is installed.", { prefs.googleOnDevice }) { prefs.googleOnDevice = it }
        switchRow(voice, "Polish with Gemini", "Sends the recognised text (not audio) to Gemini to clean it up. Needs a Gemini key.", { prefs.googlePolish }) { prefs.googlePolish = it }

        sub(voice, "How it writes")
        choiceRow(voice, "Style", listOf("clean" to "Clean", "verbatim" to "Word for word"), { prefs.dictStyle }) { prefs.dictStyle = it }
        switchRow(voice, "Stop automatically when I pause", null, { prefs.autoStop }) { prefs.autoStop = it }
        editRow(voice, "Personal dictionary", "Names, brands, jargon - comma separated", false, { prefs.dictionary }, multiline = true) { prefs.dictionary = it }

        // ---------------- appearance
        section("Appearance")
        val look = card()
        // stored values stay "system" / "light" / "dark"; "system" is shown as Auto
        var oledRow: View? = null
        fun dimOled() {
            // OLED black only applies when the dark theme shows, so it is dimmed when Light is forced
            oledRow?.alpha = if (prefs.theme == "light") 0.45f else 1f
        }
        segmentedRow(look, "Theme", "Match device theme or pick light or dark",
            listOf("system" to "Auto", "light" to "Light", "dark" to "Dark"), { prefs.theme }) {
            prefs.theme = it
            dimOled()
            restyle()
        }
        oledRow = switchRow(look, "OLED black", "Use pure #000000 black whenever dark theme is active",
            { prefs.oledBlack }) { prefs.oledBlack = it; restyle() }
        dimOled()
        segmentedRow(look, "Accent", null, listOf("orange" to "Orange", "dynamic" to "Material You"), { prefs.accent }) {
            prefs.accent = it
            restyle()
        }
        choiceRow(look, "Keys", listOf(
            "caps" to "Keycaps sized and placed by your fit",
            "free" to "Freeform shapes from your taps",
            "tiles" to "Tiles that fill the space",
        ), { prefs.keyStyle }) { prefs.keyStyle = it; prefs.bumpErgo() }
        choiceRow(look, "Background", listOf(
            "pads" to "Rounded pads - the app shows between them",
            "flow" to "Pads flowing down to the bottom edge",
            "solid" to "One solid plate across the screen",
        ), { prefs.background }) { prefs.background = it; prefs.bumpErgo() }

        buildUpdates()

        // ---------------- try it
        section("Try it")
        val tryCard = card()
        tryCard.addView(EditText(this).apply {
            hint = "Type or dictate here…"
            setHintTextColor(hintColor)
            setTextColor(textMain)
            backgroundTintList = fieldTint()
            minLines = 3
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        })

        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: Exception) {
            "?"
        }
        list.addView(TextView(this).apply {
            text = "Crescent $version"
            textSize = 12f
            setTextColor(textDim)
            gravity = Gravity.CENTER
            setPadding(0, dp(24), 0, 0)
        })
    }

    // ------------------------------------------------------------------ insights

    /** What the keyboard has measured on this screen's layout (refreshed on every return to the page). */
    private fun buildInsights() {
        section("Typing insights")
        val c = card()
        hint(c, "From your recent typing on this screen's layout. Older typing fades as the keys adapt.")
        val body = TextView(this).apply {
            textSize = 13.5f
            setTextColor(textMain)
            setLineSpacing(0f, 1.3f)
            setPadding(0, dp(4), 0, dp(4))
        }
        c.addView(body)
        refreshers.add {
            val stats = currentStats()
            body.text = insightText(stats)
        }
    }

    /** This screen's behaviour stats, straight from the saved fit (no layout solving). */
    private fun currentStats(): TypingStats {
        return try {
            val p = Posture.current(this)
            val mode = ErgoEngine.modeFor(prefs, p, DisplayMm.of(this))
            val md = ErgoStore(this).load(p.id).optJSONObject("modes")?.optJSONObject(mode.name)
            TypingStats.load(md?.optString("behavior", null))
        } catch (_: Exception) {
            TypingStats()
        }
    }

    private fun letterOf(slot: String): String = Pages.letters[slot]?.label ?: slot

    private fun insightText(s: TypingStats): String {
        val lines = ArrayList<String>()
        val letters = s.letters()
        if (letters < 20) {
            lines.add("Not enough typing on this layout yet - insights appear after a few sentences.")
        } else {
            lines.add(String.format(Locale.US, "%,.0f recent letters · %.1f%% landed on the key you meant", letters, 100 * s.accuracy()))
            val worst = s.worstKeys(4, 15.0)
            if (worst.isNotEmpty()) {
                lines.add("Most-missed keys: " + worst.joinToString(" · ") {
                    String.format(Locale.US, "%s %.0f%%", letterOf(it), 100 * s.keys[it]!!.missRate())
                })
            }
            val slips = s.topConfusions(4, 2.0)
            if (slips.isNotEmpty()) {
                lines.add("Common slips: " + slips.joinToString(" · ") {
                    String.format(Locale.US, "%s→%s (%.0f)", letterOf(it.meant), letterOf(it.landed), it.count)
                })
            }
        }
        if (s.swipes() >= 5) {
            lines.add(String.format(Locale.US, "Swipes: %.0f%% kept as first offered, %.0f%% swapped for another suggestion, %.0f%% redone",
                100 * s.swipeAccuracy(), 100 * s.swipesPicked / s.swipes(), 100 * s.swipesRedone / s.swipes()))
        }
        return lines.joinToString("\n")
    }

    // ------------------------------------------------------------------ AI layout review

    private fun buildAiReview() {
        section("AI layout review")
        val c = card()
        hint(c, "Gemini or Groq looks at where your taps land on each key and which keys you mix up, then suggests small key moves - or a size or shape change. Only per-key numbers are sent, never what you type.")
        val status = TextView(this).apply { textSize = 13.5f; setTextColor(textDim); setPadding(0, dp(2), 0, dp(2)) }
        c.addView(status)
        refreshers.add { status.text = AiTuner.providerStatus(prefs) }
        segmentedRow(c, "Use", null, listOf("auto" to "Auto", "gemini" to "Gemini", "groq" to "Groq"), { prefs.aiTuneProvider }) {
            prefs.aiTuneProvider = it
            status.text = AiTuner.providerStatus(prefs)
        }
        switchRow(c, "Let AI tune automatically",
            "About once a day, after 400+ new letters, it reviews this layout and applies its key moves between typing sessions - tap the notice on the keyboard to undo. Size and shape ideas wait here for you.",
            { prefs.aiTuneAuto }) { prefs.aiTuneAuto = it }

        val result = TextView(this).apply {
            textSize = 13.5f
            setTextColor(textMain)
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(6), 0, dp(2))
            visibility = View.GONE
        }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val reviewBtn = button("Review my typing now") {}
        c.addView(reviewBtn)
        c.addView(result)
        c.addView(actions)

        fun showAdvice(advice: TuneAdvisor.Advice, snap: TuneAdvisor.Snapshot) {
            actions.removeAllViews()
            val lines = ArrayList<String>()
            lines.add(advice.summary.ifBlank { "No changes needed." })
            val split = snap.mode == "SPLIT"
            for ((h, d) in advice.shifts) if (split || h == 0) lines.add("• " + AiTuner.describeShift(h, d, split))
            for ((slot, d) in advice.moves) lines.add("• " + AiTuner.describeMove(snap.key(slot)?.label ?: '?', d))
            for ((k, v) in advice.settings) lines.add("• " + settingLabel(k) + ": " + String.format(Locale.US, "%.2f", v))
            advice.splitRows?.let { lines.add("• Left thumb types " + it.joinToString(" / ") + " letters per row") }
            result.text = lines.joinToString("\n")
            result.visibility = View.VISIBLE
            if (advice.shifts.isNotEmpty()) {
                actions.addView(button(if (snap.mode == "SPLIT" && advice.shifts.size == 1) "Shift that half" else "Shift the keyboard") {
                    val ok = try { engineHere().applyShift(advice.shifts) } catch (_: Exception) { false }
                    prefs.bumpErgo()
                    prefs.aiLastResult = "Reviewed and shifted the keyboard"
                    toast(if (ok) "Shifted - 'Reset reach & position' under Fit puts it back" else
                        if (prefs.freeze) "The layout is frozen (Freeze layout)" else "Nothing moved")
                    actions.removeAllViews()
                    refreshers.forEach { it() }
                })
            }
            if (advice.moves.isNotEmpty()) {
                actions.addView(button("Move ${advice.moves.size} keys") {
                    val moved = try { engineHere().applyAdvice(advice.moves) } catch (_: Exception) { 0 }
                    prefs.bumpErgo()
                    prefs.aiLastResult = "Reviewed and moved $moved keys"
                    toast(if (moved > 0) "Moved $moved keys - 'Undo last automatic adjustment' puts them back" else
                        if (prefs.freeze) "The layout is frozen (Freeze layout)" else "Nothing moved")
                    actions.removeAllViews()
                    refreshers.forEach { it() }
                })
            }
            if (advice.settings.isNotEmpty() || advice.splitRows != null) {
                actions.addView(button("Apply size / shape suggestion") {
                    AiTuner.applySettings(prefs, AiTuner.decodeSettings(AiTuner.encodeSettings(advice)), Posture.current(this).id)
                    prefs.aiPendingSettings = ""
                    toast("Applied - the keyboard re-fits its layout")
                    recreate()
                })
            }
        }

        reviewBtn.setOnClickListener {
            if (AiTuner.provider(prefs) == null) {
                toast(AiTuner.providerStatus(prefs))
                return@setOnClickListener
            }
            val snap = try { engineHere().reviewSnapshot() } catch (_: Exception) { null }
            if (snap == null) {
                toast("Could not read this screen's layout")
                return@setOnClickListener
            }
            reviewBtn.isEnabled = false
            reviewBtn.text = "Reviewing with " + (AiTuner.provider(prefs)?.label ?: "AI") + "…"
            actions.removeAllViews()
            result.visibility = View.GONE
            io.execute {
                val outcome = try {
                    Result.success(AiTuner.review(prefs, snap))
                } catch (e: Exception) {
                    Result.failure(e)
                }
                runOnUiThread {
                    reviewBtn.isEnabled = true
                    reviewBtn.text = "Review my typing now"
                    outcome.onSuccess { showAdvice(it, snap) }
                    outcome.onFailure {
                        result.text = "Review failed: " + (it.message ?: "error")
                        result.visibility = View.VISIBLE
                    }
                }
            }
        }

        // what an automatic review left: its last word, and size / shape ideas waiting for a tap
        val last = TextView(this).apply { textSize = 12.5f; setTextColor(textDim); setPadding(0, dp(6), 0, 0) }
        c.addView(last)
        val pending = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(pending)
        refreshers.add {
            last.text = prefs.aiLastResult
            last.visibility = if (prefs.aiLastResult.isBlank()) View.GONE else View.VISIBLE
            pending.removeAllViews()
            val ideas = AiTuner.decodeSettings(prefs.aiPendingSettings)
            if (ideas.isNotEmpty()) {
                hint(pending, "Suggested by the last review: " + ideas.entries.filter { it.key != "posture" }.joinToString(", ") { settingLabel(it.key) + " " + it.value.replace(",", " / ") } +
                    (ideas["posture"]?.let { id -> Posture.fromId(id)?.let { " (" + it.label + ")" } } ?: ""))
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(smallButton("Apply") {
                    val shifts = AiTuner.shiftsOf(ideas)
                    if (shifts.isNotEmpty() && (ideas["posture"] ?: Posture.current(this).id) == Posture.current(this).id) {
                        try { engineHere().applyShift(shifts) } catch (_: Exception) {}
                    }
                    AiTuner.applySettings(prefs, ideas, Posture.current(this).id)
                    prefs.aiPendingSettings = ""
                    toast("Applied - the keyboard re-fits its layout")
                    recreate()
                })
                row.addView(smallButton("Dismiss") {
                    prefs.aiPendingSettings = ""
                    refreshers.forEach { it() }
                })
                pending.addView(row)
            }
        }

        // full transparency: exactly what would be sent
        val sent = TextView(this).apply {
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setTextColor(textDim)
            setPadding(0, dp(4), 0, dp(4))
            visibility = View.GONE
            setTextIsSelectable(true)
        }
        c.addView(linkButtonAction("Show what gets sent") {
            if (sent.visibility == View.VISIBLE) {
                sent.visibility = View.GONE
            } else {
                sent.text = try { TuneAdvisor.payload(engineHere().reviewSnapshot()) } catch (_: Exception) { "Could not read this screen's layout" }
                sent.visibility = View.VISIBLE
            }
        })
        c.addView(sent)
    }

    private fun settingLabel(k: String) = when (k) {
        "keyScale" -> "Key size"
        "keyHeight" -> "Key height"
        "keyWidth" -> "Key width"
        "sculpt" -> "Shape"
        "splitRows" -> "Split rows"
        "shift0" -> "Move left half (mm, right / up)"
        "shift1" -> "Move right half (mm, right / up)"
        else -> k
    }

    // ------------------------------------------------------------------ updates

    private fun buildUpdates() {
        section("Updates")
        val c = card()
        updatesCard = c
        val installed = Updater.installedBuild(this)
        c.addView(TextView(this).apply {
            text = "Installed: build $installed"
            textSize = 15f
            setTextColor(textMain)
        })
        val status = TextView(this).apply { textSize = 13.5f; setTextColor(textDim); setPadding(0, dp(4), 0, dp(2)) }
        val notes = TextView(this).apply {
            textSize = 13f
            setTextColor(textMain)
            setLineSpacing(0f, 1.2f)
            setPadding(0, dp(2), 0, dp(4))
            visibility = View.GONE
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = ColorStateList.valueOf(accent)
        }
        c.addView(status)
        c.addView(notes)
        c.addView(bar, LinearLayout.LayoutParams(-1, -2))
        val action = button("Check for updates") {}
        c.addView(action)

        var latest: Updater.Release? = null
        var busy = false

        fun render() {
            val r = latest
            val newer = r != null && UpdateCheck.isNewer(r.build, installed)
            action.isEnabled = !busy
            action.text = when {
                busy -> action.text
                newer && !Updater.canInstall(this) -> "Allow Crescent to install updates"
                newer -> "Download and install build ${r!!.build}"
                else -> "Check for updates"
            }
            if (newer && !busy) {
                val wn = UpdateCheck.whatsNew(r!!.notes)
                notes.text = if (wn.isNotBlank()) "What's new:\n$wn" else ""
                notes.visibility = if (wn.isNotBlank()) View.VISIBLE else View.GONE
            } else if (!newer) {
                notes.visibility = View.GONE
            }
        }

        fun check() {
            if (busy) return
            busy = true
            action.text = "Checking…"
            status.text = "Looking for a newer build…"
            render()
            io.execute {
                val got = try { Result.success(Updater.fetchLatest()) } catch (e: Exception) { Result.failure(e) }
                runOnUiThread {
                    busy = false
                    prefs.updateLastCheck = System.currentTimeMillis()
                    got.onSuccess { r ->
                        latest = r
                        if (UpdateCheck.isNewer(r.build, installed)) {
                            prefs.updateAvailableBuild = r.build
                            status.text = "Build ${r.build} is available."
                        } else {
                            status.text = "You have the newest build."
                        }
                    }
                    got.onFailure { status.text = "Couldn't check: " + (it.message ?: "no connection") }
                    render()
                }
            }
        }
        checkUpdateNow = { check() }

        fun installLatest() {
            val r = latest ?: return
            if (!Updater.canInstall(this)) {
                status.text = "Allow Crescent to install updates, then come back and tap again."
                try { startActivity(Updater.allowInstallIntent(this)) } catch (_: Exception) {}
                return
            }
            busy = true
            action.text = "Downloading…"
            bar.progress = 0
            bar.visibility = View.VISIBLE
            prefs.updateStatus = ""
            render()
            io.execute {
                val outcome = try {
                    val apk = Updater.download(this, r, { p -> runOnUiThread { bar.progress = p } }, { isDestroyed })
                    Updater.verify(this, apk)?.let { throw java.io.IOException(it) }
                    runOnUiThread { status.text = "Installing - confirm on the next screen. Crescent restarts when it's done." }
                    Updater.install(this, apk)
                    null
                } catch (e: Exception) {
                    e.message ?: "error"
                }
                runOnUiThread {
                    busy = false
                    bar.visibility = View.GONE
                    if (outcome != null) status.text = "Update failed: $outcome"
                    render()
                }
            }
        }

        action.setOnClickListener {
            val r = latest
            if (r != null && UpdateCheck.isNewer(r.build, installed)) installLatest() else check()
        }
        switchRow(c, "Check for updates automatically",
            "Looks at Crescent's GitHub releases about twice a day and mentions a new build on the keyboard.",
            { prefs.autoUpdateCheck }) { prefs.autoUpdateCheck = it }
        c.addView(linkButton("Open the release page", Updater.PAGE))
        refreshers.add {
            if (prefs.updateStatus.isNotBlank() && !busy) status.text = prefs.updateStatus
            render()
        }
        // a quiet check when the page opens, if the last one was a while ago
        if (prefs.autoUpdateCheck && System.currentTimeMillis() - prefs.updateLastCheck > 60 * 60 * 1000L) check()
        else if (prefs.updateAvailableBuild > installed) status.text = "Build ${prefs.updateAvailableBuild} is available - tap Check to get it."
    }

    // ------------------------------------------------------------------ state helpers

    private fun isEnabled(): Boolean {
        val imm = getSystemService(InputMethodManager::class.java) ?: return false
        return imm.enabledInputMethodList.any { it.packageName == packageName }
    }

    private fun isSelected(): Boolean {
        val id = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: return false
        return id.startsWith("$packageName/")
    }

    private fun hasMic(): Boolean = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun requestMic() {
        if (!hasMic()) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
    }

    private fun engineHere(): ErgoEngine {
        val e = ErgoEngine(this, prefs)
        e.refresh(prefs.reserveMm(Posture.current(this).id).toDouble())
        return e
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_GBOARD && resultCode == RESULT_OK) data?.data?.let { importGboard(it) }
    }

    /** Gboard's exported PersonalDictionary.zip (or the dictionary.txt inside it). */
    private fun importGboard(uri: android.net.Uri) {
        Thread {
            val msg = try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                val text = if (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
                    val sb = StringBuilder()
                    java.util.zip.ZipInputStream(bytes.inputStream()).use { z ->
                        var e = z.nextEntry
                        while (e != null) {
                            if (!e.isDirectory && e.name.endsWith(".txt")) sb.append(z.readBytes().toString(Charsets.UTF_8)).append('\n')
                            e = z.nextEntry
                        }
                    }
                    sb.toString()
                } else {
                    bytes.toString(Charsets.UTF_8)
                }
                val im = Phrases.parseGboard(text)
                for (w in im.words) prefs.addPersonalWord(w)
                queueImport(im.shortcuts, im.phrases)
                if (im.words.isEmpty() && im.shortcuts.isEmpty() && im.phrases.isEmpty()) "Nothing to import in that file"
                else "Imported ${im.words.size} words, ${im.shortcuts.size} shortcuts and ${im.phrases.size} phrases"
            } catch (e: Exception) {
                "Couldn't read that file"
            }
            runOnUiThread { toast(msg) }
        }.start()
    }

    /** Android's own personal dictionary (words and their shortcuts), readable by the active keyboard. */
    private fun importSystemDictionary() {
        Thread {
            val msg = try {
                var words = 0
                val shortcuts = HashMap<String, String>()
                contentResolver.query(
                    android.provider.UserDictionary.Words.CONTENT_URI,
                    arrayOf(android.provider.UserDictionary.Words.WORD, android.provider.UserDictionary.Words.SHORTCUT),
                    null, null, null,
                )?.use { c ->
                    while (c.moveToNext()) {
                        val w = c.getString(0)?.trim() ?: continue
                        if (w.isEmpty()) continue
                        val sc = c.getString(1)?.trim()
                        if (!sc.isNullOrEmpty()) shortcuts[sc] = w else if (!w.contains(' ')) {
                            prefs.addPersonalWord(w)
                            words++
                        }
                    }
                }
                queueImport(shortcuts, emptyList())
                if (words == 0 && shortcuts.isEmpty()) "Android's personal dictionary is empty (or Crescent isn't the active keyboard)"
                else "Imported $words words and ${shortcuts.size} shortcuts"
            } catch (_: Exception) {
                "Android didn't allow reading its personal dictionary - make Crescent the active keyboard and try again"
            }
            runOnUiThread { toast(msg) }
        }.start()
    }

    /** Shortcuts and phrases for the keyboard to take in the next time it opens. */
    private fun queueImport(shortcuts: Map<String, String>, phrases: List<String>) {
        if (shortcuts.isEmpty() && phrases.isEmpty()) return
        val sb = StringBuilder()
        for ((k, v) in shortcuts) sb.append("S\t").append(k.replace('\t', ' ')).append('\t').append(v.replace('\t', ' ').replace('\n', ' ')).append('\n')
        for (p in phrases) sb.append("P\t").append(p.replace('\t', ' ').replace('\n', ' ')).append('\n')
        synchronized(this) { java.io.File(filesDir, PHRASES_IMPORT_FILE).appendText(sb.toString()) }
    }

    // ------------------------------------------------------------------ widgets

    private fun section(title: String) {
        list.addView(TextView(this).apply {
            text = title.uppercase(Locale.getDefault())
            textSize = 12.5f
            letterSpacing = 0.08f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
            setPadding(dp(6), dp(22), 0, dp(8))
        })
    }

    private fun card(): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.setPadding(dp(16), dp(12), dp(16), dp(12))
        c.background = GradientDrawable().apply {
            setColor(card)
            cornerRadius = dp(18).toFloat()
            if (cardStroke != 0) setStroke(dp(1), cardStroke)
        }
        list.addView(c, LinearLayout.LayoutParams(-1, -2))
        return c
    }

    private fun sub(parent: LinearLayout, title: String) {
        parent.addView(TextView(this).apply {
            text = title
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textMain)
            setPadding(0, dp(16), 0, dp(2))
        })
    }

    private fun hint(parent: LinearLayout, s: String) {
        parent.addView(TextView(this).apply {
            text = s
            textSize = 13f
            setTextColor(textDim)
            setPadding(0, dp(6), 0, dp(6))
            setLineSpacing(0f, 1.15f)
        })
    }

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(textMain)
        background = GradientDrawable().apply {
            setColor(control)
            cornerRadius = dp(14).toFloat()
        }
        setPadding(dp(14), dp(10), dp(14), dp(10))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
    }

    private fun smallButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        setTextColor(textMain)
        background = GradientDrawable().apply {
            setColor(control)
            cornerRadius = dp(12).toFloat()
        }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8); topMargin = dp(6) }
    }

    private fun linkButton(label: String, url: String): TextView = TextView(this).apply {
        text = "$label ↗"
        textSize = 14f
        setTextColor(accent)
        setPadding(0, dp(6), 0, dp(6))
        setOnClickListener {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {}
        }
    }

    private fun linkButtonAction(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 14f
        setTextColor(accent)
        setPadding(0, dp(8), 0, dp(4))
        setOnClickListener { onClick() }
    }

    private fun statusRow(parent: LinearLayout, label: String, done: () -> Boolean, action: String, onClick: () -> Unit) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(6), 0, dp(6))
        val tv = TextView(this).apply { textSize = 15f; setTextColor(textMain) }
        val btn = smallButton(action, onClick)
        row.addView(tv, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(btn)
        parent.addView(row)
        refreshers.add {
            val ok = done()
            tv.text = (if (ok) "✓  " else "○  ") + label
            tv.setTextColor(if (ok) textDim else textMain)
            btn.visibility = if (ok) View.GONE else View.VISIBLE
        }
    }

    private fun switchRow(parent: LinearLayout, title: String, subtitle: String?, get: () -> Boolean, set: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(8), 0, dp(8))
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply { text = title; textSize = 15f; setTextColor(textMain) })
        if (subtitle != null) texts.addView(TextView(this).apply {
            text = subtitle; textSize = 12.5f; setTextColor(textDim); setPadding(0, dp(2), dp(8), 0)
        })
        val sw = Switch(this)
        sw.isChecked = get()
        // palette switch: thumb, off track, accent track when on (SRC: exact colours, no framework alpha)
        val checked = intArrayOf(android.R.attr.state_checked)
        sw.thumbTintList = ColorStateList.valueOf(kbTheme.pebble.switchThumb)
        sw.trackTintList = ColorStateList(arrayOf(checked, intArrayOf()), intArrayOf(accent, kbTheme.pebble.switchTrackOff))
        sw.trackTintMode = PorterDuff.Mode.SRC
        sw.setOnCheckedChangeListener { _, v -> set(v) }
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        parent.addView(row)
        return row
    }

    /** EditText underline: accent while focused, the hint colour otherwise. */
    private fun fieldTint(): ColorStateList =
        ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(accent, hintColor))

    /**
     * A segmented control (short options side by side on one track): the selected one is an accent
     * pill. Used for Theme and Accent.
     */
    private fun segmentedRow(parent: LinearLayout, title: String, subtitle: String?, options: List<Pair<String, String>>,
                             get: () -> String, set: (String) -> Unit) {
        parent.addView(TextView(this).apply { text = title; textSize = 15f; setTextColor(textMain); setPadding(0, dp(10), 0, if (subtitle == null) dp(6) else 0) })
        if (subtitle != null) parent.addView(TextView(this).apply {
            text = subtitle; textSize = 12.5f; setTextColor(textDim); setPadding(0, dp(2), 0, dp(6))
        })
        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable().apply {
                setColor(control)
                cornerRadius = dp(20).toFloat()
            }
        }
        val segs = ArrayList<Pair<String, TextView>>()
        fun paint() {
            val cur = get()
            for ((key, tv) in segs) {
                val on = key == cur
                tv.setTextColor(if (on) 0xFFFFFFFF.toInt() else textMain)
                tv.background = if (on) GradientDrawable().apply {
                    setColor(accent)
                    cornerRadius = dp(17).toFloat()
                } else null
            }
        }
        for ((key, label) in options) {
            val tv = TextView(this).apply {
                text = label
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(8), dp(10), dp(8))
                setOnClickListener {
                    set(key)
                    paint()
                }
            }
            segs.add(Pair(key, tv))
            track.addView(tv, LinearLayout.LayoutParams(0, -2, 1f))
        }
        paint()
        parent.addView(track, LinearLayout.LayoutParams(-1, -2))
    }

    private fun sliderRow(parent: LinearLayout, title: String, min: Int, max: Int, get: () -> Int,
                          label: (Int) -> String, set: (Int) -> Unit) {
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        val t = TextView(this).apply { text = title; textSize = 15f; setTextColor(textMain) }
        val v = TextView(this).apply { textSize = 14f; setTextColor(accent) }
        head.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(v)
        val bar = SeekBar(this)
        bar.progressTintList = ColorStateList.valueOf(accent)
        bar.thumbTintList = ColorStateList.valueOf(accent)
        bar.progressBackgroundTintList = ColorStateList.valueOf(kbTheme.pebble.switchTrackOff)
        bar.max = max - min
        bar.progress = (get() - min).coerceIn(0, max - min)
        v.text = label(get())
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { v.text = label(p + min) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) { set((s?.progress ?: 0) + min) }
        })
        parent.addView(head)
        parent.addView(bar, LinearLayout.LayoutParams(-1, -2))
    }

    /** Lets the user move the middle keys of each row between the two halves of the split keyboard. */
    private fun splitEditor(parent: LinearLayout) {
        parent.addView(TextView(this).apply {
            text = "Split keyboard (" + Posture.current(this@SettingsActivity).label + "): which thumb types each key"
            textSize = 15f
            setTextColor(textMain)
            setPadding(0, dp(14), 0, dp(2))
        })
        hint(parent, "Blue keys go on the left half, orange on the right. Tap a key near the middle to move it (and anything between it and the gap) to the other side. Hold the key at the split to put it on both halves, for either thumb; hold it again to undo.")
        val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        val left = 0xFF3D6FB6.toInt()
        val right = accent
        for (r in rows.indices) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER
            val chips = ArrayList<TextView>()
            val pid = Posture.current(this).id
            fun paint() {
                val split = prefs.splitRowsFor(pid)[r]
                val shared = prefs.splitSharedFor(pid)[r]
                for ((i, tv) in chips.withIndex()) {
                    tv.background = if (shared && i == split - 1) {
                        // on both halves: half each colour
                        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(left, left, right, right)).apply {
                            cornerRadius = dp(8).toFloat()
                        }
                    } else {
                        GradientDrawable().apply {
                            setColor(if (i < split) left else right)
                            cornerRadius = dp(8).toFloat()
                        }
                    }
                }
            }
            for ((i, ch) in rows[r].withIndex()) {
                val tv = TextView(this).apply {
                    text = ch.toString()
                    textSize = 16f
                    gravity = Gravity.CENTER
                    setTextColor(0xFFFFFFFF.toInt())
                    setOnClickListener {
                        val v = prefs.splitRowsFor(pid)
                        val maxLeft = rows[r].length - if (r == 2) 1 else 2
                        val minLeft = if (r == 2) 1 else 2
                        v[r] = (if (i < v[r]) i else i + 1).coerceIn(minLeft, maxLeft)
                        prefs.setSplitRowsFor(pid, v)
                        // a moved split point starts unshared
                        val sh = prefs.splitSharedFor(pid)
                        sh[r] = false
                        prefs.setSplitSharedFor(pid, sh)
                        prefs.bumpErgo()
                        paint()
                    }
                    setOnLongClickListener {
                        val v = prefs.splitRowsFor(pid)
                        val sh = prefs.splitSharedFor(pid)
                        val maxLeft = rows[r].length - if (r == 2) 1 else 2
                        when {
                            // the last left letter: on both halves, or back to the left only
                            i == v[r] - 1 -> sh[r] = !sh[r]
                            // the first right letter: becomes the last left one, on both halves
                            i == v[r] && !sh[r] && v[r] + 1 <= maxLeft -> {
                                v[r] = v[r] + 1
                                sh[r] = true
                            }
                            else -> {
                                Toast.makeText(this@SettingsActivity, "Only the key at the split can go on both halves", Toast.LENGTH_SHORT).show()
                                return@setOnLongClickListener true
                            }
                        }
                        prefs.setSplitRowsFor(pid, v)
                        prefs.setSplitSharedFor(pid, sh)
                        prefs.bumpErgo()
                        paint()
                        true
                    }
                }
                chips.add(tv)
                row.addView(tv, LinearLayout.LayoutParams(dp(30), dp(36)).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) })
            }
            paint()
            parent.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun choiceRow(parent: LinearLayout, title: String, options: List<Pair<String, String>>, get: () -> String, set: (String) -> Unit) {
        parent.addView(TextView(this).apply { text = title; textSize = 15f; setTextColor(textMain); setPadding(0, dp(10), 0, dp(4)) })
        val wrap = FlowRow(this)
        val chips = ArrayList<Pair<String, TextView>>()
        fun paint() {
            val cur = get()
            for ((key, tv) in chips) {
                val on = key == cur
                tv.setTextColor(if (on) 0xFFFFFFFF.toInt() else textMain)
                tv.background = GradientDrawable().apply {
                    setColor(if (on) accent else control)
                    cornerRadius = dp(16).toFloat()
                }
            }
        }
        for ((key, label) in options) {
            val tv = TextView(this).apply {
                text = label
                textSize = 14f
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener { set(key); paint() }
            }
            chips.add(Pair(key, tv))
            wrap.addView(tv)
        }
        paint()
        parent.addView(wrap, LinearLayout.LayoutParams(-1, -2))
    }

    private fun editRow(parent: LinearLayout, title: String, hint: String, secret: Boolean, get: () -> String,
                        multiline: Boolean = false, set: (String) -> Unit): EditText {
        parent.addView(TextView(this).apply { text = title; textSize = 13.5f; setTextColor(textDim); setPadding(0, dp(8), 0, 0) })
        val e = EditText(this)
        e.setText(get())
        e.hint = hint
        e.setHintTextColor(hintColor)
        e.setTextColor(textMain)
        e.backgroundTintList = fieldTint()
        e.textSize = 15f
        e.inputType = when {
            secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        if (!multiline) e.isSingleLine = true
        e.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { set(s?.toString() ?: "") }
        })
        parent.addView(e, LinearLayout.LayoutParams(-1, -2))
        return e
    }

    /** Minimal wrapping row for choice chips. */
    private class FlowRow(context: android.content.Context) : ViewGroup(context) {
        private val gap = (8 * context.resources.displayMetrics.density).toInt()

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxW = MeasureSpec.getSize(widthMeasureSpec)
            var x = 0
            var y = 0
            var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                c.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                if (x > 0 && x + c.measuredWidth > maxW) {
                    x = 0
                    y += rowH + gap
                    rowH = 0
                }
                x += c.measuredWidth + gap
                rowH = maxOf(rowH, c.measuredHeight)
            }
            setMeasuredDimension(maxW, y + rowH + gap)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val maxW = r - l
            var x = 0
            var y = 0
            var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (x > 0 && x + c.measuredWidth > maxW) {
                    x = 0
                    y += rowH + gap
                    rowH = 0
                }
                c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
                x += c.measuredWidth + gap
                rowH = maxOf(rowH, c.measuredHeight)
            }
        }
    }
}
