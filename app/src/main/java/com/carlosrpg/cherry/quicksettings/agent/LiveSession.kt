package com.carlosrpg.cherry.quicksettings.agent

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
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
import kotlinx.coroutines.delay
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
 * Over a WebSocket ([run]) it is half duplex: while the answer plays, the microphone is not sent, so the model never hears itself from the
 * speakers (the head unit offers no echo cancelling an app can rely on). The microphone opens again once the answer
 * has played. Over WebRTC ([runDuplex]), which cancels the echo itself, it stays open and the driver can speak over the
 * answer. Either way the conversation ends when the model says it is over ([END]), after [keepListeningMs] of the driver
 * saying nothing, or once the model has left what it hears unanswered for a while (the cabin talking, not the driver).
 * Before it ends for want of an answer, the model is told why none came and asks once more.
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
    /** Writes down on the car itself what the microphone hears, telling the words so far ([WakeWord.write]); null when it cannot. */
    private val writeDown: (suspend (ReceiveChannel<ShortArray>, (String) -> Unit) -> Unit)? = null,
) {
    /** After [run]: words were heard, the model said or did something, and the loudest sample the microphone gave (0 to 32767). */
    var heardWords = false
        private set
    var answered = false
        private set
    @Volatile var micPeak = 0
        private set
    /** A function of the car's was called: held again from the start, the conversation could do it twice. */
    var acted = false
        private set
    /** Turns of the model's that ended. */
    var turns = 0
        private set
    /** It ended waiting for the driver with a microphone that gave no sound. */
    var deaf = false
        private set
    /** Since the car last fell quiet: for how long the microphone gave nothing. */
    @Volatile private var lostMs = 0L
    /** What the car's own recognizer made of the driver's words since the car last spoke: shown at once, and never carried out. */
    @Volatile private var localWords = ""
    /** When (elapsed realtime) something as loud as speech was last heard. */
    @Volatile private var loudAt = 0L
    /** When [localWords] last grew: somebody is speaking for certain. */
    @Volatile private var wordsAt = 0L

    /** What the conversation is held over: a WebSocket, or WebRTC ([Duplex]). */
    internal interface Line {
        /** The model's voice is being heard, or was a moment ago. */
        fun busy(): Boolean
        /** When (elapsed realtime) the sound that came in so far will have been heard; 0 when sound plays as it comes. */
        fun playedAt(): Long
        /** The driver spoke over the answer: what is left of it is dropped. */
        fun flush()
        suspend fun send(text: String)
        suspend fun send(results: List<Pair<ToolCall, JSONObject>>)
    }

    /** What the line's reader hands the conversation: everything but the sound, which is played at once. */
    internal sealed interface Event {
        /** [overAnswer]: spoken while the car's own voice was being heard, so it may be an echo of that. */
        data class Heard(val text: String, val overAnswer: Boolean = false) : Event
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
        val written = Channel<ShortArray>(Channel.UNLIMITED)
        val mic = launch(Dispatchers.IO) { record(speaker, heard, written) }
        writeDown?.let { write ->
            firstAudio?.let(written::trySend)
            launch(Dispatchers.IO) {
                try {
                    write(written) { localWords = it; if (it.isNotEmpty()) wordsAt = SystemClock.elapsedRealtime() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "not written down on the car", e)
                } catch (e: LinkageError) {
                    Log.w(TAG, "not written down on the car: $e")
                }
            }
        }
        var socket: WebSocket? = null
        try {
            socket = withContext(Dispatchers.IO) { Gemini.withLanguage(model, language, ::open) }
            Log.i(TAG, "$model ready in ${SystemClock.elapsedRealtime() - started} ms")
            val events = Channel<Event>(Channel.UNLIMITED)
            launch(Dispatchers.IO) { read(socket, speaker, events) }
            launch(Dispatchers.IO) { send(socket, firstAudio, heard) }
            converse(SocketLine(socket, speaker), events, firstText)
        } finally {
            mic.cancel()
            socket?.close()
            speaker.release()
            // The reader and the sender end with the socket; nothing is left to wait for.
            coroutineContext.cancelChildren()
        }
    }

    /** [run] with the microphone open all along. Throws a [LiveException] with setup set when it never got going: nothing was said or done yet. */
    suspend fun runDuplex(context: android.content.Context, firstText: String?) = coroutineScope {
        val started = SystemClock.elapsedRealtime()
        val events = Channel<Event>(Channel.UNLIMITED)
        val watch = MicWatch()
        // WebRTC opens the microphone itself, so it can only be watched here.
        val duplex = Duplex(context, usage, { events.trySend(it) }) {
            if (it > micPeak) micPeak = it
            watch.feed(it, silenced = false)
            lostMs = watch.lostMs
            Microphone.show(it, watch.dead)
        }
        try {
            onState(AgentState(AgentPhase.THINKING))
            duplex.connect(key, Interactions.body(system, speaker, language, pauseMs, declarations()))
            Log.i(TAG, "${Interactions.MODEL} over WebRTC ready in ${SystemClock.elapsedRealtime() - started} ms")
            // Only now can the driver be heard, so only now does the car say it listens.
            if (chime && firstText == null) Chime.play(usage)
            // A voice message being played is no echo WebRTC knows of: the model would take it for the driver.
            launch { while (true) { duplex.listen(!tools.playing); delay(TICK_MS) } }
            converse(duplex, events, firstText)
        } finally {
            coroutineContext.cancelChildren()
            duplex.close()
            Microphone.show(null)
        }
    }

    private class SocketLine(private val socket: WebSocket, private val speaker: Speaker) : Line {
        override fun busy() = speaker.busy()
        override fun playedAt() = speaker.playedAt()
        override fun flush() = speaker.flush()
        override suspend fun send(text: String) =
            post(JSONObject().put("clientContent", JSONObject().put("turns", JSONArray().put(Gemini.userText(text))).put("turnComplete", true)))
        override suspend fun send(results: List<Pair<ToolCall, JSONObject>>) {
            val responses = JSONArray()
            for ((call, result) in results) responses.put(JSONObject().put("name", call.name).put("response", result).apply { call.id?.let { put("id", it) } })
            post(JSONObject().put("toolResponse", JSONObject().put("functionResponses", responses)))
        }
        private suspend fun post(message: JSONObject) = withContext(Dispatchers.IO) { socket.send(message.toString()) }
    }

    private suspend fun converse(line: Line, events: Channel<Event>, firstText: String?) {
        val waitingForModel = firstText != null
        if (firstText != null) {
            gate.onUtterance()
            line.send(firstText)
            onState(AgentState(AgentPhase.THINKING))
        }
        var said = StringBuilder()
        // The answer's words, each with when its sound will have been heard: Google sends them ahead of it.
        val captions = ArrayDeque<Pair<Long, String>>()
        var shown = StringBuilder()
        fun caption() {
            val now = SystemClock.elapsedRealtime()
            if (!line.busy() || captions.isEmpty() || captions.first().first > now) return
            while (captions.isNotEmpty() && captions.first().first <= now) shown.append(captions.removeFirst().second)
            onState(AgentState(AgentPhase.SPEAKING, shown.toString().trim().takeLast(MAX_SHOWN)))
        }
        suspend fun hearOut() { while (line.busy()) { caption(); delay(TICK_MS) } }
        var words = StringBuilder()
        var userTurn = !waitingForModel // the next words heard start a new utterance of the driver's
        var modelBusy = waitingForModel
        // The model owes an answer for certain (a typed request, a touched choice, a function's result), not only because something was heard.
        var owed = waitingForModel
        var ending = false
        var hearing = false // the driver is being heard: words came, and nothing of the model's since
        /** The driver's words as far as they are known: Google's are better, the car's own are there sooner. */
        fun driverWords() = words.toString().trim().let { if (it.length >= localWords.length) it else localWords }.takeLast(MAX_SHOWN)
        var overAnswer = false // what the driver said last was begun while the car was speaking
        var lastActivity = SystemClock.elapsedRealtime()
        var lastModel = lastActivity
        // One more try for each time the driver is waited for, and a few in all: the cabin talking must not keep it asking.
        var askedAgain = false
        var triesLeft = MAX_ASKED_AGAIN
        /** Has the model ask again, knowing [why] there was no answer. False when it did already. */
        suspend fun askAgain(why: String): Boolean {
            if (askedAgain || triesLeft == 0) return false
            askedAgain = true
            triesLeft--
            Log.i(TAG, "no answer, asking again: $why")
            said = StringBuilder()
            shown = StringBuilder()
            captions.clear()
            words = StringBuilder()
            hearing = false
            onState(AgentState(AgentPhase.THINKING))
            // Not an utterance of the driver's for the confirm gate: it is no yes.
            line.send("$NOTE $why $ASK_AGAIN")
            modelBusy = true
            owed = true
            lastModel = SystemClock.elapsedRealtime()
            lastActivity = lastModel
            return true
        }
        while (true) {
            // Quiet: the answer has played and the driver says nothing. With choices on screen, a while longer to touch one.
            val playing = line.busy()
            caption()
            val limit = if (panelShown()) PANEL_WAIT_MS else keepListeningMs
            val now = SystemClock.elapsedRealtime()
            // Google writes a sentence down only once it is over: a long one must not count as silence meanwhile.
            val spokenAt = if (modelBusy) 0 else spokenAt(lastActivity, loudAt, wordsAt)
            val idleFor = now - maxOf(lastActivity, spokenAt)
            if (over(ending, modelBusy, playing, idleFor, now - maxOf(lastModel, spokenAt), limit)) {
                val lost = lostMs >= MicWatch.LOST_MS || micPeak < Microphone.SILENT
                // An answer that asked nothing needs no reply: the model only forgot to end the conversation.
                val waiting = !answered || '?' in said || lost || localWords.isNotBlank()
                if (!ending && !modelBusy && waiting && askAgain(if (localWords.isNotBlank()) "$ONLY_HERE \"$localWords\"." else if (lost) NO_SOUND else NO_WORDS)) continue
                deaf = !ending && lost
                Log.i(TAG, if (ending) "the model ended the conversation" else "nothing more said: conversation over")
                return
            }
            // It asked, words came, and it does nothing with them.
            if (modelBusy && !owed && turns > 0 && now - lastActivity >= UNANSWERED_MS && askAgain(NOT_TAKEN)) continue
            if (modelBusy && now - lastActivity >= MODEL_SILENT_MS) {
                // Only sounds it did not answer (as told to, when they are not for it): no failure to tell the driver of.
                if (!owed) return
                throw LiveException("the model stopped answering", setup = false)
            }
            val event = select<Event?> {
                events.onReceive { it }
                picks.onReceive { choice ->
                    gate.onUtterance()
                    line.send("The driver touched this choice on the panel: $choice")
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
                null -> if ((!modelBusy || hearing) && !playing && !line.busy()) onState(AgentState(AgentPhase.LISTENING, driverWords().ifEmpty { said.toString().ifBlank { null } }))
                is Event.Heard -> {
                    if (event.text.isNotBlank()) {
                        heardWords = true
                        askedAgain = false
                    }
                    // Over WebRTC a sentence begins with no words yet: after an answer, even one cut off, it is a new turn. One turn is one yes.
                    if (userTurn || (event.text.isEmpty() && said.isNotEmpty())) {
                        overAnswer = event.overAnswer
                        // Never a yes to a question the car is still asking: that may be the car hearing itself.
                        if (!event.overAnswer) gate.onUtterance()
                        userTurn = false
                        said = StringBuilder()
                        shown = StringBuilder()
                        captions.clear()
                        words = StringBuilder()
                    }
                    modelBusy = true
                    words.append(event.text)
                    // The driver's own words on the bar, as they are heard.
                    hearing = true
                    onState(AgentState(AgentPhase.LISTENING, driverWords().ifEmpty { null }))
                }
                is Event.Said -> {
                    answered = true
                    hearing = false
                    modelBusy = true
                    said.append(event.text)
                    captions += line.playedAt() to event.text
                }
                is Event.Calls -> {
                    answered = true
                    hearing = false
                    modelBusy = true
                    owed = true
                    val results = mutableListOf<Pair<ToolCall, JSONObject>>()
                    for (call in event.calls) {
                        if (call.name == END) {
                            // Answered like any function, so the model can finish its sentence; the turn's end closes the session.
                            ending = true
                            results += call to JSONObject().put("ok", true)
                            continue
                        }
                        onState(AgentState(AgentPhase.ACTING, describe(call)))
                        acted = true
                        val result = tools.run(call)
                        if (overAnswer && result.optString("blocked") == "NEEDS_CONFIRM") result.put("note", "The driver spoke while you were still asking, which does not count as a yes. Ask the whole question once more, then wait for the answer.")
                        Log.i(TAG, "${call.name} ${call.args} -> ${result.toString().take(LOG_RESULT_CHARS)}")
                        results += call to result
                    }
                    line.send(results)
                    // A function can take minutes (a voice message played): the waits count from its end.
                    lastModel = SystemClock.elapsedRealtime()
                    lastActivity = lastModel
                    event.calls.lastOrNull { it.name != END }?.let { onState(AgentState(AgentPhase.THINKING, describe(it))) }
                }
                Event.Interrupted -> {
                    // The driver has more to say, whatever the answer was about to end.
                    line.flush()
                    captions.clear()
                    ending = false
                }
                Event.TurnComplete -> {
                    Log.i(TAG, "heard: ${words.toString().trim()}; answered: ${said.toString().trim()}")
                    modelBusy = false
                    owed = false
                    userTurn = true
                    hearing = false
                    // Said and done: what is shown next is the next thing the driver says.
                    words = StringBuilder()
                    turns++
                    if (ending) {
                        hearOut()
                        Log.i(TAG, "the model ended the conversation")
                        return
                    }
                }
                is Event.Closed -> {
                    if (modelBusy || event.why != null) Log.w(TAG, "session closed: ${event.why}")
                    // Closed while the driver was still waited for: they would be talking to nobody.
                    if (modelBusy || !ending) throw LiveException("session closed: ${event.why ?: "no reason given"}", setup = false)
                    hearOut()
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

    private fun declarations(): JSONArray {
        // The recording-only function is of no use here: the model hears the driver directly.
        val declarations = JSONArray()
        for (i in 0 until tools.declarations.length()) tools.declarations.getJSONObject(i).takeIf { it.optString("name") != AgentTools.HEARD }?.let(declarations::put)
        declarations.put(JSONObject().put("name", END).put("description", "Ends the conversation and closes the microphone. Call it once the driver's request is done, or when what you heard was not meant for you."))
        // The model waits for each result: most live models by default talk on meanwhile, and read a message back before hearing that they must ask.
        for (i in 0 until declarations.length()) declarations.getJSONObject(i).put("behavior", "BLOCKING")
        return declarations
    }

    private fun setup(language: String?): JSONObject =
        JSONObject().put(
            "setup",
            JSONObject()
                .put("model", "models/$model")
                .put(
                    "generationConfig",
                    JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
                        .put("speechConfig", Gemini.speechConfig(speaker, language)),
                )
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", declarations())))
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
     * The microphone, 100 ms at a time, into [heard] and, to be written down here, [written]. What it hears while the car speaks (the chime, an answer) is
     * left out, so the model never hears itself.
     */
    private suspend fun record(speaker: Speaker, heard: Channel<ShortArray>, written: Channel<ShortArray>) {
        try {
            Microphone().use { mic ->
                val buffer = ShortArray(CHUNK)
                val loudness = WakeWord.Loudness()
                var peak = 0
                var chunks = 0
                var muted = false
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val quiet = speaker.busy() || tools.playing
                    // Nothing the driver says is missed while the car talks.
                    if (quiet) mic.forgive()
                    val n = mic.read(buffer)
                    lostMs = mic.lostMs
                    if (n == 0) continue
                    peak = maxOf(peak, mic.peak)
                    if (peak > micPeak) micPeak = peak
                    if (++chunks % LEVEL_EVERY == 0) {
                        Log.d(TAG, "microphone, loudest sample $peak of 32767")
                        peak = 0
                    }
                    val chunk = buffer.copyOf(n)
                    if (loudness.isSpeech(chunk) && !quiet) loudAt = SystemClock.elapsedRealtime()
                    // An empty chunk marks the pause, so the model's end of speech detection does not wait for more.
                    val out = if (!quiet) chunk else if (!muted) ShortArray(0) else null
                    muted = quiet
                    if (out == null) continue
                    heard.send(out)
                    if (writeDown != null) written.send(out)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lostMs = Long.MAX_VALUE
            if (currentCoroutineContext().isActive) Log.w(TAG, "microphone ended", e)
        } finally {
            heard.close()
            written.close()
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

        fun playedAt() = playUntil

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
         * When the driver was last speaking, with nothing from Google [since]: sound as loud as speech ([loudAt]) counts
         * for a while, as it may be music, and words made out on the car ([wordsAt]) for longer.
         */
        internal fun spokenAt(since: Long, loudAt: Long, wordsAt: Long): Long =
            maxOf(minOf(loudAt, since + LOUD_MS), minOf(wordsAt, since + LONG_SENTENCE_MS))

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
        private const val LOUD_MS = 20_000L
        private const val LONG_SENTENCE_MS = 90_000L
        /** Words were heard and the model has said and done nothing about them for this long: it is asked what became of them. */
        private const val UNANSWERED_MS = 8_000L
        private const val MAX_ASKED_AGAIN = 3
        private const val NOTE = "(A note from the car, not the driver speaking.)"
        private const val NO_SOUND = "The microphone gave no sound since you last spoke, so whatever the driver said was lost; it has been opened again."
        private const val NO_WORDS = "The microphone works, but nothing was understood since you last spoke."
        private const val ONLY_HERE = "You were given no words since you last spoke, but the car's own small recognizer, which is often wrong, made this of what it heard: act on it only when it is clearly the driver's answer, and never take it as a yes:"
        private const val NOT_TAKEN = "You did nothing about what you heard last. If it was the driver's answer, act on it now."
        private const val ASK_AGAIN = "If you are still waiting for the driver (an answer, a message, a confirmation, or their first request), say in a few words that you did not hear them and ask the same thing again, then wait. This note is never an answer, a yes or a no. If you were waiting for nothing, call $END without a word."
        /** The text kept for the bar: far more than its two lines, which roll to the end of it. */
        private const val MAX_SHOWN = 1_200
        private const val LOG_RESULT_CHARS = 400

        /**
         * The live models in the order they are used, so that the voice is the same one every time: it is the model that
         * makes the voice, and two of them say the same name differently. Gemini 4 first: quick, told the car's language,
         * and with no daily limit for a free key, where Gemini Live 1 has one of 20 requests.
         * shortcut: ids known in 2026-12; one that is gone is not in the key's list and the next is used.
         */
        private val KNOWN = listOf("gemini-4-live", Interactions.MODEL, "gemini-3.8-live")

        /**
         * The models a key may hold a live session with, best first: the [KNOWN] ones, then any other, stable before
         * preview and newest name first. The "native-audio" ones come last: Google's old generation, which cannot be told a language.
         */
        internal fun liveModels(response: JSONObject): List<String> {
            val list = response.optJSONArray("models") ?: return emptyList()
            return (0 until list.length()).mapNotNull(list::optJSONObject)
                .filter { m -> m.optJSONArray("supportedGenerationMethods")?.let { a -> (0 until a.length()).any { a.optString(it) == "bidiGenerateContent" } } == true }
                .map { it.optString("name").removePrefix("models/") }
                .filter(Gemini::converses)
                .sortedWith(
                    compareBy<String> { KNOWN.indexOf(it).let { at -> if (at < 0) KNOWN.size else at } }
                        .thenBy { "native-audio" in it }.thenBy { "preview" in it || "exp" in it }.thenByDescending { it },
                )
        }
    }
}
