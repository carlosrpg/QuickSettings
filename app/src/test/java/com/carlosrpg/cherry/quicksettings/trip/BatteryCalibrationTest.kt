package com.carlosrpg.cherry.quicksettings.trip

import app.jconfig.carbus.carinfo.EnergyFlow
import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.jupiter.api.Test

class BatteryCalibrationTest {
    private val minute = 60_000L

    /** A reading with the odometer [km] past 1000, the car showing [avg] kWh/100 km over its last 50 km. */
    private fun at(km: Int, soc: Int, avg: Double? = 14.5, flow: EnergyFlow? = EnergyFlow.ELECTRIC, t: Long = km * minute) =
        TripReading(t, ignitionOn = true, odometerKm = 1000.0 + km, soc = soc, runKwhPer100 = avg, flow = flow)

    /** The charge after [km] at 0.86 % a km from 90 %: 43 % over any 50 km. */
    private fun socAt(km: Int) = 90 - (km * 0.86).toInt()

    /** One reading per km (a minute apart) from [from] to [to], on the battery; returns the block that ended, if one did. */
    private fun BatteryCalibration.drive(from: Int, to: Int, kwh: Double = 18.3, avg: Double? = 14.5, engineAt: Int? = null, skip: IntRange = IntRange.EMPTY): BatteryCalibration.Block? {
        var done: BatteryCalibration.Block? = null
        for (km in from..to) if (km !in skip) onReading(at(km, socAt(km), avg), ignitionOn = true, engineRan = km == engineAt, currentKwh = kwh)?.let { done = it }
        return done
    }

    @Test
    fun `given 50 km on the battery, when a second block agrees, then the capacity is the car's energy over the charge it took`() {
        val c = BatteryCalibration()
        assertThat(c.drive(0, 50)).isNull() // the block starts on the first step of the odometer, km 1
        val first = c.drive(51, 51)!!
        assertThat(first.pct).isWithin(1e-9).of(43.0)
        assertThat(first.measured).isWithin(0.01).of(16.86) // 14.5 kWh/100 km × 50 km = 7.25 kWh for 43 %
        assertThat(first.kwh).isNull() // one block alone changes nothing

        val second = c.drive(52, 101)!!
        assertThat(second.kwh).isEqualTo(16.9) // the first figure used is taken as it is
        assertThat(BatteryCalibration.fromJson(JSONObject(c.toJson().toString())).samples).isEqualTo(1)
    }

    @Test
    fun `given a figure already in use, when another block agrees, then it is averaged in`() {
        val c = BatteryCalibration(pending = 16.86, samples = 1)
        c.drive(0, 50, kwh = 16.9, avg = 15.0)
        val block = c.drive(51, 51, kwh = 16.9, avg = 15.0)!!
        assertThat(block.measured).isWithin(0.01).of(17.44) // 15 × 50 / 43
        assertThat(block.kwh).isEqualTo(17.0) // half way from 16.9 to the two blocks' mean, 17.15
    }

    @Test
    fun `given two blocks that disagree, when the second ends, then nothing is learnt yet`() {
        val c = BatteryCalibration(pending = 19.5)
        c.drive(0, 50)
        val block = c.drive(51, 51)!!
        assertThat(block.kwh).isNull()
        assertThat(c.pending).isWithin(0.01).of(16.86) // the next block is compared with this one
    }

    @Test
    fun `given the engine running or km that went unread, when the block would end, then it started over instead`() {
        val engine = BatteryCalibration()
        assertThat(engine.drive(0, 70, engineAt = 20)).isNull()
        assertThat(engine.drive(71, 71)!!.pct).isWithin(1e-9).of(43.0) // from km 21

        val gap = BatteryCalibration()
        assertThat(gap.drive(0, 75, skip = 21..24)).isNull() // the odometer jumped 5 km at km 25
        assertThat(gap.drive(76, 76)).isNotNull() // from km 26
    }

    @Test
    fun `given a charge while the head unit was off, when driving goes on, then the block carries on without the rise`() {
        val c = BatteryCalibration()
        for (km in 0..30) c.onReading(at(km, 90 - km), ignitionOn = true, engineRan = false, currentKwh = 18.3)
        // Hours later: 60 % became 80 %. Nothing was watched in between, so nothing is counted for it.
        val later = 30 * minute + 5 * 60 * minute
        c.onReading(at(30, 80, t = later), ignitionOn = true, engineRan = false, currentKwh = 18.3)
        var block: BatteryCalibration.Block? = null
        for (km in 31..51) c.onReading(at(km, 80 - (km - 30), t = later + (km - 30) * minute), ignitionOn = true, engineRan = false, currentKwh = 18.3)?.let { block = it }
        assertThat(block!!.pct).isWithin(1e-9).of(50.0) // 29 % before the charge and 21 % after
    }

    @Test
    fun `given the plug showing or the ignition off, when the charge moves, then it is not driving's`() {
        val c = BatteryCalibration()
        for (km in 0..30) c.onReading(at(km, 90 - km), ignitionOn = true, engineRan = false, currentKwh = 18.3)
        var t = 30 * minute
        // The head unit stays on: plugged in for 3 %, then a flicker with the ignition off.
        for (soc in listOf(61, 62, 63)) c.onReading(at(30, soc, flow = EnergyFlow.CHARGE, t = t + 15_000.also { t += it }), ignitionOn = true, engineRan = false, currentKwh = 18.3)
        for (soc in listOf(62, 63)) c.onReading(at(30, soc, t = t + 15_000.also { t += it }), ignitionOn = false, engineRan = false, currentKwh = 18.3)
        var block: BatteryCalibration.Block? = null
        for (km in 31..51) c.onReading(at(km, 63 - (km - 30), t = t + (km - 30) * minute), ignitionOn = true, engineRan = false, currentKwh = 18.3)?.let { block = it }
        assertThat(block!!.pct).isWithin(1e-9).of(50.0) // 29 % before and 21 % after, the plug's 3 % and the flicker left out
    }

    @Test
    fun `given the air conditioning running the charge down at a stop, when the block ends, then only the driving counts, in hundredths`() {
        val c = BatteryCalibration()
        fun poll(km: Int, hundredths: Int, t: Long, moving: Boolean) = c.onReading(
            at(km, hundredths / 100, t = t).copy(probes = mapOf(Probe.DISPLAY_SOC to intArrayOf(hundredths shr 8, hundredths and 255))),
            ignitionOn = true, engineRan = false, currentKwh = 18.3, moving = moving,
        )
        for (km in 0..30) poll(km, 9_000 - km * 86, km * minute, moving = true)
        for (i in 1..20) poll(30, 9_000 - 30 * 86 - i * 30, (30 + i) * minute, moving = false) // 6 % standing
        var block: BatteryCalibration.Block? = null
        for (km in 31..51) poll(km, 8_400 - km * 86, (20 + km) * minute, moving = true)?.let { block = it }
        assertThat(block!!.pct).isWithin(1e-9).of(43.0)
    }

    @Test
    fun `given braking's last bit showing just after a stop, when the block ends, then it is the driving's though the flow says plugged`() {
        val c = BatteryCalibration()
        fun poll(km: Int, hundredths: Int, t: Long, moving: Boolean) = c.onReading(
            at(km, hundredths / 100, flow = if (moving) EnergyFlow.ELECTRIC else EnergyFlow.PLUG_CONNECTED, t = t).copy(probes = mapOf(Probe.DISPLAY_SOC to intArrayOf(hundredths shr 8, hundredths and 255))),
            ignitionOn = true, engineRan = false, currentKwh = 18.3, moving = moving,
        )
        for (km in 0..30) poll(km, 9_000 - km * 86, km * minute, moving = true)
        poll(30, 9_000 - 30 * 86 + 20, 30 * minute + 4_000, moving = false)
        var block: BatteryCalibration.Block? = null
        for (km in 31..51) poll(km, 9_020 - km * 86, km * minute, moving = true)?.let { block = it }
        assertThat(block!!.pct).isWithin(1e-9).of(42.8)
    }

    @Test
    fun `given what an older version learnt, when read back, then it starts over and says so by its error`() {
        val old = JSONObject("""{"startOdo":1000,"pct":20,"pending":14.1,"samples":3}""")
        val c = BatteryCalibration.fromJson(old)
        assertThat(c.samples).isEqualTo(0)
        assertThat(c.startOdoKm).isNull()
        assertThat(c.error).isEqualTo(BatteryCalibration.UNLEARNT_ERROR)
        assertThat(BatteryCalibration(samples = 1).error).isLessThan(c.error)
    }

    @Test
    fun `given a jump in charge between two polls in a row, when driving, then the block starts over`() {
        val c = BatteryCalibration()
        c.drive(0, 20)
        c.onReading(at(21, socAt(21) - 5), ignitionOn = true, engineRan = false, currentKwh = 18.3) // a misread: 5 % in one poll
        for (km in 22..70) assertThat(c.onReading(at(km, socAt(km) - 5), ignitionOn = true, engineRan = false, currentKwh = 18.3)).isNull()
    }

    @Test
    fun `given a figure too far from the capacity in use, or no average, when the block ends, then nothing comes of it`() {
        val far = BatteryCalibration().apply { drive(0, 50, avg = 30.0) }.drive(51, 51, avg = 30.0)!!
        assertThat(far.measured).isNull() // 30 × 50 / 43 = 34.9 kWh
        assertThat(BatteryCalibration().apply { drive(0, 50, avg = null) }.drive(51, 51, avg = null)!!.measured).isNull()
    }

    @Test
    fun `Trip B's electric trips add up to a capacity, a wild one is dropped, and later ones are averaged in`() {
        val c = BatteryCalibration()
        assertThat(c.onTripB(1.7, 10.0, 18.3)).isNull()
        assertThat(BatteryCalibration.fromJson(JSONObject(c.toJson().toString())).tripBPct).isWithin(1e-9).of(10.0)
        // A trip that moved no whole percent still counts: leaving it out would lean the capacity one way.
        assertThat(c.onTripB(0.1, 0.0, 18.3)).isNull()
        assertThat(c.onTripB(3.3, 20.0, 18.3)).isWithin(1e-9).of(17.0) // 5.1 kWh over 30 %
        assertThat(c.onTripB(5.7, 30.0, 17.0)).isWithin(1e-9).of(18.0) // 19.0, half way
        assertThat(c.onTripB(12.0, 30.0, 18.0)).isNull()
        assertThat(c.tripBPct).isEqualTo(0.0)
    }
}
