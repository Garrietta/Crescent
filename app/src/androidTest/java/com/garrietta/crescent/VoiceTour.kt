package com.garrietta.crescent

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.dictation.AiException
import com.garrietta.crescent.dictation.AudioCapture
import com.garrietta.crescent.dictation.GeminiClient
import com.garrietta.crescent.dictation.OpenAiClient
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.random.Random

/** From voice to text, with a server of our own on the phone in place of Gemini, Whisper and the chat model. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class VoiceTour {
    private class Asked(val line: String, val headers: Map<String, String>, val body: ByteArray) {
        val text get() = String(body, Charsets.UTF_8)
        val json get() = JSONObject(text)
    }

    /** Writes down what it is asked, and says what it was told to say. */
    private class Ear : Closeable {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val answers = ConcurrentLinkedQueue<Pair<Int, String>>()
        val url = "http://127.0.0.1:${socket.localPort}"
        val asked = CopyOnWriteArrayList<Asked>()

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) try { socket.accept().use(::serve) } catch (_: IOException) {}
            }
        }

        fun will(code: Int, answer: String) { answers.add(code to answer) }

        private fun serve(s: Socket) {
            val input = BufferedInputStream(s.getInputStream())
            fun line(): String {
                val b = StringBuilder()
                while (true) {
                    val c = input.read()
                    if (c < 0 || c == '\n'.code) return b.toString()
                    if (c != '\r'.code) b.append(c.toChar())
                }
            }
            val first = line()
            val headers = HashMap<String, String>()
            while (true) {
                val l = line()
                if (l.isEmpty()) break
                headers[l.substringBefore(':').lowercase()] = l.substringAfter(':').trim()
            }
            val body = ByteArray(headers["content-length"]?.toInt() ?: 0)
            DataInputStream(input).readFully(body)
            asked.add(Asked(first, headers, body))
            val (code, answer) = answers.poll() ?: (500 to "nothing left to say")
            val out = answer.toByteArray()
            s.getOutputStream().apply {
                write("HTTP/1.1 $code Said\r\nContent-Type: application/json\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray())
                write(out)
                flush()
            }
        }

        override fun close() = socket.close()
    }

    private val d = Driver()
    private val p get() = Prefs(d.ctx)
    private lateinit var ear: Ear
    private val google = GeminiClient.base

    @Before fun ready() {
        ear = Ear()
        GeminiClient.base = ear.url + "/v1beta/models/"
    }

    @After fun put() {
        GeminiClient.base = google
        ear.close()
        d.reset()
    }

    private fun recording(bytes: Int) = File(d.ctx.cacheDir, "tour.wav").apply {
        writeBytes(AudioCapture.header(bytes) + Random(bytes).nextBytes(bytes))
    }

    private val hello = """{"candidates":[{"content":{"parts":[{"thought":true,"text":"let me see"},{"text":" Hello there. "}]}}]}"""

    @Test fun a_gemini() {
        // every way the sound's length can fall for its encoding
        for (n in listOf(48_000, 48_002, 48_004, 2_000_002)) {
            val wav = recording(n)
            ear.asked.clear()
            ear.will(200, hello)
            d.same("gemini, $n bytes: the answer, without what it was thinking", "Hello there.", GeminiClient.generate("key-1", "gemini-x", "Be tidy", "Before: «Hi “you”»", wav))
            val q = ear.asked.single()
            d.same("gemini, $n bytes: asked at the right place", "POST /v1beta/models/gemini-x:generateContent HTTP/1.1", q.line)
            d.same("gemini, $n bytes: with the key", "key-1", q.headers["x-goog-api-key"])
            val parts = q.json.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
            d.check("gemini, $n bytes: the sound arrives whole", Base64.decode(parts.getJSONObject(0).getJSONObject("inlineData").getString("data"), Base64.DEFAULT).contentEquals(wav.readBytes()))
            d.same("gemini, $n bytes: and what is round the cursor", "Before: «Hi “you”»", parts.getJSONObject(1).getString("text"))
        }
        d.finish()
    }

    @Test fun b_whenItGoesWrong() {
        fun asks(vararg answers: Pair<Int, String>): String {
            ear.asked.clear()
            for ((c, a) in answers) ear.will(c, a)
            return try { GeminiClient.generate("k", "m", "s", "u", null) } catch (e: AiException) { "failed: ${e.message}" }
        }
        d.same("a passing error is tried once more", "Hello there.", asks(503 to "busy", 200 to hello))
        d.same("twice in all", 2, ear.asked.size)
        d.same("a wrong key is said to be one", "failed: The API key wasn't accepted", asks(403 to "{}"))
        d.same("and not tried again", 1, ear.asked.size)
        d.same("a model that refuses the thinking setting is asked without it", "Hello there.",
            asks(400 to """{"error":{"message":"Thinking level is not supported for this model"}}""", 200 to hello))
        d.check("really without", "thinkingConfig" in ear.asked[0].text && "thinkingConfig" !in ear.asked[1].text)
        d.finish()
    }

    @Test fun c_whisper() {
        val wav = recording(64_002)
        ear.will(200, """{"text":" hello there "}""")
        d.same("whisper: the answer", "hello there", OpenAiClient.transcribe(ear.url + "/v1", "key-2", "whisper-x", wav, "Garrett, Crescent"))
        val q = ear.asked.single()
        d.same("whisper: asked at the right place", "POST /v1/audio/transcriptions HTTP/1.1", q.line)
        d.same("whisper: with the key", "Bearer key-2", q.headers["authorization"])
        val edge = q.headers.getValue("content-type").substringAfter("boundary=")
        val raw = String(q.body, Charsets.ISO_8859_1)
        val parts = raw.split("--$edge").drop(1)
        d.same("whisper: model, format, names, sound and the end", 5, parts.size)
        d.check("whisper: names it might hear", parts[2].contains("name=\"prompt\"") && parts[2].contains("Garrett, Crescent"))
        val sound = parts[3].substringAfter("\r\n\r\n").removeSuffix("\r\n").toByteArray(Charsets.ISO_8859_1)
        d.check("whisper: the sound arrives whole", sound.contentEquals(wav.readBytes()))
        d.same("whisper: closed as it should be", "--\r\n", parts[4])
        d.finish()
    }

    /** The microphone on the keyboard, two calls, and the words in the text; then a call that fails and is made again. */
    @Test fun d_fromTheKeyboard() {
        d.choose()
        d.sh("pm grant ${d.ctx.packageName} android.permission.RECORD_AUDIO")
        p.apply { dictEngine = "whisper"; oaiBase = ear.url + "/v1"; oaiKey = "key-3"; oaiCleanup = true; autoStop = false }
        try {
            d.folded()
            val a = d.lab()
            val f = d.focus(a, "text")
            fun speak() {
                d.tap(d.spot("MIC"))
                d.pause(1800)
                d.shot("voice_listening")
                d.tap(d.spot("DONE"))
            }
            ear.will(200, """{"text":"hello from the server"}""")
            ear.will(200, """{"choices":[{"message":{"content":"Hello from the server."}}]}""")
            speak()
            d.check("voice: what was said is in the text", d.until(15000) { f.text.toString().trim() == "Hello from the server." }) { "“${d.text(f)}”, ${d.notice()}" }
            d.same("voice: one call to hear it, one to tidy it", listOf("/v1/audio/transcriptions", "/v1/chat/completions"), ear.asked.map { it.line.split(' ')[1] })
            val heard = String(ear.asked.first().body, Charsets.ISO_8859_1).substringAfter("audio/wav\r\n\r\n")
            d.check("voice: over a second of sound was sent", heard.startsWith("RIFF") && heard.length > 32_000) { "${heard.length} bytes" }
            d.check("voice: the second was told what the first heard", ear.asked.last().text.contains("hello from the server"))

            d.clear(f)
            ear.asked.clear()
            ear.will(401, "{}")
            speak()
            for (i in 1..100) if (d.notice() == null) d.pause(150)
            d.same("voice: a call that fails says why, and offers another", "The API key wasn't accepted. Try again", d.notice())
            d.shot("voice_again")
            ear.will(200, """{"text":"second time lucky"}""")
            ear.will(500, "{}")
            ear.will(500, "{}")
            d.tap(d.spot("NOTICE"))
            d.check("voice: the same recording is sent again, and untidied is better than nothing", d.until(20000) { f.text.toString().trim() == "second time lucky" }) { "“${d.text(f)}”, ${d.notice()}" }
            d.check("voice: nothing of it stays behind", d.ctx.cacheDir.listFiles { x -> x.name.startsWith("voice-") }.isNullOrEmpty())
            d.onMain { a.finish() }
        } finally {
            p.apply { dictEngine = "google"; oaiKey = ""; oaiBase = Prefs.GROQ_BASE }
        }
        d.finish()
    }
}
