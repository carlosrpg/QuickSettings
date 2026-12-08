package com.carlosrpg.cherry.quicksettings.agent

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The microphone as the car's own voice assistant hears it. That assistant keeps the microphone open all the
 * time, and the head unit serves two microphone streams at most: a second one held open for the wake phrase left
 * none for any other app. So nothing is opened here. The assistant's recorder service hands its sound on to
 * whoever asks, and this is one more listener on it: the driver's side, already cleaned of the cabin's own
 * sound, 16 kHz mono 16-bit.
 *
 * The service calls back from its recording thread and waits for the answer, so the callback only queues the
 * sound; a full queue (this app fell behind) drops it. Blocking calls throughout: use off the main thread.
 */
class CarMic private constructor(private val context: Context, private val connection: ServiceConnection, private val service: IBinder) : AutoCloseable {
    private val id = context.packageName + ".mic" + System.currentTimeMillis()
    private val sound = ArrayBlockingQueue<ByteArray>(QUEUED_CHUNKS)
    private val samples = Samples { sound.poll(QUIET_MS, TimeUnit.MILLISECONDS) }

    private val listener = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != RECORD_DATA && code != RECORD_STATE) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(LISTENER)
            if (code == RECORD_DATA) data.createByteArray()?.let(sound::offer)
            reply?.writeNoException()
            return true
        }
    }

    /** Fills [buffer] with the next samples and returns its size; throws when the car's recorder has gone quiet. */
    fun read(buffer: ShortArray): Int = samples.read(buffer)

    override fun close() {
        runCatching { call(SESSION_STOP) }
        runCatching { call(DESTROY_SESSION) { writeStrongBinder(listener) } }
        runCatching { context.unbindService(connection) }
    }

    /** One call of the service on this session: its id, then [args]; returns the service's result, 0 for done. */
    private fun call(code: Int, args: Parcel.() -> Unit = {}): Int {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(SERVICE)
            data.writeInt(1) // the session id follows
            data.writeString(id)
            data.args()
            service.transact(code, data, reply, 0)
            reply.readException()
            return reply.readInt()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    /** Sound that arrives as byte blocks of any size, read as sample buffers of another. */
    internal class Samples(private val next: () -> ByteArray?) {
        private var block = ByteArray(0)
        private var at = 0

        fun read(buffer: ShortArray): Int {
            for (i in buffer.indices) {
                while (at + 1 >= block.size) {
                    block = next() ?: throw IOException("the car's recorder went quiet")
                    at = 0
                }
                buffer[i] = ((block[at + 1].toInt() shl 8) or (block[at].toInt() and 0xFF)).toShort()
                at += 2
            }
            return buffer.size
        }
    }

    companion object {
        private const val TAG = "QsWake"
        private const val PACKAGE = "com.iflytek.cutefly.speechclient.hmi"
        private const val ACTION = "com.iflytek.autofly.RecService"
        private const val SERVICE = "com.iflytek.autofly.voicecore.aidl.IRecSvc"
        private const val LISTENER = "com.iflytek.autofly.voicecore.aidl.IRecListener"
        private const val CREATE_SESSION = 1
        private const val SESSION_START = 2
        private const val SESSION_STOP = 3
        private const val DESTROY_SESSION = 4
        private const val RECORD_DATA = 1
        private const val RECORD_STATE = 2
        /** Which of the recorder's streams: the driver's side microphone after its noise and echo clean-up. */
        private const val DRIVER_SIDE = 2
        private const val BIND_MS = 3_000L
        /** No sound for this long means the car's assistant is not recording (switched off, or busy with its own session). */
        private const val QUIET_MS = 3_000L
        /** About four seconds of the recorder's 32 ms blocks. */
        private const val QUEUED_CHUNKS = 128

        /**
         * A listener on the car's recorder, already receiving sound; null when the car has no such service (another
         * head unit, the emulator), in which case the caller opens the microphone itself. Throws when the service is
         * there but gives no sound: the car's assistant is switched off, or has stopped recording for now.
         */
        fun open(context: Context): CarMic? {
            val bound = CountDownLatch(1)
            var binder: IBinder? = null
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, service: IBinder) {
                    binder = service
                    bound.countDown()
                }
                override fun onServiceDisconnected(name: ComponentName) = Unit
                override fun onNullBinding(name: ComponentName) = bound.countDown()
            }
            val asked = runCatching { context.bindService(Intent(ACTION).setPackage(PACKAGE), connection, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
            val service = if (asked && bound.await(BIND_MS, TimeUnit.MILLISECONDS)) binder else null
            if (service == null) {
                runCatching { context.unbindService(connection) }
                return null
            }
            val mic = CarMic(context, connection, service)
            try {
                val opened = mic.call(CREATE_SESSION) { writeStrongBinder(mic.listener) }
                val started = if (opened == 0) mic.call(SESSION_START) { writeInt(DRIVER_SIDE) } else opened
                // Proof that it records: a first sample. The rest of its buffer stays with the reader.
                mic.samples.read(ShortArray(1))
                Log.i(TAG, "listening through the car's own recorder (start answered $started)")
                return mic
            } catch (e: Exception) {
                mic.close()
                throw IOException("the car's own assistant is not recording", e)
            }
        }
    }
}
