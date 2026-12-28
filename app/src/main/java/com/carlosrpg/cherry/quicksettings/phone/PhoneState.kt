package com.carlosrpg.cherry.quicksettings.phone

import android.graphics.Bitmap
import com.carlosrpg.cherry.quicksettings.car.CarState
import com.carlosrpg.cherry.quicksettings.media.MediaState
import com.carlosrpg.cherry.quicksettings.media.VolumeChannel
import com.carlosrpg.cherry.quicksettings.media.VolumeLevel
import com.carlosrpg.cherry.quicksettings.nav.NavState
import com.carlosrpg.cherry.quicksettings.settings.QsConfig
import com.carlosrpg.cherry.quicksettings.trip.LiveTrip
import com.carlosrpg.cherry.quicksettings.trip.Trip
import com.carlosrpg.cherry.quicksettings.trip.TripSettings
import com.carlosrpg.cherry.quicksettings.weather.WeatherState
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bitmaps the state refers to (album art, app icons, the turn arrow), served at `/img/<key>`.
 * A key names one bitmap object, so the page's cache keeps an image until it changes.
 */
class ImageCache {
    private val bitmaps = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>) = size > MAX
    }
    private val pngs = HashMap<String, ByteArray>()

    @Synchronized
    fun path(bitmap: Bitmap?): String? {
        bitmap ?: return null
        val key = Integer.toHexString(System.identityHashCode(bitmap)) + Integer.toHexString(bitmap.generationId)
        bitmaps[key] = bitmap
        return "/img/$key"
    }

    @Synchronized
    fun png(key: String): ByteArray? {
        val bitmap = bitmaps[key] ?: return null
        pngs.keys.retainAll(bitmaps.keys)
        return pngs.getOrPut(key) {
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
    }

    private companion object {
        const val MAX = 32
    }
}

/** What goes into one state document, gathered by the car app. */
class PhoneSnapshot(
    val connected: Boolean,
    val car: CarState,
    val applyingDriver: Int?,
    val applyingPassenger: Int?,
    val applyingFan: Int?,
    val config: QsConfig,
    val media: MediaState,
    /** Wall-clock ms for [MediaState.positionAt], or 0. */
    val positionAtMs: Long,
    val volumes: Map<VolumeChannel, VolumeLevel>,
    val nav: NavState?,
    val navAppLabel: String?,
    val navOnCluster: Boolean,
    val weather: WeatherState,
    /** The trip being recorded, or null. */
    val liveTrip: LiveTrip? = null,
    /** Changes whenever the list of trips does, so the page knows to fetch it again. */
    val tripsVersion: String = "",
)

/** The state document of docs/companion-api.md (without `path`, `asOfMs`, `permissions`). */
fun phoneStateJson(s: PhoneSnapshot, images: ImageCache): JSONObject {
    val c = s.car
    fun JSONObject.opt(name: String, value: Any?) = put(name, value ?: JSONObject.NULL)
    val climate = JSONObject()
        .opt("on", c.climateOn).opt("ac", c.acOn).opt("auto", c.autoClimate).opt("recirculation", c.recirculation)
        .opt("sync", c.sync).opt("driverTempC", c.cabinTempC).opt("passengerTempC", c.passengerTempC)
        .opt("fanLevel", c.fanLevel).opt("outsideTempC", c.outsideTempC)
        .put("applying", JSONObject().opt("driverTempC", s.applyingDriver).opt("passengerTempC", s.applyingPassenger).opt("fanLevel", s.applyingFan))
    val energy = JSONObject()
        .opt("batterySoc", c.batterySoc).opt("fuelPercent", c.fuelPercent).opt("electricRangeKm", c.electricRangeKm)
        .opt("fuelRangeKm", c.fuelRangeKm).opt("chargeLimit", c.chargeLimit).opt("regen", c.regen?.name)
        .opt("batteryMode", c.batteryMode?.name).opt("holdTarget", c.holdTarget)
    val assist = JSONObject().opt("aeb", c.aeb).opt("autoHold", c.autoHold).opt("laneKeep", c.laneKeep)
        .opt("collisionWarning", c.collisionWarning?.name)
    val m = s.media
    val volume = JSONObject()
    s.volumes.forEach { (channel, level) ->
        volume.put(channel.name.lowercase(), JSONObject().put("value", level.value).put("max", level.max))
    }
    val media = JSONObject()
        .put("source", if (m.packageName != null) "app" else if (m.appLabel != null) "car" else JSONObject.NULL)
        .opt("appLabel", m.appLabel).opt("appIcon", images.path(m.appIcon)).opt("title", m.title).opt("artist", m.artist)
        .opt("art", images.path(m.art)).put("playing", m.playing).put("positionMs", m.positionMs)
        .put("positionAtMs", s.positionAtMs).put("durationMs", m.durationMs).put("muted", m.muted)
        .put("volumeKnown", m.volumeKnown).put("volume", volume)
        .put("recent", JSONArray().apply {
            m.recent.forEach { put(JSONObject().put("packageName", it.packageName).put("label", it.label).opt("icon", images.path(it.icon))) }
        })
    val nav = s.nav?.let { n ->
        JSONObject().opt("appLabel", s.navAppLabel ?: n.appLabel).opt("title", n.title).opt("text", n.text)
            .opt("subText", n.subText).opt("maneuver", images.path(n.maneuver))
    }
    val forecast = s.weather.forecast
    val weather = forecast?.let { f ->
        JSONObject().put("tempC", f.tempC).put("kind", f.kind.name).put("isDay", f.isDay).opt("place", f.place)
            .put("daily", JSONArray().apply {
                f.days.forEach { put(JSONObject().put("date", it.date.toString()).put("minC", it.minC).put("maxC", it.maxC).put("kind", it.kind.name)) }
            })
    }
    return JSONObject()
        .put("connected", s.connected)
        .put("layout", JSONObject().put("open", JSONArray(s.config.open.map { it.name })).put("side", s.config.side.name))
        .put("car", JSONObject().opt("speedKmh", c.speedKmh).put("climate", climate).put("energy", energy).put("assist", assist))
        .put("media", media)
        .opt("nav", nav)
        .put("cluster", JSONObject().put("navOnCluster", s.navOnCluster))
        .opt("weather", weather)
        .opt("trip", s.liveTrip?.let { JSONObject().put("startMs", it.startMs).put("distanceKm", it.distanceKm).put("parked", it.parked) })
        .put("tripsVersion", s.tripsVersion)
}

/** A stamp of the trip list: count, newest trip and the last address looked up. */
fun tripsVersion(trips: List<Trip>): String = "${trips.size}:${trips.firstOrNull()?.id ?: 0}:${trips.count { it.end != null }}"

/**
 * The `/api/trips` document: the [MAX_PHONE_TRIPS] newest trips, newest first, with routes already
 * thinned to thumbnails, and the figures worked out as the car's card shows them.
 */
fun phoneTripsJson(trips: List<Trip>, settings: TripSettings, currency: String?): JSONObject {
    val list = JSONArray()
    trips.take(MAX_PHONE_TRIPS).forEachIndexed { i, trip -> list.put(phoneTripJson(trip, settings, withRows = i < PHONE_TRIPS_WITH_ROWS)) }
    return JSONObject().put("trips", list).put("currency", currency ?: JSONObject.NULL)
        .put("settings", JSONObject().put("tankL", settings.tankL).put("batteryKwh", settings.batteryKwh))
}

/** One trip of the `/api/trips` document. */
fun phoneTripJson(t: Trip, settings: TripSettings, withRows: Boolean = false): JSONObject {
    fun JSONObject.opt(name: String, value: Any?) = put(name, value ?: JSONObject.NULL)
    return JSONObject().put("id", t.id).put("startMs", t.startMs).put("endMs", t.endMs)
        .put("distanceKm", t.distanceKm).put("drivingMs", t.drivingMs)
        .opt("avgSpeedKmh", t.avgSpeedKmh).opt("maxSpeedKmh", t.maxSpeedKmh)
        .opt("energyKwh", t.energyKwh).put("energyEstimated", t.energyEstimated).opt("kwhPer100", t.energyPer100)
        .put("energyByTripB", t.energyByTripB).opt("appKwh", t.appEnergyKwh)
        .opt("tripBKm", t.tripBKm).opt("tripBKwhPer100", t.tripBKwhPer100).opt("tripBNote", t.tripBNote)
        .opt("engineNetKwh", t.engineNetKwh).opt("tripBEngineNetKwh", t.tripBEngineNetKwh)
        .opt("batteryOutKwh", t.batteryOutKwh).opt("regenKwh", t.regenKwh).opt("engineChargeKwh", t.engineChargeKwh)
        .opt("fuelL", t.fuelL).opt("kmPerL", t.kmPerL)
        .put("energyBy", energyBy(t)).opt("energyErrorKwh", t.energyErrorKwh).opt("standingKwh", t.standingKwh).put("plugged", t.plugged)
        .opt("kmPerLError", t.kmPerLEstimate?.error).opt("kmPerLErrorPct", t.kmPerLErrorPct).opt("fuelKm", t.kmPerLEstimate?.let { t.fuelKm }).opt("fuelKmBy", t.kmPerLEstimate?.by)
        .opt("batteryUsedPct", t.batteryUsedPct(settings)).opt("tankUsedPct", t.tankUsedPct(settings))
        .opt("socStart", t.socStart).opt("socEnd", t.socEnd)
        .opt("electricKm", t.electricKm).opt("engineKm", t.engineKm)
        .opt("cost", t.cost(settings))
        .opt("from", t.start?.short?.ifBlank { null }).opt("to", t.end?.short?.ifBlank { null })
        .put("sample", t.sample)
        .opt("checks", t.checks?.toJson(withRows))
        .put("path", JSONArray().apply { t.path.forEach { put(JSONArray().put(it.lat).put(it.lon)) } })
}

private fun energyBy(t: Trip) = if (t.energyByTripB) "tripB" else if (t.energyEstimated) "estimate" else "battery"

/**
 * The `/api/trips.csv` document: every recorded trip kept on the car, newest first, one line each, for a spreadsheet
 * or a script. The app's own electric figure and Trip B's stand side by side, both over the whole distance. No places.
 */
fun phoneTripsCsv(trips: List<Trip>): String = buildString {
    append("id,start,end,distanceKm,drivingMin,avgSpeedKmh,maxSpeedKmh,electricKm,engineKm,socStart,socEnd,energyKwh,energyBy,")
    append("appKwh,appKwhPer100,tripBKm,tripBKwh,tripBKwhPer100,tripBNote,batteryOutKwh,regenKwh,engineChargeKwh,engineNetKwh,tripBEngineNetKwh,fuelL,kmPerL,")
    append("energyErrorKwh,kmPerLError,fuelKm,fuelKmBy,standingKwh,plugged\n")
    fun n(v: Double?) = v?.let { "%.2f".format(java.util.Locale.ROOT, it) }
    trips.filter { !it.sample }.take(MAX_CSV_TRIPS).forEach { t ->
        val appRate = t.appEnergyKwh?.takeIf { t.distanceKm >= Trip.MIN_RATE_KM }?.let { it / t.distanceKm * 100 }
        listOf(
            t.id, java.time.Instant.ofEpochMilli(t.startMs), java.time.Instant.ofEpochMilli(t.endMs),
            n(t.distanceKm), n(t.drivingMs / 60_000.0), t.avgSpeedKmh, t.maxSpeedKmh, n(t.electricKm), n(t.engineKm), t.socStart, t.socEnd,
            n(t.energyKwh), energyBy(t),
            n(t.appEnergyKwh), n(appRate), n(t.tripBKm), n(t.tripBKwh), n(t.tripBKwhPer100), t.tripBNote,
            n(t.batteryOutKwh), n(t.regenKwh), n(t.engineChargeKwh), n(t.engineNetKwh), n(t.tripBEngineNetKwh), n(t.fuelL), n(t.kmPerL),
            n(t.energyErrorKwh), n(t.kmPerLEstimate?.error), n(t.kmPerLEstimate?.let { t.fuelKm }), t.kmPerLEstimate?.by, n(t.standingKwh), t.plugged,
        ).joinTo(this, ",", postfix = "\n") { it?.toString().orEmpty() }
    }
}

/** At some 200 bytes a line this stays under the 384 KB the relay keeps of one answer. */
const val MAX_CSV_TRIPS = 1000
const val MAX_PHONE_TRIPS = 50
/** The newest trips carry the raw rows of their checks too; the rest only the figures. */
const val PHONE_TRIPS_WITH_ROWS = 10
