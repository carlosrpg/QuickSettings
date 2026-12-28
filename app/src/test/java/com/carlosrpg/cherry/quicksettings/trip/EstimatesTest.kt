package com.carlosrpg.cherry.quicksettings.trip

import app.jconfig.carbus.carinfo.EnergyFlow
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.round
import kotlin.random.Random
import org.junit.jupiter.api.Test

/** Drives a made-up car whose true figures are known through the tracker and Trip B, and holds what a trip says against them. */
class EstimatesTest {
    /** [kw] is what the battery gives (less than 0: the engine fills it); [seconds] at [kmh] with the engine [on] or off. */
    private data class Leg(val seconds: Int, val kmh: Int, val kw: Double, val on: Boolean = false)

    /** Whether the made-up Trip B leaves the standing use out, as the car's 50-km average does, or counts it: not known of the real one. */
    private var tripBStands = false

    private class Truth(val trip: Trip, val kwh: Double, val kmPerL: Double)

    /**
     * What the car sends is as coarse and late as on the owner's J7: the charge in hundredths (or, not [fine], whole percents), the fuel in tenths of
     * a litre, Trip B's averages in tenths, seconds late. The app believes a capacity [capacityOff] from the true one.
     */
    private fun drive(legs: List<Leg>, fine: Boolean = true, capacityOff: Double = 0.0, tripB: Boolean = true, engineKmPerL: Double = 15.0, rate: Double = 16.5): Truth {
        val capacity = 16.0
        val tracker = TripTracker(TripSettings(endAfterMinutes = 0, batteryKwh = capacity * (1 + capacityOff)))
        var at = 0L; var km = 0.0; var charge = 80.37 * capacity / 100; var kwh = 0.0; var drivingKwh = 0.0; var litres = 0.0
        val late = ArrayDeque<Triple<Double, Double, Double>>()
        var anchor = TripBAnchor(0, 0.0, null)
        fun poll(leg: Leg) {
            val soc = charge / capacity * 100
            late.addLast(Triple(km, drivingKwh, litres))
            val (bKm, bKwh, bL) = if (late.size > 3) late.removeFirst() else late.first()
            fun per100(v: Double) = if (bKm > 0) round(v / bKm * 1000) / 10 else 0.0
            val probes = if (fine) round(soc * 100).toInt().let { mapOf(Probe.DISPLAY_SOC to intArrayOf(it shr 8, it and 255)) } else emptyMap()
            val flow = if (leg.on) EnergyFlow.RUNNING_GENERATE else EnergyFlow.ELECTRIC
            tracker.onReading(TripReading(at, ignitionOn = true, speedKmh = leg.kmh, runKm = floor(km * 10) / 10, fuelUsedL = floor((litres + 3.04) * 10) / 10, soc = round(soc).toInt(), flow = flow, engineOn = leg.on, probes = probes))
            (observeTripB(anchor, at, floor(bKm * 10) / 10, per100(bKwh), leg.on, per100(bL)) as? TripBChange.Updated)?.let { anchor = it.anchor }
        }
        legs.forEach { leg ->
            repeat(leg.seconds / 2) {
                poll(leg)
                val step = leg.kw * 2 / 3600
                val km2 = leg.kmh * 2 / 3600.0
                at += 2_000; km += km2; charge -= step; kwh += step
                if (leg.kmh > 0 || tripBStands) drivingKwh += step
                // The engine's litres carry the car and what it puts in the battery, both at the same worth in km.
                if (leg.on) litres += (km2 - step / rate * 100) / engineKmPerL
            }
        }
        repeat(4) { poll(legs.last().copy(kw = 0.0)) }
        val trip = tracker.endNow()!!
        return Truth(if (tripB) trip.withTripB(anchor) else trip, kwh, engineKmPerL)
    }

    /** The battery's use at [kmh] for [rate] kWh/100 km. */
    private fun ev(seconds: Int, kmh: Int, rate: Double = 16.5) = Leg(seconds, kmh, rate * kmh / 100)

    @Test
    fun `given the engine switching on and off and charging, when the trip ends, then km per litre is the engine's true one`() {
        val truth = drive(List(8) { listOf(ev(180, 60), Leg(200, 70, -8.0, on = true)) }.flatten())
        val shown = truth.trip.kmPerLEstimate!!
        assertThat(shown.value).isWithin(2 * shown.error).of(truth.kmPerL)
        assertThat(shown.error / shown.value).isLessThan(0.05)
    }

    @Test
    fun `given the engine on from start to end, when the trip ends, then what it charged still counts`() {
        val truth = drive(listOf(Leg(1200, 70, -6.0, on = true)))
        assertThat(truth.trip.engineSwitches).isEqualTo(0)
        assertThat(truth.trip.engineGainKwh).isWithin(0.05).of(2.0)
        assertThat(truth.trip.kmPerL!!).isWithin(2 * truth.trip.kmPerLEstimate!!.error).of(truth.kmPerL)
    }

    @Test
    fun `given a long trip and a capacity not learnt yet, when Trip B counted it, then Trip B gives the energy`() {
        val truth = drive(listOf(ev(2400, 60)), capacityOff = 0.12)
        assertThat(truth.trip.energyByTripB).isTrue()
        assertThat(truth.trip.energyKwh!!).isWithin(0.05).of(truth.kwh)
        assertThat(truth.trip.appEnergyKwh!!).isWithin(0.05).of(truth.kwh * 1.12)
    }

    @Test
    fun `given a short trip mostly standing with the air on, when Trip B counted it, then the charge gives the energy`() {
        val truth = drive(listOf(ev(120, 40), Leg(2400, 0, 2.0), ev(120, 40)))
        assertThat(truth.trip.energyByTripB).isFalse()
        assertThat(truth.trip.tripBNote).isEqualTo(Trip.TRIPB_COARSER)
        assertThat(truth.trip.energyKwh!!).isWithin(0.01).of(truth.kwh)
        assertThat(truth.trip.standingKwh!!).isWithin(0.02).of(2400 * 2.0 / 3600)
    }

    @Test
    fun `given too little fuel or engine to tell, when the trip ends, then no km per litre is made up`() {
        assertThat(drive(listOf(ev(1800, 70), Leg(40, 70, 0.0, on = true), ev(600, 70))).trip.kmPerL).isNull()
    }

    @Test
    fun `given a Trip B that counts standing still after all, when trips end, then the energy shown is still within its error`() {
        tripBStands = true
        val random = Random(11)
        val trips = List(80) { drive(List(random.nextInt(2, 8)) { listOf(ev(random.nextInt(60, 400), random.nextInt(20, 60)), Leg(random.nextInt(20, 400), 0, random.nextDouble(0.5, 2.3))) }.flatten(), capacityOff = random.nextDouble(-0.05, 0.12)) }
        assertThat(trips.count { abs(it.trip.energyKwh!! - it.kwh) <= 2 * it.trip.energyErrorKwh!! }).isAtLeast(72)
        assertThat(trips.map { abs(it.trip.energyKwh!! / it.kwh - 1) }.average()).isLessThan(0.08)
        assertThat(trips.count { it.trip.capacityLesson() != null }).isAtMost(8)
    }

    @Test
    fun `given trips of every kind, when each shows its surest way, then together they are nearer the truth than any one way for all`() {
        val random = Random(7)
        val off = HashMap<String, MutableList<Double>>()
        fun miss(way: String, value: Double?, truth: Double) { value?.let { off.getOrPut(way) { mutableListOf() } += abs(it / truth - 1) } }
        var within = 0; var shown = 0; var energyWithin = 0; var energies = 0
        repeat(150) {
            val rate = random.nextDouble(14.0, 19.0)
            val legs = List(random.nextInt(2, 14)) {
                when (random.nextInt(5)) {
                    0 -> Leg(random.nextInt(20, 600), 0, random.nextDouble(0.3, 2.3))
                    1, 2 -> Leg(random.nextInt(60, 500), random.nextInt(40, 100), random.nextDouble(-10.0, 3.0), on = true)
                    else -> ev(random.nextInt(120, 900), random.nextInt(30, 90), rate)
                }
            }
            if (legs.sumOf { it.seconds * it.kmh } < 3 * 3600) return@repeat
            val truth = drive(legs, fine = random.nextInt(4) > 0, capacityOff = random.nextDouble(-0.12, 0.12), rate = rate)
            val trip = truth.trip
            energies++
            if (abs(trip.energyKwh!! - truth.kwh) <= 2 * trip.energyErrorKwh!!) energyWithin++
            if (abs(truth.kwh) > 0.5) {
                miss("energy", trip.energyKwh, truth.kwh)
                miss("energy by charge", trip.appEnergyKwh, truth.kwh)
                miss("energy by Trip B", trip.tripBKwhPer100?.let { it * trip.distanceKm / 100 }, truth.kwh)
            }
            trip.kmPerLEstimate?.let { k ->
                val litres = trip.fuelL!!
                shown++
                if (abs(k.value - truth.kmPerL) <= 2 * k.error) within++
                miss("km/L", k.value, truth.kmPerL)
                miss("km/L by engine", (trip.engineKm!! + trip.engineGainKwh / trip.batteryRate().value * 100) / litres, truth.kmPerL)
                miss("km/L by net", (trip.distanceKm - trip.appEnergyKwh!! / trip.batteryRate().value * 100) / litres, truth.kmPerL)
                miss("km/L, engine km only", trip.engineKm / litres, truth.kmPerL)
            }
        }
        val mean = off.mapValues { it.value.average() }
        println(mean.entries.joinToString { "${it.key} %.3f (${off[it.key]!!.size})".format(it.value) } + "; km/L within 2 errors: $within of $shown; energy: $energyWithin of $energies")
        mean.filterKeys { it.startsWith("energy ") }.forEach { (way, by) -> assertWithMessage(way).that(mean["energy"]!!).isAtMost(by) }
        mean.filterKeys { it.startsWith("km/L") && it != "km/L" }.forEach { (way, by) -> assertWithMessage(way).that(mean["km/L"]!!).isAtMost(by) }
        assertThat(within.toDouble() / shown).isAtLeast(0.9)
        assertThat(energyWithin.toDouble() / energies).isAtLeast(0.9)
    }
}
