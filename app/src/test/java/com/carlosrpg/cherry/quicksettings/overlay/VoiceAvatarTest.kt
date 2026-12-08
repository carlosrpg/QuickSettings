package com.carlosrpg.cherry.quicksettings.overlay

import com.carlosrpg.cherry.quicksettings.overlay.AvatarKeeper.Companion.BLIND_GAP_MS
import com.carlosrpg.cherry.quicksettings.overlay.AvatarKeeper.Companion.HIDE_GAP_MS
import com.carlosrpg.cherry.quicksettings.overlay.AvatarKeeper.Send
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class VoiceAvatarTest {
    @Test
    fun `position 0 hides and 1 shows`() {
        assertThat(VoiceAvatar.decision(false)).isEqualTo("""{"position":0}""")
        assertThat(VoiceAvatar.decision(true)).isEqualTo("""{"position":1}""")
    }

    @Test
    fun `off from the start sends nothing`() {
        val keeper = AvatarKeeper()
        assertThat(keeper.check(false, true, 0)).isNull()
        assertThat(keeper.check(false, null, 100_000)).isNull()
    }

    @Test
    fun `turning on hides at once, even when not seen`() {
        val keeper = AvatarKeeper()
        assertThat(keeper.check(true, false, 1_000)).isEqualTo(Send.HIDE)
    }

    @Test
    fun `a returning figure is hidden again, no more often than the gap`() {
        val keeper = AvatarKeeper()
        keeper.check(true, true, 0)
        assertThat(keeper.check(true, true, HIDE_GAP_MS - 1)).isNull()
        assertThat(keeper.check(true, false, HIDE_GAP_MS)).isNull()
        assertThat(keeper.check(true, true, HIDE_GAP_MS)).isEqualTo(Send.HIDE)
    }

    @Test
    fun `without a window list it hides blind at the slow gap`() {
        val keeper = AvatarKeeper()
        keeper.check(true, null, 0)
        assertThat(keeper.check(true, null, BLIND_GAP_MS - 1)).isNull()
        assertThat(keeper.check(true, null, BLIND_GAP_MS)).isEqualTo(Send.HIDE)
    }

    @Test
    fun `turning off shows once, turning on again hides at once`() {
        val keeper = AvatarKeeper()
        keeper.check(true, true, 0)
        assertThat(keeper.check(false, false, 10)).isEqualTo(Send.SHOW)
        assertThat(keeper.check(false, true, 20)).isNull()
        assertThat(keeper.check(true, false, 30)).isEqualTo(Send.HIDE)
    }
}
