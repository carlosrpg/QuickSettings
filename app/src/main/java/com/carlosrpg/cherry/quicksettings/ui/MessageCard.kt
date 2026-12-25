package com.carlosrpg.cherry.quicksettings.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carlosrpg.cherry.quicksettings.R
import com.carlosrpg.cherry.quicksettings.messages.CarCall
import com.carlosrpg.cherry.quicksettings.messages.CarMessage

/** Where the card is with its message: just shown, being read aloud, or with an answer dictated, on its way, or refused. */
sealed interface CardStep {
    data object Shown : CardStep
    data object Reading : CardStep
    data object Listening : CardStep
    data class Draft(val text: String) : CardStep
    data object Sending : CardStep
    data object Sent : CardStep
    data object Failed : CardStep
}

class MessageActions(
    val read: () -> Unit,
    val stopReading: () -> Unit,
    val reply: () -> Unit,
    val send: (String) -> Unit,
    val markRead: () -> Unit,
    /** Mutes the conversation in WhatsApp itself, for a while. */
    val mute: () -> Unit,
    val open: () -> Unit,
    val dismiss: () -> Unit,
)

private val Bubble = Color(0xFF123A2B)
private val WhatsAppGreen = Color(0xFF21C063)

/**
 * A new message over whatever is on screen, the way Android Auto shows one: who wrote, every unread message of the
 * conversation (when [showText]), and large buttons, to hear them, to answer by voice, to be done with them and to
 * mute the conversation (where that can be done). A tap on the message opens the chat. A message from a muted group
 * has no buttons.
 */
@Composable
fun MessageCard(message: CarMessage, step: CardStep, showText: Boolean, actions: MessageActions) {
    val shape = RoundedCornerShape(Qs.DrawerRadius)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Color(0xFF0E121A)).border(1.dp, Qs.Hairline, shape).padding(20.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Qs.TileRadius)).clickable(role = Role.Button, onClickLabel = stringResource(R.string.message_open), onClick = actions.open),
            Arrangement.spacedBy(18.dp), Alignment.CenterVertically,
        ) {
            Picture(message)
            Column(Modifier.weight(1f)) {
                QsText(message.title, 28.sp, weight = FontWeight.Bold)
                val count = message.lines.size
                if (!showText) Text(
                    if (count == 1) stringResource(R.string.message_new) else stringResource(R.string.message_new_many, count),
                    color = Qs.TextSoft, fontSize = 24.sp, lineHeight = 31.sp,
                ) else {
                    // All of them, the newest in view: more than fit scroll.
                    val scroll = rememberScrollState()
                    LaunchedEffect(count) { scroll.scrollTo(scroll.maxValue) }
                    Column(Modifier.heightIn(max = 250.dp).verticalScroll(scroll), Arrangement.spacedBy(4.dp)) {
                        message.lines.forEachIndexed { i, line ->
                            if (message.group && message.lines.getOrNull(i - 1)?.sender != line.sender) QsText(line.sender, 18.sp, Qs.Route, FontWeight.SemiBold)
                            Text(line.text, color = Qs.TextSoft, fontSize = 24.sp, lineHeight = 31.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            GlassButton(Icons.Close, stringResource(R.string.message_dismiss), actions.dismiss, size = 64.dp, iconSize = 28.dp)
        }
        if (step is CardStep.Draft) Text(
            step.text, Modifier.fillMaxWidth().clip(RoundedCornerShape(Qs.TileRadius)).background(Bubble).padding(18.dp),
            color = Qs.Text, fontSize = 25.sp, lineHeight = 33.sp, maxLines = 5, overflow = TextOverflow.Ellipsis,
        )
        if (!message.silent) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            when (step) {
                CardStep.Shown, CardStep.Reading, CardStep.Failed -> {
                    if (step == CardStep.Reading) CardButton(Icons.Stop, stringResource(R.string.message_stop), Qs.Route, actions.stopReading)
                    else CardButton(Icons.Volume, stringResource(R.string.message_read), Qs.Route, actions.read)
                    if (message.chat != null) {
                        val failed = step == CardStep.Failed
                        CardButton(Icons.Mic, stringResource(if (failed) R.string.message_failed else R.string.message_reply), if (failed) Qs.EnergyLow else Qs.Energy, actions.reply)
                        CardButton(Icons.Check, stringResource(R.string.message_mark_read), Qs.Text, actions.markRead)
                        if (message.canMute) CardButton(Icons.Mute, stringResource(R.string.message_mute), Qs.Text, actions.mute)
                    }
                }
                CardStep.Listening -> CardButton(Icons.Mic, stringResource(R.string.agent_listening), Qs.Route) { }
                is CardStep.Draft -> {
                    CardButton(Icons.Mic, stringResource(R.string.message_again), Qs.Text, actions.reply)
                    CardButton(Icons.Send, stringResource(R.string.message_send), Qs.Energy) { actions.send(step.text) }
                }
                CardStep.Sending -> CardButton(Icons.Send, stringResource(R.string.message_sending), Qs.Muted) { }
                CardStep.Sent -> CardButton(Icons.Check, stringResource(R.string.message_sent), Qs.Energy) { }
            }
        }
    }
}

/** The height of [CallCard], which the message card keeps clear of. */
const val CALL_CARD_HEIGHT_DP = 112

/** A call under way, over whatever is on screen: with whom, and the button that ends it. */
@Composable
fun CallCard(call: CarCall, end: () -> Unit) {
    val shape = RoundedCornerShape(Qs.DrawerRadius)
    Row(
        Modifier.fillMaxWidth().height(CALL_CARD_HEIGHT_DP.dp).clip(shape).background(Color(0xFF0E121A)).border(1.dp, Qs.Hairline, shape).padding(start = 24.dp, end = 14.dp),
        Arrangement.spacedBy(18.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            QsText(call.name, 28.sp, weight = FontWeight.Bold)
            QsText(call.status, 20.sp, WhatsAppGreen, FontWeight.SemiBold)
        }
        Box(
            Modifier.height(84.dp).clip(RoundedCornerShape(Qs.TileRadius)).background(CloseRed).clickable(role = Role.Button, onClick = end).padding(horizontal = 26.dp),
            Alignment.Center,
        ) { QsText(stringResource(R.string.call_end), 22.sp, Color.White, FontWeight.Bold) }
    }
}

@Composable
private fun RowScope.CardButton(icon: String, label: String, tint: Color, onClick: () -> Unit) = Column(
    Modifier.weight(1f).height(100.dp).clip(RoundedCornerShape(Qs.TileRadius)).background(tint.copy(alpha = 0.15f))
        .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
    Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    QsIcon(icon, tint, 38.dp, strokeWidth = 2.2f)
    QsText(label, 20.sp, tint, FontWeight.SemiBold)
}

@Composable
private fun Picture(message: CarMessage) = Box(Modifier.size(84.dp)) {
    val face = Modifier.size(80.dp).clip(CircleShape)
    val picture = message.picture
    if (picture != null) Image(picture.asImageBitmap(), null, face, contentScale = ContentScale.Crop)
    else Box(face.background(Qs.Route.copy(alpha = 0.35f)), Alignment.Center) { QsText(message.title.take(1).uppercase(), 34.sp, weight = FontWeight.Bold) }
    Box(Modifier.align(Alignment.BottomEnd).size(30.dp).clip(CircleShape).background(WhatsAppGreen), Alignment.Center) {
        QsIcon(Icons.Chat, Color.White, 18.dp, strokeWidth = 2.4f)
    }
}
