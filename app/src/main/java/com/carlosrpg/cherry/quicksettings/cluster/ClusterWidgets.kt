package com.carlosrpg.cherry.quicksettings.cluster

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

/** What can be drawn over whatever the instrument cluster shows. Saved by name: don't rename. */
enum class ClusterWidget {
    TRIP, LAST_50, BATTERY_MODE, REGEN, ASSIST, TYRES, AC_TEMP, FAN, WEATHER, BATTERY, FUEL, RANGE, MEDIA,
}

/** [x] and [y]: the widget's centre as a fraction of the cluster's width and height. [scale]: its own size, on top of the layout's. */
data class PlacedWidget(val widget: ClusterWidget, val x: Float, val y: Float, val scale: Float = 1f)

/**
 * @property on draw the widgets whenever the car has a cluster display.
 * @property scale the size of all of them, as a multiple of the standard one.
 * @property tyreFormat how to read the car's tyre pressures, picked by the driver ([TyreFormat.candidates]); null = not yet.
 * @property tyreTemp the same for their temperatures.
 */
data class ClusterLayout(
    val on: Boolean = false,
    val scale: Float = 1f,
    val tyreFormat: TyreFormat? = null,
    val tyreTemp: TyreTemp? = null,
    val placed: List<PlacedWidget> = emptyList(),
) {
    /** With [widget] at ([x], [y]), on the grid and on top of the others; null [x] takes it out. */
    fun with(widget: ClusterWidget, x: Float?, y: Float = 0f): ClusterLayout {
        val (same, others) = placed.partition { it.widget == widget }
        return copy(placed = if (x == null) others else others + PlacedWidget(widget, snap(x, GRID_X), snap(y, GRID_Y), same.firstOrNull()?.scale ?: 1f))
    }

    /** With [widget] alone at [scale], where it is. */
    fun resized(widget: ClusterWidget, scale: Float) = copy(placed = placed.map { if (it.widget == widget) it.copy(scale = scale.coerceIn(SCALES)) else it })

    /** The same from a corner, which moves the centre too. Off the grid, or the corner across from it would not stay put. */
    fun resized(widget: ClusterWidget, scale: Float, x: Float, y: Float) = resized(widget, scale)
        .let { l -> l.copy(placed = l.placed.map { if (it.widget == widget) it.copy(x = x.coerceIn(0f, 1f), y = y.coerceIn(0f, 1f)) else it }) }

    /** With [widget] in the first spot where it covers no other, for a tap that says no place. [sizeOf]: a widget's standard width and height, as fractions of the cluster's. */
    fun withAdded(widget: ClusterWidget, sizeOf: (ClusterWidget) -> Pair<Float, Float>): ClusterLayout {
        val (w, h) = sizeOf(widget)
        val spot = SPOTS.firstOrNull { (x, y) ->
            placed.none { p ->
                val (pw, ph) = sizeOf(p.widget)
                abs(p.x - x) < (pw * p.scale + w) * scale / 2 && abs(p.y - y) < (ph * p.scale + h) * scale / 2
            }
        } ?: SPOTS.first()
        return with(widget, spot.first, spot.second)
    }

    companion object {
        /** How much smaller or larger than standard one widget, or all of them, can be made. */
        val SCALES = 0.5f..2f

        // 20 px on the 1920x720 cluster: neighbours line up without effort.
        private const val GRID_X = 96
        private const val GRID_Y = 36
        /** Inside the part of the cluster that shows, clear of the car marker and the trip summary of Waze and Maps at the bottom centre. */
        private val SPOTS = (4..16).flatMap { y -> listOf(0.65f, 0.35f, 0.5f, 0.25f, 0.75f).map { it to y / 20f } }

        private fun snap(v: Float, steps: Int) = (v.coerceIn(0f, 1f) * steps).roundToInt() / steps.toFloat()

        fun encode(placed: List<PlacedWidget>) = placed.joinToString(",") { "${it.widget.name}:${it.x}:${it.y}:${it.scale}" }

        /** Anything unreadable, or of a widget this version does not have, is dropped. */
        fun decode(value: String?): List<PlacedWidget> = value.orEmpty().split(',').mapNotNull { entry ->
            val (name, x, y, scale) = entry.split(':').takeIf { it.size == 4 } ?: return@mapNotNull null
            val widget = ClusterWidget.entries.firstOrNull { it.name == name } ?: return@mapNotNull null
            PlacedWidget(widget, x.toFloatOrNull()?.takeIf { it in 0f..1f } ?: return@mapNotNull null, y.toFloatOrNull()?.takeIf { it in 0f..1f } ?: return@mapNotNull null, scale.toFloatOrNull()?.takeIf { it in SCALES } ?: 1f)
        }.distinctBy { it.widget }
    }
}

/**
 * How to read the car's tyre pressure item (read-only 140). The item exists by name only: no app on the head unit
 * reads it, so neither its layout nor its unit is known. Rather than show a guess, the editor offers every reading
 * that makes sense ([candidates]) and the driver picks the one that matches the car's own tyre screen.
 * The wheels are front left, front right, rear left, rear right, as in the car's pressure warning.
 */
data class TyreFormat(val layout: Layout, val kpaPerUnit: Double) {
    /** The first wheel's index, the step to the next one's, and whether each takes two bytes (big-endian). */
    enum class Layout(val start: Int, val step: Int, val wide: Boolean = false) {
        FIRST_FOUR(0, 1), LAST_FOUR(4, 1), EVEN(0, 2), ODD(1, 2), WORDS(0, 2, wide = true), AFTER_WORDS(8, 1);

        /** The numbers of [raw] this layout takes. */
        val indices: Set<Int> get() = (0..3).flatMap { w -> (start + w * step).let { if (wide) listOf(it, it + 1) else listOf(it) } }.toSet()

        /** What [raw] holds per wheel; null when it is too short. */
        fun values(raw: List<Int>): List<Int>? = if (raw.size <= indices.max()) null else List(4) { wheel ->
            val i = start + wheel * step
            if (wide) ((raw[i] and 0xFF) shl 8) or (raw[i + 1] and 0xFF) else raw[i] and 0xFF
        }
    }

    /** kPa per wheel, null for a wheel that gives no believable value (a sensor asleep); null when the item is too short. */
    fun kpa(raw: List<Int>): List<Double?>? = layout.values(raw)?.map { value ->
        // All ones is how the car's other items say "no value".
        if (value == if (layout.wide) 0xFFFF else 0xFF) null else (value * kpaPerUnit).takeIf { it in READABLE }
    }

    fun encode() = "${layout.name}:$kpaPerUnit"

    companion object {
        private val READABLE = 50.0..500.0
        /** Four tyres in use: what a reading must give on every wheel to be offered. */
        private val USUAL = 150.0..350.0
        /** The units tyre sensors commonly send: kPa, tenths of them, bar/10, bar/100 is kPa, psi and its tenths, and the usual sensor steps. */
        private val UNITS = listOf(1.0, 0.1, 10.0, KPA_PER_PSI, KPA_PER_PSI / 10, 1.373, 2.0, 2.5, 2.75, 4.0)

        fun candidates(raw: List<Int>): List<TyreFormat> = Layout.entries.flatMap { l -> UNITS.map { TyreFormat(l, it) } }
            .filter { f -> f.kpa(raw)?.all { it != null && it in USUAL } == true }
            .distinctBy { f -> f.kpa(raw)!!.map { (it!! / KPA_PER_PSI).roundToInt() } }

        fun decode(value: String?): TyreFormat? {
            val (name, unit) = value?.split(':')?.takeIf { it.size == 2 } ?: return null
            return TyreFormat(Layout.entries.firstOrNull { it.name == name } ?: return null, unit.toDoubleOrNull()?.takeIf { it > 0 } ?: return null)
        }
    }
}

/** Where the tyre temperatures may sit in the same item, and what the sensors add to keep them positive. Picked like [TyreFormat]. */
data class TyreTemp(val layout: TyreFormat.Layout, val offset: Int) {
    /** °C per wheel, null for a wheel that gives no believable value; zero and all ones are none at all. */
    fun celsius(raw: List<Int>): List<Int?>? = layout.values(raw)?.map { value -> (value - offset).takeIf { value != 0 && value != 0xFF && it in -40..120 } }

    fun encode() = "${layout.name}:$offset"

    companion object {
        /** The readings that make sense in the numbers [pressure] leaves over: tyres not far from one another. */
        fun candidates(raw: List<Int>, pressure: TyreFormat): List<TyreTemp> = TyreFormat.Layout.entries
            .filter { l -> !l.wide && l.indices.none { it in pressure.layout.indices } && l.values(raw)?.any { it != 0 } == true }
            .flatMap { l -> listOf(0, 40, 50).map { TyreTemp(l, it) } }
            .filter { t -> t.celsius(raw)!!.let { all -> all.all { it != null && it in -20..80 } && all.maxOf { it!! } - all.minOf { it!! } <= 25 } }
            .distinctBy { it.celsius(raw) }

        fun decode(value: String?): TyreTemp? {
            val (name, offset) = value?.split(':')?.takeIf { it.size == 2 } ?: return null
            return TyreTemp(TyreFormat.Layout.entries.firstOrNull { it.name == name } ?: return null, offset.toIntOrNull() ?: return null)
        }
    }
}

const val KPA_PER_PSI = 6.894757

/** The cluster widgets' settings. Apart from [com.carlosrpg.cherry.quicksettings.settings.QsConfig], since a drag changes them many times a second. */
class ClusterWidgetStore(context: Context) {
    private val prefs = context.getSharedPreferences("cluster_widgets", Context.MODE_PRIVATE)
    private val _layout = MutableStateFlow(
        ClusterLayout(
            on = prefs.getBoolean("on", false),
            scale = prefs.getFloat("scale", 1f),
            tyreFormat = TyreFormat.decode(prefs.getString("tyre_format", null)),
            tyreTemp = TyreTemp.decode(prefs.getString("tyre_temp", null)),
            placed = ClusterLayout.decode(prefs.getString("placed", null)),
        )
    )
    val layout: StateFlow<ClusterLayout> = _layout.asStateFlow()

    /** The editor is open: the widgets are drawn on the cluster even with the switch off. */
    val previewing = MutableStateFlow(false)

    /** Shown at once, not saved: a drag under way. */
    fun show(layout: ClusterLayout) { _layout.value = layout }

    fun save(layout: ClusterLayout = _layout.value) {
        _layout.value = layout
        prefs.edit()
            .putBoolean("on", layout.on)
            .putFloat("scale", layout.scale)
            .putString("tyre_format", layout.tyreFormat?.encode())
            .putString("tyre_temp", layout.tyreTemp?.encode())
            .putString("placed", ClusterLayout.encode(layout.placed))
            .apply()
    }
}
