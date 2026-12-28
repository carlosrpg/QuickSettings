package com.carlosrpg.cherry.quicksettings.trip

import app.jconfig.carbus.carinfo.EnergyFlow
import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.jupiter.api.Test

class TripTrackerTest {
    private val min = 60_000L

    private fun on(t: Long, speed: Int = 50, runKm: Double? = null, avg: Double? = null, fuel: Double? = null, soc: Int? = null, engine: Boolean? = null, odo: Double? = null) =
        TripReading(t, ignitionOn = true, speedKmh = speed, runKm = runKm, runKwhPer100 = avg, fuelUsedL = fuel, soc = soc, engineOn = engine, odometerKm = odo)

    private fun off(t: Long, soc: Int? = null) = TripReading(t, ignitionOn = false, speedKmh = 0, soc = soc)

    /** Drives at [speed] from [from] to [to] minutes, the cycle counter going from [km0] to [km1]. */
    private fun TripTracker.drive(from: Int, to: Int, km0: Double, km1: Double, avg: Double? = null, engine: Boolean? = null): Trip? {
        var done: Trip? = null
        val steps = (to - from) * 30 // a reading every 2 s
        for (i in 0..steps) {
            val km = km0 + (km1 - km0) * i / steps
            onReading(on(from * min + i * 2_000L, runKm = km, avg = avg, engine = engine))?.let { done = it }
        }
        return done
    }

    @Test
    fun `given a drive then parking past the timeout, when read, then one trip with distance over driving time`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 10))
        assertThat(t.drive(0, 30, 0.0, 30.0, avg = 16.0)).isNull()
        assertThat(t.onReading(off(31 * min))).isNull()
        val trip = t.onReading(off(42 * min))

        assertThat(trip).isNotNull()
        assertThat(trip!!.distanceKm).isWithin(1e-6).of(30.0)
        assertThat(trip.drivingMs).isEqualTo(30 * min)
        assertThat(trip.avgSpeedKmh).isEqualTo(60)
        // Ends when it parked, not when the timeout ran out.
        assertThat(trip.endMs).isEqualTo(31 * min)
        assertThat(trip.energyKwh).isWithin(1e-6).of(4.8)
        assertThat(t.open).isNull()
    }

    @Test
    fun `given a stop shorter than the timeout, when the ignition comes back, then the same trip goes on and counts both cycles`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 10))
        t.drive(0, 10, 0.0, 10.0, avg = 20.0)
        t.onReading(off(11 * min))
        // New ignition cycle: the car's counter starts again from 0.
        t.drive(15, 25, 0.0, 5.0, avg = 10.0)
        t.onReading(off(26 * min))
        val trip = t.onReading(off(40 * min))!!

        assertThat(trip.distanceKm).isWithin(1e-6).of(15.0)
        assertThat(trip.durationMs).isEqualTo(26 * min)
        assertThat(trip.drivingMs).isEqualTo(20 * min)
        // 10 km at 20 kWh/100 km plus 5 km at 10.
        assertThat(trip.energyKwh).isWithin(1e-6).of(2.5)
    }

    @Test
    fun `given end at once, when the ignition goes off, then the trip ends on that reading`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0))
        t.drive(0, 5, 0.0, 4.0)
        val trip = t.onReading(off(6 * min))
        assertThat(trip).isNotNull()
        assertThat(trip!!.endMs).isEqualTo(6 * min)
    }

    @Test
    fun `given the ignition on without moving, when it ends, then nothing is kept`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0))
        t.onReading(on(0, speed = 0, runKm = 0.0))
        t.onReading(on(20_000, speed = 0, runKm = 0.0))
        assertThat(t.onReading(off(40_000))).isNull()
        assertThat(t.open).isNull()
    }

    @Test
    fun `given the head unit silent for an hour, when polled again, then the old trip ends at its last reading`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 10))
        t.drive(0, 10, 0.0, 8.0)
        val trip = t.onReading(on(70 * min, runKm = 0.0))
        assertThat(trip).isNotNull()
        assertThat(trip!!.endMs).isEqualTo(10 * min)
        // And a new trip has started with this reading.
        assertThat(t.open!!.startMs).isEqualTo(70 * min)
    }

    @Test
    fun `given the fuel counter and the engine state, when driving, then fuel used and engine km are summed`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0))
        t.onReading(on(0, runKm = 0.0, fuel = 100.0, engine = false))
        t.onReading(on(2_000, runKm = 1.0, fuel = 100.0, engine = false))
        t.onReading(on(4_000, runKm = 3.0, fuel = 100.2, engine = true))
        t.onReading(on(6_000, runKm = 4.0, fuel = 100.3, engine = true))
        val trip = t.onReading(off(8_000))!!
        assertThat(trip.fuelL).isWithin(1e-6).of(0.3)
        assertThat(trip.engineKm).isWithin(1e-6).of(3.0)
        assertThat(trip.electricKm).isWithin(1e-6).of(1.0)
    }

    @Test
    fun `given no distance counter, when the odometer moves, then it gives the distance`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0))
        for (i in 0..60) t.onReading(on(i * 2_000L, odo = 1000.0 + i / 10))
        val trip = t.onReading(off(122_000))!!
        assertThat(trip.distanceKm).isWithin(1e-6).of(6.0)
    }

    @Test
    fun `given location fixes, when close together or inaccurate, then they are skipped`() {
        val t = TripTracker()
        t.onReading(on(0, runKm = 0.0))
        assertThat(t.onLocation(GeoPoint(0.0, 0.0), 5f)).isTrue()
        assertThat(t.onLocation(GeoPoint(0.00005, 0.0), 5f)).isFalse() // about 5 m
        assertThat(t.onLocation(GeoPoint(0.001, 0.0), 500f)).isFalse()
        assertThat(t.onLocation(GeoPoint(0.001, 0.0), 5f)).isTrue()
    }

    @Test
    fun `given the energy flow, when fixes come in, then each point carries whether the engine ran`() {
        val t = TripTracker()
        t.onReading(TripReading(0, ignitionOn = true, speedKmh = 50, runKm = 0.0))
        t.onLocation(GeoPoint(38.0, -9.0), 5f) // the car hasn't said yet
        t.onReading(TripReading(1_000, ignitionOn = true, speedKmh = 50, runKm = 0.1, flow = EnergyFlow.ELECTRIC))
        t.onLocation(GeoPoint(38.001, -9.0), 5f)
        t.onReading(TripReading(2_000, ignitionOn = true, speedKmh = 50, runKm = 0.2, flow = EnergyFlow.RUNNING_GENERATE))
        t.onLocation(GeoPoint(38.002, -9.0), 5f)
        assertThat(t.open!!.path.map { it.engine }).containsExactly(null, false, true).inOrder()
        val back = OpenTrip.fromJson(JSONObject(t.open!!.toJson().toString()))
        assertThat(back.path.map { it.engine }).containsExactly(null, false, true).inOrder()
        assertThat(back.engineNow).isTrue()
    }

    @Test
    fun `given a trip in progress, when saved and read back, then it resumes where it was`() {
        val t = TripTracker()
        t.drive(0, 3, 0.0, 2.0, avg = 15.0)
        t.onLocation(GeoPoint(38.7, -9.1), 5f)
        val copy = OpenTrip.fromJson(JSONObject(t.open!!.toJson().toString()))
        assertThat(copy.runKm).isWithin(1e-9).of(t.open!!.runKm)
        assertThat(copy.segKwhPer100).isEqualTo(15.0)
        assertThat(copy.path).hasSize(1)
        assertThat(copy.drivingMs).isEqualTo(t.open!!.drivingMs)
    }

    @Test
    fun `given prices, when costing a trip, then fuel and energy are added`() {
        val trip = Trip(1, 0, 1, 10.0, 1, null, fuelL = 2.0, energyKwh = 3.0)
        assertThat(trip.cost(TripSettings(fuelPrice = 6.5, energyPrice = 0.86))).isWithin(1e-9).of(15.58)
        assertThat(trip.cost(TripSettings())).isNull()
    }

    @Test
    fun `given the car already moved before the first poll, when the trip opens, then that distance counts`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0))
        t.drive(0, 10, 0.4, 10.4)
        val trip = t.onReading(off(11 * min))!!
        assertThat(trip.distanceKm).isWithin(1e-6).of(10.4)
    }

    @Test
    fun `given a trip ended by hand mid-cycle, when the next one opens in the same cycle, then nothing is counted twice`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 10))
        t.drive(0, 10, 0.0, 10.0)
        assertThat(t.endNow()!!.distanceKm).isWithin(1e-6).of(10.0)
        t.drive(11, 20, 10.5, 15.0)
        val trip = t.endNow()!!
        assertThat(trip.distanceKm).isWithin(1e-6).of(5.0)
    }

    @Test
    fun `given a new cycle's first reading still showing the last one's km, when the trip goes on, then they are not counted again`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0))
        t.drive(0, 10, 0.0, 10.0)
        t.onReading(off(11 * min))
        t.onReading(on(60 * min, runKm = 10.0))
        t.drive(61, 65, 0.0, 3.0)
        assertThat(t.endNow()!!.distanceKm).isWithin(1e-6).of(3.0)
    }

    @Test
    fun `given the fuel counter misread once, when it is back, then no fuel is made up`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0))
        for ((i, fuel) in listOf(120.0, 120.1, 6_553.5, 120.2, 120.3).withIndex()) t.onReading(on(i * 2_000L, runKm = i * 1.0, fuel = fuel))
        assertThat(t.open!!.fuelL).isWithin(1e-6).of(0.3)
        // The same just after the counter was cleared, when the fall back is a small one too.
        val low = TripTracker(TripSettings(endAfterMinutes = 0))
        for ((i, fuel) in listOf(3.0, 3.1, 6_553.5, 3.2, 3.3).withIndex()) low.onReading(on(i * 2_000L, runKm = i * 1.0, fuel = fuel))
        assertThat(low.open!!.fuelL).isWithin(1e-6).of(0.3)
        // A counter that really starts again keeps counting.
        for ((i, fuel) in listOf(0.0, 0.1, 0.2).withIndex()) low.onReading(on((5 + i) * 2_000L, runKm = 5.0 + i, fuel = fuel))
        assertThat(low.open!!.fuelL).isWithin(1e-6).of(0.5)
    }

    @Test
    fun `given a charge from a plug while the head unit was off, when the same trip goes on, then it is not braking's`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 60, batteryKwh = 20.0))
        fun fine(at: Long, hundredths: Int, km: Double, on: Boolean = true) = t.onReading(
            TripReading(at, ignitionOn = on, speedKmh = if (on) 50 else 0, runKm = km, soc = hundredths / 100, flow = EnergyFlow.ELECTRIC, probes = mapOf(Probe.DISPLAY_SOC to intArrayOf(hundredths shr 8, hundredths and 255))),
        )
        for (i in 0..100) fine(i * 2_000L, 9_050 - i, i * 0.03) // 1 % used
        for (i in 0..100) fine(30 * min + i * 2_000L, 9_650 - i, 3.0 + i * 0.03) // nobody was reading meanwhile: 7 % more, then 1 % used
        val trip = t.endNow()!!
        assertThat(trip.plugged).isTrue()
        assertThat(trip.fineCharge).isTrue()
        assertThat(trip.energyKwh!!).isWithin(1e-9).of(0.4)
        assertThat(trip.regenKwh!!).isWithin(1e-9).of(0.0)
        assertThat(trip.checks!!.wholeKwh).isAtLeast(0.0) // by whole percents too
        assertThat(Trip.fromJson(JSONObject(trip.toJson().toString()))).isEqualTo(trip)
    }

    @Test
    fun `given end at once, when the head unit was off for two minutes without seeing the ignition, then a new trip starts`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0))
        t.drive(0, 10, 0.0, 10.0)
        val done = t.onReading(on(12 * min, runKm = 0.0))
        assertThat(done!!.distanceKm).isWithin(1e-6).of(10.0)
        assertThat(t.open!!.startMs).isEqualTo(12 * min)
    }

    @Test
    fun `given a parked trip, when the clock jumps back, then the trip ends where it parked`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 10))
        t.drive(100, 110, 0.0, 10.0)
        t.onReading(off(111 * min))
        val trip = t.onReading(off(50 * min))!!
        assertThat(trip.endMs).isEqualTo(111 * min)
    }

    private fun soc(t: Long, soc: Int, flow: EnergyFlow?, runKm: Double) =
        TripReading(t, ignitionOn = true, speedKmh = 50, runKm = runKm, soc = soc, flow = flow)

    @Test
    fun `given charge readings, when the trip ends, then its energy is split by what moved the charge`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0, batteryKwh = 20.0))
        val electric = EnergyFlow.ELECTRIC
        t.onReading(soc(0, 80, electric, 0.0))
        t.onReading(soc(60_000, 75, electric, 2.0)) // 5 % out
        t.onReading(soc(62_000, 75, EnergyFlow.REGEN_BRAKE, 2.1))
        t.onReading(soc(64_000, 77, electric, 2.2)) // 2 % back from braking (the charging flow seen before the rise)
        t.onReading(soc(120_000, 77, EnergyFlow.RUNNING_GENERATE, 5.0))
        t.onReading(soc(180_000, 80, EnergyFlow.RUNNING_GENERATE, 8.0)) // 3 % from the engine, which also ran 3 km
        val trip = t.onReading(off(200_000))!!

        assertThat(trip.batteryOutKwh).isWithin(1e-9).of(1.0)
        assertThat(trip.regenKwh).isWithin(1e-9).of(0.4)
        assertThat(trip.engineChargeKwh).isWithin(1e-9).of(0.6)
        assertThat(trip.energyKwh).isWithin(1e-9).of(0.0)
        assertThat(trip.energyEstimated).isFalse()
        assertThat(trip.engineKm).isWithin(1e-6).of(5.8) // from 2.2 to 8.0 with the engine running
    }

    @Test
    fun `given a plug while parked, when the trip ends, then that charge is not the trip's`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 10, batteryKwh = 20.0))
        t.onReading(soc(0, 50, EnergyFlow.ELECTRIC, 0.0))
        t.onReading(soc(600_000, 40, EnergyFlow.ELECTRIC, 10.0))
        t.onReading(TripReading(610_000, ignitionOn = false, soc = 40, flow = EnergyFlow.CHARGE))
        t.onReading(TripReading(900_000, ignitionOn = false, soc = 60, flow = EnergyFlow.CHARGE))
        val trip = t.onReading(off(1_300_000))!!

        assertThat(trip.batteryOutKwh).isWithin(1e-9).of(2.0)
        assertThat(trip.regenKwh).isWithin(1e-9).of(0.0)
        assertThat(trip.engineChargeKwh).isWithin(1e-9).of(0.0)
    }

    @Test
    fun `given no charge readings, when the trip ends, then energy falls back to the estimate`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0))
        t.drive(0, 30, 0.0, 30.0, avg = 16.0)
        val trip = t.onReading(off(31 * min))!!
        assertThat(trip.energyEstimated).isTrue()
        assertThat(trip.batteryOutKwh).isNull()
        assertThat(trip.energyKwh).isWithin(1e-6).of(4.8)
    }

    @Test
    fun `given an open trip with a split, when saved and read back, then the split survives`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 10, batteryKwh = 20.0))
        t.onReading(soc(0, 80, EnergyFlow.ELECTRIC, 0.0))
        t.onReading(soc(2_000, 79, EnergyFlow.ELECTRIC, 1.0))
        t.onReading(soc(24_000, 79, EnergyFlow.ELECTRIC, 1.5)) // held 20 s: counts
        t.onReading(soc(26_000, 79, EnergyFlow.REGEN_BRAKE, 1.6)) // braking, the charge not yet up a step
        t.onReading(soc(28_000, 80, EnergyFlow.ELECTRIC, 1.7)) // up a step, not yet held
        val back = OpenTrip.fromJson(JSONObject(t.open!!.toJson().toString()))
        assertThat(back.socOutPct).isEqualTo(1)
        assertThat(back.lastSoc).isEqualTo(79)
        assertThat(back.brakeMsSinceSoc).isEqualTo(2_000)
        assertThat(back.pendingSoc).isEqualTo(80)
        assertThat(back.pendingSinceMs).isEqualTo(28_000)
        assertThat(back.movedSinceSoc).isTrue()
    }

    @Test
    fun `given the car's speed reading 0 while moving, when GPS gives a speed, then driving time and top speed come from it`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0))
        for (i in 0..300) { // 10 minutes, a reading every 2 s
            val at = i * 2_000L
            t.onGpsSpeed(if (i == 150) 87 else 60, at - 500)
            t.onReading(on(at, speed = 0, runKm = i * 0.033))
        }
        val trip = t.onReading(off(610_000))!! // the last GPS fix is stale by now
        assertThat(trip.maxSpeedKmh).isEqualTo(87)
        assertThat(trip.drivingMs).isEqualTo(10 * min)
        assertThat(trip.avgSpeedKmh).isEqualTo(59)
    }

    @Test
    fun `given no speed at all, when the cycle counter goes up, then that time is driving`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0))
        for (i in 0..300) t.onReading(on(i * 2_000L, speed = 0, runKm = i * 0.04))
        val trip = t.onReading(off(601_000))!!
        assertThat(trip.drivingMs).isAtLeast(9 * min)
    }

    @Test
    fun `given a stale or crawling GPS speed, when the car reads 0, then it is not driving`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0))
        t.onGpsSpeed(70, 0)
        t.onReading(on(0, speed = 0, runKm = 0.0))
        t.onGpsSpeed(3, 9_000) // a parked fix wandering
        for (i in 1..60) t.onReading(on(i * 10_000L, speed = 0, runKm = 0.0))
        // Only the step right after the moving reading counts.
        assertThat(t.open!!.drivingMs).isAtMost(10_000L)
    }

    @Test
    fun `given the ignition item reading off, when the car is plainly moving, then the trip opens anyway`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 10))
        t.onGpsSpeed(50, 1_000)
        t.onReading(TripReading(1_000, ignitionOn = false, speedKmh = 0))
        assertThat(t.open).isNotNull()
        // The odometer going up says so too, with no speed at all.
        val u = TripTracker(TripSettings(endAfterMinutes = 10))
        u.onReading(TripReading(0, ignitionOn = false, odometerKm = 1000.0))
        assertThat(u.open).isNull()
        u.onReading(TripReading(60_000, ignitionOn = false, odometerKm = 1001.0))
        assertThat(u.open).isNotNull()
    }

    @Test
    fun `given the charge flickering between two percents while driving, when the trip ends, then nothing is counted for it`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0, batteryKwh = 20.0))
        for (i in 0..60) t.onReading(soc(i * 2_000L, if (i % 3 == 1) 59 else 60, EnergyFlow.ELECTRIC, i * 0.03))
        val trip = t.onReading(off(122_000))!!
        assertThat(trip.batteryOutKwh).isWithin(1e-9).of(0.0)
        assertThat(trip.regenKwh).isWithin(1e-9).of(0.0)
    }

    @Test
    fun `given the charge rising while standing still with no plug shown, when the trip ends, then it is not braking`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0, batteryKwh = 20.0))
        t.onReading(soc(0, 90, EnergyFlow.ELECTRIC, 0.0))
        t.onReading(soc(30_000, 89, EnergyFlow.ELECTRIC, 1.0))
        t.onReading(soc(55_000, 89, EnergyFlow.ELECTRIC, 2.0)) // 1 % out, held
        // Standing for an hour with the ignition on, charging; the flow shows nothing.
        for (i in 1..120) t.onReading(TripReading(55_000 + i * 30_000L, ignitionOn = true, speedKmh = 0, runKm = 2.0, soc = 89 + i / 20, flow = EnergyFlow.OFF))
        val trip = t.onReading(off(3_665_000))!!
        assertThat(trip.regenKwh).isWithin(1e-9).of(0.0)
        assertThat(trip.engineChargeKwh).isWithin(1e-9).of(0.0)
        assertThat(trip.energyKwh).isWithin(1e-9).of(0.2)
    }

    @Test
    fun `given the plug-connected flow, when the charge rises, then it is not the trip's`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 30, batteryKwh = 20.0))
        t.onReading(soc(0, 50, EnergyFlow.ELECTRIC, 0.0))
        t.onReading(TripReading(60_000, ignitionOn = true, speedKmh = 0, runKm = 0.0, soc = 50, flow = EnergyFlow.PLUG_CONNECTED))
        t.onReading(TripReading(600_000, ignitionOn = true, speedKmh = 0, runKm = 0.0, soc = 55, flow = EnergyFlow.PLUG_CONNECTED))
        assertThat(t.open!!.socRegenPct).isEqualTo(0.0)
        assertThat(t.open!!.socEnginePct).isEqualTo(0.0)
    }

    @Test
    fun `given an engine charging flow, when the engine burnt nothing and ran no km, then the rise is braking`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0, batteryKwh = 20.0))
        t.onReading(soc(0, 70, EnergyFlow.ELECTRIC, 0.0))
        t.onReading(TripReading(2_000, ignitionOn = true, speedKmh = 40, runKm = 0.0, soc = 70, flow = EnergyFlow.PARKING_GENERATE))
        t.onReading(soc(4_000, 70, EnergyFlow.ELECTRIC, 0.0))
        t.onReading(soc(30_000, 71, EnergyFlow.ELECTRIC, 0.3))
        t.onReading(soc(52_000, 71, EnergyFlow.ELECTRIC, 0.5))
        assertThat(t.open!!.socEnginePct).isEqualTo(0.0)
        assertThat(t.open!!.socRegenPct).isWithin(1e-9).of(1.0)
    }

    @Test
    fun `given two speeds, when the car slowed more than coasting would, then braking is the kinetic energy less the drag`() {
        assertThat(brakingKwh(60, 0, 10_000)).isWithin(0.001).of(0.0475) // a stop from 60 km/h: about a quarter of a percent
        assertThat(brakingKwh(40, 60, 2_000)).isEqualTo(0.0) // speeding up
        assertThat(brakingKwh(120, 118, 2_000)).isEqualTo(0.0) // no more than the air takes at that speed
        assertThat(brakingKwh(100, 0, 2_000)).isWithin(1e-9).of(60.0 * 2 / 3600) // an emergency stop: the battery's limit
    }

    /** One stop from 50 km/h under [flow], a reading every 2 s from [t0], the charge staying at [soc]; returns the time after it. */
    private fun TripTracker.stop(t0: Long, soc: Int, flow: EnergyFlow = EnergyFlow.REGEN_BRAKE): Long {
        listOf(40, 30, 20, 10, 0).forEachIndexed { i, kmh ->
            onReading(TripReading(t0 + i * 2_000L, ignitionOn = true, speedKmh = kmh, soc = soc, flow = flow))
        }
        return t0 + 10_000
    }

    private val oneStopKwh = listOf(50 to 40, 40 to 30, 30 to 20, 20 to 10, 10 to 0).sumOf { (a, b) -> brakingKwh(a, b, 2_000) }

    @Test
    fun `given stops that never lift the charge a whole percent, when the trip ends, then braking still counts and the split adds up`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0, batteryKwh = 20.0))
        var at = 0L
        repeat(10) {
            t.onReading(TripReading(at, ignitionOn = true, speedKmh = 50, soc = 80, flow = EnergyFlow.ELECTRIC))
            at = t.stop(at + 2_000, soc = 80)
        }
        t.onReading(TripReading(at, ignitionOn = true, speedKmh = 50, soc = 78, flow = EnergyFlow.ELECTRIC)) // 2 % down over the drive
        val trip = t.onReading(off(at + 2_000, soc = 78))!!

        assertThat(oneStopKwh).isWithin(0.002).of(0.032)
        assertThat(trip.regenKwh).isWithin(1e-9).of(10 * oneStopKwh)
        assertThat(trip.energyKwh).isWithin(1e-9).of(0.4) // what the charge says, as before
        assertThat(trip.batteryOutKwh).isWithin(1e-9).of(0.4 + 10 * oneStopKwh)
        assertThat(trip.engineChargeKwh).isWithin(1e-9).of(0.0)
    }

    @Test
    fun `given braking and the engine both charging before one rise, when it counts, then they share it and the engine doesn't take it all`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0, batteryKwh = 20.0))
        t.onReading(TripReading(0, ignitionOn = true, speedKmh = 50, runKm = 0.0, soc = 70, flow = EnergyFlow.ELECTRIC))
        var at = t.stop(2_000, soc = 70) // 10 s of braking
        // 30 s of the engine charging, which runs 0.5 km; the charge then goes up a step and holds.
        for (i in 0 until 15) t.onReading(TripReading(at + i * 2_000L, ignitionOn = true, speedKmh = 50, runKm = (i + 1) / 30.0, soc = 70, flow = EnergyFlow.RUNNING_GENERATE))
        at += 30_000
        for (i in 0..11) t.onReading(TripReading(at + i * 2_000L, ignitionOn = true, speedKmh = 50, runKm = 0.5, soc = 71, flow = EnergyFlow.ELECTRIC))
        val trip = t.onReading(off(at + 24_000, soc = 71))!!

        // Braking gets what the stop put back, plus a quarter of the rest (10 s of the 40 s spent charging).
        val rest = 0.2 - oneStopKwh
        assertThat(trip.regenKwh).isWithin(1e-9).of(oneStopKwh + rest / 4)
        assertThat(trip.engineChargeKwh).isWithin(1e-9).of(rest * 3 / 4)
        assertThat(trip.energyKwh).isWithin(1e-9).of(-0.2)
        assertThat(trip.batteryOutKwh).isWithin(1e-9).of(0.0)
    }

    @Test
    fun `given 50 km on the battery, when the tracker is fed, then it hands over the capacity the car's average gives`() {
        val t = TripTracker()
        for (km in 0..51) t.onReading(on(km * 2_000L, odo = 1000.0 + km, soc = 90 - (km * 0.86).toInt(), avg = 14.5))
        assertThat(t.calibrated!!.measured).isWithin(0.01).of(16.86)
    }

    /** One poll of a car whose own speed item reads 0: the speed is the GPS's, when a fix came ([gps] null = none this time). */
    private fun TripTracker.gpsPoll(at: Long, gps: Int?, flow: EnergyFlow) {
        gps?.let { onGpsSpeed(it, at) }
        onReading(TripReading(at, ignitionOn = true, speedKmh = 0, runKm = at / 50_000.0, soc = 80, flow = flow))
    }

    @Test
    fun `given the speed only from GPS, when the car brakes to a stop, then braking is worked out from the fixes`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0, batteryKwh = 20.0))
        t.gpsPoll(0, 50, EnergyFlow.ELECTRIC)
        listOf(40, 30, 20, 10, 0).forEachIndexed { i, kmh -> t.gpsPoll(2_000L + i * 2_000, kmh, EnergyFlow.REGEN_BRAKE) }
        assertThat(t.endNow()!!.regenKwh).isWithin(1e-9).of(oneStopKwh)
    }

    @Test
    fun `given the speed only from GPS, when fixes stop coming during a stop, then no braking is made up for the gap`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0, batteryKwh = 20.0))
        t.gpsPoll(0, 50, EnergyFlow.ELECTRIC)
        t.gpsPoll(2_000, 50, EnergyFlow.ELECTRIC)
        // No fix for 6 s while braking: the car's item reads 0, which is not a stop.
        t.gpsPoll(4_000, null, EnergyFlow.REGEN_BRAKE)
        t.gpsPoll(6_000, null, EnergyFlow.REGEN_BRAKE)
        t.gpsPoll(8_000, null, EnergyFlow.REGEN_BRAKE)
        t.gpsPoll(10_000, 20, EnergyFlow.REGEN_BRAKE) // back, with nothing to compare it with
        t.gpsPoll(12_000, 10, EnergyFlow.REGEN_BRAKE)
        t.gpsPoll(14_000, 0, EnergyFlow.REGEN_BRAKE)
        assertThat(t.endNow()!!.regenKwh).isWithin(1e-9).of(brakingKwh(20, 10, 2_000) + brakingKwh(10, 0, 2_000))
    }

    @Test
    fun `given braking seen on one poll and the speed falling on the next, when counted, then that slow-down is braking's too`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 0, batteryKwh = 20.0))
        t.onReading(TripReading(0, ignitionOn = true, speedKmh = 50, runKm = 0.0, soc = 80, flow = EnergyFlow.ELECTRIC))
        t.onReading(TripReading(2_000, ignitionOn = true, speedKmh = 40, runKm = 0.1, soc = 80, flow = EnergyFlow.REGEN_BRAKE))
        t.onReading(TripReading(4_000, ignitionOn = true, speedKmh = 30, runKm = 0.2, soc = 80, flow = EnergyFlow.ELECTRIC)) // the flow is back before the speed shows it
        t.onReading(TripReading(6_000, ignitionOn = true, speedKmh = 20, runKm = 0.3, soc = 80, flow = EnergyFlow.ELECTRIC)) // coasting: not counted
        assertThat(t.endNow()!!.regenKwh).isWithin(1e-9).of(brakingKwh(50, 40, 2_000) + brakingKwh(40, 30, 2_000))
    }

    @Test
    fun `given a trip opened by an older version, when read back, then the rises it counted as braking still show`() {
        val old = JSONObject("""{"start":0,"last":0,"socSeen":true,"socOut":5,"socRegen":2,"socEngine":1,"chargingFlow":"REGEN_BRAKE"}""")
        val trip = TripTracker(TripSettings(batteryKwh = 20.0), OpenTrip.fromJson(old)).snapshot(0)!!
        assertThat(trip.regenKwh).isWithin(1e-9).of(0.4)
        assertThat(trip.batteryOutKwh).isWithin(1e-9).of(1.0)
    }

    @Test
    fun `given a trip in progress, when snapshotted, then its consumption so far shows and the trip is untouched`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 10))
        t.drive(0, 10, 0.0, 10.0, avg = 15.0)
        val open = t.open!!.toJson().toString()
        val now = t.snapshot(10 * min)!!

        assertThat(now.energyPer100).isWithin(1e-6).of(15.0)
        assertThat(t.open!!.toJson().toString()).isEqualTo(open)
        assertThat(t.snapshot(10 * min)!!.energyKwh).isWithin(1e-6).of(1.5)
    }

    @Test
    fun `given a pinned trip, when saved and read back, then it stays pinned`() {
        val trip = Trip(1, 1, 2, 3.0, 60_000, null, null, null, pinned = true)
        assertThat(Trip.fromJson(JSONObject(trip.toJson().toString())).pinned).isTrue()
        assertThat(Trip.fromJson(JSONObject(trip.copy(pinned = false).toJson().toString())).pinned).isFalse()
    }
}
