package com.carlosrpg.cherry.quicksettings.overlay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Bundle
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.carlosrpg.cherry.quicksettings.wheel.RecentsButton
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
 *
 * It also learns which icon of the car's bottom bar opens the car's recent apps, and presses it for the
 * steering-wheel action ([pressRecentsButton]).
 *
 * For the voice assistant it also lists what the apps on screen show ([readScreen]) and presses, fills
 * and scrolls the listed items; only while the assistant is carrying out a spoken request.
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
        if (event?.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            if (event.packageName?.toString() == SYSTEM_UI) onBarClicked(event)
            return
        }
        windowEvents.tryEmit(Unit)
        // An app's screen coming up on the centre display (not the cluster).
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: return
        placeScreen("$pkg/$cls", event.windowId, 0)
        if ("$pkg/$cls" == CAR_RECENTS) recentsButton.recentsShown(event.eventTime)?.let { recentsIcon = it }
    }

    // --- the car's recent apps --------------------------------------------------------------

    private val recentsButton = RecentsButton()

    /** Which icon of the bar opens the recent apps, counted from the left; -1 until the driver has pressed it once. The icons have no name to tell them by. */
    private var recentsIcon: Int
        get() = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY_RECENTS_ICON, -1)
        set(value) = getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_RECENTS_ICON, value).apply()

    private fun carViews(id: String): List<AccessibilityNodeInfo> = runCatching {
        windows.mapNotNull { it.root }.filter { it.packageName?.toString() == SYSTEM_UI }
            .map { root -> root.findAccessibilityNodeInfosByViewId("$SYSTEM_UI:id/$id").filter { it.isVisibleToUser } }
            .firstOrNull { it.isNotEmpty() }
    }.getOrNull().orEmpty()

    private fun barIcons() = carViews("iv_bt_item_navi").sortedBy { it.left() }

    private fun AccessibilityNodeInfo.left() = Rect().also(::getBoundsInScreen).left

    private fun onBarClicked(event: AccessibilityEvent) {
        val icon = event.source ?: return
        recentsButton.clicked(barIcons().indexOf(icon), event.eventTime)
    }

    /** Presses the bar's recent-apps icon; false when it is not known yet or the bar is not on screen. */
    fun pressRecentsButton(): Boolean =
        barIcons().getOrNull(recentsIcon)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true

    /** The icon pressed was another one: the bar was rearranged. Not pressed again until the driver shows the right one. */
    fun forgetRecentsButton() { recentsIcon = -1 }

    /** Whether the car's recent apps are on screen with their contents (the apps, or the "no apps" line). */
    fun carRecentsFilled(): Boolean = carViews("btnClearAll").isNotEmpty() || carViews("tvNoApp").isNotEmpty()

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
        var unread = false
        val found = all.get(displayId).orEmpty().any { window ->
            // A window that does not answer now (its app is busy) may be the one: not the same as no window.
            val root = window.root ?: return@any false.also { unread = true }
            (root.packageName?.toString() == packageName).also { root.recycle() }
        }
        return if (!found && unread) null else found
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
                bounds.width() >= screen.widthPixels && bounds.height() in 1 until screen.heightPixels / 4 &&
                // This app's own top bar sits in the same place: counted, it would keep itself up for good.
                window.root?.packageName?.toString() != packageName
        }
    }
    // --- the assistant's eyes and hands ----------------------------------------------------

    /** The items of the last [readScreen], by their number in it. */
    @Volatile private var screenNodes: List<AccessibilityNodeInfo> = emptyList()

    /**
     * The app windows on screen as numbered lines, one per item that says something or can be acted on:
     * `[3] Button "Play" clickable @640,410`. This app's own windows (drawer, top bar) are left out.
     */
    fun readScreen(): String {
        val nodes = ArrayList<AccessibilityNodeInfo>()
        val out = StringBuilder()
        val bounds = Rect()
        fun walk(node: AccessibilityNodeInfo) {
            if (!node.isVisibleToUser || nodes.size >= MAX_SCREEN_NODES) return
            val label = if (node.isPassword) "***" else (node.text ?: node.contentDescription)?.toString()?.trim()?.take(MAX_LABEL)
            if (!label.isNullOrEmpty() || node.isClickable || node.isEditable || node.isScrollable) {
                node.getBoundsInScreen(bounds)
                out.append('[').append(nodes.size).append("] ").append(node.className?.toString()?.substringAfterLast('.') ?: "View")
                if (!label.isNullOrEmpty()) out.append(" \"").append(label).append('"')
                if (node.isClickable) out.append(" clickable")
                if (node.isEditable) out.append(" editable")
                if (node.isScrollable) out.append(" scrollable")
                if (node.isCheckable) out.append(if (node.isChecked) " checked" else " unchecked")
                if (node.isSelected) out.append(" selected")
                out.append(" @").append(bounds.centerX()).append(',').append(bounds.centerY()).append('\n')
                nodes += node
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(::walk)
        }
        for (window in runCatching { windows }.getOrDefault(emptyList())) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = window.root ?: continue
            if (root.packageName?.toString() == packageName) continue
            out.append("# window of ").append(root.packageName).append('\n')
            walk(root)
        }
        screenNodes = nodes
        return out.toString().ifEmpty { "(nothing readable on screen)" }
    }

    /** Presses item [index]: its own click or its nearest clickable parent's, else a tap on its centre. */
    fun clickNode(index: Int): Boolean {
        val node = screenNodes.getOrNull(index) ?: return false
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return true
        if (!node.refresh()) return false
        val bounds = Rect().also(node::getBoundsInScreen)
        tap(bounds.exactCenterX(), bounds.exactCenterY()) {}
        return true
    }

    /** Replaces the text of field [index], or of the field being typed in when [index] is no field; [submit] then presses the keyboard's enter (search, send). */
    fun typeInto(index: Int, text: String, submit: Boolean): Boolean {
        // A web page's field is often not listed as editable: the field that has the keyboard takes the text then.
        val node = screenNodes.getOrNull(index)?.takeIf { it.isEditable } ?: findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        if (submit) node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        return true
    }

    /** Scrolls item [index], or with null the first scrollable item, one page. */
    fun scrollNode(index: Int?, forward: Boolean): Boolean {
        val node = (if (index != null) screenNodes.getOrNull(index) else screenNodes.firstOrNull { it.isScrollable }) ?: return false
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isScrollable) target = target.parent
        return target?.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) == true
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
        private const val PREFS = "car_bar"
        private const val KEY_RECENTS_ICON = "recents_icon"
        const val SYSTEM_UI = "com.android.systemui"
        /** The car's own recent-apps screen, as "package/class". */
        const val CAR_RECENTS = "$SYSTEM_UI/com.desaysv.recent.RecentsActivity"
        private const val MAX_SCREEN_NODES = 160
        private const val MAX_LABEL = 80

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
