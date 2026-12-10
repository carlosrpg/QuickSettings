package com.carlosrpg.cherry.quicksettings.agent

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

/**
 * A client for one remote MCP server (the "Streamable HTTP" transport): every call is a JSON-RPC request posted to
 * [url], answered as plain JSON or as an event stream. The session is opened on the first call and opened again
 * when the server has dropped it. Only what the assistant needs: calling a tool and getting its text back.
 * Blocking: use off the main thread.
 */
class McpClient(private val url: String) {
    private var session: String? = null
    private var open = false
    private var lastId = 0

    /** Runs [tool] with [arguments] and returns the text of its answer. Throws when the server refuses or cannot be reached. */
    @Synchronized
    fun call(tool: String, arguments: JSONObject): String {
        val wasOpen = open
        return try {
            callOnce(tool, arguments)
        } catch (e: IOException) {
            // A session the server has forgotten fails the call: one fresh start, then the error stands.
            if (!wasOpen) throw e
            open = false
            session = null
            callOnce(tool, arguments)
        }
    }

    private fun callOnce(tool: String, arguments: JSONObject): String {
        if (!open) {
            val client = JSONObject().put("name", "quicksettings-car-assistant").put("version", "1")
            request("initialize", JSONObject().put("protocolVersion", PROTOCOL).put("capabilities", JSONObject()).put("clientInfo", client))
            request("notifications/initialized", null, notification = true)
            open = true
        }
        return toolText(request("tools/call", JSONObject().put("name", tool).put("arguments", arguments)))
    }

    private fun request(method: String, params: JSONObject?, notification: Boolean = false): JSONObject {
        val id = if (notification) null else ++lastId
        val body = JSONObject().put("jsonrpc", "2.0").put("method", method)
        params?.let { body.put("params", it) }
        id?.let { body.put("id", it) }
        val c = URL(url).openConnection() as HttpURLConnection
        // Not disconnected afterwards: the connection is kept for the next call.
        run {
            c.connectTimeout = 10_000
            c.readTimeout = TIMEOUT_MS
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Accept", "application/json, text/event-stream")
            c.setRequestProperty("MCP-Protocol-Version", PROTOCOL)
            session?.let { c.setRequestProperty("Mcp-Session-Id", it) }
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val status = c.responseCode
            val text = (if (status in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (status !in 200..299) throw IOException("HTTP $status ${text.take(MAX_ERROR)}")
            c.getHeaderField("Mcp-Session-Id")?.let { session = it }
            return if (id == null) JSONObject() else answer(text, id)
        }
    }

    companion object {
        private const val PROTOCOL = "2025-06-18"
        private const val TIMEOUT_MS = 30_000
        private const val MAX_ERROR = 200

        /**
         * The result of request [id] in a response [body]: the body itself when it is JSON, else the event of the
         * stream that carries that id. Throws with the server's message when it answered with an error.
         */
        internal fun answer(body: String, id: Int): JSONObject {
            val messages = if (body.trimStart().startsWith("{")) listOf(body) else body.lines().filter { it.startsWith("data:") }.map { it.removePrefix("data:") }
            val reply = messages.mapNotNull { runCatching { JSONObject(it) }.getOrNull() }.firstOrNull { it.optInt("id", -1) == id }
                ?: throw IOException("no answer to the request")
            reply.optJSONObject("error")?.let { throw IOException(it.optString("message").ifEmpty { "the server refused the request" }) }
            return reply.optJSONObject("result") ?: JSONObject()
        }

        /** The text parts of a tool's [result], joined. Throws with that text when the tool reported an error. */
        internal fun toolText(result: JSONObject): String {
            val parts = result.optJSONArray("content")
            val text = (0 until (parts?.length() ?: 0)).mapNotNull { parts?.optJSONObject(it)?.optString("text")?.takeIf(String::isNotEmpty) }.joinToString("\n")
            if (result.optBoolean("isError")) throw IOException(text.take(MAX_ERROR).ifEmpty { "the tool failed" })
            return text
        }
    }
}
