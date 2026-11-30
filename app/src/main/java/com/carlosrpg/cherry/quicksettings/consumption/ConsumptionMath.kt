package com.carlosrpg.cherry.quicksettings.consumption

import app.jconfig.carbus.carinfo.EnergyFlow

/**
 * What the chart draws at one sample. Values describe the stretch from the previous sample to
 * this one, whose mode is [flow].
 *
 * @property electric rolling electric consumption, kWh/100 km; set only where the car was driving
 *   on the battery ([EnergyFlow.ELECTRIC], [EnergyFlow.REAR_DRIVE]), null elsewhere (the chart
 *   bridges those stretches with a dotted line).
 * @property kmPerL rolling fuel economy, km/L, in stretches where the engine ran; 0 where it did
 *   not; null when not known yet or across a gap.
 * @property gapBefore the app was not running between the previous sample and this one.
 */
data class ChartPoint(
    val at: Long,
    val batteryKwh: Double?,
    val fuelL: Double?,
    val flow: EnergyFlow?,
    val electric: Double?,
    val kmPerL: Double?,
    val gapBefore: Boolean,
)

/** The sums behind both consumptions for the stretch that ends at [endAt]; the chart averages them over what it shows. */
data class Stretch(
    val endAt: Long,
    val electricKm: Double = 0.0,
    val electricKwh: Double = 0.0,
    val fuelKm: Double = 0.0,
    val fuelL: Double = 0.0,
)

/**
 * @property fuelIsTank [ChartPoint.fuelL] is the tank level; false = litres burned since the first
 *   sample (the car never reported a tank level).
 */
class ConsumptionSeries(val points: List<ChartPoint>, val stretches: List<Stretch>, val fuelIsTank: Boolean)

/** Electric consumption is averaged over the last this many km driven on the battery. */
const val ELECTRIC_WINDOW_KM = 20.0
/** Fuel economy over the last this many km credited to the engine: the fuel total moves in 0.1 L steps. */
const val FUEL_WINDOW_KM = 30.0
/** Two samples further apart than this were not taken by a running app: nothing between them is known. */
const val MAX_GAP_MS = 15 * 60_000L
/** Below this much battery driving in the window there is no electric figure yet. */
private const val MIN_ELECTRIC_KM = 3.0
/** Below this much fuel in the window there is no economy figure yet (0.1 L steps). */
private const val MIN_FUEL_L = 0.5
/** Used to credit the engine for charged energy before any electric consumption is known. */
const val FALLBACK_KWH_PER_KM = 0.17

/**
 * Turns samples into chart values.
 *
 * Electric consumption: battery energy spent per km over the last [ELECTRIC_WINDOW_KM] driven
 * without the engine. Regeneration counts against it (net energy, as the car's own figure); energy
 * the engine or a charger put in is left out, since those stretches are not battery driving.
 *
 * Fuel economy: in every stretch where the engine runs, the km it is credited with are the km
 * driven plus the battery energy it gained turned into km at the current electric consumption
 * (energy it lost, in parallel driving, comes off). A parked generator run is credited only that
 * energy. Fuel the counter shows after the engine stopped (0.1 L steps lag) still counts.
 */
fun consumption(samples: List<Sample>, batteryKwh: Double, tankLitres: Double): ConsumptionSeries {
    val fuelIsTank = samples.any { it.fuelPercent != null }
    val points = ArrayList<ChartPoint>(samples.size)
    val stretches = ArrayList<Stretch>(samples.size)
    val electric = Window(ELECTRIC_WINDOW_KM)
    val fuel = Window(FUEL_WINDOW_KM)
    var burned = 0.0
    fun kwh(s: Sample) = s.soc?.let { it * batteryKwh / 100 }
    fun fuelLevel(s: Sample) = if (fuelIsTank) s.fuelPercent?.let { it * tankLitres / 100 } else burned

    samples.forEachIndexed { i, b ->
        val a = samples.getOrNull(i - 1)
        if (a == null) {
            points += ChartPoint(b.at, kwh(b), fuelLevel(b), b.flow, null, null, gapBefore = false)
            return@forEachIndexed
        }
        val km = b.odometerKm - a.odometerKm
        val litres = if (a.fuelUsedL != null && b.fuelUsedL != null) b.fuelUsedL - a.fuelUsedL else null
        // A negative step is a counter reset or a bad read: the stretch tells nothing.
        val gap = b.at - a.at > MAX_GAP_MS || km < 0 || (litres != null && litres < 0)
        val gained = if (a.soc != null && b.soc != null) (b.soc - a.soc) * batteryKwh / 100 else null
        if (litres != null && litres > 0 && !gap) burned += litres
        val flow = a.flow
        var stretch = Stretch(b.at)
        var electricValue: Double? = null
        // 0 only where the engine is known to be off; an engine stretch gets its economy below.
        var fuelValue: Double? = if (gap || flow == null || flow.engineRunning) null else 0.0
        if (!gap && flow != null && gained != null) {
            if (!flow.engineRunning && !flow.external) {
                electric.add(km, -gained)
                stretch = stretch.copy(electricKm = km, electricKwh = -gained)
                if (flow == EnergyFlow.ELECTRIC || flow == EnergyFlow.REAR_DRIVE) electricValue = electric.rate(MIN_ELECTRIC_KM)?.times(100)
            } else if (flow.engineRunning && litres != null) {
                val perKm = electric.rate(MIN_ELECTRIC_KM)?.takeIf { it > 0 } ?: FALLBACK_KWH_PER_KM
                val credited = (km + gained / perKm).coerceAtLeast(0.0)
                fuel.add(credited, litres)
                stretch = stretch.copy(fuelKm = credited, fuelL = litres)
                fuelValue = fuel.economy(MIN_FUEL_L)
            }
        }
        // Fuel the counter shows after the engine stopped belongs to the engine's last run.
        if (!gap && flow?.engineRunning != true && litres != null && litres > 0) {
            fuel.add(0.0, litres)
            stretch = stretch.copy(fuelL = stretch.fuelL + litres)
        }
        stretches += stretch
        points += ChartPoint(b.at, kwh(b), fuelLevel(b), flow, electricValue, fuelValue, gap)
    }
    return ConsumptionSeries(points, stretches, fuelIsTank)
}

/** Window averages: kWh/100 km and km/L over the stretches ending in [from]..[to], null without enough data. */
fun averages(stretches: List<Stretch>, from: Long, to: Long): Pair<Double?, Double?> {
    var eKm = 0.0; var eKwh = 0.0; var fKm = 0.0; var fL = 0.0
    stretches.forEach {
        if (it.endAt in from..to) {
            eKm += it.electricKm; eKwh += it.electricKwh; fKm += it.fuelKm; fL += it.fuelL
        }
    }
    val electric = if (eKm >= MIN_ELECTRIC_KM) (eKwh / eKm * 100).coerceAtLeast(0.0) else null
    val economy = if (fL >= MIN_FUEL_L) fKm / fL else null
    return electric to economy
}

/**
 * Consumption averaged per [size] bucket over [from]..[to], for zoomed-out views where the
 * per-sample lines would be a comb of daily drops: electric where the bucket has battery driving,
 * km/L where it burned enough fuel to tell, 0 where it burned none, null where nothing is known.
 */
fun buckets(stretches: List<Stretch>, from: Long, to: Long, size: Long): List<ChartPoint> {
    val start = from - Math.floorMod(from, size)
    val count = ((to - start) / size + 1).toInt()
    val sums = Array(count) { DoubleArray(4) }
    val seen = BooleanArray(count)
    stretches.forEach {
        if (it.endAt < start || it.endAt > to) return@forEach
        val i = ((it.endAt - start) / size).toInt()
        seen[i] = true
        sums[i][0] += it.electricKm; sums[i][1] += it.electricKwh; sums[i][2] += it.fuelKm; sums[i][3] += it.fuelL
    }
    return (0 until count).filter { seen[it] }.map { i ->
        val (eKm, eKwh, fKm, fL) = sums[i].toList()
        val electric = if (eKm >= 1.0) (eKwh / eKm * 100).coerceAtLeast(0.0) else null
        val economy = when {
            fL >= MIN_FUEL_L -> fKm / fL
            fL == 0.0 -> 0.0
            else -> null
        }
        ChartPoint(start + i * size + size / 2, null, null, null, electric, economy, gapBefore = false)
    }
}

/** Least-squares line through ([at], value) pairs: the value at [from] and at [to]; null below two points. */
fun trend(values: List<Pair<Long, Double>>, from: Long, to: Long): Pair<Double, Double>? {
    if (values.size < 2) return null
    // Time relative to the window, in hours: keeps the sums small enough for doubles.
    val xs = values.map { (it.first - from) / 3_600_000.0 }
    val ys = values.map { it.second }
    val mx = xs.average()
    val my = ys.average()
    val sxx = xs.sumOf { (it - mx) * (it - mx) }
    val slope = if (sxx == 0.0) 0.0 else xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / sxx
    fun at(t: Long) = my + slope * ((t - from) / 3_600_000.0 - mx)
    return at(from) to at(to)
}

/** A sliding sum over the most recent [km] (the newest entry always stays, however long). */
private class Window(private val km: Double) {
    private val entries = ArrayDeque<Pair<Double, Double>>()
    private var sumKm = 0.0
    private var sumValue = 0.0

    fun add(distance: Double, value: Double) {
        entries.addLast(distance to value)
        sumKm += distance
        sumValue += value
        while (entries.size > 1 && sumKm - entries.first().first >= km) {
            val (d, v) = entries.removeFirst()
            sumKm -= d
            sumValue -= v
        }
    }

    /** Value per km, or null below [minKm]. */
    fun rate(minKm: Double): Double? = if (sumKm >= minKm) sumValue / sumKm else null

    /** km per unit of value (km/L), or null below [minValue]. */
    fun economy(minValue: Double): Double? = if (sumValue >= minValue) sumKm / sumValue else null
}
