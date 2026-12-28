package com.carlosrpg.cherry.quicksettings.car

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TyrePressureTest {
    @Test
    fun `each wheel is a byte in steps of 1,373 kPa, empty with no reading`() {
        val kpa = tyreKpa(intArrayOf(181, 255, 0, 100))!!
        assertThat(kpa[0]).isWithin(0.01).of(248.51)
        assertThat(kpa[1]).isNull()
        assertThat(kpa[2]).isNull()
        assertThat(kpa[3]).isWithin(0.01).of(137.3)
        assertThat(tyreKpa(intArrayOf(0))).isNull() // what the car's service answers before the item arrives
    }
}
