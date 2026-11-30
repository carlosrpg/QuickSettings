package com.carlosrpg.cherry.quicksettings.consumption

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import app.jconfig.carbus.carinfo.EnergyFlow
import com.carlosrpg.cherry.quicksettings.car.CarState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.floor

/**
 * One reading of the car. Battery energy is kept as the state of charge and turned into kWh with
 * the capacity setting when drawn, so changing that setting rescales the whole history.
 *
 * @property flow the energy-flow mode at this moment: it holds until the next sample, because a
 *   change of mode always takes a sample.
 * @property fuelPercent tank level, %; null when the car does not report it.
 * @property fuelUsedL the car's running total of fuel burned, L.
 */
data class Sample(
    val at: Long,
    val odometerKm: Double,
    val soc: Int?,
    val fuelPercent: Int?,
    val fuelUsedL: Double?,
    val flow: EnergyFlow?,
)

/**
 * Whether [state] should become a sample after [last]: the first reading after the app starts, a
 * change of energy-flow mode, each new whole km, and at least every [HEARTBEAT_MS] (so a car that
 * woke from sleep with the app still alive gets a fresh one at once). Null until the odometer reads.
 */
fun sampleFor(state: CarState, last: Sample?, now: Long): Sample? {
    val odometer = state.odometerKm ?: return null
    val due = last == null || state.energyFlow != last.flow ||
        floor(odometer) != floor(last.odometerKm) || now - last.at >= HEARTBEAT_MS
    if (!due) return null
    return Sample(now, odometer, state.batterySoc, state.fuelPercent, state.fuelUsedL, state.energyFlow)
}

/** A sample at least this often while the app runs. Gaps longer than [MAX_GAP_MS] mean it did not run. */
const val HEARTBEAT_MS = 10 * 60_000L

/**
 * The consumption history: samples taken from the car's reads, kept in SQLite for the retention
 * the settings give, and held in memory for the chart (about a hundred a day).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConsumptionLog(
    context: Context,
    private val scope: CoroutineScope,
    /** Samples to start from when the log is empty (the emulator's demo history). */
    private val demo: ((Long) -> List<Sample>)? = null,
) {
    private val db = Db(context)
    // One writer at a time, in order: loads, inserts and pruning never race.
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val _samples = MutableStateFlow<List<Sample>>(emptyList())
    val samples: StateFlow<List<Sample>> = _samples.asStateFlow()
    private var last: Sample? = null

    init {
        scope.launch(io) {
            var loaded = runCatching { db.all() }.onFailure { Log.w(TAG, "load failed", it) }.getOrDefault(emptyList())
            if (loaded.isEmpty() && demo != null) loaded = demo(System.currentTimeMillis()).onEach(db::insert)
            _samples.value = loaded
        }
    }

    /** Called with every car read; records a sample when one is due and drops samples older than [keepDays]. */
    fun onCar(state: CarState, keepDays: Int, now: Long = System.currentTimeMillis()) {
        val sample = sampleFor(state, last, now) ?: return
        last = sample
        scope.launch(io) {
            val oldest = now - keepDays * DAY_MS
            try {
                db.insert(sample)
                db.deleteBefore(oldest)
            } catch (e: Exception) {
                Log.w(TAG, "write failed", e)
            }
            _samples.value = (_samples.value + sample).dropWhile { it.at < oldest }
        }
    }

    private class Db(context: Context) : SQLiteOpenHelper(context, "consumption.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE sample (at INTEGER PRIMARY KEY, odometer_km REAL NOT NULL, soc INTEGER, " +
                    "fuel_pct INTEGER, fuel_used_l REAL, flow TEXT)"
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

        fun insert(s: Sample) {
            val values = ContentValues().apply {
                put("at", s.at)
                put("odometer_km", s.odometerKm)
                put("soc", s.soc)
                put("fuel_pct", s.fuelPercent)
                put("fuel_used_l", s.fuelUsedL)
                put("flow", s.flow?.name)
            }
            writableDatabase.insertWithOnConflict("sample", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        }

        fun deleteBefore(at: Long) {
            writableDatabase.delete("sample", "at < ?", arrayOf(at.toString()))
        }

        fun all(): List<Sample> = readableDatabase.rawQuery(
            "SELECT at, odometer_km, soc, fuel_pct, fuel_used_l, flow FROM sample ORDER BY at", null,
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        Sample(
                            at = c.getLong(0),
                            odometerKm = c.getDouble(1),
                            soc = if (c.isNull(2)) null else c.getInt(2),
                            fuelPercent = if (c.isNull(3)) null else c.getInt(3),
                            fuelUsedL = if (c.isNull(4)) null else c.getDouble(4),
                            flow = c.getString(5)?.let { name -> EnergyFlow.entries.firstOrNull { it.name == name } },
                        )
                    )
                }
            }
        }
    }

    private companion object {
        const val TAG = "QsConsumption"
        const val DAY_MS = 24 * 60 * 60_000L
    }
}
