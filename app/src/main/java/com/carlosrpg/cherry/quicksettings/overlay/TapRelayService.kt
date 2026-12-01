package com.carlosrpg.cherry.quicksettings.overlay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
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
        // An app's screen coming up on the centre display (not the cluster).
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: return
        placeScreen("$pkg/$cls", event.windowId, 0)
    }

    /** A new window is often not in the window list yet when its event arrives: its display is looked up a moment
     *  later (each event after the same wait, so they stay in order), and again a few times if still missing. */
    private fun placeScreen(screen: String, windowId: Int, attempt: Int) {
        handler.postDelayed({
            when (displayOf(windowId)) {
                Display.DEFAULT_DISPLAY -> { lastCentreScreen = screen; _centreScreens.tryEmit(screen) }
                null -> if (attempt < SCREEN_RETRIES) placeScreen(screen, windowId, attempt + 1)
                else -> {}
            }
        }, SCREEN_WAIT_MS)
    }

    private val handler = Handler(Looper.getMainLooper())

    /** Whether [packageName] has a window on display [displayId]; null when the window list cannot be read. */
    fun hasWindowOf(packageName: String, displayId: Int): Boolean? {
        val all = runCatching { windowsOnAllDisplays }.getOrNull() ?: return null
        return all.get(displayId).orEmpty().any { window ->
            val root = window.root ?: return@any false
            (root.packageName?.toString() == packageName).also { root.recycle() }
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

        private const val SCREEN_WAIT_MS = 300L
        private const val SCREEN_RETRIES = 3

        private val _centreScreens = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

        /** Each screen that comes up on the centre display, as "package/class" (an activity, or a window such as a
         *  dialog), a moment after it does; every one, so a splash screen followed at once by the app's main screen
         *  arrives as both. Includes a window moved back from another display, which usage stats miss. */
        val centreScreens: SharedFlow<String> = _centreScreens

        /** The last of [centreScreens]. */
        @Volatile var lastCentreScreen: String? = null
            private set
    }
}
