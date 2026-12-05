package com.carlosrpg.cherry.quicksettings.nav

import app.jconfig.carbus.carinfo.HudGuidance
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class HudFeedTest {
    private fun types(frames: List<IntArray>) = frames.map { it[0] }

    @Test
    fun `a route starts once, then sends only what changed, and stops once`() {
        val feed = HudFeed()
        val turn = NavTurn("TURN_RIGHT", 350, 12_000, "Rua Augusta")
        // Start, street, turn (raw + shown), distance left (raw + shown).
        assertThat(types(feed.frames(turn))).containsExactly(52, 48, 49, 50, 51, 53).inOrder()
        assertThat(feed.frames(turn)).isEmpty()
        assertThat(types(feed.frames(turn.copy(turnMeters = 300)))).containsExactly(49, 50).inOrder()
        assertThat(feed.frames(null).map { it.toList() }).containsExactly(HudGuidance.STOP.toList())
        assertThat(feed.active).isFalse()
        assertThat(feed.frames(null)).isEmpty()
        // A new route sends everything again.
        assertThat(types(feed.frames(turn))).containsExactly(52, 48, 49, 50, 51, 53).inOrder()
    }

    @Test
    fun `a turn onto an unnamed road clears the street`() {
        val feed = HudFeed()
        feed.frames(NavTurn("TURN_LEFT", 100, null, "Rua Augusta"))
        assertThat(feed.frames(NavTurn("TURN_LEFT", 100, null, null)).map { it.toList() }).containsExactly(listOf(48, 0))
    }

    @Test
    fun `Waze instruction names map to the display's icons`() {
        assertThat(HudFeed.iconOf("ROUNDABOUT_EXIT_LEFT")).isEqualTo(HudGuidance.ICON_ROUNDABOUT_LEFT)
        assertThat(HudFeed.iconOf("PREPARE_EXIT_RIGHT")).isEqualTo(HudGuidance.ICON_KEEP_RIGHT)
        assertThat(HudFeed.iconOf("NAV_INSTR_NONE")).isEqualTo(HudGuidance.ICON_NONE)
        assertThat(HudFeed.iconOf(null)).isEqualTo(HudGuidance.ICON_NONE)
    }
}
