package com.carlosrpg.cherry.quicksettings.ui

import com.carlosrpg.cherry.quicksettings.cluster.ClusterMove
import com.carlosrpg.cherry.quicksettings.cluster.clusterMove
import com.carlosrpg.cherry.quicksettings.notifications.Notices
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.derivedStateOf
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.sp
import com.carlosrpg.cherry.quicksettings.phone.PhoneLink
import com.carlosrpg.cherry.quicksettings.media.RecentApp
import com.carlosrpg.cherry.quicksettings.phone.PhoneApi
import com.carlosrpg.cherry.quicksettings.phone.QrImage
import com.carlosrpg.cherry.quicksettings.settings.AppUpdater
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.Text
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.jconfig.carbus.carinfo.BatteryMode
import app.jconfig.carbus.carinfo.CabinTempSpec
import app.jconfig.carbus.carinfo.FanSpec
import app.jconfig.carbus.carinfo.RegenLevel
import com.carlosrpg.cherry.quicksettings.R
import com.carlosrpg.cherry.quicksettings.trip.Trip
import com.carlosrpg.cherry.quicksettings.app
import com.carlosrpg.cherry.quicksettings.automation.AutomationStore
import com.carlosrpg.cherry.quicksettings.automation.EngModeService
import com.carlosrpg.cherry.quicksettings.car.CarRepository
import com.carlosrpg.cherry.quicksettings.car.CarState
import com.carlosrpg.cherry.quicksettings.media.MediaRepository
import com.carlosrpg.cherry.quicksettings.media.MediaState
import com.carlosrpg.cherry.quicksettings.nav.NavState
import com.carlosrpg.cherry.quicksettings.nav.NavStore
import com.carlosrpg.cherry.quicksettings.settings.Grants
import com.carlosrpg.cherry.quicksettings.settings.QsConfig
import com.carlosrpg.cherry.quicksettings.settings.Side
import com.carlosrpg.cherry.quicksettings.settings.WidgetType
import com.carlosrpg.cherry.quicksettings.util.AppInfo
import com.carlosrpg.cherry.quicksettings.voice.VoiceInput
import com.carlosrpg.cherry.quicksettings.agent.AgentPhase
import com.carlosrpg.cherry.quicksettings.agent.Assistant
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt
import kotlin.math.sign

enum class DrawerMode { SEMI, OPEN }

/** Gap between the drawer and the screen edge; the overlay window itself starts at the edge. */
val DRAWER_EDGE_MARGIN = 16.dp

private const val DRAWER_TAG = "QsDrawer"

/** Everything the drawer can do; the overlay service supplies the navigation callbacks. */
class DrawerActions(
    private val context: Context,
    val car: CarRepository,
    val media: MediaRepository,
    val voice: VoiceInput,
    val toSemi: () -> Unit,
    val toOpen: () -> Unit,
    val close: () -> Unit,
    /** Counts the overlay's heartbeats: a control that reads a value itself re-reads it on each. */
    val ticks: StateFlow<Long>,
    val openSettings: () -> Unit,
    /** Package of the app in front (under the drawer); null when unknown (no usage access). Read off the main thread. */
    val foregroundApp: suspend () -> String?,
    val notices: NoticeActions,
    /** The voice assistant's button: starts listening, or stops it. */
    val assistant: () -> Unit = {},
    /** True while a panel over the drawer (a trip's popup) is open: the drawer's idle timeout waits for it. */
    val holdOpen: (Boolean) -> Unit = {},
) {
    fun openMediaApp() {
        if (media.openApp()) close()
    }

    /** A recent app on the media card: it comes up and plays, so the drawer gets out of the way. */
    fun playRecent(pkg: String) {
        if (media.playApp(pkg)) close()
    }

    /** The card's background tap: bring the media app up, unless it is showing on the cluster. */
    fun mediaToFront() {
        val app = media.state.value.openPackage ?: return
        if (app != cluster.onCluster.value) openMediaApp()
    }

    /** The card's background tap: bring the nav app up, unless it is showing on the cluster (an app with a window on
     *  each screen, such as the patched Waze, brings up its centre one). */
    fun navToFront() {
        val shown = cluster.onCluster.value
        if (shown == null || shown in cluster.dualWindowApps) openNavApp()
    }

    fun openNavApp() {
        if (NavStore.openApp(context)) close()
    }

    /** Wi-Fi through the engineering-menu automation, as the settings button does; the drawer closes first so the run has the screen. */
    fun openWifi() {
        val service = EngModeService.instance
        if (service == null) {
            AutomationStore.enableService(context)
            return
        }
        close()
        service.runNow(EngModeService.Flow.WIFI)
    }

    fun wifiConnected() = EngModeService.wifiConnected(context)

    val cluster get() = context.app.cluster
    val weather get() = context.app.weather
    val trips get() = context.app.trips

    /** Sends the navigation app to the instrument cluster, or brings it back if it is there. */
    fun toggleNavOnCluster() {
        val shown = cluster.onCluster.value
        if (shown != null) cluster.bringBack() else NavStore.navPackage(context)?.let(cluster::sendToCluster)
    }

    /** The header's cluster button: the app in front goes to the instrument cluster, in place of the one there; with none to send, that one comes back; the drawer closes when it worked. */
    fun toggleAppOnCluster() {
        context.app.scope.launch {
            val moved = when (val move = clusterMove(foregroundApp(), cluster.onCluster.value, context.packageName)) {
                is ClusterMove.Send -> cluster.sendToCluster(move.packageName)
                ClusterMove.BringBack -> cluster.bringBack()
                ClusterMove.Nothing -> false
            }
            Log.i(DRAWER_TAG, "cluster button: ${if (moved) "moved" else "nothing moved"}")
            if (moved) close()
        }
    }

    /** The header's update button: Waze first, then this app (its install ends the process). */
    fun updateAll() {
        context.app.scope.launch { AppUpdater.updateAll(context.applicationContext) }
    }

    fun navAppLabel(): String? = NavStore.navPackage(context)?.let { AppInfo.label(context, it) }
    fun navAppIcon(): Bitmap? = NavStore.navPackage(context)?.let { AppInfo.icon(context, it) }
    fun navPackage(): String? = NavStore.navPackage(context)
    fun stopRoute() {
        NavStore.stopRoute()
    }
    fun routeDestination(nav: NavState): String? = NavStore.routeDestination(nav)
    fun appLabel(pkg: String): String? = AppInfo.label(context, pkg)

    /** The route on the card goes on in the chosen nav app: its destination is searched there, and the drawer closes. */
    fun continueRoute(destination: String) {
        closeIf(NavStore.searchDestination(context, destination), "navigation hand-off")
    }
    fun navAppBackdrop(): Bitmap? = NavStore.navPackage(context)?.let { AppInfo.largeIcon(context, it) }
    fun navApps(): List<RecentApp> = NavStore.installedApps(context).map { RecentApp(it, AppInfo.label(context, it) ?: it, AppInfo.icon(context, it)) }

    /** A nav app on the card's rail: it becomes the one that opens from the card and takes voice destinations. */
    fun chooseNavApp(pkg: String) {
        context.app.settings.update { it.copy(navApp = pkg) }
    }

    /** The card that started the current voice input, so only that one shows it listening. */
    var voiceFor by mutableStateOf<WidgetType?>(null)
        private set

    /** Speech goes to the app that owns the media session; no recognizer = open that app. */
    fun voiceMedia() {
        voiceFor = WidgetType.MEDIA
        voice.listen(onText = { query -> closeIf(media.playFromSearch(query), "media") }, onUnavailable = ::openMediaApp)
    }

    /** A voice search that reached its app closes the drawer, so the app shows. */
    private fun closeIf(sent: Boolean, card: String) {
        Log.i(DRAWER_TAG, "voice search ($card): ${if (sent) "sent, closing the drawer" else "no app took it, drawer stays"}")
        if (sent) close()
    }

    /** Speech becomes a destination search in the nav app; no recognizer = open the nav app. */
    fun voiceNav() {
        voiceFor = WidgetType.NAVIGATION
        voiceNavListen()
    }

    private fun voiceNavListen() = voice.listen(
        onText = { query -> closeIf(NavStore.searchDestination(context, query), "navigation") },
        onUnavailable = ::openNavApp,
    )
}

/** Calls [onTouch] for every touch anywhere inside, without consuming it (idle timer). */
fun Modifier.onAnyTouch(onTouch: () -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Initial)
            onTouch()
        }
    }
}

@Composable
fun DrawerRoot(
    mode: DrawerMode,
    config: QsConfig,
    actions: DrawerActions,
    portrait: Boolean,
    maxSemiHeight: Dp,
    closing: Boolean,
    onClosed: () -> Unit,
    onTouch: () -> Unit,
    fromTop: Boolean = false,
    /**
     * 0 while the window is built but hidden (the full drawer is kept ready this way); a new
     * value for each showing, which slides it in from its edge.
     */
    shown: Int = 1,
) {
    val read by actions.car.state.collectAsState()
    val tempTarget by actions.car.cabinTempTarget.collectAsState()
    val fanTarget by actions.car.fanTarget.collectAsState()
    // While a climate change is applied, every control shows where it is going, not the old value.
    val car = read.copy(cabinTempC = tempTarget ?: read.cabinTempC, fanLevel = fanTarget ?: read.fanLevel)
    val media by actions.media.state.collectAsState()
    val nav by NavStore.state.collectAsState()
    val listening by actions.voice.listening.collectAsState()
    // Motion: each state slides in from the drawer's edge (semi → open included), and collapsing
    // slides it back into the edge before the window goes away.
    // A fresh animatable per mode starts at 0 in the very composition that switches mode, so the
    // first frame of the new state is already offscreen (no flash of the end position).
    val slide = remember(mode) { Animatable(0f) }
    val closed by rememberUpdatedState(onClosed)
    LaunchedEffect(mode, closing, shown) {
        when {
            // Hidden: parked off screen, so the next showing starts from the edge on its first frame.
            shown == 0 -> slide.snapTo(0f)
            closing -> {
                slide.animateTo(0f, tween(durationMillis = 260, easing = FastOutLinearInEasing))
                closed()
            }
            else -> slide.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow))
        }
    }
    val left = config.side == Side.LEFT
    Box(
        Modifier
            .graphicsLayer {
                val p = slide.value
                // Whole width (or height) including the margin: the drawer travels fully off screen.
                if (fromTop) {
                    translationY = (1f - p) * -size.height
                } else {
                    translationX = (1f - p) * size.width * (if (left) -1f else 1f)
                }
                alpha = (0.4f + 0.6f * p).coerceIn(0f, 1f)
            }
            // The window is flush with the screen edge; the gap to the edge lives inside it.
            .padding(start = if (left) DRAWER_EDGE_MARGIN else 0.dp, end = if (left) 0.dp else DRAWER_EDGE_MARGIN)
            .onAnyTouch(onTouch)
    ) {
        when (mode) {
            DrawerMode.SEMI -> SemiDrawer(config, car, media, nav, actions, maxSemiHeight)
            DrawerMode.OPEN -> OpenDrawer(config, car, media, nav, actions, listening, portrait, fromTop, shown)
        }
    }
}

@Composable
private fun SemiDrawer(
    config: QsConfig,
    car: CarState,
    media: MediaState,
    nav: NavState?,
    actions: DrawerActions,
    maxHeight: Dp,
) {
    val density = LocalDensity.current
    var hud by remember { mutableStateOf<Hud?>(null) }
    // The guide sits beside the tile being dragged, as in the styleguide.
    val tileCenters = remember { HashMap<WidgetType, Float>() }
    var anchorY by remember { mutableFloatStateOf(0f) }
    var drawerTop by remember { mutableFloatStateOf(0f) }
    var drawerHeight by remember { mutableIntStateOf(0) }

    val drawer = @Composable {
        val shape = RoundedCornerShape(Qs.DrawerRadius)
        Column(
            Modifier.width(120.dp).heightIn(max = maxHeight).clip(shape).background(Qs.Glass)
                .border(1.dp, Qs.Hairline, shape)
                .onGloballyPositioned {
                    drawerTop = it.boundsInRoot().top
                    drawerHeight = it.size.height
                }
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Tiles scroll when they don't fit in the height cap; the buttons stay visible.
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                config.semi.forEach { type ->
                    Box(Modifier.onGloballyPositioned { tileCenters[type] = it.boundsInRoot().center.y }) {
                        SemiTile(type, config, car, media, nav, actions) { next ->
                            if (next != null && hud == null) anchorY = tileCenters[type] ?: anchorY
                            hud = next
                        }
                    }
                }
            }
            Box(Modifier.padding(horizontal = 6.dp).fillMaxWidth().height(1.dp).background(Qs.Hairline))
            GlassButton(Icons.DoubleRight.mirrorFor(config.side), stringResource(R.string.action_open_fully), actions.toOpen, Modifier.width(96.dp), background = Color(0x24FFFFFF))
            GlassButton(Icons.Tune, stringResource(R.string.action_settings), actions.openSettings, Modifier.width(96.dp))
            GlassButton(Icons.ChevronLeft.mirrorFor(config.side), stringResource(R.string.action_close), actions.close, Modifier.width(96.dp))
        }
    }
    val guide = @Composable {
        val current = hud
        if (current != null && drawerHeight > 0) {
            val hudHeightPx = with(density) { HUD_HEIGHT.toPx() }
            val y = (anchorY - drawerTop - hudHeightPx / 2).coerceIn(0f, maxOf(0f, drawerHeight - hudHeightPx))
            Box(Modifier.height(with(density) { drawerHeight.toDp() })) {
                GuideHud(current, car.outsideTempC, Modifier.offset { IntOffset(0, y.roundToInt()) })
            }
        }
    }
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (config.side == Side.RIGHT) guide()
        drawer()
        if (config.side == Side.LEFT) guide()
    }
}

private val HUD_HEIGHT = 230.dp
private val SWIPE_CLOSE = 96.dp
private const val MEDIA_DEAD_DP = 16
// Slow zone 16–100 dp: wide enough to land in on purpose; fast beyond.
private const val MEDIA_BAND_DP = 100
private const val MEDIA_SIDE_DP = 64

/** Icons are drawn for a left drawer; a right drawer points the other way. */
private fun String.mirrorFor(side: Side): String = if (side == Side.LEFT) this else when (this) {
    Icons.DoubleRight -> Icons.DoubleLeft
    Icons.ChevronLeft -> Icons.ChevronRight
    Icons.DoubleLeft -> Icons.DoubleRight
    else -> this
}

/** Per-gesture scratch state; survives the recompositions the guide's updates cause. */
private class GestureMemo {
    var steps = DragSteps(0f, 1f)
    var start = 0
    var target: Any? = null

    fun reset(steps: DragSteps, start: Int) {
        this.steps = steps
        this.start = start
        target = null
    }
}

@Composable
private fun SemiTile(
    type: WidgetType,
    config: QsConfig,
    car: CarState,
    media: MediaState,
    nav: NavState?,
    actions: DrawerActions,
    setHud: (Hud?) -> Unit,
) {
    val density = LocalDensity.current
    val lockPx = with(density) { 24.dp.toPx() }
    val choiceStepPx = with(density) { 64.dp.toPx() }
    val climateStepPx = with(density) { 20.dp.toPx() }
    // Media zones: ±16 dp dead band, slow volume to 100 dp, fast beyond; tracks from 64 dp sideways.
    val mediaDeadPx = with(density) { MEDIA_DEAD_DP.dp.toPx() }
    val mediaBandPx = with(density) { MEDIA_BAND_DP.dp.toPx() }
    val mediaSidePx = with(density) { MEDIA_SIDE_DP.dp.toPx() }
    when (type) {
        WidgetType.MEDIA -> {
            // Zone map around the press point: volume zones step the volume on entry and then
            // repeatedly (1/s, or 2/s in the outer zones) while held; track zones only skip when
            // the finger lifts inside them.
            var zone by remember { mutableStateOf<MediaZone?>(null) }
            fun publish(z: MediaZone?) {
                val now = actions.media.state.value
                setHud(z?.let { Hud.Media(it, now.volume, now.maxVolume, now.volumeKnown, now.volumeSimulated) })
            }
            LaunchedEffect(zone) {
                val z = zone ?: return@LaunchedEffect
                if (!z.isVolume) return@LaunchedEffect
                while (true) {
                    actions.media.volumeStep(z.direction)
                    publish(z)
                    delay(1000L / z.stepsPerSecond)
                }
            }
            MediaTile(media, Modifier.tapOrDrag(
                onTap = actions.media::playPause,
                onDragStart = { zone = MediaZone.NONE; publish(MediaZone.NONE) },
                onDrag = { total ->
                    val next = mediaZone(total, mediaDeadPx, mediaBandPx, mediaSidePx)
                    if (next != zone) {
                        zone = next
                        publish(next)
                    }
                },
                onRelease = {
                    when (zone) {
                        MediaZone.NEXT -> actions.media.next()
                        MediaZone.PREVIOUS -> actions.media.previous()
                        else -> Unit
                    }
                    zone = null
                    publish(null)
                },
                onCancel = { zone = null; publish(null) },
            ))
        }
        WidgetType.CAR_MODE -> {
            val g = remember { GestureMemo() }
            ModeTile(car, Modifier.tapOrDrag(
                onTap = actions.toOpen,
                onDragStart = { g.reset(DragSteps(lockPx, choiceStepPx), 0) },
                onDrag = { total ->
                    val s = g.steps.steps(total)
                    val now = actions.car.state.value
                    when (g.steps.axis) {
                        Axis.VERTICAL -> { // down = next mode in Initial → Smart → Forced
                            val start = (now.batteryMode ?: BatteryMode.INITIAL).ordinal
                            val mode = BatteryMode.entries[(start + s).coerceIn(0, BatteryMode.entries.lastIndex)]
                            g.target = mode
                            setHud(Hud.Mode(now.batteryMode, mode, now.holdTarget))
                        }
                        Axis.HORIZONTAL -> { // right = more regeneration
                            val start = (now.regen ?: RegenLevel.MEDIUM).ordinal
                            val regen = RegenLevel.entries[(start + s).coerceIn(0, RegenLevel.entries.lastIndex)]
                            g.target = regen
                            setHud(Hud.Regen(now.regen, regen))
                        }
                        null -> Unit
                    }
                },
                onRelease = {
                    val now = actions.car.state.value
                    when (val t = g.target) {
                        is BatteryMode -> if (t != now.batteryMode) actions.car.setBatteryMode(t)
                        is RegenLevel -> if (t != now.regen) actions.car.setRegen(t)
                    }
                    setHud(null)
                },
                onCancel = { setHud(null) },
            ))
        }
        WidgetType.CLIMATE -> {
            // Press and drag moves the marker: up/down = temperature, left/right = fan, both at
            // once like the quadrant itself. Written once, on release.
            var startTemp by remember { mutableIntStateOf(0) }
            var startFan by remember { mutableIntStateOf(0) }
            var target by remember { mutableStateOf<Hud.Climate?>(null) }
            ClimateTile(car, Modifier.tapOrDrag(
                onTap = actions.toOpen,
                onDragStart = {
                    val now = actions.car.state.value
                    startTemp = actions.car.cabinTempTarget.value ?: now.cabinTempC ?: CabinTempSpec.MIN
                    startFan = actions.car.fanTarget.value ?: now.fanLevel ?: FanSpec.MIN
                    target = Hud.Climate(startTemp, startFan).also(setHud)
                },
                onDrag = { total ->
                    val next = Hud.Climate(
                        temp = (startTemp - (total.y / climateStepPx).roundToInt()).coerceIn(CabinTempSpec.MIN, CabinTempSpec.MAX),
                        fan = (startFan + (total.x / climateStepPx).roundToInt()).coerceIn(FanSpec.MIN, FanSpec.MAX),
                    )
                    if (next != target) {
                        target = next
                        setHud(next)
                    }
                },
                onRelease = {
                    target?.let { t ->
                        if (t.temp != startTemp) actions.car.setCabinTemp(t.temp)
                        if (t.fan != startFan) actions.car.setFan(t.fan)
                    }
                    target = null
                    setHud(null)
                },
                onCancel = { target = null; setHud(null) },
            ))
        }
        WidgetType.AUTONOMY -> AutonomyTile(car, Modifier.tap(actions.toOpen))
        WidgetType.NAVIGATION -> NavTile(nav, Modifier.tap { if (nav == null) actions.voiceNav() else actions.toOpen() })
        WidgetType.ASSIST -> AssistTile(car, Modifier.tap(actions.toOpen))
        WidgetType.WEATHER -> WeatherTile(actions.weather, Modifier.tap(actions.toOpen))
        WidgetType.TRIPS -> TripTile(actions.trips, Modifier.tap(actions.toOpen))
    }
}

@Composable
private fun GuideHud(hud: Hud, outside: Int?, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier.width(300.dp).height(HUD_HEIGHT).clip(shape).background(Qs.GlassOpen)
            .border(1.dp, Qs.Hairline, shape).padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        when (hud) {
            is Hud.Climate -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ClimateQuadrant(hud.temp, hud.fan, outside, QuadrantStyle.Guide, Modifier.clip(RoundedCornerShape(18.dp)))
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        QsIcon(Icons.Thermometer, Qs.tempColor(hud.temp, outside), 18.dp)
                        QsText("${hud.temp}°", 22.sp, weight = FontWeight.Bold)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        QsIcon(Icons.Wind, Qs.Text, 18.dp)
                        QsText("${hud.fan}", 22.sp, weight = FontWeight.Bold)
                    }
                }
            }
            is Hud.Media -> MediaGuide(hud)
            is Hud.Mode -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BatteryMode.entries.forEach { mode ->
                    val selected = mode == hud.target
                    val current = mode == hud.current
                    val rowShape = RoundedCornerShape(16.dp)
                    Row(
                        Modifier.fillMaxWidth().height(52.dp).clip(rowShape)
                            .background(if (selected) Qs.Mode.copy(alpha = 0.2f) else Color.Transparent)
                            .border(1.dp, if (selected) Qs.Mode.copy(alpha = 0.5f) else if (current) Color(0x33FFFFFF) else Color.Transparent, rowShape)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val color = if (selected) Qs.Mode else Qs.Muted
                        BatteryModeIcon(mode, hud.holdTarget, color, 24.dp)
                        QsText(mode.label(), 15.sp, color, FontWeight.SemiBold, Modifier.weight(1f))
                        if (current && !selected) QsText(stringResource(R.string.hud_current), 12.sp, Qs.Muted)
                        if (selected && mode == BatteryMode.FORCED) hud.holdTarget?.let { QsText(stringResource(R.string.hud_hold_at, it), 13.sp, color) }
                    }
                }
            }
            is Hud.Regen -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                CardLabel(stringResource(R.string.regeneration))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                    RegenLevel.entries.forEachIndexed { i, regen ->
                        val selected = regen == hud.target
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier.fillMaxWidth().height(34.dp + 24.dp * i).clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) Qs.Energy else Qs.Energy.copy(alpha = 0.35f))
                            )
                            val name = regen.label()
                            val text = if (regen == hud.current && !selected) stringResource(R.string.hud_now, name) else name
                            QsText(text, 13.sp, if (selected) Qs.Energy else Qs.Muted, FontWeight.SemiBold, Modifier.padding(top = 8.dp))
                        }
                    }
                }
            }
        }
    }
}

/**
 * The media control card: plain indicators around the volume, + above, − below, previous and
 * next on the sides, laid out like the zones they answer to. The indicator for the zone under
 * the finger gets a border (slow and fast zones look the same; only the rate differs).
 */
@Composable
private fun MediaGuide(hud: Hud.Media) {
    val z = hud.zone
    val up = z == MediaZone.VOLUME_UP || z == MediaZone.VOLUME_UP_FAST
    val down = z == MediaZone.VOLUME_DOWN || z == MediaZone.VOLUME_DOWN_FAST
    Box(Modifier.fillMaxSize()) {
        Indicator(up, true, Modifier.align(Alignment.TopCenter)) {
            QsIcon(Icons.Plus, Qs.Text, 22.dp, strokeWidth = 2.6f)
        }
        Indicator(z == MediaZone.PREVIOUS, true, Modifier.align(Alignment.CenterStart)) {
            QsIcon(Icons.Prev, Qs.Text, 24.dp, filled = true)
        }
        Column(Modifier.align(Alignment.Center).width(150.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (hud.levelKnown) QsText("${hud.volume}", 40.sp, weight = FontWeight.Bold)
            else QsIcon(Icons.Volume, Qs.Text, 30.dp)
            val caption = when (z) {
                MediaZone.NEXT -> stringResource(R.string.hud_release_next)
                MediaZone.PREVIOUS -> stringResource(R.string.hud_release_previous)
                else -> stringResource(if (hud.simulated) R.string.hud_volume_simulated else R.string.hud_media_volume)
            }
            Text(
                caption, color = if (z.isTrack) Qs.Text else Qs.Muted, fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 2,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        Indicator(z == MediaZone.NEXT, true, Modifier.align(Alignment.CenterEnd)) {
            QsIcon(Icons.Next, Qs.Text, 24.dp, filled = true)
        }
        Indicator(down, true, Modifier.align(Alignment.BottomCenter)) {
            QsIcon(Icons.Minus, Qs.Text, 22.dp, strokeWidth = 2.6f)
        }
    }
}

/** A bare glyph; the active one gets a white border. */
@Composable
private fun Indicator(active: Boolean, enabled: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier.height(44.dp).widthIn(min = 44.dp).clip(shape)
            .border(2.dp, if (active) Color.White else Color.Transparent, shape)
            .padding(horizontal = 10.dp)
            .alpha(if (enabled) 1f else 0.35f),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Wide cards span two columns. */
private const val TRIPS_ROW_WEIGHT = 1.5f

fun WidgetType.span(): Int = if (this == WidgetType.MEDIA || this == WidgetType.TRIPS) 2 else 1

/** Packs widgets into rows of [columns] in order; a widget that doesn't fit starts a new row. */
fun packRows(items: List<WidgetType>, columns: Int): List<List<WidgetType>> {
    val rows = mutableListOf<MutableList<WidgetType>>()
    var used = columns
    items.forEach { item ->
        val span = item.span().coerceAtMost(columns)
        if (used + span > columns) {
            rows += mutableListOf<WidgetType>()
            used = 0
        }
        rows.last() += item
        used += span
    }
    return rows
}

/**
 * In the cards' place: the car's page as a QR code (a paired phone opens it, a new one pairs on it), over the
 * internet while the car is connected to the relay, else on the car's Wi-Fi. A tap goes back.
 */
@Composable
private fun PhoneQr(onClose: () -> Unit) {
    val online by PhoneLink.relayConnected.collectAsState()
    val serverUp by PhoneLink.running.collectAsState()
    val carId = LocalContext.current.app.phones.carId
    val lan = remember { PhoneLink.lanAddresses().firstOrNull()?.let { "http://$it:${PhoneApi.PORT}/" } }
    // Only an address that answers: the relay serves the page from the car, so only while the car is connected to it.
    val page = if (online) PhoneLink.relayPage(carId) else lan?.takeIf { serverUp }
    val shape = RoundedCornerShape(Qs.TileRadius)
    // A dimmed backdrop over the whole drawer, the code on a panel in the middle: a tap anywhere puts it away.
    Box(
        Modifier.fillMaxSize().clip(RoundedCornerShape(Qs.DrawerRadius)).background(Color(0xB3000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        Alignment.Center,
    ) {
      Column(
        Modifier.clip(shape).background(Color(0xFF151C28)).border(1.dp, Qs.Hairline, shape).padding(start = 40.dp, top = 16.dp, end = 16.dp, bottom = 32.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
      ) {
        GlassButton(Icons.Close, stringResource(R.string.close), onClose, Modifier.align(Alignment.End))
        when {
            page == null -> QsText(stringResource(if (serverUp) R.string.phones_no_network else R.string.phones_port_busy), 16.sp, Qs.Warm)
            online -> {
                QrImage(page)
                QsText(stringResource(R.string.phones_internet_address, page), 16.sp, Qs.TextSoft)
                QsText(stringResource(R.string.phones_internet_on), 14.sp, Qs.TextSoft)
            }
            else -> {
                QrImage(page)
                QsText(stringResource(R.string.phones_address, page), 16.sp, Qs.TextSoft)
                if (PhoneLink.relayConfigured) QsText(stringResource(R.string.phones_internet_off), 14.sp, Qs.Warm)
                else QsText(stringResource(R.string.phones_relay_missing), 14.sp, Qs.Muted)
            }
        }
      }
    }
}

/** Over the cards while a permission only adb can give is missing: what to do about it. Gone within a beat of the last grant. */
@Composable
private fun MissingGrants(topBar: Boolean, ticks: StateFlow<Long>) {
    val context = LocalContext.current
    val tick by ticks.collectAsState()
    val missing by produceState(false, tick, topBar) { value = withContext(Dispatchers.IO) { Grants.missing(context, topBar) } }
    if (!missing) return
    val shape = RoundedCornerShape(Qs.TileRadius)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Qs.Warm.copy(alpha = 0.16f)).border(1.dp, Qs.Warm.copy(alpha = 0.5f), shape).padding(horizontal = 20.dp, vertical = 14.dp),
        Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.grants_missing), color = Qs.Warm, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.grants_missing_how), color = Qs.Text, fontSize = 16.sp, lineHeight = 22.sp)
    }
}

@Composable
private fun OpenDrawer(
    config: QsConfig,
    car: CarState,
    media: MediaState,
    nav: NavState?,
    actions: DrawerActions,
    listening: Boolean,
    portrait: Boolean,
    fromTop: Boolean,
    shown: Int,
) {
    val shape = RoundedCornerShape(Qs.DrawerRadius)
    val columns = if (portrait) 2 else 4
    // A swipe back toward where the drawer came from closes it: up from the top, else to its side.
    val (dx, dy) = when {
        fromTop -> 0f to -1f
        config.side == Side.LEFT -> -1f to 0f
        else -> 1f to 0f
    }
    val swipePx = with(LocalDensity.current) { SWIPE_CLOSE.toPx() }
    // The cards in the middle, with a column of vertical sliders on each side: climate on the
    // driver's side (read from the head unit, see driverOnRight), volume on the other.
    val context = LocalContext.current
    val driverRight = remember(LocalConfiguration.current) { driverOnRight(context) }
    // This window stays composed while hidden: each opening starts on the cards, not on a QR left showing.
    var showQr by remember(shown) { mutableStateOf(false) }
    val serverUp by PhoneLink.running.collectAsState()
    val phoneReady = config.phoneControl && (PhoneLink.relayConfigured || serverUp)
    val qr = showQr && phoneReady
    // A trip held down on the trips card, shown large over the drawer.
    var bigTrip by remember(shown) { mutableStateOf<Trip?>(null) }
    // The notifications are a second page beside the cards: a swipe right, or the bell, brings them in from the left.
    // Mirrored where a swipe right puts the drawer away. 0 = the cards, 1 = the notifications.
    val page = remember(shown) { Animatable(0f) }
    val pageDir = if (dx > 0f) -1f else 1f
    val scope = rememberCoroutineScope()
    val noticesShown by remember(page) { derivedStateOf { page.value > 0f } }
    Box(Modifier.fillMaxSize()) {
    Box(
        Modifier.fillMaxSize().swipeToClose(dx, dy, swipePx, actions.close).dragPages(page, pageDir, scope)
            .clip(shape).background(Qs.GlassOpen.copy(alpha = config.openOpacity)).border(1.dp, Qs.Hairline, shape),
    ) {
    if (noticesShown) NotificationsPanel(
        actions.notices, config.messageText, actions.ticks, if (pageDir > 0) Icons.ChevronRight else Icons.ChevronLeft,
        onBack = { scope.launch { page.animateTo(0f, PageSpring) } }, actions.holdOpen,
        (if (fromTop) Modifier.nestedScroll(remember(actions) { ScrollToClose(swipePx, actions.close) }) else Modifier).fillMaxSize().graphicsLayer { translationX = (page.value - 1f) * size.width * pageDir }.padding(24.dp),
    )
    Row(
        Modifier.fillMaxSize().graphicsLayer {
            translationX = page.value * size.width * pageDir
            alpha = 1f - 0.6f * page.value.coerceIn(0f, 1f)
        }.padding(24.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (driverRight) VolumeSliders(car, actions) else ClimateSliders(car, actions)
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                // The label and the buttons share the room left and right of the cluster button equally, which keeps it centred.
                Row(Modifier.weight(1f), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    BellButton(Notices.state.collectAsState().value.size) { scope.launch { page.animateTo(1f, PageSpring) } }
                    // The voice assistant, left of the title, while it is switched on in the settings: a tap listens (the drawer
                    // gets out of the way); while a request is under way it is the cancel button.
                    val agent by context.app.agent.config.collectAsState()
                    val agentBusy = Assistant.state.collectAsState().value.phase != AgentPhase.IDLE
                    if (agent.enabled) {
                        if (agentBusy) GlassButton(Icons.Close, stringResource(R.string.agent_cancel), actions.assistant, tint = Qs.Warm, background = Qs.Warm.copy(alpha = 0.24f))
                        else GlassButton(Icons.Mic, stringResource(R.string.agent_button), actions.assistant, tint = Qs.Route, background = Qs.Route.copy(alpha = 0.16f))
                    }
                    CardLabel(stringResource(R.string.quick_panel))
                }
                val tick by actions.ticks.collectAsState()
                // The app in front to the cluster, or back. Dimmed and inert with no cluster display
                // (looked up on each beat, since a display can come and go).
                val hasCluster by produceState(false, tick) { value = withContext(Dispatchers.IO) { actions.cluster.clusterDisplayId() != null } }
                val onCluster = actions.cluster.onCluster.collectAsState().value != null
                GlassButton(
                    Icons.Cluster,
                    stringResource(
                        when {
                            onCluster -> R.string.cluster_bring_back_app
                            !hasCluster -> R.string.cluster_none
                            else -> R.string.cluster_send_app
                        }
                    ),
                    { if (hasCluster || onCluster) actions.toggleAppOnCluster() },
                    tint = when { onCluster -> Qs.Energy; hasCluster -> Qs.Text; else -> Qs.Dim },
                    background = if (onCluster) Qs.Energy.copy(alpha = 0.16f) else Qs.Button,
                    modifier = Modifier.width(Qs.TouchMin * 2),
                )
                Row(Modifier.weight(1f), Arrangement.spacedBy(10.dp, Alignment.End), Alignment.CenterVertically) {
                    // Back to the half drawer only when it came from there (the side handle).
                    if (!fromTop) GlassButton(Icons.DoubleLeft.mirrorFor(config.side), stringResource(R.string.action_back_semi), actions.toSemi)
                    // Blue while the car's Wi-Fi is joined to a network, grey otherwise; re-read every beat.
                    val wifi by produceState(false, tick) { value = withContext(Dispatchers.IO) { actions.wifiConnected() } }
                    GlassButton(Icons.Wifi, stringResource(R.string.auto_wifi_now), actions::openWifi, tint = if (wifi) Qs.Route else Qs.Dim)
                    // Only while an update is out: installs the car's other apps, then this one. The ring is the download.
                    val pending by AppUpdater.pending.collectAsState()
                    val progress by AppUpdater.progress.collectAsState()
                    if (pending.any || progress != null) {
                        Box(contentAlignment = Alignment.Center) {
                            GlassButton(Icons.Download, stringResource(R.string.update_now), actions::updateAll, tint = Qs.Warm, iconSize = 18.dp)
                            progress?.let { done ->
                                Canvas(Modifier.size(38.dp)) {
                                    val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
                                    drawArc(Qs.Warm.copy(alpha = 0.25f), 0f, 360f, false, style = stroke)
                                    drawArc(Qs.Warm, -90f, 360f * done, false, style = stroke)
                                }
                            }
                        }
                    }
                    // The QR code of the car's page (over the internet with a relay), in a panel over the cards. Dimmed and inert without phone control.
                    GlassButton(
                        Icons.Phone, stringResource(R.string.phone_qr), { if (phoneReady) showQr = !showQr },
                        tint = when { qr -> Qs.Route; phoneReady -> Qs.Text; else -> Qs.Dim },
                        background = if (qr) Qs.Route.copy(alpha = 0.16f) else Qs.Button,
                    )
                    // No close button: a swipe back closes the open drawer. Settings twice as wide.
                    GlassButton(Icons.Tune, stringResource(R.string.action_settings), actions.openSettings, Modifier.width(Qs.TouchMin * 2))
                }
            }
            MissingGrants(config.topBar, actions.ticks)
            packRows(config.open, columns).forEach { row ->
                // The trips card holds a deck of three-column cards and a date scale: half again as tall as the others.
                Row(Modifier.weight(if (WidgetType.TRIPS in row) TRIPS_ROW_WEIGHT else 1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { type ->
                        val m = Modifier.weight(type.span().coerceAtMost(columns).toFloat()).fillMaxHeight()
                        // Landscape screens (wide and short) get the compact card layouts; portrait keeps its own.
                        val wide = !portrait
                        when (type) {
                            WidgetType.MEDIA -> MediaCard(media, actions, listening && actions.voiceFor == WidgetType.MEDIA, m, wide)
                            WidgetType.NAVIGATION -> NavCard(nav, actions, listening && actions.voiceFor == WidgetType.NAVIGATION, config.navApp, shown, m, wide)
                            WidgetType.ASSIST -> AssistCard(car, actions, m, wide)
                            WidgetType.CLIMATE -> ClimateCard(car, actions, m, wide, animate = shown != 0)
                            WidgetType.CAR_MODE -> DriveEnergyCard(car, actions, m, wide)
                            WidgetType.AUTONOMY -> RangeCard(car, m)
                            WidgetType.WEATHER -> WeatherCard(actions.weather, m)
                            WidgetType.TRIPS -> TripsCard(actions.trips, shown, { bigTrip = it }, m)
                        }
                    }
                    val used = row.sumOf { it.span().coerceAtMost(columns) }
                    if (used < columns) Spacer(Modifier.weight((columns - used).toFloat()))
                }
            }
        }
        if (driverRight) ClimateSliders(car, actions) else VolumeSliders(car, actions)
    }
    }
    if (qr) PhoneQr { showQr = false }
    bigTrip?.let {
        // Read at leisure: the drawer stays out while the popup is, whatever its idle timeout.
        DisposableEffect(Unit) {
            actions.holdOpen(true)
            onDispose { actions.holdOpen(false) }
        }
        TripPopup(actions.trips, it) { bigTrip = null }
    }
    }
}
