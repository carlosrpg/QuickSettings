package com.carlosrpg.cherry.quicksettings.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.jconfig.carbus.carinfo.EnergyFlow
import com.carlosrpg.cherry.quicksettings.R
import com.carlosrpg.cherry.quicksettings.car.CarState
import com.carlosrpg.cherry.quicksettings.consumption.ChartPoint
import com.carlosrpg.cherry.quicksettings.consumption.ConsumptionLog
import com.carlosrpg.cherry.quicksettings.consumption.ConsumptionSeries
import com.carlosrpg.cherry.quicksettings.consumption.averages
import com.carlosrpg.cherry.quicksettings.consumption.buckets
import com.carlosrpg.cherry.quicksettings.consumption.consumption
import com.carlosrpg.cherry.quicksettings.consumption.trend
import com.carlosrpg.cherry.quicksettings.settings.QsConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Chart colours: blues above the zero line (battery), yellows below (fuel). */
private object ChartColors {
    val BatteryFillTop = Color(0x662563EB)
    val BatteryFillBase = Color(0x0D1E3A8A)
    val Electric = Color(0xFFBFDBFE)
    val ElectricTrend = Color(0xFF93C5FD)
    val FuelLine = Qs.Fuel
    val FuelFillBase = Color(0x0D78550F)
    val FuelFillBottom = Color(0x66A16207)
    val Economy = Color(0xFFFFF1A8)
    val EconomyTrend = Color(0xFFFDE68A)
    val Outline = Color(0xE60E121A)
    val Grid = Color(0x14FFFFFF)
    val Zero = Color(0x33FFFFFF)

    /** Battery line: shades of green while it fills, of blue while it drains. */
    fun battery(flow: EnergyFlow?, gap: Boolean): Color = when {
        gap || flow == null -> Color(0xFF64748B)
        flow.external -> Color(0xFF2DD4BF) // charger
        flow.batteryCharging && flow.engineRunning -> Color(0xFFA3E635) // the engine charges
        flow.batteryCharging -> Qs.Energy // regeneration
        flow == EnergyFlow.ELECTRIC || flow == EnergyFlow.REAR_DRIVE -> Color(0xFF38BDF8)
        flow.engineRunning -> Color(0xFF818CF8) // engine drives, battery helps
        else -> Color(0xFF7C93B5) // standby
    }
}

private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR
/** The chart opens on the last month at most. */
private const val DEFAULT_SPAN = 30 * DAY
private const val MIN_SPAN = HOUR

/** The window the chart opens on: the last month, or just the stretch since the [oldest] sample when that is shorter. */
internal fun defaultSpan(oldest: Long?, now: Long): Long =
    oldest?.let { (now - it).coerceIn(MIN_SPAN, DEFAULT_SPAN) } ?: DEFAULT_SPAN
private const val MIN_ELECTRIC_SCALE = 25.0
private const val MIN_ECONOMY_SCALE = 25.0

/** The consumption series for the chart and the tile, recomputed off the main thread when samples or capacities change. */
@Composable
fun rememberConsumption(log: ConsumptionLog, config: QsConfig): ConsumptionSeries? {
    val samples by log.samples.collectAsState()
    val series by produceState<ConsumptionSeries?>(null, samples, config.batteryKwh, config.tankLitres) {
        value = withContext(Dispatchers.Default) {
            consumption(samples, config.batteryKwh.toDouble(), config.tankLitres.toDouble())
        }
    }
    return series
}

/**
 * Range and consumption in one wide card: the range gauge on the left, and on the right the
 * history chart. Above its zero line the battery (kWh, left axis) and electric consumption
 * (kWh/100 km, right axis); below it the fuel (L, left) and fuel economy (km/L, right). Drag pans
 * through time, pinch zooms; the button brings back the default window ([defaultSpan]).
 */
@Composable
fun ConsumptionCard(car: CarState, log: ConsumptionLog, config: QsConfig, modifier: Modifier = Modifier) = QsCard(modifier) {
    val series = rememberConsumption(log, config)
    // null = the default window, which grows with the data until it is a month.
    var chosenSpan by remember { mutableStateOf<Long?>(null) }
    // null = the right edge follows the newest data.
    var end by remember { mutableStateOf<Long?>(null) }
    val now = remember(series) { System.currentTimeMillis() }
    val span = chosenSpan ?: defaultSpan(series?.points?.firstOrNull()?.at, now)
    val to = end ?: now
    val from = to - span
    val (electricAvg, economyAvg) = remember(series, from, to) {
        series?.let { averages(it.stretches, from, to) } ?: (null to null)
    }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.width(150.dp).fillMaxHeight()) {
            CardLabel(stringResource(R.string.range))
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
                MirrorRangeLarge(
                    car.batterySoc, car.electricRangeKm, car.fuelPercent, car.fuelRangeKm, car.chargeLimit,
                    Qs.chargeColor(car.batterySoc), minOf(maxHeight, maxWidth * 0.78f),
                )
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CardLabel(stringResource(R.string.widget_consumption))
                ExperimentalTag()
                Spacer(Modifier.weight(1f))
                AverageChip(electricAvg?.let { "%.1f".format(it) }, "kWh/100 km", ChartColors.Electric)
                AverageChip(economyAvg?.let { "%.1f".format(it) }, "km/L", ChartColors.Economy)
                if (chosenSpan != null || end != null) {
                    GlassButton(Icons.History, stringResource(R.string.consumption_reset), { chosenSpan = null; end = null }, size = 32.dp, iconSize = 18.dp)
                }
            }
            val description = stringResource(
                R.string.desc_consumption,
                electricAvg?.let { "%.1f".format(it) } ?: "--", economyAvg?.let { "%.1f".format(it) } ?: "--",
            )
            Box(Modifier.weight(1f).fillMaxWidth().semantics { contentDescription = description }) {
                val points = series?.points.orEmpty()
                if (points.size < 2) {
                    QsText(stringResource(R.string.consumption_empty), 13.sp, Qs.Muted, modifier = Modifier.align(Alignment.Center))
                }
                // Read through state: a new sample must not restart a gesture in progress.
                val oldest by rememberUpdatedState(points.firstOrNull()?.at ?: now)
                val latest by rememberUpdatedState(now)
                val shownSpan by rememberUpdatedState(span)
                val maxSpan by rememberUpdatedState(maxOf(DEFAULT_SPAN, config.consumptionDays * DAY))
                ConsumptionChart(
                    series, from, to, config.batteryKwh.toDouble(), config.tankLitres.toDouble(),
                    Modifier.fillMaxSize().pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { chosenSpan = null; end = null })
                    }.pointerInput(Unit) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            val now = latest
                            val span = shownSpan
                            val width = size.width.toFloat().coerceAtLeast(1f)
                            val right = end ?: now
                            val left = right - span
                            // Zoom around the fingers: the time under them stays put.
                            val fraction = (centroid.x / width).coerceIn(0f, 1f)
                            val pivot = left + (span * fraction).toLong()
                            val nextSpan = (span / zoom).toLong().coerceIn(MIN_SPAN, maxSpan)
                            var nextRight = pivot + (nextSpan * (1 - fraction)).toLong()
                            nextRight -= (pan.x / width * nextSpan).toLong()
                            // At least a quarter of the window keeps showing data.
                            nextRight = nextRight.coerceIn(minOf(now, oldest + nextSpan / 4), now)
                            chosenSpan = nextSpan
                            // Back at the newest data: follow it again.
                            end = nextRight.takeIf { now - it > nextSpan / 100 }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun AverageChip(value: String?, unit: String, color: Color) {
    Row(
        Modifier.height(28.dp).clip(RoundedCornerShape(14.dp)).background(color.copy(alpha = 0.12f)).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(width = 12.dp, height = 3.dp).clip(RoundedCornerShape(2.dp)).background(color))
        QsText(value ?: "--", 13.sp, Qs.Text, FontWeight.Bold)
        QsText(unit, 11.sp, Qs.Muted)
    }
}

/** The semi-open drawer's version: the two rolling figures, electric over fuel. */
@Composable
fun ConsumptionTile(log: ConsumptionLog, config: QsConfig, modifier: Modifier = Modifier) {
    val series = rememberConsumption(log, config)
    val electric = series?.points?.lastOrNull { it.electric != null }?.electric
    val economy = series?.points?.lastOrNull { (it.kmPerL ?: 0.0) > 0 }?.kmPerL
    val e = electric?.let { "%.1f".format(it.coerceAtLeast(0.0)) } ?: "--"
    val f = economy?.let { "%.1f".format(it) } ?: "--"
    TileFrame(stringResource(R.string.desc_consumption, e, f), modifier) {
        Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
            TileFigure(e, "kWh/100", ChartColors.Electric)
            Box(Modifier.fillMaxWidth().height(1.dp).background(Qs.Hairline))
            TileFigure(f, "km/L", ChartColors.Economy)
        }
    }
}

@Composable
private fun TileFigure(value: String, unit: String, color: Color) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        QsText(value, 18.sp, color, FontWeight.Bold)
        QsText(unit, 9.sp, Qs.Muted)
    }
}

/** Round [v] up to a scale step people read easily (5, 10, 20, 25, 50...). */
private fun niceCeil(v: Double): Double {
    if (v <= 0) return 1.0
    var unit = 1.0
    while (unit * 10 < v) unit *= 10
    while (unit > v) unit /= 10
    return listOf(1.0, 2.0, 2.5, 5.0, 10.0).map { it * unit }.first { it >= v }
}

/** Above this span, consumption is drawn as bucket averages instead of per-sample rolling values. */
private const val BUCKET_ABOVE = 3 * DAY
private val BUCKETS = listOf(HOUR, 3 * HOUR, 6 * HOUR, 12 * HOUR, DAY, 2 * DAY, 7 * DAY)

/** Steps for the time axis; the smallest that keeps labels about [minGapPx] apart is used. */
private val TIME_STEPS = listOf(
    15 * 60_000L, 30 * 60_000L, HOUR, 3 * HOUR, 6 * HOUR, 12 * HOUR, DAY, 2 * DAY, 7 * DAY, 14 * DAY, 30 * DAY,
)

@Composable
private fun ConsumptionChart(
    series: ConsumptionSeries?,
    from: Long,
    to: Long,
    batteryKwh: Double,
    tankLitres: Double,
    modifier: Modifier,
) {
    val measurer = rememberTextMeasurer()
    val label = TextStyle(color = Qs.Muted, fontSize = 10.sp, fontWeight = FontWeight.Medium)
    val noData = stringResource(R.string.value_unknown)
    Canvas(modifier) {
        val points = series?.points.orEmpty()
        val leftGutter = 46.dp.toPx()
        val rightGutter = 40.dp.toPx()
        val bottomGutter = 18.dp.toPx()
        val top = 8.dp.toPx()
        val left = leftGutter
        val right = size.width - rightGutter
        val bottom = size.height - bottomGutter
        val mid = (top + bottom) / 2
        if (right <= left || bottom <= top) return@Canvas
        val span = (to - from).coerceAtLeast(1L).toFloat()
        fun x(t: Long) = left + (t - from) / span * (right - left)

        // What shows, plus one point past each edge so lines reach the border.
        val first = (points.indexOfFirst { it.at >= from } - 1).coerceAtLeast(0)
        val last = points.indexOfLast { it.at <= to }.let { if (it < 0) -1 else (it + 1).coerceAtMost(points.lastIndex) }
        val visible = if (last >= first && points.isNotEmpty()) points.subList(first, last + 1) else emptyList()
        val inside = visible.filter { it.at in from..to }
        // Zoomed out, consumption is averaged per bucket (about 10 px each); zoomed in, every sample's rolling value.
        val bucket = BUCKETS.firstOrNull { (right - left) * it / span >= 10.dp.toPx() } ?: BUCKETS.last()
        val consumptionPoints = if (to - from > BUCKET_ABOVE && series != null) {
            buckets(series.stretches, from - bucket, to + bucket, bucket)
        } else {
            visible
        }
        val consumptionInside = consumptionPoints.filter { it.at in from..to }

        val electricValues = consumptionInside.mapNotNull { p -> p.electric?.let { p.at to it.coerceAtLeast(0.0) } }
        val economyValues = consumptionInside.mapNotNull { p -> p.kmPerL?.takeIf { it > 0 }?.let { p.at to it } }
        // Each trend spans the data it was fitted to, not the empty part of the window.
        val electricTrend = electricValues.takeIf { it.size >= 2 }?.let { v -> trend(v, v.first().first, v.last().first)?.let { Triple(v.first().first, v.last().first, it) } }
        val economyTrend = economyValues.takeIf { it.size >= 2 }?.let { v -> trend(v, v.first().first, v.last().first)?.let { Triple(v.first().first, v.last().first, it) } }
        val electricMax = niceCeil(maxOf(MIN_ELECTRIC_SCALE, electricValues.maxOfOrNull { it.second } ?: 0.0, electricTrend?.let { maxOf(it.third.first, it.third.second) } ?: 0.0))
        val economyMax = niceCeil(maxOf(MIN_ECONOMY_SCALE, economyValues.maxOfOrNull { it.second } ?: 0.0, economyTrend?.let { maxOf(it.third.first, it.third.second) } ?: 0.0))
        val upper = mid - top
        val lower = bottom - mid
        fun yBattery(v: Double) = mid - (v / batteryKwh).toFloat().coerceIn(0f, 1f) * upper
        fun yFuel(v: Double) = mid + (v / tankLitres).toFloat().coerceIn(0f, 1f) * lower
        fun yElectric(v: Double) = mid - (v / electricMax).toFloat().coerceIn(0f, 1f) * upper
        fun yEconomy(v: Double) = mid + (v / economyMax).toFloat().coerceIn(0f, 1f) * lower

        // Grid: halves and full scale on both sides, the zero line brighter.
        listOf(top, (top + mid) / 2, (mid + bottom) / 2, bottom).forEach { y ->
            drawLine(ChartColors.Grid, Offset(left, y), Offset(right, y), 1.dp.toPx())
        }
        drawLine(ChartColors.Zero, Offset(left, mid), Offset(right, mid), 1.dp.toPx())

        // The fuel used for the scale: the tank, or litres burned when the car gives no tank level.
        val fuelScale = if (series?.fuelIsTank == false) niceCeil(visible.mapNotNull { it.fuelL }.maxOrNull() ?: 1.0) else tankLitres
        fun yFuelLevel(v: Double) = if (series?.fuelIsTank == false) mid + (v / fuelScale).toFloat().coerceIn(0f, 1f) * lower else yFuel(v)

        clipRect(left, top - 2.dp.toPx(), right, bottom + 2.dp.toPx()) {
            area(visible, { it.batteryKwh }, ::x, ::yBattery, mid, Brush.verticalGradient(listOf(ChartColors.BatteryFillTop, ChartColors.BatteryFillBase), top, mid))
            area(visible, { it.fuelL }, ::x, ::yFuelLevel, mid, Brush.verticalGradient(listOf(ChartColors.FuelFillBase, ChartColors.FuelFillBottom), mid, bottom))

            // Battery line, each stretch in the colour of its mode.
            val width = 2.5.dp.toPx()
            for (i in 1 until visible.size) {
                val a = visible[i - 1]; val b = visible[i]
                val ya = a.batteryKwh ?: continue
                val yb = b.batteryKwh ?: continue
                drawLine(ChartColors.battery(b.flow, b.gapBefore), Offset(x(a.at), yBattery(ya)), Offset(x(b.at), yBattery(yb)), width, StrokeCap.Round)
            }
            line(visible, { it.fuelL }, ::x, ::yFuelLevel, ChartColors.FuelLine, width)

            // Consumption lines: solid where measured, dotted across the stretches between (electric).
            outlined(consumptionPoints, { it.electric?.coerceAtLeast(0.0) }, ::x, ::yElectric, ChartColors.Electric, bridge = true)
            outlined(consumptionPoints, { it.kmPerL }, ::x, ::yEconomy, ChartColors.Economy, bridge = false)

            val dash = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))
            electricTrend?.let { (t0, t1, v) ->
                drawLine(ChartColors.ElectricTrend, Offset(x(t0), yElectric(v.first)), Offset(x(t1), yElectric(v.second)), 1.6.dp.toPx(), pathEffect = dash)
            }
            economyTrend?.let { (t0, t1, v) ->
                drawLine(ChartColors.EconomyTrend, Offset(x(t0), yEconomy(v.first)), Offset(x(t1), yEconomy(v.second)), 1.6.dp.toPx(), pathEffect = dash)
            }
        }

        // Axis labels: left = battery kWh up, fuel L down; right = kWh/100 km up, km/L down.
        fun text(s: String, at: Offset, color: Color, alignRight: Boolean, centerY: Boolean = true) {
            val layout = measurer.measure(s, label.copy(color = color))
            val dx = if (alignRight) -layout.size.width.toFloat() else 0f
            val dy = if (centerY) -layout.size.height / 2f else 0f
            drawText(layout, topLeft = Offset(at.x + dx, (at.y + dy).coerceIn(0f, maxOf(0f, size.height - layout.size.height))))
        }
        val pad = 6.dp.toPx()
        fun n(v: Double) = if (abs(v - v.roundToInt()) < 0.05) "${v.roundToInt()}" else "%.1f".format(v)
        val batteryLabel = ChartColors.battery(EnergyFlow.ELECTRIC, false)
        text("${n(batteryKwh)} kWh", Offset(left - pad, top), batteryLabel, alignRight = true)
        text(n(batteryKwh / 2), Offset(left - pad, (top + mid) / 2), batteryLabel, alignRight = true)
        text("0", Offset(left - pad, mid), Qs.Muted, alignRight = true)
        text(n(fuelScale / 2), Offset(left - pad, (mid + bottom) / 2), ChartColors.FuelLine, alignRight = true)
        text("${n(fuelScale)} L", Offset(left - pad, bottom), ChartColors.FuelLine, alignRight = true)
        text(n(electricMax), Offset(right + pad, top), ChartColors.Electric, alignRight = false)
        text(n(electricMax / 2), Offset(right + pad, (top + mid) / 2), ChartColors.Electric, alignRight = false)
        text(n(economyMax / 2), Offset(right + pad, (mid + bottom) / 2), ChartColors.Economy, alignRight = false)
        text(n(economyMax), Offset(right + pad, bottom), ChartColors.Economy, alignRight = false)

        // Time axis: local time, a step that leaves room for each label.
        val minGap = 72.dp.toPx()
        val step = TIME_STEPS.firstOrNull { (right - left) * it / span >= minGap } ?: TIME_STEPS.last()
        val zone = TimeZone.getDefault()
        val format = SimpleDateFormat(
            when {
                step < DAY -> if (to - from <= DAY) "HH:mm" else "EEE HH:mm"
                step < 7 * DAY -> "EEE d"
                else -> "d MMM"
            },
            Locale.getDefault(),
        )
        var t = from - Math.floorMod(from + zone.getOffset(from), step) + step
        while (t <= to) {
            val tx = x(t)
            drawLine(ChartColors.Grid, Offset(tx, top), Offset(tx, bottom), 1.dp.toPx())
            val layout = measurer.measure(format.format(Date(t)), label)
            if (tx - layout.size.width / 2 >= left && tx + layout.size.width / 2 <= right) {
                drawText(layout, topLeft = Offset(tx - layout.size.width / 2, bottom + 3.dp.toPx()))
            }
            t += step
        }
        if (points.isNotEmpty() && inside.isEmpty()) {
            val layout = measurer.measure(noData, label)
            drawText(layout, topLeft = Offset((left + right - layout.size.width) / 2, top))
        }
    }
}

/** A filled area between the zero line ([base]) and [value], broken where it is missing. */
private fun DrawScope.area(
    points: List<ChartPoint>, value: (ChartPoint) -> Double?, x: (Long) -> Float, y: (Double) -> Float, base: Float, brush: Brush,
) {
    var path: Path? = null
    var startX = 0f
    var lastX = 0f
    fun close() {
        path?.let { it.lineTo(lastX, base); it.lineTo(startX, base); it.close(); drawPath(it, brush) }
        path = null
    }
    points.forEach { p ->
        val v = value(p)
        if (v == null) { close(); return@forEach }
        val px = x(p.at)
        val current = path
        if (current == null) {
            path = Path().apply { moveTo(px, base); lineTo(px, y(v)) }
            startX = px
        } else {
            current.lineTo(px, y(v))
        }
        lastX = px
    }
    close()
}

/** A plain polyline through [value], broken where it is missing. */
private fun DrawScope.line(
    points: List<ChartPoint>, value: (ChartPoint) -> Double?, x: (Long) -> Float, y: (Double) -> Float, color: Color, width: Float,
) {
    val path = Path()
    var open = false
    points.forEach { p ->
        val v = value(p)
        if (v == null) { open = false; return@forEach }
        if (open) path.lineTo(x(p.at), y(v)) else path.moveTo(x(p.at), y(v))
        open = true
    }
    drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/**
 * A line with a dark outline so it reads over the filled areas. Missing values break it; with
 * [bridge], a dotted line joins the measured stretches across the gaps.
 */
private fun DrawScope.outlined(
    points: List<ChartPoint>, value: (ChartPoint) -> Double?, x: (Long) -> Float, y: (Double) -> Float, color: Color, bridge: Boolean,
) {
    val solid = Path()
    val dotted = Path()
    var open = false
    var lastMeasured: Offset? = null
    points.forEach { p ->
        val v = value(p)
        if (v == null || (open && p.gapBefore)) {
            open = false
            if (v == null) return@forEach
        }
        val at = Offset(x(p.at), y(v))
        if (open) {
            solid.lineTo(at.x, at.y)
        } else {
            solid.moveTo(at.x, at.y)
            lastMeasured?.let { if (bridge) { dotted.moveTo(it.x, it.y); dotted.lineTo(at.x, at.y) } }
        }
        open = true
        lastMeasured = at
    }
    val w = 2.dp.toPx()
    drawPath(solid, ChartColors.Outline, style = Stroke(w + 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(solid, color, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
    if (bridge) {
        val dots = PathEffect.dashPathEffect(floatArrayOf(0.1f, 5.dp.toPx()))
        drawPath(dotted, color.copy(alpha = 0.8f), style = Stroke(w, cap = StrokeCap.Round, pathEffect = dots))
    }
}
