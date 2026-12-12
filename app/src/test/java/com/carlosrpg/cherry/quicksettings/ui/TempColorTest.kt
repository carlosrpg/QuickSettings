package com.carlosrpg.cherry.quicksettings.ui

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TempColorTest {
    @Test
    fun `the middle colour sits at the outside temperature and the range ends at blue and orange`() {
        assertThat(Qs.tempColor(16, 22)).isEqualTo(Qs.Cool)
        assertThat(Qs.tempColor(22, 22)).isEqualTo(Qs.Mid)
        assertThat(Qs.tempColor(30, 22)).isEqualTo(Qs.Warm)
        // No outside reading: 25 °C stands in.
        assertThat(Qs.tempColor(25, null)).isEqualTo(Qs.Mid)
        assertThat(Qs.tempColor(null, 20)).isEqualTo(Qs.Mid)
    }

    @Test
    fun `an outside temperature beyond the range puts the middle colour at that end`() {
        assertThat(Qs.tempColor(16, 14)).isEqualTo(Qs.Mid)
        assertThat(Qs.tempColor(30, 14)).isEqualTo(Qs.Warm)
        assertThat(Qs.tempColor(16, 35)).isEqualTo(Qs.Cool)
        assertThat(Qs.tempColor(30, 35)).isEqualTo(Qs.Mid)
    }

    @Test
    fun `every setting has a colour of its own`() {
        for (outside in listOf(5, 14, 16, 22, 30, 40)) {
            assertThat((16..30).map { Qs.tempColor(it, outside) }.distinct()).hasSize(15)
        }
    }
}
