package com.carlosrpg.cherry.quicksettings.consumption

import app.jconfig.carbus.carinfo.EnergyFlow
import com.carlosrpg.cherry.quicksettings.car.CarState
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ConsumptionMathTest {
    private val minute = 60_000L

    private fun s(min: Long, km: Double, soc: Int?, fuel: Double?, flow: EnergyFlow?, pct: Int? = null) =
        Sample(min * minute, km, soc, pct, fuel, flow)

    @Test
    fun firstReadingIsSampled() {
        assertThat(sampleFor(CarState(odometerKm = 100.0), null, 0)).isNotNull()
    }

    @Test
    fun noOdometerNoSample() {
        assertThat(sampleFor(CarState(), null, 0)).isNull()
    }

    @Test
    fun sampledOnFlowChangeNewKmAndHeartbeatOnly() {
        val last = Sample(0, 100.2, 50, null, 10.0, EnergyFlow.ELECTRIC)
        val same = CarState(odometerKm = 100.9, energyFlow = EnergyFlow.ELECTRIC)
        assertThat(sampleFor(same, last, minute)).isNull()
        assertThat(sampleFor(same.copy(energyFlow = EnergyFlow.REGEN_BRAKE), last, minute)).isNotNull()
        assertThat(sampleFor(same.copy(odometerKm = 101.0), last, minute)).isNotNull()
        assertThat(sampleFor(same, last, HEARTBEAT_MS)).isNotNull()
    }

    @Test
    fun electricConsumptionIsBatteryEnergyPerKm() {
        // 20 km on the battery using 10 % of 18 kWh = 1.8 kWh -> 9 kWh/100 km.
        val samples = (0..20).map { s(it.toLong(), 1000.0 + it, 80 - it / 2, 5.0, EnergyFlow.ELECTRIC) }
        val last = consumption(samples, 18.0, 60.0).points.last()
        assertThat(last.electric!!).isWithin(0.01).of(9.0)
        assertThat(last.kmPerL!!).isWithin(0.0).of(0.0)
    }

    @Test
    fun engineIsCreditedWithTheEnergyItCharged() {
        val drive = (0..20).map { s(it.toLong(), 1000.0 + it, 80 - it / 2, 5.0, EnergyFlow.ELECTRIC) }
        // Then 10 km generating: +10 % (1.8 kWh) for 1.0 L. At 9 kWh/100 km, 1.8 kWh = 20 km: 30 km / 1 L.
        val generate = listOf(
            s(21, 1020.0, 70, 5.0, EnergyFlow.RUNNING_GENERATE),
            s(31, 1030.0, 80, 6.0, EnergyFlow.ELECTRIC),
        )
        val series = consumption(drive + generate, 18.0, 60.0)
        assertThat(series.points.last().kmPerL!!).isWithin(0.01).of(30.0)
        assertThat(series.points.last().electric).isNull() // no battery driving in the generate stretch
        val (electric, economy) = averages(series.stretches, 0, Long.MAX_VALUE)
        assertThat(electric!!).isWithin(0.01).of(9.0)
        assertThat(economy!!).isWithin(0.01).of(30.0)
    }

    @Test
    fun aGapOrACounterResetIsSkipped() {
        val samples = listOf(
            s(0, 1000.0, 80, 5.0, EnergyFlow.ELECTRIC),
            s(60, 1000.0, 95, 5.0, EnergyFlow.ELECTRIC), // charged at home while the app was off
            s(61, 1001.0, 94, 0.0, EnergyFlow.ELECTRIC), // fuel counter reset
        )
        val points = consumption(samples, 18.0, 60.0).points
        assertThat(points[1].gapBefore).isEqualTo(true)
        assertThat(points[1].kmPerL).isNull()
        assertThat(points[2].gapBefore).isEqualTo(true)
        assertThat(averages(consumption(samples, 18.0, 60.0).stretches, 0, Long.MAX_VALUE).first ?: 0.0).isWithin(0.0).of(0.0)
    }

    @Test
    fun fuelLevelUsesTheTankWhenReported() {
        val series = consumption(listOf(s(0, 1.0, 50, 1.0, null, pct = 50)), 18.0, 60.0)
        assertThat(series.fuelIsTank).isEqualTo(true)
        assertThat(series.points[0].fuelL!!).isWithin(0.0).of(30.0)
    }

    @Test
    fun bucketsAverageTheirStretches() {
        val hour = 3_600_000L
        val stretches = listOf(
            Stretch(hour / 4, electricKm = 10.0, electricKwh = 1.5),
            Stretch(hour / 2, fuelKm = 15.0, fuelL = 1.0),
            Stretch(hour + 1, electricKm = 5.0, electricKwh = 1.0),
        )
        val points = buckets(stretches, 0, 2 * hour, hour)
        assertThat(points).hasSize(2)
        assertThat(points[0].electric!!).isWithin(1e-9).of(15.0)
        assertThat(points[0].kmPerL!!).isWithin(1e-9).of(15.0)
        assertThat(points[1].electric!!).isWithin(1e-9).of(20.0)
        assertThat(points[1].kmPerL).isEqualTo(0.0) // no fuel burned in that hour
    }

    @Test
    fun trendIsAStraightFit() {
        val hour = 3_600_000L
        val (start, end) = trend(listOf(0L to 10.0, hour to 12.0, 2 * hour to 14.0), 0, 4 * hour)!!
        assertThat(start).isWithin(1e-9).of(10.0)
        assertThat(end).isWithin(1e-9).of(18.0)
    }
}
