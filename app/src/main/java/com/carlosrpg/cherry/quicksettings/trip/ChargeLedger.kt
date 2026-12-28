package com.carlosrpg.cherry.quicksettings.trip

import kotlin.math.abs
import org.json.JSONObject

/** The battery's charge in hundredths of a percent ([Probe.DISPLAY_SOC]), when it agrees with the gauge's whole percent; else null. */
val TripReading.fineSoc: Double?
    get() {
        val whole = soc ?: return null
        val raw = probes[Probe.DISPLAY_SOC]?.takeIf { it.size >= 2 } ?: return null
        return (raw.u16() / 100.0).takeIf { abs(it - whole) <= ProbeLedger.FINE_TOLERANCE }
    }

/**
 * Where a trip's charge went, in % and from [fineSoc]: each poll's change goes to what the car was doing since the
 * poll before. Fine enough (a hundredth is some 2 Wh) to tell the engine's charging from the battery's own use.
 *
 * A rise of [PLUG_PCT] or more is a plug's, and left out, when it comes standing still with the engine off or while
 * nobody was watching (ignition off, head unit asleep); a smaller one is the gauge settling, and only gives back what
 * fell before it. The flow mode can't say: the J7 reads "plug connected" at every stop.
 */
class ChargeLedger(
    /** False on a trip an older version opened: what came before is not in here. */
    val complete: Boolean = true,
    var last: Double? = null,
    /** Net use over the trip. */
    var usedPct: Double = 0.0,
    /** Net gain with the engine running. */
    var enginePct: Double = 0.0,
    /** Used standing still with the engine off (air conditioning, mostly), and gained standing with it on: the car's own averages count neither. */
    var standingPct: Double = 0.0,
    var standingEnginePct: Double = 0.0,
    /** Driving with the engine off for [CLEAN_MS] or more: what a km on the battery takes, with no switch of the engine near. */
    var evPct: Double = 0.0,
    var evKm: Double = 0.0,
    var plugPct: Double = 0.0,
    /** Nobody was reading the car since the last charge: what it did meanwhile was not seen. Held until a charge comes, which can take a few polls after a start. */
    var blind: Boolean = false,
    /** Times the engine started or stopped. */
    var switches: Int = 0,
    private var engineOn: Boolean? = null,
    private var engineOffMs: Long = 0,
    private var stillMs: Long = 0,
    private var km: Double = 0.0,
    /** How far the charge has climbed at this stop, and whether that has shown to be a plug. */
    private var restPct: Double = 0.0,
    private var restPlug: Boolean = false,
) {
    /** Feeds one poll. [watched] = the last one was moments ago with the ignition on; [dtMs] the time since. */
    fun onReading(fine: Double?, tripKm: Double, engine: Boolean, moving: Boolean, watched: Boolean, dtMs: Long) {
        if (!watched) blind = true
        val ran = engineOn == true // a stretch goes by the state it began in: what a switch cuts off evens out
        if (engineOn != null && engineOn != engine) switches++
        engineOn = engine
        engineOffMs = if (engine || ran || blind) 0 else engineOffMs + dtMs
        stillMs = if (moving) 0 else stillMs + dtMs.coerceAtLeast(1)
        if (fine == null) return
        val was = last
        val driven = tripKm - km
        val unseen = blind
        last = fine
        km = tripKm
        blind = false
        if (was == null) return
        val gained = fine - was
        // Unseen, the km say whether it drove; and only an engine that was on can have charged it on the way.
        val stood = if (unseen) driven <= 0 else stillMs > SETTLE_MS
        if (moving || engine || driven > 0) { restPct = 0.0; restPlug = false }
        if (if (unseen) stood || !ran else stood && !engine && !ran) {
            restPct = (restPct + gained).coerceAtLeast(0.0)
            if (gained > 0 && (restPlug || restPct >= PLUG_PCT)) {
                // What was given back so far was the plug's too.
                val before = if (restPlug) 0.0 else restPct - gained
                usedPct += before
                standingPct += before
                plugPct += before + gained
                restPlug = true
                return
            }
        }
        usedPct -= gained
        if (ran) enginePct += gained
        when {
            stood -> if (ran) standingEnginePct += gained else standingPct -= gained
            engineOffMs >= CLEAN_MS -> { evPct -= gained; evKm += driven }
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("complete", complete); putOpt("last", last); put("used", usedPct); put("engine", enginePct)
        put("standing", standingPct); put("standingEngine", standingEnginePct); put("ev", evPct); put("evKm", evKm); put("plug", plugPct)
        put("switches", switches); putOpt("engineOn", engineOn); put("engineOffMs", engineOffMs); put("stillMs", stillMs); put("km", km)
        put("blind", blind); put("rest", restPct); put("restPlug", restPlug)
    }

    companion object {
        /** The engine must have been off this long for a stretch to count as the battery's alone. */
        const val CLEAN_MS = 30_000L
        /** A rise at one stop of this many % is a plug; less is the gauge settling. */
        const val PLUG_PCT = 1.0
        /** Braking's last bit can show up to this long after the car stopped. */
        const val SETTLE_MS = 6_000L

        fun fromJson(o: JSONObject) = ChargeLedger(
            complete = o.optBoolean("complete"),
            last = o.doubleOrNull("last"),
            usedPct = o.optDouble("used", 0.0),
            enginePct = o.optDouble("engine", 0.0),
            standingPct = o.optDouble("standing", 0.0),
            standingEnginePct = o.optDouble("standingEngine", 0.0),
            evPct = o.optDouble("ev", 0.0),
            evKm = o.optDouble("evKm", 0.0),
            plugPct = o.optDouble("plug", 0.0),
            switches = o.optInt("switches"),
            engineOn = if (o.has("engineOn")) o.optBoolean("engineOn") else null,
            engineOffMs = o.optLong("engineOffMs"),
            stillMs = o.optLong("stillMs"),
            km = o.optDouble("km", 0.0),
            blind = o.optBoolean("blind"),
            restPct = o.optDouble("rest", 0.0),
            restPlug = o.optBoolean("restPlug"),
        )
    }
}
