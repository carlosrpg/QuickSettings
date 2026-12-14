package com.carlosrpg.cherry.quicksettings.trip

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.SystemClock
import android.util.Log
import com.carlosrpg.cherry.quicksettings.BuildConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Street addresses for a trip's ends. Android's geocoder when the system has one; the J7 has none (no
 * geocode provider service at all), so then OpenStreetMap's Nominatim, the same project the map tiles
 * come from. Nominatim asks for at most one request a second from a named client: lookups queue here.
 */
class PlaceLookup(private val context: Context) {
    private val queue = Mutex()
    private var lastRequest = 0L

    /** Street and number for the list, the whole address for the detail; null offline or with no match. */
    suspend fun placeOf(p: GeoPoint): Place? = system(p) ?: nominatim(p)

    @Suppress("DEPRECATION") // the callback form needs API 33; the car runs 30
    private fun system(p: GeoPoint): Place? {
        if (!Geocoder.isPresent()) return null
        return runCatching { Geocoder(context, Locale.getDefault()).getFromLocation(p.lat, p.lon, 1)?.firstOrNull()?.let(::toPlace) }.getOrNull()
    }

    private fun toPlace(a: Address): Place {
        val street = listOfNotNull(a.thoroughfare, a.subThoroughfare).joinToString(", ").ifBlank { null }
        val short = street ?: a.subLocality ?: a.locality ?: a.featureName ?: ""
        return Place(short, a.getAddressLine(0) ?: short)
    }

    private suspend fun nominatim(p: GeoPoint): Place? = queue.withLock {
        val wait = lastRequest + MIN_INTERVAL_MS - SystemClock.elapsedRealtime()
        if (wait > 0) delay(wait)
        lastRequest = SystemClock.elapsedRealtime()
        runCatching {
            val url = URL(String.format(Locale.ROOT, "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&addressdetails=1&lat=%.5f&lon=%.5f", p.lat, p.lon))
            (url.openConnection() as HttpURLConnection).run {
                connectTimeout = 5_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", "QuickSettings/${BuildConfig.VERSION_NAME} (Android Automotive trip log)")
                setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag())
                try {
                    if (responseCode == 200) parseNominatim(JSONObject(inputStream.bufferedReader().readText())) else null
                } finally {
                    disconnect()
                }
            }
        }.onFailure { Log.d(TAG, "place lookup: ${it.message}") }.getOrNull()
    }

    companion object {
        private const val TAG = "QsTrips"
        private const val MIN_INTERVAL_MS = 1_100L

        /** A Nominatim reverse answer as a [Place]: road and number, else the neighbourhood or town. */
        internal fun parseNominatim(o: JSONObject): Place? {
            if (o.has("error")) return null
            val a = o.optJSONObject("address") ?: JSONObject()
            fun get(vararg keys: String) = keys.firstNotNullOfOrNull { k -> a.optString(k).takeIf { it.isNotBlank() } }
            val street = get("road", "pedestrian", "footway", "path")?.let { road -> listOfNotNull(road, get("house_number")).joinToString(", ") }
            val short = street ?: get("suburb", "neighbourhood", "quarter", "city_district", "city", "town", "village") ?: return null
            val area = get("suburb", "neighbourhood", "city_district")
            val city = get("city", "town", "village", "municipality")
            val full = listOfNotNull(street, area, city).distinct().joinToString(", ").ifBlank { o.optString("display_name", short) }
            return Place(short, full)
        }
    }
}
