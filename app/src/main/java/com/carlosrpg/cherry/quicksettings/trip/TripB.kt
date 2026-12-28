package com.carlosrpg.cherry.quicksettings.trip

import org.json.JSONObject
import kotlin.math.abs

/**
 * The car's Trip B counters: the "after clear" values in `READONLY_INFO` (40 km, 81 kWh/100 km), the
 * same ones the stock energy page resets through `NEW_ENERGY` item 86 (`ID_TripB_KmCmdClr`).
 *
 * With the trip setting on, the recorder clears Trip B when it opens a new trip, then anchors it to
 * that trip's start time. The car's average is then that trip's own average, and [withTripB] applies
 * it to the trip's recorded distance. What the car read stays with the trip whether it was used or not.
 *
 * What its averages count, from the owner's trips (seen on the last-50-km one, the same kind of figure): what
 * driving takes, less what the engine charges. Not what standing still takes: a few percent of the battery used
 * at stops, over several short trips, did not move it by a tenth. Trip B itself has not been checked for this yet.
 */
data class TripBAnchor(
    val startMs: Long,
    val lastKm: Double,
    val lastKwhPer100: Double?,
    /** What the battery gained by Trip B while the engine ran (kWh, negative = lost), as [Trip.engineNetKwh] is by the charge. */
    val engineNetKwh: Double = 0.0,
    /** The energy at the last believable average, and whether the engine ran since then. */
    val sureKwh: Double? = null,
    val engineSince: Boolean = false,
    /** The car's average fuel use since the clear (L/100 km). */
    val fuelPer100: Double? = null,
) {
    /** The energy Trip B has counted so far (kWh). */
    val kwh: Double? get() = lastKwhPer100?.let { it * lastKm / 100 }

    fun toJson(): JSONObject = JSONObject().apply {
        put("startMs", startMs); put("lastKm", lastKm); putOpt("lastAvg", lastKwhPer100); put("engineNet", engineNetKwh)
        putOpt("sureKwh", sureKwh); put("engineSince", engineSince); putOpt("fuelPer100", fuelPer100)
    }

    companion object {
        fun fromJson(o: JSONObject) = TripBAnchor(
            startMs = o.getLong("startMs"),
            lastKm = o.optDouble("lastKm", 0.0),
            lastKwhPer100 = o.doubleOrNull("lastAvg"),
            engineNetKwh = o.optDouble("engineNet", 0.0),
            sureKwh = o.doubleOrNull("sureKwh"),
            engineSince = o.optBoolean("engineSince"),
            fuelPer100 = o.doubleOrNull("fuelPer100"),
        )
    }
}

sealed interface TripBChange {
    object None : TripBChange
    data class Updated(val anchor: TripBAnchor) : TripBChange
    data class Reset(val anchor: TripBAnchor) : TripBChange
}

/**
 * A Trip B average no trip could have is ignored, and so is the 0 of a counter just cleared. The range is wide on
 * purpose: over a whole trip the engine's charging can bring the average near zero or below it.
 */
fun saneTripBAverage(avg: Double?): Double? =
    avg?.takeIf { it.isFinite() && it != 0.0 && it in -TRIPB_MAX_KWH_PER_100..TRIPB_MAX_KWH_PER_100 }

/** The clear took effect: the counter dropped from what it showed before, or was already near zero and is now near zero. */
fun confirmTripBClear(km: Double?, fromKm: Double?): Boolean {
    if (km == null || !km.isFinite() || fromKm == null || !fromKm.isFinite()) return false
    if (fromKm <= TRIPB_CLEAR_ZERO_KM) return km <= TRIPB_CLEAR_NEAR_KM
    return fromKm - km >= maxOf(TRIPB_CLEAR_DROP_KM, fromKm / 2)
}

/**
 * Feeds one Trip B reading: updates the latest values, or starts a new anchor when the car was cleared outside the app.
 * [engineOn]: the engine ran since the last one; [fuel]: the car's average fuel use since the clear.
 */
fun observeTripB(previous: TripBAnchor, nowMs: Long, km: Double?, avg: Double?, engineOn: Boolean = false, fuel: Double? = null): TripBChange {
    if (km == null || !km.isFinite()) return TripBChange.None
    val avgOk = saneTripBAverage(avg)
    if (km < previous.lastKm - TRIPB_DROP_EPS) return TripBChange.Reset(TripBAnchor(nowMs, km, avgOk))
    val read = previous.copy(
        lastKm = maxOf(previous.lastKm, km),
        // No reading (0 or none) leaves the last one standing; one out of range says the average has moved past what can be believed.
        lastKwhPer100 = avgOk ?: previous.lastKwhPer100.takeIf { avg == null || avg == 0.0 || !avg.isFinite() },
        engineSince = previous.engineSince || engineOn,
        fuelPer100 = fuel ?: previous.fuelPer100,
    )
    val next = if (avgOk == null) read else {
        val now = avgOk * read.lastKm / 100
        val was = previous.sureKwh ?: previous.kwh ?: 0.0 // from the clear on
        read.copy(sureKwh = now, engineSince = false, engineNetKwh = if (read.engineSince) previous.engineNetKwh + was - now else previous.engineNetKwh)
    }
    return if (next == previous) TripBChange.None else TripBChange.Updated(next)
}

/**
 * Keeps what Trip B read over this trip and, when it covers the trip, weighs it against the battery's charge: the
 * trip shows the one with the least error ([energyByTripBAverage], [energyByCharge]), with the charge's in
 * [Trip.ownEnergyKwh]. A Trip B distance unlike the trip's was not counting this trip alone (cleared late, or not at
 * all), so its average is only kept, not used. So is one that differs from the charge by more than both may be off:
 * one of the two is then not what it is taken for, and the charge is the battery's own.
 */
fun Trip.withTripB(anchor: TripBAnchor?): Trip {
    if (anchor == null || anchor.startMs != startMs) return this
    val average = saneTripBAverage(anchor.lastKwhPer100)
    val read = copy(tripBKm = anchor.lastKm, tripBKwhPer100 = average, tripBEngineNetKwh = anchor.engineNetKwh)
    if (average == null) return read.copy(tripBNote = "no average")
    if (distanceKm < Trip.MIN_RATE_KM || anchor.lastKm < Trip.MIN_RATE_KM) return read.copy(tripBNote = "too short")
    if (abs(anchor.lastKm - distanceKm) > maxOf(TRIPB_KM_SLACK, distanceKm * TRIPB_KM_SLACK_SHARE)) return read.copy(tripBNote = "distance differs")
    val byCharge = energyByCharge()?.takeIf { !energyEstimated }
    val byTripB = read.energyByTripBAverage() ?: return read
    if (byCharge != null && !agree(byTripB, byCharge)) return read.copy(tripBNote = "charge differs")
    val litres = litres(fuelL, anchor.fuelPer100, distanceKm)
    val agreed = read.copy(tripBFuelPer100 = anchor.fuelPer100, fuelL = litres?.value ?: fuelL, counterFuelL = fuelL.takeIf { litres?.by == BY_TRIP_B })
    if (byCharge != null && byCharge.error <= byTripB.error) return agreed.copy(tripBNote = Trip.TRIPB_COARSER)
    val before = energyKwh
    val after = byTripB.value
    return agreed.copy(
        tripBNote = Trip.TRIPB_USED,
        energyKwh = after,
        energyEstimated = false,
        energyByTripB = true,
        batteryOutKwh = if (batteryOutKwh != null && before != null) (batteryOutKwh + after - before).coerceAtLeast(0.0) else batteryOutKwh,
        ownEnergyKwh = before,
        tripBFactor = if (before != null && before > 0) after / before else null,
    )
}

private const val TRIPB_MAX_KWH_PER_100 = 50.0
/** How far Trip B's distance may sit from the trip's: this many km, or this share of a longer trip. */
private const val TRIPB_KM_SLACK = 1.0
private const val TRIPB_KM_SLACK_SHARE = 0.1
private const val TRIPB_DROP_EPS = 0.05
private const val TRIPB_CLEAR_NEAR_KM = 1.0
private const val TRIPB_CLEAR_ZERO_KM = 0.1
private const val TRIPB_CLEAR_DROP_KM = 0.05
