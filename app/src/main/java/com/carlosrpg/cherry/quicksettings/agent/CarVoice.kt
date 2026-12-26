package com.carlosrpg.cherry.quicksettings.agent

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The car's own speech synthesizer: the service its built-in voice assistant speaks through. It stands in when Gemini's
 * voice cannot be had ([Gemini.speech]); the head unit has no Android text-to-speech engine. It speaks the language the car is set to,
 * on the sound channel asked for, and takes audio focus itself while it speaks (music is lowered, not stopped).
 * How loud it is follows the car's own volume for that channel.
 *
 * The service is reached with plain binder calls: a session is opened once with a listener, then each text is
 * started on it and the listener says when it has been spoken.
 */
class CarVoice(private val context: Context) {
    private val id = context.packageName + System.currentTimeMillis()
    private var connection: ServiceConnection? = null
    private var service: IBinder? = null
    /** The usage the open session speaks on; [NO_SESSION] when none is open. */
    private var usage = NO_SESSION
    @Volatile private var onBegin: (() -> Unit)? = null
    @Volatile private var onEnd: (() -> Unit)? = null

    private val listener = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code !in PLAY_BEGIN..PROGRESS) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(LISTENER)
            if (code == PLAY_BEGIN) onBegin?.invoke()
            if (code == PLAY_COMPLETED || code == PLAY_INTERRUPTED) onEnd?.invoke()
            reply?.writeNoException()
            return true
        }
    }

    /**
     * Speaks [text] on [usage] (an `AudioAttributes` usage), [begins] called as it starts, and returns once it has been said. False when the car has
     * no such service or it refused: nothing was spoken, and the caller falls back to another voice.
     */
    suspend fun say(text: String, usage: Int, begins: () -> Unit = {}): Boolean {
        val binder = bind() ?: return false
        val done = CompletableDeferred<Unit>()
        try {
            val started = withContext(Dispatchers.IO) {
                // Opening a session loads the voice; it is kept for the next answers on the same channel.
                if (this@CarVoice.usage != usage) {
                    val opened = call(binder, CREATE_SESSION) {
                        writeInt(usage)
                        writeStrongBinder(listener)
                        writeInt(0) // not the car assistant's own speech: the service takes audio focus for us
                    }
                    if (opened != 0) return@withContext opened
                    this@CarVoice.usage = usage
                }
                onBegin = begins
                onEnd = { done.complete(Unit) }
                call(binder, START_SPEAK) { writeString(speakable(text)) }
            }
            if (started != 0) {
                Log.w(TAG, "the car's voice refused the text: $started")
                this.usage = NO_SESSION
                return false
            }
            // A lost "completed" must not leave the assistant speaking forever.
            withTimeoutOrNull(MAX_MS_PER_CHAR * text.length + MAX_EXTRA_MS) { done.await() }
            return true
        } catch (e: RuntimeException) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "the car's voice failed", e)
            this.usage = NO_SESSION
            return false
        } catch (e: android.os.RemoteException) {
            Log.w(TAG, "the car's voice went away", e)
            this.usage = NO_SESSION
            return false
        } finally {
            onBegin = null
            onEnd = null
            // Stopped by the driver, or timed out: the voice is cut off.
            if (!done.isCompleted) withContext(NonCancellable + Dispatchers.IO) { runCatching { call(binder, STOP_SPEAK) } }
        }
    }

    fun release() {
        val binder = service
        service = null
        usage = NO_SESSION
        connection?.let { c ->
            connection = null
            Thread {
                binder?.let { runCatching { call(it, DESTROY_SESSION) } }
                runCatching { context.unbindService(c) }
            }.start()
        }
    }

    /** The service's binder; null when the car has none (another head unit, the emulator) or it does not answer. */
    private suspend fun bind(): IBinder? {
        service?.takeIf { it.isBinderAlive }?.let { return it }
        connection?.let { runCatching { context.unbindService(it) } }
        usage = NO_SESSION
        val bound = CompletableDeferred<IBinder?>()
        val c = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                service = binder
                bound.complete(binder)
            }
            override fun onServiceDisconnected(name: ComponentName) {
                service = null
                usage = NO_SESSION
            }
            override fun onNullBinding(name: ComponentName) { bound.complete(null) }
        }
        val asked = runCatching { context.bindService(Intent(ACTION).setPackage(PACKAGE), c, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
        connection = c
        if (!asked) {
            runCatching { context.unbindService(c) }
            connection = null
            return null
        }
        return withTimeoutOrNull(BIND_MS) { bound.await() }
    }

    /** One call of the service on this session: its id, then [args]; returns the service's result, 0 for done. */
    private fun call(binder: IBinder, code: Int, args: Parcel.() -> Unit = {}): Int {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(SERVICE)
            data.writeInt(1) // the session id follows
            data.writeString(id)
            data.args()
            binder.transact(code, data, reply, 0)
            reply.readException()
            return reply.readInt()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    companion object {
        private const val TAG = "QsAgent"
        private const val PACKAGE = "com.iflytek.cutefly.speechclient.hmi"
        private const val ACTION = "com.iflytek.autofly.TtsService"
        private const val SERVICE = "com.iflytek.autofly.voicecore.aidl.ITtsSvc"
        private const val LISTENER = "com.iflytek.autofly.voicecore.aidl.ITtsStateListener"
        private const val CREATE_SESSION = 1
        private const val START_SPEAK = 3
        private const val STOP_SPEAK = 6
        private const val DESTROY_SESSION = 8
        private const val PLAY_BEGIN = 1
        private const val PLAY_COMPLETED = 2
        private const val PLAY_INTERRUPTED = 3
        private const val PROGRESS = 4
        private const val NO_SESSION = -1
        private const val BIND_MS = 3_000L
        private const val MAX_MS_PER_CHAR = 150L
        private const val MAX_EXTRA_MS = 6_000L

        /** [text] as the synthesizer takes it: square brackets are its control marks, so none may come from the answer. */
        internal fun speakable(text: String): String =
            text.replace('[', '(').replace(']', ')').replace(Regex("\\s+"), " ").trim()
    }
}
