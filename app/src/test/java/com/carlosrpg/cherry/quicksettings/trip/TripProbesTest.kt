package com.carlosrpg.cherry.quicksettings.trip

import app.jconfig.carbus.carinfo.EnergyFlow
import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.jupiter.api.Test

class TripProbesTest {
    private fun twoBytes(v: Int) = intArrayOf(v shr 8, v and 0xff)

    private fun settings() = TripSettings(endAfterMinutes = 0, batteryKwh = 20.0)

    private fun off(t: Long, soc: Int) = TripReading(t, ignitionOn = false, speedKmh = 0, soc = soc)

    /** Drives 170 polls with the gauge falling from 80 to 78 %, [display] giving the display-charge item at each poll's charge in hundredths of a percent. */
    private fun twoPercentDrive(display: (Int) -> IntArray): Trip {
        val t = TripTracker(settings())
        for (i in 0..170) {
            val hundredths = 8040 - i // 80.40 % down to 78.70 %
            t.onReading(TripReading(i * 2_000L, ignitionOn = true, speedKmh = 50, soc = hundredths / 100, flow = EnergyFlow.ELECTRIC, probes = mapOf(Probe.DISPLAY_SOC to display(hundredths))))
        }
        return t.onReading(off(342_000, 78))!!
    }

    @Test
    fun `given an item that follows the gauge in finer steps, when the trip ends, then its energy comes from it and the whole-percent one is kept beside`() {
        val trip = twoPercentDrive { twoBytes(it) }
        val checks = trip.checks!!
        assertThat(checks.energyBy).isEqualTo(TripChecks.FINE)
        assertThat(checks.wholeKwh).isWithin(1e-9).of(0.4) // two whole percents of 20 kWh
        assertThat(trip.energyKwh).isWithin(1e-9).of(0.34) // 80.40 % to 78.70 %
        assertThat(checks.fine).isEqualTo("171 near, 0 off, 169 finer")
        assertThat(checks.rows).isNotEmpty()
    }

    @Test
    fun `given an item that is not the charge, when the trip ends, then the whole percents stand`() {
        val trip = twoPercentDrive { twoBytes(3417) }
        assertThat(trip.checks!!.energyBy).isEqualTo(TripChecks.WHOLE)
        assertThat(trip.checks!!.fineKwh).isNull()
        assertThat(trip.energyKwh).isWithin(1e-9).of(0.4)
    }

    @Test
    fun `given the charge moving after the drive, parked with the plug in, when the trip ends, then the finer figure is still the drive's`() {
        val t = TripTracker(TripSettings(endAfterMinutes = 10, batteryKwh = 20.0))
        for (i in 0..170) {
            val hundredths = 8040 - i
            t.onReading(TripReading(i * 2_000L, ignitionOn = true, speedKmh = 50, soc = hundredths / 100, flow = EnergyFlow.ELECTRIC, probes = mapOf(Probe.DISPLAY_SOC to twoBytes(hundredths))))
        }
        // The head unit stays on while the plug lifts the gauge from 78 to 80 %.
        for (j in 1..4) t.onReading(TripReading(342_000 + j * 15_000L, ignitionOn = false, speedKmh = 0, soc = 78 + j / 2, flow = EnergyFlow.CHARGE))
        assertThat(t.open!!.lastSoc).isEqualTo(80)
        val trip = t.endNow()!!
        assertThat(trip.checks!!.energyBy).isEqualTo(TripChecks.FINE)
        assertThat(trip.energyKwh).isWithin(1e-9).of(0.34)
    }

    private val oneStopKwh = listOf(50 to 40, 40 to 30, 30 to 20, 20 to 10, 10 to 0).sumOf { (a, b) -> brakingKwh(a, b, 2_000) }

    /** Three stops from 50 km/h with 20 s of cruising before each; [recovery] gives the recovery item (in tenths) from the stops done so far and whether the car is braking now. */
    private fun threeStops(recovery: (stops: Int, braking: Boolean) -> Int): Trip {
        val t = TripTracker(settings())
        var at = 0L
        fun poll(speed: Int, flow: EnergyFlow, stops: Int, braking: Boolean) {
            t.onReading(TripReading(at, ignitionOn = true, speedKmh = speed, soc = 80, flow = flow, probes = mapOf(Probe.RECOVERY to twoBytes(recovery(stops, braking)))))
            at += 2_000
        }
        repeat(3) { stop ->
            repeat(10) { poll(50, EnergyFlow.ELECTRIC, stop, false) }
            listOf(40, 30, 20, 10, 0).forEach { poll(it, EnergyFlow.REGEN_BRAKE, stop, true) }
        }
        poll(50, EnergyFlow.ELECTRIC, 3, false)
        return t.onReading(off(at, 80))!!
    }

    @Test
    fun `given the recovery item counting up, when the trip ends, then braking is what it went up by`() {
        val trip = threeStops { stops, _ -> 120 + stops } // 12.0 kWh, a tenth more after each stop
        assertThat(trip.checks!!.regenBy).isEqualTo(TripChecks.CAR)
        assertThat(trip.regenKwh).isWithin(1e-9).of(0.3)
        assertThat(trip.checks!!.speedRegenKwh).isWithin(1e-9).of(3 * oneStopKwh)
        assertThat(trip.batteryOutKwh).isWithin(1e-9).of(0.3) // still used + braking + engine
    }

    @Test
    fun `given the recovery item above 0 only while braking, when the trip ends, then braking is that power over time`() {
        val trip = threeStops { _, braking -> if (braking) 200 else 0 } // 20 kW
        assertThat(trip.checks!!.regenBy).isEqualTo(TripChecks.CAR)
        assertThat(trip.regenKwh).isWithin(1e-9).of(3 * 20.0 * 10 / 3600)
        assertThat(trip.checks!!.recovery).startsWith("power")
    }

    @Test
    fun `given that power while the engine runs, when the trip ends, then it is the engine's and not braking's`() {
        val t = TripTracker(settings())
        var at = 0L
        fun poll(speed: Int, flow: EnergyFlow, tenths: Int) {
            t.onReading(TripReading(at, ignitionOn = true, speedKmh = speed, runKm = at / 100_000.0, soc = 80, flow = flow, probes = mapOf(Probe.RECOVERY to twoBytes(tenths))))
            at += 2_000
        }
        repeat(3) {
            repeat(20) { poll(50, EnergyFlow.ELECTRIC, 0) }
            listOf(40, 30, 20, 10, 0).forEach { poll(it, EnergyFlow.REGEN_BRAKE, 200) } // 20 kW
            repeat(5) { poll(0, EnergyFlow.PLUG_CONNECTED, 45) } // what the J7 says at a stop: neither
            repeat(20) { poll(50, EnergyFlow.RUNNING_GENERATE, 80) } // 8 kW
        }
        val trip = t.endNow()!!
        assertThat(trip.regenKwh).isWithin(1e-9).of(3 * 20.0 * 10 / 3600)
        assertThat(trip.engineChargeKwh).isWithin(1e-9).of(3 * 8.0 * 40 / 3600)
    }

    @Test
    fun `given the recovery item holding one value all the way, when the trip ends, then braking stays the one from the speed`() {
        val trip = threeStops { _, _ -> 450 } // a limit, not what was recovered
        assertThat(trip.checks!!.regenBy).isEqualTo(TripChecks.SPEED)
        assertThat(trip.checks!!.carRegenKwh).isNull()
        assertThat(trip.regenKwh).isWithin(1e-9).of(3 * oneStopKwh)
    }

    @Test
    fun `given the recovery item stepping once, when the trip ends, then one step is not taken for the trip's braking`() {
        val trip = threeStops { stops, _ -> if (stops >= 2) 121 else 120 }
        assertThat(trip.checks!!.regenBy).isEqualTo(TripChecks.SPEED)
        assertThat(trip.regenKwh).isWithin(1e-9).of(3 * oneStopKwh)
    }

    @Test
    fun `given a figure far from the speed's, when the trip ends, then it is kept but not shown`() {
        val trip = threeStops { stops, _ -> 120 + stops * 50 } // 5 kWh a stop
        assertThat(trip.checks!!.carRegenKwh).isWithin(1e-9).of(15.0)
        assertThat(trip.checks!!.regenBy).isEqualTo(TripChecks.SPEED)
    }

    @Test
    fun `given a trip with checks, when saved and read back, then they survive, open or finished`() {
        val trip = twoPercentDrive { twoBytes(it) }.let { it.copy(checks = it.checks!!.copy(changed = "E44:31.104>30.190")) }
        assertThat(Trip.fromJson(JSONObject(trip.toJson().toString())).checks).isEqualTo(trip.checks)

        val t = TripTracker(settings())
        for (i in 0..40) t.onReading(TripReading(i * 2_000L, ignitionOn = true, speedKmh = 50, soc = 80, probes = mapOf(Probe.DISPLAY_SOC to twoBytes(8040 - i), Probe.RECOVERY to twoBytes(i))))
        val saved = OpenTrip.fromJson(JSONObject(t.open!!.toJson().toString()))
        assertThat(saved.charge.toJson().toString()).isEqualTo(t.open!!.charge.toJson().toString())
        assertThat(saved.charge.usedPct).isWithin(1e-9).of(0.4)
        val back = saved.probes
        assertThat(back.fine.seen).isEqualTo(41)
        assertThat(back.recUp).isWithin(1e-9).of(4.0)
        assertThat(back.rows).isEqualTo(t.open!!.probes.rows)
    }

    @Test
    fun `given readings of every item during a trip, when it is saved, read back and ended, then the ones that moved come with it`() {
        val t = TripTracker(settings())
        for (i in 0..40) t.onReading(TripReading(i * 2_000L, ignitionOn = true, speedKmh = 50, soc = 80, probes = mapOf(Probe.RECOVERY to twoBytes(0))))
        t.onSweep(emptyMap()) // the car's service was away: not a reading
        assertThat(t.open!!.probes.sweepFirst).isEmpty()
        t.onSweep(mapOf("E44" to intArrayOf(34, 17), "E10" to intArrayOf(80)))
        assertThat(t.open!!.probes.changed).isNull()

        val resumed = TripTracker(settings(), OpenTrip.fromJson(JSONObject(t.open!!.toJson().toString())))
        resumed.onSweep(mapOf("E44" to intArrayOf(33, 80), "E10" to intArrayOf(80)))
        assertThat(resumed.endNow()!!.checks!!.changed).isEqualTo("E44:34.17>33.80")
    }

    @Test
    fun `given two readings of every item, when compared, then only the ones that moved are listed`() {
        val first = mapOf("E44" to intArrayOf(34, 17), "R0" to intArrayOf(52), "E10" to intArrayOf(87))
        val last = mapOf("E44" to intArrayOf(33, 80), "E10" to intArrayOf(87), "R82" to intArrayOf(0, 145, 0, 0))
        assertThat(sweepDiff(first, last)).isEqualTo("E44:34.17>33.80 R0:52>- R82:->0.145.0.0")
    }
}
