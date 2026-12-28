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
import androidx.compose.ui.unit.TextUnit
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carlosrpg.cherry.quicksettings.R
import com.carlosrpg.cherry.quicksettings.trip.Estimate
import com.carlosrpg.cherry.quicksettings.trip.LiveTrip
import com.carlosrpg.cherry.quicksettings.trip.Trip
import com.carlosrpg.cherry.quicksettings.trip.TripChecks
import com.carlosrpg.cherry.quicksettings.trip.TripRecorder
import com.carlosrpg.cherry.quicksettings.trip.TripSettings
import com.carlosrpg.cherry.quicksettings.trip.energyByCharge
import com.carlosrpg.cherry.quicksettings.trip.energyByTripBAverage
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
fun TripsCard(recorder: TripRecorder, shown: Int, onOpen: (Trip) -> Unit, modifier: Modifier = Modifier) {
    // Each opening of the drawer starts on the trips, not on the settings.
    var settingsOpen by remember(shown) { mutableStateOf(false) }
    val live by recorder.live.collectAsState()
    BoxWithConstraints(modifier) {
        // A short card (a small landscape screen): the deck takes the header's and the date scale's room, the header
        // shrinks to a strip of buttons down the side.
        val compact = maxHeight < COMPACT_CARD
        val settingsButton = @Composable {
            GlassButton(
                if (settingsOpen) Icons.Close else Icons.Tune, stringResource(R.string.trips_settings), { settingsOpen = !settingsOpen },
                size = 30.dp, iconSize = 14.dp,
            )
        }
        QsCard(Modifier.fillMaxSize(), padding = if (compact) 8.dp else 18.dp) {
            if (compact) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        if (settingsOpen) TripSettingsPanel(recorder) else TripPages(recorder, shown.toLong(), onOpen, compact = true) { t, settings -> TripPage(recorder, t, settings) }
                    }
                    Column(Modifier.fillMaxHeight(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                        settingsButton()
                        live?.let { RecordingMark(it, dotOnly = true) }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CardLabel(stringResource(R.string.trips_title))
                    ExperimentalTag()
                    live?.let { RecordingMark(it) }
                    Spacer(Modifier.weight(1f))
                    settingsButton()
                }
                if (settingsOpen) TripSettingsPanel(recorder) else TripPages(recorder, shown.toLong(), onOpen, compact = false) { t, settings -> TripPage(recorder, t, settings) }
            }
        }
    }
}

/** The popup's height cap: its header, a detail card and the date scale, with a little room to spare. */
private val POPUP_MAX_HEIGHT = 560.dp
/** Below this the card has no room for its header, the deck and the date scale together. */
private val COMPACT_CARD = 300.dp
/** Below this a trip's page drops the captions and puts time and speed in one line under the figures. */
private val COMPACT_PAGE = 210.dp

/**
 * A trip held down on the card, large over the drawer: the same deck and date scale, starting on that trip,
 * with each card in the detailed layout ([TripDetail]). A tap outside the panel or on the close button puts
 * it away; it closes by itself once no trip is left.
 */
@Composable
fun TripPopup(recorder: TripRecorder, trip: Trip, onClose: () -> Unit) {
    val empty = recorder.store.trips.collectAsState().value.isEmpty()
    LaunchedEffect(empty) { if (empty) onClose() }
    if (empty) return
    val shape = RoundedCornerShape(Qs.TileRadius)
    val noRipple = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxSize().clip(RoundedCornerShape(Qs.DrawerRadius)).background(Color(0xB3000000))
            .clickable(interactionSource = noRipple, indication = null, onClick = onClose)
            .padding(16.dp),
        Alignment.Center,
    ) {
        Column(
            // Taps on the panel stay on it. As tall as the content needs, centred: a portrait drawer is far taller.
            Modifier.fillMaxWidth().heightIn(max = POPUP_MAX_HEIGHT).fillMaxHeight().clip(shape).background(Color(0xFF151C28)).border(1.dp, Qs.Hairline, shape)
                .clickable(interactionSource = noRipple, indication = null) {}
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CardLabel(stringResource(R.string.trips_title))
                Spacer(Modifier.weight(1f))
                GlassButton(Icons.Close, stringResource(R.string.close), onClose)
            }
            TripPages(recorder, trip.id, onOpen = null, compact = false) { t, settings ->
                Column(Modifier.fillMaxSize().background(Color(0xFF151C28)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TripDetail(recorder, t, settings)
                }
            }
        }
    }
}

/** A red dot that breathes while driving (grey while parked), with the trip's electric and fuel consumption so far. */
@Composable
private fun RecordingMark(live: LiveTrip, dotOnly: Boolean = false) {
    val locale = locale()
    val state = stringResource(if (live.parked) R.string.trips_parked else R.string.trips_recording)
    val pulse by rememberInfiniteTransition(label = "rec").animateFloat(0.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "rec")
    if (dotOnly) {
        Box(Modifier.size(10.dp).alpha(if (live.parked) 1f else pulse).clip(CircleShape).background(if (live.parked) Qs.Muted else Qs.EnergyCritical))
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.size(8.dp).alpha(if (live.parked) 1f else pulse).clip(CircleShape).background(if (live.parked) Qs.Muted else Qs.EnergyCritical)
                .semantics { contentDescription = state },
        )
        // Under half a kilometre the rates are noise: the dot alone.
        if (live.distanceKm < Trip.MIN_RATE_KM) return@Row
        QsIcon(Icons.BatteryBolt, Qs.Energy, 14.dp)
        val est = if (live.energyEstimated) "≈ " else ""
        QsText(live.energyPer100?.let { "$est${number(it, 1, locale)} kWh/100km" } ?: "—", 12.sp, Qs.TextSoft)
        QsIcon(Icons.Fuel, Qs.Fuel, 14.dp)
        QsText(live.fuelPer100?.takeIf { it > 0 }?.let { "${number(100 / it, 1, locale)} km/L" } ?: "—", 12.sp, Qs.TextSoft)
    }
}

/**
 * The deck and its date scale. [start] resets it: the drawer's opening count (the card starts on the newest
 * trip) or, in the popup, the id of the trip to start on. [page] draws the trip in front.
 */
@Composable
private fun ColumnScope.TripPages(
    recorder: TripRecorder, start: Long, onOpen: ((Trip) -> Unit)?, compact: Boolean,
    page: @Composable (Trip, TripSettings) -> Unit,
) {
    val newestFirst by recorder.store.trips.collectAsState()
    val settings by recorder.store.settings.collectAsState()
    if (newestFirst.isEmpty()) {
        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.trips_empty), color = Qs.Muted, fontSize = 14.sp)
            GlassButton(Icons.Trip, stringResource(R.string.trips_add_samples), recorder::addSamples, label = stringResource(R.string.trips_add_samples), size = 44.dp)
        }
        return
    }
    // Time runs left to right; the deck starts on the trip [start] names, else the newest.
    val trips = remember(newestFirst) { newestFirst.asReversed() }
    fun startIndex() = trips.indexOfFirst { it.id == start }.takeIf { it >= 0 } ?: trips.lastIndex
    val scope = rememberCoroutineScope()
    // The trip in front, as a fraction while the deck moves.
    val pos = remember { Animatable(startIndex().toFloat()) }
    LaunchedEffect(start, trips.size) { pos.snapTo(startIndex().toFloat()) }
    val last = trips.lastIndex.toFloat()
    fun goTo(i: Int, velocity: Float = 0f) {
        scope.launch { pos.animateTo(i.coerceIn(0, trips.lastIndex).toFloat(), spring(stiffness = Spring.StiffnessMediumLow), velocity) }
    }
    fun scrubTo(p: Float) {
        scope.launch { pos.snapTo(p.coerceIn(0f, last)) }
    }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp)) {
        // A short card is often a narrow one too: the stack behind peeks out less, the trip in front gets the width.
        val peek = if (compact) STACK_PEEK_COMPACT else STACK_PEEK
        val cardWidth = maxWidth - peek * STACK_LAYERS * 2
        val density = LocalDensity.current
        val stepPx = with(density) { cardWidth.toPx() } * STEP_SHARE
        val peekPx = with(density) { peek.toPx() }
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
                            onLongPress = onOpen?.let { open -> { open(trips[i]) } },
                        ) {
                            // Only a card on its way to or from the front shows its trip; the rest are plain backs.
                            if (abs(i - p) < 1f) page(trips[i], settings)
                        }
                    }
                }
        }
    }
    if (!compact) DateScale(trips, { pos.value }, ::scrubTo, { goTo(pos.value.roundToInt()) }, { goTo(it) }, Modifier.fillMaxWidth().padding(top = 6.dp, start = 6.dp, end = 6.dp))
}

/**
 * One card of the deck. The front card follows the finger: it slides out to the side by half a step
 * while the next one slides out the other way, they swap over and tuck back in, so every card under the
 * finger moves with it. Behind the front, cards stack outward a peek apart (older left, newer right),
 * each a little shorter and darker, like a fanned deck seen from above.
 */
@Composable
private fun StackedCard(
    i: Int, pos: Animatable<Float, *>, width: Dp, stepPx: Float, peekPx: Float,
    onTap: (() -> Unit)?, onLongPress: (() -> Unit)?, content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    val tap by rememberUpdatedState(onTap)
    val longPress by rememberUpdatedState(onLongPress)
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
            // A tap brings a peeking card forward; holding any card opens its trip large. A drag cancels both.
            .pointerInput(i) { detectTapGestures(onTap = { tap?.invoke() }, onLongPress = { longPress?.invoke() }) },
    ) { content() }
}

private val STACK_PEEK = 22.dp
private val STACK_PEEK_COMPACT = 8.dp
private val CARD_BACK = Color(0xFF232833)
private const val STACK_LAYERS = 2
private const val STACK_SHRINK = 0.09f
/** How far the finger moves the deck by one card, as a share of the card's width. */
private const val STEP_SHARE = 0.3f

/**
 * The scrollbar: a date scale over the trips ([TimeScale]: its span and ticks follow the trips, and each trip
 * gets room on it), with a dot per trip. The ticks swell around the trip in front, whose date is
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
        val minGap = 3.dp.toPx()
        drawLine(Qs.Hairline, Offset(0f, baseY), Offset(w, baseY), 1.dp.toPx())
        var labelEnd = -1f
        var lastX = Float.NEGATIVE_INFINITY
        scale.ticks.forEach { tick ->
            val x = tick.fraction * w
            // The bar is denser in some stretches than others: thin out the small ticks where they crowd.
            if (tick.kind != TICK_MONTH && x - lastX < minGap) return@forEach
            lastX = x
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

/**
 * The bar from a little before the first trip to now (or the last trip), laid out so every trip gets room:
 * a trip's place is part its time and part its rank ([TIME_WEIGHT]), so three trips in one afternoon spread
 * over the bar instead of sitting in a sliver at the right, and a month with no driving doesn't take half of
 * it. Between two trips the bar runs linearly in time, so the ticks stay in order and a deck position
 * between two cards maps to a time between their trips, and back: the marker glides as the deck moves.
 *
 * The ticks follow the span: hours over a day or two (a day's start tallest and named), days up to
 * [DAY_SPAN_MAX_DAYS] (weeks taller, a month's first named), weeks and months beyond (a year named in January).
 * Ticks are 0 small, 1 medium, 2 tall and may carry a label.
 */
internal class TimeScale(trips: List<Trip>, now: Long, locale: Locale) {
    class Tick(val fraction: Float, val kind: Int, val label: String?)

    private val times = trips.map { it.startMs }.sorted()
    private val start: Long
    private val end: Long
    /** Where each trip sits on the bar, oldest first; strictly increasing. */
    val tripFractions: List<Float>
    val ticks: List<Tick>

    init {
        val first = times.firstOrNull() ?: now
        val last = maxOf(now, times.lastOrNull() ?: now)
        val pad = maxOf((last - first) / 30, MIN_PAD_MS)
        start = first - pad
        end = last + pad
        val n = times.size
        tripFractions = times.mapIndexed { i, t ->
            val byTime = (t - start).toFloat() / (end - start)
            val byRank = EDGE + (1 - 2 * EDGE) * (if (n == 1) 0.5f else i.toFloat() / (n - 1))
            TIME_WEIGHT * byTime + (1 - TIME_WEIGHT) * byRank
        }
        ticks = buildTicks(locale)
    }

    private fun buildTicks(locale: Locale): List<Tick> {
        val spanDays = (end - start) / DAY_MS.toDouble()
        val cal = Calendar.getInstance(locale)
        cal.timeInMillis = start
        cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        val hours = spanDays <= HOUR_SPAN_MAX_DAYS
        val weeks = spanDays > DAY_SPAN_MAX_DAYS
        if (!hours) cal.set(Calendar.HOUR_OF_DAY, 0)
        val dayLabel = SimpleDateFormat("d MMM", locale)
        val month = SimpleDateFormat("MMM", locale)
        val year = SimpleDateFormat("yyyy", locale)
        val out = mutableListOf<Tick>()
        while (cal.timeInMillis <= end) {
            val t = cal.timeInMillis
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            val dayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
            val weekStart = cal.get(Calendar.DAY_OF_WEEK) == cal.firstDayOfWeek
            val january = cal.get(Calendar.MONTH) == Calendar.JANUARY
            val tick = when {
                hours && hour == 0 -> Tick(fraction(t), TICK_MONTH, dayLabel.format(cal.time))
                hours -> Tick(fraction(t), if (hour % 6 == 0) TICK_WEEK else TICK_DAY, null)
                dayOfMonth == 1 -> Tick(fraction(t), TICK_MONTH, (if (january) year else month).format(cal.time))
                weekStart -> Tick(fraction(t), if (weeks) TICK_DAY else TICK_WEEK, null)
                weeks -> null
                else -> Tick(fraction(t), TICK_DAY, null)
            }
            if (tick != null && t >= start) out += tick
            cal.add(if (hours) Calendar.HOUR_OF_DAY else Calendar.DAY_OF_MONTH, 1)
        }
        return out
    }

    /** The bar's fraction for a time: linear between the trips' places, and from the ends of the bar to them. */
    private fun fraction(t: Long): Float {
        if (times.isEmpty()) return lerp(t, start, 0f, end, 1f)
        val j = times.indexOfFirst { it > t }
        return when (j) {
            0 -> lerp(t, start, 0f, times[0], tripFractions[0])
            -1 -> lerp(t, times.last(), tripFractions.last(), end, 1f)
            else -> lerp(t, times[j - 1], tripFractions[j - 1], times[j], tripFractions[j])
        }
    }

    private fun lerp(t: Long, t0: Long, f0: Float, t1: Long, f1: Float): Float =
        if (t1 <= t0) f0 else (f0 + (f1 - f0) * ((t - t0).toDouble() / (t1 - t0)).toFloat()).coerceIn(0f, 1f)

    /** The time at a deck position: a trip's start, or between two of them. */
    fun timeAt(position: Float): Long {
        if (times.isEmpty()) return start
        val i = floor(position).toInt().coerceIn(0, times.lastIndex)
        val j = (i + 1).coerceAtMost(times.lastIndex)
        return times[i] + ((times[j] - times[i]) * (position - i).coerceIn(0f, 1f)).toLong()
    }

    /** The bar's fraction for a deck position. */
    fun fractionAt(position: Float): Float {
        if (tripFractions.isEmpty()) return 0f
        val i = floor(position).toInt().coerceIn(0, tripFractions.lastIndex)
        val j = (i + 1).coerceAtMost(tripFractions.lastIndex)
        return tripFractions[i] + (tripFractions[j] - tripFractions[i]) * (position - i).coerceIn(0f, 1f)
    }

    /** The deck position for a point on the bar: before the first trip is the first, after the last the last. */
    fun positionAt(fraction: Float): Float {
        if (times.size < 2) return 0f
        val j = tripFractions.indexOfFirst { it > fraction }
        return when (j) {
            -1 -> times.lastIndex.toFloat()
            0 -> 0f
            else -> j - 1 + (fraction - tripFractions[j - 1]) / (tripFractions[j] - tripFractions[j - 1])
        }
    }

    companion object {
        private const val DAY_MS = 86_400_000L
        /** At least this much bar on either side of the trips. */
        private const val MIN_PAD_MS = 30 * 60_000L
        /** How much of a trip's place is its time; the rest is its rank. */
        const val TIME_WEIGHT = 0.35f
        /** The first and last trip's rank share keeps them this far in from the ends. */
        private const val EDGE = 0.06f
        const val HOUR_SPAN_MAX_DAYS = 2.0
        const val DAY_SPAN_MAX_DAYS = 120.0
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
    BoxWithConstraints(Modifier.fillMaxSize()) {
    // Too short for the full figures: a smaller header, one line per source, time and speed in one line.
    val compact = maxHeight < COMPACT_PAGE
    Row(
        Modifier.fillMaxSize().background(Color(0xFF161A22)).padding(if (compact) 6.dp else 10.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
    ) {
        if (trip.path.size >= 2) {
            TripMap(trip.path, Modifier.weight(0.8f).fillMaxHeight(), stringResource(R.string.trips_map_attribution))
        } else {
            Box(Modifier.weight(0.8f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(Color(0xFF1A1D24)), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.trips_no_route), color = Qs.Muted, fontSize = 13.sp)
            }
        }
        if (compact) {
            Column(Modifier.weight(2.3f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            QsText(dateTime(trip.startMs, locale), 13.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                            if (trip.sample) SampleTag()
                        }
                        QsText(route(trip), 11.sp, Qs.Muted)
                    }
                    QsText(km(trip.distanceKm, locale), 15.sp, weight = FontWeight.Bold)
                    trip.cost(settings)?.let { QsText(money(it, locale), 13.sp, Qs.TextSoft, FontWeight.SemiBold) }
                    PinButton(recorder, trip, 30.dp)
                    DeleteButton(30.dp) { recorder.delete(trip.id) }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Qs.Hairline))
                KeyFigures(trip, settings, locale, Modifier.weight(1f).fillMaxWidth(), compact = true)
                OtherFiguresLine(trip, Modifier.fillMaxWidth())
            }
        } else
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
                PinButton(recorder, trip)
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
}

/**
 * Electricity and fuel, one row each: the consumption large in the source's colour, what the trip spent
 * beside it, a bar for the share of the battery or tank it used (of the capacities in the settings), and the distance driven on that source.
 */
@Composable
private fun KeyFigures(trip: Trip, settings: TripSettings, locale: Locale, modifier: Modifier, compact: Boolean = false) {
    val none = "—"
    val est = if (trip.energyEstimated) "≈ " else ""
    val kmPerL = trip.kmPerL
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
    val valueSize = if (compact) 20.sp else 24.sp
    val electricity: @Composable (Modifier) -> Unit = { m ->
        // With the battery's own split, the electricity bar is its balance: what was used, and what braking
        // and the engine put back, as shares of what the battery delivered. Without it, the share of the battery.
        if (out != null && out > 0) {
            val regen = trip.regenKwh ?: 0.0
            val engine = trip.engineChargeKwh ?: 0.0
            SourceRow(
                m, Qs.Energy, trip.energyPer100?.let { number(it, 1, locale) } ?: none, "kWh/100km", trip.energyKwh?.let { kwh(it, false, locale) },
                valueSize,
                bar = {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        listOf((out - regen - engine).coerceAtLeast(0.0) to Qs.Energy, regen to REGEN, engine to Qs.Fuel)
                            .filter { it.first > 0 }
                            .forEach { (kwh, c) -> Box(Modifier.weight((kwh / out).toFloat()).fillMaxHeight().background(c)) }
                    }
                },
            ) {
                if (!compact) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    QsText(stringResource(R.string.trip_of_out, number(out, 2, locale)), 11.sp, Qs.Muted)
                    QsText(stringResource(R.string.trip_regen_back, number(regen, 2, locale)), 11.sp, REGEN)
                    QsText(stringResource(R.string.trip_engine_back, number(engine, 2, locale)), 11.sp, Qs.Fuel)
                }
            }
        } else {
            SourceRow(
                m, Qs.Energy, trip.energyPer100?.let { est + number(it, 1, locale) } ?: none, "kWh/100km",
                trip.energyKwh?.let { est + kwh(it, false, locale) }, valueSize,
                bar = { ShareBar(socUsed, Qs.Energy) },
            ) { if (!compact) Caption(listOfNotNull(battery, electricKm).joinToString(" · ")) }
        }
    }
    val fuel: @Composable (Modifier) -> Unit = { m ->
        SourceRow(
            m, Qs.Fuel, kmPerL?.let { number(it, 1, locale) } ?: none, kmPerLUnit(trip), trip.fuelL?.let { litres(it, locale) }, valueSize,
            bar = { ShareBar(fuelUsed, Qs.Fuel) },
        ) { if (!compact) Caption(listOfNotNull(tank, engineKm).joinToString(" · ")) }
    }
    // Compact: no captions, both sources the same height (the popup shows the rest).
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)) {
        electricity(Modifier.weight(if (!compact && out != null && out > 0) 1.2f else 1f).fillMaxWidth())
        fuel(Modifier.weight(1f).fillMaxWidth())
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
private fun SourceRow(
    modifier: Modifier, color: Color, value: String, unit: String, spent: String?, valueSize: TextUnit,
    bar: @Composable () -> Unit, caption: @Composable () -> Unit,
) {
    Row(modifier) {
        Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(color))
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
            Row(verticalAlignment = Alignment.Bottom) {
                QsText(value, valueSize, color, FontWeight.Bold)
                QsText(" $unit", 12.sp, Qs.Muted, modifier = Modifier.padding(bottom = 4.dp))
                Spacer(Modifier.weight(1f))
                spent?.let { QsText(it, 15.sp, weight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 3.dp)) }
            }
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x14FFFFFF))) { bar() }
            caption()
        }
    }
}

/**
 * The popup's trip (layout C3): when and where on top; the map on the left, its line green on the battery
 * and amber on the engine; on the right distance, time and cost, then a ledger for combustion and one for
 * electricity, each with its rate, amounts and cost on one line and its before-and-after underneath.
 */
@Composable
private fun ColumnScope.TripDetail(recorder: TripRecorder, listed: Trip, settings: TripSettings) {
    val locale = locale()
    val trip by produceState(listed, listed.id) { value = recorder.store.full(listed.id) ?: listed }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        QsText(dateTime(trip.startMs, locale), 17.sp, weight = FontWeight.SemiBold)
        if (trip.sample) SampleTag()
        QsText("· ${route(trip)}", 14.sp, Qs.Muted, modifier = Modifier.weight(1f))
        PinButton(recorder, trip)
        DeleteButton { recorder.delete(trip.id) }
    }
    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.weight(0.44f).fillMaxHeight()) {
            if (trip.path.size >= 2) {
                TripMap(trip.path, Modifier.fillMaxSize(), stringResource(R.string.trips_map_attribution))
                if (trip.path.any { it.engine != null }) RouteLegend(Modifier.align(Alignment.BottomStart).padding(8.dp))
            } else {
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)).background(Color(0xFF1A1D24)), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.trips_no_route), color = Qs.Muted, fontSize = 13.sp)
                }
            }
        }
        // Natural heights, top to bottom: the totals, how the distance split, each source, then the driving.
        Column(Modifier.weight(0.56f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val tile = Modifier.weight(1f).fillMaxHeight()
                StatTile(stringResource(R.string.trip_distance), km(trip.distanceKm, locale), tile,
                    trip.avgSpeedKmh?.let { stringResource(R.string.trip_avg_short, "$it km/h") })
                StatTile(stringResource(R.string.trip_duration), tripDuration(trip.durationMs), tile,
                    stringResource(R.string.trip_driving_short, tripDuration(trip.drivingMs)))
                StatTile(stringResource(R.string.trip_max_speed), trip.maxSpeedKmh?.let { "$it km/h" } ?: "—", tile)
                StatTile(stringResource(R.string.trip_cost), trip.cost(settings)?.let { money(it, locale) } ?: stringResource(R.string.trips_price_unset), tile)
            }
            DistanceSplit(trip, locale)
            FuelLedger(trip, settings, locale)
            ElectricLedger(trip, settings, locale)
            trip.checks?.let { ChecksNote(trip, it, locale) }
        }
    }
}

/** The distance on the battery and on the engine, as one bar in the map's colours; nothing when the car never said. */
@Composable
private fun DistanceSplit(trip: Trip, locale: Locale) {
    val engine = trip.engineKm ?: return
    val electric = trip.electricKm ?: return
    val total = (engine + electric).takeIf { it > 0 } ?: return
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            listOf(electric to routeColor(false), engine to routeColor(true)).filter { it.first > 0 }
                .forEach { (k, c) -> Box(Modifier.weight((k / total).toFloat()).fillMaxHeight().background(c)) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            QsText("${stringResource(R.string.trip_km_electric, km(electric, locale))} · ${(electric / total * 100).roundToInt()}%", 12.sp, routeColor(false))
            QsText("${(engine / total * 100).roundToInt()}% · ${stringResource(R.string.trip_km_engine, km(engine, locale))}", 12.sp, routeColor(true))
        }
    }
}

@Composable
private fun RouteLegend(modifier: Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xCC0E121A)).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(false to R.string.trip_battery, true to R.string.trip_legend_engine).forEach { (engine, label) ->
            Box(Modifier.width(14.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(routeColor(engine)))
            QsText(stringResource(label), 11.sp, Qs.TextSoft, modifier = Modifier.padding(end = 6.dp))
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier, sub: String? = null) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF161A22)).padding(horizontal = 12.dp, vertical = 8.dp)) {
        QsText(label, 11.sp, Qs.Muted)
        QsText(value, 19.sp, weight = FontWeight.SemiBold)
        sub?.let { QsText(it, 11.sp, Qs.TextSoft) }
    }
}

/** "km/L", and how far off the figure may be when that is worth a word. */
private fun kmPerLUnit(trip: Trip) = "km/L" + (trip.kmPerLErrorPct?.let { " ±$it%" } ?: "")

/** Combustion: km/L large, then the litres and the km on the engine, the fuel cost; the tank before and after, and what the engine charged. */
@Composable
private fun FuelLedger(trip: Trip, settings: TripSettings, locale: Locale) {
    val kmPerL = trip.kmPerL
    Ledger(
        Qs.Fuel, kmPerL?.let { number(it, 1, locale) } ?: "—",
        listOfNotNull(kmPerLUnit(trip), trip.fuelL?.let { litres(it, locale) }, trip.engineKm?.let { km(it, locale) }).joinToString(" · "),
        settings.fuelPrice?.let { p -> trip.fuelL?.let { money(it * p, locale) } },
        left = if (trip.fuelPctStart != null && trip.fuelPctEnd != null) "${stringResource(R.string.trip_fuel_level)} ${trip.fuelPctStart}% → ${trip.fuelPctEnd}%" else null,
        right = trip.engineChargeKwh?.takeIf { it > 0 }?.let { stringResource(R.string.trip_engine_charged, kwh(it, false, locale)) },
        rightColor = Qs.Fuel,
    )
}

/** Electricity: kWh/100 km large, then the energy and the km on the battery, its cost; the charge before and after, and what braking put back. */
@Composable
private fun ElectricLedger(trip: Trip, settings: TripSettings, locale: Locale) {
    val est = if (trip.energyEstimated) "≈ " else ""
    Ledger(
        Qs.Energy, trip.energyPer100?.let { est + number(it, 1, locale) } ?: "—",
        listOfNotNull("kWh/100km", trip.energyKwh?.let { est + kwh(it, false, locale) }, trip.electricKm?.let { km(it, locale) }).joinToString(" · "),
        settings.energyPrice?.let { p -> trip.energyKwh?.let { money(maxOf(0.0, it) * p, locale) } },
        left = if (trip.socStart != null && trip.socEnd != null) "${stringResource(R.string.trip_battery)} ${trip.socStart}% → ${trip.socEnd}%" else null,
        right = trip.regenKwh?.takeIf { it > 0 }?.let { stringResource(R.string.trip_regen_back, kwh(it, false, locale)) },
        rightColor = REGEN,
    )
}

/** Both ways of working out the energy and the braking, and how the car's unshown items behaved: for judging them over a few days of trips. */
@Composable
private fun ChecksNote(trip: Trip, checks: TripChecks, locale: Locale) {
    // The figure the trip shows carries the mark; how each item behaved goes underneath, as recorded (not translated).
    fun n(v: Double?, shown: Boolean) = (v?.let { kwh(it, false, locale) } ?: "—") + if (shown) " ✓" else ""
    val fine = checks.energyBy == TripChecks.FINE
    val car = checks.regenBy == TripChecks.CAR
    val byTripB = trip.energyByTripB
    fun off(e: Estimate) = "${kwh(e.value, false, locale)} ±${number(e.error, 2, locale)}"
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.trip_check_energy, n(checks.wholeKwh, !fine && !byTripB), n(checks.fineKwh, fine && !byTripB)), color = Qs.TextSoft, fontSize = 11.sp)
        Text(checks.fine, color = Qs.Muted, fontSize = 10.sp)
        // The ways the trip's figures could be worked out, each with how far off it may be: the least one is shown.
        val charge = trip.energyByCharge()
        val tripB = trip.energyByTripBAverage()
        if (charge != null && tripB != null) {
            Text(stringResource(R.string.trip_check_ways, off(charge) + if (byTripB) "" else " ✓", off(tripB) + if (byTripB) " ✓" else ""), color = Qs.TextSoft, fontSize = 11.sp)
        }
        trip.kmPerLEstimate?.let {
            Text(stringResource(R.string.trip_check_fuel, "${number(it.value, 1, locale)} ±${number(it.error, 1, locale)}", km(trip.fuelKm, locale)), color = Qs.TextSoft, fontSize = 11.sp)
        }
        Text(stringResource(R.string.trip_check_braking, n(checks.speedRegenKwh, !car), n(checks.carRegenKwh, car)), color = Qs.TextSoft, fontSize = 11.sp)
        Text(checks.recovery, color = Qs.Muted, fontSize = 10.sp)
    }
}

/** One source: a stripe in its colour; the rate large, the units and amounts beside it, the cost at the end; two notes underneath. */
@Composable
private fun Ledger(color: Color, value: String, amounts: String, cost: String?, left: String?, right: String?, rightColor: Color) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp)).background(Color(0xFF161A22))) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(color))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                QsText(value, 30.sp, color, FontWeight.Bold)
                QsText(" $amounts", 13.sp, Qs.Muted, modifier = Modifier.weight(1f).padding(bottom = 5.dp))
                cost?.let { QsText(it, 17.sp, weight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp)) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                QsText(left.orEmpty(), 12.sp, Qs.Muted)
                right?.let { QsText(it, 12.sp, rightColor) }
            }
        }
    }
}

/** Time and speed, then the battery's charge at the start and the end, as label-and-value lines. */
@Composable
private fun OtherFigures(trip: Trip, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
        otherLines(trip).forEach { (label, value) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                QsText(stringResource(label), 12.sp, Qs.Muted, modifier = Modifier.weight(1f))
                QsText(value, 14.sp, weight = FontWeight.SemiBold)
            }
        }
    }
}

/** The same figures in one line that scrolls sideways, for a short card. */
@Composable
private fun OtherFiguresLine(trip: Trip, modifier: Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        otherLines(trip).forEach { (label, value) ->
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                QsText(stringResource(label), 11.sp, Qs.Muted)
                QsText(value, 13.sp, weight = FontWeight.SemiBold)
            }
        }
    }
}

private fun otherLines(trip: Trip) =
    buildList {
        add(R.string.trip_duration to tripDuration(trip.durationMs))
        add(R.string.trip_driving_time to tripDuration(trip.drivingMs))
        trip.avgSpeedKmh?.let { add(R.string.trip_avg_speed to "$it km/h") }
        trip.maxSpeedKmh?.let { add(R.string.trip_max_speed to "$it km/h") }
        if (trip.socStart != null && trip.socEnd != null) add(R.string.trip_battery to "${trip.socStart}% → ${trip.socEnd}%")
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

/**
 * Pins the trip, so the retention period never deletes it. Reads the pin from the list, not from [trip]:
 * the page holds the copy it read from disk, which a toggle doesn't refresh.
 */
@Composable
private fun PinButton(recorder: TripRecorder, trip: Trip, size: Dp = 36.dp) {
    val pinned = recorder.store.trips.collectAsState().value.firstOrNull { it.id == trip.id }?.pinned ?: trip.pinned
    GlassButton(
        Icons.Pushpin, stringResource(if (pinned) R.string.trip_unpin else R.string.trip_pin), { recorder.setPinned(trip.id, !pinned) },
        tint = if (pinned) Qs.Route else Qs.Muted,
        background = if (pinned) Qs.Route.copy(alpha = 0.18f) else Qs.Button,
        size = size, iconSize = 14.dp,
    )
}

/** Deleting asks for a second tap; the confirmation lapses after a few seconds. */
@Composable
private fun DeleteButton(size: Dp = 36.dp, onDelete: () -> Unit) {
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
        size = size, iconSize = 14.dp,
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
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QsText(stringResource(R.string.trips_keep_for), 15.sp, modifier = Modifier.weight(1f))
            TripSettings.KEEP_MONTHS_CHOICES.forEach { months ->
                val selected = settings.keepMonths == months
                val label = if (months == 0) stringResource(R.string.trips_keep_forever) else pluralStringResource(R.plurals.trips_months, months, months)
                GlassButton(
                    null, label,
                    { recorder.store.updateSettings { it.copy(keepMonths = months) }; recorder.prune() },
                    label = label,
                    tint = if (selected) Qs.Route else Qs.Text,
                    background = if (selected) Qs.Route.copy(alpha = 0.18f) else Qs.Button,
                    size = 44.dp,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QsText(stringResource(R.string.trips_use_trip_b), 15.sp, modifier = Modifier.weight(1f))
            Segmented(
                options = listOf(false, true),
                selected = settings.useTripB,
                label = { stringResource(if (it) R.string.pill_on else R.string.pill_off) },
                accent = Qs.Route,
                onSelect = { on -> recorder.store.updateSettings { it.copy(useTripB = on) } },
                modifier = Modifier.width(160.dp),
            )
        }
        Text(stringResource(R.string.trips_use_trip_b_note), color = Qs.Muted, fontSize = 12.sp)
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
