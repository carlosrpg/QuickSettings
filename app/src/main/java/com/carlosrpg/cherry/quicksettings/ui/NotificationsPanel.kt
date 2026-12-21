package com.carlosrpg.cherry.quicksettings.ui

import android.app.PendingIntent
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carlosrpg.cherry.quicksettings.R
import com.carlosrpg.cherry.quicksettings.messages.CarMessage
import com.carlosrpg.cherry.quicksettings.notifications.Notice
import com.carlosrpg.cherry.quicksettings.notifications.NoticeAction
import com.carlosrpg.cherry.quicksettings.notifications.Notices
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What a notification in the panel can do beyond going away; the overlay service supplies it. */
class NoticeActions(
    val open: (Notice) -> Unit,
    val press: (PendingIntent) -> Unit,
    /** Reads a message aloud, until done. */
    val read: suspend (CarMessage) -> Unit,
    /** The assistant takes the answer over, in a conversation; false when it cannot. */
    val converse: (Notice) -> Boolean,
    /** One sentence of the driver's; null when nothing was said. */
    val dictate: suspend () -> String?,
    val send: suspend (Notice, NoticeAction, String) -> Boolean,
    /** Stops a reading or a dictation under way. */
    val quiet: () -> Unit,
)

private val CardShape = RoundedCornerShape(26.dp)
private val CardColor = Color(0xFF1A212D)
private val CardOpenColor = Color(0xFF202A39)
private val AnswerBubble = Color(0xFF123A2B)
private val BadgeRed = Color(0xFFFF4D55)

/** How long one card waits for the one above it when all are cleared: they leave like a hand of cards. */
private const val CLEAR_STAGGER_MS = 45L
private const val CLEAR_STAGGERED = 10
private const val LEAVE_MS = 220
private const val SENT_MS = 1_500L

/** The header's bell: how many notifications wait, on a badge; quiet grey without any. */
@Composable
fun BellButton(count: Int, onClick: () -> Unit) = Box {
    GlassButton(
        Icons.Bell, if (count == 0) stringResource(R.string.notices) else stringResource(R.string.notices_waiting, count), onClick,
        tint = if (count > 0) Qs.Text else Qs.Dim, background = if (count > 0) BadgeRed.copy(alpha = 0.18f) else Qs.Button, iconSize = 26.dp,
    )
    if (count > 0) Box(
        Modifier.align(Alignment.TopEnd).offset(7.dp, (-7).dp).height(24.dp).widthIn(min = 24.dp).clip(CircleShape).background(BadgeRed)
            .border(2.dp, Color(0xFF0E121A), CircleShape).padding(horizontal = 6.dp),
        Alignment.Center,
    ) { QsText(if (count > 99) "99+" else "$count", 13.sp, Color.White, FontWeight.Bold) }
}

/**
 * The drawer's second page: every notification waiting, as Android shows them. A tap opens one up to its whole text and
 * its buttons, a swipe either way dismisses it, and the wide button at the bottom dismisses all.
 *
 * @param backIcon points to where the drawer's first page went.
 * @param hold keeps the drawer out while a message is read aloud or answered.
 */
@Composable
fun NotificationsPanel(
    actions: NoticeActions, showText: Boolean, ticks: StateFlow<Long>, backIcon: String,
    onBack: () -> Unit, hold: (Boolean) -> Unit, modifier: Modifier = Modifier,
) {
    val notices by Notices.state.collectAsState()
    val listening by Notices.listening.collectAsState()
    var opened by remember { mutableStateOf<String?>(null) }
    var clearing by remember { mutableStateOf(false) }
    LaunchedEffect(clearing) {
        if (!clearing) return@LaunchedEffect
        // Only what was on the list when the button was pressed: one that arrives during the animation stays.
        val cleared = notices.map { it.key to it.time }.toSet()
        delay(CLEAR_STAGGER_MS * minOf(cleared.size, CLEAR_STAGGERED) + LEAVE_MS)
        Notices.clear(cleared)
        clearing = false
    }
    Column(modifier, Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().height(Qs.TouchMin), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            QsText(stringResource(R.string.notices), 30.sp, weight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
            if (notices.isNotEmpty()) QsText(notices.size.toString(), 24.sp, Qs.Muted)
            Spacer(Modifier.weight(1f))
            GlassButton(backIcon, stringResource(R.string.notices_back), onBack, Modifier.width(Qs.TouchMin * 2), iconSize = 28.dp)
        }
        if (notices.isEmpty()) Empty(listening, Modifier.weight(1f))
        else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                itemsIndexed(notices, key = { _, it -> it.key }) { i, notice ->
                    // The list comes app by app: each app's name once, over its own.
                    if (notices.getOrNull(i - 1)?.app != notice.app) QsText(
                        notice.app, 20.sp, Qs.Muted, FontWeight.SemiBold, Modifier.padding(start = 12.dp, top = if (i == 0) 0.dp else 10.dp, bottom = 10.dp),
                    )
                    NoticeCard(
                        notice, actions, showText || notice.message == null, ticks, opened == notice.key,
                        leaveAfterMs = if (clearing) CLEAR_STAGGER_MS * minOf(i, CLEAR_STAGGERED) else null,
                        onToggle = { opened = if (opened == notice.key) null else notice.key }, hold, Modifier.animateItem(),
                    )
                }
            }
            GlassButton(
                Icons.Trash, stringResource(R.string.notices_clear), { clearing = true }, Modifier.fillMaxWidth(), label = stringResource(R.string.notices_clear),
                size = 84.dp, shape = CardShape, background = Color(0x1FFFFFFF), iconSize = 30.dp, labelSize = 22.sp,
            )
        }
    }
}

/** Nothing waiting, or ([listening] false) no way to know. */
@Composable
private fun Empty(listening: Boolean, modifier: Modifier) = Column(modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    val tint = if (listening) Qs.Energy else Qs.Warm
    Box(
        Modifier.padding(bottom = 10.dp).size(168.dp).clip(CircleShape).background(Brush.radialGradient(listOf(tint.copy(alpha = 0.26f), Color.Transparent))),
        Alignment.Center,
    ) { QsIcon(if (listening) Icons.Check else Icons.Bell, tint, 76.dp, strokeWidth = 1.6f) }
    QsText(stringResource(if (listening) R.string.notices_none else R.string.notices_no_access), 28.sp, weight = FontWeight.SemiBold)
    Text(
        stringResource(if (listening) R.string.notices_none_hint else R.string.notices_no_access_hint), Modifier.widthIn(max = 560.dp),
        color = Qs.Muted, fontSize = 20.sp, lineHeight = 28.sp, textAlign = TextAlign.Center,
    )
}

/** Slides a card with the finger; let go far or fast enough it leaves that way and [onGone] follows, else it comes back. */
@Composable
private fun Modifier.swipeAway(leaveAfterMs: Long?, onGone: () -> Unit): Modifier {
    val gone by rememberUpdatedState(onGone)
    val x = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var width by remember { mutableStateOf(1) }
    // All of them are being cleared: this one goes in its turn, and the panel tells the car once.
    LaunchedEffect(leaveAfterMs != null) {
        if (leaveAfterMs == null) return@LaunchedEffect x.snapTo(0f)
        delay(leaveAfterMs)
        x.animateTo(width.toFloat(), tween(LEAVE_MS))
    }
    return onSizeChanged { width = it.width }.pointerInput(Unit) {
        val velocity = VelocityTracker()
        val fling = FLING_DP.dp.toPx()
        fun settle(v: Float) {
            scope.launch {
                if (leaves(x.value, v, size.width, fling)) {
                    x.animateTo(sign(x.value) * size.width, tween(LEAVE_MS))
                    gone()
                } else x.animateTo(0f, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow))
            }
        }
        detectHorizontalDragGestures(
            onDragStart = { velocity.resetTracking() },
            onDragEnd = { settle(velocity.calculateVelocity().x) },
            onDragCancel = { settle(0f) },
        ) { change, dx ->
            change.consume()
            velocity.addPosition(change.uptimeMillis, change.position)
            scope.launch { x.snapTo(x.value + dx) }
        }
    }.graphicsLayer {
        translationX = x.value
        alpha = (1f - abs(x.value) / size.width).coerceIn(0f, 1f)
    }
}

private const val FLING_DP = 700

/** A swiped card let go at [x] with velocity [v] leaves: past a third of its [width], or flung onwards, not back. */
internal fun leaves(x: Float, v: Float, width: Int, fling: Float): Boolean =
    if (abs(v) > fling) x * v > 0 else abs(x) > width / 3f

@Composable
private fun NoticeCard(
    notice: Notice, actions: NoticeActions, showText: Boolean, ticks: StateFlow<Long>, opened: Boolean,
    leaveAfterMs: Long?, onToggle: () -> Unit, hold: (Boolean) -> Unit, modifier: Modifier,
) {
    val color by animateColorAsState(if (opened) CardOpenColor else CardColor, label = "card")
    val turn by animateFloatAsState(if (opened) 180f else 0f, label = "chevron")
    val dismiss = stringResource(R.string.message_dismiss)
    val count = notice.message?.lines?.size ?: 0
    val text = when {
        showText -> notice.text
        count == 1 -> stringResource(R.string.message_new)
        else -> stringResource(R.string.message_new_many, count)
    }
    Column(
        modifier.fillMaxWidth().swipeAway(leaveAfterMs) { Notices.dismiss(notice.key) }.clip(CardShape).background(color)
            .border(1.dp, if (opened) Qs.Route.copy(alpha = 0.45f) else Qs.Hairline, CardShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(if (opened) R.string.notice_less else R.string.notice_more), onClick = onToggle)
            .semantics { customActions = listOf(CustomAccessibilityAction(dismiss) { Notices.dismiss(notice.key); true }) }
            .padding(20.dp),
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
            Face(notice)
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    QsText(notice.app, 16.sp, Qs.Muted, modifier = Modifier.weight(1f, fill = false))
                    QsText("·  ${ago(notice.time, ticks)}", 16.sp, Qs.Muted)
                }
                QsText(notice.title, 24.sp, weight = FontWeight.Bold)
                AnimatedVisibility(!opened && text.isNotEmpty()) {
                    Text(text, color = Qs.TextSoft, fontSize = 20.sp, lineHeight = 27.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            QsIcon(Icons.ChevronDown, Qs.Muted, 30.dp, modifier = Modifier.graphicsLayer { rotationZ = turn })
        }
        AnimatedVisibility(opened, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Opened(notice, actions, if (showText) null else text, hold)
        }
    }
}

private class Choice(val icon: String?, val label: String, val tint: Color, val onClick: () -> Unit)

/** The whole of a notification, and its buttons. [instead] is shown for a message whose text stays hidden. */
@Composable
private fun Opened(notice: Notice, actions: NoticeActions, instead: String?, hold: (Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<CardStep>(CardStep.Shown) }
    var job by remember { mutableStateOf<Job?>(null) }
    /** The button being answered with: the draft goes to it. */
    var answering by remember { mutableStateOf<NoticeAction?>(null) }
    fun quiet() {
        if (step == CardStep.Reading || step == CardStep.Listening) actions.quiet()
        job?.cancel()
        step = CardStep.Shown
    }
    fun begin(first: CardStep, block: suspend () -> CardStep) {
        quiet()
        step = first
        job = scope.launch { step = block() }
    }
    fun answer(action: NoticeAction) {
        quiet()
        if (actions.converse(notice)) return
        answering = action
        begin(CardStep.Listening) { actions.dictate()?.let(CardStep::Draft) ?: CardStep.Shown }
    }
    fun send(words: String) {
        val action = answering ?: return
        begin(CardStep.Sending) { if (actions.send(notice, action, words)) CardStep.Sent else CardStep.Failed }
    }
    LaunchedEffect(step) {
        if (step != CardStep.Sent) return@LaunchedEffect
        delay(SENT_MS)
        Notices.dismiss(notice.key)
    }
    val busy = step != CardStep.Shown && step != CardStep.Failed
    DisposableEffect(busy) {
        if (busy) hold(true)
        onDispose { if (busy) hold(false) }
    }
    DisposableEffect(Unit) { onDispose { quiet() } }
    val now = step
    val buttons = when (now) {
        CardStep.Listening -> listOf(Choice(Icons.Mic, stringResource(R.string.agent_listening), Qs.Route, ::quiet))
        is CardStep.Draft -> listOf(
            Choice(Icons.Mic, stringResource(R.string.message_again), Qs.Text) { answering?.let(::answer) },
            Choice(Icons.Send, stringResource(R.string.message_send), Qs.Energy) { send(now.text) },
        )
        CardStep.Sending -> listOf(Choice(Icons.Send, stringResource(R.string.message_sending), Qs.Muted) { })
        CardStep.Sent -> listOf(Choice(Icons.Check, stringResource(R.string.message_sent), Qs.Energy) { })
        else -> buildList {
            notice.message?.takeIf { !it.silent }?.let { message ->
                if (now == CardStep.Reading) add(Choice(Icons.Stop, stringResource(R.string.message_stop), Qs.Route, ::quiet))
                else add(Choice(Icons.Volume, stringResource(R.string.message_read), Qs.Route) {
                    begin(CardStep.Reading) { actions.read(message); CardStep.Shown }
                })
            }
            notice.actions.forEach { action ->
                add(
                    when {
                        !action.takesText -> Choice(null, action.title, Qs.Text) { actions.press(action.intent) }
                        now == CardStep.Failed -> Choice(Icons.Mic, stringResource(R.string.message_failed), Qs.EnergyLow) { answer(action) }
                        else -> Choice(Icons.Mic, action.title, Qs.Energy) { answer(action) }
                    }
                )
            }
            if (notice.open != null) add(Choice(Icons.OpenApp, stringResource(R.string.notice_open), Qs.Text) { actions.open(notice) })
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(14.dp)) {
        val message = notice.message
        when {
            instead != null -> Body(instead)
            message != null -> message.lines.forEachIndexed { i, line ->
                Column(Modifier.clip(RoundedCornerShape(Qs.TileRadius)).background(Color(0x12FFFFFF)).padding(horizontal = 18.dp, vertical = 12.dp)) {
                    if (message.group && message.lines.getOrNull(i - 1)?.sender != line.sender) QsText(line.sender, 17.sp, Qs.Route, FontWeight.SemiBold)
                    Body(line.text)
                }
            }
            notice.fullText.isNotEmpty() -> Body(notice.fullText)
        }
        notice.photo?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(RoundedCornerShape(Qs.TileRadius)), contentScale = ContentScale.Crop) }
        if (now is CardStep.Draft) Box(Modifier.align(Alignment.End).clip(RoundedCornerShape(Qs.TileRadius)).background(AnswerBubble).padding(18.dp)) { Body(now.text) }
        // Two or three to a row, whatever their number: wide enough to hit by feel.
        buttons.chunked(if (buttons.size == 4) 2 else 3).forEach { row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                row.forEach {
                    GlassButton(
                        it.icon, it.label, it.onClick, Modifier.weight(1f), label = it.label, size = 72.dp, tint = it.tint,
                        background = it.tint.copy(alpha = 0.14f), shape = RoundedCornerShape(Qs.TileRadius), iconSize = 26.dp, labelSize = 19.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun Body(text: String) = Text(text, color = Qs.Text, fontSize = 21.sp, lineHeight = 29.sp)

/** Who or what it is from: its own picture with the app's icon on the corner, else the app's icon. */
@Composable
private fun Face(notice: Notice, size: Dp = 76.dp) = Box(Modifier.size(size)) {
    val picture = notice.picture
    val icon = notice.icon?.asImageBitmap()
    when {
        picture != null -> {
            Image(picture.asImageBitmap(), null, Modifier.size(size - 4.dp).clip(CircleShape), contentScale = ContentScale.Crop)
            if (icon != null) Image(icon, null, Modifier.align(Alignment.BottomEnd).size(32.dp).clip(CircleShape).background(CardColor).padding(2.dp).clip(CircleShape))
        }
        icon != null -> Box(Modifier.fillMaxSize().clip(CircleShape).background(Color(0x14FFFFFF)), Alignment.Center) {
            Image(icon, null, Modifier.size(size * 0.66f).clip(CircleShape))
        }
        else -> Box(Modifier.fillMaxSize().clip(CircleShape).background(Qs.Route.copy(alpha = 0.3f)), Alignment.Center) { QsIcon(Icons.Bell, Qs.Text, 34.dp) }
    }
}

/** "5 min ago", kept current by the drawer's beat. */
@Composable
private fun ago(time: Long, ticks: StateFlow<Long>): String {
    ticks.collectAsState().value
    val now = System.currentTimeMillis()
    return if (now - time < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.notice_now)
    else DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
}
