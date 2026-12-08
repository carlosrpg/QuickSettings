package com.carlosrpg.cherry.quicksettings.agent

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/** One function call the model asked for. [id] is echoed back with the result when the model sent one. */
data class ToolCall(val name: String, val args: JSONObject, val id: String?)

/** The API refused the request: [status] 400 to 404 is usually the key or the model id, 429 and 5xx a busy model or a used-up quota. */
class GeminiException(val status: Int, message: String) : IOException(message) {
    val busy get() = status == 429 || status >= 500
}

/** The generateContent REST call, with function calling. Blocking: call off the main thread. */
object Gemini {
    fun requestBody(system: String, contents: JSONArray, tools: JSONArray): JSONObject = JSONObject()
        .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        .put("contents", contents)
        .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", tools)))

    fun userText(text: String): JSONObject =
        JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))

    /** A spoken request: the recording itself ([wav], a WAV file's bytes), which the model hears as it is. */
    fun userAudio(wav: ByteArray): JSONObject = JSONObject().put("role", "user").put(
        "parts",
        JSONArray()
            .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "audio/wav").put("data", java.util.Base64.getEncoder().encodeToString(wav))))
            .put(JSONObject().put("text", "(the driver's spoken request is this recording)")),
    )

    /** The results of [calls], in order, as the content that answers them. */
    fun toolResults(calls: List<ToolCall>, results: List<JSONObject>): JSONObject {
        val parts = JSONArray()
        calls.forEachIndexed { i, call ->
            val response = JSONObject().put("name", call.name).put("response", results[i])
            call.id?.let { response.put("id", it) }
            parts.put(JSONObject().put("functionResponse", response))
        }
        return JSONObject().put("role", "user").put("parts", parts)
    }

    /** The model's content of [response]. It goes back into the history unchanged: its parts carry thought signatures. */
    fun content(response: JSONObject): JSONObject {
        val candidate = response.optJSONArray("candidates")?.optJSONObject(0)
        return candidate?.optJSONObject("content")?.takeIf { it.optJSONArray("parts") != null }
            ?: throw IOException("empty answer (${candidate?.optString("finishReason") ?: response.optJSONObject("promptFeedback")?.optString("blockReason") ?: "no candidate"})")
    }

    private fun parts(content: JSONObject): List<JSONObject> =
        content.optJSONArray("parts")?.let { a -> (0 until a.length()).mapNotNull(a::optJSONObject) }.orEmpty()

    fun calls(content: JSONObject): List<ToolCall> = parts(content).mapNotNull { it.optJSONObject("functionCall") }.map {
        ToolCall(it.optString("name"), it.optJSONObject("args") ?: JSONObject(), it.optString("id").ifEmpty { null })
    }

    /** The spoken answer: the text parts, without the model's thought summaries. */
    fun text(content: JSONObject): String =
        parts(content).filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }.trim()

    fun generate(key: String, model: String, body: JSONObject): JSONObject = call(key, "/${model.trim()}:generateContent", body)

    /**
     * An answer looked up on the web: one request with Google's own search tool (or, with [near], its maps tool
     * around that latitude and longitude) and nothing else, so it works whatever the assistant's model can combine
     * with its functions. Returns the answer's text. Throws [GeminiException] when the key's plan or the model
     * does not offer the tool.
     */
    fun lookUp(key: String, model: String, question: String, near: Pair<Double, Double>? = null): String {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", LOOK_UP))))
            .put("contents", JSONArray().put(userText(question)))
            .put("tools", JSONArray().put(JSONObject().put(if (near != null) "googleMaps" else "googleSearch", JSONObject())))
        if (near != null) {
            body.put("toolConfig", JSONObject().put("retrievalConfig", JSONObject().put("latLng", JSONObject().put("latitude", near.first).put("longitude", near.second))))
        }
        return text(content(call(key, "/${model.trim()}:generateContent", body, LOOK_UP_TIMEOUT_MS)))
    }

    private const val LOOK_UP_TIMEOUT_MS = 25_000
    private const val LOOK_UP = "You look things up for a car's voice assistant, which will read your answer and tell the driver. " +
        "Plain text, no markdown, as short as the facts allow. For places: up to six, one per line, each with its name, " +
        "full address, distance from the user when you know it, rating, and whether it is open now. For anything else: the facts in at most five short lines."

    /** The models [key] may use for requests like the assistant's, newest names first. */
    fun models(key: String): List<String> = modelNames(call(key, "?pageSize=1000", null))

    /**
     * Whether [model] answers a request right now, as the milliseconds it took; null when it is refused (busy,
     * over its quota, not for this key) or too slow. A one-word request: it costs next to nothing.
     */
    fun answersIn(key: String, model: String): Long? {
        val started = System.nanoTime()
        return runCatching { call(key, "/$model:generateContent", JSONObject().put("contents", JSONArray().put(userText("Hi"))), TEST_TIMEOUT_MS) }
            .onFailure { android.util.Log.d("QsAgent", "model $model does not answer: ${(it as? GeminiException)?.status ?: ""} ${it.message?.take(90)}") }
            .map { (System.nanoTime() - started) / 1_000_000 }.getOrNull()
    }

    private const val TEST_TIMEOUT_MS = 12_000

    /** The ids in a model list answer that take generateContent, without their "models/" prefix. */
    internal fun modelNames(response: JSONObject): List<String> {
        val list = response.optJSONArray("models") ?: return emptyList()
        return (0 until list.length()).mapNotNull(list::optJSONObject)
            .filter { m -> m.optJSONArray("supportedGenerationMethods")?.let { a -> (0 until a.length()).any { a.optString(it) == "generateContent" } } == true }
            .map { it.optString("name").removePrefix("models/") }
            // Not the speech, picture, transcription and robot models, which the same list carries.
            .filter { name -> name.startsWith("gemini") && OTHER_JOBS.none { it in name } }.sortedDescending()
    }

    private val OTHER_JOBS = listOf("tts", "image", "transcribe", "robotics", "banana", "computer-use", "customtools", "embedding")

    /** One call under `/v1beta/models`: a POST of [body], or a GET when there is none. */
    private fun call(key: String, path: String, body: JSONObject?, timeoutMs: Int = 60_000): JSONObject {
        val c = URL("https://generativelanguage.googleapis.com/v1beta/models$path").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = timeoutMs
            c.setRequestProperty("x-goog-api-key", key)
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val status = c.responseCode
            val text = (if (status in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (status !in 200..299) {
                val message = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrDefault("HTTP $status")
                throw GeminiException(status, message)
            }
            return JSONObject(text)
        } finally {
            c.disconnect()
        }
    }
}
