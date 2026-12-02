package com.carlosrpg.cherry.quicksettings.ui

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.pointerInput
import app.jconfig.carbus.carinfo.BatteryMode
import app.jconfig.carbus.carinfo.RegenLevel
import kotlin.math.abs

enum class Axis { HORIZONTAL, VERTICAL }

/**
 * Turns a drag into steps along one axis. The axis locks once the finger has moved [lockPx];
 * after that only that axis counts, so a slightly diagonal drag never does both things.
 */
class DragSteps(private val lockPx: Float, private val stepPx: Float) {
    var axis: Axis? = null
        private set

    /** Steps along the locked axis for a total drag offset; 0 until the axis locks. */
    fun steps(total: Offset): Int {
        if (axis == null && total.getDistance() >= lockPx) {
            axis = if (abs(total.x) > abs(total.y)) Axis.HORIZONTAL else Axis.VERTICAL
        }
        val distance = when (axis) {
            Axis.HORIZONTAL -> total.x
            Axis.VERTICAL -> total.y
            null -> 0f
        }
        return (distance / stepPx).toInt()
    }
}

/** What the guide beside the drawer shows during a press-and-drag. */
sealed interface Hud {
    /**
     * The media control card, laid out as the zone map: [zone] is where the finger is relative
     * to the press point. Volume zones repeat while held; track zones fire on release.
     */
    data class Media(
        val zone: MediaZone,
        val volume: Int,
        val max: Int,
        /** False on the car: the level can't be read there, so only + and - are shown. */
        val levelKnown: Boolean,
        /** Debug builds on fixed-volume systems: the number is the expected volume. */
        val simulated: Boolean = false,
    ) : Hud
    data class Mode(val current: BatteryMode?, val target: BatteryMode, val holdTarget: Int?) : Hud
    data class Regen(val current: RegenLevel?, val target: RegenLevel) : Hud
    /** Both axes at once: the marker follows the finger across the quadrant. */
    data class Climate(val temp: Int, val fan: Int) : Hud
}

/**
 * Where a media drag is, relative to the press point. Volume zones repeat [stepsPerSecond]
 * steps in [direction] while the finger stays in them; track zones act on release.
 */
enum class MediaZone(val direction: Int, val stepsPerSecond: Int) {
    NONE(0, 0),
    VOLUME_UP(1, 1),
    VOLUME_UP_FAST(1, 2),
    VOLUME_DOWN(-1, 1),
    VOLUME_DOWN_FAST(-1, 2),
    NEXT(1, 0),
    PREVIOUS(-1, 0);

    val isVolume: Boolean get() = stepsPerSecond > 0
    val isTrack: Boolean get() = this == NEXT || this == PREVIOUS
}

/**
 * The zone map, relative to the press point. Beyond [bandHalfPx] above or below are the fast
 * volume zones, across the whole width. Inside that band, beyond [sidePx] left or right are
 * previous / next. In the centre column a dead band of ±[deadPx] does nothing; above it is slow
 * volume up, below it slow volume down.
 */
fun mediaZone(total: Offset, deadPx: Float, bandHalfPx: Float, sidePx: Float): MediaZone = when {
    total.y < -bandHalfPx -> MediaZone.VOLUME_UP_FAST
    total.y > bandHalfPx -> MediaZone.VOLUME_DOWN_FAST
    total.x >= sidePx -> MediaZone.NEXT
    total.x <= -sidePx -> MediaZone.PREVIOUS
    abs(total.y) < deadPx -> MediaZone.NONE
    total.y < 0 -> MediaZone.VOLUME_UP
    else -> MediaZone.VOLUME_DOWN
}

/** A tile that only reacts to a tap; drags pass through so the tile list can still scroll. */
fun Modifier.tap(onTap: () -> Unit): Modifier = composed {
    val tap by rememberUpdatedState(onTap)
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
            if ((up.position - down.position).getDistance() < viewConfiguration.touchSlop) tap()
        }
    }
}

/**
 * A quick tap calls [onTap]. Moving past touch slop, or holding still for [holdMs], starts a
 * drag: [onDragStart] once, then [onDrag] with the total offset from the press point,
 * [onRelease] with the final one when the finger lifts, or [onCancel] if the gesture is lost.
 * Once a drag starts its events are consumed, so a scrolling parent can't take them.
 */
fun Modifier.tapOrDrag(
    holdMs: Long = 350,
    onTap: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Offset) -> Unit,
    onRelease: (Offset) -> Unit,
    onCancel: () -> Unit,
): Modifier = composed {
    // The pointer loop outlives recompositions; always call the latest callbacks.
    val tap by rememberUpdatedState(onTap)
    val start by rememberUpdatedState(onDragStart)
    val drag by rememberUpdatedState(onDrag)
    val release by rememberUpdatedState(onRelease)
    val cancel by rememberUpdatedState(onCancel)
    pointerInput(holdMs) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val pressedAt = SystemClock.uptimeMillis()
            val slop = viewConfiguration.touchSlop
            // Phase 1: tap, drag past slop, or hold.
            while (true) {
                val left = holdMs - (SystemClock.uptimeMillis() - pressedAt)
                if (left <= 0) break
                val event = withTimeoutOrNull(left) { awaitPointerEvent() } ?: break
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (change.isConsumed) return@awaitEachGesture
                val moved = (change.position - down.position).getDistance()
                if (!change.pressed) {
                    if (moved < slop) tap()
                    return@awaitEachGesture
                }
                if (moved > slop) {
                    change.consume()
                    break
                }
            }
            // Phase 2: the drag.
            start()
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null) {
                    cancel()
                    break
                }
                val total = change.position - down.position
                change.consume()
                if (!change.pressed) {
                    release(total)
                    break
                }
                drag(total)
            }
        }
    }
}

/**
 * Calls [onSwipe] once when a finger travels [thresholdPx] along ([dx], [dy]) (a unit direction)
 * and mostly in that direction. Watches the final pass and gives up on any gesture a child
 * consumed, so the sliders and the climate quadrant keep their drags.
 */
fun Modifier.swipeToClose(dx: Float, dy: Float, thresholdPx: Float, onSwipe: () -> Unit): Modifier = composed {
    val swipe by rememberUpdatedState(onSwipe)
    pointerInput(dx, dy, thresholdPx) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed || !change.pressed) break
                if (isCloseSwipe(change.position - down.position, dx, dy, thresholdPx)) {
                    swipe()
                    break
                }
            }
        }
    }
}

/**
 * Pinch and sideways pan for a chart, as detectTransformGestures does, except that a one-finger drag that
 * starts mostly vertical is left alone (not consumed), so the drawer's swipe to close still works over the chart.
 */
suspend fun PointerInputScope.detectChartGestures(onTransform: (centroid: Offset, pan: Offset, zoom: Float) -> Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var total = Offset.Zero
        var owned: Boolean? = null
        do {
            val event = awaitPointerEvent()
            if (event.changes.any { it.isConsumed }) break
            val pan = event.calculatePan()
            total += pan
            if (owned == null) {
                owned = when {
                    event.changes.count { it.pressed } > 1 -> true
                    total.getDistance() > viewConfiguration.touchSlop -> abs(total.x) > abs(total.y)
                    else -> null
                }
            }
            if (owned == false) break
            if (owned == true) {
                val zoom = event.calculateZoom()
                val centroid = event.calculateCentroid(useCurrent = false)
                // Only real movement: the lift has no centroid (NaN), which threw the window a whole span away.
                if ((pan != Offset.Zero || zoom != 1f) && centroid.isSpecified) onTransform(centroid, pan, zoom)
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }
}

/** [total] went [thresholdPx] along ([dx], [dy]) and at least twice as far as across it. */
fun isCloseSwipe(total: Offset, dx: Float, dy: Float, thresholdPx: Float): Boolean {
    val along = total.x * dx + total.y * dy
    val across = abs(total.x * dy - total.y * dx)
    return along >= thresholdPx && along >= 2 * across
}
