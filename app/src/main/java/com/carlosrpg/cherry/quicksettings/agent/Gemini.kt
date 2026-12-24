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
    /** [thinking]: how much the model may reason before answering ([thinkingFor]); null leaves it at the model's default. */
    fun requestBody(system: String, contents: JSONArray, tools: JSONArray?, thinking: String? = null): JSONObject = JSONObject()
        .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        .put("contents", contents)
        .apply { if (tools != null) put("tools", JSONArray().put(JSONObject().put("functionDeclarations", tools))) }
        .apply { if (thinking != null) put("generationConfig", JSONObject().put("thinkingConfig", JSONObject().put("thinkingLevel", thinking))) }

    /**
     * The least reasoning [model] takes: the larger Flash models reason at "medium" unless told otherwise, which
     * costs seconds on every step; a car's requests need none of it. The light models accept "minimal".
     */
    fun thinkingFor(model: String): String = if ("lite" in model) "minimal" else "low"

    /** Opens the connection to Gemini ahead of the first request, so its handshake is done while the driver is still speaking. */
    fun warm() {
        runCatching { (URL(HOST).openConnection() as HttpURLConnection).apply { connectTimeout = 5_000; readTimeout = 5_000; requestMethod = "HEAD"; responseCode; inputStream.close() } }
    }

    private const val HOST = "https://generativelanguage.googleapis.com/"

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

    /** [body]: a [requestBody], already as text, so it can be sent from another thread while the conversation goes on. */
    fun generate(key: String, model: String, body: String): JSONObject = call(key, "/${model.trim()}:generateContent", body, GENERATE_TIMEOUT_MS)

    /** A model that has not answered by now counts as busy: the next one is tried instead of the driver waiting a minute. */
    private const val GENERATE_TIMEOUT_MS = 25_000

    /** The models [key] may use for requests like the assistant's, newest names first. */
    fun models(key: String): List<String> = modelNames(call(key, "?pageSize=1000", null))

    /**
     * Whether [model] answers a request right now, as the milliseconds it took; null when it is refused (busy,
     * over its quota, not for this key) or too slow. A one-word request: it costs next to nothing.
     */
    fun answersIn(key: String, model: String): Long? {
        val started = System.nanoTime()
        return runCatching { call(key, "/$model:generateContent", JSONObject().put("contents", JSONArray().put(userText("Hi"))).toString(), TEST_TIMEOUT_MS) }
            .onFailure { android.util.Log.d("QsAgent", "model $model does not answer: ${(it as? GeminiException)?.status ?: ""} ${it.message?.take(90)}") }
            .map { (System.nanoTime() - started) / 1_000_000 }.getOrNull()
    }

    private const val TEST_TIMEOUT_MS = 12_000

    /** The models [key] may hold a live, spoken session with, best first ([LiveSession.liveModels]). */
    fun liveModels(key: String): List<String> = LiveSession.liveModels(call(key, "?pageSize=1000", null))

    /** The ids in a model list answer that take generateContent, without their "models/" prefix. */
    internal fun modelNames(response: JSONObject): List<String> {
        val list = response.optJSONArray("models") ?: return emptyList()
        return (0 until list.length()).mapNotNull(list::optJSONObject)
            .filter { m -> m.optJSONArray("supportedGenerationMethods")?.let { a -> (0 until a.length()).any { a.optString(it) == "generateContent" } } == true }
            .map { it.optString("name").removePrefix("models/") }
            .filter(::converses).sortedDescending()
    }

    /** Not one of the speech, picture, transcription, translation and robot models, which the model list carries too. */
    internal fun converses(name: String) = name.startsWith("gemini") && OTHER_JOBS.none { it in name }

    private val OTHER_JOBS = listOf("tts", "image", "transcribe", "translate", "robotics", "banana", "computer-use", "customtools", "embedding")

    /** One call under `/v1beta/models`: a POST of [body], or a GET when there is none. */
    private fun call(key: String, path: String, body: String?, timeoutMs: Int = 60_000): JSONObject {
        val c = URL("${HOST}v1beta/models$path").openConnection() as HttpURLConnection
        // Not disconnected afterwards: the connection stays open for the next step, which saves a handshake each time.
        try {
            c.connectTimeout = 10_000
            c.readTimeout = timeoutMs
            c.setRequestProperty("x-goog-api-key", key)
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = c.responseCode
            val text = (if (status in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (status !in 200..299) {
                val message = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrDefault("HTTP $status")
                throw GeminiException(status, message)
            }
            return JSONObject(text)
        } catch (e: java.net.SocketTimeoutException) {
            throw GeminiException(GATEWAY_TIMEOUT, "no answer within ${timeoutMs / 1000} s")
        }
    }

    private const val GATEWAY_TIMEOUT = 504
}
