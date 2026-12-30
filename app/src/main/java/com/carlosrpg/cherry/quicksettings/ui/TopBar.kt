package com.carlosrpg.cherry.quicksettings.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.Text
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carlosrpg.cherry.quicksettings.R
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import com.carlosrpg.cherry.quicksettings.agent.Assistant
import com.carlosrpg.cherry.quicksettings.agent.MicState
import com.carlosrpg.cherry.quicksettings.agent.Microphone
import com.carlosrpg.cherry.quicksettings.agent.AgentPhase
import com.carlosrpg.cherry.quicksettings.agent.BarMark
import com.carlosrpg.cherry.quicksettings.agent.AgentState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import com.carlosrpg.cherry.quicksettings.car.CarState
import com.carlosrpg.cherry.quicksettings.media.MediaState
import com.carlosrpg.cherry.quicksettings.nav.NavState
import com.carlosrpg.cherry.quicksettings.settings.DEFAULT_TOP_BAR_TEXT_SCALE

/**
 * The info strip that lives in the status bar's area. The car draws its own icons (Bluetooth,
 * wireless, clock) over both ends of this strip, so content stays between [startInset] and
 * [endInset]. Display only: the car's status bar, a higher layer, takes the touches here.
 * No background of its own: it sits on the car's bar, or with [glass] on a frosted strip of its
 * own, centred and hanging from the screen's top edge, for a full-screen app that has hidden the car's bar. While a route is active the next turn
 * joins it, and range, regeneration and climate shrink to make room. They shrink the same way while the
 * assistant is at work, so what it is doing and saying has the room to be read. The pictures (cover, regeneration
 * dial, range rings, turn arrow) fill the bar's height but for a slim margin; [textScale] (a setting) grows the text
 * and the icons beside it.
 */
@Composable
fun TopBar(car: CarState, media: MediaState, nav: NavState?, startInset: Dp, endInset: Dp, glass: Boolean = false, update: Boolean = false, agent: AgentState = AgentState(), textScale: Float = DEFAULT_TOP_BAR_TEXT_SCALE, mark: BarMark? = null) {
    // On glass the car's icons are hidden with its bar, so the strip keeps its width but is centred on the screen.
    val frame = Modifier.fillMaxSize().run { if (glass) padding(horizontal = (startInset + endInset) / 2) else padding(start = startInset, end = endInset) }
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * textScale)) {
        BoxWithConstraints(if (glass) frame.padding(bottom = 4.dp).frostedGlass().padding(horizontal = 14.dp) else frame) {
            val fill = maxHeight * FILL
            // While the assistant listens, thinks or answers, it has the song's place.
            val playing: @Composable (Modifier) -> Unit = { m -> if (agent.phase == AgentPhase.IDLE) NowPlaying(media, m, fill) else AgentStatus(agent, m, fill) }
            when {
                nav != null -> NavBar(car, playing, nav, maxWidth, fill, update, mark)
                agent.phase == AgentPhase.IDLE -> FullBar(car, playing, update, fill, mark)
                else -> Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (update) UpdateMark()
                    mark?.let { AssistantMark(it) }
                    playing(Modifier.weight(1f))
                    SmallStats(car, fill)
                }
            }
        }
    }
}

/** The share of the bar's height the pictures take. */
private const val FILL = 0.88f

/** The regeneration dial and the battery mode beside it, a fifth smaller than the other pictures: at full height the dial outweighed the rest. */
private const val REGEN_SHARE = 0.8f

/**
 * The battery mode beside the regen dial, at [size]. Its symbols (pin, bulb, upright battery) use only the middle
 * of their square, so the bar gives it just that middle and the empty sides spill over the gaps.
 */
@Composable
private fun BarBatteryMode(car: CarState, size: Dp) = Box(Modifier.width(size * 0.62f), contentAlignment = Alignment.Center) {
    BatteryModeIcon(car.batteryMode, car.holdTarget, Qs.Mode, size, modifier = Modifier.wrapContentWidth(unbounded = true))
}

/** [size] sp as dp: an icon beside text grows with the bar's text size. */
@Composable
private fun besideText(size: Int): Dp = with(LocalDensity.current) { size.sp.toDp() }

@Composable
private fun NavBar(car: CarState, playing: @Composable (Modifier) -> Unit, nav: NavState, width: Dp, height: Dp, update: Boolean, mark: BarMark?) {
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        // The next turn takes only the room its fields need (up to half), media gets the rest. With lanes it may take
        // all but the stats on the right (about 190 dp; Row measures it before them), so media shrinks first.
        if (update) UpdateMark()
        mark?.let { AssistantMark(it) }
        playing(Modifier.weight(1f))
        NextTurn(nav, Modifier.widthIn(max = if (nav.lanes != null) width - 190.dp else width / 2), height)
        SmallStats(car, height)
    }
}

/** Range, regeneration and climate at their smallest: what the bar keeps while the next turn or the assistant has the room. */
@Composable
private fun SmallStats(car: CarState, height: Dp) {
        // Range: the drawer's two half rings, with the electric % over the fuel % inside.
        MirrorRing(car.batterySoc?.div(100f), car.fuelPercent?.div(100f), Qs.chargeColor(car.batterySoc), height, 4.dp) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(car.batterySoc?.let { "$it%" } ?: "–", color = Qs.chargeColor(car.batterySoc), fontSize = 14.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(car.fuelPercent?.let { "$it%" } ?: "–", color = Qs.Fuel, fontSize = 14.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        RegenDial(car.regen, height * REGEN_SHARE)
        BarBatteryMode(car, height * REGEN_SHARE)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QsIcon(Icons.Thermometer, Qs.Warm, besideText(20))
                Spacer(Modifier.width(4.dp))
                Shadowed { QsText(car.cabinTempC?.let { "$it°" } ?: "–", 16.sp, Qs.Text, FontWeight.SemiBold) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                QsIcon(Icons.Wind, Qs.Cool, besideText(20))
                Spacer(Modifier.width(4.dp))
                Shadowed { QsText(car.fanLevel?.toString() ?: "–", 16.sp, Qs.Text, FontWeight.SemiBold) }
            }
        }
}

/**
 * The next manoeuvre with everything the drawer's navigation card shows: the arrow tile, the
 * distance, the street, and the ETA line (pin icon) when the app sends one. Lines are packed
 * tight so all three fit the bar's height.
 *
 * With lane guidance the lanes come last, as tall as the arrow tile. When they don't fit, the turn
 * gives way in this order: the arrow (the lanes stand in for it), then the street, then the ETA. The
 * distance and the lanes always stay; only past that do the lanes scale down.
 */
@Composable
private fun NextTurn(nav: NavState, modifier: Modifier, height: Dp) {
    val tile = height.coerceAtLeast(40.dp)
    val shape = RoundedCornerShape(tile * 0.26f)
    val lanes = nav.lanes
    val titleStyle = TextStyle(fontSize = 18.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
    val streetStyle = TextStyle(fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
    val etaStyle = TextStyle(fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold)
    BoxWithConstraints(modifier) {
        var fit = LaneFit(arrow = true, street = true, eta = true, textWidth = Dp.Unspecified)
        if (lanes != null) {
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            fun widthOf(text: String?, style: TextStyle) =
                if (text == null) 0.dp else with(density) { measurer.measure(text, style, maxLines = 1).size.width.toDp() + 1.dp }
            val title = widthOf(nav.title, titleStyle)
            val street = minOf(widthOf(nav.text, streetStyle), 140.dp) // a long street name ellipsizes
            val eta = if (nav.subText == null) 0.dp else widthOf(nav.subText, etaStyle) + 15.dp // + pin icon
            val lanesWidth = tile * (lanes.width.toFloat() / lanes.height) + 8.dp + 10.dp // + padding, gap
            fit = listOf(
                LaneFit(true, true, true, maxOf(title, street, eta)),
                LaneFit(false, true, true, maxOf(title, street, eta)),
                LaneFit(false, false, true, maxOf(title, eta)),
                LaneFit(false, false, false, title),
            ).firstOrNull { it.textWidth + lanesWidth + (if (it.arrow) tile + 10.dp else 0.dp) <= maxWidth }
                ?: LaneFit(false, false, false, title)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (fit.arrow) {
                // Drop shadow and dark rim, like the text halo, so the tile stands out on a light map.
                Box(
                    Modifier.size(tile).shadow(4.dp, shape).border(1.dp, Color.Black.copy(alpha = 0.35f), shape).clip(shape).background(Qs.Route),
                    Alignment.Center,
                ) {
                    if (nav.maneuver != null) Image(nav.maneuver.asImageBitmap(), null, Modifier.size(tile * 0.7f))
                    else QsIcon(Icons.TurnRight, Color.White, tile * 0.64f, strokeWidth = 2.6f)
                }
                Spacer(Modifier.width(10.dp))
            }
            // The lanes sit left, beside the arrow or in its place; the text is always on the right. The picture is
            // white on clear, so it gets a dark tile like the arrow's to read on a light map.
            if (lanes != null) {
                Box(
                    Modifier.weight(1f, fill = false).height(tile).shadow(4.dp, shape).border(1.dp, Color.Black.copy(alpha = 0.35f), shape)
                        .clip(shape).background(LaneTile).padding(horizontal = 4.dp),
                    Alignment.Center,
                ) {
                    Image(
                        lanes.asImageBitmap(), stringResource(R.string.nav_lanes),
                        Modifier.aspectRatio(lanes.width.toFloat() / lanes.height, matchHeightConstraintsFirst = true),
                        contentScale = ContentScale.Fit,
                    )
                }
                Spacer(Modifier.width(10.dp))
            }
            Shadowed {
                Column(if (fit.textWidth != Dp.Unspecified) Modifier.width(fit.textWidth) else Modifier) {
                    nav.title?.let { Text(it, color = Qs.Text, style = LocalTextStyle.current.merge(titleStyle), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    if (fit.street) nav.text?.let { Text(it, color = BarSoft, style = LocalTextStyle.current.merge(streetStyle), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    if (fit.eta) nav.subText?.let {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            QsIcon(Icons.Pin, BarSoft, besideText(12))
                            Spacer(Modifier.width(3.dp))
                            Text(it, color = BarSoft, style = LocalTextStyle.current.merge(etaStyle), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** What of the next turn is shown beside the lanes, and the width its text column gets. */
private data class LaneFit(val arrow: Boolean, val street: Boolean, val eta: Boolean, val textWidth: Dp)

private val LaneTile = Color(0xE01A2230)

@Composable
private fun FullBar(car: CarState, playing: @Composable (Modifier) -> Unit, update: Boolean, height: Dp, mark: BarMark?) {
    // The strip is narrow (about 550 dp). The stats are kept tight (small icons, 8 dp gaps) so the
    // song keeps some text beside them; looser spacing left it none.
    Row(
        Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (update) UpdateMark()
        mark?.let { AssistantMark(it) }
        playing(Modifier.weight(1f))
        Stat(Icons.BatteryBolt, Qs.Energy, car.batterySoc?.let { "$it%" }, car.electricRangeKm?.let { "$it km" })
        Stat(Icons.Fuel, Qs.Fuel, car.fuelPercent?.let { "$it%" }, car.fuelRangeKm?.let { "$it km" })
        RegenDial(car.regen, height * REGEN_SHARE)
        BarBatteryMode(car, height * REGEN_SHARE)
        Climate(car)
    }
}

/** Set temperature and fan level, with the outside temperature under them. */
@Composable
private fun Climate(car: CarState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        QsIcon(Icons.Thermometer, Qs.Warm, besideText(24))
        Spacer(Modifier.width(4.dp))
        Column {
            Shadowed {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    QsText(car.cabinTempC?.let { "$it°" } ?: "–", 20.sp, Qs.Text, FontWeight.SemiBold)
                    Spacer(Modifier.width(6.dp))
                    QsIcon(Icons.Wind, Qs.Cool, besideText(20))
                    Spacer(Modifier.width(4.dp))
                    QsText(car.fanLevel?.toString() ?: "–", 18.sp, Qs.Text, FontWeight.SemiBold)
                }
                car.outsideTempC?.let { QsText(stringResource(R.string.outside_temp, it), 14.sp, BarSoft) }
            }
        }
    }
}

/**
 * A small mark left of the song about the assistant's microphone: blue while it listens to the driver, crossed out while
 * it wants it and does not get it (another app records, or it is starting up). With the wake phrase on, no internet shows
 * here too. Nothing otherwise, also while it only waits for the wake phrase.
 */
@Composable
private fun AssistantMark(mark: BarMark) {
    val (icon, color, name) = when (mark) {
        BarMark.MIC_OURS -> Triple(Icons.Mic, Qs.Route, R.string.agent_mic_ours)
        BarMark.MIC_TAKEN -> Triple(Icons.MicOff, Qs.EnergyLow, R.string.agent_not_ready_mic)
        BarMark.OFFLINE -> Triple(Icons.WifiOff, Qs.EnergyLow, R.string.agent_not_ready_offline)
    }
    val description = stringResource(name)
    Box(Modifier.size(22.dp).semantics { contentDescription = description }, Alignment.Center) {
        QsIcon(icon, color, 20.dp, strokeWidth = 2.4f)
    }
}

/** A thin pill left of the song, taking its room from it: an update is out for this app or Waze. */
@Composable
private fun UpdateMark() {
    val description = stringResource(R.string.update_available)
    Box(
        Modifier.width(22.dp).fillMaxHeight(FILL).clip(RoundedCornerShape(11.dp)).background(Qs.Warm).semantics { contentDescription = description },
        Alignment.Center,
    ) { QsIcon(Icons.Download, Color.White, 16.dp, strokeWidth = 2.6f) }
}

@Composable
private fun NowPlaying(media: MediaState, modifier: Modifier, art: Dp) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        val cover = media.art ?: media.appIcon
        if (cover != null) {
            Image(
                cover.asImageBitmap(), null,
                Modifier.size(art).clip(RoundedCornerShape(12.dp)),
                contentScale = ContentScale.Crop,
            )
        } else {
            Box(Modifier.size(art).clip(RoundedCornerShape(12.dp)).background(Qs.Tile), Alignment.Center) {
                QsIcon(if (media.playing) Icons.Pause else Icons.Play, Qs.Muted, art * (28f / 48f), filled = true)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Shadowed {
                QsText(media.title ?: stringResource(R.string.nothing_playing), 20.sp, weight = FontWeight.SemiBold)
                listOfNotNull(media.artist, media.appLabel).firstOrNull()?.let { QsText(it, 15.sp, BarSoft) }
            }
        }
    }
}

internal val CloseRed = Color(0xFFE5484D)

/**
 * The conversation panel ([com.carlosrpg.cherry.quicksettings.agent.AgentConfig.overlay]): a square button that ends
 * the conversation, with the assistant's microphone as a badge on its corner, which shows what it really hears
 * ([micLevel]). The top bar, always up meanwhile, says the rest.
 */
@Composable
fun AgentPanel(onClose: () -> Unit) {
    val close = stringResource(R.string.agent_overlay_close)
    val mic by Microphone.state.collectAsState()
    val agent by Assistant.state.collectAsState()
    val dead = mic?.dead == true
    Box {
        Box(
            Modifier.padding(end = 8.dp, bottom = 8.dp).size(84.dp).clip(RoundedCornerShape(18.dp)).background(CloseRed)
                .clickable(onClickLabel = close, onClick = onClose),
            Alignment.Center,
        ) {
            QsIcon(Icons.Close, Color.White, 45.dp, strokeWidth = 2.6f)
        }
        Box(Modifier.align(Alignment.BottomEnd).size(36.dp).clip(CircleShape).background(Color.Black).padding(3.dp).clip(CircleShape).background(if (dead) CloseRed else Qs.Route).micLevel(mic.takeIf { agent.phase == AgentPhase.LISTENING }), Alignment.Center) {
            QsIcon(if (dead) Icons.MicOff else Icons.Mic, Color.White, 19.dp, strokeWidth = 2.4f)
        }
    }
}

/** Fills from the bottom with the sound the microphone hears, so a glance tells that it does. Nothing while it gives none. */
private fun Modifier.micLevel(mic: MicState?): Modifier = drawBehind {
    val height = size.height * (mic?.takeIf { !it.dead }?.level ?: return@drawBehind)
    drawRect(Qs.Energy, Offset(0f, size.height - height), Size(size.width, height))
}

/**
 * The assistant in the song's place. Each phase has its own colour and icon, so a glance tells them apart: blue
 * and breathing with a microphone while it hears the driver, amber and breathing while it waits for the model,
 * violet and steady with a play mark while it carries out an action (named beside it), green while it answers. While it
 * listens the tile fills with what the microphone hears, and is red with the microphone struck out when that is nothing.
 * The phase is a small coloured caption; the action or the answer under it gets two lines.
 */
@Composable
private fun AgentStatus(agent: AgentState, modifier: Modifier, tile: Dp) {
    val mic by Microphone.state.collectAsState()
    val dead = agent.phase == AgentPhase.LISTENING && mic?.dead == true
    val (color, icon, name) = if (dead) Triple(CloseRed, Icons.MicOff, R.string.agent_mic_dead) else when (agent.phase) {
        AgentPhase.LISTENING -> Triple(Qs.Route, Icons.Mic, R.string.agent_listening)
        AgentPhase.THINKING -> Triple(Qs.Warm, Icons.Voice, R.string.agent_thinking)
        AgentPhase.ACTING -> Triple(Qs.Mid, Icons.Play, R.string.agent_acting)
        else -> Triple(Qs.Energy, Icons.Volume, R.string.agent_speaking)
    }
    val pulse by rememberInfiniteTransition(label = "agent").animateFloat(
        0.45f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "agent",
    )
    val breathing = !dead && (agent.phase == AgentPhase.LISTENING || agent.phase == AgentPhase.THINKING)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(tile).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = if (breathing) pulse else 1f)).micLevel(mic.takeIf { agent.phase == AgentPhase.LISTENING }), Alignment.Center) {
            QsIcon(icon, Color.White, tile * (28f / 48f), strokeWidth = 2.4f, filled = agent.phase == AgentPhase.ACTING)
        }
        Spacer(Modifier.width(10.dp))
        val text = agent.text
        if (text == null) {
            Shadowed { Text(stringResource(name), color = Qs.Text, fontSize = 20.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
        } else {
            // What it is doing takes the top third of the tile's height, the words heard or said the other two thirds.
            val density = LocalDensity.current
            val labelLine = with(density) { (tile / 3).toSp() }
            val textLine = with(density) { (tile / 3).toSp() }
            Column(Modifier.height(tile)) {
                Shadowed {
                    Box(Modifier.weight(1f), Alignment.CenterStart) {
                        Text(stringResource(name), color = color, fontSize = labelLine * LABEL_TEXT, lineHeight = labelLine, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    ScrollingLines(text, textLine, Modifier.weight(2f))
                }
            }
        }
    }
}

/**
 * A long answer or transcript, two lines at a time: it is written as it arrives and rolls up a line whenever a
 * new one starts, so the newest words are always the ones on show.
 */
@Composable
private fun ScrollingLines(text: String, lineHeight: TextUnit, modifier: Modifier) {
    val scroll = rememberScrollState()
    // Each new piece of text brings its last line into view.
    LaunchedEffect(text) { scroll.animateScrollTo(scroll.maxValue) }
    Box(modifier.verticalScroll(scroll, enabled = false)) {
        Text(text, color = Qs.Text, fontSize = lineHeight * LINE_TEXT, lineHeight = lineHeight, fontWeight = FontWeight.SemiBold)
    }
}

/** The status word's letters against its line (the top third), and the heard or said words' against theirs (two lines in the other two thirds). */
private const val LABEL_TEXT = 0.72f
private const val LINE_TEXT = 0.86f

@Composable
private fun Stat(icon: String, tint: Color, value: String?, sub: String?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        QsIcon(icon, tint, besideText(24))
        Spacer(Modifier.width(5.dp))
        Column {
            QsText(value ?: "–", 20.sp, tint, FontWeight.SemiBold)
            sub?.let { QsText(it, 14.sp, Qs.Muted) }
        }
    }
}

/**
 * White text over whatever the car's bar shows (a light map, a wallpaper) gets a tight black
 * halo with a slight drop, so it reads on any background.
 */
/**
 * Secondary text under the halo. The drawer's mid greys read as a dark smudge once the black
 * halo sits around them on a light map, so the bar's subtitles stay near-white and step down by
 * size and weight instead.
 */
private val BarSoft = Color(0xFFD9E0E8)

/**
 * A nearly clear frosted strip, in the manner of the macOS menu bar: a faint light sheen over a
 * slight dark tint, a fine fixed grain and a hairline rim lit from above. An app overlay cannot
 * blur what is under it on Android 11, so the grain stands in for the frost.
 */
private fun Modifier.frostedGlass(): Modifier {
    // Square and rimless at the top, against the screen's edge: the strip hangs down from it.
    val shape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)
    return clip(shape)
        .background(Color(0x240B1018))
        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.04f))))
        .drawWithCache {
            val random = java.util.Random(7) // fixed seed: the grain stays put between frames
            val count = (size.width * size.height / 70f).toInt()
            fun specks() = List(count) { Offset(random.nextFloat() * size.width, random.nextFloat() * size.height) }
            val light = specks()
            val dark = specks()
            onDrawBehind {
                drawPoints(light, PointMode.Points, Color.White.copy(alpha = 0.07f), strokeWidth = 1.3f)
                drawPoints(dark, PointMode.Points, Color.Black.copy(alpha = 0.07f), strokeWidth = 1.3f)
            }
        }
        .border(1.dp, Brush.verticalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.30f))), shape)
}

@Composable
private fun Shadowed(content: @Composable () -> Unit) {
    // In dp, so the halo is as thick on the car's denser screen as on the emulator.
    val shadow = with(LocalDensity.current) { Shadow(Color.Black, Offset(0f, 1.dp.toPx()), blurRadius = 3.dp.toPx()) }
    CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(shadow = shadow), content = content)
}
