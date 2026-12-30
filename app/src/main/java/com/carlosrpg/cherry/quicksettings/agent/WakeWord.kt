package com.carlosrpg.cherry.quicksettings.agent

import android.content.Context
import android.util.Log
import com.carlosrpg.cherry.quicksettings.R
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer

/**
 * The wake phrase's speech model, for the settings panel: being fetched ([progress] 0..1), failed, or ready.
 * [unknownWords]: words of the driver's own phrase the model does not know; a phrase with one can never be heard.
 */
/**
 * A spoken request: its sound, 16 kHz mono, and the words the car's own recognizer made of it with how sure it was
 * of the least sure word (0 to 1). [text] is null where there was no recognizer model to write it down.
 */
class Heard(val audio: ShortArray, val text: String?, val confidence: Double)

/** Where the wake listener's sound comes from: the car's own recorder, the microphone itself, or nowhere for now (another app has the microphone). */
enum class MicUse { CAR, OWN, HANDED_OVER }

data class WakeStatus(
    val progress: Float? = null, val error: String? = null, val ready: Boolean = false, val unknownWords: List<String> = emptyList(),
    val mic: MicUse? = null,
)

/**
 * Hears the wake phrase on the car itself. The microphone is read directly, which takes no audio focus (music
 * keeps playing, nothing beeps), and an offline recognizer that knows only the wake phrases says when one was
 * spoken. Nothing leaves the car while it listens. The recognizer's model for the system language (30 to 45 MB)
 * is downloaded once, the first time the wake phrase is switched on.
 */
object WakeWord {
    private const val TAG = "QsWake"
    private const val RATE = 16_000
    /** 100 ms of sound per read: the phrase is noticed within a moment of being said. */
    private const val CHUNK = RATE / 10
    private const val CHUNK_MS = 100
    /** Chunks the recognizer's running text trails the sound by, at most. */
    private const val PARTIAL_LAG = 8
    private const val SITE = "https://alphacephei.com/vosk/models/"
    private const val UNKNOWN = "[unk]"
    private const val LEVEL_EVERY = 50
    private const val WAV_HEADER = 44
    /** Speech is brought up to about a quarter of full scale, by at most [MAX_GAIN]. */
    private const val TARGET_LEVEL = 8_000f
    private const val MAX_GAIN = 30f
    /** Per 100 ms chunk: the level falls to a third in about a second of quiet. */
    private const val LEVEL_DECAY = 0.9f
    /**
     * Chunks (100 ms each) a phrase must stand in the running result before it counts without the utterance having ended.
     * At 4 the recognizer's end of utterance always came first, so the phrase was only heard after the pause behind it.
     */
    private const val HOLD_CHUNKS = 2
    /** Real phrases scored 0.86 and up on the test recordings; a forced fit of other speech scores far lower. */
    private const val MIN_CONFIDENCE = 0.6
    /** Seconds of quiet before a wake phrase that does not begin the utterance: words run together in speech, a call follows a breath. */
    private const val LEAD_GAP_S = 0.3

    /** The small models, by language; English for every other system language. */
    private val MODELS = mapOf(
        "en" to "vosk-model-small-en-us-0.15", "pt" to "vosk-model-small-pt-0.3",
        "es" to "vosk-model-small-es-0.42", "fr" to "vosk-model-small-fr-0.22",
    )

    private val _status = MutableStateFlow(WakeStatus())
    val status: StateFlow<WakeStatus> = _status.asStateFlow()

    private var loaded: Pair<String, Model>? = null
    private var manners: MicManners? = null
    private const val MANNERS_EVERY = 3
    private const val WAIT_STEP_MS = 500L
    /** After the car's recorder gave no sound it is not asked again for this long (asking takes seconds), unless the microphone was handed over meanwhile. */
    private const val CAR_QUIET_MS = 60_000L
    private var carQuietAt = Long.MIN_VALUE
    /** The car's recorder gave no sound once: on this car it never does, and asking again leaves the wake phrase unheard for seconds. */
    @Volatile private var carSilent = false

    /** The car's assistant is switched off, and its recorder with it. */
    fun carRecorderOff() { carSilent = true }

    /** The wake listener gave the microphone up; it starts over once the microphone is free. */
    private class HandOver(val reason: MicManners.Reason) : Exception()

    fun failed(e: Throwable) {
        Log.w(TAG, "wake phrase unavailable", e)
        _status.value = WakeStatus(error = e.message ?: e.javaClass.simpleName)
    }

    /** The unpacked model for the system language; downloaded first when it is not on the car yet. */
    suspend fun model(context: Context): File = withContext(Dispatchers.IO) {
        val name = MODELS[Locale.getDefault().language] ?: MODELS.getValue("en")
        val root = File(context.filesDir, "vosk")
        val dir = File(root, name)
        if (!dir.isDirectory) {
            val staging = File(root, "$name.part").apply { deleteRecursively(); mkdirs() }
            download(name, staging) { _status.value = WakeStatus(progress = it) }
            if (!staging.renameTo(dir)) throw IOException("could not store the voice model")
            // An older language's model is of no more use.
            root.listFiles()?.filter { it != dir }?.forEach { it.deleteRecursively() }
        }
        _status.value = WakeStatus(ready = true)
        dir
    }

    /** The model for the system language when it is already on the car; null rather than downloading it. */
    fun readyModel(context: Context): File? =
        File(File(context.filesDir, "vosk"), MODELS[Locale.getDefault().language] ?: MODELS.getValue("en")).takeIf { it.isDirectory }

    /** Unpacks `<name>.zip` from the model site into [into], without the archive's top folder. */
    private suspend fun download(name: String, into: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val connection = URL("$SITE$name.zip").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            if (connection.responseCode != 200) throw IOException("voice model download: HTTP ${connection.responseCode}")
            val total = connection.contentLengthLong.coerceAtLeast(1)
            var read = 0L
            val counted = object : java.io.FilterInputStream(connection.inputStream) {
                override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also {
                    if (it > 0) { read += it; onProgress((read.toFloat() / total).coerceAtMost(1f)) }
                }
            }
            ZipInputStream(counted.buffered()).use { zip ->
                val base = into.canonicalPath + File.separator
                while (true) {
                    ensureActive()
                    val entry = zip.nextEntry ?: break
                    val target = File(into, entry.name.substringAfter('/'))
                    // An entry must not climb out of the model's folder.
                    if (!(target.canonicalPath + File.separator).startsWith(base)) throw IOException("bad entry in the voice model: ${entry.name}")
                    if (entry.isDirectory) target.mkdirs() else {
                        target.parentFile?.mkdirs()
                        target.outputStream().use { zip.copyTo(it) }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    @Synchronized private fun model(modelDir: File): Model = loaded?.takeIf { it.first == modelDir.path }?.second ?: run {
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        loaded?.second?.close()
        Model(modelDir.path).also { loaded = modelDir.path to it }
    }

    /**
     * One spoken request, as 16 kHz mono samples; null when nobody spoke. With [wake] (the model and its phrases)
     * it first waits, for as long as it takes, until a phrase is said, calls [onWake], and goes on recording in the
     * same breath: the request may follow the phrase with no pause. The recognizer often notices the phrase only once
     * the whole sentence is over, so what is returned reaches back to where that sentence began, phrase included. The request ends at a pause of [pauseMs]. Holds the microphone
     * until then; cancel to let go of it. Without [wake], [onWake] is called once the microphone is open. Throws when the microphone or the recognizer cannot be used.
     *
     * [onWords] is told the request's words so far, as the car's own recognizer makes them out.
     *
     * The sound comes from the car's own recorder where it gives any ([CarMic]), so the microphone is not opened at
     * all. Otherwise the microphone is opened here. A single request just takes it, for its few seconds. Waiting for
     * the wake phrase takes it with [MicManners]: it is handed over whenever another app records or a call starts,
     * and the wait starts over (car recorder first) once they are done.
     */
    suspend fun hear(context: Context, modelDir: File?, phrases: List<String>?, pauseMs: Int, atWake: Boolean = false, onWords: (String) -> Unit = {}, onWake: () -> Unit = {}): Heard? = withContext(Dispatchers.IO) {
        val model = modelDir?.let(::model)
        val manners = if (phrases == null) null else manners ?: MicManners(context.getSystemService(android.media.AudioManager::class.java)).also { manners = it }
        fun using(mic: MicUse) {
            if (manners != null && _status.value.mic != mic) _status.value = _status.value.copy(mic = mic)
        }
        while (true) {
            ensureActive()
            val car = try {
                // A single request opens the microphone at once: asking the car's recorder first cost up to six seconds.
                if (phrases == null || carSilent || android.os.SystemClock.elapsedRealtime() - CAR_QUIET_MS < carQuietAt) null else CarMic.open(context)
            } catch (e: IOException) {
                Log.i(TAG, "${e.message} (${e.cause?.message}): using the microphone itself from now on")
                carSilent = true
                null
            }
            if (car == null && manners != null) {
                var told: MicManners.Reason? = null
                while (true) {
                    val why = manners.whyWait() ?: break
                    if (why != told) Log.i(TAG, "leaving the microphone alone: $why")
                    told = why
                    using(MicUse.HANDED_OVER)
                    delay(WAIT_STEP_MS)
                }
                // Whoever had the microphone may have been the car's recorder starting up: it is asked first again.
                if (told != null) {
                    carQuietAt = Long.MIN_VALUE
                    continue
                }
            }
            val detector = phrases?.let { Detector(model!!, it) }
            var record: Microphone? = null
            var woke = false
            try {
                if (car == null) record = Microphone(guest = phrases != null)
                using(if (car != null) MicUse.CAR else MicUse.OWN)
                var peak = 0
                var chunks = 0
                return@withContext listen(model, detector, pauseMs, atWake, onWords, { woke = true; record?.claim(); onWake() }) { buffer ->
                    ensureActive()
                    // Until the phrase is heard the microphone is only borrowed; the request itself, a few seconds, is finished.
                    if (!woke && record != null && manners != null && chunks % MANNERS_EVERY == 0) {
                        manners.whyYield(record.session)?.let { throw HandOver(it) }
                        // Open, but the system gives the sound to another app: the bar must not say the phrase is listened for.
                        using(if (record.silenced) MicUse.HANDED_OVER else MicUse.OWN)
                    }
                    val n = car?.read(buffer) ?: record!!.read(buffer)
                    if (n < 0) throw IOException("the microphone stopped (error $n)")
                    // Every few seconds, how loud the microphone was: silence here means the system is withholding it.
                    for (i in 0 until n) peak = maxOf(peak, kotlin.math.abs(buffer[i].toInt()))
                    if (++chunks % LEVEL_EVERY == 0) {
                        Log.d(TAG, "listening, loudest sample $peak of 32767")
                        peak = 0
                    }
                    n
                }
            } catch (e: HandOver) {
                Log.i(TAG, "microphone handed over: ${e.reason}")
                carQuietAt = Long.MIN_VALUE
            } catch (e: IOException) {
                // The car's recorder stopped while the phrase was waited for (its assistant was switched off, a call began): on with the microphone itself.
                if (car == null || woke || manners == null) throw e
                Log.i(TAG, "${e.message}: the wait goes on")
            } finally {
                car?.close()
                record?.close()
                detector?.close()
                // Not listening for the phrase any more (heard, handed over, stopped): the top bar's ready mark goes.
                if (manners != null) _status.value = _status.value.copy(mic = null)
            }
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    /**
     * Runs a 16 kHz mono 16-bit WAV file through [hear] as if it were the microphone (quiet follows its end) and
     * returns what would have been sent on. For testing with recordings, away from speakers and rooms.
     */
    suspend fun hearIn(modelDir: File, phrases: List<String>?, pauseMs: Int, wav: File): Heard? = withContext(Dispatchers.IO) {
        val bytes = wav.readBytes().drop(WAV_HEADER).toByteArray()
        val samples = ShortArray(bytes.size / 2) { ((bytes[2 * it + 1].toInt() shl 8) or (bytes[2 * it].toInt() and 0xFF)).toShort() }
        var at = 0
        val model = model(modelDir)
        val detector = phrases?.let { Detector(model, it) }
        try {
            listen(model, detector, pauseMs, false, {}, {}) { buffer ->
                // Past the file's end: a minute of quiet, then nothing more to wait for.
                if (at > samples.size + RATE * 60) throw IOException("the phrase is not in the recording")
                for (i in buffer.indices) buffer[i] = samples.getOrElse(at + i) { 0 }
                at += buffer.size
                buffer.size
            }
        } finally {
            detector?.close()
        }
    }

    /**
     * The loop behind [hear]: [read] fills a chunk and says how many samples it gave. From the moment the request
     * starts, [model] (when there is one) writes it down as it is spoken, so its words are ready when the pause ends.
     */
    private fun listen(model: Model?, detector: Detector?, pauseMs: Int, atWake: Boolean, onWords: (String) -> Unit, onWake: () -> Unit, read: (ShortArray) -> Int): Heard? {
        val ear = Ear(pauseMs / CHUNK_MS)
        var writer: Transcriber? = null
        try {
            fun begin() {
                writer = model?.let(::Transcriber)?.apply { feed(ear.audio()) }
            }
            var waiting = detector != null
            if (!waiting) {
                onWake()
                // Without a recognizer nothing else tells the chime that may just have played from speech.
                ear.begin(chimed = model == null)
                begin()
            }
            val buffer = ShortArray(CHUNK)
            while (true) {
                val n = read(buffer)
                if (n == 0) continue
                val chunk = buffer.copyOf(n)
                val done = ear.feed(chunk)
                if (waiting) {
                    // The detector turns the sound up in place, which is why the ear got its own copy first.
                    if (detector!!.feed(buffer, n)) {
                        waiting = false
                        ear.begin(detector.utterance + PARTIAL_LAG, spoken = detector.trailing, complete = detector.trailing && detector.ended)
                        // The chime and the session first: writing down the sentence so far takes the recognizer half a second.
                        onWake()
                        // A live session takes it from here: the sentence so far, and the rest straight from the microphone. It hears
                        // the driver itself, so nothing is written down.
                        if (atWake) return Heard(ear.audio(), null, 0.0)
                        begin()
                    }
                    continue
                }
                writer?.run { feed(chunk); soFar()?.let(onWords) }
                if (done == null) continue
                val words = writer?.words()
                // The chime, a bump in the road: no request yet, so the pause behind it does not end the listening.
                if (done && words?.first?.isBlank() == true && ear.goOn()) continue
                // Nobody spoke. Behind a wake phrase its own words are no request; without one, whatever was heard is left to whoever gets the sound.
                if (!done && (detector != null || !ear.loud && words?.first.isNullOrBlank())) return null
                return Heard(ear.audio(), words?.first, words?.second ?: 0.0)
            }
        } finally {
            writer?.close()
        }
    }

    /**
     * Writes down free speech in the system language, sound fed as it comes. Quiet speech is turned up first, as
     * for the wake phrase. [words] gives the text and the recognizer's confidence in its least sure word.
     */
    internal class Transcriber(model: Model) : AutoCloseable {
        private val recognizer = Recognizer(model, RATE.toFloat()).apply { setWords(true) }
        private val gain = Gain()
        private val heard = mutableListOf<Pair<String, Double>>()
        private var told = ""

        /** The words so far, the sentence being spoken included; null when there is nothing new. */
        fun soFar(): String? {
            val now = (heard.map { it.first } + JSONObject(recognizer.partialResult).optString("partial")).joinToString(" ").trim()
            return now.takeIf { it != told }?.also { told = it }
        }

        fun feed(samples: ShortArray) {
            if (samples.isEmpty()) return
            val loud = samples.copyOf()
            gain.apply(loud, loud.size)
            if (recognizer.acceptWaveForm(loud, loud.size)) keep(recognizer.result)
        }

        fun words(): Pair<String, Double> {
            keep(recognizer.finalResult)
            return heard.joinToString(" ") { it.first } to (heard.minOfOrNull { it.second } ?: 0.0)
        }

        private fun keep(json: String) {
            val list = JSONObject(json).optJSONArray("result") ?: return
            for (i in 0 until list.length()) list.optJSONObject(i)?.let { heard += it.optString("word") to it.optDouble("conf", 0.0) }
        }

        override fun close() = recognizer.close()
    }

    /**
     * Writes [chunks] down as they come, to show the driver that they are heard: [onWords] is told the words so far. An
     * empty chunk (the car speaks now) starts over. Ends with [chunks]. Blocks its thread for as long as it writes.
     */
    suspend fun write(modelDir: File, chunks: ReceiveChannel<ShortArray>, onWords: (String) -> Unit) {
        var writer: Transcriber? = null
        try {
            for (chunk in chunks) {
                if (chunk.isEmpty()) {
                    writer?.close()
                    writer = null
                    onWords("")
                } else (writer ?: Transcriber(model(modelDir)).also { writer = it }).run { feed(chunk); soFar()?.let(onWords) }
            }
        } finally {
            writer?.close()
        }
    }

    /** Turns quiet sound up: the loudest recent sample, fading over about a second, is brought to [TARGET_LEVEL], by at most [MAX_GAIN]. */
    internal class Gain {
        private var level = 0f

        fun apply(samples: ShortArray, n: Int) {
            var peak = 0
            for (i in 0 until n) peak = maxOf(peak, kotlin.math.abs(samples[i].toInt()))
            level = maxOf(peak.toFloat(), level * LEVEL_DECAY)
            val gain = (TARGET_LEVEL / level.coerceAtLeast(1f)).coerceIn(1f, MAX_GAIN)
            for (i in 0 until n) samples[i] = (samples[i] * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    /** [samples] as a WAV file's bytes. */
    fun wav(samples: ShortArray): ByteArray {
        val out = java.nio.ByteBuffer.allocate(WAV_HEADER + samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + samples.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(samples.size * 2)
        samples.forEach { out.putShort(it) }
        return out.array()
    }

    /**
     * Decides where a spoken request ends. It is fed every 100 ms chunk from the moment the microphone opens, so
     * it knows how loud the cabin is on its own (the quietest recent chunk, creeping up slowly); a chunk well above
     * that is speech. From [begin] on the sound is kept, with as many of the chunks before it as asked (the sentence
     * the wake phrase came in), and [feed] answers:
     * true once speech was followed by [pauseChunks] of quiet (or the request ran to [MAX_CHUNKS]), false when
     * nobody spoke for [NO_SPEECH_CHUNKS], null to go on.
     */
    internal class Ear(private val pauseChunks: Int) {
        private val recent = ArrayDeque<ShortArray>()
        private val taken = ArrayList<ShortArray>()
        private var capturing = false
        private val loudness = Loudness()
        private var spoken = false
        private var quiet = 0
        private var fresh = 0
        private var grace = 0
        /** Something was as loud as speech, counted as speech or not. */
        var loud = false
            private set

        /**
         * Starts keeping the sound, with the last [keep] chunks already heard. [spoken]: the request has begun in
         * those (words followed the wake phrase); [complete]: and its sentence is over, so only more speech right
         * now keeps the microphone open. After a wake phrase with nothing behind it, music was playing until now and
         * takes a moment to stop, so the first chunks do not count as speech; nor do they when [chimed].
         */
        fun begin(keep: Int = 0, spoken: Boolean = false, complete: Boolean = false, chimed: Boolean = false) {
            capturing = true
            taken += recent.takeLast(keep)
            recent.clear()
            this.spoken = spoken
            if (complete) quiet = pauseChunks
            grace = if (chimed || keep > 0 && !spoken) GRACE_CHUNKS else 0
        }

        /** What sounded like speech was none: waits on for it. False once the time to begin speaking is over. */
        fun goOn(): Boolean {
            spoken = false
            quiet = 0
            return fresh < NO_SPEECH_CHUNKS
        }

        fun feed(chunk: ShortArray): Boolean? {
            val speech = loudness.isSpeech(chunk)
            if (!capturing) {
                recent.addLast(chunk)
                if (recent.size > PRE_ROLL) recent.removeFirst()
                return null
            }
            taken += chunk
            fresh++
            if (speech) loud = true
            if (speech && fresh > grace) {
                spoken = true
                quiet = 0
            } else quiet++
            return when {
                spoken && quiet >= pauseChunks -> true
                fresh >= MAX_CHUNKS -> spoken
                !spoken && fresh >= NO_SPEECH_CHUNKS -> false
                else -> null
            }
        }

        fun audio(): ShortArray {
            val out = ShortArray(taken.sumOf { it.size })
            var at = 0
            taken.forEach { it.copyInto(out, at); at += it.size }
            return out
        }

        private companion object {
            /** Eight seconds: longer than a wake phrase with its request. */
            const val PRE_ROLL = 80
            const val GRACE_CHUNKS = 4
            const val MAX_CHUNKS = 150
            const val NO_SPEECH_CHUNKS = 60
        }
    }

    /** Tells speech from the cabin's own noise by how loud each 100 ms chunk is: the noise is the quietest recent one, creeping up slowly. */
    internal class Loudness {
        private var floor = -1f

        fun isSpeech(chunk: ShortArray): Boolean {
            var sum = 0.0
            for (v in chunk) sum += v.toDouble() * v
            val rms = kotlin.math.sqrt(sum / chunk.size).toFloat()
            floor = if (floor < 0 || rms < floor) rms else floor * FLOOR_RISE
            return rms > maxOf(floor * SPEECH_RATIO, MIN_SPEECH)
        }

        private companion object {
            /** Speech stands at least this far above the cabin's own noise, and above near-silence. */
            const val SPEECH_RATIO = 2.5f
            const val MIN_SPEECH = 60f
            /** Per chunk: the noise estimate doubles in about fifteen seconds of unbroken sound, and drops at once in a gap. */
            const val FLOOR_RISE = 1.005f
        }
    }

    /**
     * Sound in, "the phrase was said" out. A recognizer that knows only a handful of words listens: the wake
     * phrases, each of their words on its own, and "anything else". The lone words are decoys: with only the
     * whole phrase to choose from, it bends similar speech onto it ("comprei um carro" became "olá carro"); with
     * "carro" alone on offer it takes that instead. A phrase counts where it opens what is said ([opening]), once
     * the recognizer has finished the utterance (or held the phrase for [HOLD_CHUNKS] with more speech following)
     * and is confident enough of each of its words. Quiet speech is turned up first, since the microphone's level differs a lot between
     * cars and seats.
     */
    internal class Detector(model: Model, phrases: List<String>) : AutoCloseable {
        private val wanted = phrases.map(::plain)
        private val spotter = Recognizer(model, RATE.toFloat(), JSONArray((phrases.map { it.lowercase() } + phrases.flatMap { it.lowercase().split(' ') }).distinct() + UNKNOWN).toString())
            .apply { setWords(true); setPartialWords(true) }
        private val gain = Gain()
        private var held = 0

        /** Chunks since the sentence now being heard began. */
        var utterance = 0
            private set

        /** At the last hit: the sentence had ended, and words followed the phrase in it. */
        var ended = false
            private set
        var trailing = false
            private set

        fun feed(samples: ShortArray, n: Int): Boolean {
            gain.apply(samples, n)
            val ended = spotter.acceptWaveForm(samples, n)
            val json = JSONObject(if (ended) spotter.result else spotter.partialResult)
            val text = json.optString(if (ended) "text" else "partial")
            if (text.isEmpty()) utterance = 0 else utterance++
            val words = json.optJSONArray(if (ended) "result" else "partial_result")?.let { list -> (0 until list.length()).map(list::getJSONObject) }.orEmpty()
            val place = if (!heardIn(text, wanted)) null
            else opening(words.map { plain(it.optString("word")) }, words.map { it.optDouble("start") }, words.map { it.optDouble("end") }, wanted)
            if (place == null) {
                held = 0
                return false
            }
            // Mid-utterance the last word may still be growing: wait for the end, or for the phrase to have stood a while.
            if (!ended && ++held < HOLD_CHUNKS) return false
            val confidence = place.minOf { words[it].optDouble("conf", 1.0) }
            Log.i(TAG, "\"$text\" ${if (ended) "ended" else "held"}, confidence $confidence")
            this.ended = ended
            trailing = (" " + plain(text) + " ").let { said -> wanted.any { said.substringAfter(" $it ", "").isNotBlank() } }
            // Start afresh either way: a hit left in the recognizer would fire again on the next sound.
            spotter.reset()
            held = 0
            return confidence >= MIN_CONFIDENCE
        }

        override fun close() = spotter.close()
    }

    /**
     * The phrases to listen for: the driver's own ([custom], comma separated) as far as the model knows their
     * words, else the default, the language's own word for "assistant". A name such as "Jarvis" is missing from most
     * languages' models, and a model that lacks a word can never hear it; car phrases ("Olá Carro") are taken by
     * JConfig. The words of [custom] the model does not know go to [status]. The model keeps its vocabulary
     * inside its grammar file, each word as a length-prefixed string, so that file is searched for them.
     */
    suspend fun phrases(context: Context, modelDir: File, custom: String): List<String> = withContext(Dispatchers.IO) {
        val vocabulary = runCatching { File(modelDir, "Gr.fst").readBytes() }.getOrNull()
        fun unknownIn(phrases: List<String>) =
            if (vocabulary == null) emptyList() else phrases.flatMap { it.split(' ') }.distinct().filterNot { knows(vocabulary, it) }
        val defaults = context.getString(R.string.agent_wake_phrases).split('|')
        val own = custom.split(',').map { it.trim().lowercase().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }
        if (own.isEmpty()) return@withContext defaults
        val unknown = unknownIn(own)
        _status.value = _status.value.copy(unknownWords = unknown)
        own.filter { phrase -> phrase.split(' ').none { it in unknown } }.ifEmpty { defaults }
    }

    /** Whether [vocabulary] (the model's grammar file) lists [word]: its length as four little-endian bytes, then its letters. */
    internal fun knows(vocabulary: ByteArray, word: String): Boolean {
        val letters = word.toByteArray()
        val key = byteArrayOf(letters.size.toByte(), 0, 0, 0) + letters
        outer@ for (i in 0..vocabulary.size - key.size) {
            for (j in key.indices) if (vocabulary[i + j] != key[j]) continue@outer
            return true
        }
        return false
    }

    /**
     * Where one of the [wanted] phrases (already [plain]) opens what is being said, among the recognizer's words
     * ([names], each with when it [starts] and [ends], in seconds): nothing before it, or a pause of [LEAD_GAP_S].
     * A phrase in the middle of running speech (the radio, people talking) is nobody calling. Null when there is none,
     * and when the recognizer gave no words to tell by.
     */
    internal fun opening(names: List<String>, starts: List<Double>, ends: List<Double>, wanted: List<String>): IntRange? {
        for (phrase in wanted) {
            val parts = phrase.split(' ')
            for (at in 0..names.size - parts.size) {
                if (names.subList(at, at + parts.size) == parts && (at == 0 || starts[at] - ends[at - 1] >= LEAD_GAP_S)) return at until at + parts.size
            }
        }
        return null
    }

    /** Whether the recognizer's [text] has one of the [wanted] phrases (already [plain]) as consecutive words. */
    internal fun heardIn(text: String, wanted: List<String>): Boolean {
        // "[unk]" stays in as a word, so a phrase split by other speech does not count.
        val heard = " " + plain(text) + " "
        return wanted.any { it.isNotEmpty() && heard.contains(" $it ") }
    }
}
