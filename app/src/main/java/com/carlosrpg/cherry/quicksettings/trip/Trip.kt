package com.carlosrpg.cherry.quicksettings.trip

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A place on the route, in degrees.
 * @property engine whether the engine was running when the fix came; null = not known (older trips, or the car didn't say).
 */
data class GeoPoint(val lat: Double, val lon: Double, val engine: Boolean? = null)

/** Where a trip started or ended: the street line for the list, the full address for the detail. */
data class Place(val short: String, val full: String)

/**
 * One recorded trip. A trip runs from the ignition coming on until the car has stayed parked for the
 * chosen time ([TripSettings.endAfterMinutes]), so it can span several ignition cycles: [durationMs] is
 * the whole span, [drivingMs] only the time the car was moving.
 *
 * Energy comes from the battery's charge times its capacity, split into what the battery delivered and
 * what braking and the engine put back; with no charge readings it is the car's average consumption
 * times each ignition cycle's distance, an estimate ([energyEstimated]).
 */
data class Trip(
    val id: Long,
    val startMs: Long,
    val endMs: Long,
    val distanceKm: Double,
    val drivingMs: Long,
    val maxSpeedKmh: Int?,
    val fuelL: Double?,
    val energyKwh: Double?,
    val energyEstimated: Boolean = true,
    /** Distance with the engine running; null when the car never reported its engine state. */
    val engineKm: Double? = null,
    val socStart: Int? = null,
    val socEnd: Int? = null,
    val fuelPctStart: Int? = null,
    val fuelPctEnd: Int? = null,
    val start: Place? = null,
    val end: Place? = null,
    /** The route, simplified; empty without a location fix. */
    val path: List<GeoPoint> = emptyList(),
    /** A made-up trip ([demoTrips]), not a recorded one. */
    val sample: Boolean = false,
    /** From the battery's charge: delivered by it, recharged by braking, recharged by the engine (kWh). */
    val batteryOutKwh: Double? = null,
    val regenKwh: Double? = null,
    val engineChargeKwh: Double? = null,
    /** The battery's net change with the engine running (kWh, positive = gained): its charging less what the battery gave to help. Null on older trips. */
    val engineNetKwh: Double? = null,
    /** The earlier trips' electric rate when this one was recorded ([electricAverage]); null when there was none to go by. */
    val refKwhPer100: Double? = null,
    /** Kept past [TripSettings.keepMonths]. */
    val pinned: Boolean = false,
    /** The figures by the car's unshown items beside the usual ones, and which this trip shows; null when none was read. */
    val checks: TripChecks? = null,
    /** The energy before the Trip B calibration; null when no Trip B factor was applied. */
    val ownEnergyKwh: Double? = null,
    /** The factor Trip B applied to [energyKwh]; null when none. */
    val tripBFactor: Double? = null,
    /** [energyKwh] is the car's Trip B average over total distance. */
    val energyByTripB: Boolean = false,
    /** Trip B as last read in this trip, used or not: its distance (km) and average (kWh/100 km). Null when it was not cleared for this trip. */
    val tripBKm: Double? = null,
    val tripBKwhPer100: Double? = null,
    /** [TRIPB_USED], or why Trip B was not; null with the setting off. */
    val tripBNote: String? = null,
    /** [engineNetKwh] by Trip B instead of the charge; [engineGain] says which one counts. */
    val tripBEngineNetKwh: Double? = null,
    /** The charge came in hundredths of a percent ([ChargeLedger]), not in whole ones; the figures down to [evKwh] need that. */
    val fineCharge: Boolean = false,
    /** Used standing still with the engine off, and gained standing with it on (kWh): the car's averages count neither. */
    val standingKwh: Double? = null,
    val standingEngineKwh: Double? = null,
    /** The stretches on the battery well away from any run of the engine, and what they took. */
    val evKm: Double? = null,
    val evKwh: Double? = null,
    /** Times the engine started or stopped. */
    val engineSwitches: Int? = null,
    /** The battery was charged from a plug during the trip (left out of its figures). */
    val plugged: Boolean = false,
    /** The battery capacity the charge was turned into kWh with, and how far off it may be (a share). */
    val capacityKwh: Double? = null,
    val capacityErr: Double? = null,
    /** The car's average fuel use since Trip B was cleared (L/100 km), and the litres by its counter when [fuelL] is that average's. */
    val tripBFuelPer100: Double? = null,
    val counterFuelL: Double? = null,
) {
    val durationMs: Long get() = endMs - startMs

    /** Distance over driving time, as the car's own trip computer counts it. */
    val avgSpeedKmh: Int? get() = if (drivingMs >= 60_000) (distanceKm / (drivingMs / 3_600_000.0)).toInt() else null

    /** What the battery gained (lost, when negative) with the engine running, in kWh ([engineGain]). */
    val engineGainKwh: Double get() = engineGain().value

    /** The km the battery moved the car over: those with the engine off, or the whole trip when the car never said. */
    val batteryKm: Double get() = electricKm ?: distanceKm

    /** The app's own energy figure, from the battery's charge, whether or not the trip shows Trip B's instead. */
    val appEnergyKwh: Double? get() = if (energyByTripB) ownEnergyKwh else energyKwh

    /** Trip B counted this trip and its energy and the charge's can both be right, whichever is shown. */
    val tripBAgrees: Boolean get() = tripBNote == TRIPB_USED || tripBNote == TRIPB_COARSER

    /** How far off [energyKwh] may be, in kWh. */
    val energyErrorKwh: Double? get() = (if (energyByTripB) energyByTripBAverage() else energyByCharge())?.error

    /** Trip B's energy over its own distance (kWh). */
    val tripBKwh: Double? get() = tripBKm?.let { km -> tripBKwhPer100?.let { it * km / 100 } }

    /**
     * The rate the trip shows: as the car's Trip B counts it, over the whole distance, on a trip Trip B covered, whichever
     * of the two gave the energy; else [electricRate]. It must not go by the one that won: that can change from poll to poll.
     */
    val energyPer100: Double? get() =
        if (energyByTripB || tripBAgrees) energyKwh?.takeIf { distanceKm >= MIN_RATE_KM }?.let { it / distanceKm * 100 } else electricRate

    /**
     * kWh per 100 km over [batteryKm]. With the engine off the battery gave the trip's net use and, on top, what the
     * engine had put into it: the engine mostly runs to recharge, and that charge is driven on later.
     */
    val electricRate: Double? get() = energyKwh?.takeIf { batteryKm >= MIN_RATE_KM }?.let { (it + engineGainKwh) / batteryKm * 100 }

    /**
     * The distance the fuel answers for ([fuelKmEstimate]): the km with the engine running and those its charge is good
     * for. Less than the engine's km when the battery helped it along. The whole trip when the car never said whether the engine ran.
     */
    val fuelKm: Double get() = fuelKmEstimate().value

    /** km per litre over [fuelKm] with how far off it may be; null with no fuel used, below [MIN_RATE_KM], or when the error leaves nothing to go by ([MAX_KM_PER_L_ERROR]). */
    val kmPerLEstimate: Estimate? get() {
        val used = litres(counterFuelL ?: fuelL, tripBFuelPer100, distanceKm)?.takeIf { it.value > 0 } ?: return null
        val km = fuelKmEstimate().takeIf { it.value >= MIN_RATE_KM } ?: return null
        val share = kotlin.math.hypot(used.error / used.value, km.error / km.value)
        return if (share > MAX_KM_PER_L_ERROR) null else Estimate(km.by, km.value / used.value, km.value / used.value * share)
    }
    val kmPerL: Double? get() = kmPerLEstimate?.value
    /** How far off [kmPerL] may be, in %, when that is enough to say so beside it; else null. */
    val kmPerLErrorPct: Int? get() = kmPerLEstimate?.let { (it.error / it.value * 100).roundToInt() }?.takeIf { it >= 10 }
    val fuelPer100: Double? get() = kmPerL?.let { 100 / it }
    val electricKm: Double? get() = engineKm?.let { max(0.0, distanceKm - it) }

    /**
     * Share of the battery the trip used, in %: its energy over the battery's capacity, else the drop in
     * charge. Negative when it ended with more than it started (charged by the engine).
     */
    fun batteryUsedPct(settings: TripSettings): Int? =
        energyKwh?.let { (it / settings.batteryKwh * 100).roundToInt() }
            ?: if (socStart != null && socEnd != null) socStart - socEnd else null

    /** Share of the tank the trip used, in %: its litres over the tank's capacity, else the drop in the gauge. */
    fun tankUsedPct(settings: TripSettings): Int? =
        fuelL?.let { (it / settings.tankL * 100).roundToInt() }
            ?: if (fuelPctStart != null && fuelPctEnd != null) fuelPctStart - fuelPctEnd else null

    /** Fuel and energy at the given prices; null when neither price is set or nothing was used. */
    fun cost(settings: TripSettings): Double? {
        val fuel = settings.fuelPrice?.let { p -> fuelL?.let { it * p } }
        val energy = settings.energyPrice?.let { p -> energyKwh?.let { max(0.0, it) * p } }
        return if (fuel == null && energy == null) null else (fuel ?: 0.0) + (energy ?: 0.0)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("start", startMs); put("end", endMs)
        put("km", distanceKm); put("driving", drivingMs)
        putOpt("maxSpeed", maxSpeedKmh); putOpt("fuelL", fuelL); putOpt("kwh", energyKwh)
        put("estimated", energyEstimated); putOpt("engineKm", engineKm)
        putOpt("out", batteryOutKwh); putOpt("regen", regenKwh); putOpt("engineCharge", engineChargeKwh); putOpt("engineNet", engineNetKwh); putOpt("refRate", refKwhPer100)
        putOpt("socStart", socStart); putOpt("socEnd", socEnd)
        putOpt("fuelStart", fuelPctStart); putOpt("fuelEnd", fuelPctEnd)
        start?.let { put("from", placeJson(it)) }
        end?.let { put("to", placeJson(it)) }
        putPath(path)
        if (sample) put("sample", true)
        if (pinned) put("pinned", true)
        checks?.let { put("checks", it.toJson()) }
        putOpt("ownKwh", ownEnergyKwh); putOpt("tripBFactor", tripBFactor)
        if (energyByTripB) put("energyByTripB", true)
        putOpt("tripBKm", tripBKm); putOpt("tripBAvg", tripBKwhPer100); putOpt("tripBNote", tripBNote); putOpt("tripBEngineNet", tripBEngineNetKwh)
        if (fineCharge) put("fine", true)
        putOpt("standing", standingKwh); putOpt("standingEngine", standingEngineKwh); putOpt("evKm", evKm); putOpt("evKwh", evKwh)
        putOpt("switches", engineSwitches); if (plugged) put("plugged", true); putOpt("capacity", capacityKwh); putOpt("capacityErr", capacityErr)
        putOpt("tripBFuel", tripBFuelPer100); putOpt("counterL", counterFuelL)
    }

    companion object {
        /** [tripBNote] of a trip whose energy is Trip B's. */
        const val TRIPB_USED = "used"
        /** [tripBNote] when Trip B counted this trip and agrees, but the charge is the surer figure (a short trip, or much of it standing still). */
        const val TRIPB_COARSER = "charge is surer"
        /** A km/L that may be off by more than this share says nothing: a tenth of a litre, or a km or two on the engine. */
        const val MAX_KM_PER_L_ERROR = 0.5
        /** Below this the per-100-km rates are noise. */
        const val MIN_RATE_KM = 0.5
        /** The owner's J7 runs 13 to 20 kWh/100 km on the battery; a trip's own rate well outside that is not used to value the engine's charge. */
        const val DEFAULT_KWH_PER_100 = 16.5
        val SANE_KWH_PER_100 = 10.0..25.0
        /** A trip with fewer km on the battery values the engine's charge by the earlier trips' rate, not its own. */
        const val MIN_OWN_RATE_KM = 1.0

        fun fromJson(o: JSONObject): Trip = Trip(
            id = o.getLong("id"),
            startMs = o.getLong("start"),
            endMs = o.getLong("end"),
            distanceKm = o.optDouble("km", 0.0),
            drivingMs = o.optLong("driving", 0),
            maxSpeedKmh = o.intOrNull("maxSpeed"),
            fuelL = o.doubleOrNull("fuelL"),
            energyKwh = o.doubleOrNull("kwh"),
            energyEstimated = o.optBoolean("estimated", true),
            batteryOutKwh = o.doubleOrNull("out"),
            regenKwh = o.doubleOrNull("regen"),
            engineChargeKwh = o.doubleOrNull("engineCharge"),
            engineNetKwh = o.doubleOrNull("engineNet"),
            refKwhPer100 = o.doubleOrNull("refRate"),
            engineKm = o.doubleOrNull("engineKm"),
            socStart = o.intOrNull("socStart"),
            socEnd = o.intOrNull("socEnd"),
            fuelPctStart = o.intOrNull("fuelStart"),
            fuelPctEnd = o.intOrNull("fuelEnd"),
            start = o.optJSONObject("from")?.let(::place),
            end = o.optJSONObject("to")?.let(::place),
            path = o.readPath(),
            sample = o.optBoolean("sample"),
            pinned = o.optBoolean("pinned"),
            checks = o.optJSONObject("checks")?.let(TripChecks::fromJson),
            ownEnergyKwh = o.doubleOrNull("ownKwh"),
            tripBFactor = o.doubleOrNull("tripBFactor"),
            energyByTripB = o.optBoolean("energyByTripB", false),
            tripBKm = o.doubleOrNull("tripBKm"),
            tripBKwhPer100 = o.doubleOrNull("tripBAvg"),
            tripBNote = o.optString("tripBNote").ifEmpty { null },
            tripBEngineNetKwh = o.doubleOrNull("tripBEngineNet"),
            fineCharge = o.optBoolean("fine"),
            standingKwh = o.doubleOrNull("standing"),
            standingEngineKwh = o.doubleOrNull("standingEngine"),
            evKm = o.doubleOrNull("evKm"),
            evKwh = o.doubleOrNull("evKwh"),
            engineSwitches = o.intOrNull("switches"),
            plugged = o.optBoolean("plugged"),
            capacityKwh = o.doubleOrNull("capacity"),
            capacityErr = o.doubleOrNull("capacityErr"),
            tripBFuelPer100 = o.doubleOrNull("tripBFuel"),
            counterFuelL = o.doubleOrNull("counterL"),
        )

        private fun placeJson(p: Place) = JSONObject().put("short", p.short).put("full", p.full)
        private fun place(o: JSONObject) = Place(o.optString("short"), o.optString("full"))
    }
}

/**
 * What driving on the battery took over the recorded [trips] (kWh/100 km), from the stretches of [Trip.MIN_OWN_RATE_KM] or more at a
 * believable rate; null with none. Their kWh are brought to [capacityKwh], the battery's capacity in use now. Until a trip has
 * measured those stretches, the older ones count whole when the engine never ran, or when Trip B told its share.
 */
fun electricAverage(trips: List<Trip>, capacityKwh: Double? = null): Double? {
    val (measured, whole) = trips.filter { !it.sample && !it.energyEstimated }.partition { it.evKm != null }
    return average(measured, capacityKwh) ?: average(whole, null)
}

private fun average(trips: List<Trip>, capacityKwh: Double?): Double? {
    val good = trips.mapNotNull { t ->
        val km = t.evKm ?: t.batteryKm.takeIf { (t.engineKm ?: 0.0) == 0.0 || t.energyByTripB } ?: return@mapNotNull null
        val scale = if (capacityKwh != null && t.capacityKwh != null) capacityKwh / t.capacityKwh else 1.0
        val rate = if (t.evKm != null) t.evKwh?.let { it / km * 100 * scale } else t.electricRate
        rate?.takeIf { km >= Trip.MIN_OWN_RATE_KM && it in Trip.SANE_KWH_PER_100 }?.let { km to it }
    }
    val km = good.sumOf { it.first }
    return if (km > 0) good.sumOf { it.first * it.second } / km else null
}

internal fun JSONObject.intOrNull(key: String): Int? = if (has(key) && !isNull(key)) optInt(key) else null
internal fun JSONObject.doubleOrNull(key: String): Double? = if (has(key) && !isNull(key)) optDouble(key).takeIf { !it.isNaN() } else null

/** Flat [lat, lon, lat, lon, …] in 1e-5 degrees (about a metre): a tenth of the size of objects. */
fun encodePath(path: List<GeoPoint>): JSONArray = JSONArray().apply {
    path.forEach { put(Math.round(it.lat * 1e5)); put(Math.round(it.lon * 1e5)) }
}

fun decodePath(a: JSONArray): List<GeoPoint> = (0 until a.length() / 2).map { GeoPoint(a.getLong(2 * it) / 1e5, a.getLong(2 * it + 1) / 1e5) }

/** The route under "path", and beside it under "engine" one character per point (1 running, 0 off, - unknown), when any is known. */
internal fun JSONObject.putPath(path: List<GeoPoint>): JSONObject {
    put("path", encodePath(path))
    if (path.any { it.engine != null }) put("engine", path.joinToString("") { when (it.engine) { true -> "1"; false -> "0"; null -> "-" } })
    return this
}

/** Reads [putPath]'s route; an "engine" string that doesn't match the points is ignored. */
internal fun JSONObject.readPath(): List<GeoPoint> {
    val points = optJSONArray("path")?.let(::decodePath).orEmpty()
    val modes = optString("engine")
    if (modes.length != points.size) return points
    return points.mapIndexed { i, p -> p.copy(engine = when (modes[i]) { '1' -> true; '0' -> false; else -> null }) }
}

/**
 * How a trip ends and what it costs.
 * @property endAfterMinutes the trip ends once the car has stayed parked this long; 0 = at once.
 * @property fuelPrice per litre, energyPrice per kWh, in the system currency; null = not set.
 * @property tankL and [batteryKwh] are the car's capacities, to show what a trip used as a share of them.
 * @property keepMonths trips that ended longer ago than this are deleted, unless pinned; 0 = kept for ever.
 */
data class TripSettings(
    val endAfterMinutes: Int = DEFAULT_END_AFTER,
    val fuelPrice: Double? = null,
    val energyPrice: Double? = null,
    val tankL: Double = DEFAULT_TANK_L,
    val batteryKwh: Double = DEFAULT_BATTERY_KWH,
    val keepMonths: Int = DEFAULT_KEEP_MONTHS,
    val useTripB: Boolean = false,
) {
    companion object {
        const val DEFAULT_KEEP_MONTHS = 3
        val KEEP_MONTHS_CHOICES = listOf(1, 3, 6, 12, 0)
        const val DEFAULT_END_AFTER = 10
        const val DEFAULT_TANK_L = 60.0
        const val DEFAULT_BATTERY_KWH = 18.3
        val END_AFTER_CHOICES = listOf(0, 5, 10, 30, 60)
    }
}

private const val EARTH_RADIUS_M = 6_371_000.0
/** Wider than the Earth: past this nothing but the fixed points is left. */
private const val MAX_TOLERANCE_M = 4e7

/** Great-circle distance in metres. */
fun distanceM(a: GeoPoint, b: GeoPoint): Double {
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val h = sin(dLat / 2).let { it * it } + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).let { it * it }
    return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
}

/** Length of the route in km. */
fun pathKm(path: List<GeoPoint>): Double = path.zipWithNext { a, b -> distanceM(a, b) }.sum() / 1000

/**
 * Douglas–Peucker: drops points closer than [toleranceM] to the line through their neighbours, so a
 * straight road keeps its two ends and a bend keeps its shape. Iterative, so a long trip can't overflow
 * the stack. Both points either side of an engine switch always stay, so the map's colour changes where it did.
 */
fun simplify(path: List<GeoPoint>, toleranceM: Double): List<GeoPoint> {
    if (path.size < 3) return path
    val keep = BooleanArray(path.size).also { it[0] = true; it[path.lastIndex] = true }
    for (i in 1 until path.size) if (path[i].engine != path[i - 1].engine) { keep[i - 1] = true; keep[i] = true }
    val fixed = keep.indices.filter { keep[it] }
    val stack = ArrayDeque<Pair<Int, Int>>().apply { fixed.zipWithNext().forEach { add(it) } }
    // Flat metres around the route's first point: plenty accurate over a trip's extent.
    val cosLat = cos(Math.toRadians(path[0].lat))
    fun x(p: GeoPoint) = Math.toRadians(p.lon) * EARTH_RADIUS_M * cosLat
    fun y(p: GeoPoint) = Math.toRadians(p.lat) * EARTH_RADIUS_M
    while (stack.isNotEmpty()) {
        val (from, to) = stack.removeLast()
        if (to - from < 2) continue
        val ax = x(path[from]); val ay = y(path[from])
        val bx = x(path[to]); val by = y(path[to])
        val len = sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay))
        var worst = -1.0
        var at = -1
        for (i in from + 1 until to) {
            val px = x(path[i]); val py = y(path[i])
            val d = if (len < 1e-6) sqrt((px - ax) * (px - ax) + (py - ay) * (py - ay))
            else abs((bx - ax) * (ay - py) - (ax - px) * (by - ay)) / len
            if (d > worst) { worst = d; at = i }
        }
        if (worst > toleranceM) {
            keep[at] = true
            stack.add(from to at)
            stack.add(at to to)
        }
    }
    return path.filterIndexed { i, _ -> keep[i] }
}

/** Simplifies with a growing tolerance until the route has at most [maxPoints]. */
fun simplifyTo(path: List<GeoPoint>, maxPoints: Int, startToleranceM: Double = 5.0): List<GeoPoint> {
    var tolerance = startToleranceM
    var out = simplify(path, tolerance)
    // The engine switches always stay, so a route with more of them than the budget stops at them.
    while (out.size > maxPoints && tolerance < MAX_TOLERANCE_M) {
        tolerance *= 2
        out = simplify(path, tolerance)
    }
    return out
}
