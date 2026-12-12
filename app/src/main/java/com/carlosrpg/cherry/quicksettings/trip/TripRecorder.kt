package com.carlosrpg.cherry.quicksettings.trip

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.util.Log
import com.carlosrpg.cherry.quicksettings.car.CarRepository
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

/** The trip being recorded, for the card's top row. */
data class LiveTrip(val startMs: Long, val distanceKm: Double, val parked: Boolean)

/**
 * Records trips on its own loop, whether or not the drawer is out: it polls the car every 2 s while
 * driving, every 15 s while a trip is parked and every 10 s otherwise. Only reads, never writes.
 *
 * Positions come from the passive provider: the car's own navigation and telematics services keep GPS
 * running every second, so listening costs nothing. A GPS request every 2 s while driving backs it up.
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

    private var listening = false
    private var lastPersistMs = 0L
    @Volatile private var geocodingStart = false

    private val listener = LocationListener { location -> scope.launch { onLocation(location) } }

    fun start() {
        scope.launch(Dispatchers.IO) {
            store.load()
            if (demo && store.trips.value.isEmpty()) demoTrips(System.currentTimeMillis()).forEach { store.save(it) }
            lock.withLock { tracker.open = store.loadOpen() }
            while (true) {
                val wait = runCatching { step() }.onFailure { Log.w(TAG, "trip step failed", it) }.getOrDefault(IDLE_MS)
                delay(wait)
            }
        }
    }

    /** One poll; returns how long to wait before the next. */
    private suspend fun step(): Long {
        val reading = car.readTrip(System.currentTimeMillis())
        val (finished, live) = lock.withLock {
            tracker.settings = store.settings.value
            val before = tracker.open
            val done = if (reading != null) tracker.onReading(reading) else tracker.tick(System.currentTimeMillis())
            val now = tracker.open
            // The finished trip is on disk before the open one is dropped: the head unit may go off any moment now.
            done?.let { store.save(it) }
            // Saved on every change of state, and every half minute while driving.
            if (now !== before || now?.parkedSinceMs != before?.parkedSinceMs || System.currentTimeMillis() - lastPersistMs > PERSIST_MS) {
                store.saveOpen(now)
                lastPersistMs = System.currentTimeMillis()
            }
            // Built under the lock: a location fix may be adding to the route meanwhile.
            done to now?.let { LiveTrip(it.startMs, it.distanceKm, it.parkedSinceMs != null) }
        }
        _live.value = live
        withContext(Dispatchers.Main) { listen(live != null && !live.parked) }
        finished?.let(::addEndPlace)
        return when {
            live == null -> IDLE_MS
            live.parked -> PARKED_MS
            else -> DRIVING_MS
        }
    }

    /** Looks up where a saved trip ended (network, may be slow or fail) and saves it again with the address. */
    private fun addEndPlace(trip: Trip) {
        val last = trip.path.lastOrNull() ?: return
        scope.launch(Dispatchers.IO) { placeOf(last)?.let { store.save(trip.copy(end = it)) } }
    }

    private suspend fun onLocation(location: Location) {
        val point = GeoPoint(location.latitude, location.longitude)
        val needsStart = lock.withLock {
            tracker.onLocation(point, if (location.hasAccuracy()) location.accuracy else null)
            tracker.open?.let { it.startPlace == null && it.path.isNotEmpty() } == true && !geocodingStart
        }
        if (needsStart) {
            geocodingStart = true
            scope.launch(Dispatchers.IO) {
                val first = lock.withLock { tracker.open?.path?.firstOrNull() }
                val place = first?.let(::placeOf)
                lock.withLock { if (place != null) tracker.open?.startPlace = place }
                // A failed lookup (no internet yet) is tried again with a fix a minute later.
                if (place == null) delay(GEOCODE_RETRY_MS)
                geocodingStart = false
            }
        }
    }

    @SuppressLint("MissingPermission") // checked in granted()
    private fun listen(on: Boolean) {
        if (on == listening) return
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        if (on) {
            if (!granted()) return
            runCatching { lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 0L, 0f, listener, Looper.getMainLooper()) }
            if (lm.allProviders.contains(LocationManager.GPS_PROVIDER)) {
                runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, GPS_INTERVAL_MS, 0f, listener, Looper.getMainLooper()) }
            }
        } else {
            runCatching { lm.removeUpdates(listener) }
        }
        listening = on
    }

    private fun granted() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Street and number for the list, the whole address for the detail; null offline or with no match. */
    @Suppress("DEPRECATION") // the callback form needs API 33; the car runs 30
    private fun placeOf(p: GeoPoint): Place? = runCatching {
        Geocoder(context, Locale.getDefault()).getFromLocation(p.lat, p.lon, 1)?.firstOrNull()?.let(::toPlace)
    }.getOrNull()

    private fun toPlace(a: Address): Place {
        val street = listOfNotNull(a.thoroughfare, a.subThoroughfare).joinToString(", ").ifBlank { null }
        val short = street ?: a.subLocality ?: a.locality ?: a.featureName ?: ""
        val full = a.getAddressLine(0) ?: short
        return Place(short, full)
    }

    /** Puts the made-up trips in the list, to see the card before a real drive. */
    fun addSamples() {
        scope.launch { demoTrips(System.currentTimeMillis()).forEach { store.save(it) } }
    }

    /** Takes every made-up trip out again; recorded ones stay. */
    fun removeSamples() {
        scope.launch { store.trips.value.filter { it.sample }.forEach { store.delete(it.id) } }
    }

    /** Removes a recorded trip for good (the card asks for a second tap first). */
    fun delete(id: Long) {
        scope.launch { store.delete(id) }
    }

    /** Ends the trip being recorded now, as if its parking time were up (the card's stop button). */
    fun endNow() {
        scope.launch(Dispatchers.IO) {
            val trip = lock.withLock {
                tracker.endNow().also { done ->
                    done?.let { store.save(it) }
                    store.saveOpen(null)
                }
            }
            _live.value = null
            withContext(Dispatchers.Main) { listen(false) }
            trip?.let(::addEndPlace)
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
    }
}
