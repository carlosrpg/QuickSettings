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

    @Test fun `km per litre is over the km the engine ran, when the car said`() {
        val t = Trip(1, 1, 2, 41.6, 1, null, 0.1, 6.0, engineKm = 1.2)
        assertThat(t.kmPerL!!).isWithin(1e-9).of(12.0)
        assertThat(t.fuelPer100!!).isWithin(1e-9).of(0.1 / 1.2 * 100)
        // Unknown engine km: the whole trip, as before.
        assertThat(Trip(1, 1, 2, 40.0, 1, null, 2.0, null).kmPerL!!).isWithin(1e-9).of(20.0)
        // Too few engine km for a rate.
        assertThat(Trip(1, 1, 2, 40.0, 1, null, 0.1, null, engineKm = 0.2).kmPerL).isNull()
    }
}
