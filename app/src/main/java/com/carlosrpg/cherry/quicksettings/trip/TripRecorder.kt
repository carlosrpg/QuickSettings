package com.carlosrpg.cherry.quicksettings.trip

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.util.Log
import com.carlosrpg.cherry.quicksettings.car.CarRepository
import com.carlosrpg.cherry.quicksettings.notifications.Notices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/** The trip being recorded, for the card's top row: consumption so far per 100 km, null until known. */
data class LiveTrip(
    val startMs: Long,
    val distanceKm: Double,
    val parked: Boolean,
    val energyPer100: Double? = null,
    val fuelPer100: Double? = null,
    val energyEstimated: Boolean = true,
    /** The whole trip as it stands, as it would be saved now. */
    val snapshot: Trip? = null,
)

/**
 * Records trips on its own loop, whether or not the drawer is out: it polls the car every 2 s while
 * driving, every 15 s while a trip is parked and every 10 s otherwise. Only reads, except clearing
 * the car's Trip B when a new trip opens while the driver's "Use Trip B" setting is on.
 *
 * Positions come from the passive provider: the car's own navigation and telematics services keep GPS
 * running every second, so listening costs nothing, and it stays on: its speed stands in for the car's
 * speed item ([GpsSpeed]). A GPS request every 2 s while driving backs it up.
 *
 * Every change of state goes to `trip-log.txt` in the app's external files folder (readable over adb),
 * so a trip that went missing can be traced afterwards.
 */
class TripRecorder(
    private val context: Context,
    private val car: CarRepository,
    val store: TripStore,
    private val scope: CoroutineScope,
    /** Emulator builds: an empty list gets a made-up trip, so the card has something to show. */
    private val demo: Boolean = false,
) {
    private val tracker = TripTracker(store.settings.value)
    private val lock = Mutex()
    private val _live = MutableStateFlow<LiveTrip?>(null)
    val live: StateFlow<LiveTrip?> = _live.asStateFlow()
    private val _ignition = MutableStateFlow<Boolean?>(null)
    /** Whether the car is on, as last read; null until it could be read. */
    val ignition: StateFlow<Boolean?> = _ignition.asStateFlow()

    private var listening = false
    private var passive = false
    private var lastPowerRaw: Int? = null
    /** Trip B of the current trip: anchored at its start after the clear, kept in memory and in prefs. */
    private var tripBAnchor: TripBAnchor? = null
    /** Trip waiting for the car to apply our Trip B clear, and the km Trip B showed before the clear. */
    private var tripBClearStartMs: Long? = null
    private var tripBClearFromKm: Double? = null
    private var tripBClearSentMs: Long = 0L
    /** The trip Trip B is still to be cleared for: the car may not have its counters up yet when the trip opens. */
    private var tripBToClear: Long? = null
    private val places = PlaceLookup(context)
    private var lastPersistMs = 0L
    /** When every item of the car's was last read for the trip being driven ([TripTracker.onSweep]). */
    private var lastSweepMs = 0L
    @Volatile private var geocodingStart = false

    private val listener = LocationListener { location -> scope.launch { onLocation(location) } }
    /** A listener of its own: stopping the GPS request must not stop the passive one. */
    private val passiveListener = LocationListener { location -> scope.launch { onLocation(location) } }

    fun start() {
        scope.launch(Dispatchers.IO) {
            store.load()
            if (demo && store.trips.value.isEmpty()) demoTrips(System.currentTimeMillis()).forEach { store.save(it) }
            lock.withLock {
                tracker.open = store.loadOpen()
                tracker.calibration = store.loadCalibration()
                val open = tracker.open
                tripBAnchor = if (store.settings.value.useTripB && open != null) {
                    // Not one an older version kept: it doesn't say what the engine had charged by then.
                    store.loadTripBAnchor()?.takeIf { it.startMs == open.startMs && open.charge.complete }
                } else null
                if (tripBAnchor == null) store.saveTripBAnchor(null)
            }
            store.log(
                "start: ${tracker.open?.let { "resumed trip from ${it.startMs}${if (it.parkedSinceMs != null) ", parked" else ""}" } ?: "no open trip"}" +
                    (tripBAnchor?.let { "; tripB anchor ${it.startMs} km ${one(it.lastKm)} avg ${one(it.lastKwhPer100)}" } ?: ""),
            )
            scope.launch(Dispatchers.IO) { addMissingPlaces() }
            store.prune(System.currentTimeMillis())
            while (true) {
                val wait = runCatching { step() }.onFailure { Log.w(TAG, "trip step failed", it) }.getOrDefault(IDLE_MS)
                delay(wait)
            }
        }
    }

    /** One poll; returns how long to wait before the next. */
    private suspend fun step(): Long {
        val settings = store.settings.value
        val reading = car.readTrip(System.currentTimeMillis(), settings.useTripB)
        var sweepDue = false
        var clearFor: Long? = null
        if (reading != null) {
            // The item can read "off" on the move: a car that moves is on.
            val on = if ((GpsSpeed.atLeast(reading.speedKmh) ?: 0) > 0) true else reading.ignitionOn
            if (on != null) _ignition.value = on
            scope.launch { Notices.ignition(on, reading.timeMs) }
        }
        if (reading != null && reading.powerModeRaw != lastPowerRaw) {
            store.log("power mode ${lastPowerRaw ?: "-"} -> ${reading.powerModeRaw ?: "-"} (speed ${reading.speedKmh ?: "-"}, gps ${GpsSpeed.fresh() ?: "-"}, odo ${reading.odometerKm ?: "-"}, soc ${reading.soc ?: "-"})")
            lastPowerRaw = reading.powerModeRaw
        }
        val (finished, live) = lock.withLock {
            tracker.settings = settings
            tracker.electricAverage = electricAverage(store.trips.value, settings.batteryKwh)
            val before = tracker.open
            val parkedBefore = before?.parkedSinceMs
            val nowMs = reading?.timeMs ?: System.currentTimeMillis()
            if (!settings.useTripB) {
                tripBToClear = null
                if (tripBAnchor != null || tripBClearStartMs != null) {
                    tripBAnchor = null
                    tripBClearStartMs = null
                    tripBClearFromKm = null
                    store.saveTripBAnchor(null)
                    store.log("tripB: off")
                }
            } else if (reading != null) {
                if (tripBClearStartMs != null) {
                    val pending = tripBClearStartMs!!
                    val km = reading.tripBKm
                    if (confirmTripBClear(km, tripBClearFromKm)) {
                        val anchor = TripBAnchor(pending, km!!, null) // the average may still be the one before the clear: the next readings bring it
                        tripBAnchor = anchor
                        tripBClearStartMs = null
                        tripBClearFromKm = null
                        store.saveTripBAnchor(anchor)
                        store.log("tripB: cleared for trip $pending, now ${totals(reading)}")
                    } else if (nowMs - tripBClearSentMs > TRIPB_CLEAR_TIMEOUT_MS) {
                        tripBClearStartMs = null
                        tripBClearFromKm = null
                        store.log("tripB: clear not confirmed; this trip keeps its own energy")
                    }
                } else {
                    val anchor = tripBAnchor
                    if (anchor != null && before != null && anchor.startMs == before.startMs) {
                        when (val change = observeTripB(anchor, nowMs, reading.tripBKm, reading.tripBKwhPer100, before.engineNow == true, reading.tripBFuelPer100)) {
                            is TripBChange.Updated -> tripBAnchor = change.anchor
                            is TripBChange.Reset -> {
                                tripBAnchor = change.anchor
                                store.log("tripB: reset outside the app; this trip keeps its own energy")
                            }
                            TripBChange.None -> Unit
                        }
                    }
                }
            }
            val doneRaw = if (reading != null) tracker.onReading(reading) else tracker.tick(System.currentTimeMillis())
            val done = doneRaw?.let { if (settings.useTripB) calibrateTrip(it) else it }
            val now = tracker.open
            // The finished trip is on disk before the open one is dropped: the head unit may go off any moment now.
            done?.let { store.save(it) }
            if (done != null) {
                // The split beside what it can be checked against: the car's last-50-km average × distance, and the rises in charge counted as braking's.
                fun n(v: Double?) = v?.let { "%.2f".format(Locale.ROOT, it) } ?: "-"
                store.log(
                    "trip ${done.startMs} saved: ${"%.1f".format(Locale.ROOT, done.distanceKm)} km, driving ${done.drivingMs / 60_000} min, soc ${done.socStart}->${done.socEnd}; " +
                        "kWh used ${n(done.energyKwh)} (car's 50 km average × km ${n(before?.energyKwhSoFar)}), delivered ${n(done.batteryOutKwh)}, " +
                        "braking ${n(done.regenKwh)} (${n(before?.socRegenPct)} % seen as rises), engine ${n(done.engineChargeKwh)}",
                )
                val km = done.fuelKmEstimate()
                store.log("  energy ${n(done.energyKwh)} ±${n(done.energyErrorKwh)} by ${if (done.energyByTripB) BY_TRIP_B else done.energyByCharge()?.by}, standing ${n(done.standingKwh)}, engine net ${n(done.engineNetKwh)}; fuel ${n(done.fuelL)} L for ${n(km.value)} ±${n(km.error)} km by ${km.by}")
                done.checks?.let { c ->
                    store.log("  used by ${c.energyBy}: whole ${n(c.wholeKwh)}, fine ${n(c.fineKwh)} (${c.fine}); braking by ${c.regenBy}: speed ${n(c.speedRegenKwh)}, car ${n(c.carRegenKwh)} (${c.recovery}); engine by car ${n(c.carEngineKwh)}")
                    c.changed?.let { store.log("  items that moved: $it") }
                }
            }
            if (before != null && now !== before && done == null) store.log("trip ${before.startMs} ended, too short to keep")
            if (now != null && now !== before) store.log("trip ${now.startMs} opened (soc ${now.socStart ?: "-"}, odo ${now.odoStart ?: "-"})")
            if (settings.useTripB && now != null && now !== before) {
                tripBAnchor = null
                store.saveTripBAnchor(null)
                tripBClearStartMs = null
                tripBClearFromKm = null
                tripBToClear = now.startMs
            }
            if (now != null && reading != null && tripBToClear == now.startMs) {
                val baseline = reading.tripBKm?.takeIf { it.isFinite() }
                if (baseline != null) {
                    tripBToClear = null
                    tripBClearStartMs = now.startMs
                    tripBClearFromKm = baseline
                    tripBClearSentMs = reading.timeMs
                    store.saveOpen(now)
                    lastPersistMs = System.currentTimeMillis()
                    clearFor = now.startMs
                    store.log("tripB: clearing for trip ${now.startMs} (was ${totals(reading)})") // the car may clear its fuel and plug totals with it: what they were stays here
                } else if (now.distanceKm > TRIPB_LATE_KM) {
                    tripBToClear = null
                    store.log("tripB: not cleared for trip ${now.startMs} (Trip B unavailable)")
                }
            } else if (settings.useTripB && now == null) {
                if (tripBClearStartMs != null) {
                    store.log("tripB: trip ended before the clear was confirmed; it keeps its own energy")
                    tripBClearStartMs = null
                    tripBClearFromKm = null
                }
                tripBAnchor = null
            }
            if (now != null && now === before && (now.parkedSinceMs == null) != (parkedBefore == null)) {
                store.log("trip ${now.startMs} ${if (now.parkedSinceMs != null) "parked" else "driving again"}")
            }
            tracker.calibrated?.let { block ->
                tracker.calibrated = null
                val was = store.settings.value.batteryKwh
                val outcome = when {
                    block.kwh != null -> "battery $was -> ${block.kwh} kWh"
                    block.measured != null -> "%.1f kWh, waiting for the next block to agree".format(Locale.ROOT, block.measured)
                    else -> "not used"
                }
                store.log("capacity check: ${BatteryCalibration.BLOCK_KM} km on the battery took ${one(block.pct)} %, car's average ${block.average ?: "-"} kWh/100km: $outcome")
                block.kwh?.let { kwh -> store.updateSettings { it.copy(batteryKwh = kwh) } }
                // At once, with the setting: a restart before the next save must not count this block again.
                store.saveCalibration(tracker.calibration)
            }
            // Every item of the car's once the trip is under way, then every few minutes: after this poll's own work, so it delays nothing.
            sweepDue = now != null && now.parkedSinceMs == null && (now.probes.sweepFirst.isEmpty() || System.currentTimeMillis() - lastSweepMs > SWEEP_MS)
            // Saved on every change of state, and every half minute while driving.
            if (now !== before || now?.parkedSinceMs != before?.parkedSinceMs || System.currentTimeMillis() - lastPersistMs > PERSIST_MS) {
                store.saveOpen(now)
                store.saveCalibration(tracker.calibration)
                store.saveTripBAnchor(tripBAnchor)
                lastPersistMs = System.currentTimeMillis()
            }
            // Built under the lock: a location fix may be adding to the route meanwhile.
            done to now?.let { open ->
                val raw = tracker.snapshot(System.currentTimeMillis())
                val so = if (raw != null && settings.useTripB) raw.withTripB(tripBAnchor) else raw
                LiveTrip(open.startMs, open.distanceKm, open.parkedSinceMs != null, so?.energyPer100, so?.fuelPer100, so?.energyEstimated ?: true, so)
            }
        }
        val clearing = clearFor
        if (clearing != null) {
            val attempted = car.clearTripB()
            lock.withLock {
                if (tripBClearStartMs == clearing) {
                    if (attempted) {
                        tripBClearSentMs = System.currentTimeMillis()
                        store.log("tripB: clear for trip $clearing sent")
                    } else {
                        tripBClearStartMs = null
                        tripBClearFromKm = null
                        store.log("tripB: clear for trip $clearing failed")
                    }
                }
            }
        }
        // A finished trip is a fine moment to drop the old ones: at most a few times a day.
        if (finished != null) store.prune(System.currentTimeMillis())
        _live.value = live
        withContext(Dispatchers.Main) {
            listenPassive()
            listen(live != null && !live.parked)
        }
        finished?.let(::addEndPlace)
        if (sweepDue) {
            val all = car.sweep()
            if (all.isNotEmpty()) {
                lastSweepMs = System.currentTimeMillis()
                lock.withLock {
                    tracker.onSweep(all)
                    store.saveOpen(tracker.open)
                    store.saveTripBAnchor(tripBAnchor)
                }
            }
        }
        return when {
            live == null -> IDLE_MS
            live.parked -> PARKED_MS
            else -> DRIVING_MS
        }
    }

    /** Looks up where a saved trip ended (network, may be slow or fail) and saves it again with the address. */
    private fun addEndPlace(trip: Trip) {
        val last = trip.path.lastOrNull() ?: return
        scope.launch(Dispatchers.IO) { places.placeOf(last)?.let { store.save(trip.copy(end = it)) } }
    }

    /** Recorded trips saved without an address (no geocoder then, or offline): looked up once per start. */
    private suspend fun addMissingPlaces() {
        store.trips.value.filter { !it.sample && it.path.isNotEmpty() && (it.start == null || it.end == null) }.forEach { listed ->
            val trip = store.full(listed.id) ?: return@forEach
            val from = trip.start ?: trip.path.firstOrNull()?.let { places.placeOf(it) }
            val to = trip.end ?: trip.path.lastOrNull()?.let { places.placeOf(it) }
            if (from != trip.start || to != trip.end) store.save(trip.copy(start = from, end = to))
        }
    }

    private suspend fun onLocation(location: Location) {
        val point = GeoPoint(location.latitude, location.longitude)
        val accuracy = if (location.hasAccuracy()) location.accuracy else null
        val speed = if (location.hasSpeed() && (accuracy ?: 0f) <= TripTracker.MAX_ACCURACY_M) (location.speed * 3.6f).roundToInt() else null
        speed?.let { GpsSpeed.update(it) }
        val needsStart = lock.withLock {
            tracker.onLocation(point, accuracy, speed, System.currentTimeMillis())
            tracker.open?.let { it.startPlace == null && it.path.isNotEmpty() } == true && !geocodingStart
        }
        if (needsStart) {
            geocodingStart = true
            scope.launch(Dispatchers.IO) {
                val first = lock.withLock { tracker.open?.path?.firstOrNull() }
                val place = first?.let { places.placeOf(it) }
                lock.withLock { if (place != null) tracker.open?.startPlace = place }
                // A failed lookup (no internet yet) is tried again with a fix a minute later.
                if (place == null) delay(GEOCODE_RETRY_MS)
                geocodingStart = false
            }
        }
    }

    /** The passive provider, always on once location is granted: fixes others asked for, at no cost. */
    @SuppressLint("MissingPermission") // checked in granted()
    private fun listenPassive() {
        if (passive || !granted()) return
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        passive = runCatching { lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 0L, 0f, passiveListener, Looper.getMainLooper()) }.isSuccess
    }

    /** The GPS itself, only while driving. */
    @SuppressLint("MissingPermission") // checked in granted()
    private fun listen(on: Boolean) {
        if (on == listening) return
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        if (on) {
            if (!granted()) return
            if (lm.allProviders.contains(LocationManager.GPS_PROVIDER)) {
                runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, GPS_INTERVAL_MS, 0f, listener, Looper.getMainLooper()) }
            }
        } else {
            runCatching { lm.removeUpdates(listener) }
        }
        listening = on
    }

    private fun granted() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Puts the made-up trips in the list, to see the card before a real drive. */
    fun addSamples() {
        scope.launch { demoTrips(System.currentTimeMillis()).forEach { store.save(it) } }
    }

    /** Takes every made-up trip out again; recorded ones stay. */
    fun removeSamples() {
        scope.launch { store.trips.value.filter { it.sample }.forEach { store.delete(it.id) } }
    }

    fun setPinned(id: Long, pinned: Boolean) {
        scope.launch { store.setPinned(id, pinned) }
    }

    /** Applies a new [TripSettings.keepMonths] at once. */
    fun prune() {
        scope.launch { store.prune(System.currentTimeMillis()) }
    }

    /** Removes a recorded trip for good (the card asks for a second tap first). */
    fun delete(id: Long) {
        scope.launch { store.delete(id) }
    }

    /** Ends the trip being recorded now, as if its parking time were up (the stop button in the settings). */
    fun endNow() {
        scope.launch(Dispatchers.IO) {
            val trip = lock.withLock {
                val endedStart = tracker.open?.startMs
                val done = tracker.endNow()
                val saved = done?.let { if (store.settings.value.useTripB) calibrateTrip(it) else it }
                saved?.let { store.save(it) }
                if (endedStart != null && tripBClearStartMs == endedStart) {
                    tripBClearStartMs = null
                    tripBClearFromKm = null
                }
                tripBAnchor = null
                store.log("trip ended by hand${saved?.let { ": ${it.startMs}" } ?: " (too short, dropped)"}")
                store.saveOpen(null)
                store.saveTripBAnchor(null)
                saved
            }
            _live.value = null
            withContext(Dispatchers.Main) { listen(false) }
            trip?.let(::addEndPlace)
        }
    }

    /** Weighs this trip's cleared Trip B average against the charge ([withTripB]); logs why it was not the one used. */
    private fun calibrateTrip(done: Trip): Trip {
        val adjusted = done.withTripB(tripBAnchor)
        if (!adjusted.energyByTripB) {
            val why = adjusted.tripBNote ?: when {
                tripBClearStartMs == done.startMs -> "waiting for the clear"
                tripBAnchor == null -> "not cleared for this trip"
                else -> "reset during the trip"
            }
            store.log("tripB: not used ($why); km ${one(adjusted.tripBKm)} of ${one(done.distanceKm)}, avg ${one(adjusted.tripBKwhPer100)}")
            learnCapacity(adjusted)
            return adjusted.copy(tripBNote = why)
        }
        store.log(
            "tripB: used ${one(tripBAnchor?.lastKwhPer100)} kWh/100km over ${one(done.distanceKm)} km; " +
                "energy ${one(done.energyKwh)} -> ${one(adjusted.energyKwh)} kWh",
        )
        learnCapacity(adjusted)
        return adjusted
    }

    /** A trip on the battery alone that Trip B counted corrects the capacity every other figure is worked out with ([capacityLesson]). */
    private fun learnCapacity(trip: Trip) {
        val (kwh, pct) = trip.capacityLesson() ?: return
        val was = tracker.settings.batteryKwh
        val learnt = tracker.calibration.onTripB(kwh, pct, was)
        store.saveCalibration(tracker.calibration)
        if (learnt == null || learnt == was) return
        store.updateSettings { it.copy(batteryKwh = learnt) }
        store.log("tripB: battery $was -> $learnt kWh")
    }

    /** The capacity set by hand: what had been learnt, and how sure it was, no longer stands. */
    fun setCapacity(kwh: Double) {
        store.updateSettings { it.copy(batteryKwh = kwh) }
        scope.launch {
            lock.withLock {
                tracker.calibration = BatteryCalibration()
                store.saveCalibration(tracker.calibration)
            }
        }
    }

    companion object {
        private const val TAG = "QsTrips"
        const val DRIVING_MS = 2_000L
        const val PARKED_MS = 15_000L
        const val IDLE_MS = 10_000L
        private const val PERSIST_MS = 30_000L
        private const val GPS_INTERVAL_MS = 2_000L
        private const val GEOCODE_RETRY_MS = 60_000L
        private const val SWEEP_MS = 5 * 60_000L
        private const val TRIPB_CLEAR_TIMEOUT_MS = 20_000L
        /** Past this Trip B would miss too much of the trip to be worth clearing. */
        private const val TRIPB_LATE_KM = 1.0
    }
}

/** The car's counters since its last clear, raw, as the energy page's "after the reset" shows them. */
private fun totals(r: TripReading) =
    "km ${one(r.tripBKm)} avg ${one(r.tripBKwhPer100)} " + listOf(Probe.FUEL_USED, Probe.PLUG_ENERGY, Probe.FUEL_AVERAGE).joinToString(" ") { "${it.name}=${r.probes[it]?.joinToString(".") ?: "-"}" }

private fun one(v: Double?) = v?.let { "%.1f".format(Locale.ROOT, it) } ?: "-"
