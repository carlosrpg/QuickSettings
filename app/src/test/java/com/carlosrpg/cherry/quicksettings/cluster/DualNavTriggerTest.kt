package com.carlosrpg.cherry.quicksettings.cluster

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class DualNavTriggerTest {
    private val waze = "com.carlosrpg.waze"
    private val splash = "$waze/com.waze.FreeMapAppActivity"
    private val main = "$waze/com.waze.MainActivity"
    private val launcher = "com.android.car.carlauncher/.CarLauncher"
    private val trigger = DualNavTrigger(mapOf(waze to "com.waze.MainActivity"))

    @Test
    fun `sends when waze's main screen comes to the front`() {
        assertThat(trigger.onFront(launcher, enabled = true, onCluster = null)).isFalse()
        assertThat(trigger.onFront(main, enabled = true, onCluster = null)).isTrue()
    }

    @Test
    fun `waits for the main screen after the splash on a cold start`() {
        trigger.onFront(launcher, enabled = true, onCluster = null)
        assertThat(trigger.onFront(splash, enabled = true, onCluster = null)).isFalse()
        assertThat(trigger.onFront(main, enabled = true, onCluster = null)).isTrue()
    }

    @Test
    fun `does not send again while waze stays in front, so a bring-back stays`() {
        trigger.onFront(main, enabled = true, onCluster = null)
        assertThat(trigger.onFront(main, enabled = true, onCluster = null)).isFalse()
        assertThat(trigger.onFront(splash, enabled = true, onCluster = null)).isFalse()
    }

    @Test
    fun `sends again after leaving and coming back, even if believed on the cluster`() {
        trigger.onFront(main, enabled = true, onCluster = null)
        trigger.onFront(launcher, enabled = true, onCluster = waze)
        assertThat(trigger.onFront(main, enabled = true, onCluster = waze)).isTrue()
    }

    @Test
    fun `leaves another app on the cluster, other apps and the switch off alone`() {
        assertThat(trigger.onFront(main, enabled = true, onCluster = "other.app")).isFalse()
        trigger.onFront(launcher, enabled = true, onCluster = null)
        assertThat(trigger.onFront(main, enabled = false, onCluster = null)).isFalse()
        assertThat(trigger.onFront("com.waze/com.waze.MainActivity", enabled = true, onCluster = null)).isFalse()
    }

    @Test
    fun `an unknown front app changes nothing`() {
        trigger.onFront(main, enabled = true, onCluster = null)
        assertThat(trigger.onFront(null, enabled = true, onCluster = null)).isFalse()
        assertThat(trigger.onFront(main, enabled = true, onCluster = null)).isFalse()
    }
}
