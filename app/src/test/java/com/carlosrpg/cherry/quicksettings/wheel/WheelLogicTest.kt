package com.carlosrpg.cherry.quicksettings.wheel

import app.jconfig.carbus.carinfo.BatteryMode
import app.jconfig.carbus.carinfo.RegenLevel
import com.carlosrpg.cherry.quicksettings.settings.WheelMode
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class WheelLogicTest {
    @Test
    fun `battery mode and regen cycle through every level and start from the first`() {
        assertThat(nextBatteryMode(null)).isEqualTo(BatteryMode.INITIAL)
        assertThat(nextBatteryMode(BatteryMode.INITIAL)).isEqualTo(BatteryMode.SMART)
        assertThat(nextBatteryMode(BatteryMode.SMART)).isEqualTo(BatteryMode.FORCED)
        assertThat(nextBatteryMode(BatteryMode.FORCED)).isEqualTo(BatteryMode.INITIAL)

        assertThat(nextRegen(null)).isEqualTo(RegenLevel.LOW)
        assertThat(nextRegen(RegenLevel.LOW)).isEqualTo(RegenLevel.MEDIUM)
        assertThat(nextRegen(RegenLevel.MEDIUM)).isEqualTo(RegenLevel.HIGH)
        assertThat(nextRegen(RegenLevel.HIGH)).isEqualTo(RegenLevel.LOW)
    }

    @Test
    fun `gesture mapping picks the long voice press and the star press and long events`() {
        // Voice long press is SMS type 6 action 1; its short release is never customized.
        assertThat(starGesture(6, 1)).isEqualTo(WheelGesture.VOICE_LONG)
        assertThat(starGesture(6, 3)).isNull()
        assertThat(starGesture(6, 0)).isNull()
        // Star short is release (3), star long is long press (1); press (0) and long release (4) are ignored.
        assertThat(starGesture(29, 3)).isEqualTo(WheelGesture.STAR_SHORT)
        assertThat(starGesture(29, 1)).isEqualTo(WheelGesture.STAR_LONG)
        assertThat(starGesture(29, 0)).isNull()
        assertThat(starGesture(29, 4)).isNull()
        // The star counts whatever key the car sends for it: on the car it came back as 19 after this app had asked for 12.
        for (type in listOf(12, 19, 29, 40)) {
            assertThat(starGesture(type, 3)).isEqualTo(WheelGesture.STAR_SHORT)
            assertThat(starGesture(type, 1)).isEqualTo(WheelGesture.STAR_LONG)
        }
        assertThat(starGesture(4, 3)).isNull()
    }

    @Test
    fun `media target prefers what is playing then the last opened app`() {
        assertThat(mediaTarget(playing = true, openPackage = "a", sessionPackage = "b", recent = listOf("c"))).isEqualTo("a")
        assertThat(mediaTarget(playing = true, openPackage = null, sessionPackage = "b", recent = listOf("c"))).isEqualTo("b")
        assertThat(mediaTarget(playing = false, openPackage = "a", sessionPackage = "b", recent = listOf("c"))).isEqualTo("a")
        assertThat(mediaTarget(playing = false, openPackage = null, sessionPackage = "b", recent = listOf("c"))).isEqualTo("c")
        assertThat(mediaTarget(playing = false, openPackage = null, sessionPackage = "b", recent = emptyList())).isEqualTo("b")
    }

    @Test
    fun `navigation target follows route, background app, last app, fallback`() {
        assertThat(chooseNavTarget("active", "bg", "last", "fallback")).isEqualTo("active")
        assertThat(chooseNavTarget(null, "bg", "last", "fallback")).isEqualTo("bg")
        assertThat(chooseNavTarget(null, null, "last", "fallback")).isEqualTo("last")
        assertThat(chooseNavTarget(null, null, null, "fallback")).isEqualTo("fallback")
    }

    @Test
    fun `mapping satisfaction detects missing restore and mode switches`() {
        assertThat(mappingSatisfied(starCustom = false, WheelMode.VR, appliedMode = null)).isTrue()
        assertThat(mappingSatisfied(starCustom = false, WheelMode.VR, appliedMode = WheelMode.VR)).isFalse()
        assertThat(mappingSatisfied(starCustom = true, WheelMode.VR, appliedMode = null)).isFalse()
        assertThat(mappingSatisfied(starCustom = true, WheelMode.VR, appliedMode = WheelMode.VR)).isTrue()
        assertThat(mappingSatisfied(starCustom = true, WheelMode.VR, appliedMode = WheelMode.CARINFO)).isFalse()
        assertThat(mappingSatisfied(starCustom = true, WheelMode.CARINFO, appliedMode = WheelMode.VR)).isFalse()
        assertThat(mappingSatisfied(starCustom = true, WheelMode.AUTO, appliedMode = WheelMode.VR)).isTrue()
        assertThat(mappingSatisfied(starCustom = true, WheelMode.AUTO, appliedMode = WheelMode.CARINFO)).isTrue()
    }

    @Test
    fun `media navigation toggle leaves navigation for media and anything else for navigation`() {
        val apps = listOf("nav", "nav2")
        assertThat(mediaNavChoice(foreground = "nav", media = "music", nav = "nav", apps)).isEqualTo("music")
        assertThat(mediaNavChoice(foreground = "nav2", media = "music", nav = "nav", apps)).isEqualTo("music")
        assertThat(mediaNavChoice(foreground = "music", media = "music", nav = "nav", apps)).isEqualTo("nav")
        assertThat(mediaNavChoice(foreground = "other", media = "music", nav = "nav", apps)).isEqualTo("nav")
        assertThat(mediaNavChoice(foreground = "nav", media = null, nav = "nav", apps)).isNull()
        assertThat(mediaNavChoice(foreground = "other", media = "music", nav = null, apps)).isEqualTo("music")
    }

    @Test
    fun `recent apps are listed once each, last opened first, without the hidden ones`() {
        val opened = listOf("a", "b", "home", "a", "c", "home", "b")
        assertThat(recentApps(opened, 2) { it != "home" }).containsExactly("b", "c").inOrder()
        assertThat(recentApps(opened, 9) { it != "home" }).containsExactly("b", "c", "a").inOrder()
    }

    @Test
    fun `a key delivered twice counts once, two quick presses count twice`() {
        val keys = RepeatedKeys()
        val seen = listOf(0 to 0L, 0 to 2L, 3 to 80L, 3 to 83L, 0 to 200L, 3 to 280L, 3 to 900L)
        assertThat(seen.map { (action, at) -> keys.isRepeat(12, action, at) })
            .containsExactly(false, true, false, true, false, false, false).inOrder()
    }
}
