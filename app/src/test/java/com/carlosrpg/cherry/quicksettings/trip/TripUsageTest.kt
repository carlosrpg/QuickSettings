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

    @Test fun `the fuel answers for the engine's km and for the charge the engine left in the battery`() {
        // 100 km on the engine, which also put 3.3 kWh into the battery: 20 km more at 16.5 kWh/100 km.
        val t = Trip(1, 1, 2, 150.0, 1, null, 8.0, 4.95, energyEstimated = false, engineKm = 100.0, engineNetKwh = 3.3)
        assertThat(t.energyPer100!!).isWithin(1e-9).of(16.5) // 4.95 net and the engine's 3.3, over the 50 km with the engine off
        assertThat(t.fuelKm).isWithin(1e-9).of(120.0)
        assertThat(t.kmPerL!!).isWithin(1e-9).of(15.0)
        // The battery helped the engine along: those km are the battery's, not the fuel's.
        assertThat(Trip(1, 1, 2, 150.0, 1, null, 8.0, 9.9, engineKm = 100.0, engineNetKwh = -1.65).fuelKm).isWithin(1e-9).of(90.0)
        // A trip from before the net change was kept: the rises put down to the engine stand in for it.
        val old = Trip(1, 1, 2, 48.0, 1, null, 2.6, 3.65, engineKm = 19.8, engineChargeKwh = 0.83)
        assertThat(old.energyPer100!!).isWithin(0.05).of(15.9)
        // An electric rate that can't be right doesn't value the charge.
        assertThat(Trip(1, 1, 2, 22.5, 1, null, 1.8, -1.5, engineKm = 12.5, engineNetKwh = 1.65).fuelKm).isWithin(1e-9).of(22.5)
        // Under 1 km on the battery: the earlier trips' average values the charge, not this trip's own 20 kWh/100 km.
        val short = Trip(1, 1, 2, 100.8, 1, null, 8.0, -0.84, engineKm = 100.0, engineNetKwh = 1.0, refKwhPer100 = 12.5)
        assertThat(short.fuelKm).isWithin(1e-9).of(108.0)
        val earlier = listOf(Trip(1, 1, 2, 40.0, 1, null, null, 6.0, energyEstimated = false), Trip(2, 1, 2, 20.0, 1, null, null, 3.6, energyEstimated = false), Trip(3, 1, 2, 0.8, 1, null, null, 0.12, energyEstimated = false))
        assertThat(electricAverage(earlier)!!).isWithin(1e-9).of(16.0) // 9.6 kWh over 60 km; the 0.8 km trip is left out
        // Once a trip measured its own stretches on the battery, those count, in kWh of the capacity in use now.
        val measured = earlier + Trip(4, 1, 2, 12.0, 1, null, null, 2.0, energyEstimated = false, evKm = 10.0, evKwh = 1.5, capacityKwh = 18.0)
        assertThat(electricAverage(measured, 16.8)!!).isWithin(1e-9).of(14.0)
        // The car never said whether the engine ran: the whole trip, for both.
        assertThat(Trip(1, 1, 2, 40.0, 1, null, 2.0, 6.0).kmPerL!!).isWithin(1e-9).of(20.0)
        assertThat(Trip(1, 1, 2, 40.0, 1, null, 2.0, 6.0).energyPer100!!).isWithin(1e-9).of(15.0)
    }
}
