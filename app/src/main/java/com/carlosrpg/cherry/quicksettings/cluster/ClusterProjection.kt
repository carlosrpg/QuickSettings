package com.carlosrpg.cherry.quicksettings.cluster

import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import app.jconfig.carbus.cluster.ClusterNavigation
import com.carlosrpg.cherry.quicksettings.overlay.TapRelayService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shows an app on the instrument cluster and brings it back. The cluster is a second Android
 * display: an app is "sent" there by telling the car to hand the cluster's navigation area over
 * and switch its view to it ([signals]), then starting the app's activity full screen on that
 * display; it comes back by giving the area back and starting it on the centre display again.
 *
 * Every step, its order and its values follow an app known to do this on this head unit; do
 * not simplify them without a car to test on.
 */
class ClusterProjection(private val context: Context, private val signals: ClusterNavigation?) {
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var delayedLaunch: Runnable? = null

    private val _onCluster = MutableStateFlow<String?>(null)

    /** Package this app last sent to the cluster and has not brought back. */
    val onCluster: StateFlow<String?> = _onCluster.asStateFlow()

    /** Apps [sendToCluster] keeps on both screens (a second window stays on the centre display), each with the
     *  class of its main (map) activity. */
    val dualWindowApps: Map<String, String> get() = DUAL_WINDOW_APPS

    /**
     * The cluster's display: display 2, else another 1920x720 one. Null when neither is listed
     * (no other display is taken: on the car that would put the app on the wrong screen).
     */
    fun clusterDisplayId(): Int? {
        val others = displays.displays.filter { it.displayId != Display.DEFAULT_DISPLAY }
        return (others.firstOrNull { it.displayId == CLUSTER_DISPLAY_ID }
            ?: others.firstOrNull { it.mode.physicalWidth == CLUSTER_WIDTH && it.mode.physicalHeight == CLUSTER_HEIGHT })
            ?.displayId
    }

    /** Every display the system lists for this app, as "id:WxH", for the debug screen. */
    fun describeDisplays(): String =
        displays.displays.joinToString(" ") { "${it.displayId}:${it.mode.physicalWidth}x${it.mode.physicalHeight}" }

    /** Sends [packageName] to the cluster. False when there is no cluster display or no such app. */
    fun sendToCluster(packageName: String): Boolean {
        val display = clusterDisplayId() ?: return false
        val launch = launchIntentFor(packageName)?.setFlags(LAUNCH_FLAGS) ?: return false
        delayedLaunch?.let(handler::removeCallbacks)
        delayedLaunch = null
        return try {
            signals?.toCluster()
            if (packageName in PHONE_PROJECTIONS) {
                // CarPlay and Android Auto hold the centre screen: home first, then the move once it has let go.
                context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                delayedLaunch = Runnable {
                    delayedLaunch = null
                    runCatching { context.startActivity(launch, fullscreenOn(display)) }
                }.also { handler.postDelayed(it, PROJECTION_DELAY_MS) }
            } else if (packageName in DUAL_WINDOW_APPS && startClusterWindow(packageName, display)) {
                // its own window stays on the centre display; the map window opened (or came forward) on the cluster
            } else if (packageName in DUAL_WINDOW_APPS && onBothScreens(packageName, display)) {
                // Already split: starting it again would rebuild its centre window (Waze closing and reopening).
            } else {
                context.startActivity(launch, fullscreenOn(display))
                if (packageName in DUAL_WINDOW_APPS) {
                    // A second window of the same app stays on the centre display (search, reports) while the map
                    // stays on the cluster; it opens once the move above has settled.
                    val centre = launchIntentFor(packageName)?.setFlags(DUAL_WINDOW_FLAGS)
                    if (centre != null) delayedLaunch = Runnable {
                        delayedLaunch = null
                        runCatching { context.startActivity(centre, fullscreenOn(Display.DEFAULT_DISPLAY)) }
                    }.also { handler.postDelayed(it, DUAL_WINDOW_DELAY_MS) }
                }
            }
            _onCluster.value = packageName
            true
        } catch (e: RuntimeException) {
            // The system refused the display, or the app has no activity to start.
            false
        }
    }

    /** When [bringBack] last ran ([SystemClock.elapsedRealtime]). */
    @Volatile var lastBringBack = Long.MIN_VALUE
        private set

    /** Brings the app this class sent to the cluster back to the centre display. */
    fun bringBack(): Boolean {
        val packageName = _onCluster.value ?: return false
        lastBringBack = SystemClock.elapsedRealtime()
        delayedLaunch?.let(handler::removeCallbacks)
        delayedLaunch = null
        val launch = launchIntentFor(packageName)
        return try {
            signals?.toCenter()
            // its map window on the cluster closes (the patched Waze); its own one is on the centre display
            if (packageName in DUAL_WINDOW_APPS) context.sendBroadcast(Intent(ACTION_CLOSE_CLUSTER_WINDOW).setPackage(packageName))
            if (launch != null) context.startActivity(launch.setFlags(LAUNCH_FLAGS), fullscreenOn(Display.DEFAULT_DISPLAY))
            _onCluster.value = null
            true
        } catch (e: RuntimeException) {
            false
        }
    }

    /**
     * Starts the patched Waze's map window, ClusterMainActivity, on the cluster [display]: a class of its own, opened as
     * a document task, so it never lands on Waze's own task (which a launcher may have started from either of its
     * activities) and a repeat start brings the same window forward. False when this Waze has no such activity (built
     * before it): the caller then moves Waze's own window and opens a second one on the centre display.
     */
    private fun startClusterWindow(packageName: String, display: Int): Boolean = try {
        val intent = Intent().setClassName(packageName, CLUSTER_ACTIVITY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
        context.startActivity(intent, fullscreenOn(display))
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    /** Whether [packageName] has a window on the cluster [display] and one on the centre display; false when unknown. */
    private fun onBothScreens(packageName: String, display: Int): Boolean {
        val relay = TapRelayService.instance ?: return false
        return relay.hasWindowOf(packageName, display) == true && relay.hasWindowOf(packageName, Display.DEFAULT_DISPLAY) == true
    }

    /** [packageName]'s window left the cluster without a bring-back (the app closed): the cluster's view goes back. */
    fun clusterWindowGone(packageName: String) {
        if (_onCluster.value != packageName) return
        runCatching { signals?.toCenter() }
        _onCluster.value = null
    }

    /** Full screen on [displayId], with any freeform or split-window placement cleared. */
    private fun fullscreenOn(displayId: Int): Bundle {
        val options = ActivityOptions.makeBasic().apply {
            launchDisplayId = displayId
            setLaunchBounds(null)
        }
        return (options.toBundle() ?: Bundle()).apply {
            putInt("android:windowingMode", WINDOWING_MODE_FULLSCREEN)
            putInt("android.activity.windowingMode", WINDOWING_MODE_FULLSCREEN)
            remove("android:launchBounds")
            remove("android.activity.launchBounds")
            putInt("android:freeformWindowSize", 0)
            putInt("android:multiWindowMode", 0)
            putBoolean("android:overrideTransition", false)
        }
    }

    /** The app's launcher activity, looked up directly when the package manager offers no launch intent. */
    private fun launchIntentFor(packageName: String): Intent? {
        val packages = context.packageManager
        packages.getLaunchIntentForPackage(packageName)?.let { return it }
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
        val resolved = packages.resolveActivity(query, 0) ?: return null
        return Intent(query).setClassName(packageName, resolved.activityInfo.name)
    }

    private companion object {
        const val CLUSTER_DISPLAY_ID = 2
        const val CLUSTER_WIDTH = 1920
        const val CLUSTER_HEIGHT = 720
        const val WINDOWING_MODE_FULLSCREEN = 1
        const val LAUNCH_FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        const val PROJECTION_DELAY_MS = 650L
        val PHONE_PROJECTIONS = setOf("com.desaysv.vehicle.carplayapp", "com.google.android.projection.sink")

        /** Apps that run a second window on the centre display while one is on the cluster: the patched Waze, whose
         *  cluster layout is decided per window (stock Waze would move its cluster car marker). */
        val DUAL_WINDOW_APPS = mapOf("com.carlosrpg.waze" to "com.waze.MainActivity")
        const val DUAL_WINDOW_FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
            Intent.FLAG_ACTIVITY_NEW_DOCUMENT
        const val DUAL_WINDOW_DELAY_MS = 800L
        /** The patched Waze's map window for the cluster (its tools/cluster_activity.py). */
        const val CLUSTER_ACTIVITY = "com.carlosrpg.wazenotify.ClusterMainActivity"
        /** The patched Waze closes its cluster window on this broadcast (its ClusterLayout). */
        const val ACTION_CLOSE_CLUSTER_WINDOW = "com.carlosrpg.wazenotify.CLOSE_CLUSTER_WINDOW"
    }
}
