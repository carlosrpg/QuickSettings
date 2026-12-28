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
 */
data class TripBAnchor(
    val startMs: Long,
    val lastKm: Double,
    val lastKwhPer100: Double?,
    /** What the battery gained by Trip B while the engine ran (kWh, negative = lost), as [Trip.engineNetKwh] is by the charge. */
    val engineNetKwh: Double = 0.0,
) {
    /** The energy Trip B has counted so far (kWh). */
    val kwh: Double? get() = lastKwhPer100?.let { it * lastKm / 100 }

    fun toJson(): JSONObject = JSONObject().apply {
        put("startMs", startMs); put("lastKm", lastKm); putOpt("lastAvg", lastKwhPer100); put("engineNet", engineNetKwh)
    }

    companion object {
        fun fromJson(o: JSONObject) = TripBAnchor(
            startMs = o.getLong("startMs"),
            lastKm = o.optDouble("lastKm", 0.0),
            lastKwhPer100 = o.doubleOrNull("lastAvg"),
            engineNetKwh = o.optDouble("engineNet", 0.0),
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

/** Feeds one Trip B reading: updates the latest values, or starts a new anchor when the car was cleared outside the app. [engineOn]: the engine ran since the last one. */
fun observeTripB(previous: TripBAnchor, nowMs: Long, km: Double?, avg: Double?, engineOn: Boolean = false): TripBChange {
    if (km == null || !km.isFinite()) return TripBChange.None
    val avgOk = saneTripBAverage(avg)
    if (km < previous.lastKm - TRIPB_DROP_EPS) return TripBChange.Reset(TripBAnchor(nowMs, km, avgOk))
    val read = previous.copy(
        lastKm = maxOf(previous.lastKm, km),
        lastKwhPer100 = avgOk ?: previous.lastKwhPer100,
    )
    val was = previous.kwh
    val now = read.kwh
    val next = if (engineOn && avgOk != null && was != null && now != null) read.copy(engineNetKwh = previous.engineNetKwh + was - now) else read
    return if (next == previous) TripBChange.None else TripBChange.Updated(next)
}

/**
 * Keeps what Trip B read over this trip and, when it covers the trip, applies its average to the recorded distance,
 * with the original energy in [Trip.ownEnergyKwh]. A Trip B distance unlike the trip's was not counting this trip
 * alone (cleared late, or not at all), so its average is only kept, not used. So is one that, on a trip with the
 * engine, is not the battery's net use as its charge tells it: the car would then not be counting the engine's charging.
 */
fun Trip.withTripB(anchor: TripBAnchor?): Trip {
    if (anchor == null || anchor.startMs != startMs) return this
    val read = copy(tripBKm = anchor.lastKm, tripBKwhPer100 = anchor.lastKwhPer100, tripBEngineNetKwh = anchor.engineNetKwh)
    val avg = saneTripBAverage(anchor.lastKwhPer100) ?: return read.copy(tripBNote = "no average")
    if (distanceKm < Trip.MIN_RATE_KM || anchor.lastKm < Trip.MIN_RATE_KM) return read.copy(tripBNote = "too short")
    if (abs(anchor.lastKm - distanceKm) > maxOf(TRIPB_KM_SLACK, distanceKm * TRIPB_KM_SLACK_SHARE)) return read.copy(tripBNote = "distance differs")
    val raw = ownEnergyKwh ?: energyKwh
    val before = energyKwh
    val after = avg * distanceKm / 100.0
    if (engineKm != 0.0 && !energyEstimated && before != null && abs(after - before) > TRIPB_KWH_SLACK + abs(before) * TRIPB_KWH_SLACK_SHARE) {
        return read.copy(tripBNote = "charge differs")
    }
    return read.copy(
        tripBNote = Trip.TRIPB_USED,
        energyKwh = after,
        energyEstimated = false,
        energyByTripB = true,
        batteryOutKwh = if (batteryOutKwh != null && before != null) (batteryOutKwh + after - before).coerceAtLeast(0.0) else batteryOutKwh,
        ownEnergyKwh = raw,
        tripBFactor = if (before != null && before > 0) after / before else null,
    )
}

private const val TRIPB_MAX_KWH_PER_100 = 50.0
/** How far Trip B's distance may sit from the trip's: this many km, or this share of a longer trip. */
private const val TRIPB_KM_SLACK = 1.0
private const val TRIPB_KM_SLACK_SHARE = 0.1
/** How far Trip B's energy may sit from the charge's: a whole percent off at each end, and the capacity not being exact. */
private const val TRIPB_KWH_SLACK = 0.4
private const val TRIPB_KWH_SLACK_SHARE = 0.15
private const val TRIPB_DROP_EPS = 0.05
private const val TRIPB_CLEAR_NEAR_KM = 1.0
private const val TRIPB_CLEAR_ZERO_KM = 0.1
private const val TRIPB_CLEAR_DROP_KM = 0.05
