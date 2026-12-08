package com.carlosrpg.cherry.quicksettings.overlay

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * The car's voice avatar: the small animated figure the head unit's voice app keeps in the top-left
 * corner, over the status bar. That app's sprite service takes the voice engine's decisions as a
 * JSON `decision` extra; one whose `position` is 0 takes the figure off the screen, any other brings it
 * back. The voice engine sends a new decision with each voice session, so the figure returns
 * after one: [AvatarKeeper] sends the hide again whenever the window shows.
 *
 * Screen only: nothing reaches the car's controllers.
 */
object VoiceAvatar {
    const val PACKAGE = "com.desaysv.voicezone"
    private const val SERVICE = "com.desaysv.voicezone.service.SpriteService"
    private const val ACTION = "com.desaysv.sprite.action.start"

    /** The decision that hides ([visible] false) or shows the figure. No `action`, so nothing animates. */
    fun decision(visible: Boolean) = """{"position":${if (visible) 1 else 0}}"""

    /** False when the service is missing (other firmware) or refuses the start. */
    fun send(context: Context, visible: Boolean): Boolean = runCatching {
        val intent = Intent(ACTION).setComponent(ComponentName(PACKAGE, SERVICE)).putExtra("decision", decision(visible))
        context.startService(intent) != null
    }.getOrDefault(false)
}

/**
 * When to send [VoiceAvatar]'s hide or show, given whether the window is on screen.
 *
 * Hides whenever the window is listed, at most every [HIDE_GAP_MS] so a service that ignores the request is not
 * flooded. With no window list (accessibility not granted) it can't see the figure, so it sends the hide blind,
 * every [BLIND_GAP_MS]. Turning the setting off sends one show; a start with the setting off sends nothing.
 */
class AvatarKeeper {
    enum class Send { HIDE, SHOW }

    private var enabled = false
    private var lastHide = Long.MIN_VALUE

    /** [shown] is null when the window list can't be read. */
    fun check(enabled: Boolean, shown: Boolean?, now: Long): Send? {
        val wasEnabled = this.enabled
        this.enabled = enabled
        if (!enabled) {
            lastHide = Long.MIN_VALUE
            return if (wasEnabled) Send.SHOW else null
        }
        val gap = when {
            !wasEnabled -> 0L
            shown == true -> HIDE_GAP_MS
            shown == null -> BLIND_GAP_MS
            else -> return null
        }
        if (lastHide != Long.MIN_VALUE && now - lastHide < gap) return null
        lastHide = now
        return Send.HIDE
    }

    companion object {
        const val HIDE_GAP_MS = 2_000L
        const val BLIND_GAP_MS = 15_000L
    }
}
