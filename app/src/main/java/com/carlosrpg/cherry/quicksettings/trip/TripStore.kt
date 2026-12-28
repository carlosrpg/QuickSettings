package com.carlosrpg.cherry.quicksettings.trip

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Calendar

/**
 * Trips on disk: one JSON file per trip in `files/trips/`, the trip being recorded in `open.json` (so a
 * killed process resumes it), and the trip settings in preferences.
 *
 * The list in memory carries each route thinned to a thumbnail; [full] reads the whole one for the
 * detail view, so hundreds of trips don't sit in memory with every point.
 */
class TripStore(context: Context) {
    private val dir = File(context.filesDir, "trips").apply { mkdirs() }
    private val openFile = File(dir, OPEN_FILE)
    private val prefs = context.getSharedPreferences("trips", Context.MODE_PRIVATE)
    /** Outside the private folder on purpose: `adb shell cat /sdcard/Android/data/<package>/files/trip-log.txt` reads it. No places in it. */
    private val logFile: File? = context.getExternalFilesDir(null)?.let { File(it, LOG_FILE) }
    private val logTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)

    private val _trips = MutableStateFlow<List<Trip>>(emptyList())
    /** Newest first, routes thinned to [THUMB_POINTS]. */
    val trips: StateFlow<List<Trip>> = _trips.asStateFlow()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<TripSettings> = _settings.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        _trips.value = dir.listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { read(it)?.thumb() }
            .sortedByDescending { it.startMs }
    }

    suspend fun full(id: Long): Trip? = withContext(Dispatchers.IO) { read(fileOf(id)) }

    suspend fun save(trip: Trip) = withContext(Dispatchers.IO) {
        write(fileOf(trip.id), trip.toJson())
        _trips.update { list -> (listOf(trip.thumb()) + list.filter { it.id != trip.id }).sortedByDescending { it.startMs } }
    }

    suspend fun setPinned(id: Long, pinned: Boolean) = withContext(Dispatchers.IO) {
        val trip = read(fileOf(id)) ?: return@withContext
        save(trip.copy(pinned = pinned))
    }

    /** Deletes the unpinned trips that ended more than [TripSettings.keepMonths] before [nowMs]. */
    suspend fun prune(nowMs: Long) {
        val months = _settings.value.keepMonths
        if (months <= 0) return
        val cutoff = Calendar.getInstance().apply { timeInMillis = nowMs; add(Calendar.MONTH, -months) }.timeInMillis
        _trips.value.filter { !it.pinned && it.endMs < cutoff }.forEach { delete(it.id) }
    }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) {
        fileOf(id).delete()
        _trips.update { list -> list.filter { it.id != id } }
    }

    fun loadOpen(): OpenTrip? = runCatching { if (openFile.exists()) OpenTrip.fromJson(JSONObject(openFile.readText())) else null }
        .onFailure { Log.w(TAG, "open trip unreadable", it) }.getOrNull()

    fun saveOpen(trip: OpenTrip?) {
        if (trip == null) openFile.delete() else write(openFile, trip.toJson())
    }

    fun loadCalibration(): BatteryCalibration = runCatching { BatteryCalibration.fromJson(JSONObject(prefs.getString(KEY_CALIBRATION, null) ?: "{}")) }
        .getOrDefault(BatteryCalibration())

    /** Written only when it changed: it is asked to on every save of the open trip. */
    fun saveCalibration(calibration: BatteryCalibration) {
        val json = calibration.toJson().toString()
        if (json != prefs.getString(KEY_CALIBRATION, null)) prefs.edit().putString(KEY_CALIBRATION, json).apply()
    }

    fun loadTripBAnchor(): TripBAnchor? = runCatching {
        prefs.getString(KEY_TRIPB_ANCHOR, null)?.let { TripBAnchor.fromJson(JSONObject(it)) }
    }.onFailure { Log.w(TAG, "trip B anchor unreadable", it) }.getOrNull()

    fun saveTripBAnchor(anchor: TripBAnchor?) {
        val json = anchor?.toJson()?.toString()
        if (json == prefs.getString(KEY_TRIPB_ANCHOR, null)) return
        val edit = prefs.edit()
        if (json == null) edit.remove(KEY_TRIPB_ANCHOR) else edit.putString(KEY_TRIPB_ANCHOR, json)
        edit.apply()
    }

    /** From the card's settings and from the recorder (the capacity it learns): one at a time. */
    @Synchronized
    fun updateSettings(transform: (TripSettings) -> TripSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit()
            .putInt(KEY_END_AFTER, next.endAfterMinutes)
            .putString(KEY_FUEL_PRICE, next.fuelPrice?.toString())
            .putString(KEY_ENERGY_PRICE, next.energyPrice?.toString())
            .putString(KEY_TANK, next.tankL.toString())
            .putString(KEY_BATTERY, next.batteryKwh.toString())
            .putInt(KEY_KEEP_MONTHS, next.keepMonths)
            .putBoolean(KEY_USE_TRIPB, next.useTripB)
            .apply()
    }

    private fun loadSettings() = TripSettings(
        endAfterMinutes = prefs.getInt(KEY_END_AFTER, TripSettings.DEFAULT_END_AFTER),
        fuelPrice = prefs.getString(KEY_FUEL_PRICE, null)?.toDoubleOrNull(),
        energyPrice = prefs.getString(KEY_ENERGY_PRICE, null)?.toDoubleOrNull(),
        tankL = prefs.getString(KEY_TANK, null)?.toDoubleOrNull() ?: TripSettings.DEFAULT_TANK_L,
        batteryKwh = prefs.getString(KEY_BATTERY, null)?.toDoubleOrNull() ?: TripSettings.DEFAULT_BATTERY_KWH,
        keepMonths = prefs.getInt(KEY_KEEP_MONTHS, TripSettings.DEFAULT_KEEP_MONTHS),
        useTripB = prefs.getBoolean(KEY_USE_TRIPB, false),
    )

    /** One line in the trip log, timestamped; the oldest half goes once it passes [LOG_MAX_BYTES]. */
    @Synchronized
    fun log(line: String) {
        Log.i(TAG, line)
        val file = logFile ?: return
        runCatching {
            if (file.length() > LOG_MAX_BYTES) {
                val keep = file.readLines().let { it.drop(it.size / 2) }
                file.writeText(keep.joinToString("\n", postfix = "\n"))
            }
            file.appendText("${logTime.format(Date())} $line\n")
        }
    }

    private fun fileOf(id: Long) = File(dir, "$PREFIX$id.json")

    private fun read(file: File): Trip? = runCatching { Trip.fromJson(JSONObject(file.readText())) }
        .onFailure { if (file.exists()) Log.w(TAG, "trip ${file.name} unreadable", it) }.getOrNull()

    /** Written to a side file, then renamed: a crash mid-write leaves the old file whole. */
    private fun write(file: File, json: JSONObject) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.toString())
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    companion object {
        private const val TAG = "QsTrips"
        private const val PREFIX = "trip-"
        private const val OPEN_FILE = "open.json"
        private const val LOG_FILE = "trip-log.txt"
        private const val LOG_MAX_BYTES = 128 * 1024L
        private const val KEY_END_AFTER = "end_after_minutes"
        private const val KEY_FUEL_PRICE = "fuel_price"
        private const val KEY_ENERGY_PRICE = "energy_price"
        private const val KEY_TANK = "tank_l"
        private const val KEY_BATTERY = "battery_kwh"
        private const val KEY_KEEP_MONTHS = "keep_months"
        private const val KEY_CALIBRATION = "calibration"
        private const val KEY_USE_TRIPB = "use_trip_b"
        private const val KEY_TRIPB_ANCHOR = "trip_b_anchor"
    }
}

/** The trip with its route thinned to a thumbnail, as the list and the phones carry it. */
fun Trip.thumb() = copy(path = simplifyTo(path, THUMB_POINTS))

private const val THUMB_POINTS = 60
