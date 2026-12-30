package com.carlosrpg.cherry.quicksettings.agent

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.AudioTrack
import org.webrtc.audio.JavaAudioDeviceModule

/**
 * A conversation's line over WebRTC: the microphone stays open while the car speaks, so the driver can speak over the
 * answer. WebRTC records and plays by itself and takes its own voice out of what the microphone hears, in software: the
 * head unit's own echo canceller is not asked for, as its Android is cut down. Google's messages come beside the sound,
 * on a data channel, and go to [onEvent] from WebRTC's threads. [onMic] is told the loudest sample of each bit recorded.
 */
internal class Duplex(
    private val context: Context,
    private val usage: Int,
    private val onEvent: (LiveSession.Event) -> Unit,
    private val onMic: (Int) -> Unit,
) : LiveSession.Line {
    @Volatile private var heardAt = 0L
    @Volatile private var channel: DataChannel? = null
    private val open = CompletableDeferred<Unit>()
    private val completed = CompletableDeferred<Unit>()
    private val reader = Interactions.Reader(::busy)
    private var microphone: AudioTrack? = null
    @Volatile private var peer: PeerConnection? = null
    private var audio: JavaAudioDeviceModule? = null
    /** What was made, to be given back in the opposite order. */
    private val made = ArrayDeque<() -> Unit>()

    /** Opens the line for the conversation [body] describes. Throws a [LiveException] when it cannot be had, in time or at all. */
    suspend fun connect(key: String, body: JSONObject) {
        val started = SystemClock.elapsedRealtime()
        fun step(what: String) = Log.i(TAG, "WebRTC: $what after ${SystemClock.elapsedRealtime() - started} ms")
        try {
            withTimeout(CONNECT_MS) {
                coroutineScope {
                    val id = async(Dispatchers.IO) { Interactions.create(key, body).also { step("conversation") } }
                    val peer = withContext(Dispatchers.IO) { peer() }
                    val offer = done<SessionDescription> { peer.createOffer(it, MediaConstraints()) }
                    done<Unit> { peer.setLocalDescription(it, offer) }
                    step("offer")
                    val conversation = id.await()
                    val answer = withContext(Dispatchers.IO) { Interactions.answer(key, conversation, offer.description) }
                    step("answer")
                    done<Unit> { peer.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answer)) }
                    open.await()
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw LiveException("WebRTC: no line within ${CONNECT_MS / 1000} s", setup = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw LiveException("WebRTC: $e", setup = true)
        } catch (e: LinkageError) {
            throw LiveException("WebRTC does not run here: $e", setup = true)
        }
    }

    private fun peer(): PeerConnection {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions())
        val audio = JavaAudioDeviceModule.builder(context.applicationContext)
            // As everywhere in this app: the other sources gave this head unit's apps no sound.
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setUseHardwareAcousticEchoCanceler(false)
            .setUseHardwareNoiseSuppressor(false)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setSamplesReadyCallback { onMic(peak(it.data)) }
            .setPlaybackSamplesReadyCallback { if (peak(it.data) > SILENCE) heardAt = SystemClock.elapsedRealtime() }
            .setAudioRecordErrorCallback(object : JavaAudioDeviceModule.AudioRecordErrorCallback {
                override fun onWebRtcAudioRecordInitError(message: String?) = lost("the microphone: $message")
                override fun onWebRtcAudioRecordStartError(code: JavaAudioDeviceModule.AudioRecordStartErrorCode?, message: String?) = lost("the microphone: $message")
                override fun onWebRtcAudioRecordError(message: String?) = lost("the microphone: $message")
            })
            .setAudioTrackErrorCallback(object : JavaAudioDeviceModule.AudioTrackErrorCallback {
                override fun onWebRtcAudioTrackInitError(message: String?) = lost("the sound: $message")
                override fun onWebRtcAudioTrackStartError(code: JavaAudioDeviceModule.AudioTrackStartErrorCode?, message: String?) = lost("the sound: $message")
                override fun onWebRtcAudioTrackError(message: String?) = lost("the sound: $message")
            })
            .createAudioDeviceModule()
        this.audio = audio
        made.addFirst(audio::release)
        val factory = PeerConnectionFactory.builder().setAudioDeviceModule(audio).createPeerConnectionFactory()
        made.addFirst(factory::dispose)
        val source = factory.createAudioSource(
            MediaConstraints().apply {
                for (clean in listOf("googEchoCancellation", "googNoiseSuppression", "googAutoGainControl", "googHighpassFilter")) mandatory.add(MediaConstraints.KeyValuePair(clean, "true"))
            },
        )
        made.addFirst(source::dispose)
        val track = factory.createAudioTrack("microphone", source)
        made.addFirst(track::dispose)
        microphone = track
        val peer = factory.createPeerConnection(PeerConnection.RTCConfiguration(emptyList()), Observer()) ?: throw IOException("no connection could be made")
        made.addFirst(peer::dispose)
        this.peer = peer
        peer.addTrack(track)
        val events = peer.createDataChannel("events", DataChannel.Init())
        made.addFirst(events::dispose)
        listenTo(events)
        return peer
    }

    private fun lost(why: String) {
        if (!open.completeExceptionally(IOException(why))) onEvent(LiveSession.Event.Closed(why))
    }

    private fun listenTo(events: DataChannel) = events.registerObserver(object : DataChannel.Observer {
        override fun onBufferedAmountChange(before: Long) = Unit
        override fun onStateChange() {
            when (events.state()) {
                DataChannel.State.OPEN -> {
                    channel = events
                    open.complete(Unit)
                }
                DataChannel.State.CLOSED -> if (channel === events) lost("the line was closed")
                else -> Unit
            }
        }
        override fun onMessage(buffer: DataChannel.Buffer) {
            val message = runCatching { JSONObject(Charsets.UTF_8.decode(buffer.data).toString()) }.getOrNull() ?: return
            Log.d(TAG, "message ${message.optString("event_type")} ${message.optString("status")}")
            if (message.optString("event_type") == "interaction.completed") completed.complete(Unit)
            reader.read(message)?.let(onEvent)
        }
    })

    private inner class Observer : PeerConnection.Observer {
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
            Log.i(TAG, "WebRTC $state")
            if (state == PeerConnection.PeerConnectionState.FAILED) lost("the connection to Google was lost")
        }
        override fun onDataChannel(events: DataChannel) = listenTo(events)
        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit
        override fun onIceCandidate(candidate: IceCandidate?) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
        override fun onAddStream(stream: MediaStream?) = Unit
        override fun onRemoveStream(stream: MediaStream?) = Unit
        override fun onRenegotiationNeeded() = Unit
    }

    /** One of WebRTC's calls that answer through an observer: the description it made, or [Unit]. */
    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> done(call: (SdpObserver) -> Unit): T {
        val result = CompletableDeferred<Any>()
        call(object : SdpObserver {
            override fun onCreateSuccess(made: SessionDescription) { result.complete(made) }
            override fun onSetSuccess() { result.complete(Unit) }
            override fun onCreateFailure(why: String?) { result.completeExceptionally(IOException(why)) }
            override fun onSetFailure(why: String?) { result.completeExceptionally(IOException(why)) }
        })
        return result.await() as T
    }

    /** Whether the microphone is heard; off, silence is sent. */
    fun listen(on: Boolean) { microphone?.setEnabled(on) }

    override fun busy() = SystemClock.elapsedRealtime() < heardAt + PAUSE_MS
    override fun playedAt() = 0L
    override fun flush() { heardAt = 0 }

    override suspend fun send(text: String) = send(Interactions.text(text))
    override suspend fun send(results: List<Pair<ToolCall, JSONObject>>) = results.forEach { (call, result) -> send(Interactions.result(call, result)) }

    private suspend fun send(message: JSONObject) = withContext(Dispatchers.IO) {
        val bytes = ByteBuffer.wrap(message.toString().toByteArray())
        if (channel?.send(DataChannel.Buffer(bytes, false)) != true) throw LiveException("WebRTC: a message could not be sent", setup = false)
    }

    /** Ends the conversation at Google too, where a free key may have only five open, and gives the microphone back. */
    suspend fun close() = withContext(NonCancellable + Dispatchers.IO) {
        // Quiet at once, and the microphone given back, not only muted: taking leave of Google takes a moment.
        audio?.setSpeakerMute(true)
        audio?.setMicrophoneMute(true)
        runCatching { peer?.setAudioRecording(false) }.onFailure { Log.w(TAG, "the microphone was not given back early", it) }
        peer = null
        if (channel != null) withTimeoutOrNull(COMPLETE_MS) {
            runCatching { send(Interactions.complete()) }.onSuccess { completed.await() }
        }
        channel = null
        microphone = null
        for (release in made) runCatching(release).onFailure { Log.w(TAG, "WebRTC not given back", it) }
        made.clear()
    }

    companion object {
        private const val TAG = "QsLive"
        private const val CONNECT_MS = 8_000L
        private const val COMPLETE_MS = 700L
        /** Longer than the pauses inside an answer, so it counts as one. */
        private const val PAUSE_MS = 700L
        /** Of 32767: below this nothing is being said. */
        private const val SILENCE = 300

        /** The loudest of 16-bit little-endian [samples]. */
        internal fun peak(samples: ByteArray): Int {
            var peak = 0
            for (i in 0 until samples.size - 1 step 2) peak = maxOf(peak, kotlin.math.abs((samples[i + 1].toInt() shl 8) or (samples[i].toInt() and 0xFF)))
            return peak
        }
    }
}
