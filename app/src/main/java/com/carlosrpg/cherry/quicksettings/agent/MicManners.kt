package com.carlosrpg.cherry.quicksettings.agent

import android.media.AudioManager
import android.os.SystemClock

/**
 * Manners for the wake listener while it holds the microphone itself (no car recorder to listen through). Waiting
 * for the wake phrase takes hours, and on this head unit a microphone that is held all that time gets in the way
 * of whoever else wants it. So the listener is a guest on it:
 *
 * - it gives the microphone up the moment another app starts recording or a call begins, and takes it back only
 *   once they are done ([whyYield], [whyWait]);
 * - a recorder that never stops (another always-on listener) is not waited for but shared with, and if holding
 *   the microphone turns out to mute that one, the listener backs off, for longer each time.
 *
 * Android tells any app who is recording (session, and whether the system is muting it), without saying which
 * app it is; that list is all this goes by. Not thread safe: one listener at a time.
 */
internal class MicManners(
    private val clients: () -> List<Client>,
    private val mode: () -> Int,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    /** One recording going on: its audio session, and whether the system is feeding it silence. */
    data class Client(val session: Int, val silenced: Boolean)

    enum class Reason { CALL, OTHER_APP, MUTING }

    constructor(audio: AudioManager) : this(
        { audio.activeRecordingConfigurations.map { Client(it.clientAudioSessionId, it.isClientSilenced) } },
        { audio.mode },
    )

    private val firstSeen = HashMap<Int, Long>()
    private var lasting = emptySet<Int>()
    private var mutedBefore = emptySet<Int>()
    private var backOffMs = FIRST_BACK_OFF_MS
    private var backOffUntil = 0L

    /**
     * Why the microphone may not be taken yet; null once it may. Asked again every moment while waiting. A recording
     * that has gone on for [LASTING_MS] is taken for one that never stops, and is no longer waited for.
     */
    fun whyWait(): Reason? {
        val t = now()
        val recording = clients()
        firstSeen.keys.retainAll(recording.map { it.session }.toSet())
        recording.forEach { firstSeen.putIfAbsent(it.session, t) }
        if (mode() != AudioManager.MODE_NORMAL) return Reason.CALL
        if (recording.any { t - firstSeen.getValue(it.session) < LASTING_MS }) return Reason.OTHER_APP
        if (recording.isNotEmpty() && t < backOffUntil) return Reason.MUTING
        lasting = recording.map { it.session }.toSet()
        // Muted before this listener came: not its doing, so no reason to leave later.
        mutedBefore = recording.filter { it.silenced }.map { it.session }.toSet()
        return null
    }

    /** Why the microphone, held under audio session [own], must be given up now; null to keep it. */
    fun whyYield(own: Int): Reason? {
        val reason = whyYield(own, clients(), lasting, mutedBefore, mode()) ?: return null
        if (reason == Reason.MUTING) {
            backOffUntil = now() + backOffMs
            backOffMs = (backOffMs * 2).coerceAtMost(MAX_BACK_OFF_MS)
        }
        return reason
    }

    companion object {
        /** Longer than a spoken search or a dictated message: what records this long is taken for an always-on listener. */
        const val LASTING_MS = 45_000L
        const val FIRST_BACK_OFF_MS = 60_000L
        const val MAX_BACK_OFF_MS = 30 * 60_000L

        fun whyYield(own: Int, recording: List<Client>, lasting: Set<Int>, mutedBefore: Set<Int>, mode: Int): Reason? {
            val others = recording.filter { it.session != own }
            return when {
                mode != AudioManager.MODE_NORMAL -> Reason.CALL
                others.any { it.silenced && it.session !in mutedBefore } -> Reason.MUTING
                others.any { it.session !in lasting } -> Reason.OTHER_APP
                else -> null
            }
        }
    }
}
