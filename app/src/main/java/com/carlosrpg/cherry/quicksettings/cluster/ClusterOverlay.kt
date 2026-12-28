package com.carlosrpg.cherry.quicksettings.cluster

import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.WindowManager
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.carlosrpg.cherry.quicksettings.app
import com.carlosrpg.cherry.quicksettings.overlay.OverlayService
import com.carlosrpg.cherry.quicksettings.ui.ClusterWidgetsLayer
import com.carlosrpg.cherry.quicksettings.ui.Ltr
import com.carlosrpg.cherry.quicksettings.ui.rememberClusterData
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * The widgets' window on the instrument cluster: transparent, over whatever is projected there, never touchable.
 * It only draws. The car shows that display while its navigation view is up, so nothing here signals the car.
 * [onShown] runs each time the window goes up, to have the car read at once.
 */
class ClusterOverlay(private val service: OverlayService, private val onShown: () -> Unit) {
    private val displays = service.getSystemService(DisplayManager::class.java)
    private var wanted = false
    private var view: ComposeView? = null
    private var wm: WindowManager? = null
    private var shownOn: Int? = null

    val shown: Boolean get() = view != null

    /** The cluster's display can come after the service starts, and go while the car sleeps. */
    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = update()
        override fun onDisplayRemoved(displayId: Int) = update()
        override fun onDisplayChanged(displayId: Int) = Unit
    }

    fun start() {
        displays.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        val store = service.app.clusterWidgets
        service.lifecycleScope.launch {
            combine(store.layout, store.previewing) { layout, previewing -> (layout.on || previewing) && layout.placed.isNotEmpty() }
                .distinctUntilChanged().collect { wanted = it; update() }
        }
    }

    fun stop() {
        displays.unregisterDisplayListener(listener)
        remove()
    }

    private fun update() {
        val target = if (wanted) service.app.cluster.clusterDisplayId() else null
        if (target == shownOn) return
        remove()
        val display = target?.let(displays::getDisplay) ?: return
        val context = service.createDisplayContext(display)
        val manager = context.getSystemService(WindowManager::class.java)
        val added = ComposeView(context).apply {
            setViewTreeLifecycleOwner(service)
            setViewTreeSavedStateRegistryOwner(service)
            setContent { Ltr {
                val layout by service.app.clusterWidgets.layout.collectAsState()
                ClusterWidgetsLayer(layout, rememberClusterData(), Modifier.fillMaxSize())
            } }
        }
        try {
            manager.addView(added, params())
        } catch (e: RuntimeException) {
            // The display went away meanwhile, or the overlay grant is missing: the next display change tries again.
            Log.w(TAG, "cannot draw on display $target", e)
            return
        }
        view = added
        wm = manager
        shownOn = target
        Log.i(TAG, "widgets on display $target")
        onShown()
    }

    private fun remove() {
        // Its display may be gone, and the window with it.
        view?.let { v -> runCatching { wm?.removeView(v) } }
        view = null
        wm = null
        shownOn = null
    }

    private fun params() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        // The whole display, bars or not: positions are fractions of it.
        setFitInsetsTypes(0)
        title = "QuickSettings cluster widgets"
    }

    private companion object {
        const val TAG = "QsClusterWidgets"
    }
}
