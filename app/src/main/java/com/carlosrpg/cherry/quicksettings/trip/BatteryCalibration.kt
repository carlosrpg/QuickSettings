package com.carlosrpg.cherry.quicksettings.trip

import app.jconfig.carbus.carinfo.EnergyFlow
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Learns the battery's capacity from the car itself, so a trip's kWh agree with the car's own figure.
 *
 * A trip's energy is the charge it took times the capacity, and the capacity on the label is not what
 * 0 to 100 % on the gauge delivers. The car's energy page shows its average electric consumption over
 * the last 50 km ([TripReading.runKwhPer100]). Over a block of exactly that distance driven on the
 * battery alone, that average is the energy the block took, and the charge it took is known, so the
 * capacity is the one divided by the other. A block's figure is used once the next block agrees with it.
 *
 * A block runs from one step of the odometer to the step [BLOCK_KM] later, across as many drives and
 * charges as that takes. Only what driving does to the charge counts, in hundredths of a percent when the car
 * gives them: up to one percent between two polls in a row, on the move or just stopped (braking's last bit shows late). The car's average leaves out what
 * standing still takes, and a change across a silence (the head unit was off) or
 * with the ignition off is a plug's or the battery settling. The block starts over when the engine runs
 * (the car's average then holds more than the battery's own use), when the odometer moved without
 * being read, and on a jump in charge that driving can't make.
 *
 * With Trip B in use there is a second, quicker way ([onTripB]): each trip on the battery alone gives the
 * car's energy for that trip and the charge it took, and they are summed over trips.
 */
// shortcut: blocks with the engine in them are thrown away, so a car that burns fuel every 50 km never
// calibrates; count them too once the trip log shows what the car's average does while the engine charges.
class BatteryCalibration(
    var startOdoKm: Double? = null,
    var lastOdoKm: Double? = null,
    var lastSoc: Double? = null,
    var lastMs: Long? = null,
    /** Charge the block has taken so far, in %. */
    var pct: Double = 0.0,
    /** The last block's figure, for the next one to agree with. */
    var pending: Double? = null,
    /** Figures used so far: the first is taken as it is, later ones are averaged in. */
    var samples: Int = 0,
    /** Over the electric trips since Trip B last gave a capacity: its energy (kWh) and the charge they took (%). */
    var tripBKwh: Double = 0.0,
    var tripBPct: Double = 0.0,
) {
    /** When the car last moved. */
    private var movedMs: Long? = null

    /**
     * A finished block: the charge it took, the car's average over it, the capacity that makes
     * ([measured], null with no average, too little charge used, or a figure out of range) and the
     * capacity to use from now on ([kwh], null until two blocks in a row agree).
     */
    data class Block(val pct: Double, val average: Double?, val measured: Double?, val kwh: Double?)

    /** How far off the capacity in use may be, as a share: the label's until a figure is learnt, then less with each one. */
    val error: Double get() = if (samples == 0) UNLEARNT_ERROR else max(LEARNT_ERROR_MIN, LEARNT_ERROR / sqrt(samples.toDouble()))

    /** Feeds one poll; returns the block it finished, if any. [currentKwh] is the capacity in use. */
    fun onReading(r: TripReading, ignitionOn: Boolean, engineRan: Boolean, currentKwh: Double, moving: Boolean = true): Block? {
        val inARow = lastMs?.let { r.timeMs - it in 0..IN_A_ROW_MS } == true
        lastMs = r.timeMs
        if (moving) movedMs = r.timeMs
        val driving = movedMs?.let { r.timeMs - it in 0..ChargeLedger.SETTLE_MS } == true
        var startOver = engineRan
        (r.fineSoc ?: r.soc?.toDouble())?.let { soc ->
            val change = lastSoc?.let { soc - it } ?: 0.0
            lastSoc = soc
            if (inARow && ignitionOn && driving && r.flow != EnergyFlow.CHARGE) {
                if (abs(change) <= 1) pct -= change else startOver = true
            }
        }
        if (startOver) startOdoKm = null
        val odo = r.odometerKm ?: return null
        val last = lastOdoKm
        lastOdoKm = odo
        val start = startOdoKm
        when {
            last == null -> return null
            odo < last || odo - last > 1 -> {
                startOdoKm = null
                return null
            }
            start == null -> {
                if (odo > last && !startOver) {
                    startOdoKm = odo
                    pct = 0.0
                }
                return null
            }
            odo - start < BLOCK_KM -> return null
        }
        val used = pct
        startOdoKm = odo // the next block starts on this step
        pct = 0.0
        val average = r.runKwhPer100
        val measured = average?.takeIf { used >= MIN_PCT }?.let { it * BLOCK_KM / used }
            ?.takeIf { it in currentKwh * (1 - MAX_CHANGE)..currentKwh * (1 + MAX_CHANGE) }
            ?: return Block(used, average, null, null)
        val before = pending
        pending = measured
        if (before == null || abs(measured - before) > AGREE * measured) return Block(used, average, measured, null)
        samples++
        val kwh = currentKwh + ((measured + before) / 2 - currentKwh) / min(samples, MAX_AVERAGED)
        return Block(used, average, measured, (kwh * 10).roundToInt() / 10.0)
    }

    /**
     * Adds a trip driven on the battery alone: Trip B's [kwh] and the charge the driving took, [pct]. One trip says
     * little, so the capacity is worked out over [TRIPB_PCT] of charge. Returns the one to use from now on, or null.
     */
    fun onTripB(kwh: Double, pct: Double, currentKwh: Double): Double? {
        tripBKwh += kwh
        tripBPct += pct
        if (tripBPct < TRIPB_PCT) return null
        val measured = tripBKwh / tripBPct * 100
        tripBKwh = 0.0
        tripBPct = 0.0
        if (measured !in currentKwh * (1 - MAX_CHANGE)..currentKwh * (1 + MAX_CHANGE)) return null
        samples++
        return ((currentKwh + (measured - currentKwh) / min(samples, MAX_AVERAGED)) * 10).roundToInt() / 10.0
    }

    fun toJson(): JSONObject = JSONObject().apply {
        putOpt("startOdo", startOdoKm); putOpt("lastOdo", lastOdoKm); putOpt("lastSoc", lastSoc); putOpt("lastMs", lastMs)
        put("pct", pct); putOpt("pending", pending); put("samples", samples)
        put("tripBKwh", tripBKwh); put("tripBPct", tripBPct); put("movingOnly", true)
    }

    companion object {
        /** The distance the car's own average covers. */
        const val BLOCK_KM = 50
        /** Two polls no further apart than this came in a row: the charge was watched in between. */
        const val IN_A_ROW_MS = 60_000L
        /** A block that took less charge than this is too coarse to divide by (a whole percent is the finest step). */
        const val MIN_PCT = 15
        /** A capacity further than this from the one in use is not believed. */
        const val MAX_CHANGE = 0.25
        /** Two blocks agree when their figures are this close. */
        const val AGREE = 0.05
        const val MAX_AVERAGED = 4
        /** [error] before anything is learnt (the label against what a J7's gauge delivers), and after. */
        const val UNLEARNT_ERROR = 0.12
        private const val LEARNT_ERROR = 0.06
        private const val LEARNT_ERROR_MIN = 0.03
        /** The charge, in %, Trip B's trips must add up to. */
        const val TRIPB_PCT = 30.0

        /** What an older version learnt had some of the standing use in it: it starts over from the capacity in use. */
        fun fromJson(o: JSONObject) = if (!o.optBoolean("movingOnly")) BatteryCalibration() else BatteryCalibration(
            startOdoKm = o.doubleOrNull("startOdo"),
            lastOdoKm = o.doubleOrNull("lastOdo"),
            lastSoc = o.doubleOrNull("lastSoc"),
            lastMs = if (o.has("lastMs")) o.optLong("lastMs") else null,
            pct = o.optDouble("pct", 0.0),
            pending = o.doubleOrNull("pending"),
            samples = o.optInt("samples"),
            tripBKwh = o.optDouble("tripBKwh", 0.0),
            tripBPct = o.optDouble("tripBPct", 0.0),
        )
    }
}
