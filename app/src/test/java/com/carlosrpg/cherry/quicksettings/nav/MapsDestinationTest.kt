package com.carlosrpg.cherry.quicksettings.nav

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MapsDestinationTest {
    @Test
    fun `the destination is the part before the arrival`() {
        assertThat(mapsDestination("Aeroporto Internacional de San José - Chegada: 05:11 -8 GMT")).isEqualTo("Aeroporto Internacional de San José")
        assertThat(mapsDestination("Rua Augusta · Arrival 17:40")).isEqualTo("Rua Augusta")
    }

    @Test
    fun `a line without a separator is not a destination`() {
        assertThat(mapsDestination("Toward Main St")).isNull()
        assertThat(mapsDestination("R. Augusta - Consolação")).isNull()
        assertThat(mapsDestination(null)).isNull()
    }

    @Test
    fun `the exit action is found by its title`() {
        assertThat(isStopTitle("Sair da navegação")).isTrue()
        assertThat(isStopTitle("Exit navigation")).isTrue()
        assertThat(isStopTitle("Mute")).isFalse()
        assertThat(isStopTitle(null)).isFalse()
    }

    @Test
    fun `the exit action is the one about navigation, never sharing or sound`() {
        assertThat(stopIndex(listOf("Sair da navegação"))).isEqualTo(0)
        assertThat(stopIndex(listOf("Stop sharing trip", "Exit navigation"))).isEqualTo(1)
        assertThat(stopIndex(listOf("Parar áudio"))).isNull()
        assertThat(stopIndex(listOf("Stop", "Quit"))).isNull()
    }
}
