package com.carlosrpg.cherry.quicksettings.agent

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import com.carlosrpg.cherry.quicksettings.nav.DebugLog
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The microphone while the driver is listened to: how loud it is (0 to 1), or [dead], open with no sound reaching this app. */
data class MicState(val level: Float = 0f, val dead: Boolean = false)

/**
 * Tells a microphone that is open but gives nothing. Android 11 lets one app hear at a time and feeds the others zeros,
 * with no error; which one hears can change while a recording runs. The car's own assistant counts as an app in front,
 * so its recorder wins over a plain one of this app's.
 */
internal class MicWatch(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private var soundAt = now()
    private var fedAt = soundAt
    private var reopenedAt: Long? = null

    var dead = false
        private set
    /** For how long in all it gave nothing since [forgive]. */
    var lostMs = 0L
        private set

    /** One chunk: its loudest sample, and whether the system says it feeds this app silence. True when the microphone should be opened anew. */
    fun feed(peak: Int, silenced: Boolean): Boolean {
        val t = now()
        val since = t - fedAt
        fedAt = t
        if (peak > 0 && !silenced) {
            soundAt = t
            dead = false
            reopenedAt = null
            return false
        }
        if (t - soundAt < if (silenced) SILENCED_MS else ZEROS_MS) return false
        lostMs += if (dead) since else t - soundAt
        dead = true
        // Zeros the system does not own up to may be a very quiet cabin: opened anew less often, as that loses a moment.
        val again = reopenedAt?.let { t - it >= if (silenced) REOPEN_MS else REOPEN_ZEROS_MS } ?: true
        if (again) reopenedAt = t
        return again
    }

    fun forgive() { lostMs = 0 }

    companion object {
        const val SILENCED_MS = 300L
        const val ZEROS_MS = 2_000L
        const val REOPEN_MS = 2_000L
        const val REOPEN_ZEROS_MS = 5_000L
        /** Without sound for this long, what the driver said may have been missed. */
        const val LOST_MS = 1_000L
    }
}

/**
 * The microphone, 16 kHz mono. For a request it is opened as private, which Android 11 puts before other recorders, and
 * opened anew when it falls silent or fails, each time from the other of two sources:
 * - the plain one, as the car's other assistants open it: the speech recognition one once gave this head unit's apps no sound;
 * - the speech recognition one: an app with an accessibility service, as this one, always hears through it, also while the
 *   car's assistant or a private recording has the microphone, when being private does not help such an app.
 *
 * A [guest] (the wait for the wake phrase, which lasts hours) does none of this.
 */
@SuppressLint("MissingPermission") // the callers check the microphone grant
internal class Microphone(private var guest: Boolean = false) : AutoCloseable {
    private var watch = MicWatch()
    private var record: AudioRecord? = null
    private var reads = 0
    private var failures = 0
    private var loudest = 0
    private var source = if (guest) MediaRecorder.AudioSource.MIC else works

    /** The system feeds this recording silence. */
    var silenced = false
        private set
    /** The loudest sample of the last [read]. */
    var peak = 0
        private set
    val lostMs get() = watch.lostMs
    val session get() = record?.audioSessionId ?: 0

    init {
        // A request goes on trying in [read].
        if (guest) record = open() else try { record = open() } catch (_: IOException) { }
        if (!guest) failed = false
    }

    /** The wait is over: what comes now is a request. */
    fun claim() {
        guest = false
        watch = MicWatch()
        failed = false
    }

    /** What was missed so far does not matter: nobody was meant to speak. */
    fun forgive() = watch.forgive()

    /** Fills [buffer] and returns how many samples it holds, 0 when the microphone is being opened again. Throws once it cannot be had. */
    fun read(buffer: ShortArray): Int {
        val n = try {
            val from = record ?: open().also { record = it }
            from.read(buffer, 0, buffer.size).also { if (it < 0) throw IOException("the microphone stopped (error $it)") }
        } catch (e: IOException) {
            release()
            if (guest || ++failures >= MAX_FAILURES) {
                failed = true
                throw e
            }
            tell("${e.message}: tried again")
            show(0, dead = true)
            Thread.sleep(RETRY_MS)
            return 0
        }
        if (n == 0) return 0
        failures = 0
        peak = 0
        for (i in 0 until n) peak = maxOf(peak, kotlin.math.abs(buffer[i].toInt()))
        loudest = maxOf(loudest, peak)
        if (reads++ % ASK_EVERY == 0) silenced = record?.activeRecordingConfiguration?.isClientSilenced == true
        if (guest) return n
        val wasDead = watch.dead
        // The recognition source gives a little noise where it gives no sound.
        val sound = source == MediaRecorder.AudioSource.MIC || peak >= SILENT
        val again = watch.feed(if (sound) peak else 0, silenced)
        if (!silenced && peak >= SILENT) works = source
        if (wasDead != watch.dead) tell(if (watch.dead) "no sound (${if (silenced) "the system silences it" else "zeros"}), source $source" else "sound again, source $source")
        show(peak, watch.dead)
        if (again) {
            source = if (source == MediaRecorder.AudioSource.MIC) MediaRecorder.AudioSource.VOICE_RECOGNITION else MediaRecorder.AudioSource.MIC
            // The next read opens it.
            release()
        }
        return n
    }

    private fun open(): AudioRecord {
        val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val made = try {
            AudioRecord.Builder().setAudioSource(source)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                .setBufferSizeInBytes(maxOf(minimum, RATE / 10 * 4) * 2)
                .setPrivacySensitive(!guest)
                .build()
        } catch (e: UnsupportedOperationException) {
            throw IOException("the microphone could not be opened", e)
        }
        try {
            made.startRecording()
            if (made.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("the microphone did not start")
        } catch (e: Exception) {
            made.release()
            throw e as? IOException ?: IOException("the microphone could not be opened", e)
        }
        reads = 0
        return made
    }

    private fun release() {
        record?.release()
        record = null
    }

    override fun close() {
        release()
        if (guest) return
        if (watch.lostMs >= MicWatch.LOST_MS || loudest < SILENT) failed = true
        show(null)
    }

    private fun tell(what: String) {
        Log.i(TAG, "microphone: $what")
        DebugLog.add("microphone", "microphone: $what")
    }

    companion object {
        private const val TAG = "QsMic"
        private const val RATE = 16_000
        /** The system is asked every third read (0.3 s) whether it silences this recording. */
        private const val ASK_EVERY = 3
        private const val RETRY_MS = 250L
        private const val MAX_FAILURES = 12
        /** A recording whose loudest sample stayed under this gave no sound. */
        const val SILENT = 100

        /** The source that gave sound last: the next request begins with it. */
        @Volatile private var works = MediaRecorder.AudioSource.MIC

        private val _state = MutableStateFlow<MicState?>(null)
        /** Null while nobody is listened to. */
        val state: StateFlow<MicState?> = _state.asStateFlow()

        /** The last request's recording missed sound: nothing heard then does not mean nothing said. */
        @Volatile var failed = false
            private set

        /** For a recording this class does not make itself: its loudest sample just now, null when it is over. */
        fun show(peak: Int?, dead: Boolean = false) { _state.value = peak?.let { MicState(level(it), dead) } }

        /** A sample's loudness as the ear takes it: 0 at a quiet cabin's noise, 1 at full scale. */
        internal fun level(peak: Int): Float = if (peak <= SILENT) 0f else (kotlin.math.ln(peak / SILENT.toFloat()) / kotlin.math.ln(32_767f / SILENT)).coerceAtMost(1f)
    }
}
