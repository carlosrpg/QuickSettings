package com.carlosrpg.cherry.quicksettings.cluster

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ClusterMoveTest {
    private fun move(front: String?, shown: String?) = clusterMove(front, shown, self = "me")

    @Test
    fun `another app in front takes the place of the one on the cluster`() {
        assertThat(move("maps", null)).isEqualTo(ClusterMove.Send("maps"))
        assertThat(move("maps", "waze")).isEqualTo(ClusterMove.Send("maps"))
    }

    @Test
    fun `the same app, or none that can be shown, brings back the one there`() {
        for (front in listOf("waze", "me", "com.desaysv.launcher", null)) {
            assertThat(move(front, "waze")).isEqualTo(ClusterMove.BringBack)
        }
        assertThat(move("com.desaysv.launcher", null)).isEqualTo(ClusterMove.Nothing)
    }
}
