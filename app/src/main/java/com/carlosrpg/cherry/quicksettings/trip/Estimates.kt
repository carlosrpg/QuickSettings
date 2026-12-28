package com.carlosrpg.cherry.quicksettings.trip

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * One way of working a figure out, and how far off it may be: about one standard deviation, in the figure's own unit.
 *
 * A trip's energy, its litres and the km its fuel answers for can each be had in more than one way, and which is best
 * depends on the trip: how long it was, how much of it standing still, how often the engine switched. So every way the
 * data allows is worked out with its error, and the least one is shown ([leastError]).
 *
 * The sizes below come from the items' rounding and from this car's recorded trips; they rank the ways, they are not a guarantee.
 */
data class Estimate(val by: String, val value: Double, val error: Double)

fun leastError(vararg ways: Estimate?): Estimate? = ways.filter { it != null && it.value.isFinite() && it.error.isFinite() }.minByOrNull { it!!.error }

/** Errors that have nothing to do with one another, added up. */
private fun together(vararg errors: Double) = sqrt(errors.sumOf { it * it })

const val BY_CHARGE = "charge"
const val BY_AVERAGE = "average"
const val BY_TRIP_B = "tripB"

/** What standing still may have taken on a trip that did not measure it: about 1 kW of air conditioning, for an hour at most. */
private val Trip.unseenStandingKwh get() = if (standingKwh != null) 0.0 else min((durationMs - drivingMs).coerceAtLeast(0) / 3_600_000.0, 1.0) * STANDING_KW

/** The gauge's step, twice (the trip's two ends), in kWh. */
private val Trip.chargeStepKwh get() = (if (fineCharge || checks?.energyBy == TripChecks.FINE) 0.01 else 0.4) / 100 * (capacityKwh ?: TripSettings.DEFAULT_BATTERY_KWH)

/** What may be off for what went into the battery on the way: a trip can end near where it began with several kWh in and out, which the net use doesn't show. */
private val Trip.throughErrorKwh get() = THROUGH_SHARE * ((regenKwh ?: 0.0) + (engineChargeKwh ?: 0.0))

/** The trip's energy by the battery's charge: everything the battery gave, off by the gauge's step and by the capacity not being exact. */
fun Trip.energyByCharge(): Estimate? = appEnergyKwh?.let {
    Estimate(if (energyEstimated) BY_AVERAGE else BY_CHARGE, it, together(chargeStepKwh, (capacityErr ?: BatteryCalibration.UNLEARNT_ERROR) * abs(it), throughErrorKwh))
}

/** The trip's energy by Trip B: the car's average over the distance, and what standing still took on top, which that average leaves out. */
fun Trip.energyByTripBAverage(): Estimate? {
    val average = tripBKwhPer100 ?: return null
    val covered = tripBKm ?: return null
    val driving = average * distanceKm / 100
    val standing = (standingKwh ?: 0.0) - (standingEngineKwh ?: 0.0)
    val missed = abs(average) / 100 * together(ROUNDING, (covered - distanceKm) / 2)
    return Estimate(BY_TRIP_B, driving + standing, together(ROUNDING * distanceKm / 100, missed, TRIPB_SHARE * driving, STANDING_SHARE * standing, unseenStandingKwh, throughErrorKwh))
}

/**
 * What this trip teaches about the battery's capacity: Trip B's energy (kWh) and the charge the driving took (%), or null.
 * Only a trip on the battery alone, with no plug, that Trip B counted and agrees with; and with little standing still, as Trip B
 * counting some of that after all would teach a larger battery, which would then agree with it.
 */
internal fun Trip.capacityLesson(): Pair<Double, Double>? {
    val average = tripBKwhPer100?.takeIf { tripBAgrees } ?: return null
    val standing = standingKwh ?: return null
    val driving = (appEnergyKwh ?: return null) - standing
    if (plugged || engineKm != 0.0 || (engineSwitches ?: 0) > 0 || (fuelL ?: 0.0) > 0 || standing > MAX_LESSON_STANDING * driving) return null
    return average * distanceKm / 100 to driving / (capacityKwh ?: return null) * 100
}

/** Whether two ways can both be right: no further apart than twice what they may be off together. */
fun agree(a: Estimate, b: Estimate) = abs(a.value - b.value) <= 2 * together(a.error, b.error)

/** The litres by the car's average since Trip B was cleared, or by its counter's tenths: whichever is finer, as long as they agree. */
internal fun litres(counter: Double?, per100: Double?, km: Double): Estimate? {
    val byCounter = counter?.let { Estimate("counter", it, COUNTER_ERROR_L) } ?: return null
    val byAverage = per100?.let { Estimate(BY_TRIP_B, it * km / 100, together(ROUNDING * km / 100, ROUNDING * it / 100)) }
    return leastError(byCounter, byAverage?.takeIf { counter > 0 && agree(it, byCounter) })
}

/** Times the engine came on: counted, or on older trips about once every 2 km with it running; 0 when it never did. */
private val Trip.engineRuns: Double get() = when {
    (engineKm ?: 0.0) == 0.0 && (fuelL ?: 0.0) == 0.0 && (engineSwitches ?: 0) == 0 -> 0.0
    else -> engineSwitches?.let { (it + 1) / 2.0 } ?: (1 + (engineKm ?: 0.0) / 2)
}

/** What the battery gained with the engine running (kWh). Each run of the engine is cut a little wrong at both ends: by a poll, by Trip B's delay, or by a whole percent of charge. */
fun Trip.engineGain(): Estimate {
    if (engineRuns == 0.0) return Estimate("none", 0.0, 0.0)
    val net = engineNetKwh
    return leastError(
        net?.let { Estimate(BY_CHARGE, it, engineRuns * if (fineCharge) RUN_FINE_KWH else RUN_WHOLE_KWH) },
        tripBEngineNetKwh?.takeIf { tripBAgrees }?.let {
            val standing = standingEngineKwh ?: 0.0 // not in Trip B's
            Estimate(BY_TRIP_B, it + standing, together(engineRuns * RUN_TRIPB_KWH, ROUNDING * distanceKm / 100, STANDING_SHARE * standing))
        },
        if (net == null) engineChargeKwh?.let { Estimate("rises", it, engineRuns * RUN_WHOLE_KWH) } else null,
    ) ?: Estimate("none", 0.0, engineRuns * RUN_WHOLE_KWH)
}

/** What 100 km on the battery take (kWh), to value the engine's charge in km: measured on this trip away from the engine, by the whole trip's split, or by the earlier trips. */
internal fun Trip.batteryRate(): Estimate {
    val usual = refKwhPer100?.takeIf { it in Trip.SANE_KWH_PER_100 } ?: Trip.DEFAULT_KWH_PER_100
    // The trip's own figure and the usual one, weighed as if the usual one were 2 km of this trip: a short stretch says little.
    fun own(by: String, kwh: Double, km: Double, error: Double): Estimate? {
        val rate = (kwh * 100 + USUAL_KM * usual) / (km + USUAL_KM)
        if (km < Trip.MIN_OWN_RATE_KM || rate !in Trip.SANE_KWH_PER_100) return null
        return Estimate(by, rate, together(rate * RATE_SPREAD * sqrt(USUAL_KM / (km + USUAL_KM)), error * 100 / (km + USUAL_KM)))
    }
    return leastError(
        Estimate("usual", usual, usual * RATE_SPREAD),
        if (evKm != null && evKwh != null) own("clean", evKwh, evKm, 0.0) else null,
        appEnergyKwh?.takeIf { engineKm != null }?.let { own("split", it - (standingKwh ?: 0.0) + engineGain().value, batteryKm, together(engineGain().error, unseenStandingKwh)) },
    )!!
}

/**
 * The km the fuel answers for. Two sums that come to the same with perfect readings and fail differently:
 * - "engine": the engine's km and those its charge is good for. Best when the engine ran little.
 * - "net": the whole distance less the km the battery's net use is good for. Best when the charge ended near where it
 *   began, and it doesn't care how often the engine switched.
 */
fun Trip.fuelKmEstimate(): Estimate {
    val engine = engineKm ?: return Estimate("distance", distanceKm, ROUNDING)
    if (engineRuns == 0.0 && (fuelL ?: 0.0) == 0.0) return Estimate("none", 0.0, 0.0)
    val rate = batteryRate()
    fun km(kwh: Double) = kwh / rate.value * 100
    val gain = engineGain()
    val byEngine = Estimate("engine", engine + km(gain.value), together(KM_PER_RUN * sqrt(engineRuns), km(gain.error), km(gain.value) * rate.error / rate.value))
    val byNet = appEnergyKwh?.takeIf { !energyEstimated }?.let {
        val net = it - (standingKwh ?: 0.0)
        Estimate("net", distanceKm - km(net), together(km(chargeStepKwh), km(net) * rate.error / rate.value, km(unseenStandingKwh)))
    }
    return leastError(byEngine, byNet)!!.let { it.copy(value = it.value.coerceAtLeast(0.0)) }
}

/** Half a tenth either way, evenly spread: how far a figure given in tenths is off. */
private const val ROUNDING = 0.029
/** The fuel counter's tenths of a litre, at the trip's two ends. */
private const val COUNTER_ERROR_L = 0.041
private const val STANDING_KW = 1.0
/** Trip B is what the other figures are held against, but not exact. */
private const val TRIPB_SHARE = 0.02
/** How much of the standing use Trip B may count after all: any. The car's 50-km average leaves it out; that Trip B's does too is not verified. */
private const val STANDING_SHARE = 1.0
/** The standing use, against the driving's, a trip may have and still teach the capacity. */
private const val MAX_LESSON_STANDING = 0.05
private const val THROUGH_SHARE = 0.02
/** Off per run of the engine: a poll at some 10 kW, Trip B's seconds of delay, a whole percent of charge landing late. */
private const val RUN_FINE_KWH = 0.012
private const val RUN_TRIPB_KWH = 0.03
private const val RUN_WHOLE_KWH = 0.25
private const val KM_PER_RUN = 0.07
/** How much the rate on the battery differs from trip to trip (this car: 14 to 19 kWh/100 km), and the km the usual one stands for. */
private const val RATE_SPREAD = 0.15
private const val USUAL_KM = 2.0
