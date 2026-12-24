package com.garrietta.crescent

import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.core.TuneAdvisor
import com.garrietta.crescent.dictation.AiException
import com.garrietta.crescent.dictation.GeminiClient
import com.garrietta.crescent.dictation.OpenAiClient

/**
 * The AI layout review, over the same Gemini / Groq (OpenAI-compatible) keys and clients as
 * dictation. [TuneAdvisor] builds what is sent (layout geometry and per-key statistics only, no
 * text) and validates what comes back; this only picks the provider and makes the call.
 */
object AiTuner {
    /** Automatic reviews: at most one a day, and only after this many new letter taps. */
    const val AUTO_MIN_TAPS = 400
    const val AUTO_EVERY_MS = 20L * 60 * 60 * 1000
    /** After a failed automatic review, wait this long before trying again. */
    const val RETRY_MS = 3L * 60 * 60 * 1000

    enum class Provider(val label: String) { GEMINI("Gemini"), GROQ("Groq") }

    /** The provider the review will use, or null when no key is set for it. */
    fun provider(prefs: Prefs): Provider? {
        val gemini = prefs.geminiKey.isNotBlank()
        val groq = prefs.oaiKey.isNotBlank() && prefs.oaiBase.isNotBlank()
        return when (prefs.aiTuneProvider) {
            "gemini" -> if (gemini) Provider.GEMINI else null
            "groq" -> if (groq) Provider.GROQ else null
            else -> if (gemini) Provider.GEMINI else if (groq) Provider.GROQ else null
        }
    }

    /** A short status for Settings: which key the review uses, or what is missing. */
    fun providerStatus(prefs: Prefs): String {
        val p = provider(prefs)
        return when {
            p == Provider.GEMINI -> "Uses your Gemini key (${prefs.geminiModel})."
            p == Provider.GROQ -> "Uses your Groq / OpenAI-compatible key (${chatModel(prefs)})."
            prefs.aiTuneProvider == "gemini" -> "Add a Gemini API key under Voice & AI dictation."
            prefs.aiTuneProvider == "groq" -> "Add a Groq API key under Voice & AI dictation."
            else -> "Add a Gemini or Groq API key under Voice & AI dictation to use this."
        }
    }

    private fun chatModel(prefs: Prefs) = prefs.oaiChatModel.ifBlank { "openai/gpt-oss-20b" }

    /** Runs the review (network: call off the main thread). Throws [AiException] on failure. */
    fun review(prefs: Prefs, snapshot: TuneAdvisor.Snapshot): TuneAdvisor.Advice {
        val p = provider(prefs) ?: throw AiException("No AI key set")
        if (snapshot.keys.none { maxOf(it.taps, it.testTaps) >= TuneAdvisor.MIN_TAPS }) {
            throw AiException("Not enough typing on this layout yet - run a typing test or keep typing, then try again")
        }
        val system = TuneAdvisor.systemPrompt()
        val user = TuneAdvisor.payload(snapshot)
        val reply = when (p) {
            Provider.GEMINI -> GeminiClient.generate(prefs.geminiKey, prefs.geminiModel, system, user, null)
            Provider.GROQ -> OpenAiClient.chat(prefs.oaiBase, prefs.oaiKey, chatModel(prefs), system, user)
        }
        if (reply.isBlank()) throw AiException("The model gave no answer")
        return TuneAdvisor.parse(reply, snapshot)
    }

    /** "keyScale=1.05;sculpt=1.2" <-> map, for suggestions waiting in Settings. */
    fun encodeSettings(advice: TuneAdvisor.Advice, postureId: String? = null): String {
        val parts = advice.settings.map { "${it.key}=${it.value}" }.toMutableList()
        for ((h, d) in advice.shifts) parts.add("shift$h=${d[0]},${d[1]}")
        if (advice.splitRows != null || advice.shifts.isNotEmpty()) {
            advice.splitRows?.let { parts.add("splitRows=${it.joinToString(",")}") }
            // a split or a shift belongs to the screen it was reviewed on
            if (postureId != null) parts.add("posture=$postureId")
        }
        return parts.joinToString(";")
    }

    /** Whole-half shifts in suggestions ("shift0=dx,dy"): thumb -> {dx, dy}. */
    fun shiftsOf(settings: Map<String, String>): Map<Int, DoubleArray> {
        val out = LinkedHashMap<Int, DoubleArray>()
        for (h in 0..1) {
            val v = settings["shift$h"]?.split(",")?.mapNotNull { it.trim().toDoubleOrNull() } ?: continue
            if (v.size == 2) out[h] = doubleArrayOf(v[0], v[1])
        }
        return out
    }

    /** "Left half: left 3.5, up 0.4 mm" style description of a shift. */
    fun describeShift(h: Int, d: DoubleArray, split: Boolean = true): String {
        val parts = ArrayList<String>()
        if (kotlin.math.abs(d[0]) >= 0.05) parts.add((if (d[0] > 0) "right " else "left ") + String.format(java.util.Locale.US, "%.1f", kotlin.math.abs(d[0])))
        if (kotlin.math.abs(d[1]) >= 0.05) parts.add((if (d[1] > 0) "up " else "down ") + String.format(java.util.Locale.US, "%.1f", kotlin.math.abs(d[1])))
        val who = if (!split) "Whole keyboard" else if (h == 0) "Left half" else "Right half"
        return "$who: ${parts.joinToString(", ")} mm"
    }

    fun decodeSettings(s: String): Map<String, String> =
        s.split(";").mapNotNull { p -> p.split("=", limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()

    /** Applies size / shape / split suggestions to the settings (re-solves the layout); a split goes to its screen. */
    fun applySettings(prefs: Prefs, settings: Map<String, String>, postureId: String): Int {
        var n = 0
        settings["keyScale"]?.toFloatOrNull()?.let { prefs.keyScale = it.coerceIn(0.8f, 1.3f); n++ }
        settings["keyHeight"]?.toFloatOrNull()?.let { prefs.keyHeight = it.coerceIn(0.85f, 1.25f); n++ }
        settings["keyWidth"]?.toFloatOrNull()?.let { prefs.keyWidth = it.coerceIn(0.85f, 1.25f); n++ }
        settings["sculpt"]?.toFloatOrNull()?.let { prefs.sculpt = it.coerceIn(0f, 1.6f); n++ }
        settings["splitRows"]?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == 3 }?.let {
            prefs.setSplitRowsFor(settings["posture"] ?: postureId, it.toIntArray())
            n++
        }
        if (n > 0) prefs.bumpErgo()
        return n
    }

    /** "e ↑0.4 ←0.2 mm" style description of a key move, for Settings. */
    fun describeMove(label: Char, d: DoubleArray): String {
        val parts = ArrayList<String>()
        if (kotlin.math.abs(d[1]) >= 0.05) parts.add((if (d[1] > 0) "up " else "down ") + String.format(java.util.Locale.US, "%.1f", kotlin.math.abs(d[1])))
        if (kotlin.math.abs(d[0]) >= 0.05) parts.add((if (d[0] > 0) "right " else "left ") + String.format(java.util.Locale.US, "%.1f", kotlin.math.abs(d[0])))
        return "$label: ${parts.joinToString(", ")} mm"
    }
}
