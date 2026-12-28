package com.carlosrpg.cherry.quicksettings.trip

import org.json.JSONObject

/**
 * The car's Trip B counters: the "after clear" values in `READONLY_INFO` (40 km, 81 kWh/100 km), the
 * same ones the stock energy page resets through `NEW_ENERGY` item 86 (`ID_TripB_KmCmdClr`).
 *
 * With the trip setting on, the recorder clears Trip B when it opens a new trip, then anchors it to
 * that trip's start time. The car's average is then that trip's own average, and [withTripB] applies
 * it to the trip's recorded distance.
 */
data class TripBAnchor(
    val startMs: Long,
    val lastKm: Double,
    val lastKwhPer100: Double?,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("startMs", startMs); put("lastKm", lastKm); putOpt("lastAvg", lastKwhPer100)
    }

    companion object {
        fun fromJson(o: JSONObject) = TripBAnchor(
            startMs = o.getLong("startMs"),
            lastKm = o.optDouble("lastKm", 0.0),
            lastKwhPer100 = o.doubleOrNull("lastAvg"),
        )
    }
}

sealed interface TripBChange {
    object None : TripBChange
    data class Updated(val anchor: TripBAnchor) : TripBChange
    data class Reset(val anchor: TripBAnchor) : TripBChange
}

/** A Trip B average outside the car's believable range is ignored, so a glitch cannot overwrite a good one. */
fun saneTripBAverage(avg: Double?): Double? =
    avg?.takeIf { it.isFinite() && it in Trip.SANE_KWH_PER_100 }

/** The clear took effect: the counter dropped from what it showed before, or was already near zero and is now near zero. */
fun confirmTripBClear(km: Double?, fromKm: Double?): Boolean {
    if (km == null || !km.isFinite() || fromKm == null || !fromKm.isFinite()) return false
    if (fromKm <= TRIPB_CLEAR_ZERO_KM) return km <= TRIPB_CLEAR_NEAR_KM
    return fromKm - km >= maxOf(TRIPB_CLEAR_DROP_KM, fromKm / 2)
}

/** Feeds one Trip B reading: updates the latest values, or starts a new anchor when the car was cleared outside the app. */
fun observeTripB(previous: TripBAnchor, nowMs: Long, km: Double?, avg: Double?): TripBChange {
    if (km == null || !km.isFinite()) return TripBChange.None
    val avgOk = saneTripBAverage(avg)
    if (km < previous.lastKm - TRIPB_DROP_EPS) return TripBChange.Reset(TripBAnchor(nowMs, km, avgOk))
    val next = previous.copy(
        lastKm = maxOf(previous.lastKm, km),
        lastKwhPer100 = avgOk ?: previous.lastKwhPer100,
    )
    return if (next == previous) TripBChange.None else TripBChange.Updated(next)
}

/** Applies the Trip B average cleared for this trip to its recorded distance, keeping the original energy in [Trip.ownEnergyKwh]. */
fun Trip.withTripB(anchor: TripBAnchor?): Trip {
    val avg = anchor?.takeIf { it.startMs == startMs }?.lastKwhPer100?.let(::saneTripBAverage) ?: return this
    if (distanceKm <= 0) return this
    val raw = ownEnergyKwh ?: energyKwh
    val before = energyKwh
    val after = avg * distanceKm / 100.0
    return copy(
        energyKwh = after,
        energyEstimated = false,
        energyByTripB = true,
        batteryOutKwh = if (batteryOutKwh != null && before != null) (batteryOutKwh + after - before).coerceAtLeast(0.0) else batteryOutKwh,
        ownEnergyKwh = raw,
        tripBFactor = if (before != null && before > 0) after / before else null,
    )
}

private const val TRIPB_DROP_EPS = 0.05
private const val TRIPB_CLEAR_NEAR_KM = 1.0
private const val TRIPB_CLEAR_ZERO_KM = 0.1
private const val TRIPB_CLEAR_DROP_KM = 0.05
