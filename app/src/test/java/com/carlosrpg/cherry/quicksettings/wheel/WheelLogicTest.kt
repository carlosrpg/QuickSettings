package com.carlosrpg.cherry.quicksettings.wheel

import app.jconfig.carbus.carinfo.BatteryMode
import app.jconfig.carbus.carinfo.RegenLevel
import com.carlosrpg.cherry.quicksettings.settings.WheelAction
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
    fun `gesture mapping picks the short release and the long press of the voice and star buttons`() {
        assertThat(starGesture(6, 1)).isEqualTo(WheelGesture.VOICE_LONG)
        assertThat(starGesture(6, 3)).isEqualTo(WheelGesture.VOICE_SHORT)
        assertThat(starGesture(6, 4)).isNull()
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
    }

    @Test
    fun `the star stays with the car when only its long press has an action, so the short one keeps the stock action`() {
        assertThat(starTaken(short = WheelAction.DEFAULT, long = WheelAction.OPEN_APP)).isFalse()
        assertThat(starTaken(short = WheelAction.DEFAULT, long = WheelAction.DEFAULT)).isFalse()
        assertThat(starTaken(short = WheelAction.OPEN_APP, long = WheelAction.DEFAULT)).isTrue()
        assertThat(starTaken(short = WheelAction.OPEN_APP, long = WheelAction.OPEN_APP)).isTrue()
    }

    @Test
    fun `the star is heard on the key of its stock action while the car has it, and on no other button's key`() {
        // Vehicle settings, headrest speakers, camera photo, head-up display, mirrors, source, WeChat, wheel heating, energy recovery.
        for ((action, type) in listOf(2 to 12, 7 to 28, 8 to 34, 10 to 27, 11 to 24, 12 to 4, 13 to 29, 15 to 37, 16 to 40)) {
            assertThat(isStarKey(type, taken = false, action)).isTrue()
            assertThat(ALL_STAR_TYPES.toList()).contains(type)
        }
        assertThat(isStarKey(4, taken = false, action = 11)).isFalse()
        assertThat(isStarKey(24, taken = true, action = 11)).isFalse()
        // Never picked: the mirrors or the source, by model.
        assertThat(listOf(24, 4, 34).map { isStarKey(it, taken = false, action = null) }).containsExactly(true, true, false).inOrder()
        // The custom key is the star whatever is set.
        for (taken in listOf(true, false)) assertThat(isStarKey(19, taken, action = 9)).isTrue()
    }

    @Test
    fun `an action picked in the car while the star is customized wins over the recorded one`() {
        val ours = setOf(13, 2)
        assertThat(ownStarAction(setting = 13, recorded = 16, ours)).isEqualTo(16)
        assertThat(ownStarAction(setting = 2, recorded = 11, ours)).isEqualTo(11)
        assertThat(ownStarAction(setting = 12, recorded = 16, ours)).isEqualTo(12)
        assertThat(ownStarAction(setting = null, recorded = 16, ours)).isEqualTo(16)
        assertThat(ownStarAction(setting = 2, recorded = null, ours)).isNull()
    }

    @Test
    fun `a star key that does not do the action set in the car is noticed`() {
        for ((type, action) in listOf(12 to 2, 19 to 0, 19 to 2, 19 to 9, 19 to 15, 29 to 13, 40 to 16)) assertThat(carServes(type, action)).isTrue()
        for ((type, action) in listOf(12 to 11, 12 to 16, 19 to 11, 19 to 13, 19 to 16, 40 to 11)) assertThat(carServes(type, action)).isFalse()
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
        assertThat(mappingSatisfied(starTaken = false, WheelMode.VR, appliedMode = null)).isTrue()
        assertThat(mappingSatisfied(starTaken = false, WheelMode.VR, appliedMode = WheelMode.VR)).isFalse()
        assertThat(mappingSatisfied(starTaken = true, WheelMode.VR, appliedMode = null)).isFalse()
        assertThat(mappingSatisfied(starTaken = true, WheelMode.VR, appliedMode = WheelMode.VR)).isTrue()
        assertThat(mappingSatisfied(starTaken = true, WheelMode.VR, appliedMode = WheelMode.CARINFO)).isFalse()
        assertThat(mappingSatisfied(starTaken = true, WheelMode.CARINFO, appliedMode = WheelMode.VR)).isFalse()
        assertThat(mappingSatisfied(starTaken = true, WheelMode.AUTO, appliedMode = WheelMode.VR)).isTrue()
        assertThat(mappingSatisfied(starTaken = true, WheelMode.AUTO, appliedMode = WheelMode.CARINFO)).isTrue()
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
    fun `the recents icon is the one pressed right before the screen came up`() {
        val button = RecentsButton()
        assertThat(button.recentsShown(at = 100)).isNull() // opened by this app, nothing pressed
        button.clicked(icon = 3, at = 1_000)
        assertThat(button.recentsShown(at = 1_400)).isEqualTo(3)
        assertThat(button.recentsShown(at = 1_500)).isNull() // one press explains one screen
        button.clicked(icon = 1, at = 2_000)
        assertThat(button.recentsShown(at = 9_000)).isNull()
        button.clicked(icon = -1, at = 10_000) // a press elsewhere on the bar
        assertThat(button.recentsShown(at = 10_100)).isNull()
    }

    @Test
    fun `a key delivered twice counts once, two quick presses count twice`() {
        val keys = RepeatedKeys()
        val seen = listOf(0 to 0L, 0 to 2L, 3 to 80L, 3 to 83L, 0 to 200L, 3 to 280L, 3 to 900L)
        assertThat(seen.map { (action, at) -> keys.isRepeat(12, action, at) })
            .containsExactly(false, true, false, true, false, false, false).inOrder()
    }

    @Test
    fun `a long press counts once however often the car repeats it, and not again for three seconds`() {
        val once = LongPressOnce()
        fun counted(vararg events: Pair<Int, Long>) = events.filter { (action, at) -> once.counts(action, at) }
        // Held for five seconds, ending as a short release: only the first press and long press count.
        assertThat(counted(0 to 0L, 1 to 700L, 0 to 1_000L, 1 to 1_700L, 0 to 4_000L, 1 to 4_700L, 0 to 4_900L, 3 to 5_000L))
            .containsExactly(0 to 0L, 1 to 700L).inOrder()
        // Short presses are not slowed down.
        assertThat(counted(0 to 5_100L, 3 to 5_200L, 0 to 5_400L, 3 to 5_500L)).hasSize(4)
        // A new long press counts, one right after it does not, a later one does.
        assertThat(counted(0 to 6_000L, 1 to 6_700L, 4 to 7_000L)).contains(1 to 6_700L)
        assertThat(counted(0 to 7_500L, 1 to 8_200L, 4 to 8_400L)).doesNotContain(1 to 8_200L)
        assertThat(counted(0 to 9_000L, 1 to 9_700L, 4 to 9_900L)).contains(1 to 9_700L)
    }

    @Test
    fun `the car's assistant is given back only when something can open it`() {
        assertThat(keepCarAssistantSuspended(switchedOff = true, shortPress = WheelAction.DEFAULT, carWakeWord = true)).isTrue()
        assertThat(keepCarAssistantSuspended(switchedOff = false, shortPress = WheelAction.ASSISTANT, carWakeWord = false)).isTrue()
        assertThat(keepCarAssistantSuspended(switchedOff = false, shortPress = WheelAction.ASSISTANT, carWakeWord = true)).isFalse()
        assertThat(keepCarAssistantSuspended(switchedOff = false, shortPress = WheelAction.DEFAULT, carWakeWord = false)).isFalse()
    }
}
