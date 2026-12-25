package com.carlosrpg.cherry.quicksettings.messages

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.service.notification.StatusBarNotification
import com.carlosrpg.cherry.quicksettings.util.AppInfo.toBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One line of a conversation: who wrote it and what; [voice] is WhatsApp's id of it when it is a voice message. */
data class MessageLine(val sender: String, val text: String, val voice: String? = null)

/**
 * A conversation with unread messages, as its notification tells it.
 *
 * @property chat WhatsApp's id of it, what an answer is sent to; null when the notification came without one.
 * @property title the person, or the group.
 * @property lines the unread messages, oldest first.
 * @property silent from a group the person has muted: shown briefly, never announced, with nothing to do about it.
 * @property canMute WhatsApp can mute it: its notification then has a button for that.
 */
data class CarMessage(
    val key: String,
    val chat: String?,
    val title: String,
    val group: Boolean,
    val lines: List<MessageLine>,
    val time: Long,
    val picture: Bitmap?,
    val open: PendingIntent?,
    val silent: Boolean = false,
    val canMute: Boolean = false,
)

/** What is said of [message] aloud: each sender once, then their messages. */
internal fun spoken(message: CarMessage, says: (who: String, text: String) -> String, inGroup: (who: String, group: String) -> String): String {
    val parts = mutableListOf<Pair<String, String>>()
    for (line in message.lines) {
        val last = parts.lastOrNull()
        if (last?.first == line.sender) parts[parts.lastIndex] = last.first to "${last.second}. ${line.text}" else parts += line.sender to line.text
    }
    return parts.mapIndexed { i, (who, text) -> says(if (message.group && i == 0) inGroup(who, message.title) else who, text) }.joinToString(". ")
}

/** A WhatsApp call going out or on; [end] hangs up. */
data class CarCall(val key: String, val name: String, val status: String, val end: PendingIntent)

/** The call card's content, as WhatsApp Automotive's call notification tells it. */
object CallStore {
    private val _state = MutableStateFlow<CarCall?>(null)
    val state: StateFlow<CarCall?> = _state.asStateFlow()

    fun posted(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (sbn.packageName != WhatsApp.PACKAGE || n.category != Notification.CATEGORY_CALL) return
        val end = n.actions?.firstOrNull()?.actionIntent ?: return
        fun text(key: String) = n.extras.getCharSequence(key)?.toString().orEmpty()
        _state.value = CarCall(sbn.key, text(Notification.EXTRA_TITLE), text(Notification.EXTRA_TEXT), end)
    }

    fun removed(key: String) {
        if (_state.value?.key == key) _state.value = null
    }

    /** The car no longer tells of notifications: nor would it tell of the call's end. */
    fun clear() {
        _state.value = null
    }
}

/** The message card's content: the conversation that wrote last, until it is read, answered, dismissed or locked away. */
object MessageStore {
    private val _state = MutableStateFlow<CarMessage?>(null)
    val state: StateFlow<CarMessage?> = _state.asStateFlow()

    /** The newest message announced per conversation: the same notification posted again (its picture arrived) is not news. */
    private val announced = HashMap<String, Pair<Long, Int>>()

    fun posted(context: Context, sbn: StatusBarNotification) {
        val message = read(context, sbn)?.takeIf(::wanted) ?: return
        val news = message.time to message.lines.size
        if (announced.put(message.key, news) != news || _state.value?.key == message.key) _state.value = message
    }

    /** Read on the phone, answered, or its owner's phone has left the car. */
    fun removed(key: String) {
        announced.remove(key)
        if (_state.value?.key == key) _state.value = null
    }

    fun dismiss() {
        _state.value = null
    }

    /** Not a muted group's message while the driver has those switched off. */
    internal fun wanted(message: CarMessage): Boolean = !message.silent || showMutedGroups

    /** The setting, kept current by the overlay. */
    @Volatile var showMutedGroups = true

    /** The conversation [sbn] tells of; null when it is not a message. */
    internal fun read(context: Context, sbn: StatusBarNotification): CarMessage? {
        val n = sbn.notification
        val extras = n.extras
        val lines = Notification.MessagingStyle.Message.getMessagesFromBundleArray(extras.getParcelableArray(Notification.EXTRA_MESSAGES))
        val last = lines.lastOrNull() ?: return null
        val sender = { m: Notification.MessagingStyle.Message -> m.senderPerson?.name?.toString().orEmpty() }
        val group = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        return CarMessage(
            key = sbn.key,
            chat = extras.getString("${WhatsApp.PACKAGE}.CHAT")?.ifEmpty { null },
            title = group ?: sender(last),
            group = group != null,
            lines = lines.map { m ->
                val voice = m.extras.getString("${WhatsApp.PACKAGE}.ID")?.takeIf { m.extras.getString("${WhatsApp.PACKAGE}.TYPE") in VOICE_TYPES }
                MessageLine(sender(m), m.text?.toString().orEmpty(), voice)
            },
            time = last.timestamp,
            picture = n.getLargeIcon()?.loadDrawable(context)?.toBitmap(PICTURE_PX),
            open = n.contentIntent,
            silent = extras.getBoolean("${WhatsApp.PACKAGE}.SILENT"),
            canMute = n.actions.orEmpty().any { it.semanticAction == Notification.Action.SEMANTIC_ACTION_MUTE },
        )
    }

    private const val PICTURE_PX = 192
    private val VOICE_TYPES = setOf("ptt", "audio")
}
