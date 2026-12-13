package com.carlosrpg.cherry.quicksettings.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.util.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carlosrpg.cherry.quicksettings.R
import com.carlosrpg.cherry.quicksettings.trip.LiveTrip
import com.carlosrpg.cherry.quicksettings.trip.Trip
import com.carlosrpg.cherry.quicksettings.trip.TripRecorder
import com.carlosrpg.cherry.quicksettings.trip.TripSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * The trips card, two columns wide. The trips are a deck lying sideways: one card in front with the route
 * on the map beside its numbers, older trips stacked behind it to the left and newer ones to the right.
 * The deck scrolls under the finger and flings like a list; a tap on a peeking card or on the date scale
 * underneath brings that trip forward. The trip being
 * recorded is only a mark in the header. Read-only, apart from deleting a trip (second tap) and the
 * trip settings.
 */
@Composable
fun TripsCard(recorder: TripRecorder, shown: Int, modifier: Modifier = Modifier) {
    // Each opening of the drawer starts on the trips, not on the settings.
    var settingsOpen by remember(shown) { mutableStateOf(false) }
    val live by recorder.live.collectAsState()
    QsCard(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CardLabel(stringResource(R.string.trips_title))
            ExperimentalTag()
            live?.let { RecordingMark(it) }
            Spacer(Modifier.weight(1f))
            GlassButton(
                if (settingsOpen) Icons.Close else Icons.Tune, stringResource(R.string.trips_settings), { settingsOpen = !settingsOpen },
                size = 30.dp, iconSize = 14.dp,
            )
        }
        if (settingsOpen) TripSettingsPanel(recorder) else TripPages(recorder, shown)
    }
}

/** A red dot that breathes while driving (grey while parked), with the distance and time so far. */
@Composable
private fun RecordingMark(live: LiveTrip) {
    val locale = locale()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(live.startMs) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val pulse by rememberInfiniteTransition(label = "rec").animateFloat(0.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "rec")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).alpha(if (live.parked) 1f else pulse).clip(CircleShape).background(if (live.parked) Qs.Muted else Qs.EnergyCritical))
        val state = stringResource(if (live.parked) R.string.trips_parked else R.string.trips_recording)
        QsText("$state · ${km(live.distanceKm, locale)} · ${tripDuration(now - live.startMs)}", 12.sp, Qs.TextSoft)
    }
}

@Composable
private fun ColumnScope.TripPages(recorder: TripRecorder, shown: Int) {
    val newestFirst by recorder.store.trips.collectAsState()
    val settings by recorder.store.settings.collectAsState()
    if (newestFirst.isEmpty()) {
        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.trips_empty), color = Qs.Muted, fontSize = 14.sp)
            GlassButton(Icons.Trip, stringResource(R.string.trips_add_samples), recorder::addSamples, label = stringResource(R.string.trips_add_samples), size = 44.dp)
        }
        return
    }
    // Time runs left to right; each opening of the drawer starts on the newest trip.
    val trips = remember(newestFirst) { newestFirst.asReversed() }
    val scope = rememberCoroutineScope()
    // The trip in front, as a fraction while the deck moves.
    val pos = remember { Animatable(trips.lastIndex.toFloat()) }
    LaunchedEffect(shown, trips.size) { pos.snapTo(trips.lastIndex.toFloat()) }
    val last = trips.lastIndex.toFloat()
    fun goTo(i: Int, velocity: Float = 0f) {
        scope.launch { pos.animateTo(i.coerceIn(0, trips.lastIndex).toFloat(), spring(stiffness = Spring.StiffnessMediumLow), velocity) }
    }
    fun scrubTo(p: Float) {
        scope.launch { pos.snapTo(p.coerceIn(0f, last)) }
    }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp)) {
        val cardWidth = maxWidth - STACK_PEEK * STACK_LAYERS * 2
        val density = LocalDensity.current
        val stepPx = with(density) { cardWidth.toPx() } * STEP_SHARE
        val peekPx = with(density) { STACK_PEEK.toPx() }
        Box(
            // Consumes the horizontal drag, so the open drawer's swipe-to-close doesn't take it.
            Modifier.fillMaxSize().pointerInput(trips.size, stepPx) {
                val velocity = VelocityTracker()
                fun release() {
                    // A fling carries on like a scrolled list, then settles on the nearest card.
                    val v = -velocity.calculateVelocity().x / stepPx
                    goTo(exponentialDecay<Float>().calculateTargetValue(pos.value, v).roundToInt(), v)
                }
                detectHorizontalDragGestures(
                    onDragStart = { velocity.resetTracking() },
                    onDragEnd = ::release,
                    onDragCancel = ::release,
                ) { change, dx ->
                    change.consume()
                    velocity.addPosition(change.uptimeMillis, change.position)
                    scrubTo(pos.value - dx / stepPx)
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            val p = pos.value
            val front = p.roundToInt()
            // Farthest first, so the nearer cards draw over them.
            ((floor(p).toInt() - STACK_LAYERS - 1)..(ceil(p).toInt() + STACK_LAYERS + 1))
                .filter { it in trips.indices }
                .sortedByDescending { abs(it - p) }
                .forEach { i ->
                    key(trips[i].id) {
                        StackedCard(
                            i, pos, cardWidth, stepPx, peekPx,
                            onTap = if (i == front) null else ({ goTo(i) }),
                        ) {
                            // Only a card on its way to or from the front shows its trip; the rest are plain backs.
                            if (abs(i - p) < 1f) TripPage(recorder, trips[i], settings)
                        }
                    }
                }
        }
    }
    DateScale(trips, { pos.value }, ::scrubTo, { goTo(pos.value.roundToInt()) }, { goTo(it) }, Modifier.fillMaxWidth().padding(top = 6.dp, start = 6.dp, end = 6.dp))
}

/**
 * One card of the deck. The front card follows the finger: it slides out to the side by half a step
 * while the next one slides out the other way, they swap over and tuck back in, so every card under the
 * finger moves with it. Behind the front, cards stack outward a peek apart (older left, newer right),
 * each a little shorter and darker, like a fanned deck seen from above.
 */
@Composable
private fun StackedCard(i: Int, pos: Animatable<Float, *>, width: Dp, stepPx: Float, peekPx: Float, onTap: (() -> Unit)?, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier.width(width).fillMaxHeight()
            .graphicsLayer {
                val d = i - pos.value
                val a = abs(d)
                translationX = sign(d) * when {
                    a <= 0.5f -> a * stepPx
                    a <= 1f -> lerp(0.5f * stepPx, peekPx, (a - 0.5f) * 2)
                    else -> peekPx * a.coerceAtMost(STACK_LAYERS + 1f)
                }
                scaleY = 1f - STACK_SHRINK * a.coerceAtMost(STACK_LAYERS + 1f)
                alpha = (STACK_LAYERS + 1 - a).coerceIn(0f, 1f)
                shadowElevation = 8.dp.toPx()
                this.shape = shape
                clip = true
            }
            .drawWithContent {
                drawContent()
                val d = i - pos.value
                val a = abs(d)
                val back = a.coerceAtMost(1f)
                // The trip fades into a plain card back as it moves behind, shaded toward the card in front of it.
                drawRect(CARD_BACK, alpha = back)
                val shade = listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent)
                drawRect(Brush.horizontalGradient(if (d > 0) shade else shade.reversed()), alpha = back)
                drawRect(Color.Black, alpha = (a * 0.12f).coerceAtMost(0.4f))
                drawRoundRect(Qs.Hairline, cornerRadius = CornerRadius(18.dp.toPx()), style = Stroke(1.dp.toPx()))
            }
            .then(if (onTap != null) Modifier.pointerInput(i) { detectTapGestures { onTap() } } else Modifier),
    ) { content() }
}

private val STACK_PEEK = 22.dp
private val CARD_BACK = Color(0xFF232833)
private const val STACK_LAYERS = 2
private const val STACK_SHRINK = 0.09f
/** How far the finger moves the deck by one card, as a share of the card's width. */
private const val STEP_SHARE = 0.3f

/**
 * The scrollbar: a date scale from the first trip (or four weeks back) to today, a tiny tick per day, a taller one per week
 * and the tallest per month, with a dot per trip. The ticks swell around the trip in front, whose date is
 * written above its marker. Dragging along it moves the deck; a tap jumps to that date's trip.
 */
@Composable
private fun DateScale(trips: List<Trip>, position: () -> Float, onScrub: (Float) -> Unit, onRelease: () -> Unit, onTap: (Int) -> Unit, modifier: Modifier) {
    val locale = locale()
    val measurer = rememberTextMeasurer()
    val scale = remember(trips, locale) { TimeScale(trips, System.currentTimeMillis(), locale) }
    val dayFormat = remember(locale) { SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMM"), locale) }
    val monthStyle = TextStyle(color = Qs.Muted, fontSize = 9.sp)
    val selectedStyle = TextStyle(color = Qs.Route, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    Canvas(
        modifier.height(50.dp)
            .pointerInput(scale) { detectTapGestures { onTap(scale.positionAt(it.x / size.width).roundToInt()) } }
            .pointerInput(scale) {
                detectHorizontalDragGestures(
                    onDragStart = { onScrub(scale.positionAt(it.x / size.width)) },
                    onDragEnd = onRelease,
                    onDragCancel = onRelease,
                ) { change, _ ->
                    change.consume()
                    onScrub(scale.positionAt(change.position.x / size.width))
                }
            },
    ) {
        val w = size.width
        val baseY = size.height - 14.dp.toPx()
        val sel = scale.fractionAt(position()) * w
        val reach = 36.dp.toPx()
        val dayGap = w * scale.dayFraction
        val minGap = 3.dp.toPx()
        drawLine(Qs.Hairline, Offset(0f, baseY), Offset(w, baseY), 1.dp.toPx())
        var labelEnd = -1f
        scale.ticks.forEach { tick ->
            if (tick.kind == TICK_DAY && dayGap < minGap || tick.kind == TICK_WEEK && dayGap * 7 < minGap) return@forEach
            val x = tick.fraction * w
            // Swells near the selection, like a magnifier passing over the ruler.
            val near = exp(-((x - sel) / reach).let { it * it })
            val h = TICK_HEIGHT[tick.kind].dp.toPx() * (1 + 0.9f * near)
            drawLine(
                Qs.Text.copy(alpha = (TICK_ALPHA[tick.kind] + 0.45f * near).coerceAtMost(1f)),
                Offset(x, baseY), Offset(x, baseY - h), (if (tick.kind == TICK_DAY) 1f else 1.5f).dp.toPx() * (1 + 0.8f * near),
            )
            tick.label?.let {
                val text = measurer.measure(it, monthStyle)
                if (x > labelEnd) {
                    drawText(text, topLeft = Offset(x + 2.dp.toPx(), baseY + 2.dp.toPx()))
                    labelEnd = x + text.size.width + 6.dp.toPx()
                }
            }
        }
        scale.tripFractions.forEach { drawCircle(Qs.Route.copy(alpha = 0.7f), 2.dp.toPx(), Offset(it * w, baseY)) }
        drawLine(Qs.Route, Offset(sel, baseY + 4.dp.toPx()), Offset(sel, baseY - 28.dp.toPx()), 2.5f.dp.toPx(), StrokeCap.Round)
        val label = measurer.measure(dayFormat.format(Date(scale.timeAt(position()))), selectedStyle)
        drawText(label, topLeft = Offset((sel - label.size.width / 2f).coerceIn(0f, w - label.size.width), 0f))
    }
}

private const val TICK_DAY = 0
private const val TICK_WEEK = 1
private const val TICK_MONTH = 2
private val TICK_HEIGHT = floatArrayOf(5f, 10f, 16f)
private val TICK_ALPHA = floatArrayOf(0.3f, 0.5f, 0.75f)
/** The scale always covers at least this much, so a few recent trips still sit on weeks and a month. */
private const val MIN_SPAN_DAYS = 28

/**
 * Time from the first trip's day to the end of today, laid out as fractions of the bar. A deck position
 * between two cards maps to a time between their trips, and back, so the marker glides as the deck moves.
 */
internal class TimeScale(trips: List<Trip>, now: Long, locale: Locale) {
    class Tick(val fraction: Float, val kind: Int, val label: String?)

    private val times = trips.map { it.startMs }
    private val start: Long
    private val end: Long
    val ticks: List<Tick>
    val dayFraction: Float

    init {
        val cal = Calendar.getInstance(locale)
        cal.timeInMillis = minOf(times.minOrNull() ?: now, now - MIN_SPAN_DAYS * 86_400_000L)
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        start = cal.timeInMillis
        val stop = maxOf(now, times.maxOrNull() ?: now)
        val month = SimpleDateFormat("MMM", locale)
        val year = SimpleDateFormat("yyyy", locale)
        val days = mutableListOf<Pair<Long, Int>>()
        val labels = mutableListOf<String?>()
        while (cal.timeInMillis <= stop) {
            val kind = when {
                cal.get(Calendar.DAY_OF_MONTH) == 1 -> TICK_MONTH
                cal.get(Calendar.DAY_OF_WEEK) == cal.firstDayOfWeek -> TICK_WEEK
                else -> TICK_DAY
            }
            days += cal.timeInMillis to kind
            labels += if (kind == TICK_MONTH) (if (cal.get(Calendar.MONTH) == Calendar.JANUARY) year else month).format(cal.time) else null
            cal.add(Calendar.DAY_OF_MONTH, 1)
        }
        end = cal.timeInMillis
        ticks = days.mapIndexed { i, (t, kind) -> Tick(fraction(t), kind, labels[i]) }
        dayFraction = 1f / days.size.coerceAtLeast(1)
    }

    val tripFractions: List<Float> = times.map { fraction(it) }

    private fun fraction(t: Long) = ((t - start).toDouble() / (end - start)).toFloat()

    /** The time at a deck position: a trip's start, or between two of them. */
    fun timeAt(position: Float): Long {
        if (times.isEmpty()) return start
        val i = floor(position).toInt().coerceIn(0, times.lastIndex)
        val j = (i + 1).coerceAtMost(times.lastIndex)
        return times[i] + ((times[j] - times[i]) * (position - i).coerceIn(0f, 1f)).toLong()
    }

    fun fractionAt(position: Float) = fraction(timeAt(position))

    /** The deck position for a point on the bar: before the first trip is the first, after the last the last. */
    fun positionAt(fraction: Float): Float {
        if (times.size < 2) return 0f
        val t = start + ((end - start) * fraction.coerceIn(0f, 1f)).toLong()
        val j = times.indexOfFirst { it > t }
        return when (j) {
            -1 -> times.lastIndex.toFloat()
            0 -> 0f
            else -> j - 1 + (t - times[j - 1]).toFloat() / (times[j] - times[j - 1]).coerceAtLeast(1)
        }
    }
}

/**
 * One trip in three columns: the route on the map; electricity and fuel in the middle of the card; time
 * and speed beside them. When and where, the distance, the cost and delete run across the top of the two.
 */
@Composable
private fun TripPage(recorder: TripRecorder, listed: Trip, settings: TripSettings) {
    val locale = locale()
    // The list carries a thinned route; the full one is read from disk for the map.
    val trip by produceState(listed, listed.id) { value = recorder.store.full(listed.id) ?: listed }
    Row(
        Modifier.fillMaxSize().background(Color(0xFF161A22)).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (trip.path.size >= 2) {
            TripMap(trip.path, Modifier.weight(0.8f).fillMaxHeight(), stringResource(R.string.trips_map_attribution))
        } else {
            Box(Modifier.weight(0.8f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(Color(0xFF1A1D24)), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.trips_no_route), color = Qs.Muted, fontSize = 13.sp)
            }
        }
        Column(Modifier.weight(2.3f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QsText(dateTime(trip.startMs, locale), 15.sp, weight = FontWeight.SemiBold)
                        if (trip.sample) SampleTag()
                    }
                    QsText(route(trip), 13.sp, Qs.Muted)
                }
                QsText(km(trip.distanceKm, locale), 17.sp, weight = FontWeight.Bold)
                trip.cost(settings)?.let { QsText(money(it, locale), 15.sp, Qs.TextSoft, FontWeight.SemiBold) }
                DeleteButton { recorder.delete(trip.id) }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Qs.Hairline))
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                KeyFigures(trip, settings, locale, Modifier.weight(1.3f).fillMaxHeight())
                OtherFigures(trip, Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()))
            }
        }
    }
}

/**
 * Electricity and fuel, one row each: the consumption large in the source's colour, what the trip spent
 * beside it, a bar for the share of the battery or tank it used (of the capacities in the settings), and the distance driven on that source.
 */
@Composable
private fun KeyFigures(trip: Trip, settings: TripSettings, locale: Locale, modifier: Modifier) {
    val none = "—"
    val est = if (trip.energyEstimated) "≈ " else ""
    val kmPerL = trip.fuelL?.takeIf { it > 0 && trip.distanceKm >= Trip.MIN_RATE_KM }?.let { trip.distanceKm / it }
    val socUsed = trip.batteryUsedPct(settings)
    val fuelUsed = trip.tankUsedPct(settings)
    val battery = socUsed?.let {
        // A plug-in hybrid can end with more charge than it started with, charged by the engine.
        if (it >= 0) stringResource(R.string.trip_battery_used, it) else stringResource(R.string.trip_battery_gained, -it)
    }
    val tank = fuelUsed?.takeIf { it >= 0 }?.let { stringResource(R.string.trip_tank_used, it) }
    val electricKm = trip.electricKm?.let { stringResource(R.string.trip_km_electric, km(it, locale)) }
    val engineKm = trip.engineKm?.let { stringResource(R.string.trip_km_engine, km(it, locale)) }
    val out = trip.batteryOutKwh
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // With the battery's own split, the electricity bar is its balance: what was used, and what braking
        // and the engine put back, as shares of what the battery delivered. Without it, the share of the battery.
        if (out != null && out > 0) {
            val regen = trip.regenKwh ?: 0.0
            val engine = trip.engineChargeKwh ?: 0.0
            SourceRow(
                Qs.Energy, trip.energyPer100?.let { number(it, 1, locale) } ?: none, "kWh/100km", trip.energyKwh?.let { kwh(it, false, locale) },
                weight = 1.2f,
                bar = {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        listOf((out - regen - engine).coerceAtLeast(0.0) to Qs.Energy, regen to REGEN, engine to Qs.Fuel)
                            .filter { it.first > 0 }
                            .forEach { (kwh, c) -> Box(Modifier.weight((kwh / out).toFloat()).fillMaxHeight().background(c)) }
                    }
                },
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    QsText(stringResource(R.string.trip_of_out, number(out, 2, locale)), 11.sp, Qs.Muted)
                    QsText(stringResource(R.string.trip_regen_back, number(regen, 2, locale)), 11.sp, REGEN)
                    QsText(stringResource(R.string.trip_engine_back, number(engine, 2, locale)), 11.sp, Qs.Fuel)
                }
            }
        } else {
            SourceRow(
                Qs.Energy, trip.energyPer100?.let { est + number(it, 1, locale) } ?: none, "kWh/100km",
                trip.energyKwh?.let { est + kwh(it, false, locale) },
                bar = { ShareBar(socUsed, Qs.Energy) },
            ) { Caption(listOfNotNull(battery, electricKm).joinToString(" · ")) }
        }
        SourceRow(
            Qs.Fuel, kmPerL?.let { number(it, 1, locale) } ?: none, "km/L", trip.fuelL?.let { litres(it, locale) },
            bar = { ShareBar(fuelUsed, Qs.Fuel) },
        ) { Caption(listOfNotNull(tank, engineKm).joinToString(" · ")) }
    }
}

/** Energy braking put back into the battery: a pale green, between the battery's and the route's. */
private val REGEN = Color(0xFF7FD4C1)

@Composable
private fun ShareBar(pct: Int?, color: Color) {
    pct?.let { Box(Modifier.fillMaxWidth((it / 100f).coerceIn(0f, 1f)).fillMaxHeight().background(color)) }
}

@Composable
private fun Caption(text: String) {
    if (text.isNotEmpty()) QsText(text, 11.sp, Qs.Muted)
}

/** One energy source: its consumption large in its colour, what the trip spent beside it, a bar, and a caption. */
@Composable
private fun ColumnScope.SourceRow(
    color: Color, value: String, unit: String, spent: String?, weight: Float = 1f,
    bar: @Composable () -> Unit, caption: @Composable () -> Unit,
) {
    Row(Modifier.weight(weight).fillMaxWidth()) {
        Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(color))
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
            Row(verticalAlignment = Alignment.Bottom) {
                QsText(value, 24.sp, color, FontWeight.Bold)
                QsText(" $unit", 12.sp, Qs.Muted, modifier = Modifier.padding(bottom = 4.dp))
                Spacer(Modifier.weight(1f))
                spent?.let { QsText(it, 15.sp, weight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 3.dp)) }
            }
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x14FFFFFF))) { bar() }
            caption()
        }
    }
}

/** Time and speed, then the battery's charge at the start and the end, as label-and-value lines. */
@Composable
private fun OtherFigures(trip: Trip, modifier: Modifier) {
    val lines = buildList {
        add(R.string.trip_duration to tripDuration(trip.durationMs))
        add(R.string.trip_driving_time to tripDuration(trip.drivingMs))
        trip.avgSpeedKmh?.let { add(R.string.trip_avg_speed to "$it km/h") }
        trip.maxSpeedKmh?.let { add(R.string.trip_max_speed to "$it km/h") }
        if (trip.socStart != null && trip.socEnd != null) add(R.string.trip_battery to "${trip.socStart}% → ${trip.socEnd}%")
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
        lines.forEach { (label, value) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                QsText(stringResource(label), 12.sp, Qs.Muted, modifier = Modifier.weight(1f))
                QsText(value, 14.sp, weight = FontWeight.SemiBold)
            }
        }
    }
}

/** A small "experimental" mark for a widget still being tried on the car. */
@Composable
fun ExperimentalTag() = Text(
    stringResource(R.string.widget_experimental).uppercase(), color = Qs.Warm, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1,
    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Qs.Warm.copy(alpha = 0.15f)).padding(horizontal = 6.dp, vertical = 1.dp),
)

@Composable
private fun SampleTag() = Text(
    stringResource(R.string.trip_sample), color = Qs.Fuel, fontSize = 10.sp, fontWeight = FontWeight.Bold,
    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Qs.Fuel.copy(alpha = 0.15f)).padding(horizontal = 6.dp, vertical = 1.dp),
)

@Composable
private fun route(trip: Trip): String {
    val unknown = stringResource(R.string.trips_unknown_place)
    return "${trip.start?.short?.ifBlank { null } ?: unknown} → ${trip.end?.short?.ifBlank { null } ?: unknown}"
}

/** Deleting asks for a second tap; the confirmation lapses after a few seconds. */
@Composable
private fun DeleteButton(onDelete: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(4_000)
            armed = false
        }
    }
    val text = stringResource(if (armed) R.string.trip_delete_confirm else R.string.trip_delete)
    GlassButton(
        Icons.Close, text, { if (armed) onDelete() else armed = true },
        label = if (armed) text else null,
        tint = if (armed) Qs.EnergyCritical else Qs.Muted,
        background = if (armed) Qs.EnergyCritical.copy(alpha = 0.22f) else Qs.Button,
        size = 36.dp, iconSize = 14.dp,
    )
}

@Composable
private fun ColumnScope.TripSettingsPanel(recorder: TripRecorder) {
    val settings by recorder.store.settings.collectAsState()
    val locale = locale()
    Column(Modifier.weight(1f).fillMaxWidth().padding(top = 10.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QsText(stringResource(R.string.trips_end_after), 15.sp, modifier = Modifier.weight(1f))
            TripSettings.END_AFTER_CHOICES.forEach { minutes ->
                val selected = settings.endAfterMinutes == minutes
                GlassButton(
                    null, "$minutes",
                    { recorder.store.updateSettings { it.copy(endAfterMinutes = minutes) } },
                    label = if (minutes == 0) stringResource(R.string.trips_end_at_once) else stringResource(R.string.trips_minutes, minutes),
                    tint = if (selected) Qs.Route else Qs.Text,
                    background = if (selected) Qs.Route.copy(alpha = 0.18f) else Qs.Button,
                    size = 44.dp,
                )
            }
        }
        PriceStepper(stringResource(R.string.trips_fuel_price), settings.fuelPrice, FUEL_PRICE_STEP, locale) { p -> recorder.store.updateSettings { it.copy(fuelPrice = p) } }
        PriceStepper(stringResource(R.string.trips_energy_price), settings.energyPrice, ENERGY_PRICE_STEP, locale) { p -> recorder.store.updateSettings { it.copy(energyPrice = p) } }
        PriceStepper(stringResource(R.string.trips_tank), settings.tankL, 1.0, locale, { litres(it, locale) }) { v -> v?.let { recorder.store.updateSettings { s -> s.copy(tankL = v) } } }
        PriceStepper(stringResource(R.string.trips_battery), settings.batteryKwh, 0.1, locale, { kwh(it, false, locale) }) { v -> v?.let { recorder.store.updateSettings { s -> s.copy(batteryKwh = v) } } }
        val hasSamples = recorder.store.trips.collectAsState().value.any { it.sample }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            recorder.live.collectAsState().value?.let {
                GlassButton(Icons.Stop, stringResource(R.string.trips_end_now), recorder::endNow, label = stringResource(R.string.trips_end_now), size = 44.dp, tint = Qs.EnergyCritical)
            }
            GlassButton(Icons.Trip, stringResource(R.string.trips_add_samples), recorder::addSamples, label = stringResource(R.string.trips_add_samples), size = 44.dp)
            if (hasSamples) GlassButton(Icons.Close, stringResource(R.string.trips_remove_samples), recorder::removeSamples, label = stringResource(R.string.trips_remove_samples), size = 44.dp, tint = Qs.EnergyCritical)
        }
    }
}

private const val FUEL_PRICE_STEP = 0.05
private const val ENERGY_PRICE_STEP = 0.01

/** − and + by [step], and by ten steps; below the first step it is "not set". No keyboard: the drawer floats over other apps. */
@Composable
private fun PriceStepper(label: String, value: Double?, step: Double, locale: Locale, format: (Double) -> String = { money(it, locale) }, onChange: (Double?) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QsText(label, 15.sp, modifier = Modifier.weight(1f))
        fun next(by: Int) = ((value ?: 0.0) + by * step).let { if (it < step / 2) null else (it / step).roundToInt() * step }
        GlassButton(null, "−10", { onChange(next(-10)) }, label = "−10", size = 44.dp)
        GlassButton(Icons.Minus, "−", { onChange(next(-1)) }, size = 44.dp)
        QsText(value?.let(format) ?: stringResource(R.string.trips_price_unset), 16.sp, weight = FontWeight.SemiBold, modifier = Modifier.width(110.dp))
        GlassButton(Icons.Plus, "+", { onChange(next(1)) }, size = 44.dp)
        GlassButton(null, "+10", { onChange(next(10)) }, label = "+10", size = 44.dp)
    }
}

/** The half drawer's tile: the route glyph, and the trip in progress or else the last trip's distance. */
@Composable
fun TripTile(recorder: TripRecorder, modifier: Modifier = Modifier) {
    val live by recorder.live.collectAsState()
    val last = recorder.store.trips.collectAsState().value.firstOrNull()
    val locale = locale()
    val label = (live?.distanceKm ?: last?.distanceKm)?.let { km(it, locale) } ?: "—"
    val driving = live?.parked == false
    TileFrame(stringResource(R.string.desc_trips, label), modifier) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            QsIcon(Icons.Trip, if (driving) Qs.EnergyCritical else Qs.Route, 34.dp)
            Text(label, color = Qs.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun locale(): Locale = LocalConfiguration.current.locales[0]

private fun number(value: Double, decimals: Int, locale: Locale) = String.format(locale, "%.${decimals}f", value)
private fun km(value: Double, locale: Locale) = "${number(value, 1, locale)} km"
private fun litres(value: Double, locale: Locale) = "${number(value, 2, locale)} L"
private fun kwh(value: Double, estimated: Boolean, locale: Locale) = "${if (estimated) "≈ " else ""}${number(value, 2, locale)} kWh"

private fun money(value: Double, locale: Locale): String =
    NumberFormat.getCurrencyInstance(locale).apply { maximumFractionDigits = 2; minimumFractionDigits = 2 }.format(value)

private fun dateTime(ms: Long, locale: Locale): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(ms))

/** "1h 07min", as the car's trip computer shows it. */
fun tripDuration(ms: Long): String {
    val minutes = (ms.coerceAtLeast(0) / 60_000).toInt()
    return "${minutes / 60}h ${"%02d".format(minutes % 60)}min"
}
