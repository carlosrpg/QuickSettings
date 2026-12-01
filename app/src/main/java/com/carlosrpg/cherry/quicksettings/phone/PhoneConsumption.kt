package com.carlosrpg.cherry.quicksettings.phone

import com.carlosrpg.cherry.quicksettings.consumption.ConsumptionSeries
import com.carlosrpg.cherry.quicksettings.consumption.averages
import com.carlosrpg.cherry.quicksettings.consumption.buckets
import com.carlosrpg.cherry.quicksettings.ui.defaultSpan
import kotlin.math.roundToLong
import org.json.JSONArray
import org.json.JSONObject

private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR
/** As in the drawer: above this span consumption is bucket averages, below it the per-sample rolling values. */
private const val BUCKET_ABOVE = 3 * DAY
private val BUCKETS = listOf(HOUR, 3 * HOUR, 6 * HOUR, 12 * HOUR, DAY, 2 * DAY, 7 * DAY)
/** A phone's chart is a few hundred pixels wide. */
private const val MAX_POINTS = 240
private const val MAX_BUCKETS = 40

/**
 * The consumption card's chart for the phone page: the window the drawer's chart opens on
 * ([defaultSpan]), thinned to what a phone draws. `levels` rows are `[at, batteryKwh, fuelL]`,
 * `rates` rows `[at, kWh/100 km, km/L]`; a value the car doesn't know is null.
 */
fun consumptionJson(series: ConsumptionSeries, batteryKwh: Double, tankLitres: Double, now: Long): JSONObject {
    val from = now - defaultSpan(series.points.firstOrNull()?.at, now)
    val visible = series.points.filter { it.at in from..now }
    val step = ((visible.size + MAX_POINTS - 1) / MAX_POINTS).coerceAtLeast(1)
    val levels = visible.filterIndexed { i, _ -> i % step == 0 || i == visible.lastIndex }
    val span = now - from
    val rates = if (span > BUCKET_ABOVE) {
        buckets(series.stretches, from, now, BUCKETS.firstOrNull { it >= span / MAX_BUCKETS } ?: BUCKETS.last()).filter { it.at in from..now }
    } else {
        levels
    }
    val (electric, economy) = averages(series.stretches, from, now)
    fun n(v: Double?): Any = v?.let { (it * 100).roundToLong() / 100.0 } ?: JSONObject.NULL
    return JSONObject()
        .put("from", from).put("to", now).put("batteryKwh", batteryKwh)
        // The tank, or litres burned when the car gives no tank level.
        .put("fuelScale", if (series.fuelIsTank) tankLitres else maxOf(1.0, visible.mapNotNull { it.fuelL }.maxOrNull() ?: 1.0))
        .put("electricAvg", n(electric)).put("economyAvg", n(economy))
        .put("levels", JSONArray().apply { levels.forEach { put(JSONArray().put(it.at).put(n(it.batteryKwh)).put(n(it.fuelL))) } })
        .put("rates", JSONArray().apply { rates.forEach { put(JSONArray().put(it.at).put(n(it.electric?.coerceAtLeast(0.0))).put(n(it.kmPerL))) } })
}
