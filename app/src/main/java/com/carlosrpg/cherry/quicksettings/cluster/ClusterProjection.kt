package com.carlosrpg.cherry.quicksettings.cluster

import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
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

    /**
     * The cluster shows its navigation view because this app asked. Asked again, the cluster leaves that view, so
     * [showView] asks only when it is not there; the car does not tell which view is on.
     */
    private var viewShown = false
    /** Nothing asked of the cluster yet since this app started. */
    private var fresh = true

    private fun showView(packageName: String?, display: Int?) {
        // After a restart of this app (an update) the app it sent before is still there, and so is the view.
        if (fresh && packageName != null && display != null && TapRelayService.instance?.hasWindowOf(packageName, display) == true) viewShown = true
        fresh = false
        if (viewShown) {
            Log.i(TAG, "the cluster's view stays as it is")
            return
        }
        viewShown = signals?.toCluster() == true
        Log.i(TAG, "the cluster was asked for its navigation view: sent=$viewShown")
    }

    private fun giveViewBack() {
        val sent = signals?.toCenter()
        viewShown = false
        fresh = false
        Log.i(TAG, "the cluster's own view asked back: sent=$sent")
    }

    /** Apps [sendToCluster] keeps on both screens (a second window stays on the centre display), each with the
     *  class of its main (map) activity. Google Maps counts only as the patched build, which has a cluster window. */
    val dualWindowApps: Map<String, String>
        get() = DUAL_WINDOW_APPS.filter { (pkg, app) -> app.secondCentreWindow || hasActivity(pkg, app.clusterActivity) }
            .mapValues { it.value.mainActivity }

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

    /** Sends [packageName] to the cluster, in place of the app there if any. False when there is no cluster display or no such app. */
    fun sendToCluster(packageName: String): Boolean {
        val display = clusterDisplayId() ?: return false
        val launch = launchIntentFor(packageName)?.setFlags(LAUNCH_FLAGS) ?: return false
        delayedLaunch?.let(handler::removeCallbacks)
        delayedLaunch = null
        val dual = DUAL_WINDOW_APPS[packageName]
        return try {
            showView(packageName, display)
            if (packageName in PHONE_PROJECTIONS) {
                // CarPlay and Android Auto hold the centre screen: home first, then the move once it has let go.
                context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                delayedLaunch = Runnable {
                    delayedLaunch = null
                    runCatching { context.startActivity(launch, fullscreenOn(display)) }
                }.also { handler.postDelayed(it, PROJECTION_DELAY_MS) }
            } else if (dual != null && startClusterWindow(packageName, dual.clusterActivity, display)) {
                // its own window stays on the centre display; the map window opened (or came forward) on the cluster
            } else if (dual?.secondCentreWindow == true && onBothScreens(packageName, display)) {
                // Already split: starting it again would rebuild its centre window (Waze closing and reopening).
            } else {
                context.startActivity(launch, fullscreenOn(display))
                if (dual?.secondCentreWindow == true) {
                    // A second window of the same app stays on the centre display (search, reports) while the map
                    // stays on the cluster; it opens once the move above has settled.
                    val centre = launchIntentFor(packageName)?.setFlags(DUAL_WINDOW_FLAGS)
                    if (centre != null) delayedLaunch = Runnable {
                        delayedLaunch = null
                        runCatching { context.startActivity(centre, fullscreenOn(Display.DEFAULT_DISPLAY)) }
                    }.also { handler.postDelayed(it, DUAL_WINDOW_DELAY_MS) }
                }
            }
            // The app it takes the place of: a map window of its own closes, any other app stays behind this one.
            _onCluster.value?.takeIf { it != packageName }?.let(::closeClusterWindow)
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
            giveViewBack()
            closeClusterWindow(packageName)
            if (launch != null) context.startActivity(launch.setFlags(LAUNCH_FLAGS), fullscreenOn(Display.DEFAULT_DISPLAY))
            _onCluster.value = null
            true
        } catch (e: RuntimeException) {
            false
        }
    }

    /** A patched app's map window on the cluster closes; its own one is on the centre display. Nothing for other apps. */
    private fun closeClusterWindow(packageName: String) {
        DUAL_WINDOW_APPS[packageName]?.let { context.sendBroadcast(Intent(it.closeAction).setPackage(packageName)) }
    }

    /**
     * Starts a patched app's map window ([activity]) on the cluster [display]: a class of its own, opened as a
     * document task, so it never lands on the app's own task (which a launcher may have started from any of its
     * activities) and a repeat start brings the same window forward. False when the installed app has no such
     * activity (a Waze built before it, an unpatched Google Maps): the caller then moves the app's own window.
     */
    private fun startClusterWindow(packageName: String, activity: String, display: Int): Boolean = try {
        val intent = Intent().setClassName(packageName, activity)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
        context.startActivity(intent, fullscreenOn(display))
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    private fun hasActivity(packageName: String, activity: String): Boolean =
        runCatching { context.packageManager.getActivityInfo(ComponentName(packageName, activity), 0) }.isSuccess

    /** Whether [packageName] has a window on the cluster [display] and one on the centre display; false when unknown. */
    private fun onBothScreens(packageName: String, display: Int): Boolean {
        val relay = TapRelayService.instance ?: return false
        return relay.hasWindowOf(packageName, display) == true && relay.hasWindowOf(packageName, Display.DEFAULT_DISPLAY) == true
    }

    /**
     * Switches the cluster to its navigation view, where the widgets show, while they are being placed, and back.
     * Nothing is sent while an app this class put there holds that view, nor back while a navigation app still has a window there.
     */
    fun preview(on: Boolean) {
        if (_onCluster.value != null) return
        val display = clusterDisplayId()
        if (!on && display != null && dualWindowApps.keys.any { TapRelayService.instance?.hasWindowOf(it, display) == true }) return
        runCatching { if (on) showView(null, null) else giveViewBack() }
    }

    /** [packageName]'s window left the cluster without a bring-back (the app closed): the cluster's view goes back. */
    fun clusterWindowGone(packageName: String) {
        if (_onCluster.value != packageName) return
        runCatching { giveViewBack() }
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
        const val TAG = "QsClusterSync"
        const val CLUSTER_DISPLAY_ID = 2
        const val CLUSTER_WIDTH = 1920
        const val CLUSTER_HEIGHT = 720
        const val WINDOWING_MODE_FULLSCREEN = 1
        const val LAUNCH_FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        const val PROJECTION_DELAY_MS = 650L
        val PHONE_PROJECTIONS = setOf("com.desaysv.vehicle.carplayapp", "com.google.android.projection.sink")

        /** Apps that keep a window on the centre display while their map shows on the cluster: the patched Waze and
         *  the patched Google Maps, whose cluster layout is decided per window. */
        val DUAL_WINDOW_APPS = mapOf(
            "com.carlosrpg.waze" to DualWindowApp(
                mainActivity = "com.waze.MainActivity",
                clusterActivity = "com.carlosrpg.wazenotify.ClusterMainActivity",
                closeAction = "com.carlosrpg.wazenotify.CLOSE_CLUSTER_WINDOW",
                secondCentreWindow = true,
            ),
            // The patched build keeps Google Maps' own id; the unpatched app has no cluster window and is only moved.
            "com.google.android.apps.maps" to DualWindowApp(
                mainActivity = "com.google.android.maps.MapsActivity",
                clusterActivity = "com.carlosrpg.mapscluster.ClusterMapsActivity",
                closeAction = "com.carlosrpg.mapscluster.CLOSE_CLUSTER_WINDOW",
                secondCentreWindow = false,
            ),
        )
        const val DUAL_WINDOW_FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
            Intent.FLAG_ACTIVITY_NEW_DOCUMENT
        const val DUAL_WINDOW_DELAY_MS = 800L
    }
}

/** What a "project to the cluster" button does. */
internal sealed interface ClusterMove {
    data class Send(val packageName: String) : ClusterMove
    data object BringBack : ClusterMove
    data object Nothing : ClusterMove
}

/**
 * [front] is the app on the centre display and [shown] the one on the cluster. Another app in front takes the place of
 * the one shown; the same app, or none that can be shown there, brings that one back.
 */
internal fun clusterMove(front: String?, shown: String?, self: String): ClusterMove {
    val app = front?.takeIf { it != self && it !in NEVER_ON_CLUSTER && it != shown }
    return when {
        app != null -> ClusterMove.Send(app)
        shown != null -> ClusterMove.BringBack
        else -> ClusterMove.Nothing
    }
}

private val NEVER_ON_CLUSTER = setOf("com.android.systemui", "com.desaysv.launcher", "com.android.settings", "com.desaysv.setting")

/**
 * An app with a window on each screen. [mainActivity] shows its map on the centre display; the patched app declares
 * [clusterActivity], its map window for the cluster (its tools/cluster_activity.py), and closes that window on the
 * [closeAction] broadcast (its ClusterLayout). [secondCentreWindow]: a build without [clusterActivity] is moved to
 * the cluster and gets a second window of [mainActivity] on the centre display (Waze); otherwise it is only moved.
 */
data class DualWindowApp(
    val mainActivity: String,
    val clusterActivity: String,
    val closeAction: String,
    val secondCentreWindow: Boolean,
)
