package com.carlosrpg.cherry.quicksettings.weather

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import android.util.Log
import com.carlosrpg.cherry.quicksettings.BuildConfig
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

enum class WeatherKind { CLEAR, PARTLY_CLOUDY, CLOUDY, FOG, DRIZZLE, RAIN, SNOW, THUNDER }

/** WMO weather interpretation code, as Open-Meteo reports it. */
fun weatherKind(code: Int): WeatherKind = when (code) {
    0, 1 -> WeatherKind.CLEAR
    2 -> WeatherKind.PARTLY_CLOUDY
    45, 48 -> WeatherKind.FOG
    in 51..57 -> WeatherKind.DRIZZLE
    in 61..67, in 80..82 -> WeatherKind.RAIN
    in 71..77, 85, 86 -> WeatherKind.SNOW
    in 95..99 -> WeatherKind.THUNDER
    else -> WeatherKind.CLOUDY
}

data class DayForecast(val date: LocalDate, val kind: WeatherKind, val maxC: Int, val minC: Int)

data class Forecast(
    val tempC: Int,
    val kind: WeatherKind,
    val isDay: Boolean,
    val days: List<DayForecast>,
    /** [SystemClock.elapsedRealtime] when it was fetched. */
    val fetchedAt: Long,
    /** The town or city, when the device can name it. */
    val place: String? = null,
)

enum class WeatherProblem { NO_PERMISSION, NO_LOCATION, UNAVAILABLE }

/** The last forecast, kept through later failures; [problem] only matters while there is none. */
data class WeatherState(val forecast: Forecast? = null, val problem: WeatherProblem? = null)

/** Parses an Open-Meteo `/v1/forecast` reply with current and daily weather. */
fun parseForecast(json: String, fetchedAt: Long): Forecast {
    val root = JSONObject(json)
    val current = root.getJSONObject("current")
    val daily = root.getJSONObject("daily")
    val dates = daily.getJSONArray("time")
    val codes = daily.getJSONArray("weather_code")
    val max = daily.getJSONArray("temperature_2m_max")
    val min = daily.getJSONArray("temperature_2m_min")
    val days = (0 until dates.length()).map { i ->
        DayForecast(
            LocalDate.parse(dates.getString(i)), weatherKind(codes.getInt(i)),
            max.getDouble(i).roundToInt(), min.getDouble(i).roundToInt(),
        )
    }
    return Forecast(
        current.getDouble("temperature_2m").roundToInt(), weatherKind(current.getInt("weather_code")),
        current.getInt("is_day") == 1, days, fetchedAt,
    )
}

/**
 * Current weather and the week ahead for where the car is, from Open-Meteo (free, no key). Only
 * the rounded coordinates leave the car. Fetched when the widget shows, at most every
 * [MAX_AGE_MS]; a failed try is retried on its own, sooner at first ([retryDelayMs]).
 */
class WeatherRepository(private val context: Context, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(WeatherState())
    val state: StateFlow<WeatherState> = _state.asStateFlow()
    private var job: Job? = null
    private val prefs = context.getSharedPreferences("weather", Context.MODE_PRIVATE)

    /** Fetches unless a forecast is fresh; [force] (the card's refresh button) fetches anyway. */
    fun refresh(force: Boolean = false) {
        val last = _state.value.forecast
        if (job?.isActive == true) {
            if (!force) return
            job?.cancel()
        }
        if (!force && last != null && SystemClock.elapsedRealtime() - last.fetchedAt < MAX_AGE_MS) return
        job = scope.launch {
            var attempt = 0
            // Until one works: the car may boot with no fix and no network, and both come later.
            while (true) {
                val problem = tryOnce() ?: return@launch
                _state.value = _state.value.copy(problem = problem)
                // Nothing to retry without a grant: the card's next showing (or its button) tries again.
                if (problem == WeatherProblem.NO_PERMISSION) return@launch
                Log.i(TAG, "weather try ${attempt + 1} failed: $problem")
                delay(retryDelayMs(attempt++))
            }
        }
    }

    /** One fetch; null when it worked, else what went wrong. */
    private suspend fun tryOnce(): WeatherProblem? {
        // Either grant will do: the forecast needs the town, not the street.
        val granted = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            .any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        val where = (if (granted) location()?.let { it.latitude to it.longitude } else null)
            ?.also(::remember)
            // No fix yet (or no grant): where the car last was, so a cold start still shows the weather.
            ?: remembered()
            // The emulator usually has no fix; a fixed city keeps the widget testable there.
            ?: if (BuildConfig.USE_MOCK) -23.55 to -46.63 else null
            ?: return if (granted) WeatherProblem.NO_LOCATION else WeatherProblem.NO_PERMISSION
        val forecast = withContext(Dispatchers.IO) {
            runCatching { fetch(where.first, where.second) }.onFailure { Log.w(TAG, "Forecast failed", it) }
                .getOrNull()?.copy(place = placeName(where.first, where.second))
        } ?: return WeatherProblem.UNAVAILABLE
        _state.value = WeatherState(forecast)
        return null
    }

    private fun remember(where: Pair<Double, Double>) {
        prefs.edit().putFloat(KEY_LAT, where.first.toFloat()).putFloat(KEY_LON, where.second.toFloat()).apply()
    }

    private fun remembered(): Pair<Double, Double>? =
        if (prefs.contains(KEY_LAT)) prefs.getFloat(KEY_LAT, 0f).toDouble() to prefs.getFloat(KEY_LON, 0f).toDouble() else null

    /** Where the car is: the newest fix any app got, else a fresh one; null without the location grant or a fix. */
    suspend fun position(): Location? {
        val granted = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            .any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        return if (granted) location() else null
    }

    /** The town at a position, from the platform's reverse geocoder; null where it has no backend. */
    suspend fun townAt(lat: Double, lon: Double): String? = withContext(Dispatchers.IO) { placeName(lat, lon) }

    // The caller checks for a location grant first.
    @SuppressLint("MissingPermission")
    private suspend fun location(): Location? {
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        // The passive provider too: it holds whatever fix another app (the car's own nav) got.
        val providers = runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
        providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }?.let { return it }
        val live = providers.filter { it != LocationManager.PASSIVE_PROVIDER }
        val provider = live.firstOrNull { it == LocationManager.GPS_PROVIDER } ?: live.firstOrNull() ?: return null
        return withTimeoutOrNull(LOCATION_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                runCatching { lm.getCurrentLocation(provider, signal, context.mainExecutor) { if (cont.isActive) cont.resume(it) } }
                    .onFailure { if (cont.isActive) cont.resume(null) }
            }
        }
    }

    /** The platform's reverse geocoder, on the device; null where it has no backend. */
    @Suppress("DEPRECATION") // the callback form is API 33+; this runs on the IO dispatcher
    private fun placeName(lat: Double, lon: Double): String? = runCatching {
        if (!Geocoder.isPresent()) return null
        Geocoder(context).getFromLocation(lat, lon, 1)?.firstOrNull()?.let { it.locality ?: it.subAdminArea ?: it.adminArea }
    }.getOrNull()

    private fun fetch(lat: Double, lon: Double): Forecast {
        val url = URL(
            String.format(
                Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f" +
                    "&current=temperature_2m,weather_code,is_day" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=7",
                lat, lon,
            )
        )
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = READ_TIMEOUT_MS
        val body = try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
        return parseForecast(body, SystemClock.elapsedRealtime())
    }

    companion object {
        private const val MAX_AGE_MS = 30 * 60_000L
        private const val KEY_LAT = "lat"
        private const val KEY_LON = "lon"
        private const val LOCATION_TIMEOUT_MS = 15_000L
        private const val TIMEOUT_MS = 10_000
        // Open-Meteo sometimes takes 15 s to answer; the connection itself is quick.
        private const val READ_TIMEOUT_MS = 30_000
        private const val TAG = "QsWeather"
    }
}

/** Wait before retry number [attempt] + 1: 15 s, 30 s, 1 min, 2 min, then every 5 min. */
internal fun retryDelayMs(attempt: Int): Long = minOf(15_000L shl attempt.coerceAtMost(5), 5 * 60_000L)
