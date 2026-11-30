package com.carlosrpg.cherry.quicksettings.cluster

/**
 * Tells a route starting from the nav notification blinking out during one: a rerouting or idle
 * update between turns reads as "no route" for a moment. A route counts as new only when none
 * was seen for [gapMs], so a mid-route bring-back to the centre screen is not undone.
 */
class RouteStarts(private val gapMs: Long = 2 * 60_000L) {
    private var active = false
    private var endedAt: Long? = null

    /** Feed each change of the routing package (null: no route); true when [pkg] starts a new route. */
    fun isNewRoute(pkg: String?, nowMs: Long): Boolean {
        val wasActive = active
        active = pkg != null
        if (pkg == null) {
            if (wasActive) endedAt = nowMs
            return false
        }
        if (wasActive) return true // another nav app took over
        val ended = endedAt
        return ended == null || nowMs - ended >= gapMs
    }
}
