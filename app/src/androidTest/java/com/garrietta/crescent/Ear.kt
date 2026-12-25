package com.garrietta.crescent

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * A server on the phone itself, in place of Gemini, Whisper and Groq: writes down what it is asked,
 * and says what it was told to say.
 */
class Ear : Closeable {
    class Asked(val line: String, val headers: Map<String, String>, val body: ByteArray) {
        val path get() = line.split(' ')[1]
        val text get() = String(body, Charsets.UTF_8)
        val json get() = JSONObject(text)
    }

    private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val answers = ConcurrentLinkedQueue<Pair<Int, String>>()
    val url = "http://127.0.0.1:${socket.localPort}"
    /** Where Gemini would be. */
    val gemini = "$url/v1beta/models/"
    /** Where a service that speaks OpenAI's language would be. */
    val openAi = "$url/v1"
    val asked = CopyOnWriteArrayList<Asked>()

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) try { socket.accept().use(::serve) } catch (_: IOException) {}
        }
    }

    fun will(code: Int, answer: String) { answers.add(code to answer) }
    /** Forgets what it was still going to say. */
    fun quiet() = answers.clear()

    /** Gemini's way of saying [text], thinking aloud first. */
    fun willAsGemini(text: String) = will(200, JSONObject().put("candidates", JSONArray().put(JSONObject().put("content", JSONObject().put("parts",
        JSONArray().put(JSONObject().put("thought", true).put("text", "let me see")).put(JSONObject().put("text", text)))))).toString())

    /** A chat model's. */
    fun willAsChat(text: String) = will(200, JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", text)))).toString())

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
