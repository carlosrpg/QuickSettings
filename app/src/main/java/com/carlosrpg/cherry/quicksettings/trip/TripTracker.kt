package com.carlosrpg.cherry.quicksettings.trip

import app.jconfig.carbus.carinfo.EnergyFlow
import org.json.JSONObject
import kotlin.math.max

/**
 * One poll of the car for trip recording. Null = not read or not available.
 * @property runKm distance in the current ignition cycle (the car resets it at each start).
 * @property runKwhPer100 average electric consumption in the current ignition cycle.
 * @property fuelUsedL the car's fuel-used counter, cumulative.
 * @property flow the energy-flow mode: what charges the battery right now (engine, braking, plug).
 */
data class TripReading(
    val timeMs: Long,
    val ignitionOn: Boolean?,
    val speedKmh: Int? = null,
    val odometerKm: Double? = null,
    val runKm: Double? = null,
    val runKwhPer100: Double? = null,
    val fuelUsedL: Double? = null,
    val soc: Int? = null,
    val fuelPct: Int? = null,
    val engineOn: Boolean? = null,
    val flow: EnergyFlow? = null,
)

/** The trip being recorded, everything needed to resume it after the process restarts. */
data class OpenTrip(
    val startMs: Long,
    var lastSampleMs: Long,
    /** When the ignition went off; null while it is on. */
    var parkedSinceMs: Long? = null,
    var drivingMs: Long = 0,
    var maxSpeedKmh: Int? = null,
    var lastSpeedKmh: Int? = null,
    var runKm: Double = 0.0,
    var lastRunKm: Double? = null,
    var odoStart: Double? = null,
    var odoLast: Double? = null,
    var fuelL: Double = 0.0,
    var lastFuel: Double? = null,
    var fuelSeen: Boolean = false,
    /** kWh of the ignition cycles already closed. */
    var energyKwh: Double = 0.0,
    var energySeen: Boolean = false,
    /** Distance and average of the ignition cycle in progress. */
    var segKm: Double = 0.0,
    var segKwhPer100: Double? = null,
    var engineKm: Double = 0.0,
    var engineSeen: Boolean = false,
    var socStart: Int? = null,
    var socEnd: Int? = null,
    var fuelPctStart: Int? = null,
    var fuelPctEnd: Int? = null,
    var startPlace: Place? = null,
    val path: MutableList<GeoPoint> = mutableListOf(),
    /** The engine at the last poll, stamped on each new route point; null until the car says. */
    var engineNow: Boolean? = null,
    /** Charge %: the last reading, and the drops and rises summed by what caused them. */
    var lastSoc: Int? = null,
    var socOutPct: Int = 0,
    var socRegenPct: Int = 0,
    var socEnginePct: Int = 0,
    var socSeen: Boolean = false,
    /** The last charging flow seen since the charge last changed: who gets the next rise. */
    var chargingFlow: EnergyFlow? = null,
) {
    /** Distance so far: the car's counter, else the odometer, else the route. */
    val distanceKm: Double
        get() = when {
            runKm > 0 -> runKm
            odoStart != null && odoLast != null && odoLast!! > odoStart!! -> odoLast!! - odoStart!!
            else -> pathKm(path)
        }

    val energyKwhSoFar: Double? get() = if (energySeen) energyKwh + segEnergy() else null

    internal fun segEnergy(): Double = segKwhPer100?.let { it * segKm / 100 } ?: 0.0

    /** Closes the ignition cycle in progress: its kWh join the total. */
    internal fun commitSegment() {
        if (segKwhPer100 != null) {
            energyKwh += segEnergy()
            energySeen = true
        }
        segKm = 0.0
        segKwhPer100 = null
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("start", startMs); put("last", lastSampleMs); putOpt("parked", parkedSinceMs)
        put("driving", drivingMs); putOpt("maxSpeed", maxSpeedKmh); putOpt("lastSpeed", lastSpeedKmh)
        put("runKm", runKm); putOpt("lastRunKm", lastRunKm); putOpt("odoStart", odoStart); putOpt("odoLast", odoLast)
        put("fuelL", fuelL); putOpt("lastFuel", lastFuel); put("fuelSeen", fuelSeen)
        put("kwh", energyKwh); put("kwhSeen", energySeen); put("segKm", segKm); putOpt("segAvg", segKwhPer100)
        put("engineKm", engineKm); put("engineSeen", engineSeen)
        putOpt("socStart", socStart); putOpt("socEnd", socEnd); putOpt("fuelStart", fuelPctStart); putOpt("fuelEnd", fuelPctEnd)
        startPlace?.let { put("from", JSONObject().put("short", it.short).put("full", it.full)) }
        putPath(path)
        putOpt("engineNow", engineNow)
        putOpt("lastSoc", lastSoc); put("socOut", socOutPct); put("socRegen", socRegenPct); put("socEngine", socEnginePct)
        put("socSeen", socSeen); putOpt("chargingFlow", chargingFlow?.name)
    }

    companion object {
        fun fromJson(o: JSONObject) = OpenTrip(
            startMs = o.getLong("start"),
            lastSampleMs = o.getLong("last"),
            parkedSinceMs = if (o.has("parked")) o.getLong("parked") else null,
            drivingMs = o.optLong("driving"),
            maxSpeedKmh = o.intOrNull("maxSpeed"),
            lastSpeedKmh = o.intOrNull("lastSpeed"),
            runKm = o.optDouble("runKm", 0.0),
            lastRunKm = o.doubleOrNull("lastRunKm"),
            odoStart = o.doubleOrNull("odoStart"),
            odoLast = o.doubleOrNull("odoLast"),
            fuelL = o.optDouble("fuelL", 0.0),
            lastFuel = o.doubleOrNull("lastFuel"),
            fuelSeen = o.optBoolean("fuelSeen"),
            energyKwh = o.optDouble("kwh", 0.0),
            energySeen = o.optBoolean("kwhSeen"),
            segKm = o.optDouble("segKm", 0.0),
            segKwhPer100 = o.doubleOrNull("segAvg"),
            engineKm = o.optDouble("engineKm", 0.0),
            engineSeen = o.optBoolean("engineSeen"),
            socStart = o.intOrNull("socStart"),
            socEnd = o.intOrNull("socEnd"),
            fuelPctStart = o.intOrNull("fuelStart"),
            fuelPctEnd = o.intOrNull("fuelEnd"),
            startPlace = o.optJSONObject("from")?.let { Place(it.optString("short"), it.optString("full")) },
            path = o.readPath().toMutableList(),
            engineNow = if (o.has("engineNow")) o.optBoolean("engineNow") else null,
            lastSoc = o.intOrNull("lastSoc"),
            socOutPct = o.optInt("socOut"),
            socRegenPct = o.optInt("socRegen"),
            socEnginePct = o.optInt("socEngine"),
            socSeen = o.optBoolean("socSeen"),
            chargingFlow = o.optString("chargingFlow").let { n -> EnergyFlow.entries.firstOrNull { it.name == n } },
        )
    }
}

/**
 * Turns polls of the car and location fixes into trips. Pure logic: the recorder feeds it and stores
 * what it returns.
 *
 * - A trip opens when the ignition comes on.
 * - While the ignition is off the trip is parked; it ends once it has been parked for
 *   [TripSettings.endAfterMinutes] (at once for 0), and the ignition coming back on before that
 *   carries on the same trip.
 * - A silence longer than that (the head unit was off, the app was killed) counts as parked from the
 *   last poll.
 * - Counters are summed from their increases, so a counter the car resets (each ignition cycle, or the
 *   driver clearing it) never makes the total jump back.
 * - Electric energy comes from the battery's charge times its capacity ([TripSettings.batteryKwh]):
 *   every drop is delivered by the battery, every rise recharged by braking or by the engine as the
 *   energy-flow mode says, a plug's rise is not the trip's. Used = delivered − braking − engine. Only
 *   with no charge readings does it fall back to the car's average consumption × distance (estimated).
 */
class TripTracker(var settings: TripSettings = TripSettings(), var open: OpenTrip? = null) {

    private val endAfterMs get() = settings.endAfterMinutes * 60_000L

    /** The cycle counter where a trip ended with the ignition still on: the next trip, in that same cycle, counts on from it. */
    private var carryRunKm: Double? = null

    /** Feeds one poll; returns the trip it finished, if any (null also when a finished trip was too short to keep). */
    fun onReading(r: TripReading): Trip? {
        val ignition = r.ignitionOn ?: return tick(r.timeMs)
        var finished: Trip? = null
        open?.let { trip ->
            val since = trip.parkedSinceMs
            val silent = silent(trip, r.timeMs)
            when {
                since != null && (r.timeMs - since >= endAfterMs || r.timeMs < since) -> { finished = finish(trip, since); open = null }
                since == null && silent -> { trip.commitSegment(); finished = finish(trip, trip.lastSampleMs); open = null }
            }
        }
        val trip = open ?: if (ignition) start(r).also { open = it } else return finished
        if (ignition) drive(trip, r) else park(trip, r)
        trip.lastSampleMs = r.timeMs
        if (!ignition && r.timeMs - (trip.parkedSinceMs ?: r.timeMs) >= endAfterMs) {
            open = null
            return finish(trip, trip.parkedSinceMs ?: r.timeMs) ?: finished
        }
        return finished
    }

    /** No car reading: only ends a trip that has been parked or silent long enough. */
    fun tick(nowMs: Long): Trip? {
        val trip = open ?: return null
        val since = trip.parkedSinceMs
        val end = when {
            since != null && (nowMs - since >= endAfterMs || nowMs < since) -> since
            since == null && silent(trip, nowMs) -> trip.lastSampleMs.also { trip.commitSegment() }
            else -> return null
        }
        open = null
        return finish(trip, end)
    }

    /**
     * No poll for a while with the ignition last seen on: the head unit went off without seeing it switch
     * off. With "end at once" any gap longer than a poll's hiccup ends the trip, else [SILENCE_MS] or the
     * parking time. A clock that went backwards (corrected after boot) counts as a gap too.
     */
    private fun silent(trip: OpenTrip, nowMs: Long): Boolean {
        val gap = nowMs - trip.lastSampleMs
        return gap < -MAX_GAP_MS || gap > (if (endAfterMs == 0L) SILENCE_AT_ONCE_MS else max(endAfterMs, SILENCE_MS))
    }

    /** Ends the open trip now (the driver asked), at the moment it parked or else its last poll. */
    fun endNow(): Trip? {
        val trip = open ?: return null
        open = null
        return finish(trip, trip.parkedSinceMs ?: trip.lastSampleMs)
    }

    /** A location fix while driving: kept when accurate enough and far enough from the last one. */
    fun onLocation(point: GeoPoint, accuracyM: Float?): Boolean {
        val trip = open ?: return false
        if (trip.parkedSinceMs != null) return false
        if (accuracyM != null && accuracyM > MAX_ACCURACY_M) return false
        val last = trip.path.lastOrNull()
        if (last != null && distanceM(last, point) < MIN_STEP_M) return false
        trip.path += point.copy(engine = trip.engineNow)
        if (trip.path.size > MAX_RAW_POINTS) {
            val simpler = simplifyTo(trip.path, MAX_RAW_POINTS / 2)
            trip.path.clear()
            trip.path += simpler
        }
        return true
    }

    /**
     * A trip opens with its ignition cycle, so whatever the cycle's distance counter already shows (driven
     * before the head unit and this app were up) belongs to it: counted from 0, not from the first poll.
     * Unless the last trip ended mid-cycle (ended by hand, or the head unit restarted with the ignition on):
     * then it counts on from where that one stopped.
     */
    private fun start(r: TripReading) = OpenTrip(
        lastSoc = r.soc,
        startMs = r.timeMs,
        lastSampleMs = r.timeMs,
        socStart = r.soc,
        fuelPctStart = r.fuelPct,
        lastRunKm = r.runKm?.let { km -> carryRunKm?.takeIf { km >= it } ?: 0.0 }.also { carryRunKm = null },
        lastFuel = r.fuelUsedL,
        odoStart = r.odometerKm,
    )

    private fun drive(trip: OpenTrip, r: TripReading) {
        // The first reading after a stop starts the clock again; the stop itself is not driving.
        val resumed = trip.parkedSinceMs != null
        trip.parkedSinceMs = null
        val dt = if (resumed) 0 else (r.timeMs - trip.lastSampleMs).coerceIn(0, MAX_GAP_MS)
        val speed = r.speedKmh?.takeIf { it in 0..MAX_SPEED_KMH }
        if ((speed ?: 0) > 0 || (trip.lastSpeedKmh ?: 0) > 0) trip.drivingMs += dt
        if (speed != null) trip.maxSpeedKmh = max(trip.maxSpeedKmh ?: 0, speed)
        trip.lastSpeedKmh = speed
        r.runKm?.let { km ->
            val last = trip.lastRunKm
            val delta = when {
                last == null -> 0.0
                km >= last -> km - last
                else -> { trip.commitSegment(); km } // the car started counting again
            }
            trip.runKm += delta
            trip.segKm += delta
            if (engineRunning(r)) trip.engineKm += delta
            trip.lastRunKm = km
        }
        if (r.engineOn != null || r.flow != null) {
            trip.engineSeen = true
            trip.engineNow = engineRunning(r)
        }
        r.runKwhPer100?.let { trip.segKwhPer100 = it }
        r.odometerKm?.let { if (trip.odoStart == null) trip.odoStart = it; trip.odoLast = it }
        r.fuelUsedL?.let { l ->
            val last = trip.lastFuel
            trip.fuelL += when {
                last == null -> 0.0
                l >= last -> l - last
                else -> l
            }
            trip.lastFuel = l
            trip.fuelSeen = true
        }
        r.soc?.let { if (trip.socStart == null) trip.socStart = it; trip.socEnd = it }
        r.fuelPct?.let { if (trip.fuelPctStart == null) trip.fuelPctStart = it; trip.fuelPctEnd = it }
        charge(trip, r)
    }

    /** The energy-flow mode when the car gives one, else the engine-state item. */
    private fun engineRunning(r: TripReading) = r.flow?.engineRunning ?: (r.engineOn == true)

    /** Sorts a change in the battery's charge by what caused it (see the class notes). */
    private fun charge(trip: OpenTrip, r: TripReading) {
        r.flow?.takeIf { it.batteryCharging }?.let { trip.chargingFlow = it }
        val soc = r.soc ?: return
        trip.socSeen = true
        val last = trip.lastSoc
        trip.lastSoc = soc
        if (last == null || soc == last) return
        if (soc < last) {
            trip.socOutPct += last - soc
        } else {
            val by = trip.chargingFlow
            when {
                by?.external == true -> Unit // plugged in: not the trip's energy
                by?.engineRunning ?: (r.engineOn == true) -> trip.socEnginePct += soc - last
                else -> trip.socRegenPct += soc - last
            }
        }
        trip.chargingFlow = null
    }

    private fun park(trip: OpenTrip, r: TripReading) {
        if (trip.parkedSinceMs == null) {
            trip.parkedSinceMs = r.timeMs
            trip.commitSegment()
            trip.lastSpeedKmh = 0
        }
        r.soc?.let { trip.socEnd = it }
        r.fuelPct?.let { trip.fuelPctEnd = it }
        charge(trip, r) // the engine can charge a parked car, and a plug a parked one
    }

    private fun finish(trip: OpenTrip, endMs: Long): Trip? {
        carryRunKm = if (trip.parkedSinceMs == null) trip.lastRunKm else null
        trip.commitSegment()
        val km = trip.distanceKm
        if (km < MIN_TRIP_KM && trip.drivingMs < MIN_DRIVING_MS) return null
        val kwhPerPct = settings.batteryKwh / 100
        val measured = trip.socSeen
        return Trip(
            id = trip.startMs,
            startMs = trip.startMs,
            endMs = max(endMs, trip.startMs),
            distanceKm = km,
            drivingMs = trip.drivingMs,
            maxSpeedKmh = trip.maxSpeedKmh,
            fuelL = if (trip.fuelSeen) trip.fuelL else null,
            energyKwh = when {
                measured -> (trip.socOutPct - trip.socRegenPct - trip.socEnginePct) * kwhPerPct
                trip.energySeen -> trip.energyKwh
                else -> null
            },
            energyEstimated = !measured,
            batteryOutKwh = if (measured) trip.socOutPct * kwhPerPct else null,
            regenKwh = if (measured) trip.socRegenPct * kwhPerPct else null,
            engineChargeKwh = if (measured) trip.socEnginePct * kwhPerPct else null,
            engineKm = if (trip.engineSeen) trip.engineKm.coerceAtMost(km) else null,
            socStart = trip.socStart,
            socEnd = trip.socEnd,
            fuelPctStart = trip.fuelPctStart,
            fuelPctEnd = trip.fuelPctEnd,
            start = trip.startPlace,
            path = simplifyTo(trip.path, MAX_SAVED_POINTS),
        )
    }

    companion object {
        /** Longer than this between two polls of a moving car is a gap, not driving time. */
        const val MAX_GAP_MS = 10_000L
        /** No poll for this long with the ignition last seen on: the head unit went off. */
        const val SILENCE_MS = 5 * 60_000L
        /** With "end at once": a longer gap than a slow poll means the head unit was off. */
        const val SILENCE_AT_ONCE_MS = 60_000L
        const val MAX_SPEED_KMH = 300
        const val MAX_ACCURACY_M = 50f
        const val MIN_STEP_M = 15.0
        const val MAX_RAW_POINTS = 6_000
        const val MAX_SAVED_POINTS = 2_000
        /** A trip shorter than this, with under a minute of driving, is dropped: the car was only switched on. */
        const val MIN_TRIP_KM = 0.1
        const val MIN_DRIVING_MS = 60_000L
    }
}
