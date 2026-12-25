package com.garrietta.crescent.dictation

import android.util.Base64
import android.util.Base64OutputStream
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/** A call that didn't work, in words for a person. [passing]: the same call may well work in a moment. */
class AiException(message: String, val passing: Boolean = false) : IOException(message)

/** One request, sent from memory or straight from a file, so a long recording is never held whole. */
private class Call(private val url: String, private val headers: Map<String, String>, private val readMs: Int, private val length: Long, private val body: (OutputStream) -> Unit) {

    fun send(): String {
        try {
            return once()
        } catch (e: AiException) {
            if (!e.passing) throw e
        } catch (_: IOException) {
            // the connection broke
        }
        Thread.sleep(AGAIN_MS)
        return try {
            once()
        } catch (e: AiException) {
            throw e
        } catch (e: java.net.UnknownHostException) {
            throw AiException("No connection", true)
        } catch (e: java.net.SocketTimeoutException) {
            throw AiException("No answer in time", true)
        } catch (e: IOException) {
            throw AiException("The connection broke", true)
        }
    }

    private fun once(): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 12000
            c.readTimeout = readMs
            c.doOutput = true
            c.setFixedLengthStreamingMode(length)
            for ((k, v) in headers) c.setRequestProperty(k, v)
            c.outputStream.use(body)
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw AiException(explain(code, text), code == 429 || code >= 500)
            return text
        } finally {
            c.disconnect()
        }
    }

    private fun explain(code: Int, body: String): String {
        val said = try {
            JSONObject(body).optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() } ?: body
        } catch (_: Exception) {
            body
        }.replace(Regex("\\s+"), " ").take(160)
        return when (code) {
            400 -> "Request rejected: $said"
            401, 403 -> "The API key wasn't accepted"
            404 -> "There is no model by that name. Check it in Voice"
            429 -> "Too many requests for now"
            else -> "The service answered $code"
        }
    }

    private companion object {
        const val AGAIN_MS = 700L
    }
}

private fun json(url: String, headers: Map<String, String>, readMs: Int, body: JSONObject): String {
    val bytes = body.toString().toByteArray(Charsets.UTF_8)
    return Call(url, headers + ("Content-Type" to "application/json; charset=utf-8"), readMs, bytes.size.toLong()) { it.write(bytes) }.send()
}

/** Google Gemini (generativelanguage.googleapis.com): sound in, clean text out, in one call. */
object GeminiClient {
    /** Somewhere else only in the tests. */
    internal var base = "https://generativelanguage.googleapis.com/v1beta/models/"
    private const val SOUND = "@sound@"

    fun generate(apiKey: String, model: String, system: String, userText: String, wav: File?): String = try {
        call(apiKey, model, system, userText, wav, thinking = true)
    } catch (e: AiException) {
        // some models refuse the thinking setting: once more without it
        if (e.message?.contains("thinking", ignoreCase = true) != true && e.message?.startsWith("Request rejected") != true) throw e
        call(apiKey, model, system, userText, wav, thinking = false)
    }

    private fun call(apiKey: String, model: String, system: String, userText: String, wav: File?, thinking: Boolean): String {
        val parts = JSONArray()
        if (wav != null) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "audio/wav").put("data", SOUND)))
        parts.put(JSONObject().put("text", userText))
        val how = JSONObject().put("temperature", 0.2)
        if (thinking) how.put("thinkingConfig", JSONObject().put("thinkingLevel", if (model.contains("lite")) "minimal" else "low"))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", how)
        val url = base + URLEncoder.encode(model, "UTF-8") + ":generateContent"
        val headers = mapOf("x-goog-api-key" to apiKey)
        val text = if (wav == null) json(url, headers, 60000, body) else {
            // the sound goes where its placeholder is, encoded on its way out
            val whole = body.toString()
            val at = whole.indexOf(SOUND)
            val head = whole.substring(0, at).toByteArray(Charsets.UTF_8)
            val tail = whole.substring(at + SOUND.length).toByteArray(Charsets.UTF_8)
            val coded = (wav.length() + 2) / 3 * 4
            Call(url, headers + ("Content-Type" to "application/json; charset=utf-8"), 60000, head.size + coded + tail.size) { out ->
                out.write(head)
                Base64OutputStream(out, Base64.NO_WRAP or Base64.NO_CLOSE).use { b -> wav.inputStream().use { it.copyTo(b, 24 * 1024) } }
                out.write(tail)
            }.send()
        }
        val o = JSONObject(text)
        val first = o.optJSONArray("candidates")?.optJSONObject(0)
        if (first == null) {
            val why = o.optJSONObject("promptFeedback")?.optString("blockReason") ?: ""
            if (why.isNotBlank()) throw AiException("Gemini wouldn't answer that ($why)")
            return ""
        }
        val said = first.optJSONObject("content")?.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until said.length()) {
            val p = said.getJSONObject(i)
            if (!p.optBoolean("thought", false)) sb.append(p.optString("text", ""))
        }
        return sb.toString().trim()
    }
}

/** Any service that speaks OpenAI's language (Groq, OpenAI, one of your own): Whisper transcription, and chat to tidy it. */
object OpenAiClient {

    fun transcribe(base: String, apiKey: String, model: String, wav: File, prompt: String): String {
        val edge = "----crescent" + UUID.randomUUID().toString().replace("-", "")
        val sb = StringBuilder()
        fun field(name: String, value: String) { sb.append("--$edge\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n") }
        field("model", model)
        field("response_format", "json")
        if (prompt.isNotBlank()) field("prompt", prompt.take(800))
        sb.append("--$edge\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\nContent-Type: audio/wav\r\n\r\n")
        val head = sb.toString().toByteArray(Charsets.UTF_8)
        val tail = "\r\n--$edge--\r\n".toByteArray(Charsets.UTF_8)
        val headers = mapOf("Authorization" to "Bearer $apiKey", "Content-Type" to "multipart/form-data; boundary=$edge")
        val text = Call("$base/audio/transcriptions", headers, 90000, head.size + wav.length() + tail.size) { out ->
            out.write(head)
            wav.inputStream().use { it.copyTo(out, 32 * 1024) }
            out.write(tail)
        }.send()
        return JSONObject(text).optString("text", "").trim()
    }

    fun chat(base: String, apiKey: String, model: String, system: String, user: String): String {
        val body = JSONObject()
            .put("model", model)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", user)))
        if (model.contains("gpt-oss")) body.put("reasoning_effort", "low")
        val text = json("$base/chat/completions", mapOf("Authorization" to "Bearer $apiKey"), 60000, body)
        return JSONObject(text).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content", "")?.trim() ?: ""
    }
}
