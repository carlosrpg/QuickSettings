package com.carlosrpg.cherry.quicksettings.trip

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TripUsageTest {
    private val settings = TripSettings()
    private fun trip(fuelL: Double?, kwh: Double?) =
        Trip(1, 1, 2, 100.0, 1, null, fuelL, kwh, socStart = 80, socEnd = 70, fuelPctStart = 50, fuelPctEnd = 40)

    @Test fun `shares come from the capacities when the amounts are known`() {
        val t = trip(fuelL = 6.0, kwh = 9.15)
        assertThat(t.tankUsedPct(settings)).isEqualTo(10) // 6 of 60 L
        assertThat(t.batteryUsedPct(settings)).isEqualTo(50) // 9.15 of 18.3 kWh
    }

    @Test fun `without amounts the gauges' drop is used`() {
        val t = trip(fuelL = null, kwh = null)
        assertThat(t.tankUsedPct(settings)).isEqualTo(10)
        assertThat(t.batteryUsedPct(settings)).isEqualTo(10)
    }
}
