package com.carlosrpg.cherry.quicksettings.ui

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.math.PI
import kotlin.math.sin
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.LinearEasing
import android.graphics.Bitmap
import androidx.core.graphics.scale
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.annotation.StringRes
import app.jconfig.carbus.carinfo.ClimateSwitch
import app.jconfig.carbus.carinfo.FcwLevel
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import com.carlosrpg.cherry.quicksettings.car.Assist
import com.carlosrpg.cherry.quicksettings.car.AssistBlock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import app.jconfig.carbus.carinfo.FanSpec
import app.jconfig.carbus.carinfo.CabinTempSpec
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.jconfig.carbus.carinfo.BatteryMode
import app.jconfig.carbus.carinfo.NewEnergyIds
import app.jconfig.carbus.carinfo.RegenLevel
import com.carlosrpg.cherry.quicksettings.R
import com.carlosrpg.cherry.quicksettings.car.CarState
import com.carlosrpg.cherry.quicksettings.media.MediaState
import com.carlosrpg.cherry.quicksettings.media.RecentApp
import com.carlosrpg.cherry.quicksettings.nav.NavState
import kotlin.math.roundToInt

@Composable
fun QsCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    padding: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.clip(shape).background(Qs.Tile).border(1.dp, Color(0x14FFFFFF), shape)
            // A tap anywhere a button doesn't take (buttons handle their own).
            .then(if (onClick != null) Modifier.clickable(onClickLabel = onClickLabel, onClick = onClick) else Modifier)
            .padding(padding),
        content = content,
    )
}

@Composable
fun CardLabel(text: String, modifier: Modifier = Modifier) = Text(
    text.uppercase(), modifier, color = Qs.Muted, fontSize = Qs.Label,
    fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, maxLines = 1,
)

@Composable
fun QsText(text: String, size: TextUnit = Qs.Body, color: Color = Qs.Text, weight: FontWeight = FontWeight.Medium, modifier: Modifier = Modifier) =
    Text(text, modifier, color = color, fontSize = size, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** The media card's buttons, about half again the standard size: tapped by feel while driving. */
private val MEDIA_BUTTON = 70.dp
private val MEDIA_ICON = 32.dp
private val MEDIA_PLAY = 92.dp
private val MEDIA_PLAY_ICON = 40.dp
private val VOLUME_BUTTON_WIDTH = MEDIA_BUTTON * 2
/** Below this the media card's text column is short: see [MediaCardContent]. */
private val MEDIA_TIGHT = 150.dp

/** 56 dp button; with [label] or [leading] it grows to fit. */
@Composable
fun GlassButton(
    icon: String?,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    tint: Color = Qs.Text,
    background: Color = Qs.Button,
    size: Dp = Qs.TouchMin,
    filledIcon: Boolean = false,
    shape: RoundedCornerShape = RoundedCornerShape(Qs.ButtonRadius),
    leading: (@Composable () -> Unit)? = null,
    square: Boolean = label == null && leading == null,
    iconSize: Dp = 22.dp,
    labelSize: TextUnit = 15.sp,
) {
    Row(
        modifier
            .height(size)
            .then(if (square) Modifier.width(size) else Modifier)
            .clip(shape)
            .background(background)
            .border(1.dp, Qs.Hairline, shape)
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = if (square) 0.dp else 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        if (icon != null) QsIcon(icon, tint, iconSize, filled = filledIcon)
        if (label != null) QsText(label, labelSize, tint, FontWeight.SemiBold)
    }
}

/** Segmented control; [selected] is highlighted in [accent]. Every option is ≥ 48 dp tall. */
@Composable
fun <T> Segmented(
    options: List<T>,
    selected: T?,
    label: @Composable (T) -> String,
    accent: Color,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0x47000000)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { option ->
            val on = option == selected
            val shape = RoundedCornerShape(14.dp)
            Box(
                Modifier.weight(1f).height(48.dp).clip(shape)
                    .background(if (on) accent.copy(alpha = 0.18f) else Color.Transparent)
                    .border(1.dp, if (on) accent.copy(alpha = 0.4f) else Color.Transparent, shape)
                    .clickable(role = Role.RadioButton) { onSelect(option) },
                contentAlignment = Alignment.Center,
            ) {
                QsText(label(option), 14.sp, if (on) accent else Color(0xFFB8C3D1), FontWeight.SemiBold)
            }
        }
    }
}

/** "Bring this app to the front": the app's own icon and name, with an open-app glyph. */
@Composable
fun OpenAppChip(icon: Bitmap?, fallback: Color, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    GlassButton(
        icon = Icons.OpenApp, description = stringResource(R.string.open_app, label), onClick = onClick,
        modifier = modifier, label = label, tint = Qs.Text,
        leading = {
            if (icon != null) {
                Image(icon.asImageBitmap(), null, Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)))
            } else {
                Box(Modifier.size(24.dp).clip(RoundedCornerShape(7.dp)).background(fallback))
            }
        },
    )
}

private fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

private const val ASSIST_NOTICE_MS = 4_000L

/** The media card; with cover art, the art is its backdrop, blended in and darkened. */
@Composable
fun MediaCard(media: MediaState, actions: DrawerActions, listening: Boolean, modifier: Modifier = Modifier, wide: Boolean = false) =
    Box(modifier.clip(RoundedCornerShape(24.dp))) {
        media.art?.let { ArtBackdrop(it, Modifier.matchParentSize()) }
        if (wide) MediaCardWide(media, actions, listening, Modifier.fillMaxSize())
        else MediaCardContent(media, actions, listening, Modifier.fillMaxSize())
    }

/** Button size in the landscape card, whose rows are short. */
private val WIDE_BUTTON = 52.dp
private val WIDE_PLAY = 64.dp
/** Controls row width from which mute and the wider volume keys fit too. */
private val WIDE_ROOMY = 420.dp

/**
 * Landscape (wide, short screens): the cover as tall as the card, and beside it two lines, the
 * track with the recent apps and search, then every control.
 */
@Composable
private fun MediaCardWide(media: MediaState, actions: DrawerActions, listening: Boolean, modifier: Modifier) = QsCard(
    modifier, onClick = actions::mediaToFront,
    onClickLabel = stringResource(R.string.open_app, media.appLabel ?: stringResource(R.string.media_app)),
) {
    val appName = media.appLabel ?: stringResource(R.string.media_app)
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.fillMaxHeight().aspectRatio(1f).clip(RoundedCornerShape(18.dp)).background(ArtPlaceholder)) {
            media.art?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    val title = media.title
                        ?: stringResource(if (media.hasAccess) R.string.nothing_playing else R.string.allow_notification_access)
                    QsText(title, 18.sp, weight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        media.appIcon?.let { Image(it.asImageBitmap(), null, Modifier.size(16.dp).clip(RoundedCornerShape(4.dp))) }
                        QsText(listOfNotNull(media.artist, appName).joinToString(" · "), 13.sp, Qs.Muted)
                    }
                }
                media.recent.forEach { RecentAppButton(it, WIDE_BUTTON, actions::playRecent) }
                if (media.packageName != null) GlassButton(
                    Icons.Mic, stringResource(R.string.voice_search_in, appName), actions::voiceMedia,
                    tint = if (listening) Qs.Route else Qs.Text, modifier = Modifier.listeningBorder(listening), size = WIDE_BUTTON,
                )
            }
            if (media.durationMs > 0) {
                val fraction = (media.positionMs / media.durationMs.toFloat()).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x26FFFFFF))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(Color.White))
                }
            }
            // A near miss between buttons does nothing, instead of opening the media app. Mute and
            // the wider volume keys only where the row has room for them.
            BoxWithConstraints(Modifier.fillMaxWidth()) {
            val roomy = maxWidth >= WIDE_ROOMY
            Row(Modifier.fillMaxWidth().pointerInput(Unit) { detectTapGestures { } }, verticalAlignment = Alignment.CenterVertically) {
                GlassButton(Icons.Prev, stringResource(R.string.previous_track), actions.media::previous,
                    shape = RoundedCornerShape(WIDE_BUTTON / 2), filledIcon = true, size = WIDE_BUTTON)
                Gap(8.dp)
                GlassButton(
                    if (media.playing) Icons.Pause else Icons.Play, stringResource(if (media.playing) R.string.pause else R.string.play),
                    actions.media::playPause, size = WIDE_PLAY, background = Color.White, tint = Color(0xFF0B1018),
                    filledIcon = true, shape = RoundedCornerShape(WIDE_PLAY / 2), iconSize = 30.dp,
                )
                Gap(8.dp)
                GlassButton(Icons.Next, stringResource(R.string.next_track), actions.media::next,
                    shape = RoundedCornerShape(WIDE_BUTTON / 2), filledIcon = true, size = WIDE_BUTTON)
                Box(Modifier.weight(1f))
                if (roomy) {
                    GlassButton(if (media.muted) Icons.Mute else Icons.Volume,
                        stringResource(if (media.muted) R.string.unmute else R.string.mute), actions.media::toggleMute, size = WIDE_BUTTON)
                    Gap(8.dp)
                }
                val volumeWidth = if (roomy) WIDE_BUTTON * 1.4f else WIDE_BUTTON
                GlassButton(Icons.Minus, stringResource(R.string.volume_down), { actions.media.volumeStep(-1) },
                    Modifier.width(volumeWidth), size = WIDE_BUTTON)
                Gap(8.dp)
                GlassButton(Icons.Plus, stringResource(R.string.volume_up), { actions.media.volumeStep(1) },
                    Modifier.width(volumeWidth), size = WIDE_BUTTON)
            }
            }
        }
    }
}

/**
 * The cover as the card's background, as the weather card does with its picture: a soft wash of
 * its colours over the whole card, the cover itself on the right fading out toward the text, and
 * a dark veil, deepest on the left and at the bottom, so the text and buttons stay readable.
 */
@Composable
private fun ArtBackdrop(art: Bitmap, modifier: Modifier) = BoxWithConstraints(modifier) {
    // Android 11 has no blur: shrunk to a few pixels and scaled back up smoothly, the cover becomes its colours.
    val wash = remember(art) {
        art.scale(ART_WASH_PX, (ART_WASH_PX * art.height / art.width).coerceAtLeast(1)).asImageBitmap()
    }
    Image(wash, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    Image(
        art.asImageBitmap(), null, Modifier.align(Alignment.CenterEnd).size(maxWidth * 0.6f, maxHeight).fadeTowardStart(),
        contentScale = ContentScale.Crop,
    )
    Box(
        Modifier.fillMaxSize()
            .background(Brush.horizontalGradient(0f to Color(0xE60B1018), 0.45f to Color(0xB30B1018), 1f to Color(0x800B1018)))
            .background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color(0x990B1018)))
    )
}

/** Gone at its start and along its top and bottom edges, so the cover melts into the wash with no hard border. */
private fun Modifier.fadeTowardStart(): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.7f to Color.Black), blendMode = BlendMode.DstIn)
            drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.3f to Color.Black, 0.7f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
        }

/** Width the cover is shrunk to for the wash: small enough to lose all detail. */
private const val ART_WASH_PX = 16

@Composable
private fun MediaCardContent(media: MediaState, actions: DrawerActions, listening: Boolean, modifier: Modifier) = QsCard(
    modifier, onClick = actions::mediaToFront,
    onClickLabel = stringResource(R.string.open_app, media.appLabel ?: stringResource(R.string.media_app)),
) {
    // The recent apps run down the card's left edge, beside everything else.
    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (media.recent.isNotEmpty()) RecentApps(media.recent, actions::playRecent)
        Column(Modifier.weight(1f).fillMaxHeight()) {
            val appName = media.appLabel ?: stringResource(R.string.media_app)
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                val artShape = RoundedCornerShape(18.dp)
                // Square, as tall as the row allows up to 150 dp: a short card's row is lower than that.
                Box(Modifier.heightIn(max = 150.dp).fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true).clip(artShape).background(ArtPlaceholder)) {
                    media.art?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                // A short card (rows shared with other cards): a smaller title, and the times either side of the bar.
                val tight = maxHeight < MEDIA_TIGHT
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        // The chip takes the free space (and ellipsizes in it); Search stays at the end.
                        Box(Modifier.weight(1f)) {
                            if (media.openPackage != null) {
                                OpenAppChip(media.appIcon, Color(0xFFE2557A), appName, actions::openMediaApp)
                            } else if (media.appLabel != null) {
                                // A car source with no app to open (radio): just its name.
                                QsText(appName, 15.sp, Qs.TextSoft, FontWeight.SemiBold)
                            }
                        }
                        // Search goes to the app's media session; the car's own sources have none.
                        if (media.packageName != null) GlassButton(
                            Icons.Mic, stringResource(R.string.voice_search_in, appName), actions::voiceMedia,
                            label = stringResource(if (listening) R.string.listening else R.string.search),
                            tint = if (listening) Qs.Route else Qs.Text,
                            modifier = Modifier.listeningBorder(listening),
                            size = MEDIA_BUTTON, iconSize = MEDIA_ICON,
                        )
                    }
                    val title = media.title
                        ?: stringResource(if (media.hasAccess) R.string.nothing_playing else R.string.allow_notification_access)
                    QsText(title, if (tight) 19.sp else 22.sp, weight = FontWeight.Bold, modifier = Modifier.padding(top = if (tight) 4.dp else 10.dp))
                    QsText(media.artist.orEmpty(), if (tight) 13.sp else 15.sp, Qs.Muted)
                    Box(Modifier.weight(1f))
                    if (media.durationMs > 0) {
                        val fraction = (media.positionMs / media.durationMs.toFloat()).coerceIn(0f, 1f)
                        val bar: @Composable (Modifier) -> Unit = { m ->
                            Box(m.height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x26FFFFFF))) {
                                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(Color.White))
                            }
                        }
                        if (tight) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                QsText(formatTime(media.positionMs), 12.sp, Qs.Muted)
                                bar(Modifier.weight(1f))
                                QsText(formatTime(media.durationMs), 12.sp, Qs.Muted)
                            }
                        } else {
                            bar(Modifier.fillMaxWidth())
                            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                QsText(formatTime(media.positionMs), 12.sp, Qs.Muted)
                                QsText(formatTime(media.durationMs), 12.sp, Qs.Muted)
                            }
                        }
                    }
                }
                }
            }
            // The control row keeps its own gaps: a near miss between buttons does nothing, instead of
            // falling through to the card and opening the media app.
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp).pointerInput(Unit) { detectTapGestures { } },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassButton(
                    Icons.Prev, stringResource(R.string.previous_track), actions.media::previous,
                    shape = RoundedCornerShape(MEDIA_BUTTON / 2), filledIcon = true, size = MEDIA_BUTTON, iconSize = MEDIA_ICON,
                )
                Gap(12.dp)
                GlassButton(
                    if (media.playing) Icons.Pause else Icons.Play, stringResource(if (media.playing) R.string.pause else R.string.play),
                    actions.media::playPause, size = MEDIA_PLAY, background = Color.White, tint = Color(0xFF0B1018),
                    filledIcon = true, shape = RoundedCornerShape(MEDIA_PLAY / 2), iconSize = MEDIA_PLAY_ICON,
                )
                Gap(12.dp)
                GlassButton(
                    Icons.Next, stringResource(R.string.next_track), actions.media::next,
                    shape = RoundedCornerShape(MEDIA_BUTTON / 2), filledIcon = true, size = MEDIA_BUTTON, iconSize = MEDIA_ICON,
                )
                Box(Modifier.weight(1f))
                GlassButton(
                    if (media.muted) Icons.Mute else Icons.Volume,
                    stringResource(if (media.muted) R.string.unmute else R.string.mute), actions.media::toggleMute,
                    size = MEDIA_BUTTON, iconSize = MEDIA_ICON,
                )
                Gap(8.dp)
                // Twice as wide as the other buttons: volume is the one tapped by feel while driving.
                GlassButton(
                    Icons.Minus, stringResource(R.string.volume_down), { actions.media.volumeStep(-1) }, Modifier.width(VOLUME_BUTTON_WIDTH),
                    size = MEDIA_BUTTON, iconSize = MEDIA_ICON,
                )
                Gap(8.dp)
                // On the car the level can't be read; its own volume bar pops up on every step instead.
                if (media.volumeKnown) {
                    val volFraction = if (media.maxVolume > 0) media.volume / media.maxVolume.toFloat() else 0f
                    Box(Modifier.width(90.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0x26FFFFFF))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(if (media.muted) 0f else volFraction).background(Qs.Text))
                    }
                    Gap(8.dp)
                }
                GlassButton(
                    Icons.Plus, stringResource(R.string.volume_up), { actions.media.volumeStep(1) }, Modifier.width(VOLUME_BUTTON_WIDTH),
                    size = MEDIA_BUTTON, iconSize = MEDIA_ICON,
                )
                if (media.volumeKnown) {
                    QsText("${media.volume}", 15.sp, weight = FontWeight.Bold, modifier = Modifier.width(30.dp).padding(start = 6.dp))
                }
            }
        }
    }
}

/**
 * The apps that had a media session lately, as a slim inset rail: a history mark over their icons. A tap
 * brings the app up and plays it.
 */
@Composable
private fun RecentApps(apps: List<RecentApp>, onPlay: (String) -> Unit) {
    Column(
        Modifier.fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(Color(0x38000000))
            .border(1.dp, Qs.Hairline, RoundedCornerShape(22.dp))
            // A near miss between icons does nothing, instead of opening the card's app.
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Small: it only marks the rail; the room goes to the apps.
        QsIcon(Icons.History, Qs.Muted, 14.dp)
        // The apps spread over the rest of the height: big gaps between targets, fewer misses. On a short card
        // they shrink to fit rather than run off the bottom.
        BoxWithConstraints(Modifier.weight(1f).padding(top = 4.dp)) {
            val gap = 6.dp
            val size = minOf(MEDIA_BUTTON, (maxHeight - gap * (apps.size - 1).coerceAtLeast(0)) / apps.size.coerceAtLeast(1))
            Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                apps.forEach { RecentAppButton(it, size, onPlay) }
            }
        }
    }
}

/** One recent app: its icon on a button of [size], as big as the card's own buttons (tapped by feel while driving). [selected] gets a bright border. */
@Composable
private fun RecentAppButton(
    app: RecentApp, size: Dp, onPlay: (String) -> Unit,
    description: String = stringResource(R.string.play_app, app.label), selected: Boolean = false,
) {
    val shape = RoundedCornerShape(Qs.ButtonRadius)
    Box(
        Modifier.size(size).clip(shape).background(Qs.Button)
            .border(if (selected) 2.dp else 1.dp, if (selected) Qs.Route else Qs.Hairline, shape)
            .clickable(role = Role.Button, onClickLabel = description) { onPlay(app.packageName) }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (app.icon != null) Image(app.icon.asImageBitmap(), null, Modifier.size(size * 0.6f).clip(RoundedCornerShape(size * 0.14f)))
        else QsText(app.label.take(1).uppercase(), 20.sp, weight = FontWeight.Bold)
    }
}

/**
 * The nav card. With more than one nav app on the car, a rail on the left picks the one that opens from the
 * card and takes voice destinations; the chosen app's icon is the card's darkened backdrop. [navApp] is the
 * saved choice: passed in so that picking one redraws the card at once.
 */
@Composable
fun NavCard(nav: NavState?, actions: DrawerActions, listening: Boolean, navApp: String?, shown: Int, modifier: Modifier = Modifier, wide: Boolean = false) {
    val chosen = remember(navApp, nav?.packageName) { actions.navPackage() }
    val icon = remember(chosen) { actions.navAppIcon() }
    val backdrop = remember(chosen) { actions.navAppBackdrop() }
    val navigation = stringResource(R.string.navigation)
    val appName = remember(chosen) { actions.navAppLabel() } ?: navigation
    // Read once per showing ([shown]): the full drawer stays composed while hidden, so an app installed or
    // uninstalled meanwhile shows or goes the next time it opens.
    val apps = remember(shown) { actions.navApps() }
    Box(modifier.clip(RoundedCornerShape(24.dp))) {
        backdrop?.let { IconBackdrop(it, Modifier.matchParentSize()) }
        QsCard(
            Modifier.fillMaxSize(), onClick = actions::navToFront,
            onClickLabel = stringResource(R.string.open_app, appName),
        ) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (apps.size > 1) NavAppRail(apps, chosen, nav?.packageName, if (wide) WIDE_BUTTON else Qs.TouchMin, actions::chooseNavApp)
                Column(Modifier.weight(1f).fillMaxHeight()) { NavCardContent(nav, actions, listening, icon, appName, wide, chosen) }
            }
        }
    }
}

/**
 * The nav apps as a slim inset rail, as the media card's recent apps; a tap only picks one (bright border). The icons
 * spread over the card's height when they fit (big gaps, fewer misses) and scroll when there are more than fit.
 */
@Composable
private fun NavAppRail(apps: List<RecentApp>, chosen: String?, guiding: String?, size: Dp, onChoose: (String) -> Unit) =
    BoxWithConstraints(
        Modifier.fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(Color(0x38000000))
            .border(1.dp, Qs.Hairline, RoundedCornerShape(22.dp))
            // A near miss between icons does nothing, instead of opening the card's app.
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(horizontal = 6.dp, vertical = 8.dp),
    ) {
        val fits = size * apps.size + RAIL_GAP * (apps.size - 1).coerceAtLeast(0) <= maxHeight
        Column(
            if (fits) Modifier.fillMaxHeight() else Modifier.verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (fits) Arrangement.SpaceEvenly else Arrangement.spacedBy(RAIL_GAP),
        ) {
            apps.forEach { app ->
                Box {
                    RecentAppButton(app, size, onChoose, stringResource(R.string.nav_use_app, app.label), selected = app.packageName == chosen)
                    // A route in progress in this app: a small blue mark on its corner (display only).
                    if (app.packageName == guiding) {
                        val routeIn = stringResource(R.string.nav_route_in, app.label)
                        Box(
                            Modifier.align(Alignment.TopEnd).size(20.dp).clip(CircleShape).background(Qs.Route)
                                .border(1.5.dp, Color(0xFF0B1018), CircleShape).semantics { contentDescription = routeIn },
                            contentAlignment = Alignment.Center,
                        ) { QsIcon(Icons.NavArrow, Color.White, 12.dp, filled = true) }
                    }
                }
            }
        }
    }

private val RAIL_GAP = 8.dp

/** Ends the route through the nav app's own "exit navigation" action: a small glass button with a red stop, in a corner. */
@Composable
private fun StopRouteButton(appName: String, actions: DrawerActions, modifier: Modifier = Modifier) =
    GlassButton(Icons.Stop, stringResource(R.string.nav_stop, appName), actions::stopRoute, modifier, tint = Color(0xFFE5484D), size = 44.dp, filledIcon = true)

/** An app icon as the card's backdrop, covering it under a dark veil. */
@Composable
private fun IconBackdrop(icon: Bitmap, modifier: Modifier) = Box(modifier) {
    // Covers the card: scaled to its longer side, the rest cropped.
    Image(icon.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    Box(
        Modifier.fillMaxSize()
            .background(Brush.horizontalGradient(0f to Color(0xE60B1018), 0.45f to Color(0xB30B1018), 1f to Color(0x800B1018)))
            .background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color(0x990B1018)))
    )
}

/**
 * In the route's place when the chosen app is not the one guiding: where the route is, and a button that sends its
 * destination to the chosen app (or asks for it by voice when the destination can't be known).
 */
@Composable
private fun ColumnScope.RouteHandOff(nav: NavState, actions: DrawerActions, appName: String) {
    val destination = remember(nav.packageName, nav.text) { actions.routeDestination(nav) }
    val routeApp = nav.appLabel ?: remember(nav.packageName) { actions.appLabel(nav.packageName) } ?: nav.packageName
    Column(
        Modifier.weight(1f).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        QsText(stringResource(R.string.nav_route_in, routeApp), 14.sp, Qs.Muted, FontWeight.SemiBold)
        destination?.let { QsText(it, 18.sp, weight = FontWeight.Bold) }
        val label = stringResource(if (destination != null) R.string.nav_continue_in else R.string.nav_say_for, appName)
        GlassButton(
            if (destination != null) Icons.NavArrow else Icons.Mic, label,
            { if (destination != null) actions.continueRoute(destination) else actions.voiceNav() },
            label = label, tint = Qs.Route,
        )
    }
}

@Composable
private fun ColumnScope.NavCardContent(
    nav: NavState?, actions: DrawerActions, listening: Boolean, icon: Bitmap?, appName: String, wide: Boolean, chosen: String?,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OpenAppChip(icon, Qs.Route, appName, actions::openNavApp, Modifier.weight(1f))
        Gap(10.dp)
        GlassButton(
            Icons.Mic, stringResource(R.string.voice_destination), actions::voiceNav,
            tint = if (listening) Qs.Route else Qs.Text, modifier = Modifier.listeningBorder(listening),
        )
        // The send-to-cluster button is off for now: on the car the app often lands on the wrong
        // display. ClusterProjection and DrawerActions.toggleNavOnCluster stay for when it returns.
    }
    // A route guided by another app than the chosen one: offer to carry it on in the chosen app instead of showing it.
    if (nav != null && !listening && chosen != null && nav.packageName != chosen) {
        RouteHandOff(nav, actions, appName)
        return
    }
    // Without a route the whole middle is the mic; while listening it says so, route or not
    // (a new destination is being asked for).
    if ((nav == null || listening) && wide) {
        // Landscape: too short to stack, so the mark sits beside the words.
        Row(
            Modifier.weight(1f).fillMaxWidth().clickable(onClickLabel = stringResource(R.string.voice_destination), onClick = actions::voiceNav),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        ) {
            if (listening) ListeningMic(32.dp) else QsIcon(Icons.NavArrow, Qs.Route, 36.dp)
            Column {
                QsText(stringResource(if (listening) R.string.listening_ellipsis else R.string.where_to), 18.sp, weight = FontWeight.Bold)
                QsText(stringResource(if (listening) R.string.say_destination else R.string.tap_say_destination), 13.sp, Qs.Muted)
            }
        }
    } else if (nav == null || listening) {
        Column(
            Modifier.weight(1f).fillMaxWidth().clickable(onClickLabel = stringResource(R.string.voice_destination), onClick = actions::voiceNav),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (listening) ListeningMic(48.dp) else QsIcon(Icons.NavArrow, Qs.Route, 48.dp)
            QsText(stringResource(if (listening) R.string.listening_ellipsis else R.string.where_to), 18.sp, weight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
            QsText(stringResource(if (listening) R.string.say_destination else R.string.tap_say_destination), 13.sp, Qs.Muted)
        }
    } else {
        // The next manoeuvre takes all the room the card has; the ETA line only claims space
        // when the nav app actually sends one.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp), contentAlignment = Alignment.CenterStart) {
            // The text needs the width more than the arrow does: nav apps put the distance and
            // the street in one title ("0 ft - toward Main St"), so it gets two lines.
            val arrow = minOf(maxHeight * 0.8f, maxWidth * 0.26f).coerceIn(56.dp, 140.dp)
            val distanceSize = (arrow.value * 0.3f).coerceIn(20f, 36f).sp
            val instructionSize = (arrow.value * 0.17f).coerceIn(14f, 24f).sp
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(arrow * 0.18f)) {
                Box(
                    Modifier.size(arrow).clip(RoundedCornerShape(arrow * 0.26f)).background(Qs.Route),
                    contentAlignment = Alignment.Center,
                ) {
                    if (nav.maneuver != null) Image(nav.maneuver.asImageBitmap(), null, Modifier.size(arrow * 0.7f))
                    else QsIcon(Icons.TurnRight, Color.White, arrow * 0.64f, strokeWidth = 2.6f)
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    nav.title?.let {
                        Text(it, color = Qs.Text, fontSize = distanceSize, lineHeight = distanceSize * 1.1f, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    nav.text?.let {
                        Text(it, color = Qs.TextSoft, fontSize = instructionSize, lineHeight = instructionSize * 1.2f, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    // Lane guidance, when the app sends it (the patched Waze does): white on transparent, set on
                    // the card's own tile surface so it reads as part of the drawer rather than a separate banner.
                    nav.lanes?.let { lanes ->
                        Box(
                            Modifier.padding(top = 4.dp).clip(RoundedCornerShape(12.dp)).background(Qs.Tile)
                                .border(1.dp, Qs.Hairline, RoundedCornerShape(12.dp)).padding(horizontal = 6.dp, vertical = 3.dp),
                        ) {
                            Image(
                                lanes.asImageBitmap(), stringResource(R.string.nav_lanes),
                                Modifier.height(arrow * 0.36f).aspectRatio(lanes.width.toFloat() / lanes.height, matchHeightConstraintsFirst = true),
                                contentScale = ContentScale.Fit,
                            )
                        }
                    }
                }
            }
        }
        // The chosen app guides a route it can end: a stop button at the end of the bottom row, under the separator.
        val stop = nav.stop != null && nav.packageName == chosen
        if (nav.subText != null) {
            Box(Modifier.padding(vertical = 12.dp).fillMaxWidth().height(1.dp).background(Qs.Hairline))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QsIcon(Icons.Pin, Qs.Muted, 18.dp)
                // Two lines: the row is as tall as the stop button anyway.
                Text(
                    nav.subText, Modifier.weight(1f), color = Qs.Text, fontSize = 16.sp, lineHeight = 19.sp,
                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (stop) StopRouteButton(nav.appLabel ?: nav.packageName, actions)
            }
        } else if (stop) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { StopRouteButton(nav.appLabel ?: nav.packageName, actions) }
        }
    }
}

@Composable
fun AssistCard(car: CarState, actions: DrawerActions, modifier: Modifier = Modifier, wide: Boolean = false) = QsCard(modifier) {
    CardLabel(stringResource(R.string.driver_assist))
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 10.dp)) {
        if (wide || maxHeight < ASSIST_ROWS_MIN) {
            // Too short for four rows (landscape, or a short row in portrait): the four switches stand side by side as icons.
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val cell = Modifier.weight(1f)
                AssistRow(Assist.AEB, car.aeb, Icons.Brake, stringResource(R.string.assist_aeb), actions, cell, tile = true)
                CollisionWarningRow(car.collisionWarning, actions, cell, tile = true)
                AssistRow(Assist.AUTO_HOLD, car.autoHold, Icons.AutoHold, stringResource(R.string.assist_auto_hold), actions, cell, tile = true)
                AssistRow(Assist.LANE, car.laneKeep, Icons.Lane, stringResource(R.string.assist_lane), actions, cell, tile = true)
            }
        } else {
            // Fills the card: the gap between the rows grows with it.
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                AssistRow(Assist.AEB, car.aeb, Icons.Brake, stringResource(R.string.assist_aeb), actions)
                CollisionWarningRow(car.collisionWarning, actions)
                AssistRow(Assist.AUTO_HOLD, car.autoHold, Icons.AutoHold, stringResource(R.string.assist_auto_hold), actions)
                AssistRow(Assist.LANE, car.laneKeep, Icons.Lane, stringResource(R.string.assist_lane), actions)
            }
        }
    }
}

/** Four 60 dp rows and the least gap between them; below this the switches go side by side. */
private val ASSIST_ROWS_MIN = 252.dp

@StringRes
private fun AssistBlock.messageRes(): Int = when (this) {
    AssistBlock.IGNITION_OFF -> R.string.assist_block_ignition
    AssistBlock.TOO_FAST -> R.string.assist_block_speed
    AssistBlock.UNAVAILABLE -> R.string.assist_block_unavailable
}

/** Clears a row's "tap again" or "why not" notice after a moment. */
@Composable
private fun NoticeTimeout(active: Boolean, key: Any?, clear: () -> Unit) {
    LaunchedEffect(active, key) {
        if (active) {
            delay(ASSIST_NOTICE_MS)
            clear()
        }
    }
}

@Composable
private fun AssistRow(assist: Assist, on: Boolean?, icon: String, name: String, actions: DrawerActions, modifier: Modifier = Modifier, tile: Boolean = false) {
    val scope = rememberCoroutineScope()
    // Switching a safety function off takes a second tap, as the car's own page asks first.
    var armed by remember { mutableStateOf(false) }
    // Why the car's rules refused the last tap, shown in place of On / Off for a moment.
    var blocked by remember { mutableStateOf<AssistBlock?>(null) }
    NoticeTimeout(armed || blocked != null, blocked) { armed = false; blocked = null }
    val notice = if (armed) R.string.assist_confirm_off else blocked?.messageRes()
    val pill = when (on) {
        true -> stringResource(R.string.pill_on)
        false -> stringResource(R.string.pill_off)
        null -> "--"
    }
    AssistRowFrame(on, icon, name, pill, notice, enabled = on != null, modifier, tile) {
        blocked = null
        if (on == true && assist.confirmOff && !armed) {
            armed = true
        } else {
            armed = false
            scope.launch { blocked = actions.car.toggleAssist(assist) }
        }
    }
}

/** Off, Near, Standard, Far: each tap moves to the next; a step the car's rules block is skipped. */
@Composable
private fun CollisionWarningRow(level: FcwLevel?, actions: DrawerActions, modifier: Modifier = Modifier, tile: Boolean = false) {
    val scope = rememberCoroutineScope()
    var blocked by remember { mutableStateOf<AssistBlock?>(null) }
    NoticeTimeout(blocked != null, blocked) { blocked = null }
    val pill = when (level) {
        FcwLevel.OFF -> stringResource(R.string.pill_off)
        FcwLevel.NEAR -> stringResource(R.string.fcw_near)
        FcwLevel.STANDARD -> stringResource(R.string.fcw_standard)
        FcwLevel.FAR -> stringResource(R.string.fcw_far)
        null -> "--"
    }
    AssistRowFrame(
        level?.let { it != FcwLevel.OFF }, Icons.Collision, stringResource(R.string.assist_fcw), pill,
        blocked?.messageRes(), enabled = level != null, modifier, tile,
    ) {
        scope.launch { blocked = actions.car.cycleCollisionWarning() }
    }
}

@Composable
private fun AssistRowFrame(
    on: Boolean?,
    icon: String,
    name: String,
    pill: String,
    @StringRes notice: Int?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    /** Drawn as an icon tile of the landscape grid instead of a row. */
    tile: Boolean = false,
    onClick: () -> Unit,
) {
    if (tile) return AssistTile(on, icon, name, pill, notice, enabled, modifier, onClick)
    Row(
        Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(16.dp)).background(Color(0x38000000))
            .clickable(enabled = enabled, onClickLabel = name, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AssistRing(on, icon, 40.dp, 22.dp)
        QsText(name, 14.sp, if (on == true) Qs.Text else Qs.Muted, FontWeight.SemiBold, Modifier.weight(1f).padding(start = 12.dp))
        val (text, fg, bg) = when {
            notice != null -> Triple(stringResource(notice), Qs.EnergyLow, Qs.EnergyLow.copy(alpha = 0.16f))
            on == true -> Triple(pill, Qs.Energy, Qs.Energy.copy(alpha = 0.16f))
            else -> Triple(pill, Qs.Muted, Color(0x14FFFFFF))
        }
        Box(Modifier.clip(RoundedCornerShape(10.dp)).background(bg).padding(horizontal = 10.dp, vertical = 5.dp)) {
            QsText(text, 13.sp, fg, FontWeight.Bold)
        }
    }
}

/** The landscape grid's switch: the ring as large as the tile allows, its state (or notice) under it; the name is read out. */
@Composable
private fun AssistTile(on: Boolean?, icon: String, name: String, pill: String, @StringRes notice: Int?, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val text = notice?.let { stringResource(it) } ?: pill
    val fg = when { notice != null -> Qs.EnergyLow; on == true -> Qs.Energy; else -> Qs.Muted }
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(Color(0x38000000))
            .clickable(enabled = enabled, onClickLabel = name, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "$name, $text" }
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val ring = minOf(maxWidth, maxHeight).coerceAtMost(64.dp)
            AssistRing(on, icon, ring, ring * 0.55f)
        }
        Text(
            text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 2, lineHeight = 12.sp,
            overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
fun ClimateCard(car: CarState, actions: DrawerActions, modifier: Modifier = Modifier, wide: Boolean = false, animate: Boolean = true) = QsCard(modifier) {
    // Landscape has no room for the header: A/C joins the other buttons below.
    if (!wide) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CardLabel(stringResource(R.string.climate_driver), Modifier.weight(1f))
        car.outsideTempC?.let { QsText(stringResource(R.string.outside_temp, it), 13.sp, Qs.Muted) }
        ClimateButton(ClimateSwitch.AC, car.acOn, Icons.AirConditioner, stringResource(R.string.climate_ac), "A/C", actions, compact = true)
    }
    // The sliders follow the car while untouched and send their value once, on release.
    var temp by remember { mutableStateOf<Int?>(null) }
    var fan by remember { mutableStateOf<Int?>(null) }
    val shownTemp = temp ?: car.cabinTempC
    val shownFan = fan ?: car.fanLevel
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
    // A short row in portrait keeps the seat and the buttons and drops the sliders: the side sliders set both.
    val sliders = wide || maxHeight >= CLIMATE_SLIDERS_MIN
    Column(Modifier.fillMaxSize()) {
    // Landscape: no room for the seat, so the five buttons share one row above the sliders.
    if (wide) Row(Modifier.weight(1f).fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val cell = Modifier.weight(1f).fillMaxHeight()
        ClimateButton(ClimateSwitch.POWER, car.climateOn, Icons.Power, stringResource(R.string.climate_power), stringResource(R.string.climate_power_short), actions, cell, cell = true)
        ClimateButton(ClimateSwitch.AUTO, car.autoClimate, null, stringResource(R.string.climate_auto), "AUTO", actions, cell, cell = true)
        ClimateButton(ClimateSwitch.SYNC, car.sync, Icons.SyncZones, stringResource(R.string.climate_sync), stringResource(R.string.climate_sync_short), actions, cell, cell = true)
        ClimateButton(ClimateSwitch.RECIRCULATION, car.recirculation, Icons.Recirculate, stringResource(R.string.climate_recirculation), stringResource(R.string.climate_recirculation_short), actions, cell, cell = true)
        ClimateButton(ClimateSwitch.AC, car.acOn, Icons.AirConditioner, stringResource(R.string.climate_ac), "A/C", actions, cell, cell = true)
    } else Row(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceEvenly) {
            ClimateButton(ClimateSwitch.POWER, car.climateOn, Icons.Power, stringResource(R.string.climate_power), stringResource(R.string.climate_power_short), actions)
            ClimateButton(ClimateSwitch.AUTO, car.autoClimate, null, stringResource(R.string.climate_auto), "AUTO", actions)
        }
        SeatAirflow(
            shownTemp, shownFan, car.outsideTempC, airOn = car.climateOn != false,
            description = stringResource(R.string.desc_climate, shownTemp?.toString() ?: "--", shownFan?.toString() ?: "--"),
            modifier = Modifier.weight(1f).fillMaxHeight(), animate = animate,
        )
        Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceEvenly) {
            ClimateButton(ClimateSwitch.SYNC, car.sync, Icons.SyncZones, stringResource(R.string.climate_sync), stringResource(R.string.climate_sync_short), actions)
            ClimateButton(ClimateSwitch.RECIRCULATION, car.recirculation, Icons.Recirculate, stringResource(R.string.climate_recirculation), stringResource(R.string.climate_recirculation_short), actions)
        }
    }
    val tempSlider = @Composable { m: Modifier ->
        HorizontalSlider(
            shownTemp, CabinTempSpec.MIN..CabinTempSpec.MAX, Icons.Thermometer,
            shownTemp?.let { "$it°" } ?: "--", stringResource(R.string.slider_temperature),
            Brush.horizontalGradient(tempScale(shownTemp, car.outsideTempC)),
            onChange = { temp = it },
            onFinished = { temp?.takeIf { it != car.cabinTempC }?.let(actions.car::setCabinTemp); temp = null },
            modifier = m,
        )
    }
    val fanSlider = @Composable { m: Modifier ->
        HorizontalSlider(
            shownFan, FanSpec.MIN..FanSpec.MAX, Icons.Wind,
            shownFan?.toString() ?: "--", stringResource(R.string.slider_fan),
            Brush.horizontalGradient(listOf(Qs.Route.copy(alpha = 0.55f), Qs.Route)),
            onChange = { fan = it },
            onFinished = { fan?.takeIf { it != car.fanLevel }?.let(actions.car::setFan); fan = null },
            modifier = m,
        )
    }
    if (sliders) {
        tempSlider(Modifier)
        Spacer(Modifier.height(8.dp))
        fanSlider(Modifier)
    }
    }
    }
}

/** The seat row with its two buttons a side, plus both sliders; below this the sliders are left out. */
private val CLIMATE_SLIDERS_MIN = 250.dp

/** The temperature slider's fill: the scale walked from the coldest setting, so its end shows the chosen one. */
private fun tempScale(temp: Int?, outside: Int?): List<Color> =
    temp?.let { t -> (CabinTempSpec.MIN..t).map { Qs.tempColor(it, outside) } }?.takeIf { it.size > 1 } ?: List(2) { Qs.tempColor(temp, outside) }

/** Width over height of the seat image. */
private const val SEAT_ASPECT = 480f / 551f

/**
 * The seated occupant with the wind blowing at it over a dial (the styleguide's "Gusts"). Behind, a dark grey
 * dial: the fan level on ten segments, and a fan that turns faster as the level rises. In front, wind curls in
 * the temperature slider's colours with a thin black edge: two faint ones at level 1, one more every three
 * levels (2,2,2,3,3,3,4,4,4,5), each level longer and brighter. Off is a grey dashed line on an unlit dial.
 * The seat sits between the two: over the dial, under the curls.
 */
@Composable
private fun SeatAirflow(temp: Int?, fan: Int?, outside: Int?, airOn: Boolean, description: String, modifier: Modifier = Modifier, animate: Boolean = true) {
    val level = fan?.takeIf { airOn && it in FanSpec.MIN..FanSpec.MAX } ?: 0
    val colors = tempScale(temp, outside)
    BoxWithConstraints(modifier.semantics { contentDescription = description }) {
        // The seat keeps its shape: as tall as the box allows, unless the box is too narrow for that.
        val seatHeight = minOf(maxHeight * 0.96f, maxWidth / SEAT_ASPECT)
        val seatWidth = seatHeight * SEAT_ASPECT
        // Still while the drawer is hidden: its window stays composed, and the motion is a frame loop.
        val phase = if (level > 0 && animate) rememberGustPhase() else null
        // The dial behind the seat, the curls in front of it.
        Gusts(level, colors, seatWidth, seatHeight, phase, front = false)
        // A fifth smaller than the room it is given, on the right and centred top to bottom; the dial and curls keep their size.
        Image(
            painterResource(R.drawable.climate_seat), contentDescription = null,
            modifier = Modifier.align(Alignment.CenterEnd).width(seatWidth * SEAT_SCALE).height(seatHeight * SEAT_SCALE),
        )
        Gusts(level, colors, seatWidth, seatHeight, phase, front = true)
    }
}

/** The motion's cycle (0..1), read when drawn so only the drawing repeats each frame. */
@Composable
private fun rememberGustPhase(): () -> Float {
    val cycle = rememberInfiniteTransition(label = "gusts").animateFloat(
        0f, 1f, infiniteRepeatable(tween(GUST_CYCLE_MS, easing = LinearEasing)), label = "gustsPhase",
    )
    return { cycle.value }
}

private const val SEAT_SCALE = 0.8f

/** One 12 s cycle: every motion repeats a whole number of times in it, so nothing jumps at the wrap. */
private const val GUST_CYCLE_MS = 12_000

/** The curls' lengths as shares of the longest, top to bottom. */
private val CURL_LENGTHS = floatArrayOf(1f, 0.62f, 0.85f, 0.5f, 0.72f)

/** One fan blade pointing up from the dial's centre, in the grid's units. */
private const val ROTOR_BLADE = "M49 50C40.6 41.6 39.4 22.4 49 18.8C58.6 22.4 58.6 39.2 49 50Z"
private val DIAL_CENTRE = Offset(49f, 50f)
private val DialLit = Qs.TextSoft.copy(alpha = 0.22f)
private val DialTrack = Color.White.copy(alpha = 0.05f)
private val DialFan = Qs.TextSoft.copy(alpha = 0.2f)
private val DialFanOff = Qs.Dim.copy(alpha = 0.2f)

/**
 * The dial (under the seat) or, [front], the curls (over it), drawn in a 150 × 100 grid tied to the room the seat
 * is given (96 units tall, its left edge at 66.4) so they keep their shape at any size. [phase] is the motion's
 * cycle (0..1), or null to draw it still.
 */
@Composable
private fun Gusts(level: Int, colors: List<Color>, seatWidth: Dp, seatHeight: Dp, phase: (() -> Float)?, front: Boolean) {
    val blade = remember { PathParser().parsePathString(ROTOR_BLADE).toPath() }
    val layer = remember { Paint() }
    Canvas(Modifier.fillMaxSize()) {
        val unit = seatHeight.toPx() / 96f
        // In a box narrower than the grid the curls slide over the seat rather than off the left edge.
        val left = (size.width - seatWidth.toPx() - 66.4f * unit).coerceAtLeast(0f)
        // Centred top to bottom, as the seat is.
        val top = (size.height - 100f * unit) / 2
        val cycle = phase?.invoke() ?: 0f
        // Each curl is drawn black, then coloured, in one layer: a faint curl fades together with its edge.
        fun curl(path: Path, alpha: Float, brush: Brush, effect: PathEffect? = null) {
            layer.alpha = alpha
            drawContext.canvas.saveLayer(Rect(-20f, -20f, 170f, 120f), layer)
            drawPath(path, Color.Black, style = Stroke(6.9f, cap = StrokeCap.Round, pathEffect = effect))
            drawPath(path, brush, style = Stroke(4.5f, cap = StrokeCap.Round, pathEffect = effect))
            drawContext.canvas.restore()
        }
        translate(left, top) {
            scale(unit, pivot = Offset.Zero) {
                if (!front) {
                    for (i in 0 until 10) {
                        drawArc(
                            if (i < level) DialLit else DialTrack, 135f + i * 27f + 2f, 23f, false,
                            Offset(DIAL_CENTRE.x - 44f, DIAL_CENTRE.y - 44f), Size(88f, 88f), style = Stroke(9f),
                        )
                    }
                    // About 3.8 s a turn at level 1, 0.7 s at 10.
                    val turns = (3 * (0.5f + 0.55f * level)).roundToInt()
                    rotate(cycle * 360f * turns, DIAL_CENTRE) {
                        repeat(3) { rotate(120f * it, DIAL_CENTRE) { drawPath(blade, if (level > 0) DialFan else DialFanOff) } }
                    }
                } else if (level == 0) {
                    val off = Path().apply { moveTo(8f, 50f); lineTo(58f, 50f) }
                    curl(off, 0.7f, SolidColor(Qs.Dim), PathEffect.dashPathEffect(floatArrayOf(3f, 8f)))
                } else {
                    val count = 2 + (level - 1) / 3
                    val longest = 30f + 4f * level // ends short of the body at 10
                    val alpha = 0.45f + 0.55f * (level - 1) / 9f
                    for (k in 0 until count) {
                        val y = 50f + (k - (count - 1) / 2f) * 14f
                        val end = 8f + longest * CURL_LENGTHS[k]
                        val up = y <= 50f
                        val path = Path().apply {
                            moveTo(8f, y)
                            lineTo(end, y)
                            // The wind mark's hook: round the end and back over the line (under it, below the middle).
                            arcTo(Rect(Offset(end, if (up) y - 7f else y + 7f), 7f), if (up) 90f else -90f, if (up) -270f else 270f, false)
                        }
                        // A gentle sway, staggered per curl, more often at higher levels.
                        val sway = if (phase == null) 0f else sin(2 * PI * (cycle * (level + 1) + k * 0.17f)).toFloat()
                        val strength = if (phase == null) 1f else 0.825f + 0.175f * sway
                        translate(left = 3f * sway) { curl(path, alpha * strength, Brush.horizontalGradient(colors, 8f, end + 7f)) }
                    }
                }
            }
        }
    }
}

/**
 * One of the climate panel's buttons: a symbol over a short [label] (or the label alone when
 * there is no [icon], as AUTO on the car's own panel), lit from the car's state with a dot in its
 * corner, flipped on tap. [compact] is a small pill for the card's header.
 */
@Composable
private fun ClimateButton(
    switch: ClimateSwitch, on: Boolean?, icon: String?, name: String, label: String,
    actions: DrawerActions, modifier: Modifier = Modifier, compact: Boolean = false,
    /** Sized by [modifier] (a row of equal buttons, landscape) instead of the fixed size. */
    cell: Boolean = false,
) {
    val state = onOffLabel(on)
    val tint = when (on) { true -> Qs.Energy; false -> Qs.TextSoft; null -> Qs.Dim }
    val shape = RoundedCornerShape(if (compact) 16.dp else Qs.ButtonRadius)
    Box(
        modifier.then(if (cell) Modifier else if (compact) Modifier.height(32.dp) else Modifier.size(68.dp, 58.dp))
            .clip(shape)
            .background(if (on == true) Qs.Energy.copy(alpha = 0.16f) else Qs.Button)
            .border(1.dp, if (on == true) Qs.Energy.copy(alpha = 0.45f) else Qs.Hairline, shape)
            .clickable(role = Role.Button, onClickLabel = name) { actions.car.toggleClimate(switch) }
            .semantics { contentDescription = "$name, $state" },
        contentAlignment = Alignment.Center,
    ) {
        if (compact) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                icon?.let { QsIcon(it, tint, 16.dp) }
                QsText(label, 13.sp, tint, FontWeight.Bold)
            }
        } else {
            Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(6.dp).clip(CircleShape).background(if (on == true) Qs.Energy else Qs.Hairline))
            if (icon == null) {
                QsText(label, if (cell) 12.sp else 15.sp, tint, FontWeight.Bold)
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    QsIcon(icon, tint, 22.dp)
                    QsText(label, 11.sp, tint)
                }
            }
        }
    }
}

@Composable
fun DriveEnergyCard(car: CarState, actions: DrawerActions, modifier: Modifier = Modifier, wide: Boolean = false) = QsCard(modifier) {
    // Two buttons, each a symbol of the current state; a tap moves to the next one.
    Row(Modifier.weight(3f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CycleButton(
            stringResource(R.string.battery_mode), car.batteryMode?.label() ?: "--", Modifier.weight(1f), wide,
            onClick = { actions.car.setBatteryMode(nextOf(BatteryMode.entries, car.batteryMode)) },
        ) { size -> BatteryModeIcon(car.batteryMode, car.holdTarget, Qs.Mode, size, strokeWidth = 1.6f) }
        CycleButton(
            stringResource(R.string.regeneration), car.regen?.label() ?: "--", Modifier.weight(1f), wide,
            onClick = { actions.car.setRegen(nextOf(RegenLevel.entries, car.regen)) },
        ) { size -> RegenDial(car.regen, size) }
    }
    // The hold target is always shown, so the card keeps one layout; it only works in Forced,
    // so anywhere else it is greyed out and disabled. Written once on release, not per step.
    val forced = car.batteryMode == BatteryMode.FORCED
    var dragging by remember { mutableStateOf(false) }
    var value by remember { mutableFloatStateOf((car.holdTarget ?: 50).toFloat()) }
    if (!dragging) value = (car.holdTarget ?: 50).toFloat()
    Spacer(Modifier.height(12.dp))
    // Same inset as the segmented controls above and below, so all three line up.
    Column(Modifier.padding(horizontal = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            QsText(stringResource(R.string.hold_battery_at), 13.sp, if (forced) Qs.TextSoft else Qs.Dim, FontWeight.SemiBold)
            QsText("${value.toInt()}%", 15.sp, if (forced) Qs.Mode else Qs.Dim, FontWeight.Bold)
        }
        QsSlider(
            value = value,
            range = NewEnergyIds.SOC_TARGET_MIN.toFloat()..NewEnergyIds.SOC_TARGET_MAX.toFloat(),
            description = stringResource(R.string.hold_target_desc),
            onChange = { dragging = true; value = it },
            onFinished = { dragging = false; actions.car.setHoldTarget(value.roundToInt()) },
            accent = Qs.Mode,
            step = 5f,
            enabled = forced,
        )
    }
}

/** The state after [current] in [all], wrapping round; the first when nothing is known yet. */
private fun <T> nextOf(all: List<T>, current: T?): T = all[(all.indexOf(current) + 1) % all.size]

/** A big button that shows one state as a symbol and steps to the next on tap. */
@Composable
private fun CycleButton(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    /** Landscape: too short to stack three things, so the symbol sits beside the value and the title is only read out. */
    wide: Boolean = false,
    onClick: () -> Unit,
    symbol: @Composable (size: Dp) -> Unit,
) {
    if (wide) return Row(
        modifier.fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(Qs.Button)
            .clickable(onClickLabel = title, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "$title, $value" }
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        BoxWithConstraints(Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true), contentAlignment = Alignment.Center) {
            symbol(maxHeight * 0.9f)
        }
        QsText(value, 13.sp, Qs.TextSoft, FontWeight.SemiBold)
    }
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(Qs.Button)
            .clickable(onClickLabel = title, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "$title, $value" }
            .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CardLabel(title)
        // The symbol is the point of the button: it takes all the room the two texts leave.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
            symbol(minOf(maxWidth, maxHeight) * 0.8f)
        }
        QsText(value, 13.sp, Qs.TextSoft, FontWeight.SemiBold)
    }
}

@Composable
fun RangeCard(car: CarState, modifier: Modifier = Modifier) = QsCard(modifier) {
    CardLabel(stringResource(R.string.range))
    // The same mirrored gauge as the semi-open tile, sized to the card.
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
        // As large as the card allows, leaving the corners free for the four values.
        MirrorRangeLarge(
            car.batterySoc, car.electricRangeKm, car.fuelPercent, car.fuelRangeKm, car.chargeLimit,
            Qs.chargeColor(car.batterySoc), minOf(maxHeight, maxWidth * 0.78f),
        )
    }
}

/** A route-blue border that pulses while [active]: the button that is listening. */
@Composable
fun Modifier.listeningBorder(active: Boolean): Modifier {
    if (!active) return this
    val pulse by rememberInfiniteTransition(label = "listening").animateFloat(
        0.3f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "border",
    )
    return drawWithContent {
        drawContent()
        val w = 2.5.dp.toPx()
        val r = Qs.ButtonRadius.toPx()
        drawRoundRect(
            Qs.Route.copy(alpha = pulse), Offset(w / 2, w / 2), Size(size.width - w, size.height - w),
            CornerRadius(r, r), style = Stroke(w),
        )
    }
}

/** A mic on a route-blue disc with rings spreading out of it: voice input is listening. */
@Composable
private fun ListeningMic(dot: Dp) {
    val spread by rememberInfiniteTransition(label = "listening").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1_400, easing = LinearEasing)), label = "rings",
    )
    Box(Modifier.size(dot * 2), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val base = dot.toPx() / 2
            // Two rings half a cycle apart, each growing to twice the disc and fading out.
            for (i in 0..1) {
                val q = (spread + i * 0.5f) % 1f
                drawCircle(Qs.Route.copy(alpha = (1f - q) * 0.45f), radius = base * (1f + q))
            }
        }
        Box(Modifier.size(dot).clip(CircleShape).background(Qs.Route), contentAlignment = Alignment.Center) {
            QsIcon(Icons.Mic, Color.White, dot * 0.55f)
        }
    }
}
