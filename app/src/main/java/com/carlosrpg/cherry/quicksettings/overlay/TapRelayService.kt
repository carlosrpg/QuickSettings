package com.carlosrpg.cherry.quicksettings.overlay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Replays a tap that landed in the swipe zone onto the app underneath, so the zone doesn't
 * swallow taps. Optional: without it, a tap inside the narrow zone is lost.
 *
 * Also answers whether the car's status bar is in the window list, which it leaves while a
 * full-screen app (Android Auto, video) hides it; [FullScreenDetector] reads that on each
 * window change ([windowEvents]).
 */
class TapRelayService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
        _bound.value = true
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            _bound.value = false
        }
        super.onDestroy()
    }

    // Window changes are when a full-screen app comes or goes: the overlay re-checks then.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        windowEvents.tryEmit(Unit)
        // An app's screen coming up on the centre display (not this app's own windows, not the cluster).
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && displayOf(event.windowId) == Display.DEFAULT_DISPLAY) {
            val pkg = event.packageName?.toString()
            val cls = event.className?.toString()
            if (pkg != null && cls != null && pkg != packageName) _centreScreen.value = "$pkg/$cls"
        }
    }

    /** The display showing window [windowId], or null when it is not listed (the event's own display id is API 33). */
    private fun displayOf(windowId: Int): Int? {
        val all = runCatching { windowsOnAllDisplays }.getOrNull() ?: return null
        for (i in 0 until all.size()) {
            if (all.valueAt(i).any { it.id == windowId }) return all.keyAt(i)
        }
        return null
    }

    /**
     * Whether the status bar is in the window list: a system window flush with the top, as wide
     * as the screen and much shorter than it. The top bar itself is untouchable, so it never
     * shows up here. Null when the list is empty (no window access granted yet).
     */
    fun statusBarListed(): Boolean? {
        val list = try { windows } catch (e: RuntimeException) { return null }
        if (list.isEmpty()) return null
        val screen = resources.displayMetrics
        val bounds = Rect()
        return list.any { window ->
            window.getBoundsInScreen(bounds)
            window.type == AccessibilityWindowInfo.TYPE_SYSTEM && bounds.top == 0 && bounds.left == 0 &&
                bounds.width() >= screen.widthPixels && bounds.height() in 1 until screen.heightPixels / 4
        }
    }
    override fun onInterrupt() = Unit

    fun tap(x: Float, y: Float, done: () -> Unit) = replay(x, y, x, y, TAP_MS, done)

    /**
     * Replays one finger's stroke from (x0, y0) to (x1, y1) over [durationMs]: a tap, a long
     * press (same point, held) or a swipe, as the app underneath would have got it.
     */
    fun replay(x0: Float, y0: Float, x1: Float, y1: Float, durationMs: Long, done: () -> Unit) {
        val path = Path().apply {
            moveTo(x0, y0)
            if (x1 != x0 || y1 != y0) lineTo(x1, y1)
        }
        val duration = durationMs.coerceIn(1L, GestureDescription.getMaxGestureDuration())
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()
        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = done()
            override fun onCancelled(gestureDescription: GestureDescription?) = done()
        }
        if (!dispatchGesture(gesture, callback, null)) done()
    }

    companion object {
        private const val TAP_MS = 40L

        @Volatile var instance: TapRelayService? = null
            private set

        private val _bound = MutableStateFlow(false)

        /** Whether taps can be passed through; until then the top strip would swallow them. */
        val bound: StateFlow<Boolean> = _bound.asStateFlow()

        /** A window appeared, left or changed state (throttled by the service's notification timeout). */
        val windowEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

        private val _centreScreen = MutableStateFlow<String?>(null)

        /** The last screen that came up on the centre display, as "package/class" (an activity, or a window such as a
         *  dialog). Seen as it happens, including a window moved back from another display, which usage stats miss. */
        val centreScreen: StateFlow<String?> = _centreScreen.asStateFlow()
    }
}
