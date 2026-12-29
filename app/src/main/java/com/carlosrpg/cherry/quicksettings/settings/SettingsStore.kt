package com.carlosrpg.cherry.quicksettings.settings

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class WidgetType { MEDIA, CLIMATE, CAR_MODE, AUTONOMY, NAVIGATION, ASSIST, WEATHER, TRIPS }

/** What a steering-wheel gesture does; [DEFAULT] leaves the gesture to the car's own software. */
enum class WheelAction {
    DEFAULT, OPEN_APP, OPEN_DRAWER, ASSISTANT, BATTERY_MODE, REGEN_MODE, CLIMATE_PANEL,
    MEDIA_NAV_TOGGLE, RECENTS, PROJECT_CLUSTER,
}

/** How the star button is remapped: try both, the CarInfo customize item only, or the VR service only. */
enum class WheelMode { AUTO, CARINFO, VR }

/** Still being tried on the car: marked as such in the settings, the drawer and the phone page. */
val WidgetType.experimental: Boolean get() = this == WidgetType.TRIPS

enum class Side { LEFT, RIGHT }

/**
 * @property edgePosition where along the edge the drawer sits, 0 = top, 1 = bottom.
 * @property semi widgets of the semi-open drawer, in order.
 * @property open widgets of the open drawer, in order.
 * @property semiOrder every widget in the order the settings list shows it for the semi-open
 *   drawer, hidden ones included, so hiding a widget keeps its place. Same for [openOrder].
 * @property clusterMediaSync while an app plays on its own (no car source behind it), write its
 *   track to the instrument cluster's media card. Off by default: it writes to the car.
 * @property clusterAutoNav when the navigation app in front starts guiding a route, move it to
 *   the instrument cluster (once per route). Off by default: it signals the car on its own.
 * @property clusterDualNav whenever the patched Waze comes to the front, keep it on both screens: the map on the
 *   instrument cluster and a second window on the centre display. Off by default: it signals the car on its own.
 * @property hudGuidance send the patched Waze's next turn (manoeuvre, distances, street) to the head-up display while it
 *   guides a route. Off by default: it writes to the car on every turn update.
 * @property tapToOpen touching the edge handle opens the drawer; off = swipe only.
 * @property sideHandle show the side handle. Off only takes effect with [topBar] on, whose
 *   swipe-down zone then is the one way in.
 * @property topPull the hint under the top bar and its touch strip (pull down or tap to open).
 *   Off: no touch opens the drawer from the top, and the side handle shows only if [sideHandle]
 *   is on; the two-finger swipe and the launcher shortcut still open it.
 * @property topBar keep a strip of car and media info in the status bar's area at the top of
 *   the screen, under the car's own clock and icons; display only (the car takes those touches).
 * @property carGesture the car's own two-finger swipe down opens the full drawer. Off by default (QuickSettings
 *   listens for the car's gesture broadcast itself, no gesture app needed).
 * @property phoneControl paired phones on the car's Wi-Fi can see and use the drawer. Off by
 *   default: it opens a port on the car's network.
 * @property remoteAssist phones reaching the car through the relay may change driver assist.
 *   Off by default; turning it on asks for confirmation (docs/companion-api.md section 4).
 * @property openIdleSeconds the fully open drawer closes after this long untouched; 0 = never.
 * @property topBarOverFullScreen keep the top bar, on a glass backdrop, over full-screen apps
 *   instead of stepping aside.
 * @property topBarHiddenApps packages whose screen never shows the top bar, full screen or not.
 * @property topBarStartDp the top bar's left margin, in dp: the room the car's own icons take at that end. Same for
 *   [topBarEndDp] on the right, where the car draws its clock.
 * @property topBarTextScale the top bar's text size, as a multiple of the standard size.
 * @property hideVoiceAvatar keep the car's voice avatar, the figure in the top-left corner, off the screen. It comes
 *   back with each voice session, so it is hidden again whenever it shows. Off by default.
 * @property openOpacity how opaque the fully open drawer's glass is, 0.5 to 1 (fully opaque).
 * @property messageCards new WhatsApp messages (from WhatsApp Automotive) show as a card over any app.
 * @property messageText the card shows what was written; off, only who wrote.
 * @property messageMutedGroups a message in a group muted in WhatsApp still shows, briefly and with nothing to do about it; off, it is not shown at all.
 * @property messageAnnounce the assistant says who wrote a new message and asks whether to read it, then whether to answer.
 * @property navApp the navigation app picked on the nav card: it opens and takes voice destinations. Null = the one last seen.
 */
data class QsConfig(
    val side: Side = Side.LEFT,
    val edgePosition: Float = 0.5f,
    val semi: List<WidgetType> = DEFAULT_SEMI,
    val open: List<WidgetType> = DEFAULT_OPEN,
    val tapToOpen: Boolean = true,
    val sideHandle: Boolean = false,
    val topBar: Boolean = true,
    val topPull: Boolean = true,
    val clusterMediaSync: Boolean = true,
    val clusterAutoNav: Boolean = false,
    val clusterDualNav: Boolean = false,
    val hudGuidance: Boolean = false,
    val messageCards: Boolean = true,
    val messageText: Boolean = true,
    val messageAnnounce: Boolean = false,
    val messageMutedGroups: Boolean = true,
    val carGesture: Boolean = false,
    val phoneControl: Boolean = false,
    val remoteAssist: Boolean = false,
    val openIdleSeconds: Int = 20,
    val topBarOverFullScreen: Boolean = false,
    val topBarHiddenApps: Set<String> = DEFAULT_HIDDEN_APPS,
    val semiOrder: List<WidgetType> = withHidden(semi),
    val openOrder: List<WidgetType> = withHidden(open),
    val navApp: String? = null,
    val topBarStartDp: Int = DEFAULT_TOP_BAR_START_DP,
    val topBarEndDp: Int = DEFAULT_TOP_BAR_END_DP,
    val topBarTextScale: Float = DEFAULT_TOP_BAR_TEXT_SCALE,
    val hideVoiceAvatar: Boolean = false,
    val openOpacity: Float = DEFAULT_OPEN_OPACITY,
    val wazeDpi: Int = DEFAULT_APP_DPI,
    val mapsDpi: Int = DEFAULT_APP_DPI,
    val wheelMode: WheelMode = WheelMode.AUTO,
    val wheelStarShort: WheelAction = WheelAction.DEFAULT,
    val wheelStarLong: WheelAction = WheelAction.DEFAULT,
    val wheelVoiceShort: WheelAction = WheelAction.DEFAULT,
    val wheelVoiceLong: WheelAction = WheelAction.DEFAULT,
    val wheelStarShortApp: String? = null,
    val wheelStarLongApp: String? = null,
    val wheelVoiceShortApp: String? = null,
    /** The car's own voice assistant never opens, by its button or its wake word. */
    val carAssistantOff: Boolean = false,
    val wheelVoiceLongApp: String? = null,
    /** The star action the car had before this app first remapped it; -1 when not recorded yet. */
    val wheelStockAction: Int = -1,
) {
    fun dpiOf(app: CarApp) = if (app == CarApp.WAZE) wazeDpi else mapsDpi
}

/** Waze's and Maps' density on the centre screen: large, to be read and touched while driving. The patched apps start with the same. */
const val DEFAULT_APP_DPI = 360

/** Clear of the J7's own status icons on the left and its clock and icons on the right. */
const val DEFAULT_TOP_BAR_START_DP = 230
const val DEFAULT_TOP_BAR_END_DP = 340
const val DEFAULT_TOP_BAR_TEXT_SCALE = 1.25f
const val DEFAULT_OPEN_OPACITY = 0.9f

/** Trips need the open drawer's room: off the half drawer unless picked. */
val DEFAULT_SEMI = WidgetType.entries.filter { it != WidgetType.TRIPS }

/** [shown] followed by every widget it leaves out: the list order before any was saved. */
fun withHidden(shown: List<WidgetType>): List<WidgetType> = shown + WidgetType.entries.filter { it !in shown }

/**
 * A layout saved before the weather widget: it takes the half the range card gave up, right
 * after it. Unchanged when it already has weather or has no range card.
 */
fun addWeatherBesideRange(list: List<WidgetType>): List<WidgetType> {
    val at = list.indexOf(WidgetType.AUTONOMY)
    if (at < 0 || WidgetType.WEATHER in list) return list
    return list.toMutableList().apply { add(at + 1, WidgetType.WEATHER) }
}

/** A layout saved before the trips card: it goes at the end, where its two columns fit. Unchanged when it has trips. */
fun addTrips(list: List<WidgetType>): List<WidgetType> = if (WidgetType.TRIPS in list) list else list + WidgetType.TRIPS

/** Android Auto's receiver and the CarPlay app on the J7 head unit. */
val DEFAULT_HIDDEN_APPS = setOf("com.google.android.projection.sink", "com.desaysv.vehicle.carplayapp")

/** The approved open layout: media + nav + assist, then climate + car mode + range + weather. */
val DEFAULT_OPEN = listOf(
    WidgetType.MEDIA, WidgetType.NAVIGATION, WidgetType.ASSIST,
    WidgetType.CLIMATE, WidgetType.CAR_MODE, WidgetType.AUTONOMY, WidgetType.WEATHER,
    WidgetType.TRIPS,
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("quicksettings", Context.MODE_PRIVATE)
    private val _config = MutableStateFlow(load())
    val config: StateFlow<QsConfig> = _config.asStateFlow()

    fun update(transform: (QsConfig) -> QsConfig) {
        val next = transform(_config.value)
        _config.value = next
        prefs.edit()
            .putString(KEY_SIDE, next.side.name)
            .putFloat(KEY_EDGE, next.edgePosition)
            .putString(KEY_SEMI, encode(next.semi))
            .putString(KEY_OPEN, encode(next.open))
            .putBoolean(KEY_TAP_OPEN, next.tapToOpen)
            .putBoolean(KEY_SIDE_HANDLE, next.sideHandle)
            .putBoolean(KEY_TOP_BAR, next.topBar)
            .putBoolean(KEY_TOP_PULL, next.topPull)
            .putBoolean(KEY_CLUSTER_MEDIA, next.clusterMediaSync)
            .putBoolean(KEY_CLUSTER_AUTO_NAV, next.clusterAutoNav)
            .putBoolean(KEY_CLUSTER_DUAL_NAV, next.clusterDualNav)
            .putBoolean(KEY_HUD_GUIDANCE, next.hudGuidance)
            .putBoolean(KEY_MESSAGE_CARDS, next.messageCards)
            .putBoolean(KEY_MESSAGE_TEXT, next.messageText)
            .putBoolean(KEY_MESSAGE_ANNOUNCE, next.messageAnnounce)
            .putBoolean(KEY_MESSAGE_MUTED_GROUPS, next.messageMutedGroups)
            .putBoolean(KEY_PHONE_CONTROL, next.phoneControl)
            .putBoolean(KEY_CAR_GESTURE, next.carGesture)
            .putBoolean(KEY_REMOTE_ASSIST, next.remoteAssist)
            .putInt(KEY_OPEN_IDLE, next.openIdleSeconds)
            .putBoolean(KEY_TOP_BAR_FULL, next.topBarOverFullScreen)
            .putStringSet(KEY_TOP_BAR_HIDDEN, next.topBarHiddenApps)
            .putString(KEY_SEMI_ORDER, encode(next.semiOrder))
            .putString(KEY_OPEN_ORDER, encode(next.openOrder))
            .putString(KEY_NAV_APP, next.navApp)
            .putInt(KEY_TOP_BAR_START, next.topBarStartDp)
            .putInt(KEY_TOP_BAR_END, next.topBarEndDp)
            .putFloat(KEY_TOP_BAR_TEXT_SCALE, next.topBarTextScale)
            .putInt(KEY_WAZE_DPI, next.wazeDpi)
            .putInt(KEY_MAPS_DPI, next.mapsDpi)
            .putBoolean(KEY_HIDE_VOICE_AVATAR, next.hideVoiceAvatar)
            .putFloat(KEY_OPEN_OPACITY, next.openOpacity)
            .putString(KEY_WHEEL_MODE, next.wheelMode.name)
            .putString(KEY_WHEEL_STAR_SHORT, next.wheelStarShort.name)
            .putString(KEY_WHEEL_STAR_LONG, next.wheelStarLong.name)
            .putString(KEY_WHEEL_VOICE_SHORT, next.wheelVoiceShort.name)
            .putBoolean(KEY_CAR_ASSISTANT_OFF, next.carAssistantOff)
            .putString(KEY_WHEEL_VOICE_LONG, next.wheelVoiceLong.name)
            .putString(KEY_WHEEL_STAR_SHORT_APP, next.wheelStarShortApp)
            .putString(KEY_WHEEL_STAR_LONG_APP, next.wheelStarLongApp)
            .putString(KEY_WHEEL_VOICE_SHORT_APP, next.wheelVoiceShortApp)
            .putString(KEY_WHEEL_VOICE_LONG_APP, next.wheelVoiceLongApp)
            .putInt(KEY_WHEEL_STOCK_ACTION, next.wheelStockAction)
            .apply()
    }

    private fun load(): QsConfig {
        val semi = decode(prefs.getString(KEY_SEMI, null)) ?: DEFAULT_SEMI
        val savedOpenOrder = decode(prefs.getString(KEY_OPEN_ORDER, null))
        val open = (decode(prefs.getString(KEY_OPEN, null)) ?: DEFAULT_OPEN)
            .let { if (savedOpenOrder != null && WidgetType.WEATHER !in savedOpenOrder) addWeatherBesideRange(it) else it }
            .let { if (savedOpenOrder != null && WidgetType.TRIPS !in savedOpenOrder) addTrips(it) else it }
        return QsConfig(
            side = prefs.getString(KEY_SIDE, null)?.let { runCatching { Side.valueOf(it) }.getOrNull() }
                ?: Side.LEFT,
            edgePosition = prefs.getFloat(KEY_EDGE, 0.5f),
            semi = semi,
            open = open,
            tapToOpen = prefs.getBoolean(KEY_TAP_OPEN, true),
            sideHandle = prefs.getBoolean(KEY_SIDE_HANDLE, false),
            topBar = prefs.getBoolean(KEY_TOP_BAR, true),
            topPull = prefs.getBoolean(KEY_TOP_PULL, true),
            clusterMediaSync = prefs.getBoolean(KEY_CLUSTER_MEDIA, true),
            clusterAutoNav = prefs.getBoolean(KEY_CLUSTER_AUTO_NAV, false),
            clusterDualNav = prefs.getBoolean(KEY_CLUSTER_DUAL_NAV, false),
            hudGuidance = prefs.getBoolean(KEY_HUD_GUIDANCE, false),
            messageCards = prefs.getBoolean(KEY_MESSAGE_CARDS, true),
            messageText = prefs.getBoolean(KEY_MESSAGE_TEXT, true),
            messageAnnounce = prefs.getBoolean(KEY_MESSAGE_ANNOUNCE, false),
            messageMutedGroups = prefs.getBoolean(KEY_MESSAGE_MUTED_GROUPS, true),
            phoneControl = prefs.getBoolean(KEY_PHONE_CONTROL, false),
            carGesture = prefs.getBoolean(KEY_CAR_GESTURE, false),
            remoteAssist = prefs.getBoolean(KEY_REMOTE_ASSIST, false),
            openIdleSeconds = prefs.getInt(KEY_OPEN_IDLE, 20),
            topBarOverFullScreen = prefs.getBoolean(KEY_TOP_BAR_FULL, false),
            // Copied: the set getStringSet returns must not be kept or changed.
            topBarHiddenApps = prefs.getStringSet(KEY_TOP_BAR_HIDDEN, null)?.toSet() ?: DEFAULT_HIDDEN_APPS,
            // A saved order may predate a widget; withHidden appends whatever it lacks.
            semiOrder = withHidden(decode(prefs.getString(KEY_SEMI_ORDER, null)) ?: semi),
            openOrder = withHidden(savedOpenOrder?.let(::addWeatherBesideRange)?.let(::addTrips) ?: open),
            navApp = prefs.getString(KEY_NAV_APP, null),
            topBarStartDp = prefs.getInt(KEY_TOP_BAR_START, DEFAULT_TOP_BAR_START_DP),
            topBarEndDp = prefs.getInt(KEY_TOP_BAR_END, DEFAULT_TOP_BAR_END_DP),
            topBarTextScale = prefs.getFloat(KEY_TOP_BAR_TEXT_SCALE, DEFAULT_TOP_BAR_TEXT_SCALE),
            wazeDpi = prefs.getInt(KEY_WAZE_DPI, DEFAULT_APP_DPI),
            mapsDpi = prefs.getInt(KEY_MAPS_DPI, DEFAULT_APP_DPI),
            hideVoiceAvatar = prefs.getBoolean(KEY_HIDE_VOICE_AVATAR, false),
            openOpacity = prefs.getFloat(KEY_OPEN_OPACITY, DEFAULT_OPEN_OPACITY),
            wheelMode = enum(prefs.getString(KEY_WHEEL_MODE, null), WheelMode.AUTO),
            wheelStarShort = enum(prefs.getString(KEY_WHEEL_STAR_SHORT, null), WheelAction.DEFAULT),
            wheelStarLong = enum(prefs.getString(KEY_WHEEL_STAR_LONG, null), WheelAction.DEFAULT),
            carAssistantOff = prefs.getBoolean(KEY_CAR_ASSISTANT_OFF, false),
            wheelVoiceShort = enum(prefs.getString(KEY_WHEEL_VOICE_SHORT, null), WheelAction.DEFAULT),
            wheelVoiceLong = enum(prefs.getString(KEY_WHEEL_VOICE_LONG, null), WheelAction.DEFAULT),
            wheelStarShortApp = prefs.getString(KEY_WHEEL_STAR_SHORT_APP, null),
            wheelStarLongApp = prefs.getString(KEY_WHEEL_STAR_LONG_APP, null),
            wheelVoiceShortApp = prefs.getString(KEY_WHEEL_VOICE_SHORT_APP, null),
            wheelVoiceLongApp = prefs.getString(KEY_WHEEL_VOICE_LONG_APP, null),
            wheelStockAction = prefs.getInt(KEY_WHEEL_STOCK_ACTION, -1),
        )
    }

    private inline fun <reified T : Enum<T>> enum(name: String?, default: T): T =
        name?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: default

    companion object {
        private const val KEY_SIDE = "side"
        private const val KEY_EDGE = "edge_position"
        private const val KEY_SEMI = "semi_widgets"
        private const val KEY_OPEN = "open_widgets"
        private const val KEY_TAP_OPEN = "tap_to_open"
        private const val KEY_TOP_BAR = "top_bar"
        private const val KEY_TOP_PULL = "top_pull"
        private const val KEY_SIDE_HANDLE = "side_handle"
        private const val KEY_CLUSTER_MEDIA = "cluster_media_sync"
        private const val KEY_CLUSTER_AUTO_NAV = "cluster_auto_nav"
        private const val KEY_CLUSTER_DUAL_NAV = "cluster_dual_nav"
        private const val KEY_HUD_GUIDANCE = "hud_guidance"
        private const val KEY_MESSAGE_CARDS = "message_cards"
        private const val KEY_MESSAGE_TEXT = "message_text"
        private const val KEY_MESSAGE_ANNOUNCE = "message_announce"
        private const val KEY_MESSAGE_MUTED_GROUPS = "message_muted_groups"
        private const val KEY_PHONE_CONTROL = "phone_control"
        private const val KEY_CAR_GESTURE = "car_gesture"
        private const val KEY_REMOTE_ASSIST = "remote_assist"
        private const val KEY_OPEN_IDLE = "open_idle_seconds"
        private const val KEY_TOP_BAR_FULL = "top_bar_over_full_screen"
        private const val KEY_TOP_BAR_HIDDEN = "top_bar_hidden_apps"
        private const val KEY_SEMI_ORDER = "semi_order"
        private const val KEY_OPEN_ORDER = "open_order"
        private const val KEY_NAV_APP = "nav_app"
        private const val KEY_TOP_BAR_START = "top_bar_start_dp"
        private const val KEY_TOP_BAR_END = "top_bar_end_dp"
        private const val KEY_TOP_BAR_TEXT_SCALE = "top_bar_text_scale"
        private const val KEY_WAZE_DPI = "waze_dpi"
        private const val KEY_MAPS_DPI = "maps_dpi"
        private const val KEY_HIDE_VOICE_AVATAR = "hide_voice_avatar"
        private const val KEY_OPEN_OPACITY = "open_opacity"
        private const val KEY_WHEEL_MODE = "wheel_mode"
        private const val KEY_WHEEL_STAR_SHORT = "wheel_star_short"
        private const val KEY_WHEEL_STAR_LONG = "wheel_star_long"
        private const val KEY_CAR_ASSISTANT_OFF = "car_assistant_off"
        private const val KEY_WHEEL_VOICE_SHORT = "wheel_voice_short"
        private const val KEY_WHEEL_VOICE_LONG = "wheel_voice_long"
        private const val KEY_WHEEL_STAR_SHORT_APP = "wheel_star_short_app"
        private const val KEY_WHEEL_STAR_LONG_APP = "wheel_star_long_app"
        private const val KEY_WHEEL_VOICE_SHORT_APP = "wheel_voice_short_app"
        private const val KEY_WHEEL_VOICE_LONG_APP = "wheel_voice_long_app"
        private const val KEY_WHEEL_STOCK_ACTION = "wheel_stock_action"

        internal fun encode(list: List<WidgetType>) = list.joinToString(",") { it.name }

        /** Unknown names are dropped; null when nothing was stored. An empty list is kept. */
        internal fun decode(value: String?): List<WidgetType>? = value?.split(',')
            ?.mapNotNull { name -> WidgetType.entries.firstOrNull { it.name == name } }
            ?.distinct()
    }
}
