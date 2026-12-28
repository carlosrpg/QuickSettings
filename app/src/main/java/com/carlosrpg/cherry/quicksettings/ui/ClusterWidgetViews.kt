package com.carlosrpg.cherry.quicksettings.ui

import androidx.annotation.StringRes
import app.jconfig.carbus.carinfo.BatteryMode
import app.jconfig.carbus.carinfo.FcwLevel
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.carlosrpg.cherry.quicksettings.R
import com.carlosrpg.cherry.quicksettings.app
import com.carlosrpg.cherry.quicksettings.car.CarState
import com.carlosrpg.cherry.quicksettings.cluster.ClusterLayout
import com.carlosrpg.cherry.quicksettings.cluster.ClusterWidget
import com.carlosrpg.cherry.quicksettings.cluster.KPA_PER_PSI
import com.carlosrpg.cherry.quicksettings.media.MediaState
import com.carlosrpg.cherry.quicksettings.trip.Trip
import com.carlosrpg.cherry.quicksettings.weather.Forecast
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Everything the cluster widgets show. [trip] is the one being recorded, as it stands; null with none open. */
data class ClusterData(val car: CarState, val trip: Trip?, val forecast: Forecast?, val media: MediaState)

@Composable
fun rememberClusterData(): ClusterData {
    val app = LocalContext.current.app
    val car by app.car.state.collectAsState()
    val live by app.trips.live.collectAsState()
    val weather by app.weather.state.collectAsState()
    val media by app.media.state.collectAsState()
    return ClusterData(car, live?.snapshot, weather.forecast, media)
}

/**
 * The placed widgets over the cluster's whole area: the same drawing on the cluster and, smaller, in the editor.
 * One unit is 1/360 of the height whatever the screen's density, so both show the same proportions.
 * [onBounds] tells where each widget ended up, in the root's pixels.
 */
@Composable
fun ClusterWidgetsLayer(layout: ClusterLayout, data: ClusterData, modifier: Modifier = Modifier, onBounds: ((ClusterWidget, Rect) -> Unit)? = null) {
    // Only while the widget is in use. Fetches when the forecast is old enough, no more often.
    if (layout.placed.any { it.widget == ClusterWidget.WEATHER }) {
        val weather = LocalContext.current.app.weather
        LaunchedEffect(Unit) {
            while (true) {
                weather.refresh()
                delay(WEATHER_CHECK_MS)
            }
        }
    }
    BoxWithConstraints(modifier) {
        layout.placed.forEach { p ->
            val density = Density(constraints.maxHeight / CLUSTER_UNITS * layout.scale * p.scale, 1f)
            key(p.widget) {
                Box(
                    Modifier.layout { measurable, c ->
                        val content = measurable.measure(c.copy(minWidth = 0, minHeight = 0))
                        layout(c.maxWidth, c.maxHeight) {
                            // Kept whole on the screen, whatever its size grows to.
                            content.place(
                                (p.x * c.maxWidth - content.width / 2f).roundToInt().coerceIn(0, (c.maxWidth - content.width).coerceAtLeast(0)),
                                (p.y * c.maxHeight - content.height / 2f).roundToInt().coerceIn(0, (c.maxHeight - content.height).coerceAtLeast(0)),
                            )
                        }
                    }.then(if (onBounds == null) Modifier else Modifier.onGloballyPositioned { onBounds(p.widget, it.wholeBounds()) }),
                ) { CompositionLocalProvider(LocalDensity provides density) { ClusterWidgetView(p.widget, layout, data) } }
            }
        }
    }
}

/** Where this is in the root, scrolled out of view or not ([androidx.compose.ui.layout.boundsInRoot] gives the visible part). */
fun LayoutCoordinates.wholeBounds() = Rect(positionInRoot(), size.toSize())

private const val WEATHER_CHECK_MS = 5 * 60_000L

/** The cluster's height in the units (dp) its widgets are drawn in. */
const val CLUSTER_UNITS = 360f

private const val NONE = "—"
private const val BOLT_ICON = "M13 3L5 13.5h6L11 21l8-10.5h-6z"
private const val NOTE_ICON = "M9 18V5l11-2v13M9 18a3 3 0 1 1-6 0a3 3 0 1 1 6 0M20 16a3 3 0 1 1-6 0a3 3 0 1 1 6 0"

@Composable
fun ClusterWidgetView(widget: ClusterWidget, layout: ClusterLayout, data: ClusterData) {
    val (car, trip, forecast, media) = data
    val locale = LocalConfiguration.current.locales[0]
    fun n(v: Double?, decimals: Int = 1) = v?.let { String.format(locale, "%.${decimals}f", it) } ?: NONE
    // An energy worked out from the car's average, not measured, is marked as on the trips card.
    val about = if (trip?.energyEstimated == true) "≈" else ""
    when (widget) {
        ClusterWidget.TRIP -> Card {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                UnitText(stringResource(R.string.cw_trip_label))
                TripLine(Icons.Trip, Qs.Route, n(trip?.distanceKm), "km") {
                    Value(trip?.let { hoursMinutes(it.durationMs) } ?: NONE, 21.sp, modifier = Modifier.padding(start = 6.dp).alignByBaseline())
                    UnitText("h", Modifier.alignByBaseline())
                }
                TripLine(BOLT_ICON, Qs.Energy, trip?.energyPer100?.let { about + n(it) } ?: NONE, "kWh/100 km")
                TripLine(Icons.Fuel, Qs.Fuel, n(trip?.kmPerL), "km/L")
            }
        }
        // Forced holds a charge: its target lies over the icon. The space is the same in every mode.
        ClusterWidget.BATTERY_MODE -> Overlapped({ BatteryModeIcon(car.batteryMode, null, if (car.batteryMode == null) Qs.Dim else Qs.Mode, 40.dp) }) {
            if (car.batteryMode == BatteryMode.FORCED) car.holdTarget?.let { Value("$it%", 19.sp) }
        }
        ClusterWidget.ASSIST -> Assists(car)
        ClusterWidget.REGEN -> Badge { RegenDial(car.regen, 38.dp) }
        ClusterWidget.TYRES -> Tyres(layout.tyreFormat?.let { f -> car.tyreRaw?.let(f::kpa) }, layout.tyreTemp?.let { t -> car.tyreRaw?.let(t::celsius) }, car.tyreAlerts, locale)
        ClusterWidget.BATTERY -> Reading(Icons.Battery, Qs.chargeColor(car.batterySoc), car.batterySoc?.let { "$it%" } ?: NONE, car.electricRangeKm?.let { "$it km" })
        ClusterWidget.FUEL -> Reading(Icons.Fuel, Qs.Fuel, car.fuelPercent?.let { "$it%" } ?: NONE, car.fuelRangeKm?.let { "$it km" })
        ClusterWidget.RANGE -> Reading(Icons.Lane, Qs.TextSoft, totalRange(car.electricRangeKm, car.fuelRangeKm)?.toString() ?: NONE, "km")
        // The car's own sensor for the temperature; the forecast knows the sky.
        ClusterWidget.WEATHER -> Overlapped({
            if (forecast != null) WeatherArt(forecast.kind, forecast.isDay, 44.dp, halo = false)
            else QsIcon(Icons.Thermometer, Qs.Warm, 30.dp, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
        }) { Value((car.outsideTempC ?: forecast?.tempC)?.let { "$it°" } ?: NONE, 19.sp) }
        ClusterWidget.AC_TEMP -> AcTemp(car)
        ClusterWidget.FAN -> Fan(car)
        ClusterWidget.LAST_50 -> Card {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                UnitText(stringResource(R.string.cw_last_50))
                TripLine(BOLT_ICON, Qs.Energy, n(car.last50Kwh), "kWh/100 km")
                // None burnt is no km/L at all.
                TripLine(Icons.Fuel, Qs.Fuel, n(car.last50Fuel?.takeIf { it > 0 }?.let { 100 / it }), "km/L")
            }
        }
        ClusterWidget.MEDIA -> Media(media)
    }
}

private fun hoursMinutes(ms: Long): String = (ms / 60_000).let { "%d:%02d".format(Locale.ROOT, it / 60, it % 60) }

/**
 * The widgets have no background: everything they draw gets a thin dark edge and a soft shadow of its own shape instead,
 * which reads over a daylight map as over a dark one. Drawn from a copy of the content, since blurring needs Android 12.
 */
@Composable
private fun Modifier.outlined(): Modifier {
    // One layer per ring: a layer's opacity is the same everywhere it is drawn in a frame.
    val made = RINGS.map { rememberGraphicsLayer() }
    // One list for good: a new one would redraw everything on each recomposition.
    val layers = remember { made }
    return drawWithContent {
        RINGS.forEachIndexed { i, (radius, alpha) ->
            val shape = layers[i]
            shape.colorFilter = ColorFilter.tint(Color.Black)
            shape.alpha = alpha
            shape.record { this@drawWithContent.drawContent() }
            DIRECTIONS.forEach { (x, y) -> translate(x * radius.dp.toPx(), y * radius.dp.toPx()) { drawLayer(shape) } }
        }
        drawContent()
    }
}

/** From the soft shadow in to the edge: how far out, and how dark each of its copies is. */
private val RINGS = listOf(4f to 0.025f, 3f to 0.04f, 2f to 0.07f, 1f to 0.6f)
private val DIRECTIONS = List(16) { i -> (i * PI / 8).let { Offset(cos(it).toFloat(), sin(it).toFloat()) } }

/** A state told by its icon alone. */
@Composable
private fun Badge(icon: @Composable () -> Unit) = Box(Modifier.outlined().padding(4.dp)) { icon() }

/** More than one line. */
@Composable
private fun Card(content: @Composable () -> Unit) = Box(Modifier.outlined().padding(horizontal = 6.dp, vertical = 4.dp)) { content() }

/**
 * An icon with its [reading] over the lower right corner, in the same space whatever the reading is.
 * [margin] is room on the left for a second one, [left], over the other corner.
 */
@Composable
private fun Overlapped(icon: @Composable () -> Unit, margin: Dp = 0.dp, left: @Composable () -> Unit = {}, reading: @Composable () -> Unit) =
    Box(Modifier.padding(4.dp).size(56.dp + margin, 46.dp)) {
        // Each with its own edge, so the readings stand out from the icon; a single digit reaches it too.
        Box(Modifier.padding(start = margin).outlined()) { icon() }
        Box(Modifier.align(Alignment.BottomStart).outlined()) { left() }
        Box(Modifier.align(Alignment.BottomEnd).outlined().widthIn(min = 30.dp)) { reading() }
    }

/** The temperature and the fan take the same space, with the temperature's two zones or without. */
private val CLIMATE_MARGIN = 13.dp

/** The set temperature, the icon in the colour of the drawer's slider. With the zones apart, the driver's on the left and the passenger's on the right. */
@Composable
private fun AcTemp(car: CarState) {
    val off = car.climateOn == false
    val color = if (off) Qs.Muted else Qs.Text
    fun degrees(c: Int?) = c?.let { "$it°" } ?: NONE
    val dual = car.sync == false && car.passengerTempC != null
    Overlapped(
        { QsIcon(Icons.AirConditioner, if (off) Qs.Muted else Qs.tempColor(car.cabinTempC, car.outsideTempC), 40.dp) },
        CLIMATE_MARGIN,
        left = { if (dual) Value(degrees(car.cabinTempC), 21.sp, color) },
    ) { if (dual) Value(degrees(car.passengerTempC), 21.sp, color) else Value(degrees(car.cabinTempC), 24.sp, color) }
}

/** The fan's level, the icon in the colour of the drawer's slider. */
@Composable
private fun Fan(car: CarState) {
    val level = if (car.climateOn == false) 0 else car.fanLevel ?: 0
    Overlapped({ FanMark(if (level > 0) Qs.Route else Qs.Muted) }, CLIMATE_MARGIN) {
        Value(if (car.fanLevel == null) NONE else "$level", 24.sp, if (level > 0) Qs.Text else Qs.Muted)
    }
}

/**
 * The four assists of the drawer's card, in its order: green on, grey off, dimmer while the car gives no state.
 * Each is sized by what its drawing spans of the 24-unit grid, not by the grid: the empty margins differ and read as gaps.
 */
@Composable
private fun Assists(car: CarState) = Badge {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            AssistMark(car.aeb, Icons.Brake, 19.5f)
            AssistMark(car.collisionWarning?.let { it != FcwLevel.OFF }, Icons.Collision, 20f)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            AssistMark(car.autoHold, Icons.AutoHold, 16f)
            AssistMark(car.laneKeep, Icons.Lane, 18f)
        }
    }
}

@Composable
private fun AssistMark(on: Boolean?, icon: String, span: Float) = Box(Modifier.size(29.dp), contentAlignment = Alignment.Center) {
    val size = 29.dp * (24f / span)
    // The same line width in all four, whatever each is scaled by.
    QsIcon(icon, when (on) { true -> Qs.Energy; false -> Qs.Muted; null -> Qs.Dim }, size, strokeWidth = span / 10, modifier = Modifier.requiredSize(size))
}

@Composable
private fun FanMark(tint: Color) {
    val blade = remember { PathParser().parsePathString("M12 12C8.6 9.6 8.4 3 12.4 3C16.2 3 15.8 8 12 12z").toPath() }
    Canvas(Modifier.size(40.dp)) {
        scale(size.width / 24f, pivot = Offset.Zero) {
            repeat(4) { i -> rotate(90f * i, Offset(12f, 12f)) { drawPath(blade, tint, style = Stroke(1.8f, join = StrokeJoin.Round)) } }
        }
    }
}

/** A line of the trip's card. */
@Composable
private fun TripLine(icon: String, tint: Color, value: String, unit: String, more: @Composable RowScope.() -> Unit = {}) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    QsIcon(icon, tint, 20.dp)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Value(value, 21.sp, modifier = Modifier.alignByBaseline())
        UnitText(unit, Modifier.alignByBaseline())
        more()
    }
}

/** One line. */
@Composable
private fun Pill(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.outlined().padding(horizontal = 6.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    content = content,
)

/** A figure: its colour in the icon alone, the number white and large, the unit quiet beside it. */
@Composable
private fun Reading(icon: String, tint: Color, value: String, unit: String? = null) = Pill {
    QsIcon(icon, tint, 22.dp)
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Value(value, modifier = Modifier.alignByBaseline())
        unit?.let { UnitText(it, Modifier.alignByBaseline()) }
    }
}

@Composable
private fun UnitText(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = Qs.Text, fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)

/** Digits of one width: a changing number does not make its widget shiver. */
@Composable
private fun Value(text: String, size: TextUnit = 23.sp, color: Color = Qs.Text, modifier: Modifier = Modifier) = Text(
    text, modifier, maxLines = 1,
    style = TextStyle(color = color, fontSize = size, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
)

@Composable
private fun Media(media: MediaState) = Pill {
    val art = media.art
    if (art != null) Image(art.asImageBitmap(), null, Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
    else QsIcon(NOTE_ICON, Qs.TextSoft, 20.dp)
    Column(Modifier.widthIn(max = 180.dp)) {
        Text(media.title ?: NONE, color = Qs.Text, fontSize = 15.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        media.artist?.takeIf { it.isNotBlank() }?.let { Text(it, color = Qs.Text, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** Where tyres are read in psi; bar elsewhere. */
private val PSI_COUNTRIES = setOf("BR", "US", "GB", "CA")
private fun usesPsi(locale: Locale) = locale.country in PSI_COUNTRIES

private fun pressure(kpa: Double?, psi: Boolean, locale: Locale): String = when {
    kpa == null -> NONE
    psi -> "${(kpa / KPA_PER_PSI).roundToInt()}"
    else -> String.format(locale, "%.1f", kpa / 100)
}

/** One reading of the four wheels, front to rear and left to right, in both units, for the editor's choice. */
fun pressuresText(kpa: List<Double?>, locale: Locale): String =
    "${kpa.joinToString(" ") { pressure(it, true, locale) }} psi  ·  ${kpa.joinToString(" ") { pressure(it, false, locale) }} bar"

fun temperaturesText(celsius: List<Int?>): String = "${celsius.joinToString(" ") { it?.toString() ?: NONE }} °C"

/** The car from above, each wheel's pressure and temperature beside it; a wheel the car warns about turns red, number and all. */
@Composable
private fun Tyres(kpa: List<Double?>?, celsius: List<Int?>?, alerts: List<Boolean>?, locale: Locale) {
    val psi = usesPsi(locale)
    fun alert(wheel: Int) = alerts?.get(wheel) == true
    val side: @Composable (Int, Alignment.Horizontal) -> Unit = { front, align ->
        Column(Modifier.width(66.dp).height(92.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = align) {
            listOf(front, front + 2).forEach { wheel ->
                Column(horizontalAlignment = align) {
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Value(pressure(kpa?.get(wheel), psi, locale), 21.sp, if (alert(wheel)) Qs.EnergyCritical else Qs.Text, Modifier.alignByBaseline())
                        UnitText(if (psi) "psi" else "bar", Modifier.alignByBaseline())
                    }
                    celsius?.get(wheel)?.let { UnitText("$it °C") }
                }
            }
        }
    }
    Card {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            side(0, Alignment.End)
            CarFromAbove(::alert)
            side(1, Alignment.Start)
        }
    }
}

@Composable
private fun CarFromAbove(alert: (Int) -> Boolean) {
    val glass = remember {
        Path().apply {
            // windscreen, then rear window
            moveTo(11f, 28f); quadraticTo(22f, 22f, 33f, 28f); lineTo(30.5f, 35f); quadraticTo(22f, 32f, 13.5f, 35f); close()
            moveTo(13.5f, 66f); quadraticTo(22f, 69f, 30.5f, 66f); lineTo(32f, 72f); quadraticTo(22f, 76f, 12f, 72f); close()
        }
    }
    Canvas(Modifier.size(44.dp, 88.dp)) {
        scale(size.width / 44f, pivot = Offset.Zero) {
            listOf(Offset(2f, 14f), Offset(37f, 14f), Offset(2f, 59f), Offset(37f, 59f)).forEachIndexed { wheel, at ->
                drawRoundRect(if (alert(wheel)) Qs.EnergyCritical else Qs.TextSoft, at, Size(5f, 16f), CornerRadius(2.5f))
            }
            drawRoundRect(Color(0xFF232C39), Offset(6f, 2f), Size(32f, 84f), CornerRadius(13f))
            drawRoundRect(Color(0x66FFFFFF), Offset(6f, 2f), Size(32f, 84f), CornerRadius(13f), style = Stroke(1.2f))
            drawPath(glass, Color(0x40FFFFFF))
        }
    }
}

@StringRes
fun ClusterWidget.titleRes(): Int = when (this) {
    ClusterWidget.TRIP -> R.string.cw_trip
    ClusterWidget.BATTERY_MODE -> R.string.battery_mode
    ClusterWidget.REGEN -> R.string.regeneration
    ClusterWidget.ASSIST -> R.string.driver_assist
    ClusterWidget.TYRES -> R.string.cw_tyres
    ClusterWidget.BATTERY -> R.string.trip_battery
    ClusterWidget.FUEL -> R.string.trip_fuel
    ClusterWidget.RANGE -> R.string.cw_range
    ClusterWidget.WEATHER -> R.string.widget_weather
    ClusterWidget.AC_TEMP -> R.string.cw_ac_temp
    ClusterWidget.FAN -> R.string.cw_fan
    ClusterWidget.LAST_50 -> R.string.cw_last_50
    ClusterWidget.MEDIA -> R.string.cw_media
}
