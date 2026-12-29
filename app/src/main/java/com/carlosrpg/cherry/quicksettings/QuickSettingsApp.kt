package com.carlosrpg.cherry.quicksettings

import android.os.Looper
import android.os.Handler
import android.os.HandlerThread
import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import app.jconfig.carbus.carinfo.CarBus
import app.jconfig.carbus.carinfo.CarInfoProxy
import app.jconfig.carbus.cluster.ClusterMedia
import app.jconfig.carbus.cluster.ClusterNavigation
import app.jconfig.carbus.media.CarMedia
import app.jconfig.carbus.media.VdbusCarMedia
import app.jconfig.carbus.mock.MockCarMedia
import com.carlosrpg.cherry.quicksettings.automation.AutomationStore
import com.carlosrpg.cherry.quicksettings.car.CarRepository
import com.carlosrpg.cherry.quicksettings.cluster.ClusterProjection
import com.carlosrpg.cherry.quicksettings.cluster.ClusterWidgetStore
import com.carlosrpg.cherry.quicksettings.car.seededMockBus
import com.carlosrpg.cherry.quicksettings.media.CarClusterMediaSink
import com.carlosrpg.cherry.quicksettings.media.ClusterMediaSync
import com.carlosrpg.cherry.quicksettings.media.LogClusterMediaSink
import com.carlosrpg.cherry.quicksettings.media.MediaRepository
import com.carlosrpg.cherry.quicksettings.overlay.OverlayService
import com.carlosrpg.cherry.quicksettings.phone.PhoneRegistry
import com.carlosrpg.cherry.quicksettings.settings.AppUpdater
import com.carlosrpg.cherry.quicksettings.settings.SettingsStore
import com.carlosrpg.cherry.quicksettings.trip.TripRecorder
import com.carlosrpg.cherry.quicksettings.trip.TripStore
import com.carlosrpg.cherry.quicksettings.weather.WeatherRepository
import app.jconfig.carbus.wheel.WheelButtons
import com.carlosrpg.cherry.quicksettings.wheel.WheelButtonsController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Process-wide singletons shared by the overlay service and the settings screen. */
class QuickSettingsApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /**
     * One background thread for the system reads that used to run on the main thread (media
     * sessions, audio levels, usage stats, the window list). The main thread only draws and
     * takes touches. A looper thread, so system callbacks (media controllers) can land here too.
     */
    val worker = Handler(HandlerThread("qs-worker").apply { start() }.looper)
    val workerDispatcher = worker.asCoroutineDispatcher("qs-worker")
    lateinit var car: CarRepository private set
    lateinit var media: MediaRepository private set
    lateinit var settings: SettingsStore private set
    lateinit var cluster: ClusterProjection private set
    /** Steering-wheel star and voice button customization. */
    lateinit var wheel: WheelButtonsController private set
    /** The widgets drawn over the instrument cluster, and where. */
    val clusterWidgets by lazy { ClusterWidgetStore(this) }
    /** Writes an app's track to the instrument cluster when the setting is on; logs it off the car. */
    lateinit var clusterMedia: ClusterMediaSync private set
    val weather by lazy { WeatherRepository(this, scope) }
    /** Records trips from the car and GPS, drawer out or not. */
    lateinit var trips: TripRecorder private set
    /** The voice assistant's settings and memories. */
    val agent by lazy { com.carlosrpg.cherry.quicksettings.agent.AgentStore(this) }
    private val _online = MutableStateFlow(false)
    /** The car has a working internet connection (the default network is validated). */
    val online: StateFlow<Boolean> = _online.asStateFlow()
    /** The phones allowed to control the car, and the pairing in progress. */
    val phones by lazy {
        val prefs = getSharedPreferences("phones", MODE_PRIVATE)
        PhoneRegistry(load = { prefs.getString("registry", null) }, save = { prefs.edit().putString("registry", it).apply() })
    }

    /**
     * Asks the car's climate app to hide its panel now, as the car's own settings app does; the
     * close request on HVAC item 9 that follows keeps it from coming back. Best effort: the
     * service may refuse a third-party app.
     */
    private fun hideClimatePanel() {
        try {
            startService(
                android.content.Intent().setClassName("com.desaysv.svhvac", "com.desaysv.svhvac.service.HvacService")
                    .putExtra("type", "com.desaysv.svhvac.CLOSE_PANEL")
            )
        } catch (e: Exception) {
            // Not exported to us, or the app is missing (emulator).
        }
    }

    private fun watchNetwork() {
        val watch = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                _online.value = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
            override fun onLost(network: Network) { _online.value = false }
        }
        runCatching { getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(watch) }
            .onFailure { Log.w("QuickSettingsApp", "cannot watch the network", it) }
    }

    override fun onCreate() {
        super.onCreate()
        watchNetwork()
        val bus: CarBus = if (BuildConfig.USE_MOCK) seededMockBus() else CarInfoProxy
        bus.init(this) // must run on the main thread or the proxy never connects
        car = CarRepository(bus, scope, hideClimatePanel = ::hideClimatePanel)
        trips = TripRecorder(this, car, TripStore(this), scope, demo = BuildConfig.USE_MOCK).also { it.start() }
        // The head unit's own sources (Bluetooth, CarPlay, Android Auto, ...) never publish an
        // Android media session; they come from the vendor media service.
        val carMedia: CarMedia = if (BuildConfig.USE_MOCK) MockCarMedia() else VdbusCarMedia.create(this)
        carMedia.bind()
        media = MediaRepository(this, worker, carMedia)
        settings = SettingsStore(this)
        // The car-side signals for showing an app on the instrument cluster; none off the car.
        val clusterSignals = if (BuildConfig.USE_MOCK) null else ClusterNavigation.create(this).also { it.bind() }
        cluster = ClusterProjection(this, clusterSignals)
        wheel = WheelButtonsController(
            this, settings, car, media, cluster, scope, workerDispatcher,
            if (BuildConfig.USE_MOCK) null else WheelButtons.create(this),
        )
        wheel.start()
        val clusterSink = if (BuildConfig.USE_MOCK) LogClusterMediaSink() else CarClusterMediaSink(ClusterMedia.create(this).also { it.bind() })
        clusterMedia = ClusterMediaSync(clusterSink)
        // Always on: whatever brought the process up (boot, the system re-binding the
        // notification listener after the process was killed, an app update) also brings the
        // drawer back. No-op until the overlay permission is granted.
        OverlayService.start(this)
        // Updates of every app: at each start of the car, once its internet is up, and every two minutes. The car may
        // only have slept, and the wait stands still meanwhile: the ignition is what tells the start then.
        scope.launch {
            AppUpdater.keepChecking(combine(online, trips.ignition, ::Pair), UPDATE_CHECK_MS) { AppUpdater.refresh(this@QuickSettingsApp) }
        }
        // A force-stop takes the app's accessibility services (automation, tap pass-through) off
        // the list. Give the system time to bind them as usual (boot, an ordinary start) before
        // forcing a rebind, which would otherwise cut off a service that was just connecting and
        // its after-boot tasks.
        Handler(Looper.getMainLooper()).postDelayed({ AutomationStore.enableService(this) }, SERVICE_BIND_GRACE_MS)
    }
}

val android.content.Context.app: QuickSettingsApp
    get() = applicationContext as QuickSettingsApp

/** How long the system gets to bind the automation service itself after the app starts. */
private const val SERVICE_BIND_GRACE_MS = 5_000L

private const val UPDATE_CHECK_MS = 2 * 60_000L
