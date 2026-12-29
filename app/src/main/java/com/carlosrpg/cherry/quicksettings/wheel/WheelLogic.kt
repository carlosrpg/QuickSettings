package com.carlosrpg.cherry.quicksettings.wheel

import app.jconfig.carbus.carinfo.BatteryMode
import app.jconfig.carbus.carinfo.RegenLevel
import app.jconfig.carbus.wheel.WheelKey
import app.jconfig.carbus.wheel.WheelKeyAction
import com.carlosrpg.cherry.quicksettings.settings.WheelMode

/** The three gestures this app can customize on the steering wheel. */
enum class WheelGesture { STAR_SHORT, STAR_LONG, VOICE_LONG }

/** Next battery mode in the cycle used by the car mode tile: Initial, Smart, Forced. */
internal fun nextBatteryMode(current: BatteryMode?): BatteryMode =
    BatteryMode.entries[((current?.ordinal ?: -1) + 1) % BatteryMode.entries.size]

/** Next regeneration level in the cycle used by the car mode tile: Low, Medium, High. */
internal fun nextRegen(current: RegenLevel?): RegenLevel =
    RegenLevel.entries[((current?.ordinal ?: -1) + 1) % RegenLevel.entries.size]

/**
 * Which custom gesture an SMS key event belongs to, or null when the event is a stock key press
 * or the other action of a press (action 0/2/4).
 */
internal fun starGesture(type: Int, action: Int, appliedStarSmsType: Int?): WheelGesture? = when {
    type == WheelKey.VR.smsType && action == WheelKeyAction.LONG_PRESS -> WheelGesture.VOICE_LONG
    appliedStarSmsType != null && type == appliedStarSmsType && action == WheelKeyAction.RELEASE -> WheelGesture.STAR_SHORT
    appliedStarSmsType != null && type == appliedStarSmsType && action == WheelKeyAction.LONG_PRESS -> WheelGesture.STAR_LONG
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

/** Media/navigation toggle: leaving navigation goes to media, anything else goes to navigation. */
internal fun mediaNavChoice(foreground: String?, media: String?, nav: String?): String? =
    if (nav != null && foreground == nav) media else nav ?: media

/**
 * Whether the hardware mapping already fits the settings: with no custom star gesture the stock
 * mapping must be in place, and with one the applied mapping must exist and match the requested
 * mode (AUTO accepts whichever implementation worked).
 */
internal fun mappingSatisfied(starCustom: Boolean, requestedMode: WheelMode, appliedMode: WheelMode?): Boolean =
    if (!starCustom) appliedMode == null
    else appliedMode != null && (requestedMode == WheelMode.AUTO || appliedMode == requestedMode)
