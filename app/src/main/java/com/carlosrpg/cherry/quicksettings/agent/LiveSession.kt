package com.carlosrpg.cherry.quicksettings.agent

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** The Live API refused the session or ended it early; [setup] when it never got going (wrong model, key, quota). */
class LiveException(message: String, val setup: Boolean) : IOException(message)

/**
 * One spoken conversation with a Gemini Live model, the way the car's other assistants talk: the microphone is
 * streamed to the model while the driver speaks, the model decides when they have finished, calls the car's
 * functions, and answers with its own voice, streamed back and played as it arrives. Nothing waits for a whole
 * recording, a transcript, a separate request per step or a speech synthesizer, which is where the old assistant's
 * seconds went.
 *
 * Half duplex: while the answer plays, the microphone is not sent, so the model never hears itself from the
 * speakers (the head unit offers no echo cancelling an app can rely on). The microphone opens again once the answer
 * has played, and the conversation ends when the model says it is over ([END]), after [keepListeningMs] of the driver
 * saying nothing, or once the model has left what it hears unanswered for a while (the cabin talking, not the driver).
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LiveSession(
    private val key: String,
    private val model: String,
    private val system: String,
    private val tools: AgentTools,
    private val gate: ConfirmGate,
    private val usage: Int,
    private val keepListeningMs: Long,
    private val pauseMs: Int,
    private val picks: ReceiveChannel<String>,
    private val panelShown: () -> Boolean,
    private val onState: (AgentState) -> Unit,
    private val describe: (ToolCall) -> String,
    private val speaker: String,
    private val language: String,
    private val chime: Boolean = true,
) {
    /** After [run]: words were heard, the model said or did something, and the loudest sample the microphone gave (0 to 32767). */
    var heardWords = false
        private set
    var answered = false
        private set
    @Volatile var micPeak = 0
        private set

    /** What the reader thread hands the conversation: everything but the sound, which goes straight to [Speaker]. */
    private sealed interface Event {
        data class Heard(val text: String) : Event
        data class Said(val text: String) : Event
        data class Calls(val calls: List<ToolCall>) : Event
        data object Interrupted : Event
        data object TurnComplete : Event
        data class Closed(val why: String?) : Event
    }

    /**
     * Runs the conversation until the driver stops talking, then returns. [firstAudio]: a request already recorded
     * (the wake phrase's sentence), sent ahead of the live microphone; [firstText]: or the request as text.
     * Main thread: the car's functions run there.
     */
    suspend fun run(firstAudio: ShortArray? = null, firstText: String? = null) = coroutineScope {
        val started = SystemClock.elapsedRealtime()
        val speaker = Speaker(usage)
        // The chime says the car is listening. It plays through the answer's speaker, so the microphone leaves it out.
        if (chime && firstText == null) speaker.play(chime())
        onState(AgentState(if (firstText != null) AgentPhase.THINKING else AgentPhase.LISTENING))
        // The microphone opens at once and what it hears waits in [heard] while the session connects: the driver can
        // go on speaking straight after the wake phrase, with nothing lost.
        val heard = Channel<ShortArray>(Channel.UNLIMITED)
        val mic = launch(Dispatchers.IO) { record(speaker, heard) }
        var socket: WebSocket? = null
        try {
            socket = withContext(Dispatchers.IO) { Gemini.withLanguage(model, language, ::open) }
            Log.i(TAG, "$model ready in ${SystemClock.elapsedRealtime() - started} ms")
            val events = Channel<Event>(Channel.UNLIMITED)
            launch(Dispatchers.IO) { read(socket, speaker, events) }
            launch(Dispatchers.IO) { send(socket, firstAudio, heard) }
            if (firstText != null) {
                gate.onUtterance()
                post(socket, JSONObject().put("clientContent", JSONObject().put("turns", JSONArray().put(Gemini.userText(firstText))).put("turnComplete", true)))
            }
            converse(socket, speaker, events, waitingForModel = firstText != null)
        } finally {
            mic.cancel()
            socket?.close()
            speaker.release()
            // The reader and the sender end with the socket; nothing is left to wait for.
            coroutineContext.cancelChildren()
        }
    }

    private suspend fun post(socket: WebSocket, message: JSONObject) = withContext(Dispatchers.IO) { socket.send(message.toString()) }

    private suspend fun converse(socket: WebSocket, speaker: Speaker, events: Channel<Event>, waitingForModel: Boolean) {
        var said = StringBuilder()
        var words = StringBuilder()
        var userTurn = !waitingForModel // the next words heard start a new utterance of the driver's
        var modelBusy = waitingForModel
        // The model owes an answer for certain (a typed request, a touched choice, a function's result), not only because something was heard.
        var owed = waitingForModel
        var ending = false
        var lastActivity = SystemClock.elapsedRealtime()
        var lastModel = lastActivity
        while (true) {
            // Quiet: the answer has played and the driver says nothing. With choices on screen, a while longer to touch one.
            val playing = speaker.busy()
            val limit = if (panelShown()) PANEL_WAIT_MS else keepListeningMs
            val now = SystemClock.elapsedRealtime()
            val idleFor = now - lastActivity
            if (over(ending, modelBusy, playing, idleFor, now - lastModel, limit)) {
                Log.i(TAG, if (ending) "the model ended the conversation" else "nothing more said: conversation over")
                return
            }
            if (modelBusy && idleFor >= MODEL_SILENT_MS) {
                // Only sounds it did not answer (as told to, when they are not for it): no failure to tell the driver of.
                if (!owed) return
                throw LiveException("the model stopped answering", setup = false)
            }
            val event = select<Event?> {
                events.onReceive { it }
                picks.onReceive { choice ->
                    gate.onUtterance()
                    post(socket, JSONObject().put("clientContent", JSONObject().put("turns", JSONArray().put(Gemini.userText("The driver touched this choice on the panel: $choice"))).put("turnComplete", true)))
                    modelBusy = true
                    owed = true
                    lastModel = SystemClock.elapsedRealtime()
                    null
                }
                onTimeout(TICK_MS) { null }
            }
            if (event != null) lastActivity = SystemClock.elapsedRealtime()
            if (playing) lastActivity = SystemClock.elapsedRealtime()
            if (playing || event is Event.Said || event is Event.Calls) lastModel = SystemClock.elapsedRealtime()
            when (event) {
                null -> when {
                    // The voice has started: show the words now (the transcript may have arrived before the first audio chunk).
                    speaker.busy() && said.isNotBlank() -> onState(AgentState(AgentPhase.SPEAKING, said.toString().trim().takeLast(MAX_SHOWN)))
                    !modelBusy && !speaker.busy() -> onState(AgentState(AgentPhase.LISTENING, said.toString().ifBlank { null }))
                }
                is Event.Heard -> {
                    if (event.text.isNotBlank()) heardWords = true
                    if (userTurn) {
                        gate.onUtterance()
                        userTurn = false
                        said = StringBuilder()
                        words = StringBuilder()
                    }
                    modelBusy = true
                    words.append(event.text)
                    // The driver's own words on the bar, as they are heard.
                    onState(AgentState(AgentPhase.LISTENING, words.toString().trim().takeLast(MAX_SHOWN)))
                }
                is Event.Said -> {
                    answered = true
                    modelBusy = true
                    said.append(event.text)
                    // Show the words only once the voice is actually playing: the transcript can arrive before the first audio
                    // chunk (Google gives no ordering between them), which is what showed the text ahead of the sound. Until then
                    // the tick branch above flushes it as soon as the speaker is busy.
                    if (speaker.busy()) onState(AgentState(AgentPhase.SPEAKING, said.toString().trim().takeLast(MAX_SHOWN)))
                }
                is Event.Calls -> {
                    answered = true
                    modelBusy = true
                    owed = true
                    val responses = JSONArray()
                    for (call in event.calls) {
                        if (call.name == END) {
                            // Answered like any function, so the model can finish its sentence; the turn's end closes the session.
                            ending = true
                            responses.put(JSONObject().put("name", call.name).put("response", JSONObject().put("ok", true)).apply { call.id?.let { put("id", it) } })
                            continue
                        }
                        onState(AgentState(AgentPhase.ACTING, describe(call)))
                        val result = tools.run(call)
                        Log.i(TAG, "${call.name} ${call.args} -> ${result.toString().take(LOG_RESULT_CHARS)}")
                        responses.put(JSONObject().put("name", call.name).put("response", result).apply { call.id?.let { put("id", it) } })
                    }
                    post(socket, JSONObject().put("toolResponse", JSONObject().put("functionResponses", responses)))
                    // A function can take minutes (a voice message played): the waits count from its end.
                    lastModel = SystemClock.elapsedRealtime()
                    lastActivity = lastModel
                    event.calls.lastOrNull { it.name != END }?.let { onState(AgentState(AgentPhase.THINKING, describe(it))) }
                }
                Event.Interrupted -> speaker.flush()
                Event.TurnComplete -> {
                    Log.i(TAG, "heard: ${words.toString().trim()}; answered: ${said.toString().trim()}")
                    modelBusy = false
                    owed = false
                    userTurn = true
                    if (ending) {
                        while (speaker.busy()) kotlinx.coroutines.delay(TICK_MS)
                        Log.i(TAG, "the model ended the conversation")
                        return
                    }
                }
                is Event.Closed -> {
                    if (modelBusy || event.why != null) Log.w(TAG, "session closed: ${event.why}")
                    // A session the server ends after answering (a time limit) is no failure for the driver.
                    if (modelBusy) throw LiveException("session closed: ${event.why ?: "no reason given"}", setup = false)
                    while (speaker.busy()) kotlinx.coroutines.delay(TICK_MS)
                    return
                }
            }
        }
    }

    /** Connects and sends the setup; returns once the model has accepted it. */
    private fun open(language: String?): WebSocket {
        val socket = try {
            WebSocket.connect("$ENDPOINT?key=$key")
        } catch (e: IOException) {
            throw LiveException("cannot reach the Live API: ${e.message}", setup = true)
        }
        try {
            socket.send(setup(language).toString())
            val first = socket.receive() ?: throw LiveException("${Gemini.REFUSED}: ${socket.closeReason ?: "no reason given"}", setup = true)
            if (!JSONObject(first).has("setupComplete")) throw LiveException("unexpected setup answer: ${first.take(200)}", setup = true)
            return socket
        } catch (e: Exception) {
            socket.close()
            throw e
        }
    }

    private fun setup(language: String?): JSONObject {
        // The recording-only function is of no use here: the model hears the driver directly.
        val declarations = JSONArray()
        for (i in 0 until tools.declarations.length()) tools.declarations.getJSONObject(i).takeIf { it.optString("name") != AgentTools.HEARD }?.let(declarations::put)
        declarations.put(JSONObject().put("name", END).put("description", "Ends the conversation and closes the microphone. Call it once the driver's request is done, or when what you heard was not meant for you."))
        // The model waits for each result: most live models by default talk on meanwhile, and read a message back before hearing that they must ask.
        for (i in 0 until declarations.length()) declarations.getJSONObject(i).put("behavior", "BLOCKING")
        return JSONObject().put(
            "setup",
            JSONObject()
                .put("model", "models/$model")
                .put(
                    "generationConfig",
                    JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
                        .put("speechConfig", Gemini.speechConfig(speaker, language)),
                )
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", declarations)))
                .put(
                    "realtimeInputConfig",
                    JSONObject().put(
                        "automaticActivityDetection",
                        JSONObject().put("silenceDurationMs", pauseMs).put("prefixPaddingMs", PREFIX_PADDING_MS),
                    ),
                )
                .put("inputAudioTranscription", JSONObject())
                .put("outputAudioTranscription", JSONObject()),
        )
    }

    /** The reader thread: sound to [speaker] at once, everything else to [events]. */
    private suspend fun read(socket: WebSocket, speaker: Speaker, events: Channel<Event>) {
        try {
            while (true) {
                val text = socket.receive() ?: break
                val message = JSONObject(text)
                message.optJSONObject("serverContent")?.let { content ->
                    content.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let { events.send(Event.Heard(it)) }
                    content.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                        for (i in 0 until parts.length()) {
                            val data = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                            if (data.optString("mimeType").startsWith("audio/pcm")) speaker.play(Base64.getDecoder().decode(data.optString("data")))
                        }
                    }
                    content.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { events.send(Event.Said(it)) }
                    if (content.optBoolean("interrupted")) events.send(Event.Interrupted)
                    if (content.optBoolean("turnComplete")) events.send(Event.TurnComplete)
                }
                message.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { list ->
                    val calls = (0 until list.length()).mapNotNull(list::optJSONObject).map {
                        ToolCall(it.optString("name"), it.optJSONObject("args") ?: JSONObject(), it.optString("id").ifEmpty { null })
                    }
                    if (calls.isNotEmpty()) events.send(Event.Calls(calls))
                }
                if (message.has("goAway")) Log.i(TAG, "server will end the session: ${message.optJSONObject("goAway")}")
            }
            events.send(Event.Closed(socket.closeReason))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            events.send(Event.Closed(e.message ?: e.javaClass.simpleName))
        }
    }

    /**
     * The microphone, 100 ms at a time, into [heard]. What it hears while the car speaks (the chime, an answer) is
     * left out, so the model never hears itself. The plain microphone source, as the car's other assistants open
     * it: the speech recognition source gave this head unit's apps no sound.
     */
    @SuppressLint("MissingPermission") // the caller checks the microphone grant
    private suspend fun record(speaker: Speaker, heard: Channel<ShortArray>) {
        val minimum = AudioRecord.getMinBufferSize(RATE_IN, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = AudioRecord(MediaRecorder.AudioSource.MIC, RATE_IN, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, CHUNK * 2) * 2)
        try {
            if (record.state != AudioRecord.STATE_INITIALIZED) throw IOException("the microphone could not be opened")
            record.startRecording()
            Log.i(TAG, "microphone open")
            val buffer = ShortArray(CHUNK)
            var peak = 0
            var chunks = 0
            var muted = false
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = record.read(buffer, 0, buffer.size)
                if (n < 0) throw IOException("the microphone stopped (error $n)")
                if (n == 0) continue
                for (i in 0 until n) peak = maxOf(peak, kotlin.math.abs(buffer[i].toInt()))
                if (peak > micPeak) micPeak = peak
                if (++chunks % LEVEL_EVERY == 0) {
                    // Silence here (a few dozen at most) means the system is withholding the microphone from this app.
                    Log.d(TAG, "microphone, loudest sample $peak of 32767")
                    peak = 0
                }
                val quiet = speaker.busy() || tools.playing
                // An empty chunk marks the pause, so the model's end of speech detection does not wait for more.
                if (quiet && !muted) heard.send(ShortArray(0))
                muted = quiet
                if (!quiet) heard.send(buffer.copyOf(n))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (currentCoroutineContext().isActive) Log.w(TAG, "microphone ended", e)
        } finally {
            record.release()
            heard.close()
        }
    }

    /** The sound to the model: [first] (the wake phrase's sentence) as fast as it goes, then the microphone as it comes. */
    private suspend fun send(socket: WebSocket, first: ShortArray?, heard: Channel<ShortArray>) {
        try {
            first?.let { samples -> var at = 0; while (at < samples.size) { val n = minOf(CHUNK, samples.size - at); socket.send(audio(samples.copyOfRange(at, at + n), n)); at += n } }
            for (chunk in heard) {
                if (chunk.isEmpty()) socket.send(JSONObject().put("realtimeInput", JSONObject().put("audioStreamEnd", true)).toString())
                else socket.send(audio(chunk, chunk.size))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            if (currentCoroutineContext().isActive) Log.w(TAG, "sending stopped: ${e.message}")
        }
    }

    private fun audio(samples: ShortArray, n: Int): String {
        val bytes = ByteArray(n * 2)
        for (i in 0 until n) {
            bytes[2 * i] = samples[i].toByte()
            bytes[2 * i + 1] = (samples[i].toInt() shr 8).toByte()
        }
        return JSONObject().put(
            "realtimeInput",
            JSONObject().put("audio", JSONObject().put("data", Base64.getEncoder().encodeToString(bytes)).put("mimeType", "audio/pcm;rate=$RATE_IN")),
        ).toString()
    }

    /**
     * Plays the model's voice (24 kHz mono) as it streams in, on the car's sound channel for [usage], from its own
     * thread. [busy] stays true until the last of it has been heard, plus a moment for the cabin to fall quiet.
     */
    internal class Speaker(usage: Int) {
        private val queue = LinkedBlockingQueue<ByteArray>()
        @Volatile private var playUntil = 0L
        private val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE_OUT).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(RATE_OUT, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE_OUT / 5 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        private val thread = Thread({
            try {
                while (true) {
                    val pcm = queue.poll(1, TimeUnit.SECONDS) ?: continue
                    if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                    track.write(pcm, 0, pcm.size)
                }
            } catch (_: InterruptedException) {
            }
        }, "QsLiveSpeaker").apply { start() }

        fun play(pcm: ByteArray) {
            val now = SystemClock.elapsedRealtime()
            playUntil = maxOf(playUntil, now) + pcm.size / 2 * 1000L / RATE_OUT
            queue.put(pcm)
        }

        fun busy() = queue.isNotEmpty() || SystemClock.elapsedRealtime() < playUntil + TAIL_MS

        /** The driver spoke over the answer: what is left of it is dropped. */
        fun flush() {
            queue.clear()
            runCatching { track.pause(); track.flush() }
            playUntil = 0
        }

        fun release() {
            thread.interrupt()
            runCatching { track.stop() }
            track.release()
        }
    }

    companion object {
        /** The function the model ends the conversation with. Live sessions only: the step-by-step way ends with each answer. */
        const val END = "end_conversation"
        /** After the model ended the conversation: this long for the rest of its turn to come, should the turn's end never be told. */
        private const val ENDING_MS = 1_500L
        /** The model has said and done nothing for this long while things were heard: they are not for it, and the microphone closes. */
        private const val MAX_UNANSWERED_MS = 30_000L

        /**
         * Whether the conversation is over, the answer having played: the model ended it, the driver has said nothing
         * for [limitMs], or the model has left everything heard for [unansweredMs] unanswered (people talking to each
         * other keep the microphone hearing things, which must not keep it open for ever).
         */
        internal fun over(ending: Boolean, modelBusy: Boolean, playing: Boolean, idleMs: Long, unansweredMs: Long, limitMs: Long): Boolean =
            !playing && ((ending && idleMs >= ENDING_MS) || (!modelBusy && idleMs >= limitMs) || unansweredMs >= MAX_UNANSWERED_MS)

        /**
         * A short rising chime (two soft notes, 0.2 s) at the answer's rate: the car heard the wake phrase and listens.
         */
        internal fun chime(): ByteArray {
            val notes = listOf(880.0 to 0.08, 1320.0 to 0.12)
            val samples = notes.flatMap { (hz, seconds) ->
                val n = (RATE_OUT * seconds).toInt()
                (0 until n).map { i ->
                    // Quick rise and a gentle fade, so neither note clicks.
                    val envelope = minOf(1.0, i / (RATE_OUT * 0.005)) * (1.0 - i.toDouble() / n).let { it * it }
                    (kotlin.math.sin(2 * Math.PI * hz * i / RATE_OUT) * envelope * CHIME_LEVEL).toInt().toShort()
                }
            }
            return ByteArray(samples.size * 2).also { out -> samples.forEachIndexed { i, v -> out[2 * i] = v.toByte(); out[2 * i + 1] = (v.toInt() shr 8).toByte() } }
        }

        private const val CHIME_LEVEL = 9_000.0
        private const val TAG = "QsLive"
        internal const val ENDPOINT = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val RATE_IN = 16_000
        internal const val RATE_OUT = 24_000
        private const val CHUNK = RATE_IN / 10
        private const val LEVEL_EVERY = 30
        private const val TICK_MS = 200L
        /** After the answer has played, a moment before the microphone is sent again: the cabin's echo dies down. */
        private const val TAIL_MS = 350L
        private const val PREFIX_PADDING_MS = 200
        private const val PANEL_WAIT_MS = 30_000L
        /** A model that has said and done nothing for this long while it owes an answer has hung. */
        private const val MODEL_SILENT_MS = 20_000L
        /** The text kept for the bar: far more than its two lines, which roll to the end of it. */
        private const val MAX_SHOWN = 1_200
        private const val LOG_RESULT_CHARS = 400

        /**
         * The models [key] may hold a live session with, best first: the native audio ones (their own voice, the
         * quickest answers), then the other live ones. Read from the model list rather than fixed, since the ids
         * change every few months.
         */
        internal fun liveModels(response: JSONObject): List<String> {
            val list = response.optJSONArray("models") ?: return emptyList()
            return (0 until list.length()).mapNotNull(list::optJSONObject)
                .filter { m -> m.optJSONArray("supportedGenerationMethods")?.let { a -> (0 until a.length()).any { a.optString(it) == "bidiGenerateContent" } } == true }
                .map { it.optString("name").removePrefix("models/") }
                .filter(Gemini::converses)
                .sortedWith(compareBy<String> { if ("native-audio" in it) 0 else 1 }.thenBy { if ("preview" in it || "exp" in it) 1 else 0 }.thenByDescending { it })
        }
    }
}
