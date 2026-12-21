package com.carlosrpg.cherry.quicksettings.notifications

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.service.notification.StatusBarNotification
import com.carlosrpg.cherry.quicksettings.messages.CarMessage
import com.carlosrpg.cherry.quicksettings.messages.MessageStore
import com.carlosrpg.cherry.quicksettings.nav.QsNotificationListener
import com.carlosrpg.cherry.quicksettings.util.AppInfo
import com.carlosrpg.cherry.quicksettings.util.AppInfo.toBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One of a notification's own buttons. [inputs] are its text fields: not empty on one that takes an answer. */
class NoticeAction(val title: String, val intent: PendingIntent, val inputs: List<RemoteInput>) {
    val takesText get() = inputs.any { it.allowFreeFormInput }
}

/**
 * A notification waiting in the panel.
 *
 * @property text one or two lines of it; [fullText] is what it has to say opened.
 * @property picture its large icon: a person's face, an album.
 * @property photo its big picture, shown when opened.
 * @property group the app's group it belongs to, [summary] the group's own notification.
 * @property message the conversation, when it is one.
 */
data class Notice(
    val key: String,
    val time: Long,
    val group: String?,
    val summary: Boolean,
    val app: String = "",
    val title: String = "",
    val text: String = "",
    val fullText: String = "",
    val icon: Bitmap? = null,
    val picture: Bitmap? = null,
    val photo: Bitmap? = null,
    val open: PendingIntent? = null,
    val autoCancel: Boolean = false,
    val actions: List<NoticeAction> = emptyList(),
    val message: CarMessage? = null,
)

/**
 * What the panel lists: each app's together, the app with the newest first, and within an app each conversation's
 * (or title's) together, newest first. A group's summary says nothing its members don't, so it shows only on its own.
 */
internal fun listed(all: Collection<Notice>): List<Notice> {
    val withMembers = all.filter { !it.summary }.mapNotNull { it.group }.toSet()
    return all.filter { !it.summary || it.group !in withMembers }.sortedByDescending { it.time }
        .groupBy { it.app }.values.flatMap { of -> of.groupBy { it.message?.chat ?: it.title }.values.flatten() }
}

/**
 * The notifications nobody has dealt with yet: Android's own list, less what is not news (a running service, the
 * route, the player, a download under way). Taken away here, they are taken away in the car, and the other way round. Main thread only.
 */
object Notices {
    private val all = HashMap<String, Notice>()
    private val _state = MutableStateFlow<List<Notice>>(emptyList())
    val state: StateFlow<List<Notice>> = _state.asStateFlow()
    /** The car tells this app of notifications; false without the access, or while that link is down. */
    private val _listening = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = _listening.asStateFlow()
    private val restarts = RestartWatch()

    /** The car's whole list: whatever was missed is here, whatever went is not. What has not changed is not read again. */
    fun load(context: Context, active: List<StatusBarNotification>) {
        val now = active.mapNotNull { sbn -> all[sbn.key]?.takeIf { it.time == sbn.postTime } ?: read(context, sbn) }
        _listening.value = true
        if (now.size == all.size && now.all { all[it.key] === it }) return
        all.clear()
        now.associateByTo(all) { it.key }
        publish()
    }

    /** The link went down. What is listed stays: it is still unread, and the next [load] puts it right. */
    fun disconnected() {
        _listening.value = false
    }

    fun posted(context: Context, sbn: StatusBarNotification) {
        // The same one can stop being news: a download that went from finished back to running.
        val notice = read(context, sbn)
        if (notice == null && sbn.key !in all) return
        if (notice != null) all[sbn.key] = notice else all -= sbn.key
        publish()
    }

    fun removed(key: String) {
        if (all.remove(key) != null) publish()
    }

    fun dismiss(key: String) = dismiss(setOf(key))

    /** Dismisses these, unless one has changed since (key and time): that is news. */
    fun clear(seen: Set<Pair<String, Long>>) = dismiss(all.values.filter { (it.key to it.time) in seen }.map { it.key }.toSet())

    /** Each look at the ignition. The car may only sleep between drives, so Android does not always start afresh by itself. */
    fun ignition(on: Boolean?, nowMs: Long) {
        val since = restarts.restarted(on, nowMs) ?: return
        dismiss(all.values.filter { it.time <= since }.map { it.key }.toSet())
    }

    private fun dismiss(keys: Set<String>) {
        if (keys.isEmpty()) return
        all -= keys
        publish()
        QsNotificationListener.instance?.dismiss(keys)
    }

    private fun publish() {
        _state.value = listed(all.values)
    }

    private fun read(context: Context, sbn: StatusBarNotification): Notice? {
        val n = sbn.notification
        val extras = n.extras
        if (!sbn.isClearable || sbn.packageName == context.packageName) return null
        if (n.category in NOT_NEWS || extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return null
        // Still under way (a download): its end is the news.
        if (extras.getInt(Notification.EXTRA_PROGRESS_MAX) > 0 || extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)) return null
        val message = MessageStore.read(context, sbn)
        if (message != null && !MessageStore.wanted(message)) return null
        val app = AppInfo.label(context, sbn.packageName) ?: sbn.packageName
        val title = message?.title ?: extras.text(Notification.EXTRA_TITLE)
        val text = message?.lines?.last()?.let { if (message.group) "${it.sender}: ${it.text}" else it.text }
            ?: extras.text(Notification.EXTRA_TEXT).ifEmpty { if (title.isEmpty()) n.tickerText?.toString().orEmpty() else "" }
        if (title.isEmpty() && text.isEmpty()) return null
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n")
        return Notice(
            key = sbn.key,
            time = sbn.postTime,
            group = n.group?.let { sbn.groupKey },
            summary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            app = app,
            title = title.ifEmpty { app },
            text = text,
            fullText = extras.text(Notification.EXTRA_BIG_TEXT).ifEmpty { lines.orEmpty() }.ifEmpty { text },
            icon = AppInfo.icon(context, sbn.packageName),
            picture = message?.picture ?: n.getLargeIcon()?.let { icon -> runCatching { icon.loadDrawable(context)?.toBitmap(PICTURE_PX) }.getOrNull() },
            photo = extras.get(Notification.EXTRA_PICTURE) as? Bitmap,
            open = n.contentIntent,
            autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0,
            actions = n.actions.orEmpty().filter { it.actionIntent != null && !it.title.isNullOrBlank() }
                .map { NoticeAction(it.title.toString(), it.actionIntent, it.remoteInputs.orEmpty().toList()) },
            message = message,
        )
    }

    private fun Bundle.text(key: String) = getCharSequence(key)?.toString()?.trim().orEmpty()

    private val NOT_NEWS = setOf(Notification.CATEGORY_SERVICE, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_NAVIGATION)
    private const val PICTURE_PX = 192
}

/**
 * Tells a new start of the car from the readings of its ignition. Short of [minOffMs] off it is a misread, and the
 * first reading after this app itself started says nothing.
 */
class RestartWatch(private val minOffMs: Long = 20_000) {
    private var offAt: Long? = null

    /** When the car was switched off, on the first reading after it is on again; null on every other. */
    fun restarted(on: Boolean?, nowMs: Long): Long? {
        when (on) {
            null -> Unit
            false -> if (offAt == null) offAt = nowMs
            true -> return offAt.also { offAt = null }?.takeIf { nowMs - it >= minOffMs }
        }
        return null
    }
}
