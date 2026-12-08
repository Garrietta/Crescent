package com.garrietta.crescent.dictation

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

class AiException(message: String) : IOException(message)

private fun readAll(c: HttpURLConnection): Pair<Int, String> {
    val code = c.responseCode
    val stream = if (code in 200..299) c.inputStream else c.errorStream
    val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
    return Pair(code, body)
}

private fun apiError(code: Int, body: String): String {
    val msg = try {
        val o = JSONObject(body)
        o.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() } ?: body
    } catch (e: Exception) {
        body
    }
    val short = msg.replace(Regex("\\s+"), " ").take(160)
    return when (code) {
        400 -> "Request rejected: $short"
        401, 403 -> "API key not accepted ($code)"
        404 -> "Model not found - check the model name in settings"
        429 -> "Rate limit reached, try again in a moment"
        else -> "Error $code: $short"
    }
}

/** Google Gemini (generativelanguage.googleapis.com) - audio in, clean text out, in one call. */
object GeminiClient {
    private const val BASE = "https://generativelanguage.googleapis.com/v1beta/models/"

    fun generate(apiKey: String, model: String, system: String, userText: String, wav: ByteArray?): String {
        try {
            return call(apiKey, model, system, userText, wav, withThinking = true)
        } catch (e: AiException) {
            // older/newer models may reject the thinking setting: retry once without it
            if (e.message?.contains("thinking", ignoreCase = true) == true || e.message?.startsWith("Request rejected") == true) {
                return call(apiKey, model, system, userText, wav, withThinking = false)
            }
            throw e
        }
    }

    private fun call(apiKey: String, model: String, system: String, userText: String, wav: ByteArray?, withThinking: Boolean): String {
        val parts = JSONArray()
        if (wav != null) {
            parts.put(JSONObject().put("inlineData", JSONObject()
                .put("mimeType", "audio/wav")
                .put("data", Base64.encodeToString(wav, Base64.NO_WRAP))))
        }
        parts.put(JSONObject().put("text", userText))
        val gen = JSONObject().put("temperature", 0.2)
        if (withThinking) {
            val level = if (model.contains("lite")) "minimal" else "low"
            gen.put("thinkingConfig", JSONObject().put("thinkingLevel", level))
        }
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", gen)

        val url = URL(BASE + URLEncoder.encode(model, "UTF-8") + ":generateContent")
        val c = url.openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 60000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("x-goog-api-key", apiKey)
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val (code, text) = readAll(c)
            if (code !in 200..299) throw AiException(apiError(code, text))
            val o = JSONObject(text)
            val cands = o.optJSONArray("candidates")
            if (cands == null || cands.length() == 0) {
                val reason = o.optJSONObject("promptFeedback")?.optString("blockReason") ?: ""
                if (reason.isNotBlank()) throw AiException("Blocked: $reason")
                return ""
            }
            val content = cands.getJSONObject(0).optJSONObject("content") ?: return ""
            val ps = content.optJSONArray("parts") ?: return ""
            val sb = StringBuilder()
            for (i in 0 until ps.length()) {
                val p = ps.getJSONObject(i)
                if (p.optBoolean("thought", false)) continue
                sb.append(p.optString("text", ""))
            }
            return sb.toString().trim()
        } finally {
            c.disconnect()
        }
    }
}

/** Any OpenAI-compatible API (Groq, OpenAI, local servers): Whisper-style transcription + chat clean-up. */
object OpenAiClient {

    fun transcribe(base: String, apiKey: String, model: String, wav: ByteArray, prompt: String): String {
        val boundary = "----crescent" + UUID.randomUUID().toString().replace("-", "")
        val out = ByteArrayOutputStream()
        fun field(name: String, value: String) {
            out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray(Charsets.UTF_8))
        }
        field("model", model)
        field("response_format", "json")
        if (prompt.isNotBlank()) field("prompt", prompt.take(800))
        out.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\nContent-Type: audio/wav\r\n\r\n".toByteArray(Charsets.UTF_8))
        out.write(wav)
        out.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))

        val c = URL("$base/audio/transcriptions").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 90000
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $apiKey")
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            c.outputStream.use { it.write(out.toByteArray()) }
            val (code, text) = readAll(c)
            if (code !in 200..299) throw AiException(apiError(code, text))
            return JSONObject(text).optString("text", "").trim()
        } finally {
            c.disconnect()
        }
    }

    fun chat(base: String, apiKey: String, model: String, system: String, user: String): String {
        val body = JSONObject()
            .put("model", model)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", user)))
        if (model.contains("gpt-oss")) body.put("reasoning_effort", "low")
        val c = URL("$base/chat/completions").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 60000
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $apiKey")
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val (code, text) = readAll(c)
            if (code !in 200..299) throw AiException(apiError(code, text))
            val choices = JSONObject(text).optJSONArray("choices") ?: return ""
            if (choices.length() == 0) return ""
            return choices.getJSONObject(0).optJSONObject("message")?.optString("content", "")?.trim() ?: ""
        } finally {
            c.disconnect()
        }
    }
}
