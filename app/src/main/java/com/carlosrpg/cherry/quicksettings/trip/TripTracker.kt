package com.carlosrpg.cherry.quicksettings.trip

import app.jconfig.carbus.carinfo.EnergyFlow
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * One poll of the car for trip recording. Null = not read or not available.
 * @property runKm distance in the current ignition cycle (the car resets it at each start).
 * @property runKwhPer100 the car's average electric consumption as its energy page shows it: over the last
 *   50 km, whatever the item's name says (it is named for the ignition cycle).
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
    /** The car's Trip B distance since its last reset (km), and its average electric consumption (kWh/100 km). */
    val tripBKm: Double? = null,
    val tripBKwhPer100: Double? = null,
    /** The car's average fuel use since that reset (L/100 km). */
    val tripBFuelPer100: Double? = null,
    val fuelUsedL: Double? = null,
    val soc: Int? = null,
    val fuelPct: Int? = null,
    val engineOn: Boolean? = null,
    val flow: EnergyFlow? = null,
    /** The power-mode item as read, for the trip log only ([ignitionOn] is what it means). */
    val powerModeRaw: Int? = null,
    /** The candidate items as the car sent them (see [Probe]). */
    val probes: Map<Probe, IntArray> = emptyMap(),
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
    /** Charge %: the last reading, and the drops and rises summed by what caused them (a rise can be shared). */
    var lastSoc: Int? = null,
    var socOutPct: Int = 0,
    var socRegenPct: Double = 0.0,
    var socEnginePct: Double = 0.0,
    /** The charge's net change, in %, over the steps that came with the engine running; a plug's rises left out. */
    var socEngineOnPct: Double = 0.0,
    var socSeen: Boolean = false,
    /** kWh braking put back: what [brakingKwh] made of each slow-down, plus the rises in charge it didn't explain. */
    var regenKwh: Double = 0.0,
    /** Since the charge last changed: [regenKwh] then, whether the step now pending is a plug's, and the time braking and the engine were charging. */
    var regenAtSoc: Double = 0.0,
    var pluggedSinceSoc: Boolean = false,
    var brakeMsSinceSoc: Long = 0,
    var engineMsSinceSoc: Long = 0,
    /** A charge reading that differs from [lastSoc] but hasn't held long enough to count (see [TripTracker.SOC_SETTLE_MS]). */
    var pendingSoc: Int? = null,
    var pendingSinceMs: Long = 0,
    /** Since the charge last changed: whether the car moved, and the fuel and engine km then. */
    var movedSinceSoc: Boolean = false,
    var fuelAtSoc: Double = 0.0,
    var engineKmAtSoc: Double = 0.0,
    val probes: ProbeLedger = ProbeLedger(),
    /** The charge in hundredths of a percent, sorted by what the car was doing. */
    val charge: ChargeLedger = ChargeLedger(),
) {
    /** Distance so far: the car's counter, else the odometer, else the route. */
    val distanceKm: Double
        get() = when {
            runKm > 0 -> runKm
            odoStart != null && odoLast != null && odoLast!! > odoStart!! -> odoLast!! - odoStart!!
            else -> pathKm(path)
        }

    val energyKwhSoFar: Double? get() = if (energySeen || segKwhPer100 != null) energyKwh + segEnergy() else null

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
        putOpt("lastSoc", lastSoc); put("socOut", socOutPct); put("socRegen", socRegenPct); put("socEngine", socEnginePct); put("socEngineOn", socEngineOnPct)
        put("socSeen", socSeen); put("regenKwh", regenKwh); put("regenAtSoc", regenAtSoc)
        put("plugged", pluggedSinceSoc); put("brakeMs", brakeMsSinceSoc); put("engineMs", engineMsSinceSoc)
        putOpt("pendingSoc", pendingSoc); put("pendingSince", pendingSinceMs); put("movedSinceSoc", movedSinceSoc)
        put("fuelAtSoc", fuelAtSoc); put("engineKmAtSoc", engineKmAtSoc)
        put("probes", probes.toJson()); put("charge", charge.toJson())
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
            socRegenPct = o.optDouble("socRegen", 0.0),
            socEnginePct = o.optDouble("socEngine", 0.0),
            socEngineOnPct = o.optDouble("socEngineOn", 0.0),
            socSeen = o.optBoolean("socSeen"),
            regenKwh = o.optDouble("regenKwh", 0.0),
            regenAtSoc = o.optDouble("regenAtSoc", 0.0),
            pluggedSinceSoc = o.optBoolean("plugged"),
            brakeMsSinceSoc = o.optLong("brakeMs"),
            engineMsSinceSoc = o.optLong("engineMs"),
            pendingSoc = o.intOrNull("pendingSoc"),
            pendingSinceMs = o.optLong("pendingSince"),
            movedSinceSoc = o.optBoolean("movedSinceSoc"),
            fuelAtSoc = o.optDouble("fuelAtSoc", 0.0),
            engineKmAtSoc = o.optDouble("engineKmAtSoc", 0.0),
            probes = o.optJSONObject("probes")?.let(ProbeLedger::fromJson) ?: ProbeLedger(),
            charge = o.optJSONObject("charge")?.let(ChargeLedger::fromJson) ?: ChargeLedger(complete = false),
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
 * - Electric energy used comes from the battery's charge times its capacity ([TripSettings.batteryKwh]):
 *   the drops less the rises that are the trip's (not a plug's, shown or not). A change must hold for
 *   [SOC_SETTLE_MS] (or be [SOC_JUMP_PCT] at once) to count, so a reading flickering between two whole
 *   percents adds nothing. Only with no charge readings does it fall back to the car's average
 *   consumption × distance (estimated). The capacity itself is learnt from the car ([BatteryCalibration]).
 * - Braking can't be read off the charge: a stop puts back a fraction of a percent, so it only slows
 *   the fall and never shows as a rise. It is worked out from the speed instead ([brakingKwh]): the
 *   kinetic energy the car lost while it said braking was charging the battery. A rise in charge is braking's
 *   as far as that explains it; the rest is shared between the engine (only when it really ran: fuel or
 *   engine km went up) and braking the speed can't show (a descent) by the time each flow was charging.
 *   Delivered = used + braking + engine, so the three always add up to what the charge says.
 * - The J7 also gives the charge in hundredths of a percent and the power going into the battery ([Probe]). A trip
 *   goes by those ([ChargeLedger]) when they held up for the whole of it, and keeps both either way ([TripChecks]).
 * - Speed is the car's, or the GPS's when the car's reads 0 (on the J7 it reads 0 while driving).
 * - A reading that says the ignition is off while the car is plainly moving (speed, or the odometer going
 *   up) counts as on, so a misread power mode can't lose a drive.
 */
class TripTracker(var settings: TripSettings = TripSettings(), var open: OpenTrip? = null) {

    /** Works the battery's capacity out of the car's own average; fed every poll, trip or not. */
    var calibration = BatteryCalibration()

    /** The block [calibration] has just finished, until the recorder has logged it and stored its capacity. */
    var calibrated: BatteryCalibration.Block? = null

    private val endAfterMs get() = settings.endAfterMinutes * 60_000L

    /** The cycle counter where the last trip ended, and whether it ended parked: with the ignition still on, the next trip counts on from it. */
    private var carryRunKm: Double? = null
    private var carryParked = false

    /** The last GPS speed and when it came (wall clock, like the readings). */
    private var gpsSpeedKmh: Int? = null
    private var gpsAtMs = 0L

    /** The odometer at the last reading, to see the car moving whatever the ignition item says. */
    private var lastOdoKm: Double? = null

    /** The car's speed item has read above 0, so its 0 means standing still (on the J7 it reads 0 while driving). */
    private var carSpeedLive = false

    /** At the last driving poll: a speed that can be trusted for braking (null = none), and whether the car said braking was charging the battery. */
    private var lastSureSpeed: Int? = null
    private var lastBraking = false

    /** A fuel reading that didn't follow from the one before, until the next says whether it was a misread. */
    private var oddFuel: Double? = null

    /** A GPS speed fix (from any provider, whether or not a trip is open). */
    fun onGpsSpeed(kmh: Int, timeMs: Long) {
        gpsSpeedKmh = kmh
        gpsAtMs = timeMs
    }

    /** The GPS speed when recent (a fix can also land just after the poll's time was taken), 0 below a walking pace (a parked fix wanders). */
    private fun gpsSpeed(timeMs: Long): Int? =
        gpsSpeedKmh?.takeIf { timeMs - gpsAtMs in -GPS_FRESH_MS..GPS_FRESH_MS }?.let { if (it < GPS_STILL_KMH) 0 else it }

    private fun carSpeed(r: TripReading): Int? = r.speedKmh?.takeIf { it in 0..MAX_SPEED_KMH }

    /**
     * A speed to work braking out of: the car's when above 0 (or 0 once its item has shown it is live),
     * else a recent GPS one; null when neither says, which must not pass for a stop.
     */
    private fun sureSpeed(r: TripReading): Int? {
        val car = carSpeed(r)
        if ((car ?: 0) > 0) carSpeedLive = true
        return if (car != null && (car > 0 || carSpeedLive)) car else gpsSpeed(r.timeMs)
    }

    /** The car's speed, or the GPS's when the car's is 0 or missing. */
    private fun speedOf(r: TripReading): Int? {
        val car = carSpeed(r)
        return if ((car ?: 0) > 0) car else gpsSpeed(r.timeMs) ?: car
    }

    /** Feeds one poll; returns the trip it finished, if any (null also when a finished trip was too short to keep). */
    fun onReading(r: TripReading): Trip? {
        val odoMoved = r.odometerKm != null && lastOdoKm.let { it != null && r.odometerKm > it }
        r.odometerKm?.let { lastOdoKm = it }
        val moving = (speedOf(r) ?: 0) > 0 || odoMoved
        val ignition = (if (moving) true else r.ignitionOn) ?: return tick(r.timeMs)
        calibration.onReading(r, ignition, engineRunning(r), settings.batteryKwh, moving)?.let { calibrated = it }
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

    /** A location fix while driving: kept when accurate enough and far enough from the last one. Its speed, if any, is kept either way. */
    fun onLocation(point: GeoPoint, accuracyM: Float?, speedKmh: Int? = null, timeMs: Long = 0): Boolean {
        if (accuracyM != null && accuracyM > MAX_ACCURACY_M) return false
        speedKmh?.let { onGpsSpeed(it, timeMs) }
        val trip = open ?: return false
        if (trip.parkedSinceMs != null) return false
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
     * then it counts on from where that one stopped. After a trip that ended parked, a counter still showing
     * that trip's last value is the car not having started it again yet: those km are not this trip's.
     */
    private fun start(r: TripReading) = OpenTrip(
        lastSoc = r.soc,
        startMs = r.timeMs,
        lastSampleMs = r.timeMs,
        socStart = r.soc,
        fuelPctStart = r.fuelPct,
        lastRunKm = r.runKm?.let { km -> carryRunKm?.takeIf { if (carryParked) km == it else km >= it } ?: 0.0 }.also { carryRunKm = null },
        lastFuel = r.fuelUsedL,
        odoStart = r.odometerKm,
    )

    private fun drive(trip: OpenTrip, r: TripReading) {
        // The first reading after a stop starts the clock again; the stop itself is not driving.
        val resumed = trip.parkedSinceMs != null
        trip.parkedSinceMs = null
        val dt = if (resumed) 0 else (r.timeMs - trip.lastSampleMs).coerceIn(0, MAX_GAP_MS)
        val speed = speedOf(r)
        // With no speed at all, the cycle counter going up still says the car moved.
        val advanced = r.runKm != null && trip.lastRunKm.let { it != null && r.runKm > it }
        val moving = (speed ?: 0) > 0 || advanced
        if (moving || (trip.lastSpeedKmh ?: 0) > 0) trip.drivingMs += dt
        if (speed != null) trip.maxSpeedKmh = max(trip.maxSpeedKmh ?: 0, speed)
        // Only across an ordinary poll with a speed at both ends, and only if the car said, at either end,
        // that braking was charging the battery (the flow and the GPS speed don't change on the same poll).
        // Not while the engine charges it: a slow-down then need not be going into the battery at all.
        val gapMs = r.timeMs - trip.lastSampleMs
        val from = lastSureSpeed
        val sure = sureSpeed(r)
        val braking = r.flow?.let { it.batteryCharging && !it.engineRunning && !it.external } == true
        val braked = if ((braking || lastBraking) && !resumed && gapMs <= MAX_GAP_MS && from != null && sure != null) brakingKwh(from, sure, gapMs) else 0.0
        lastSureSpeed = sure
        lastBraking = braking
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
        r.fuelUsedL?.let { fuel(trip, it) }
        r.soc?.let { if (trip.socStart == null) trip.socStart = it; trip.socEnd = it }
        r.fuelPct?.let { if (trip.fuelPctStart == null) trip.fuelPctStart = it; trip.fuelPctEnd = it }
        val watched = !resumed && gapMs <= SILENCE_AT_ONCE_MS
        charge(trip, r, moving, dt, braked, watched && !trip.charge.blind)
        trip.charge.onReading(r.fineSoc, trip.distanceKm, engineRunning(r), moving, watched, dtMs = dt)
        trip.probes.onReading(r, speed, dt, r.timeMs - trip.startMs)
    }

    /** Adds what the fuel counter went up by. A jump or a fall is the counter starting again only if the next reading bears it out: a misread comes once. */
    private fun fuel(trip: OpenTrip, l: Double) {
        val last = trip.lastFuel
        val step = if (last == null) 0.0 else l - last
        val steady = step in 0.0..MAX_FUEL_STEP_L
        if (!steady && oddFuel.let { it == null || l - it !in 0.0..MAX_FUEL_STEP_L }) {
            oddFuel = l
            return
        }
        if (steady) trip.fuelL += step else if (step < 0 && l <= MAX_FUEL_STEP_L) trip.fuelL += l
        oddFuel = null
        trip.lastFuel = l
        trip.fuelSeen = true
    }

    /**
     * The energy-flow mode when the car gives one, else the engine-state item. Never the item over the mode: on the
     * owner's J7 it came to read 1 on a trip that burnt no fuel, with a plug in.
     */
    private fun engineRunning(r: TripReading) = r.flow?.engineRunning ?: (r.engineOn == true)

    /**
     * Sorts a change in the battery's charge by what caused it (see the class notes). [dtMs] is the time
     * since the last poll and [brakedKwh] what braking put back in it; not [watched] = nobody was reading the car just before.
     */
    private fun charge(trip: OpenTrip, r: TripReading, moving: Boolean, dtMs: Long, brakedKwh: Double = 0.0, watched: Boolean = true) {
        if (moving) trip.movedSinceSoc = true
        trip.regenKwh += brakedKwh
        r.flow?.let { f ->
            when {
                f.external -> Unit
                f.batteryCharging && f.engineRunning -> trip.engineMsSinceSoc += dtMs
                f.batteryCharging -> trip.brakeMsSinceSoc += dtMs
            }
        }
        val soc = r.soc ?: return
        trip.socSeen = true
        val level = trip.lastSoc
        if (level == null) {
            settle(trip, soc)
            return
        }
        if (soc == level) {
            trip.pendingSoc = null
            return
        }
        if (trip.pendingSoc != soc) {
            trip.pendingSoc = soc
            trip.pendingSinceMs = r.timeMs
            // The J7 says "plug connected" at every stop, so the flow counts only while the step first shows standing still.
            trip.pluggedSinceSoc = soc > level && (r.flow == EnergyFlow.CHARGE || (!moving && r.flow?.external == true) || (!watched && !engineRunning(r)))
        }
        if (abs(soc - level) < SOC_JUMP_PCT && r.timeMs - trip.pendingSinceMs < SOC_SETTLE_MS) return
        // shortcut: a whole step goes by the engine's state as it lands, off by up to a step per run of the engine; the fine charge replaces it.
        if (trip.engineNow == true && !(soc > level && trip.pluggedSinceSoc)) trip.socEngineOnPct += soc - level
        when {
            soc < level -> trip.socOutPct += level - soc
            trip.pluggedSinceSoc -> Unit // plugged in: not the trip's energy
            else -> rise(trip, soc - level, r.engineOn == true)
        }
        settle(trip, soc)
    }

    /** A rise of [pct] in the charge, shared between braking and the engine. */
    private fun rise(trip: OpenTrip, pct: Int, engineOnNow: Boolean) {
        val kwhPerPct = settings.batteryKwh / 100
        // The braking already worked out from the speed explains the rise first.
        val braked = min(pct.toDouble(), (trip.regenKwh - trip.regenAtSoc) / kwhPerPct)
        val rest = pct - braked
        val engineWorked = trip.fuelL > trip.fuelAtSoc + 1e-9 || trip.engineKm > trip.engineKmAtSoc + 1e-9
        val chargingMs = trip.engineMsSinceSoc + trip.brakeMsSinceSoc
        val engineShare = when {
            !engineWorked -> 0.0
            chargingMs > 0 -> trip.engineMsSinceSoc.toDouble() / chargingMs
            engineOnNow -> 1.0 // no flow mode to go by
            else -> 0.0
        }
        // What is left with the car moving is braking the speed didn't show (a descent); standing still, a plug the flow didn't show.
        val missed = if (trip.movedSinceSoc) rest * (1 - engineShare) else 0.0
        trip.socEnginePct += rest * engineShare
        trip.socRegenPct += braked + missed
        trip.regenKwh += missed * kwhPerPct
    }

    /** The charge now counts as [soc]: what happened since starts afresh. */
    private fun settle(trip: OpenTrip, soc: Int) {
        trip.lastSoc = soc
        trip.pendingSoc = null
        trip.movedSinceSoc = false
        trip.fuelAtSoc = trip.fuelL
        trip.engineKmAtSoc = trip.engineKm
        trip.regenAtSoc = trip.regenKwh
        trip.pluggedSinceSoc = false
        trip.brakeMsSinceSoc = 0
        trip.engineMsSinceSoc = 0
    }

    private fun park(trip: OpenTrip, r: TripReading) {
        if (trip.parkedSinceMs == null) {
            trip.parkedSinceMs = r.timeMs
            trip.commitSegment()
            trip.lastSpeedKmh = 0
        }
        lastSureSpeed = null
        lastBraking = false
        r.soc?.let { trip.socEnd = it }
        r.fuelPct?.let { trip.fuelPctEnd = it }
        if (r.engineOn != null || r.flow != null) trip.engineNow = engineRunning(r)
        // The engine can charge a parked car, and a plug a parked one.
        val dt = (r.timeMs - trip.lastSampleMs).coerceIn(0, MAX_GAP_MS)
        charge(trip, r, moving = false, dtMs = dt)
        trip.charge.onReading(r.fineSoc, trip.distanceKm, engineRunning(r), moving = false, watched = engineRunning(r), dtMs = dt)
    }

    private fun finish(trip: OpenTrip, endMs: Long): Trip? {
        carryRunKm = trip.lastRunKm
        carryParked = trip.parkedSinceMs != null
        trip.commitSegment()
        if (trip.distanceKm < MIN_TRIP_KM && trip.drivingMs < MIN_DRIVING_MS) return null
        return toTrip(trip, endMs)
    }

    /** Every item of the car's as just read ([sweepDiff]): kept with the trip being driven. An empty reading is no reading. */
    fun onSweep(all: Map<String, IntArray>) {
        open?.takeIf { it.parkedSinceMs == null }?.probes?.onSweep(all)
    }

    /** The recorded trips' electric rate, kept current by the recorder: it values the engine's charge on a trip with few km on the battery. */
    var electricAverage: Double? = null

    /** The open trip as it stands, for the card's live figures; changes nothing. */
    fun snapshot(nowMs: Long): Trip? = open?.let { toTrip(it, it.parkedSinceMs ?: nowMs) }

    private fun toTrip(trip: OpenTrip, endMs: Long): Trip {
        val km = trip.distanceKm
        val kwhPerPct = settings.batteryKwh / 100
        val measured = trip.socSeen
        val used = (trip.socOutPct - trip.socRegenPct - trip.socEnginePct) * kwhPerPct
        // Never less than the rises counted as braking's (a trip opened by an older version has only those).
        val regen = max(trip.regenKwh, trip.socRegenPct * kwhPerPct)
        val split = trip.charge
        val checks = if (measured) trip.probes.checks(used, if (split.complete) split.usedPct * kwhPerPct else null, regen, trip.drivingMs) else null
        val fine = checks?.energyBy == TripChecks.FINE
        // What the engine put in: the power going into the battery while it ran, and never less than what stayed there.
        val engine = max(checks?.carEngineKwh ?: 0.0, if (fine) split.enginePct * kwhPerPct else trip.socEnginePct * kwhPerPct)
        val shownUsed = checks?.fineKwh?.takeIf { fine } ?: used
        val shownRegen = checks?.carRegenKwh?.takeIf { checks.regenBy == TripChecks.CAR } ?: regen
        return Trip(
            id = trip.startMs,
            startMs = trip.startMs,
            endMs = max(endMs, trip.startMs),
            distanceKm = km,
            drivingMs = trip.drivingMs,
            maxSpeedKmh = trip.maxSpeedKmh,
            fuelL = if (trip.fuelSeen) trip.fuelL else null,
            energyKwh = if (measured) shownUsed else trip.energyKwhSoFar,
            energyEstimated = !measured,
            batteryOutKwh = if (measured) (shownUsed + shownRegen + engine).coerceAtLeast(0.0) else null,
            regenKwh = if (measured) shownRegen else null,
            checks = checks,
            engineChargeKwh = if (measured) engine else null,
            engineNetKwh = if (measured && trip.engineSeen) (if (fine) split.enginePct else trip.socEngineOnPct) * kwhPerPct else null,
            fineCharge = fine,
            standingKwh = if (fine) split.standingPct * kwhPerPct else null,
            standingEngineKwh = if (fine) split.standingEnginePct * kwhPerPct else null,
            evKm = if (fine) split.evKm else null,
            evKwh = if (fine) split.evPct * kwhPerPct else null,
            engineSwitches = if (split.complete && trip.engineSeen) split.switches else null,
            plugged = split.plugPct > 0,
            capacityKwh = settings.batteryKwh,
            capacityErr = if (measured) calibration.error else AVERAGE_ERROR,
            refKwhPer100 = electricAverage,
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
        /** A GPS speed older than this is not the car's speed now. */
        const val GPS_FRESH_MS = 5_000L
        /** Below this a GPS speed is a parked fix wandering, not driving. */
        const val GPS_STILL_KMH = 5
        /** A change of charge by one percent counts once it has held this long; [SOC_JUMP_PCT] or more at once counts at once. */
        const val SOC_SETTLE_MS = 20_000L
        const val SOC_JUMP_PCT = 2
        /** No engine burns this many litres between two polls, nor while the app was away for as long as a trip can stay open. */
        const val MAX_FUEL_STEP_L = 10.0
        /** With no charge to go by, a trip's energy is the car's 50 km average over its distance: off by about this share. */
        const val AVERAGE_ERROR = 0.2
    }
}

/** The J7 PHEV with a driver, in kg, and its road load: rolling drag in N and air drag in N per (m/s)². */
private const val CAR_KG = 1_900.0
private const val ROLLING_N = 200.0
private const val AIR_N = 0.5
/** The share of the braking energy that reaches the battery, and the most the battery takes, in kW. Estimates: not measured on the car. */
private const val REGEN_EFFICIENCY = 0.7
private const val REGEN_MAX_KW = 60.0

/**
 * The energy braking put back into the battery while the speed fell from [fromKmh] to [toKmh] over [ms],
 * in kWh: the kinetic energy the car lost, less what rolling and air drag took anyway, at
 * [REGEN_EFFICIENCY] and no faster than [REGEN_MAX_KW]. 0 when the car didn't slow down, or no more
 * than coasting would.
 */
// shortcut: a fixed weight and a level road (a descent's share comes from the rises in charge instead);
// take the weight from the settings and the slope from GPS altitude if the trip log shows this off.
internal fun brakingKwh(fromKmh: Int, toKmh: Int, ms: Long): Double {
    if (toKmh >= fromKmh || ms <= 0) return 0.0
    val v0 = fromKmh / 3.6
    val v1 = toKmh / 3.6
    val mean = (v0 + v1) / 2
    val seconds = ms / 1000.0
    val lost = CAR_KG / 2 * (v0 * v0 - v1 * v1)
    val drag = (ROLLING_N + AIR_N * mean * mean) * mean * seconds
    return ((lost - drag) * REGEN_EFFICIENCY).coerceIn(0.0, REGEN_MAX_KW * 1000 * seconds) / 3.6e6
}
