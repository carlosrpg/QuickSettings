package com.carlosrpg.cherry.quicksettings.wheel

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The voice engine behind the car's own assistant, and the car's Settings > Voice switch.
 *
 * With that switch off the car answers each short press of the voice button with a notice that its assistant is off,
 * which no app can close. With it on there is no notice, and the assistant has to be kept from opening by suspending it.
 * The engine throws away a suspend that arrives while the switch is off, but the car's voice service remembers having
 * sent it and does not send it again: so it also goes to the engine directly, on every press and when the switch goes on.
 */
internal object CarVoiceEngine {
    private const val PACKAGE = "com.iflytek.cutefly.speechclient.hmi"
    private const val SERVICE = "com.iflytek.auto.speechclient.sdk.SpeechClientService"
    private const val EXTRA_SUSPEND = "stopvr"
    private const val SWITCH = "com.iflytek.autofly.IFLY_SPEECH_FUNCTION"
    private const val WAKE_WORD = "com.iflytek.autofly.IFLY_SPEECH_WAKE"

    /**
     * Lets go of the microphone and ignores every request to open, until resumed. There is no resume here: the car's
     * voice service sends it, and holds it back while reversing or a call keeps the assistant suspended too.
     * False when the service is missing (other firmware) or refuses the start.
     */
    fun suspend(context: Context): Boolean = runCatching {
        val intent = Intent().setComponent(ComponentName(PACKAGE, SERVICE)).putExtra(EXTRA_SUSPEND, context.packageName)
        context.startService(intent) != null
    }.getOrDefault(false)

    /** The car's Settings > Voice switch, now and at each change. */
    fun switchedOn(context: Context): Flow<Boolean> = setting(context, SWITCH)

    /** Whether the car's assistant answers to its own wake word, now and at each change. */
    fun wakeWordOn(context: Context): Flow<Boolean> = setting(context, WAKE_WORD)

    /** On when the car has never stored it, as the car reads it. */
    private fun setting(context: Context, key: String): Flow<Boolean> = callbackFlow {
        val resolver = context.contentResolver
        fun read() = Settings.System.getInt(resolver, key, 1) == 1
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) { trySend(read()) }
        }
        resolver.registerContentObserver(Settings.System.getUriFor(key), false, observer)
        trySend(read())
        awaitClose { resolver.unregisterContentObserver(observer) }
    }.conflate().distinctUntilChanged()
}
