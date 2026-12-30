package com.carlosrpg.cherry.quicksettings.wheel

import app.jconfig.carbus.carinfo.BatteryMode
import app.jconfig.carbus.carinfo.RegenLevel
import app.jconfig.carbus.wheel.WheelKey
import app.jconfig.carbus.wheel.WheelKeyAction
import com.carlosrpg.cherry.quicksettings.settings.WheelAction
import com.carlosrpg.cherry.quicksettings.settings.WheelMode

/** The gestures this app can customize on the steering wheel. */
enum class WheelGesture { STAR_SHORT, STAR_LONG, VOICE_SHORT, VOICE_LONG }

/** Next battery mode in the cycle used by the car mode tile: Initial, Smart, Forced. */
internal fun nextBatteryMode(current: BatteryMode?): BatteryMode =
    BatteryMode.entries[((current?.ordinal ?: -1) + 1) % BatteryMode.entries.size]

/** Next regeneration level in the cycle used by the car mode tile: Low, Medium, High. */
internal fun nextRegen(current: RegenLevel?): RegenLevel =
    RegenLevel.entries[((current?.ordinal ?: -1) + 1) % RegenLevel.entries.size]

/** The key type of the star while it is set to the car's energy recovery action (stock action 16). */
internal const val ENERGY_RECOVERY_TYPE = 40

/** The car's settings for the star that an app cannot ask for: 360 camera, steering-wheel heating, energy recovery. */
internal const val CAMERA_360_ACTION = 9
internal const val WHEEL_HEAT_ACTION = 15
internal const val ENERGY_RECOVERY_ACTION = 16

/**
 * Whether the car itself does [action], what its setting says the star does, when the star comes as key [type]. The
 * two part when an app writes only the setting, or when the car goes back to its custom key by itself.
 */
internal fun carServes(type: Int, action: Int): Boolean = when (type) {
    WheelKey.CUSTOM.smsType -> action == 0 || action == 2 || action == CAMERA_360_ACTION || action == WHEEL_HEAT_ACTION
    WheelKey.CAR_SETTING.smsType -> action == 2
    WheelKey.WECHAT.smsType -> action == 13
    ENERGY_RECOVERY_TYPE -> action == ENERGY_RECOVERY_ACTION
    else -> true
}

/**
 * The star is set to [stock] in the car but its key does something else there, so this app does it instead: only for
 * the actions whose key it cannot ask for. [setting] is what the car has stored now: with the star silenced the car
 * does nothing on its custom key, whatever [stock] was. A long press is the car's own, it opens the choice of the action.
 */
internal fun standsIn(gesture: WheelGesture, type: Int, stock: Int?, setting: Int?): Boolean = gesture == WheelGesture.STAR_SHORT &&
    (stock == CAMERA_360_ACTION || stock == WHEEL_HEAT_ACTION || stock == ENERGY_RECOVERY_ACTION) &&
    !(carServes(type, stock) && (type == ENERGY_RECOVERY_TYPE || setting == stock))

/**
 * Whether the settings screen the car opens for this press is to be closed again: only while the star is customized
 * ([starCustom]). On system default the screen is the car's own answer and stays.
 */
internal fun hidesStockScreen(starCustom: Boolean, gesture: WheelGesture, type: Int, silenced: Boolean): Boolean = starCustom && when (type) {
    WheelKey.CAR_SETTING.smsType -> gesture == WheelGesture.STAR_SHORT
    WheelKey.CUSTOM.smsType -> !silenced // the silencing was refused
    else -> false
}

/**
 * The car's own conditions for its 360 camera on the star: ignition on and up to 30 km/h. [displaySpeed] is the item's
 * two bytes; the car has none at a standstill and takes that for 0. A fresh GPS speed ([gpsKmh]) can only refuse.
 */
internal fun camera360Allowed(ignition: Int?, displaySpeed: IntArray, gpsKmh: Int?): Boolean {
    val car = if (displaySpeed.size >= 2) (displaySpeed[0] and 0xFF shl 8) or (displaySpeed[1] and 0xFF) else 0
    return (ignition == 2 || ignition == 3) && maxOf(car, gpsKmh ?: 0) <= 30
}

/**
 * The star's own action while this app has it: [setting], what the car stores, when the driver picked it in the car
 * since; otherwise what was [recorded] before, because then the stored one ([ours]) is this app's. 0 is no choice of the car's list.
 */
internal fun ownStarAction(setting: Int?, recorded: Int?, ours: Set<Int>): Int? =
    setting?.takeIf { it in 1..16 && it !in ours } ?: recorded

/**
 * Every key type the star may arrive as while it is customized. The car can go back to its "custom" key by itself
 * (seen on the car), so what this app last asked for says nothing about the next press.
 */
internal val STAR_TYPES = intArrayOf(WheelKey.CUSTOM.smsType, WheelKey.CAR_SETTING.smsType, WheelKey.WECHAT.smsType, ENERGY_RECOVERY_TYPE)

/**
 * Which custom gesture an SMS key event belongs to, or null when the event is another key
 * or the other action of a press (action 0/2/4).
 */
internal fun starGesture(type: Int, action: Int): WheelGesture? = when {
    type == WheelKey.VR.smsType && action == WheelKeyAction.RELEASE -> WheelGesture.VOICE_SHORT
    type == WheelKey.VR.smsType && action == WheelKeyAction.LONG_PRESS -> WheelGesture.VOICE_LONG
    type in STAR_TYPES && action == WheelKeyAction.RELEASE -> WheelGesture.STAR_SHORT
    type in STAR_TYPES && action == WheelKeyAction.LONG_PRESS -> WheelGesture.STAR_LONG
    else -> null
}

/**
 * The media app to bring up: the one playing, else the last one opened (the card's app, then the
 * recent media apps).
 */
internal fun mediaTarget(playing: Boolean, openPackage: String?, sessionPackage: String?, recent: List<String>): String? =
    if (playing) openPackage ?: sessionPackage ?: recent.firstOrNull()
    else openPackage ?: recent.firstOrNull() ?: sessionPackage

/** Navigation app preference: the one guiding, then one open in the background, then the last one seen. */
internal fun chooseNavTarget(active: String?, openInBackground: String?, last: String?, fallback: String?): String? =
    active ?: openInBackground ?: last ?: fallback

/** The apps of [opened] (oldest first, with repeats) that pass [show], the last one opened first. */
internal fun recentApps(opened: List<String>, max: Int, show: (String) -> Boolean): List<String> =
    opened.asReversed().distinct().filter(show).take(max)

/** Media/navigation toggle: leaving any of the [navApps] goes to media, anything else goes to navigation ([nav]). */
internal fun mediaNavChoice(foreground: String?, media: String?, nav: String?, navApps: List<String>): String? =
    if (foreground != null && (foreground == nav || foreground in navApps)) media else nav ?: media

/**
 * Tells a key event delivered twice (the car keeps an older subscription of this app after a reconnect) from a second
 * press, which has another action in between. Called from binder threads.
 */
internal class RepeatedKeys(private val windowMs: Long = 300L) {
    private var last: Pair<Int, Int>? = null
    private var lastAt = 0L

    @Synchronized
    fun isRepeat(type: Int, action: Int, now: Long): Boolean {
        val key = type to action
        val repeat = key == last && now - lastAt < windowMs
        last = key
        lastAt = now
        return repeat
    }
}

/**
 * One action per long press of a button. While it is held the car starts over and sends press and long press again and
 * again, and may end with the release of a short press. So after a long press nothing counts until the button is let
 * go, and another long press counts only [guardMs] after the last one that did. Called from binder threads.
 */
internal class LongPressOnce(private val guardMs: Long = 3_000L) {
    private var held = false
    private var countedAt: Long? = null

    /** Whether the event counts, or is the rest of a long press that already did. */
    @Synchronized
    fun counts(action: Int, now: Long): Boolean = when (action) {
        WheelKeyAction.LONG_PRESS -> {
            val counts = !held && countedAt.let { it == null || now - it >= guardMs }
            held = true
            if (counts) countedAt = now
            counts
        }
        WheelKeyAction.RELEASE, WheelKeyAction.LONG_RELEASE -> (!held).also { held = false }
        else -> !held
    }
}

/**
 * Whether the car's own assistant is to stay suspended all along, not only around a press. With the short press taken
 * by an action of this app and the car's wake word off, nothing can open it: given back, it would only take the
 * microphone from this app's assistant, a second after each press.
 */
internal fun keepCarAssistantSuspended(switchedOff: Boolean, shortPress: WheelAction, carWakeWord: Boolean): Boolean =
    switchedOff || (shortPress != WheelAction.DEFAULT && !carWakeWord)

/**
 * Whether the hardware mapping already fits the settings: with no custom star gesture the stock
 * mapping must be in place, and with one the applied mapping must exist and match the requested
 * mode (AUTO accepts whichever implementation worked).
 */
internal fun mappingSatisfied(starCustom: Boolean, requestedMode: WheelMode, appliedMode: WheelMode?): Boolean =
    if (!starCustom) appliedMode == null
    else appliedMode != null && (requestedMode == WheelMode.AUTO || appliedMode == requestedMode)
