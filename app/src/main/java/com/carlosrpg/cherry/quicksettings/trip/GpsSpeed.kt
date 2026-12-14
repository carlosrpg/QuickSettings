package com.carlosrpg.cherry.quicksettings.trip

import android.os.SystemClock

/**
 * The latest GPS speed, for whatever must not trust the car's speed item alone: on the J7 that item
 * reads 0 while driving. [TripRecorder] feeds it from the passive provider, which the car's own
 * navigation keeps busy, so it costs nothing.
 */
object GpsSpeed {
    @Volatile private var kmh = 0
    @Volatile private var atMs = Long.MIN_VALUE / 2

    fun update(kmh: Int, elapsedMs: Long = SystemClock.elapsedRealtime()) {
        this.kmh = kmh
        atMs = elapsedMs
    }

    /** km/h from a fix of the last few seconds, 0 below a walking pace (a parked fix wanders); null without one. */
    fun fresh(nowMs: Long = SystemClock.elapsedRealtime()): Int? =
        kmh.takeIf { nowMs - atMs in 0..TripTracker.GPS_FRESH_MS }?.let { if (it < TripTracker.GPS_STILL_KMH) 0 else it }

    /** The higher of the car's speed and a fresh GPS one: a gate checked against it can only get stricter. */
    fun atLeast(carKmh: Int?): Int? = (fresh() ?: return carKmh).let { gps -> maxOf(gps, carKmh ?: 0) }
}
