package com.garrietta.crescent.dictation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.garrietta.crescent.data.Prefs
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Voice typing, through one of four listeners:
 *  - gemini:  record, then Gemini writes it down clean;
 *  - whisper: record, then Whisper on Groq, OpenAI or a server of one's own, tidied by a chat model;
 *  - google:  Android's recogniser, on the phone when it can, with words as they are heard;
 *  - gboard:  hands over to Google's voice typing, which comes back by itself.
 *
 * With text selected, what is said is an instruction about it ("make this friendlier").
 * A recording is kept until it has become text, so a call that fails can simply be made again.
 */
class Dictation(private val context: Context, private val prefs: Prefs, private val host: Host) {

    interface Host {
        fun dictationState(state: State, line: String?)
        fun dictationLevel(level: Float)
        fun dictationResult(text: String, replaceSelection: Boolean)
        fun dictationContext(): DictationContext
        fun switchToVoiceIme(): Boolean
        fun requestMicPermission()
    }

    enum class State { IDLE, LISTENING, WORKING, ERROR }

    var state = State.IDLE; private set
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "voice-net") }
    private var generation = 0
    private var capture: AudioCapture? = null
    private var recognizer: SpeechRecognizer? = null
    private var around = DictationContext("", "", "", "")
    /** What is said is about the selected text. */
    private var instruct = false
    private var partial = ""
    /** The recording a failed call was about. */
    private var kept: File? = null

    init {
        // recordings a killed process left behind
        worker.execute { context.cacheDir.listFiles { f -> f.name.startsWith("voice-") }?.forEach { it.delete() } }
    }

    val active: Boolean get() = state == State.LISTENING || state == State.WORKING
    /** The last recording is still here and can be sent again. */
    val canRetry: Boolean get() = kept?.exists() == true && !active

    private fun engine(): String {
        val e = prefs.dictEngine
        if (e == "gemini" && prefs.geminiKey.isBlank()) return "google"
        if (e == "whisper" && (prefs.oaiKey.isBlank() || prefs.oaiBase.isBlank())) return "google"
        return e
    }

    fun start() {
        if (active) return
        drop()
        val e = engine()
        if (e == "gboard") {
            if (!host.switchToVoiceIme()) fail("Gboard's voice typing isn't on this phone")
            return
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            host.requestMicPermission()
            fail("Crescent needs the microphone for that")
            return
        }
        generation++
        around = host.dictationContext()
        instruct = around.selected.isNotBlank() && (e != "google" || prefs.geminiKey.isNotBlank())
        partial = ""
        if (e == "google") startRecognizer() else startCapture()
    }

    /** Stops listening and turns what was heard into text. */
    fun finish() {
        val c = capture
        if (c != null) {
            capture = null
            val my = generation
            tell(State.WORKING, "Writing it down")
            c.stop { wav ->
                if (my != generation) return@stop
                if (wav == null) tell(State.IDLE, null) else process(wav)
            }
            return
        }
        if (recognizer != null) {
            tell(State.WORKING, partial.ifBlank { "Finishing" })
            try { recognizer?.stopListening() } catch (_: Exception) {}
        }
    }

    fun cancel() {
        generation++
        capture?.cancel()
        capture = null
        recognizer?.let {
            try { it.cancel() } catch (_: Exception) {}
            try { it.destroy() } catch (_: Exception) {}
        }
        recognizer = null
        drop()
        if (state != State.IDLE) tell(State.IDLE, null)
    }

    /** Sends the last recording again. */
    fun retry() {
        val wav = kept ?: return
        if (active || !wav.exists()) return
        generation++
        process(wav)
    }

    fun release() {
        cancel()
        worker.shutdownNow()
    }

    private fun drop() {
        kept?.delete()
        kept = null
    }

    private fun tell(s: State, line: String?) {
        state = s
        host.dictationState(s, line)
    }

    private fun fail(why: String) {
        tell(State.ERROR, why)
        main.postDelayed({ if (state == State.ERROR) state = State.IDLE }, 100)
    }

    // ------------------------------------------------------------------ recording, then a call

    private fun startCapture() {
        val c = AudioCapture(File(context.cacheDir, "voice-$generation.wav"), host::dictationLevel,
            onSilence = { if (capture != null) finish() }, onLimit = { if (capture != null) finish() })
        c.autoStopAfterSilence = prefs.autoStop
        if (!c.start()) {
            fail("The microphone is busy")
            return
        }
        capture = c
        tell(State.LISTENING, listening())
    }

    private fun listening() = if (instruct) "Say what to do with it" else "Listening"

    private fun process(wav: File) {
        kept = wav
        val my = generation
        val gemini = engine() == "gemini"
        val c = around
        val cmd = instruct
        tell(State.WORKING, if (cmd) "Changing it" else "Writing it down")
        worker.execute {
            val r = runCatching { if (gemini) viaGemini(wav, c, cmd) else viaWhisper(wav, c, cmd) }
            main.post {
                if (my != generation) return@post
                r.onSuccess {
                    drop()
                    deliver(it, cmd)
                }
                r.onFailure { fail(it.message ?: "That didn't work") }
            }
        }
    }

    private fun viaGemini(wav: File, c: DictationContext, cmd: Boolean): String {
        val system = if (cmd) Prompts.commandSystem(prefs.dictionary) else Prompts.dictationSystem(prefs.dictStyle, prefs.dictionary)
        val user = (if (cmd) Prompts.commandBlock(c) else Prompts.contextBlock(c)) + "\nThe audio is the user's speech. Return only the text to insert."
        return GeminiClient.generate(prefs.geminiKey, prefs.geminiModel, system, user, wav)
    }

    private fun viaWhisper(wav: File, c: DictationContext, cmd: Boolean): String {
        val hint = (c.before.takeLast(200) + " " + prefs.dictionary.replace('\n', ',')).trim()
        val raw = OpenAiClient.transcribe(prefs.oaiBase, prefs.oaiKey, prefs.oaiSttModel, wav, hint)
        val chat = prefs.oaiChatModel
        if (raw.isBlank() || chat.isBlank()) return raw
        if (cmd) return OpenAiClient.chat(prefs.oaiBase, prefs.oaiKey, chat, Prompts.commandSystem(prefs.dictionary), Prompts.commandBlock(c) + "\nSpoken instruction: «$raw»")
        if (!prefs.oaiCleanup) return raw
        return try {
            OpenAiClient.chat(prefs.oaiBase, prefs.oaiKey, chat, Prompts.polishSystem(prefs.dictStyle, prefs.dictionary), Prompts.contextBlock(c) + "\nRaw transcript: «$raw»")
        } catch (_: AiException) {
            raw // it was heard; that is what matters
        }
    }

    // ------------------------------------------------------------------ Android's recogniser

    private fun startRecognizer() {
        val sr = try {
            if (prefs.googleOnDevice && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            else if (SpeechRecognizer.isRecognitionAvailable(context)) SpeechRecognizer.createSpeechRecognizer(context)
            else null
        } catch (_: Exception) {
            null
        }
        if (sr == null) {
            fail("This phone has nothing that listens. Choose another in Voice")
            return
        }
        recognizer = sr
        val my = generation
        fun heard(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { if (my == generation) tell(State.LISTENING, listening()) }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { if (my == generation) host.dictationLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { if (my == generation && state == State.LISTENING) tell(State.WORKING, partial.ifBlank { "Finishing" }) }

            override fun onError(error: Int) {
                if (my != generation) return
                letGo()
                if (partial.isNotBlank()) {
                    heardAll(partial)
                    return
                }
                fail(when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "No connection"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Crescent needs the microphone for that"
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Its language pack is missing. Switch off “Listen on the phone” in Voice"
                    else -> "The phone's listener stopped ($error)"
                })
            }

            override fun onResults(results: Bundle?) {
                if (my != generation) return
                val text = heard(results) ?: partial
                letGo()
                heardAll(text)
            }

            override fun onPartialResults(results: Bundle?) {
                if (my != generation) return
                val p = heard(results) ?: return
                if (p.isNotBlank()) {
                    partial = p
                    host.dictationState(state, p)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val quiet = if (prefs.autoStop) 1800L else 4000L
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            .putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
            .putExtra("android.speech.extra.DICTATION_MODE", true)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, quiet)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, quiet * 3 / 4)
        tell(State.LISTENING, listening())
        try {
            sr.startListening(intent)
        } catch (_: Exception) {
            letGo()
            fail("The phone's listener didn't start")
        }
    }

    private fun letGo() {
        recognizer?.let { try { it.destroy() } catch (_: Exception) {} }
        recognizer = null
    }

    private fun heardAll(text: String) {
        if (text.isBlank()) {
            fail("Didn't catch that")
            return
        }
        val key = prefs.geminiKey
        val cmd = instruct
        if (key.isBlank() || (!cmd && !prefs.googlePolish)) {
            deliver(text, false)
            return
        }
        val my = generation
        val c = around
        tell(State.WORKING, if (cmd) "Changing it" else "Tidying it")
        worker.execute {
            val r = runCatching {
                if (cmd) GeminiClient.generate(key, prefs.geminiModel, Prompts.commandSystem(prefs.dictionary), Prompts.commandBlock(c) + "\nSpoken instruction: «$text»", null)
                else GeminiClient.generate(key, prefs.geminiModel, Prompts.polishSystem(prefs.dictStyle, prefs.dictionary), Prompts.contextBlock(c) + "\nRaw transcript: «$text»", null)
            }
            main.post {
                if (my != generation) return@post
                r.onSuccess { deliver(it, cmd) }
                // not tidied is still written
                r.onFailure { if (cmd) fail(it.message ?: "That didn't work") else deliver(text, false) }
            }
        }
    }

    private fun deliver(text: String, replaceSelection: Boolean) {
        val clean = text.trim().removeSurrounding("«", "»").removeSurrounding("\"").trim()
        if (clean.isBlank()) {
            fail("Didn't catch that")
            return
        }
        tell(State.IDLE, null)
        host.dictationResult(clean, replaceSelection)
    }
}
