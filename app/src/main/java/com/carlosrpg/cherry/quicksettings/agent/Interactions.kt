package com.carlosrpg.cherry.quicksettings.agent

import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/** The words of Google's Live Interactions API, which holds a conversation over WebRTC ([Duplex]): what is sent and what comes back. */
internal object Interactions {
    /** The one model that talks over WebRTC and takes typed turns. */
    const val MODEL = "gemini-live-1"

    /** Opens a conversation and returns its id. Blocking. */
    fun create(key: String, body: JSONObject): String =
        Gemini.call(key, "interactions", body.toString(), TIMEOUT_MS).optString("id").ifEmpty { throw IOException("no conversation id in the answer") }

    /** Hands over this side's WebRTC [offer] for the conversation [id]; returns Google's. Blocking. */
    fun answer(key: String, id: String, offer: String): String =
        Gemini.call(key, "interactions/$id:webrtc", JSONObject().put("offer_sdp", offer).toString(), TIMEOUT_MS)
            .optString("answer_sdp").ifEmpty { throw IOException("no WebRTC answer") }

    /**
     * [declarations]: as the other live models take them; here each names its type, and cannot be told that the model must
     * wait for its result ("Unknown parameter 'behavior'"). What needs a yes is held back by [ConfirmGate] all the same.
     */
    fun body(system: String, voice: String, language: String, pauseMs: Int, declarations: JSONArray): JSONObject {
        val tools = JSONArray()
        for (i in 0 until declarations.length()) tools.put(JSONObject(declarations.getJSONObject(i).toString()).put("type", "function").apply { remove("behavior") })
        return JSONObject()
            .put("model", MODEL)
            .put("store", false)
            .put("system_instruction", system)
            .put("tools", tools)
            .put(
                "generation_config",
                JSONObject()
                    .put("speech_config", JSONArray().put(JSONObject().put("voice", voice).put("language", language)))
                    .put("audio_config", JSONObject().put("silence_duration_ms", pauseMs)),
            )
    }

    fun text(text: String): JSONObject =
        JSONObject().put("event_type", "input").put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))

    fun result(call: ToolCall, result: JSONObject): JSONObject =
        JSONObject().put("event_type", "function_result").put("name", call.name).put("result", result).apply { call.id?.let { put("call_id", it) } }

    fun complete(): JSONObject = JSONObject().put("event_type", "interaction.complete")

    /** Turns Google's messages into the conversation's events. Not thread safe: one conversation, one thread. */
    class Reader(private val answering: () -> Boolean) {
        /** The driver's transcripts being written, by id: whether they were begun over the answer. */
        private val transcripts = HashMap<String, Boolean>()
        private var working = false

        fun read(message: JSONObject): LiveSession.Event? {
            val id = message.optString("transcript_id")
            when (message.optString("event_type")) {
                "output.transcript.start" -> {
                    if (message.optString("source") != "user") return null
                    // The words come only once the sentence is over: until then this tells that the driver is speaking.
                    return LiveSession.Event.Heard("", answering().also { transcripts[id] = it })
                }
                "output.transcript.delta" -> {
                    val text = message.optString("text")
                    if (text.isEmpty() || message.optString("transcription_type") == "interim") return null
                    val overAnswer = transcripts[id] ?: return LiveSession.Event.Said(text)
                    return LiveSession.Event.Heard(text, overAnswer)
                }
                "output.transcript.stop" -> transcripts.remove(id)
                "output.interrupted" -> return LiveSession.Event.Interrupted
                "function_call" -> return LiveSession.Event.Calls(
                    listOf(ToolCall(message.optString("name"), message.optJSONObject("arguments") ?: JSONObject(), message.optString("call_id").ifEmpty { null })),
                )
                "interaction.status_update" -> when (val status = message.optString("status")) {
                    "in_progress" -> working = true
                    // Said once at the start too, before anything was asked. And while the driver speaks nothing is over.
                    "idle" -> if (working && transcripts.isEmpty()) {
                        working = false
                        return LiveSession.Event.TurnComplete
                    }
                    "failed", "cancelled" -> return LiveSession.Event.Closed(status)
                }
                "error" -> return LiveSession.Event.Closed(message.optJSONObject("error")?.optString("message") ?: "error")
            }
            return null
        }
    }

    /** Past this the conversation is held the other way: the driver is waiting. */
    private const val TIMEOUT_MS = 6_000
}
