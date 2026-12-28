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
 */
data class ClusterLayout(
    val on: Boolean = false,
    val scale: Float = 1f,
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

const val KPA_PER_PSI = 6.894757

/** The cluster widgets' settings. Apart from [com.carlosrpg.cherry.quicksettings.settings.QsConfig], since a drag changes them many times a second. */
class ClusterWidgetStore(context: Context) {
    private val prefs = context.getSharedPreferences("cluster_widgets", Context.MODE_PRIVATE)
    private val _layout = MutableStateFlow(
        ClusterLayout(
            on = prefs.getBoolean("on", false),
            scale = prefs.getFloat("scale", 1f),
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
            .putString("placed", ClusterLayout.encode(layout.placed))
            .apply()
    }
}
