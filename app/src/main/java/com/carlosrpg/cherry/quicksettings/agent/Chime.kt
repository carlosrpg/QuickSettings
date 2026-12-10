package com.carlosrpg.cherry.quicksettings.agent

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log

/** The "I'm listening" chime ([LiveSession.chime]), played the instant the wake phrase is heard, from any thread. */
object Chime {
    private val sound by lazy { LiveSession.chime() }

    fun play(usage: Int) {
        try {
            val pcm = sound
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(LiveSession.RATE_OUT).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(pcm.size)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcm, 0, pcm.size)
            track.setNotificationMarkerPosition(pcm.size / 2)
            track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(t: AudioTrack) = t.release()
                override fun onPeriodicNotification(t: AudioTrack) = Unit
            }, android.os.Handler(android.os.Looper.getMainLooper()))
            track.play()
        } catch (e: Exception) {
            Log.w("QsLive", "chime not played: $e")
        }
    }
}
