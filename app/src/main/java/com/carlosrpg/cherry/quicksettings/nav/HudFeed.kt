package com.carlosrpg.cherry.quicksettings.nav

import app.jconfig.carbus.carinfo.HudGuidance

/**
 * The patched Waze's next turn as head-up display frames: the start frame once per route, then
 * only the frames whose content changed, and the stop frame when the route ends.
 */
class HudFeed {
    private val sent = HashMap<Int, List<Int>>()

    /** True between a route's start frame and its stop frame. */
    var active = false
        private set

    /** The frames to send for [turn] (null: no route, or the feed is off). */
    fun frames(turn: NavTurn?): List<IntArray> {
        if (turn == null) {
            if (!active) return emptyList()
            active = false
            sent.clear()
            return listOf(HudGuidance.STOP)
        }
        val out = mutableListOf<IntArray>()
        if (!active) {
            active = true
            out += HudGuidance.START
        }
        // An empty street clears the last one: after a turn onto an unnamed road the old name would stay up.
        val frames = listOf(HudGuidance.street(turn.street.orEmpty())) +
            turn.turnMeters?.let { HudGuidance.turn(iconOf(turn.maneuver), it) }.orEmpty() +
            turn.remainingMeters?.let(HudGuidance::remaining).orEmpty()
        for (frame in frames) {
            if (sent.put(frame[0], frame.toList()) != frame.toList()) out += frame
        }
        return out
    }

    companion object {
        /** The display's manoeuvre code for a Waze instruction name; no icon for one it has none for. */
        fun iconOf(maneuver: String?): Int = when (maneuver) {
            "TURN_LEFT", "PREPARE_TURN_LEFT" -> HudGuidance.ICON_LEFT
            "TURN_RIGHT", "PREPARE_TURN_RIGHT" -> HudGuidance.ICON_RIGHT
            "KEEP_LEFT", "SLIGHT_LEFT", "EXIT_LEFT", "PREPARE_EXIT_LEFT" -> HudGuidance.ICON_KEEP_LEFT
            "KEEP_RIGHT", "SLIGHT_RIGHT", "EXIT_RIGHT", "PREPARE_EXIT_RIGHT" -> HudGuidance.ICON_KEEP_RIGHT
            "SHARP_LEFT" -> HudGuidance.ICON_SHARP_LEFT
            "SHARP_RIGHT" -> HudGuidance.ICON_SHARP_RIGHT
            "CONTINUE_STRAIGHT", "ENTER_HOV_LANE" -> HudGuidance.ICON_STRAIGHT
            "U_TURN" -> HudGuidance.ICON_U_TURN
            "ROUNDABOUT_ENTER", "ROUNDABOUT_EXIT" -> HudGuidance.ICON_ROUNDABOUT
            "ROUNDABOUT_RIGHT", "ROUNDABOUT_EXIT_RIGHT" -> HudGuidance.ICON_ROUNDABOUT_RIGHT
            "ROUNDABOUT_STRAIGHT", "ROUNDABOUT_EXIT_STRAIGHT" -> HudGuidance.ICON_ROUNDABOUT_STRAIGHT
            "ROUNDABOUT_U", "ROUNDABOUT_EXIT_U" -> HudGuidance.ICON_ROUNDABOUT_U
            "ROUNDABOUT_LEFT", "ROUNDABOUT_EXIT_LEFT" -> HudGuidance.ICON_ROUNDABOUT_LEFT
            "APPROACHING_DESTINATION", "APPROACHING_STOP_POINT" -> HudGuidance.ICON_DESTINATION
            else -> HudGuidance.ICON_NONE
        }

        /** The second stop frame, this long after the first unless a route started again. */
        const val STOP_REPEAT_MS = 1500L
    }
}
