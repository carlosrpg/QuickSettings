package com.carlosrpg.cherry.quicksettings.settings

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carlosrpg.cherry.quicksettings.R
import com.carlosrpg.cherry.quicksettings.app
import com.carlosrpg.cherry.quicksettings.cluster.ClusterLayout
import com.carlosrpg.cherry.quicksettings.cluster.ClusterWidget
import com.carlosrpg.cherry.quicksettings.cluster.TyreFormat
import com.carlosrpg.cherry.quicksettings.cluster.TyreTemp
import com.carlosrpg.cherry.quicksettings.ui.CLUSTER_UNITS
import com.carlosrpg.cherry.quicksettings.ui.CardLabel
import com.carlosrpg.cherry.quicksettings.ui.ClusterData
import com.carlosrpg.cherry.quicksettings.ui.ClusterWidgetView
import com.carlosrpg.cherry.quicksettings.ui.ClusterWidgetsLayer
import com.carlosrpg.cherry.quicksettings.ui.GlassButton
import com.carlosrpg.cherry.quicksettings.ui.Icons
import com.carlosrpg.cherry.quicksettings.ui.Ltr
import com.carlosrpg.cherry.quicksettings.ui.Qs
import com.carlosrpg.cherry.quicksettings.ui.QsIcon
import com.carlosrpg.cherry.quicksettings.ui.QsSlider
import com.carlosrpg.cherry.quicksettings.ui.QsText
import com.carlosrpg.cherry.quicksettings.ui.pressuresText
import com.carlosrpg.cherry.quicksettings.ui.rememberClusterData
import com.carlosrpg.cherry.quicksettings.ui.temperaturesText
import com.carlosrpg.cherry.quicksettings.ui.titleRes
import com.carlosrpg.cherry.quicksettings.ui.wholeBounds
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Where the cluster's widgets go: the cluster in miniature on top, every widget below it. Dragging one onto the
 * miniature places it, dragging it off takes it out, a tap does either. The cluster itself follows the finger.
 */
class ClusterEditorActivity : ComponentActivity() {
    private val store get() = app.clusterWidgets

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Ltr { Editor() } }
    }

    /** The widgets are drawn on the cluster itself for as long as they are being placed. */
    override fun onStart() {
        super.onStart()
        store.previewing.value = true
    }

    /** Left for another app, or closed: the cluster goes back to what it was showing. */
    override fun onStop() {
        super.onStop()
        store.previewing.value = false
        switchCluster(false)
    }

    /** The cluster was switched to the view that shows the widgets. Only ever on the driver's tap: it takes the place of the gauges' own view. */
    private var switched by mutableStateOf(false)

    private fun switchCluster(on: Boolean) {
        if (switched == on) return
        switched = on
        app.cluster.preview(on)
    }

    @Composable
    private fun Editor() {
        val layout by store.layout.collectAsState()
        val data = rememberClusterData()
        // The display may be listed only after the editor opened.
        val hasCluster by produceState(app.cluster.clusterDisplayId() != null) {
            while (!value) {
                delay(DISPLAY_CHECK_MS)
                value = app.cluster.clusterDisplayId() != null
            }
        }
        var canvas by remember { mutableStateOf(Rect.Zero) }
        /** Where each placed widget is on the miniature, for picking it up. */
        val bounds = remember { mutableStateMapOf<ClusterWidget, Rect>() }
        var dragging by remember { mutableStateOf<ClusterWidget?>(null) }
        /** The dragged widget's centre, and how far from it the finger took hold. */
        var centre by remember { mutableStateOf(Offset.Zero) }
        var grip by remember { mutableStateOf(Offset.Zero) }
        /** Its size, which leaving the miniature takes out of the layout. */
        var liftedScale by remember { mutableStateOf(1f) }
        /** The drag has been over the miniature. Until then one from the tray changes nothing: it may be a swipe over the tiles. */
        var entered by remember { mutableStateOf(false) }

        /** The widget the size slider is for; none = all of them. */
        var selected by remember { mutableStateOf<ClusterWidget?>(null) }
        /** Each widget's standard size as fractions of the cluster's, measured in the tray. */
        val sizes = remember { HashMap<ClusterWidget, Pair<Float, Float>>() }
        /** Where the finger came down. A drag is only told once past the touch slop, by when a quick finger has left a small widget. */
        var down by remember { mutableStateOf(Offset.Zero) }

        /** The corner being pulled, as its side of the widget (-1 or 1 each way); null while moving. */
        var corner by remember { mutableStateOf<Offset?>(null) }
        /** The widget as it was when its corner was taken. */
        var before by remember { mutableStateOf(Rect.Zero) }

        /** The selected widget's corner under [finger]. The middle of a small widget still moves it. */
        fun cornerAt(finger: Offset): Offset? {
            val box = selected?.takeIf { s -> store.layout.value.placed.any { it.widget == s } }?.let { bounds[it] } ?: return null
            if (Rect(box.center, minOf(box.width, box.height) * 0.3f).contains(finger)) return null
            return CORNERS.minByOrNull { (box.corner(it) - finger).getDistance() }
                ?.takeIf { (box.corner(it) - finger).getDistance() < CORNER_REACH.value * resources.displayMetrics.density }
        }
        fun at(finger: Offset) = store.layout.value.placed.lastOrNull { bounds[it.widget]?.inflate(FINGER.value * resources.displayMetrics.density)?.contains(finger) == true }?.widget
        fun lift(widget: ClusterWidget, finger: Offset, from: Offset) {
            dragging = widget
            selected = widget
            grip = from - finger
            liftedScale = store.layout.value.placed.firstOrNull { it.widget == widget }?.scale ?: 1f
            centre = from
            entered = canvas.contains(from)
        }
        fun move(finger: Offset) {
            val widget = dragging ?: return
            corner?.let { side ->
                // As with a window: the opposite corner stays, and the widget keeps its proportions.
                val fixed = before.corner(-side)
                val pulled = finger + grip - fixed
                val wanted = liftedScale * maxOf(pulled.x * side.x / before.width, pulled.y * side.y / before.height)
                val scale = wanted.coerceIn(ClusterLayout.SCALES)
                val middle = fixed + Offset(side.x * before.width, side.y * before.height) * (scale / liftedScale / 2)
                store.show(store.layout.value.resized(widget, scale, (middle.x - canvas.left) / canvas.width, (middle.y - canvas.top) / canvas.height))
                return
            }
            centre = finger + grip
            val inside = canvas.contains(centre)
            if (inside) entered = true
            if (!entered) return
            store.show(store.layout.value.with(widget, if (inside) (centre.x - canvas.left) / canvas.width else null, (centre.y - canvas.top) / canvas.height).resized(widget, liftedScale))
        }
        fun drop() {
            if (dragging == null) return
            dragging = null
            corner = null
            store.save()
        }

        Box(Modifier.fillMaxSize().background(Color(0xFF0B1018))) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 28.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    GlassButton(Icons.ChevronLeft, stringResource(R.string.back), ::finish)
                    QsText(stringResource(R.string.cw_panel), 26.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    val show = stringResource(if (switched) R.string.cw_preview_stop else R.string.cw_preview)
                    if (hasCluster) GlassButton(
                        Icons.Cluster, show, { switchCluster(!switched) }, label = show,
                        tint = if (switched) Qs.Mode else Qs.Text, background = if (switched) Qs.Mode.copy(alpha = 0.18f) else Qs.Button,
                    )
                }
                Text(stringResource(if (hasCluster) R.string.cw_editor_hint else R.string.cluster_none), color = Qs.Muted, fontSize = 16.sp)
                val panel = @Composable {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(CLUSTER_RATIO).onGloballyPositioned { canvas = it.wholeBounds() }
                            .clip(RoundedCornerShape(24.dp)).background(Color(0xFF05070B)).border(1.dp, Qs.Hairline, RoundedCornerShape(24.dp))
                            .pointerInput(Unit) { awaitEachGesture { down = awaitFirstDown(requireUnconsumed = false).position } }
                            .pointerInput(Unit) { detectTapGestures { selected = at(canvas.topLeft + it) } }
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = {
                                        val finger = canvas.topLeft + down
                                        val pulled = cornerAt(finger)
                                        val widget = if (pulled != null) selected else at(finger)
                                        if (widget != null) {
                                            before = bounds.getValue(widget)
                                            lift(widget, finger, if (pulled != null) before.corner(pulled) else before.center)
                                            corner = pulled
                                        }
                                    },
                                    onDrag = { change, _ -> change.consume(); move(canvas.topLeft + change.position) },
                                    onDragEnd = ::drop,
                                    onDragCancel = ::drop,
                                )
                            },
                    ) {
                        ClusterBackdrop()
                        ClusterWidgetsLayer(layout, data, Modifier.fillMaxSize()) { widget, at -> bounds[widget] = at }
                        val framed = selected?.takeIf { s -> layout.placed.any { it.widget == s } }
                        Canvas(Modifier.fillMaxSize()) {
                            val box = framed?.let { bounds[it] }?.translate(-canvas.topLeft) ?: return@Canvas
                            drawRect(Qs.Mode, box.topLeft, box.size, style = Stroke(1.5.dp.toPx()))
                            CORNERS.forEach { drawCircle(Color(0xFF05070B), 9.dp.toPx(), box.corner(it)); drawCircle(Qs.Mode, 7.dp.toPx(), box.corner(it)) }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        val one = layout.placed.firstOrNull { it.widget == selected }
                        val size = if (one == null) stringResource(R.string.cw_size_all) else stringResource(R.string.cw_size, stringResource(one.widget.titleRes()))
                        val scale = one?.scale ?: layout.scale
                        QsText(size, 18.sp, weight = FontWeight.SemiBold)
                        key(one?.widget) {
                            QsSlider(
                                scale, ClusterLayout.SCALES, size,
                                { v -> store.layout.value.let { now -> store.show(if (one == null) now.copy(scale = v) else now.resized(one.widget, v)) } },
                                { store.save() }, Modifier.weight(1f), step = 0.1f,
                            )
                        }
                        QsText("${(scale * 100).roundToInt()}%", 18.sp, Qs.Muted)
                    }
                }
                val readings = @Composable {
                    if (layout.placed.any { it.widget == ClusterWidget.TYRES }) TyreReadings(layout, data.car.tyreRaw)
                }
                val tray = @Composable {
                    ClusterWidget.entries.chunked(TILES_PER_ROW).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { widget ->
                                WidgetTile(widget, layout, data, sizes, { selected = it }, Modifier.weight(1f), { finger -> lift(widget, finger, finger) }, ::move, ::drop)
                            }
                            repeat(TILES_PER_ROW - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                // Side by side on a wide screen: a widget is dragged from the tray to the panel, so both must be in view.
                if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp)) { panel(); readings() }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { tray() }
                    }
                } else {
                    panel(); tray(); readings()
                }
            }
            dragging?.takeIf { corner == null && !canvas.contains(centre) }?.let { Lifted(it, centre, liftedScale, layout, data, canvas.height) }
        }
    }

    /** A widget as it looks on the cluster, over its name. Lit while it is on the cluster. */
    @Composable
    private fun WidgetTile(
        widget: ClusterWidget, layout: ClusterLayout, data: ClusterData, sizes: MutableMap<ClusterWidget, Pair<Float, Float>>,
        onSelect: (ClusterWidget?) -> Unit, modifier: Modifier,
        onLift: (Offset) -> Unit, onMove: (Offset) -> Unit, onDrop: () -> Unit,
    ) {
        val on = layout.placed.any { it.widget == widget }
        val shape = RoundedCornerShape(20.dp)
        val title = stringResource(widget.titleRes())
        var origin by remember { mutableStateOf(Offset.Zero) }
        Column(
            modifier.height(136.dp).onGloballyPositioned { origin = it.positionInRoot() }.clip(shape)
                .background(if (on) Qs.Mode.copy(alpha = 0.10f) else Color(0x0AFFFFFF))
                .border(1.dp, if (on) Qs.Mode.copy(alpha = 0.45f) else Color(0x14FFFFFF), shape)
                .toggleable(on, role = Role.Switch) {
                    val now = store.layout.value
                    store.save(if (on) now.with(widget, null) else now.withAdded(widget) { sizes[it] ?: (0f to 0f) })
                    onSelect(widget.takeIf { !on })
                }
                .pointerInput(widget) {
                    detectDragGestures(
                        onDragStart = { onLift(origin + it) },
                        onDrag = { change, _ -> change.consume(); onMove(origin + change.position) },
                        onDragEnd = onDrop, onDragCancel = onDrop,
                    )
                }
                .padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density * tileScale(widget), 1f)) {
                    val unit = LocalDensity.current.density
                    Box(Modifier.wrapContentSize(unbounded = true).onSizeChanged {
                        sizes[widget] = it.width / unit / (CLUSTER_UNITS * CLUSTER_RATIO) to it.height / unit / CLUSTER_UNITS
                    }) { ClusterWidgetView(widget, layout, data) }
                }
            }
            QsText(title, 14.sp, if (on) Qs.Text else Qs.Muted, FontWeight.SemiBold)
        }
    }

    /** The widget under the finger while it is off the miniature: letting go there leaves it out. */
    @Composable
    private fun BoxScope.Lifted(widget: ClusterWidget, centre: Offset, scale: Float, layout: ClusterLayout, data: ClusterData, canvasHeight: Float) = Box(
        Modifier.align(Alignment.TopStart).layout { measurable, c ->
            val content = measurable.measure(c.copy(minWidth = 0, minHeight = 0))
            layout(content.width, content.height) { content.place((centre.x - content.width / 2).roundToInt(), (centre.y - content.height / 2).roundToInt()) }
        }.alpha(0.6f),
    ) {
        CompositionLocalProvider(LocalDensity provides Density(canvasHeight / CLUSTER_UNITS * layout.scale * scale, 1f)) { ClusterWidgetView(widget, layout, data) }
    }

    /** The driver picks the reading that matches the car's own tyre screen (see [TyreFormat]). */
    @Composable
    private fun TyreReadings(layout: ClusterLayout, raw: List<Int>?) {
        val locale = LocalConfiguration.current.locales[0]
        val shape = RoundedCornerShape(20.dp)
        Column(
            Modifier.fillMaxWidth().clip(shape).background(Color(0x0AFFFFFF)).border(1.dp, Color(0x14FFFFFF), shape).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CardLabel(stringResource(R.string.cw_tyres))
            // The one picked stays listed when today's pressures no longer pass for usual ones.
            val picked = layout.tyreFormat
            val found = remember(raw) { raw?.let(TyreFormat::candidates).orEmpty() }
            val choices = if (picked == null || picked in found) found else listOf(picked) + found
            Text(stringResource(if (choices.isEmpty()) R.string.cw_tyres_none else R.string.cw_tyres_hint), color = Qs.Muted, fontSize = 16.sp)
            choices.forEach { format ->
                Choice(raw?.let(format::kpa)?.let { pressuresText(it, locale) }, format == picked) {
                    // Another place for the pressures leaves other numbers over for the temperatures.
                    store.save(store.layout.value.copy(tyreFormat = format.takeIf { it != picked }, tyreTemp = null))
                }
            }
            if (picked == null) return@Column
            val temp = layout.tyreTemp
            val temps = remember(raw, picked) { raw?.let { TyreTemp.candidates(it, picked) }.orEmpty() }
            CardLabel(stringResource(R.string.cw_tyre_temp))
            val tempChoices = if (temp == null || temp in temps) temps else listOf(temp) + temps
            Text(stringResource(if (tempChoices.isEmpty()) R.string.cw_tyre_temp_none else R.string.cw_tyre_temp_hint), color = Qs.Muted, fontSize = 16.sp)
            tempChoices.forEach { t ->
                Choice(raw?.let(t::celsius)?.let(::temperaturesText), t == temp) { store.save(store.layout.value.copy(tyreTemp = t.takeIf { it != temp })) }
            }
        }
    }

    /** A line that can be picked, and picked again to clear it. */
    @Composable
    private fun Choice(text: String?, on: Boolean, onClick: () -> Unit) = Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp))
            .background(if (on) Qs.Mode.copy(alpha = 0.14f) else Qs.Button)
            .selectable(on, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QsText(text ?: "—", 17.sp, if (on) Qs.Mode else Qs.Text, FontWeight.SemiBold, Modifier.weight(1f))
        if (on) QsIcon(Icons.Check, Qs.Mode, 22.dp)
    }

    /** A map in the part of the cluster the car leaves to it. The oval is the car's own, and its size here only approximate. */
    @Composable
    private fun ClusterBackdrop() = Canvas(Modifier.fillMaxSize()) {
        val oval = Path().apply { addOval(Rect(Offset(size.width * 0.1f, 0f), Size(size.width * 0.8f, size.height))) }
        drawPath(oval, Color(0xFF141C27))
        clipPath(oval) {
            val road = Path().apply {
                moveTo(size.width * 0.5f, size.height); lineTo(size.width * 0.5f, size.height * 0.45f)
                quadraticTo(size.width * 0.5f, size.height * 0.25f, size.width * 0.62f, size.height * 0.2f); lineTo(size.width, size.height * 0.05f)
            }
            drawLine(Color(0xFF1E2937), Offset(0f, size.height * 0.62f), Offset(size.width, size.height * 0.5f), size.height * 0.035f)
            drawLine(Color(0xFF1E2937), Offset(size.width * 0.3f, 0f), Offset(size.width * 0.36f, size.height), size.height * 0.025f)
            drawPath(road, Color(0xFF263447), style = Stroke(size.height * 0.06f))
            drawPath(road, Qs.Route.copy(alpha = 0.55f), style = Stroke(size.height * 0.022f))
        }
        drawPath(oval, Color(0x33FFFFFF), style = Stroke(1.dp.toPx()))
    }

    /** [side]: -1 or 1 each way. */
    private fun Rect.corner(side: Offset) = Offset(if (side.x < 0) left else right, if (side.y < 0) top else bottom)

    private companion object {
        val CORNERS = listOf(Offset(-1f, -1f), Offset(1f, -1f), Offset(-1f, 1f), Offset(1f, 1f))
        /** How far from a corner a finger still takes it. */
        val CORNER_REACH = 26.dp
        const val CLUSTER_RATIO = 1920f / 720f
        const val TILES_PER_ROW = 4
        const val TILE_SCALE = 1.05f
        /** The larger ones smaller, to fit their tile. */
        fun tileScale(widget: ClusterWidget) = when (widget) {
            ClusterWidget.TRIP -> 0.7f
            ClusterWidget.TYRES, ClusterWidget.LAST_50 -> 0.78f
            ClusterWidget.MEDIA -> 0.85f
            else -> TILE_SCALE
        }
        const val DISPLAY_CHECK_MS = 2_000L
        /** How far beside a widget a finger still picks it up. */
        val FINGER = 10.dp
    }
}
