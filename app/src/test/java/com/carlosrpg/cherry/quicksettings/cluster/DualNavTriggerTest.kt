package com.carlosrpg.cherry.quicksettings.cluster

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class DualNavTriggerTest {
    private val waze = "com.carlosrpg.waze"
    private val splash = "$waze/com.waze.FreeMapAppActivity"
    private val main = "$waze/com.waze.MainActivity"
    private val launcher = "com.android.car.carlauncher/.CarLauncher"
    private val trigger = DualNavTrigger(
        mapOf(waze to "com.waze.MainActivity"), mapOf(waze to "com.waze.FreeMapAppActivity"), quietMs = 10_000,
    )

    /** Waze's cluster window is there unless a test says otherwise. */
    private fun front(
        screen: String?, at: Long, enabled: Boolean = true, onCluster: String? = null,
        clusterWindow: Boolean? = true, lastBringBack: Long = Long.MIN_VALUE,
    ) = trigger.onFront(screen, enabled, onCluster, clusterWindow, lastBringBack, at)

    @Test
    fun `sends when waze's main screen comes to the front`() {
        assertThat(front(launcher, 0)).isFalse()
        assertThat(front(main, 1)).isTrue()
    }

    @Test
    fun `waits for the main screen after the splash on a cold start`() {
        front(launcher, 0)
        assertThat(front(splash, 1)).isFalse()
        assertThat(front(main, 2)).isTrue()
    }

    @Test
    fun `does not send again while waze stays in front with its cluster window`() {
        front(main, 0)
        assertThat(front(main, 20_000)).isFalse()
    }

    @Test
    fun `screens coming and going while it settles after a send do not send it again`() {
        assertThat(front(main, 0)).isTrue()
        assertThat(front(launcher, 1_000)).isFalse()
        assertThat(front(main, 2_000, clusterWindow = false)).isFalse()
        assertThat(front(main, 9_000, clusterWindow = false)).isFalse()
    }

    @Test
    fun `restarted with no other screen in between, its missing cluster window sends it again`() {
        front(main, 0)
        assertThat(front(main, 20_000, clusterWindow = false)).isTrue()
    }

    @Test
    fun `a bring-back while it stays in front stays`() {
        front(main, 0)
        assertThat(front(main, 20_000, clusterWindow = false, lastBringBack = 15_000)).isFalse()
    }

    @Test
    fun `after a bring-back, coming to the front again sends it`() {
        front(main, 0)
        front(launcher, 20_000, clusterWindow = false, lastBringBack = 15_000)
        assertThat(front(main, 21_000, clusterWindow = false, lastBringBack = 15_000)).isTrue()
    }

    @Test
    fun `sends again after leaving and coming back, even if believed on the cluster`() {
        front(main, 0)
        front(launcher, 20_000, onCluster = waze)
        assertThat(front(main, 21_000, onCluster = waze)).isTrue()
    }

    @Test
    fun `leaves another app on the cluster, other apps and the switch off alone`() {
        assertThat(front(main, 0, onCluster = "other.app")).isFalse()
        front(launcher, 1)
        assertThat(front(main, 2, enabled = false)).isFalse()
        assertThat(front("com.waze/com.waze.MainActivity", 3, clusterWindow = false)).isFalse()
    }

    @Test
    fun `an unknown front app changes nothing`() {
        front(main, 0)
        assertThat(front(null, 20_000)).isFalse()
        assertThat(front(main, 20_001)).isFalse()
    }
}
