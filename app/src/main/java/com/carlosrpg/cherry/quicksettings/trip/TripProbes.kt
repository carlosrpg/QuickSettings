package com.carlosrpg.cherry.quicksettings.trip

import app.jconfig.carbus.carinfo.VDEventCarInfo
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.round

/**
 * Items read raw on every poll of a trip. On the owner's J7 [DISPLAY_SOC] is the charge in hundredths of a percent
 * (on every one of some 25,000 polls) and [RECOVERY] the power going into the battery, in tenths of a kW, from braking,
 * the engine or a plug. The others are only written down once a minute, to check the trip's figures by afterwards: the
 * flow mode undecoded, the car's fuel and plug counters, its averages and distance since Trip B was cleared, the
 * speed on its display and the average over its last 50 km.
 */
enum class Probe(val module: Int, val id: Int) {
    DISPLAY_SOC(VDEventCarInfo.MODULE_NEW_ENERGY, 44),
    RECOVERY(VDEventCarInfo.MODULE_NEW_ENERGY, 108),
    FLOW(VDEventCarInfo.MODULE_NEW_ENERGY, 8),
    FUEL_USED(VDEventCarInfo.MODULE_READONLY_INFO, 24),
    PLUG_ENERGY(VDEventCarInfo.MODULE_READONLY_INFO, 25),
    FUEL_AVERAGE(VDEventCarInfo.MODULE_READONLY_INFO, 37),
    TRIP_B_KM(VDEventCarInfo.MODULE_READONLY_INFO, 40),
    TRIP_B_AVERAGE(VDEventCarInfo.MODULE_READONLY_INFO, 81),
    SPEED(VDEventCarInfo.MODULE_READONLY_INFO, 119),
    LAST_50_AVERAGE(VDEventCarInfo.MODULE_READONLY_INFO, 82),
}

/** How the finer charge held up against the gauge's whole percent. */
class FineGauge(
    var seen: Int = 0,
    var missed: Int = 0,
    /** Of [seen], those that were not a whole percent: what makes it finer than the gauge. */
    var fractional: Int = 0,
)

/**
 * What a trip's figures are, worked out from the [Probe]s beside the usual way, and which was shown. A
 * trip shows the probes' figure only when it behaved as that kind of figure would for the whole trip
 * and landed near the usual one; both stay here so a few days of trips say whether to trust it.
 *
 * @property energyBy "fine" when [Trip.energyKwh] is [fineKwh], "whole" when it is [wholeKwh].
 * @property regenBy "car" when [Trip.regenKwh] is [carRegenKwh], "speed" when it is [speedRegenKwh].
 * @property carEngineKwh what went into the battery with the engine running, by the same item as [carRegenKwh].
 * @property fine and [recovery] say in a few words how each probe behaved.
 * @property rows the probes as read about once a minute: seconds into the trip, charge, speed, flow
 *   mode, then each [Probe]'s values in order.
 * @property changed every item of the battery and read-only modules that differed between the first
 *   reading of them all in the trip and the latest (see [sweepDiff]).
 */
data class TripChecks(
    val energyBy: String,
    val wholeKwh: Double,
    val fineKwh: Double?,
    val fine: String,
    val regenBy: String,
    val speedRegenKwh: Double,
    val carRegenKwh: Double?,
    val recovery: String,
    val rows: List<String> = emptyList(),
    val changed: String? = null,
    val carEngineKwh: Double? = null,
) {
    fun toJson(withRows: Boolean = true): JSONObject = JSONObject().apply {
        put("energyBy", energyBy); put("wholeKwh", wholeKwh); putOpt("fineKwh", fineKwh); put("fine", fine)
        put("regenBy", regenBy); put("speedRegenKwh", speedRegenKwh); putOpt("carRegenKwh", carRegenKwh); putOpt("carEngineKwh", carEngineKwh); put("recovery", recovery)
        if (withRows) {
            put("rows", JSONArray(rows))
            putOpt("changed", changed)
        }
    }

    companion object {
        const val FINE = "fine"
        const val WHOLE = "whole"
        const val CAR = "car"
        const val SPEED = "speed"

        fun fromJson(o: JSONObject) = TripChecks(
            energyBy = o.optString("energyBy", WHOLE),
            wholeKwh = o.optDouble("wholeKwh", 0.0),
            fineKwh = o.doubleOrNull("fineKwh"),
            fine = o.optString("fine"),
            regenBy = o.optString("regenBy", SPEED),
            speedRegenKwh = o.optDouble("speedRegenKwh", 0.0),
            carRegenKwh = o.doubleOrNull("carRegenKwh"),
            recovery = o.optString("recovery"),
            rows = o.optJSONArray("rows")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(),
            changed = o.optString("changed").ifEmpty { null },
            carEngineKwh = o.doubleOrNull("carEngineKwh"),
        )
    }
}

/** What the [Probe]s have shown so far in a trip; part of the open trip, so it survives a restart. */
class ProbeLedger(
    val fine: FineGauge = FineGauge(),
    /** [Probe.RECOVERY] as two bytes × 0.1: its last value, how much it went up and in how many steps, how often it fell (and fell to 0). */
    var recLast: Double? = null,
    var recSeen: Int = 0,
    var recUp: Double = 0.0,
    var recRises: Int = 0,
    var recFalls: Int = 0,
    var recResets: Int = 0,
    /** The same value taken as kW and summed over time: with the engine running, and otherwise, with the time it was then above 0 and how much of that the car said the battery was charging. */
    var recEngineKwh: Double = 0.0,
    var recKwh: Double = 0.0,
    var recOnMs: Long = 0,
    var recChargingMs: Long = 0,
    val rows: MutableList<String> = mutableListOf(),
    var rowEveryMs: Long = ROW_MS,
    var lastRowMs: Long? = null,
    /** Every item as first read in the trip, and those that had moved by the latest reading ([sweepDiff]). */
    var sweepFirst: Map<String, IntArray> = emptyMap(),
    var changed: String? = null,
) {
    /** A reading of every item: the first is what later ones are compared with. An empty one (the car's service away) is no reading. */
    fun onSweep(all: Map<String, IntArray>) {
        if (all.isEmpty()) return
        if (sweepFirst.isEmpty()) sweepFirst = all else changed = sweepDiff(sweepFirst, all).ifEmpty { null }
    }

    /** Feeds one driving poll. [dtMs] is the time since the last one. */
    fun onReading(r: TripReading, speedKmh: Int?, dtMs: Long, sinceStartMs: Long) {
        if (r.probes.isEmpty()) return
        val soc = r.soc
        if (soc != null) {
            val value = r.fineSoc
            if (value != null) {
                fine.seen++
                if (abs(value - round(value)) > 0.005) fine.fractional++
            } else if (fine.seen > 0 || r.probes[Probe.DISPLAY_SOC] != null) fine.missed++ // never there is just not there
        }
        r.probes[Probe.RECOVERY]?.takeIf { it.size >= 2 }?.let { raw ->
            val value = raw.u16() * 0.1
            recSeen++
            recLast?.let { was ->
                if (value > was) {
                    recUp += value - was
                    recRises++
                }
                if (value < was) {
                    recFalls++
                    if (value == 0.0) recResets++
                }
            }
            recLast = value
            val kwh = value * dtMs / MS_PER_HOUR
            if (r.flow?.engineRunning == true) recEngineKwh += kwh
            // Not at a stop, where a charge is a plug's: the flow then reads "plug connected", plug or not.
            else if (value > 0 && r.flow?.external != true) {
                recKwh += kwh
                recOnMs += dtMs
                if (r.flow?.let { it.batteryCharging && !it.external } == true) recChargingMs += dtMs
            }
        }
        if (lastRowMs.let { it == null || sinceStartMs - it >= rowEveryMs }) {
            lastRowMs = sinceStartMs
            rows += "${sinceStartMs / 1000};${soc ?: "-"};${speedKmh ?: "-"};${r.flow?.ordinal ?: "-"};" +
                Probe.entries.joinToString("|") { r.probes[it]?.joinToString(".").orEmpty() }
            // Too many: every other one goes and they come half as often, so a long trip is covered end to end.
            if (rows.size > MAX_ROWS) {
                val kept = rows.filterIndexed { i, _ -> i % 2 == 0 }
                rows.clear()
                rows += kept
                rowEveryMs *= 2
            }
        }
    }

    /**
     * The trip's figures by the probes beside the usual ones: [wholeKwh] used by whole percents, [ledgerKwh] by the
     * finer charge ([ChargeLedger]), [speedRegenKwh] braking by the speed. Null when no probe was read.
     */
    fun checks(wholeKwh: Double, ledgerKwh: Double?, speedRegenKwh: Double, drivingMs: Long): TripChecks? {
        if (rows.isEmpty()) return null
        // A finer gauge: near the whole percent on almost every poll, and mostly not a whole percent itself.
        val fineKwh = ledgerKwh?.takeIf { fine.seen >= MIN_SEEN && fine.missed * 20 <= fine.seen + fine.missed && fine.fractional * 2 >= fine.seen }
        // What braking put back: a counter only goes up (it may start again from 0 with the ignition); a power is above 0 while the battery charges and 0 otherwise.
        // The power test goes first: short flat pulses would otherwise pass for a counter that keeps starting again.
        val power = recOnMs > 0 && recChargingMs * 10 >= recOnMs * 7 && recOnMs * 10 <= drivingMs * 6
        val counter = !power && recRises >= MIN_TICKS && recFalls == recResets && recResets <= MAX_RESETS
        val carRegen = if (counter) recUp else if (power) recKwh else null
        val carUsable = carRegen != null && speedRegenKwh >= MIN_REGEN_TO_COMPARE && carRegen in speedRegenKwh / REGEN_BAND..speedRegenKwh * REGEN_BAND
        return TripChecks(
            energyBy = if (fineKwh != null) TripChecks.FINE else TripChecks.WHOLE,
            wholeKwh = wholeKwh,
            fineKwh = fineKwh,
            fine = if (fine.seen + fine.missed > 0) "${fine.seen} near, ${fine.missed} off, ${fine.fractional} finer" else "no two-value reading",
            regenBy = if (carUsable) TripChecks.CAR else TripChecks.SPEED,
            speedRegenKwh = speedRegenKwh,
            carRegenKwh = carRegen,
            recovery = when {
                recSeen == 0 -> "no two-value reading"
                counter -> "counter: up %.1f in %d steps, %d restarts".format(java.util.Locale.ROOT, recUp, recRises, recResets)
                power -> "power: %d s above 0, %d s of it charging".format(recOnMs / 1000, recChargingMs / 1000)
                recOnMs == 0L -> "always 0"
                else -> "neither: up %.1f in %d steps, %d falls (%d to 0), %d s above 0, %d s of it charging".format(java.util.Locale.ROOT, recUp, recRises, recFalls, recResets, recOnMs / 1000, recChargingMs / 1000)
            },
            rows = rows.toList(),
            changed = changed,
            carEngineKwh = recEngineKwh.takeIf { power },
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("gauge", JSONObject().put("seen", fine.seen).put("missed", fine.missed).put("fractional", fine.fractional))
        putOpt("recLast", recLast); put("recSeen", recSeen); put("recUp", recUp); put("recRises", recRises); put("recFalls", recFalls); put("recResets", recResets)
        put("recKwh", recKwh); put("recEngineKwh", recEngineKwh); put("recOnMs", recOnMs); put("recChargingMs", recChargingMs)
        put("rows", JSONArray(rows)); put("rowEveryMs", rowEveryMs); putOpt("lastRowMs", lastRowMs)
        put("sweepFirst", JSONObject().apply { sweepFirst.forEach { (item, values) -> put(item, values.joinToString(".")) } })
        putOpt("changed", changed)
    }

    companion object {
        /** A finer charge may sit this far from the gauge (its rounding, and the two arriving at different moments). */
        const val FINE_TOLERANCE = 1.5
        /** Polls a reading must have agreed on before a trip uses it. */
        const val MIN_SEEN = 30
        const val MAX_RESETS = 3
        /** A counter must have stepped this often: one step of a tenth says nothing about a trip. */
        const val MIN_TICKS = 3
        /** The car's braking figure is believed within this factor of the one from the speed, which must itself be worth comparing with (kWh). */
        const val REGEN_BAND = 4.0
        const val MIN_REGEN_TO_COMPARE = 0.05
        const val ROW_MS = 60_000L
        const val MAX_ROWS = 40
        private const val MS_PER_HOUR = 3_600_000.0

        fun fromJson(o: JSONObject): ProbeLedger {
            return ProbeLedger(
                fine = o.optJSONObject("gauge")?.let { FineGauge(it.optInt("seen"), it.optInt("missed"), it.optInt("fractional")) } ?: FineGauge(),
                recLast = o.doubleOrNull("recLast"),
                recSeen = o.optInt("recSeen"),
                recUp = o.optDouble("recUp", 0.0),
                recRises = o.optInt("recRises"),
                recFalls = o.optInt("recFalls"),
                recResets = o.optInt("recResets"),
                recKwh = o.optDouble("recKwh", 0.0),
                recEngineKwh = o.optDouble("recEngineKwh", 0.0),
                recOnMs = o.optLong("recOnMs"),
                recChargingMs = o.optLong("recChargingMs"),
                rows = o.optJSONArray("rows")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty().toMutableList(),
                rowEveryMs = o.optLong("rowEveryMs", ROW_MS),
                lastRowMs = if (o.has("lastRowMs")) o.optLong("lastRowMs") else null,
                sweepFirst = o.optJSONObject("sweepFirst")?.let { f ->
                    f.keys().asSequence().associateWith { item -> f.optString(item).split('.').mapNotNull(String::toIntOrNull).toIntArray() }
                }.orEmpty(),
                changed = o.optString("changed").ifEmpty { null },
            )
        }
    }
}

/** The first two values of an item as one big-endian number. */
internal fun IntArray.u16() = ((this[0] and 0xff) shl 8) or (this[1] and 0xff)

/**
 * The items that differ between two readings of every item ([first] at a trip's start, [last] in its
 * last minutes), as "E44:34.17>33.80" (E the battery module, R the read-only one, then the item and its
 * values before and after): the ones that carry something live, whether anything names them or not.
 */
fun sweepDiff(first: Map<String, IntArray>, last: Map<String, IntArray>, max: Int = 80): String =
    (first.keys + last.keys).filter { !first[it].contentEquals(last[it]) }
        .sortedWith(compareBy({ it.first() }, { it.drop(1).toIntOrNull() ?: 0 }))
        .take(max)
        .joinToString(" ") { "$it:${first[it]?.joinToString(".") ?: "-"}>${last[it]?.joinToString(".") ?: "-"}" }
