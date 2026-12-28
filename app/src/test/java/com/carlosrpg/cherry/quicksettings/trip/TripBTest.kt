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
    fun `given an anchor from another trip or no average, when applied, then the trip is untouched`() {
        val original = trip()
        assertThat(original.withTripB(null)).isSameInstanceAs(original)
        assertThat(original.withTripB(TripBAnchor(2_000, 10.0, 15.0))).isSameInstanceAs(original)
        assertThat(original.withTripB(TripBAnchor(1_000, 10.0, null))).isSameInstanceAs(original)
        assertThat(original.withTripB(TripBAnchor(1_000, 10.0, 0.0))).isSameInstanceAs(original)
        assertThat(original.withTripB(TripBAnchor(1_000, 10.0, Double.NaN))).isSameInstanceAs(original)
        assertThat(original.withTripB(TripBAnchor(1_000, 10.0, 80.0))).isSameInstanceAs(original)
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
        val original = Trip(1_000, 1_000, 61_000, 100.0, 60_000, null, null, 4.0, energyEstimated = false, engineKm = 50.0)
        val adjusted = original.withTripB(TripBAnchor(1_000, 100.0, 15.0))

        assertThat(adjusted.energyKwh).isWithin(1e-9).of(15.0)
        assertThat(adjusted.energyPer100).isWithin(1e-9).of(15.0)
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
    }

    @Test
    fun `given an anchor, when written and read, then the same values come back`() {
        val anchor = TripBAnchor(1_000, 10.0, 16.5)
        val back = TripBAnchor.fromJson(JSONObject(anchor.toJson().toString()))
        assertThat(back).isEqualTo(anchor)
    }
}
