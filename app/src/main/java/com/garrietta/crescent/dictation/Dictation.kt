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
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Voice typing with four engines:
 * - gemini:  record -> Gemini (audio understanding) -> clean text. Wispr Flow-style.
 * - whisper: record -> Whisper on Groq/OpenAI -> optional LLM clean-up.
 * - google:  Android's speech recogniser (on-device when available, free, live
 *            partial results) with optional Gemini polish.
 * - gboard:  hands off to Google's own voice typing and returns automatically.
 *
 * If text is selected when dictation starts, the speech is treated as an
 * instruction to rewrite the selection ("make this friendlier", "translate to French").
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
    private val worker = Executors.newSingleThreadExecutor()
    private var generation = 0
    private var capture: AudioCapture? = null
    private var recognizer: SpeechRecognizer? = null
    private var ctx: DictationContext? = null
    private var commandMode = false
    private var partial = ""

    val active: Boolean get() = state == State.LISTENING || state == State.WORKING

    private fun engine(): String {
        val e = prefs.dictEngine
        if (e == "gemini" && prefs.geminiKey.isBlank()) return "google"
        if (e == "whisper" && prefs.oaiKey.isBlank()) return "google"
        return e
    }

    fun engineLabel(): String = when (engine()) {
        "gemini" -> "Gemini"
        "whisper" -> "Whisper"
        "gboard" -> "Google voice typing"
        else -> "Google speech"
    }

    fun start() {
        if (active) return
        val e = engine()
        if (e == "gboard") {
            if (!host.switchToVoiceIme()) fail("Google voice typing isn't available - enable Gboard or pick another engine")
            return
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            host.requestMicPermission()
            fail("Allow the microphone in Crescent's settings")
            return
        }
        generation++
        ctx = host.dictationContext()
        commandMode = ctx?.selected?.isNotBlank() == true && (e != "google" || prefs.geminiKey.isNotBlank())
        partial = ""
        if (e == "google") startRecognizer() else startCapture()
    }

    /** Stop listening and turn what was heard into text. */
    fun finish() {
        when {
            capture != null -> {
                val wav = capture?.stop()
                capture = null
                if (wav == null) {
                    setState(State.IDLE, null)
                    return
                }
                process(wav)
            }
            recognizer != null -> {
                setState(State.WORKING, "Finishing…")
                try { recognizer?.stopListening() } catch (_: Exception) {}
            }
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
        if (state != State.IDLE) setState(State.IDLE, null)
    }

    fun toggle() {
        if (state == State.LISTENING) finish() else if (state != State.WORKING) start()
    }

    fun release() {
        cancel()
        worker.shutdownNow()
    }

    private fun setState(s: State, line: String?) {
        state = s
        host.dictationState(s, line)
    }

    private fun fail(msg: String) {
        state = State.ERROR
        host.dictationState(State.ERROR, msg)
        main.postDelayed({ if (state == State.ERROR) setState(State.IDLE, null) }, 3500)
    }

    // ------------------------------------------------------------------ recorded engines

    private fun startCapture() {
        val cap = AudioCapture(
            onLevel = { host.dictationLevel(it) },
            onSilence = { if (capture != null) finish() },
            onLimit = { if (capture != null) finish() },
        )
        cap.autoStopAfterSilence = prefs.autoStop
        if (!cap.start()) {
            fail("Couldn't open the microphone")
            return
        }
        capture = cap
        setState(State.LISTENING, if (commandMode) "Say what to do with the selection…" else "Listening · ${engineLabel()}")
    }

    private fun process(wav: ByteArray) {
        val gen = generation
        val e = engine()
        val c = ctx ?: DictationContext("", "", "", "")
        val cmd = commandMode
        setState(State.WORKING, if (e == "gemini") "Writing with Gemini…" else "Transcribing…")
        worker.execute {
            val result: Result<String> = try {
                Result.success(if (e == "gemini") viaGemini(wav, c, cmd) else viaWhisper(wav, c, cmd))
            } catch (ex: Exception) {
                Result.failure(ex)
            }
            main.post {
                if (gen != generation) return@post
                result.fold(
                    onSuccess = { deliver(it, cmd) },
                    onFailure = { fail(it.message ?: "Dictation failed") },
                )
            }
        }
    }

    private fun viaGemini(wav: ByteArray, c: DictationContext, cmd: Boolean): String {
        val system = if (cmd) Prompts.commandSystem(prefs.dictionary) else Prompts.dictationSystem(prefs.dictStyle, prefs.dictionary)
        val user = (if (cmd) Prompts.commandBlock(c) else Prompts.contextBlock(c)) +
            "\nThe audio is the user's speech. Return only the text to insert."
        return GeminiClient.generate(prefs.geminiKey, prefs.geminiModel, system, user, wav)
    }

    private fun viaWhisper(wav: ByteArray, c: DictationContext, cmd: Boolean): String {
        val words = prefs.dictionary.replace('\n', ',')
        val hint = (c.before.takeLast(200) + " " + words).trim()
        val raw = OpenAiClient.transcribe(prefs.oaiBase, prefs.oaiKey, prefs.oaiSttModel, wav, hint)
        if (raw.isBlank()) return ""
        val chatModel = prefs.oaiChatModel
        if (chatModel.isBlank()) return raw
        if (cmd) {
            return OpenAiClient.chat(prefs.oaiBase, prefs.oaiKey, chatModel, Prompts.commandSystem(prefs.dictionary),
                Prompts.commandBlock(c) + "\nSpoken instruction: «$raw»")
        }
        if (!prefs.oaiCleanup) return raw
        return OpenAiClient.chat(prefs.oaiBase, prefs.oaiKey, chatModel, Prompts.polishSystem(prefs.dictStyle, prefs.dictionary),
            Prompts.contextBlock(c) + "\nRaw transcript: «$raw»")
    }

    // ------------------------------------------------------------------ Android speech recogniser

    private fun startRecognizer() {
        val sr = try {
            if (prefs.googleOnDevice && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else if (SpeechRecognizer.isRecognitionAvailable(context)) {
                SpeechRecognizer.createSpeechRecognizer(context)
            } else null
        } catch (e: Exception) {
            null
        }
        if (sr == null) {
            fail("No speech recogniser on this phone - add a Gemini key or use Gboard")
            return
        }
        recognizer = sr
        val gen = generation
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (gen == generation) setState(State.LISTENING, "Listening…")
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {
                if (gen == generation) host.dictationLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                if (gen == generation && state == State.LISTENING) setState(State.WORKING, partial.ifBlank { "…" })
            }
            override fun onError(error: Int) {
                if (gen != generation) return
                releaseRecognizer()
                if (partial.isNotBlank()) {
                    finishGoogle(partial)
                    return
                }
                fail(when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network problem"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission needed"
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                        "Language pack missing - turn off on-device in settings"
                    else -> "Speech recogniser error $error"
                })
            }
            override fun onResults(results: Bundle?) {
                if (gen != generation) return
                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val text = list?.firstOrNull() ?: partial
                releaseRecognizer()
                finishGoogle(text)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                if (gen != generation) return
                val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val p = list?.firstOrNull() ?: return
                if (p.isNotBlank()) {
                    partial = p
                    host.dictationState(state, p)
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
            putExtra("android.speech.extra.DICTATION_MODE", true)
            if (prefs.autoStop) {
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
            } else {
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)
            }
        }
        setState(State.LISTENING, if (commandMode) "Say what to do with the selection…" else "Listening · ${engineLabel()}")
        try {
            sr.startListening(intent)
        } catch (e: Exception) {
            releaseRecognizer()
            fail("Couldn't start speech recognition")
        }
    }

    private fun releaseRecognizer() {
        recognizer?.let { try { it.destroy() } catch (_: Exception) {} }
        recognizer = null
    }

    private fun finishGoogle(text: String) {
        if (text.isBlank()) {
            fail("Didn't catch that")
            return
        }
        val key = prefs.geminiKey
        val cmd = commandMode
        if (key.isBlank() || (!cmd && !prefs.googlePolish)) {
            deliver(text, false)
            return
        }
        val gen = generation
        val c = ctx ?: DictationContext("", "", "", "")
        setState(State.WORKING, if (cmd) "Editing with Gemini…" else "Polishing…")
        worker.execute {
            val result: Result<String> = try {
                val out = if (cmd) {
                    GeminiClient.generate(key, prefs.geminiModel, Prompts.commandSystem(prefs.dictionary),
                        Prompts.commandBlock(c) + "\nSpoken instruction: «$text»", null)
                } else {
                    GeminiClient.generate(key, prefs.geminiModel, Prompts.polishSystem(prefs.dictStyle, prefs.dictionary),
                        Prompts.contextBlock(c) + "\nRaw transcript: «$text»", null)
                }
                Result.success(out)
            } catch (ex: Exception) {
                Result.failure(ex)
            }
            main.post {
                if (gen != generation) return@post
                result.fold(
                    onSuccess = { deliver(it, cmd) },
                    // polishing failed: still insert what was heard
                    onFailure = { if (cmd) fail(it.message ?: "Edit failed") else deliver(text, false) },
                )
            }
        }
    }

    private fun deliver(text: String, replaceSelection: Boolean) {
        val clean = text.trim().removeSurrounding("«", "»").removeSurrounding("\"").trim()
        setState(State.IDLE, null)
        if (clean.isBlank()) {
            fail("Didn't catch that")
            return
        }
        host.dictationResult(clean, replaceSelection)
    }
}
