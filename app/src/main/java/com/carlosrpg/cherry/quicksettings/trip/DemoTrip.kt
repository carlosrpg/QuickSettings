package com.carlosrpg.cherry.quicksettings.trip

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Made-up trips to see the card with before any real drive, in central São Paulo so the map shows city
 * streets: an electric loop round the Paulista area, a short commute west to Pinheiros and a long hybrid
 * trip out to Rio. Marked [Trip.sample], so the card labels them and can remove them all
 * at once; they never mix with recorded ones.
 */
fun demoTrips(nowMs: Long): List<Trip> {
    val hour = 3_600_000L
    val min = 60_000L
    val center = GeoPoint(-23.5614, -46.6560)
    val loop = (0..120).map { i ->
        val a = 2 * PI * i / 120
        val r = 0.011 + 0.002 * sin(5 * a)
        GeoPoint(center.lat + r * sin(a), center.lon + 1.1 * r * cos(a), engine = false)
    }
    val commute = (0..60).map { i ->
        val f = i / 60.0
        GeoPoint(-23.5614 - 0.006 * f + 0.0015 * sin(f * 9), -46.6560 - 0.037 * f + 0.001 * cos(f * 7), engine = false)
    }
    val long = (0..200).map { i ->
        val f = i / 200.0
        // On the engine for the highway stretches, on the battery out of town and in it.
        GeoPoint(-23.5614 + 0.66 * f + 0.05 * sin(f * 12), -46.6560 + 3.45 * f + 0.08 * sin(f * 5), engine = f in 0.08..0.5 || f in 0.56..0.92)
    }
    val t1 = nowMs - 3 * hour
    val t2 = nowMs - 26 * hour
    val t3 = nowMs - 5 * 24 * hour
    return listOf(
        Trip(
            id = t1, startMs = t1, endMs = t1 + 41 * min, distanceKm = pathKm(loop), drivingMs = 33 * min,
            maxSpeedKmh = 62, fuelL = 0.0, energyKwh = 1.46, energyEstimated = false, engineKm = 0.0,
            batteryOutKwh = 2.2, regenKwh = 0.73, engineChargeKwh = 0.0,
            socStart = 81, socEnd = 73, fuelPctStart = 40, fuelPctEnd = 40,
            start = Place("Sample Street, 1", "Sample Street, 1 - Sample Town"),
            end = Place("Sample Street, 1", "Sample Street, 1 - Sample Town"),
            path = loop, sample = true,
        ),
        Trip(
            id = t2, startMs = t2, endMs = t2 + 22 * min, distanceKm = pathKm(commute), drivingMs = 18 * min,
            maxSpeedKmh = 58, fuelL = 0.0, energyKwh = 0.62, engineKm = 0.0,
            socStart = 95, socEnd = 92, fuelPctStart = 40, fuelPctEnd = 40,
            start = Place("Home Avenue, 12", "Home Avenue, 12 - Sample Town"),
            end = Place("Office Road, 300", "Office Road, 300 - Sample City"),
            path = commute, sample = true,
        ),
        Trip(
            id = t3, startMs = t3, endMs = t3 + 4 * hour + 42 * min, distanceKm = pathKm(long), drivingMs = 3 * hour + 22 * min,
            maxSpeedKmh = 128, fuelL = 17.8, energyKwh = 2.01, energyEstimated = false, engineKm = pathKm(long) * 0.78,
            batteryOutKwh = 8.42, regenKwh = 2.56, engineChargeKwh = 3.85,
            socStart = 55, socEnd = 44, fuelPctStart = 60, fuelPctEnd = 24,
            start = Place("Home Avenue, 12", "Home Avenue, 12 - Sample Town"),
            end = Place("Beach Road, 5", "Beach Road, 5 - Far Town"),
            path = long, sample = true,
        ),
    )
}
