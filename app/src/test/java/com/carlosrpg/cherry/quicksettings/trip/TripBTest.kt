package com.carlosrpg.cherry.quicksettings.trip

import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.jupiter.api.Test

class TripBTest {
    private fun trip(at: Long = 1_000, km: Double = 10.0, kwh: Double? = 2.0) =
        Trip(at, at, at + 60_000, km, 60_000, null, null, kwh, energyEstimated = kwh == null)

    @Test
    fun `given readings, when Trip B resets, then the anchor starts at the new reading`() {
        val previous = TripBAnchor(startMs = 1_000, lastKm = 10.0, lastKwhPer100 = 16.0)

        val reset = observeTripB(previous, 2_000, 0.0, 0.0) as TripBChange.Reset

        assertThat(reset.anchor.startMs).isEqualTo(2_000)
        assertThat(reset.anchor.lastKm).isWithin(1e-9).of(0.0)
        assertThat(reset.anchor.lastKwhPer100).isNull()
    }

    @Test
    fun `given a newer reading, when observed, then the anchor keeps its start and moves its latest values`() {
        val previous = TripBAnchor(startMs = 1_000, lastKm = 10.0, lastKwhPer100 = null)

        val updated = observeTripB(previous, 2_000, 12.5, 16.5) as TripBChange.Updated

        assertThat(updated.anchor.startMs).isEqualTo(1_000)
        assertThat(updated.anchor.lastKm).isWithin(1e-9).of(12.5)
        assertThat(updated.anchor.lastKwhPer100).isWithin(1e-9).of(16.5)
        assertThat(observeTripB(updated.anchor, 3_000, null, 17.0)).isEqualTo(TripBChange.None)
    }

    @Test
    fun `given the Trip B average cleared for the trip, when applied, then energy uses the trip distance and the original stays`() {
        val anchor = TripBAnchor(startMs = 1_000, lastKm = 10.0, lastKwhPer100 = 15.0)
        val original = trip().copy(batteryOutKwh = 4.0)

        val adjusted = original.withTripB(anchor)

        assertThat(adjusted.energyKwh).isWithin(1e-9).of(1.5)
        assertThat(adjusted.energyEstimated).isFalse()
        assertThat(adjusted.energyByTripB).isTrue()
        assertThat(adjusted.batteryOutKwh).isWithin(1e-9).of(3.5)
        assertThat(adjusted.ownEnergyKwh).isWithin(1e-9).of(2.0)
        assertThat(adjusted.tripBFactor).isWithin(1e-9).of(0.75)
    }

    @Test
    fun `given an anchor from another trip or no average, when applied, then the energy is untouched`() {
        val original = trip()
        assertThat(original.withTripB(null)).isSameInstanceAs(original)
        assertThat(original.withTripB(TripBAnchor(2_000, 10.0, 15.0))).isSameInstanceAs(original)
        for (avg in listOf(null, 0.0, Double.NaN, 80.0)) {
            val t = original.withTripB(TripBAnchor(1_000, 10.0, avg))
            assertThat(t.energyByTripB).isFalse()
            assertThat(t.energyKwh).isEqualTo(original.energyKwh)
            assertThat(t.tripBNote).isEqualTo("no average")
        }
    }

    @Test
    fun `given a Trip B that did not count this trip alone, when applied, then it is kept but not used`() {
        val t = trip(km = 10.0).withTripB(TripBAnchor(1_000, 250.0, 15.0))
        assertThat(t.energyByTripB).isFalse()
        assertThat(t.energyKwh).isWithin(1e-9).of(2.0)
        assertThat(t.tripBKm).isWithin(1e-9).of(250.0)
        assertThat(t.tripBNote).isEqualTo("distance differs")
        assertThat(trip(km = 10.0).withTripB(TripBAnchor(1_000, 9.2, 15.0)).energyByTripB).isTrue()
    }

    @Test
    fun `given the average falls as the engine charges, when observed, then the latest one counts, not the last usual one`() {
        val updated = observeTripB(TripBAnchor(1_000, 20.0, 15.0), 2_000, 100.0, 3.0) as TripBChange.Updated
        assertThat(updated.anchor.lastKwhPer100).isWithin(1e-9).of(3.0)
        val t = Trip(1_000, 1_000, 61_000, 100.0, 60_000, null, 5.0, 3.2, energyEstimated = false, engineKm = 80.0, engineNetKwh = 0.0)
            .withTripB(updated.anchor)
        assertThat(t.energyPer100).isWithin(1e-9).of(3.0)
        // The rate on the battery, which values the engine's charge, is over the 20 km it drove.
        assertThat(t.electricRate).isWithin(1e-9).of(15.0)
        assertThat(electricAverage(listOf(t))).isWithin(1e-9).of(15.0)
    }

    @Test
    fun `given no original energy, when Trip B is applied, then it still gives the trip's energy`() {
        val adjusted = trip(kwh = null).withTripB(TripBAnchor(1_000, 10.0, 16.0))

        assertThat(adjusted.energyKwh).isWithin(1e-9).of(1.6)
        assertThat(adjusted.ownEnergyKwh).isNull()
        assertThat(adjusted.energyEstimated).isFalse()
        assertThat(adjusted.energyByTripB).isTrue()
    }

    @Test
    fun `given engine km, when Trip B is applied, then the displayed rate stays the Trip B average`() {
        val original = Trip(1_000, 1_000, 61_000, 100.0, 60_000, null, null, 14.0, energyEstimated = false, engineKm = 50.0)
        val adjusted = original.withTripB(TripBAnchor(1_000, 100.0, 15.0))

        assertThat(adjusted.energyKwh).isWithin(1e-9).of(15.0)
        assertThat(adjusted.energyPer100).isWithin(1e-9).of(15.0)
    }

    @Test
    fun `given the engine runs part of the way, when observed, then only what Trip B counted then is the engine's`() {
        var a = TripBAnchor(1_000, 0.0, null)
        fun feed(km: Double, avg: Double, engine: Boolean) { a = (observeTripB(a, 2_000, km, avg, engine) as TripBChange.Updated).anchor }
        feed(10.0, 15.0, false) // 1.5 kWh used
        feed(20.0, 5.0, true) // 1.0 in all: the engine put 0.5 back
        feed(30.0, 10.0, false) // 3.0 in all, on the battery again
        assertThat(a.engineNetKwh).isWithin(1e-9).of(0.5)
        assertThat(TripBAnchor.fromJson(JSONObject(a.toJson().toString()))).isEqualTo(a)
    }

    @Test
    fun `given the engine charged the battery, when Trip B is used, then the fuel answers for the km that charge is good for`() {
        // 40 km on the battery at 15 kWh/100 km (6 kWh), 20 on the engine, which put 1.5 kWh back; the charge's whole percents saw 1.1.
        val hybrid = Trip(1_000, 1_000, 61_000, 60.0, 60_000, null, 2.0, 4.7, energyEstimated = false, engineKm = 20.0, engineNetKwh = 1.1)
        val t = hybrid.withTripB(TripBAnchor(1_000, 60.0, 7.5, engineNetKwh = 1.5))
        assertThat(t.energyByTripB).isTrue()
        assertThat(t.electricRate).isWithin(1e-9).of(15.0)
        assertThat(t.engineGain().by).isEqualTo(BY_TRIP_B)
        assertThat(t.fuelKm).isWithin(0.5).of(30.0)
        assertThat(t.kmPerL).isWithin(0.25).of(15.0)

        // A Trip B that leaves the engine's charging out reads the 6 kWh the motor took: kept, not used.
        val gross = hybrid.withTripB(TripBAnchor(1_000, 60.0, 10.0, engineNetKwh = 0.0))
        assertThat(gross.tripBNote).isEqualTo("charge differs")
        assertThat(gross.kmPerL).isEqualTo(hybrid.kmPerL)

        // The charge in hundredths of a percent is finer than Trip B's average in tenths.
        val fine = hybrid.copy(fineCharge = true, engineSwitches = 8).withTripB(TripBAnchor(1_000, 60.0, 7.5, engineNetKwh = 1.5))
        assertThat(fine.energyByTripB).isTrue()
        assertThat(fine.engineGainKwh).isWithin(1e-9).of(1.1)
    }

    @Test
    fun `given the average out of range for a while, when it can be believed again, then the engine's part of that stretch is not lost`() {
        var a = TripBAnchor(1_000, 0.0, null)
        fun feed(km: Double, avg: Double, engine: Boolean) { a = (observeTripB(a, 2_000, km, avg, engine) as TripBChange.Updated).anchor }
        feed(1.0, 20.0, false) // 0.2 kWh
        feed(1.5, -80.0, true) // the engine charging near the start: no average to go by
        assertThat(a.lastKwhPer100).isNull()
        feed(4.0, -30.0, false) // the engine has just stopped: -1.2 kWh in all
        assertThat(a.engineNetKwh).isWithin(1e-9).of(1.4)
    }

    @Test
    fun `given the car's fuel average over the same km, when it is finer than the counter and agrees, then the litres come from it`() {
        val t = Trip(1_000, 1_000, 61_000, 20.0, 60_000, null, 1.0, 1.0, energyEstimated = false, engineKm = 12.0, engineNetKwh = 0.5)
        val b = TripBAnchor(1_000, 20.0, 5.0, fuelPer100 = 5.2)
        assertThat(t.withTripB(b).fuelL).isWithin(1e-9).of(1.04)
        assertThat(t.withTripB(b).counterFuelL).isEqualTo(1.0)
        assertThat(t.withTripB(b.copy(fuelPer100 = 9.0)).fuelL).isEqualTo(1.0) // 1.8 L can't be what a counter at 1.0 rounded off
    }

    @Test
    fun `given a transient bad average, when observed, then the last good one stays`() {
        val previous = TripBAnchor(startMs = 1_000, lastKm = 10.0, lastKwhPer100 = 16.0)
        val updated = observeTripB(previous, 2_000, 11.0, 0.0) as TripBChange.Updated
        assertThat(updated.anchor.lastKwhPer100).isWithin(1e-9).of(16.0)
        assertThat(saneTripBAverage(80.0)).isNull()
        assertThat(saneTripBAverage(Double.NaN)).isNull()
        assertThat(saneTripBAverage(16.5)).isWithin(1e-9).of(16.5)
    }

    @Test
    fun `clear is confirmed by a drop, and not without a baseline`() {
        assertThat(confirmTripBClear(0.2, 120.0)).isTrue()
        assertThat(confirmTripBClear(119.0, 120.0)).isFalse()
        assertThat(confirmTripBClear(0.5, 0.05)).isTrue()
        assertThat(confirmTripBClear(0.5, null)).isFalse()
        assertThat(confirmTripBClear(null, 10.0)).isFalse()
    }

    @Test
    fun `given a calibrated trip, when written and read, then the original energy and factor survive`() {
        val t = trip().withTripB(TripBAnchor(1_000, 10.0, 15.0))
        val back = Trip.fromJson(JSONObject(t.toJson().toString()))

        assertThat(back.energyKwh).isWithin(1e-9).of(1.5)
        assertThat(back.ownEnergyKwh).isWithin(1e-9).of(2.0)
        assertThat(back.tripBFactor).isWithin(1e-9).of(0.75)
        assertThat(back.energyByTripB).isTrue()
        assertThat(back).isEqualTo(t)
    }

    @Test
    fun `given an anchor, when written and read, then the same values come back`() {
        val anchor = TripBAnchor(1_000, 10.0, 16.5)
        val back = TripBAnchor.fromJson(JSONObject(anchor.toJson().toString()))
        assertThat(back).isEqualTo(anchor)
    }
}
