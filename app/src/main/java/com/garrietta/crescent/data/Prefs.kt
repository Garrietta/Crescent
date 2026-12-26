package com.garrietta.crescent.data

import android.content.Context
import android.content.SharedPreferences

/** All user settings in one place. */
class Prefs(context: Context) {
    val sp: SharedPreferences = context.applicationContext.getSharedPreferences("crescent", Context.MODE_PRIVATE)

    private fun bool(key: String, def: Boolean) = sp.getBoolean(key, def)
    private fun setBool(key: String, v: Boolean) = sp.edit().putBoolean(key, v).apply()
    private fun str(key: String, def: String) = sp.getString(key, def) ?: def
    private fun setStr(key: String, v: String) = sp.edit().putString(key, v).apply()
    private fun flt(key: String, def: Float) = sp.getFloat(key, def)
    private fun setFlt(key: String, v: Float) = sp.edit().putFloat(key, v).apply()
    private fun lng(key: String, def: Long) = sp.getLong(key, def)
    private fun setLng(key: String, v: Long) = sp.edit().putLong(key, v).apply()

    // ---- typing
    var haptics: Boolean get() = bool("haptics", true); set(v) = setBool("haptics", v)
    var sound: Boolean get() = bool("sound", false); set(v) = setBool("sound", v)
    var keyPopup: Boolean get() = bool("popup", true); set(v) = setBool("popup", v)
    var showHints: Boolean get() = bool("hints", true); set(v) = setBool("hints", v)
    var autoCap: Boolean get() = bool("autocap", true); set(v) = setBool("autocap", v)
    var doubleSpacePeriod: Boolean get() = bool("doublespace", true); set(v) = setBool("doublespace", v)
    var suggestions: Boolean get() = bool("suggestions", true); set(v) = setBool("suggestions", v)
    var autocorrect: Boolean get() = bool("autocorrect", true); set(v) = setBool("autocorrect", v)

    var smartTouch: Boolean get() = bool("smartTouch", true); set(v) = setBool("smartTouch", v)
    var swipeTyping: Boolean get() = bool("swipeTyping", true); set(v) = setBool("swipeTyping", v)
    var clipboardHistory: Boolean get() = bool("clipHistory", true); set(v) = setBool("clipHistory", v)
    /** Learn this person's way of swiping from what they keep, pick or retype (local only). */
    var swipeLearning: Boolean get() = bool("swipeLearning", true); set(v) = setBool("swipeLearning", v)
    /** Bumped when Settings forgets the learned swipes, so the keyboard drops its copy too. */
    var swipeMemoryVersion: Int get() = sp.getInt("swipeMemoryVersion", 0); set(v) = sp.edit().putInt("swipeMemoryVersion", v).apply()

    // ---- AI layout review (uses the Gemini or Groq key from dictation)
    /** "auto" (Gemini if it has a key, else Groq), "gemini" or "groq". */
    var aiTuneProvider: String get() = str("aiTuneProvider", "auto"); set(v) = setStr("aiTuneProvider", v)
    /** Let the review run by itself about once a day and apply its key moves (undoable). */
    var aiTuneAuto: Boolean get() = bool("aiTuneAuto", false); set(v) = setBool("aiTuneAuto", v)
    var aiLastRun: Long get() = lng("aiLastRun", 0L); set(v) = setLng("aiLastRun", v)
    var aiLastAttempt: Long get() = lng("aiLastAttempt", 0L); set(v) = setLng("aiLastAttempt", v)
    /** One line about the last review, for Settings. */
    var aiLastResult: String get() = str("aiLastResult", ""); set(v) = setStr("aiLastResult", v)
    /** Size / shape suggestions from the last automatic review, waiting for a tap in Settings ("name=value;..."). */
    var aiPendingSettings: String get() = str("aiPendingSettings", ""); set(v) = setStr("aiPendingSettings", v)
    fun aiTapsAt(key: String): Int = sp.getInt("aiTaps_$key", 0)
    fun setAiTapsAt(key: String, v: Int) = sp.edit().putInt("aiTaps_$key", v).apply()

    // ---- in-app updates
    var autoUpdateCheck: Boolean get() = bool("autoUpdateCheck", true); set(v) = setBool("autoUpdateCheck", v)
    var updateLastCheck: Long get() = lng("updateLastCheck", 0L); set(v) = setLng("updateLastCheck", v)
    /** Newest build seen on GitHub, and the newest the keyboard already told the person about. */
    var updateAvailableBuild: Int get() = sp.getInt("updateAvailable", 0); set(v) = sp.edit().putInt("updateAvailable", v).apply()
    var updateNotifiedBuild: Int get() = sp.getInt("updateNotified", 0); set(v) = sp.edit().putInt("updateNotified", v).apply()
    /** The installer's last word (error or success), for Settings. */
    var updateStatus: String get() = str("updateStatus", ""); set(v) = setStr("updateStatus", v)

    /** Words the user typed on purpose that the dictionary doesn't know - never autocorrected. */
    fun personalWords(): Set<String> = sp.getStringSet("personal", emptySet()) ?: emptySet()
    fun addPersonalWord(w: String) {
        val s = HashSet(personalWords())
        if (s.add(w.lowercase())) sp.edit().putStringSet("personal", s).apply()
    }
    fun addPersonalWords(words: Collection<String>) {
        val s = HashSet(personalWords())
        if (s.addAll(words.map { it.lowercase() })) sp.edit().putStringSet("personal", s).apply()
    }
    fun clearPersonalWords() = sp.edit().remove("personal").apply()

    // ---- ergonomics
    var learning: Boolean get() = bool("learning", true); set(v) = setBool("learning", v)
    var freeze: Boolean get() = bool("freeze", false); set(v) = setBool("freeze", v)
    var keyScale: Float get() = flt("keyScale", 1f); set(v) = setFlt("keyScale", v)
    var keyHeight: Float get() = flt("keyHeight", 1f); set(v) = setFlt("keyHeight", v)
    /** Key width on its own (1 = as Key size gives it); the typing test can adjust it. */
    var keyWidth: Float get() = flt("keyWidth", 1f); set(v) = setFlt("keyWidth", v)

    // Key size belongs to a screen since build 46: a typing test on the folded phone used to resize
    // the unfolded one too. A screen without a size of its own has the one there used to be for all.
    fun keyScaleFor(postureId: String): Float = flt("keyScale_$postureId", keyScale)
    fun keyHeightFor(postureId: String): Float = flt("keyHeight_$postureId", keyHeight)
    fun keyWidthFor(postureId: String): Float = flt("keyWidth_$postureId", keyWidth)
    fun setKeyScaleFor(postureId: String, v: Float) = setFlt("keyScale_$postureId", v.coerceIn(0.8f, 1.3f))
    fun setKeyHeightFor(postureId: String, v: Float) = setFlt("keyHeight_$postureId", v.coerceIn(0.85f, 1.25f))
    fun setKeyWidthFor(postureId: String, v: Float) = setFlt("keyWidth_$postureId", v.coerceIn(0.85f, 1.25f))

    /** 0 = plain grid, 1 = default ergonomic fit, 1.6 = strongly sculpted. */
    var sculpt: Float get() = flt("sculpt", 1f); set(v) = setFlt("sculpt", v)
    /** Split layout: y sits on the left half, b on the right half (older setting, seeds splitRows). */
    var splitYLeft: Boolean get() = bool("splitYLeft", true); set(v) = setBool("splitYLeft", v)
    var splitBRight: Boolean get() = bool("splitBRight", true); set(v) = setBool("splitBRight", v)

    /** How many letters of each row (top, home, bottom) the left thumb types. */
    var splitRows: IntArray
        get() = intArrayOf(
            sp.getInt("split0", if (splitYLeft) 6 else 5),
            sp.getInt("split1", 5),
            sp.getInt("split2", if (splitBRight) 4 else 5),
        )
        set(v) = sp.edit().putInt("split0", v[0]).putInt("split1", v[1]).putInt("split2", v[2]).apply()
    /** Rows whose split letter (the last one on the left) is on both halves, for either thumb. */
    var splitShared: BooleanArray
        get() = booleanArrayOf(bool("share0", false), bool("share1", false), bool("share2", false))
        set(v) = sp.edit().putBoolean("share0", v[0]).putBoolean("share1", v[1]).putBoolean("share2", v[2]).apply()

    // Each screen (posture) keeps its own split: a typing test folded must not move letters on the
    // unfolded keyboard. A screen that never changed it starts from the shared setting above.
    fun splitRowsFor(postureId: String): IntArray {
        val g = splitRows
        return IntArray(3) { sp.getInt("split${it}_$postureId", g[it]) }
    }

    fun setSplitRowsFor(postureId: String, v: IntArray) {
        sp.edit().putInt("split0_$postureId", v[0]).putInt("split1_$postureId", v[1]).putInt("split2_$postureId", v[2]).apply()
    }

    fun splitSharedFor(postureId: String): BooleanArray {
        val g = splitShared
        return BooleanArray(3) { sp.getBoolean("share${it}_$postureId", g[it]) }
    }

    fun setSplitSharedFor(postureId: String, v: BooleanArray) {
        sp.edit().putBoolean("share0_$postureId", v[0]).putBoolean("share1_$postureId", v[1]).putBoolean("share2_$postureId", v[2]).apply()
    }
    var shapedBackground: Boolean get() = bool("shaped", true); set(v) = setBool("shaped", v)
    /** Keys as tiles that fill the space (true) or as separate keycaps fanned around the thumb (false). */
    var tileKeys: Boolean get() = bool("tileKeys", false); set(v) = setBool("tileKeys", v)
    /** Background: "pads" (one rounded pad per half, like a split desk keyboard) or "flow" (runs down to the navigation bar). */
    var backdrop: String get() = str("backdrop", "pads"); set(v) = setStr("backdrop", v)
    /** Baseplate: on = solid plate flush to all edges; off = app visible between pads. */
    var baseplate: Boolean get() = bool("baseplate", false); set(v) = setBool("baseplate", v)
    /** Converging rows: on = rows converge within the keys; off = parallel across keys. */
    var convergingRows: Boolean get() = bool("convergingRows", false); set(v) = setBool("convergingRows", v)
    /** Trapezoid key shape: on = tile polygons; off = separate rounded keycaps. */
    var trapezoidShape: Boolean get() = bool("trapezoidShape", false); set(v) = setBool("trapezoidShape", v)
    /** Vertical centre space bar. */
    var verticalCenterSpace: Boolean get() = bool("verticalCenterSpace", false); set(v) = setBool("verticalCenterSpace", v)

    /** Keys drawn as the freeform shapes fitted to the taps (only with keycaps, not tiles). */
    var freeform: Boolean get() = bool("freeform", false); set(v) = setBool("freeform", v)

    /**
     * Behind the keys: "pads" (a rounded pad per half), "flow" (runs down to the navigation bar)
     * or "solid" (one plate across the whole width). One choice for what used to be three switches.
     */
    var background: String
        get() = if (baseplate || !shapedBackground) "solid" else backdrop
        set(v) {
            baseplate = v == "solid"
            shapedBackground = true
            if (v != "solid") backdrop = v
        }
    /** Bumped whenever setup or settings change the geometry, so the keyboard reloads. */
    var ergoVersion: Int get() = sp.getInt("ergoVersion", 0); set(v) = sp.edit().putInt("ergoVersion", v).apply()
    fun bumpErgo() { ergoVersion = ergoVersion + 1 }

    fun modeFor(postureId: String, def: String): String = str("mode_$postureId", def)
    fun setModeFor(postureId: String, mode: String) {
        setStr("mode_$postureId", mode)
        if (!mode.startsWith("ONE_")) setStr("wide_$postureId", mode)
    }
    /** The two-thumb layout last chosen on a screen, for going back to it from a one-thumb one. */
    fun wideModeFor(postureId: String): String = str("wide_$postureId", modeFor(postureId, ""))
    /** The height left free under the keys, as builds before 46 kept it. Now it is in each saved layout (LayoutStore.savedReserve). */
    fun reserveMm(postureId: String): Float = flt("reserve_$postureId", 2f)

    // ---- dictation
    /** "gemini", "whisper", "google" or "gboard". */
    var dictEngine: String
        get() = str("dictEngine", if (geminiKey.isNotBlank()) "gemini" else "google")
        set(v) = setStr("dictEngine", v)
    var geminiKey: String get() = str("geminiKey", ""); set(v) = setStr("geminiKey", v.trim())
    var geminiModel: String get() = str("geminiModel", DEFAULT_GEMINI_MODEL); set(v) = setStr("geminiModel", v.trim())
    var oaiBase: String get() = str("oaiBase", GROQ_BASE); set(v) = setStr("oaiBase", v.trim().trimEnd('/'))
    var oaiKey: String get() = str("oaiKey", ""); set(v) = setStr("oaiKey", v.trim())
    var oaiSttModel: String get() = str("oaiStt", "whisper-large-v3-turbo"); set(v) = setStr("oaiStt", v.trim())
    var oaiChatModel: String get() = str("oaiChat", "openai/gpt-oss-20b"); set(v) = setStr("oaiChat", v.trim())
    var oaiCleanup: Boolean get() = bool("oaiCleanup", true); set(v) = setBool("oaiCleanup", v)
    /** "clean" or "verbatim". */
    var dictStyle: String get() = str("dictStyle", "clean"); set(v) = setStr("dictStyle", v)
    var dictionary: String get() = str("dictionary", ""); set(v) = setStr("dictionary", v)
    var autoStop: Boolean get() = bool("autoStop", false); set(v) = setBool("autoStop", v)
    var googleOnDevice: Boolean get() = bool("googleOnDevice", true); set(v) = setBool("googleOnDevice", v)
    var googlePolish: Boolean get() = bool("googlePolish", false); set(v) = setBool("googlePolish", v)

    // ---- appearance
    /** "dark", "light" or "system" (shown as Auto: follows the device). */
    var theme: String get() = str("theme", "dark"); set(v) = setStr("theme", v)
    /** Pure #000000 black (C-OLED) whenever the dark theme shows; never affects light. */
    var oledBlack: Boolean get() = bool("oledBlack", false); set(v) = setBool("oledBlack", v)
    /** "orange" or "dynamic" (Material You). */
    var accent: String get() = str("accent", "orange"); set(v) = setStr("accent", v)

    companion object {
        const val DEFAULT_ARC = "clip,emoji,voice,edit,layout"
        const val DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite"
        const val GROQ_BASE = "https://api.groq.com/openai/v1"
        const val OPENAI_BASE = "https://api.openai.com/v1"
    }

    // ---- added with the redesign (new keys only; everything above reads and writes as it always did)

    /** "moonstone" (lit from the thumb) or "pebble" (the keys Crescent had before). */
    var finish: String get() = str("finish", "moonstone"); set(v) = setStr("finish", v)
    /** The five tools on the arc, left to right (ids of keyboard.Tool). */
    var arcTools: String get() = str("arcTools", DEFAULT_ARC); set(v) = setStr("arcTools", v)
    /** How long space is held before the arc opens, ms. */
    var arcHoldMs: Int get() = sp.getInt("arcHold", 260); set(v) = sp.edit().putInt("arcHold", v).apply()
    var numberRow: Boolean get() = bool("numberRow", false); set(v) = setBool("numberRow", v)
    /**
     * Fitted keyboards are drawn to one standard (core.Even). Off, as it comes, every stone takes the size and the
     * place that this person's taps give its key. Build 49 had it on for everybody, under the name "evenKeys".
     */
    var evenKeys: Boolean get() = bool("evenByChoice", false); set(v) = setBool("evenByChoice", v)
    var cursorSlide: Boolean get() = bool("cursorSlide", true); set(v) = setBool("cursorSlide", v)
    var deleteSlide: Boolean get() = bool("deleteSlide", true); set(v) = setBool("deleteSlide", v)
    var emojiSuggestions: Boolean get() = bool("emojiSuggest", true); set(v) = setBool("emojiSuggest", v)
    var nextWord: Boolean get() = bool("nextWord", true); set(v) = setBool("nextWord", v)
    /** Swearing may be suggested, corrected to and swiped. Off, it is only ever typed. */
    var strongWords: Boolean get() = bool("strongWords", false); set(v) = setBool("strongWords", v)
    /** Hide copied passwords on the word line and never keep them. */
    var hideSensitive: Boolean get() = bool("hideSensitive", true); set(v) = setBool("hideSensitive", v)
    /** Unpinned clips are dropped after this many minutes; 0 keeps them until they are pushed out. */
    var clipKeepMinutes: Int get() = sp.getInt("clipKeep", 0); set(v) = sp.edit().putInt("clipKeep", v).apply()
    /** Vibration strength 1..100, or 0 for the phone's own keyboard tap. */
    var hapticLevel: Int get() = sp.getInt("hapticLevel", 0); set(v) = sp.edit().putInt("hapticLevel", v).apply()
    /** The skin tone picked for emoji that have one: 0 = none, 1..5. */
    var emojiTone: Int get() = sp.getInt("emojiTone", 0); set(v) = sp.edit().putInt("emojiTone", v).apply()
    var emojiRecent: String get() = str("emojiRecent", ""); set(v) = setStr("emojiRecent", v)
    /** Words taken off the suggestions for good (long press on one). */
    fun blockedWords(): Set<String> = sp.getStringSet("blocked", emptySet()) ?: emptySet()
    fun blockWord(w: String) {
        val s = HashSet(blockedWords())
        if (s.add(w.lowercase())) sp.edit().putStringSet("blocked", s).apply()
        val mine = HashSet(personalWords())
        if (mine.remove(w.lowercase())) sp.edit().putStringSet("personal", mine).apply()
    }
    fun unblockWord(w: String) {
        val s = HashSet(blockedWords())
        if (s.remove(w.lowercase())) sp.edit().putStringSet("blocked", s).apply()
    }
    fun unblockWords() = sp.edit().remove("blocked").apply()
    fun removePersonalWord(w: String) {
        val s = HashSet(personalWords())
        if (s.remove(w.lowercase())) sp.edit().putStringSet("personal", s).apply()
    }
    /** How tall the keyboard was on a screen, so the first frame already has the right height. */
    fun lastHeight(key: String): Int = sp.getInt("height_$key", 0)
    fun setLastHeight(key: String, px: Int) = sp.edit().putInt("height_$key", px).apply()
    /** Tips already shown (each only once). */
    fun seen(tip: String): Boolean = sp.getBoolean("seen_$tip", false)
    fun markSeen(tip: String) = sp.edit().putBoolean("seen_$tip", true).apply()

    // ---- addresses and phrases

    /** Email addresses typed into fields before, with how often (never from password fields). */
    fun rememberedEmails(): Map<String, Int> {
        val out = HashMap<String, Int>()
        try {
            val o = org.json.JSONObject(sp.getString("emails", "{}") ?: "{}")
            for (k in o.keys()) out[k] = o.optInt(k, 1)
        } catch (_: Exception) {
        }
        return out
    }

    fun rememberEmail(address: String) {
        val m = HashMap(rememberedEmails())
        val key = m.keys.firstOrNull { it.equals(address, ignoreCase = true) } ?: address
        m[key] = (m[key] ?: 0) + 1
        // keep the 20 most used
        val keep = m.entries.sortedByDescending { it.value }.take(20)
        val o = org.json.JSONObject()
        for ((k, v) in keep) o.put(k, v)
        sp.edit().putString("emails", o.toString()).apply()
    }

    fun forgetEmails() {
        sp.edit().remove("emails").apply()
    }

    /**
     * Logins from the autofill service (a password manager) as chips on the word line. Off: the
     * keyboard asks for none, and Android shows its own pop-up under the field instead.
     */
    var inlineAutofill: Boolean get() = bool("inlineAutofill", true); set(v) = setBool("inlineAutofill", v)

    /** What happened at the last few sign-in fields (newest first), shown in Settings. */
    fun autofillEvents(): List<String> =
        (sp.getString("autofillLog", "") ?: "").split('\n').filter { it.isNotBlank() }

    /** [replace]: the newest line is the same field's request, now answered. */
    fun noteAutofill(event: String, replace: Boolean = false) {
        val old = autofillEvents().let { if (replace && it.isNotEmpty()) it.drop(1) else it }
        val list = (listOf(event) + old).take(6)
        sp.edit().putString("autofillLog", list.joinToString("\n")).apply()
    }

    /** Set in Settings; the keyboard forgets its learned next words when it next opens. */
    var forgetPhrases: Boolean get() = bool("forgetPhrases", false); set(v) = setBool("forgetPhrases", v)
}
