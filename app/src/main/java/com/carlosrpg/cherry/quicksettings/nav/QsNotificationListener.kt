package com.carlosrpg.cherry.quicksettings.nav

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.carlosrpg.cherry.quicksettings.app
import com.carlosrpg.cherry.quicksettings.messages.CallStore
import com.carlosrpg.cherry.quicksettings.messages.MessageStore
import com.carlosrpg.cherry.quicksettings.messages.WhatsApp
import com.carlosrpg.cherry.quicksettings.notifications.Notices
import com.carlosrpg.cherry.quicksettings.util.AppInfo
import com.carlosrpg.cherry.quicksettings.util.AppInfo.toBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the navigation app is currently announcing. */
data class NavState(
    val packageName: String,
    val appLabel: String?,
    /** Usually the distance to the next manoeuvre ("350 m"). */
    val title: String?,
    /** Usually the instruction or street ("Turn right onto Rua Augusta"). */
    val text: String?,
    /** Often ETA / remaining time, when the app provides it. */
    val subText: String?,
    /** The app's manoeuvre arrow when it sends one as the large icon. */
    val maneuver: Bitmap?,
    /** Lane guidance as a picture (the notification's big picture), when the app sends one; most apps don't. */
    val lanes: Bitmap? = null,
    /** The notification's own "exit navigation" action, when it has one: the card's stop button sends it. */
    val stop: PendingIntent? = null,
    /** The turn as data, which only the patched Waze sends (see [turnOf]); null from other apps. */
    val turn: NavTurn? = null,
)

/** The next turn as numbers: [maneuver] is Waze's instruction name (TURN_LEFT, ROUNDABOUT_EXIT_RIGHT, ...). */
data class NavTurn(val maneuver: String?, val turnMeters: Int?, val remainingMeters: Int?, val street: String?)

/** The turn data the patched Waze puts in its notification's extras, or null when it has none. */
internal fun turnOf(extras: android.os.Bundle): NavTurn? {
    fun int(key: String) = if (extras.containsKey(key)) extras.getInt(key) else null
    val turn = NavTurn(
        extras.getString(TURN_EXTRA + "MANEUVER"), int(TURN_EXTRA + "TURN_METERS"),
        int(TURN_EXTRA + "REMAINING_METERS"), extras.getString(TURN_EXTRA + "STREET"),
    )
    return turn.takeIf { it.maneuver != null || it.turnMeters != null }
}

private const val TURN_EXTRA = "com.carlosrpg.wazenotify."

object NavStore {
    private val _state = MutableStateFlow<NavState?>(null)
    val state: StateFlow<NavState?> = _state.asStateFlow()

    /**
     * Shape of the last notification seen from a navigation app, for the settings status
     * panel: when directions don't show, this says what the app actually posted.
     */
    @Volatile var lastSeen: String? = null
        internal set

    /** Last nav app seen; used to open it or send it a destination when no route is active. */
    @Volatile var lastNavPackage: String? = null
        private set

    internal fun publish(nav: NavState?) {
        nav?.let { lastNavPackage = it.packageName }
        // A route ended: a destination sent before it says nothing about the next one.
        if (nav == null && _state.value != null) lastSearch = null
        _state.value = nav
    }

    internal fun rememberApp(pkg: String) {
        lastNavPackage = pkg
    }

    /** Nav app to talk to: the one chosen on the card, else the one guiding, else the last one seen, else the first installed known one. */
    fun navPackage(context: Context): String? =
        context.app.settings.config.value.navApp?.takeIf { context.packageManager.getLaunchIntentForPackage(it) != null }
            ?: state.value?.packageName ?: lastNavPackage
            ?: KNOWN_NAV_PACKAGES.firstOrNull { context.packageManager.getLaunchIntentForPackage(it) != null }

    /** The nav apps on the car with a launcher entry: the known ones, then any other app that takes a `geo:` search. */
    fun installedApps(context: Context): List<String> {
        val pm = context.packageManager
        val geo = runCatching {
            pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=")), 0).map { it.activityInfo.packageName }
        }.getOrDefault(emptyList())
        return (KNOWN_NAV_PACKAGES + geo).distinct()
            .filter { it != context.packageName && pm.getLaunchIntentForPackage(it) != null }
    }

    fun openApp(context: Context): Boolean {
        val intent = navPackage(context)?.let { context.packageManager.getLaunchIntentForPackage(it) }
            ?: return false
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    /** The last destination sent from here, and the app it went to: the route that app guides is to it. */
    @Volatile private var lastSearch: Pair<String, String>? = null

    /**
     * Where [nav]'s route goes, when it can be known: the destination sent from here to its app, else (Google Maps)
     * the destination line of its notification. Android offers no way to ask another app for its destination.
     */
    fun routeDestination(nav: NavState): String? =
        lastSearch?.takeIf { it.second == nav.packageName }?.first
            ?: if (nav.packageName == GOOGLE_MAPS) mapsDestination(nav.text) else null

    /** Sends a spoken destination to the nav app as a `geo:` search. */
    fun searchDestination(context: Context, query: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(query)))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        navPackage(context)?.let { pkg ->
            val targeted = Intent(intent).setPackage(pkg)
            if (targeted.resolveActivity(context.packageManager) != null) {
                context.startActivity(targeted)
                lastSearch = query to pkg
                return true
            }
        }
        if (intent.resolveActivity(context.packageManager) == null) return false
        context.startActivity(intent)
        return true
    }

    private const val GOOGLE_MAPS = "com.google.android.apps.maps"

    /** Ends the guided route through its app's own exit action. False when the app offers none. */
    fun stopRoute(): Boolean {
        val stop = state.value?.stop ?: return false
        return runCatching { stop.send() }.isSuccess
    }

    val KNOWN_NAV_PACKAGES = listOf(
        "com.carlosrpg.waze",
        "com.waze",
        "com.google.android.apps.maps",
        "com.autonavi.amapauto",
        "com.autonavi.minimap",
        "com.sygic.aura",
        "net.osmand",
        "net.osmand.plus",
        "ru.yandex.yandexnavi",
        "com.here.app.maps",
        "com.tomtom.gplay.navapp",
    )
}

/** The notification action that ends guidance, found by its title ("Exit navigation", "Sair da navegação"…). */
internal fun stopAction(n: Notification): PendingIntent? =
    stopIndex(n.actions.orEmpty().map { it.title })?.let { n.actions[it].actionIntent }

/**
 * Which of a notification's action [titles] ends guidance: one naming navigation and a stop word first, else the
 * only stop-worded one, never one about sharing or sound ("Stop sharing trip", "Parar áudio").
 */
internal fun stopIndex(titles: List<CharSequence?>): Int? {
    val candidates = titles.indices.filter { isStopTitle(titles[it]) && !isOtherStop(titles[it]) }
    return candidates.firstOrNull { NAV_WORDS.any { w -> w in titles[it].toString().lowercase() } }
        ?: candidates.singleOrNull()
}

private fun isOtherStop(title: CharSequence?): Boolean {
    val t = title?.toString()?.lowercase() ?: return false
    return OTHER_WORDS.any { it in t }
}

private val NAV_WORDS = listOf("navig", "naveg", "route", "rota", "ruta", "itinéraire", "guid")
private val OTHER_WORDS = listOf("shar", "compart", "partag", "audio", "áudio", "sound", "som ", "sonido", "son ", "mute", "voice", "voz", "voix")

/** Words nav apps use on the action that ends a route, in the app's languages. */
internal fun isStopTitle(title: CharSequence?): Boolean {
    val t = title?.toString()?.lowercase() ?: return false
    return STOP_WORDS.any { it in t }
}

private val STOP_WORDS = listOf(
    "exit", "stop", "end ", "quit", "sair", "parar", "encerrar", "terminar", "finalizar",
    "salir", "detener", "quitter", "arrêter", "terminer",
)

/**
 * The destination in Google Maps' guidance text, "<destination> - <arrival>" (or with " · "); null without such
 * a separator followed by a time, so a street line is never taken for a destination.
 */
internal fun mapsDestination(text: String?): String? {
    val line = text?.trim() ?: return null
    val cut = listOf(" - ", " · ").mapNotNull { sep -> line.indexOf(sep).takeIf { it > 0 } }.minOrNull() ?: return null
    // Only "<destination> - <arrival time>": a street line such as "R. Augusta - Consolação" has no time after it.
    if (!ARRIVAL_TIME.containsMatchIn(line.substring(cut))) return null
    return line.substring(0, cut).trim().takeIf { it.isNotEmpty() }
}

private val ARRIVAL_TIME = Regex("\\d{1,2}:\\d{2}")

/**
 * Notification access serves two purposes: reading the navigation app's turn-by-turn
 * notification, and (through its component) seeing other apps' media sessions.
 */
class QsNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        instance = this
        DebugLog.add("listener", "listener connected, ${activeNotifications.orEmpty().size} active")
        reload()
        activeNotifications.orEmpty().forEach(CallStore::posted)
        val navs = activeNotifications.orEmpty().filter(::isNavApp)
        navs.lastOrNull()?.let { NavStore.rememberApp(it.packageName) }
        NavStore.publish(navs.mapNotNull(::route).lastOrNull())
        // Asking it anything starts it: WhatsApp Automotive is back with this app, should its process have been killed.
        if (WhatsApp.installed(this)) app.scope.launch { WhatsApp.call(this@QsNotificationListener, "status") }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        DebugLog.add(sbn.key, "+ " + describe(sbn))
        if (!isMinor(sbn)) Notices.posted(this, sbn)
        CallStore.posted(sbn)
        if (sbn.packageName == WhatsApp.PACKAGE) return MessageStore.posted(this, sbn)
        if (!isNavApp(sbn)) return
        NavStore.rememberApp(sbn.packageName)
        val route = route(sbn)
        when {
            route != null -> NavStore.publish(route)
            // The same app going back to an idle status means the route ended.
            NavStore.state.value?.packageName == sbn.packageName -> NavStore.publish(null)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        DebugLog.add(sbn.key, "- ${sbn.packageName}")
        Notices.removed(sbn.key)
        CallStore.removed(sbn.key)
        if (sbn.packageName == WhatsApp.PACKAGE) return MessageStore.removed(sbn.key)
        val current = NavStore.state.value ?: return
        if (current.packageName == sbn.packageName && isNavApp(sbn)) NavStore.publish(null)
    }

    override fun onListenerDisconnected() {
        instance = null
        Notices.disconnected()
        CallStore.clear()
        DebugLog.add("listener", "listener disconnected")
        NavStore.publish(null)
    }

    /** Its app asked for no attention at all: Android keeps it out of the status bar too. */
    private fun isMinor(sbn: StatusBarNotification): Boolean {
        val ranking = Ranking()
        return currentRanking?.getRanking(sbn.key, ranking) == true && ranking.importance <= NotificationManager.IMPORTANCE_MIN
    }

    /** Reads the car's whole list again, in case an event never came; false when the car no longer knows this listener. */
    fun reload(): Boolean = try {
        Notices.load(this, activeNotifications.orEmpty().filterNot(::isMinor))
        true
    } catch (e: SecurityException) {
        DebugLog.add("listener", "refused: ${e.message}")
        Notices.disconnected()
        false
    }

    fun dismiss(keys: Set<String>) = try {
        cancelNotifications(keys.toTypedArray())
    } catch (e: SecurityException) {
        DebugLog.add("listener", "not dismissed: ${e.message}")
    }

    /** One line per notification currently posted, as the system reports them to this listener. */
    fun describeActive(): List<String> = try {
        activeNotifications.orEmpty().map(::describe)
    } catch (e: SecurityException) {
        listOf("not allowed: ${e.message}")
    }

    private fun describe(sbn: StatusBarNotification): String {
        val n = sbn.notification
        // The debug log is open to anyone in the car; a message is only for the one it was sent to.
        fun short(key: String) = if (n.category == Notification.CATEGORY_MESSAGE || n.category == Notification.CATEGORY_CALL) "(private)" else n.extras.getCharSequence(key)?.toString()?.take(DEBUG_TEXT_CHARS)
        @Suppress("DEPRECATION")
        val ownLayout = n.contentView != null || n.bigContentView != null || n.headsUpContentView != null
        return "${sbn.packageName} cat=${n.category} ongoing=${sbn.isOngoing} icon=${n.getLargeIcon() != null} " +
            "layout=$ownLayout nav=${isNavApp(sbn)} \"${short(Notification.EXTRA_TITLE)}\" / \"${short(Notification.EXTRA_TEXT)}\""
    }

    /** A notification from a navigation app: its category says so, or it's a known app's ongoing one. */
    private fun isNavApp(sbn: StatusBarNotification): Boolean =
        sbn.notification.category == Notification.CATEGORY_NAVIGATION ||
            (sbn.packageName in NavStore.KNOWN_NAV_PACKAGES && sbn.isOngoing)

    /**
     * The route a nav app's notification describes, or null for an idle status one ("Driving
     * with Google Maps", Waze's "Running. Tap to open."). Two shapes are understood:
     *  - the standard one: title / text / large icon. A route has the manoeuvre arrow as its
     *    large icon, or is a navigation-category notification with an instruction in it;
     *  - a layout of the app's own (Waze draws its directions that way and leaves the standard
     *    fields empty): the texts and the biggest image are read from the layout itself.
     */
    private fun route(sbn: StatusBarNotification): NavState? {
        val n = sbn.notification
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val arrow = n.getLargeIcon()
        val custom = if (arrow == null) customContent(n) else null
        NavStore.lastSeen = "${sbn.packageName} cat=${n.category} title=${!title.isNullOrBlank()} " +
            "text=${!text.isNullOrBlank()} icon=${arrow != null} layout=${custom?.first?.size ?: "no"}"
        val standard = arrow != null || (n.category == Notification.CATEGORY_NAVIGATION && !text.isNullOrBlank())
        return when {
            standard -> NavState(
                packageName = sbn.packageName,
                appLabel = AppInfo.label(this, sbn.packageName),
                title = title,
                text = text,
                subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
                maneuver = arrow?.loadDrawable(this)?.toBitmap(MANEUVER_PX),
                lanes = lanePicture(extras),
                stop = stopAction(n),
                turn = turnOf(extras),
            )
            // An instruction needs at least two texts (distance and street); one alone is a status line.
            custom != null && custom.first.size >= 2 -> NavState(
                packageName = sbn.packageName,
                appLabel = AppInfo.label(this, sbn.packageName),
                title = custom.first[0],
                text = custom.first[1],
                subText = custom.first.drop(2).joinToString(" \u00b7 ").takeIf { it.isNotBlank() },
                maneuver = custom.second,
                stop = stopAction(n),
            )
            else -> null
        }
    }

    /** The big picture the patched Waze puts its lane strip in; null when the app sends none. */
    private fun lanePicture(extras: android.os.Bundle): Bitmap? =
        (extras.get(Notification.EXTRA_PICTURE) as? Bitmap)?.takeIf { it.width > 0 && it.height > 0 }

    /** The visible texts, top to bottom, and the biggest image of a notification's own layout. */
    private fun customContent(n: Notification): Pair<List<String>, Bitmap?>? {
        @Suppress("DEPRECATION")
        val views = n.bigContentView ?: n.contentView ?: n.headsUpContentView ?: return null
        return try {
            val texts = mutableListOf<String>()
            var image: Bitmap? = null
            var imageArea = 0
            fun walk(view: View) {
                if (view.visibility != View.VISIBLE) return
                when (view) {
                    is ViewGroup -> for (i in 0 until view.childCount) walk(view.getChildAt(i))
                    is TextView -> view.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(texts::add)
                    is ImageView -> view.drawable?.let { drawable ->
                        val area = drawable.intrinsicWidth * drawable.intrinsicHeight
                        if (area > imageArea) {
                            imageArea = area
                            image = drawable.toBitmap(MANEUVER_PX)
                        }
                    }
                }
            }
            walk(views.apply(applicationContext, FrameLayout(this)))
            texts to image
        } catch (e: Exception) {
            // The layout belongs to another app and may not inflate here.
            null
        }
    }

    companion object {
        private const val MANEUVER_PX = 128
        private const val DEBUG_TEXT_CHARS = 28

        /** The connected listener, or null while the system has not bound it. */
        @Volatile var instance: QsNotificationListener? = null
            private set
    }
}
