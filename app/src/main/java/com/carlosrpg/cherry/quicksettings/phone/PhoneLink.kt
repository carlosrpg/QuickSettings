package com.carlosrpg.cherry.quicksettings.phone

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import com.carlosrpg.cherry.quicksettings.BuildConfig
import com.carlosrpg.cherry.quicksettings.app
import com.carlosrpg.cherry.quicksettings.media.VolumeChannel
import com.carlosrpg.cherry.quicksettings.nav.NavStore
import com.carlosrpg.cherry.quicksettings.trip.thumb
import com.carlosrpg.cherry.quicksettings.ui.DrawerActions
import com.carlosrpg.cherry.quicksettings.util.AppInfo
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import org.json.JSONObject

/**
 * Phone control on the car's Wi-Fi: the [PhoneServer] with the drawer's state and actions behind
 * it. Lives in the overlay service, next to the drawer it mirrors; runs while the setting is on.
 */
class PhoneLink(private val context: Context, drawer: DrawerActions, onWatch: () -> Unit) {
    private val app = context.app
    private val images = ImageCache()

    private val commands = PhoneCommands(app.car, object : PhoneActions {
        override fun playPause() = app.media.playPause()
        override fun next() { app.media.next() }
        override fun previous() { app.media.previous() }
        override fun recentPackages() = app.media.state.value.recent.map { it.packageName }
        override fun playRecent(pkg: String) = app.media.playApp(pkg)
        override fun mediaSearch(query: String) = app.media.playFromSearch(query)
        override fun setVolume(channel: VolumeChannel, value: Int) = app.media.moveLevel(channel, value)
        override fun toggleMute() = app.media.toggleMute()
        override fun navSearch(query: String) = NavStore.searchDestination(context, query)
        override fun toggleNavOnCluster() = drawer.toggleNavOnCluster()
        override fun bringToFront(nav: Boolean) = if (nav) NavStore.openApp(context) else app.media.openApp()
    })

    /** The drawer's state and commands; the voice assistant uses them too. */
    val backend = object : PhoneBackend {
        override fun state(): JSONObject {
            val media = app.media.state.value
            val positionAtMs = if (media.positionAt > 0) System.currentTimeMillis() - (SystemClock.elapsedRealtime() - media.positionAt) else 0
            return phoneStateJson(
                PhoneSnapshot(
                    connected = app.car.isConnected(),
                    car = app.car.state.value,
                    applyingDriver = app.car.cabinTempTarget.value,
                    applyingPassenger = app.car.passengerTempTarget.value,
                    applyingFan = app.car.fanTarget.value,
                    config = app.settings.config.value,
                    media = media,
                    positionAtMs = positionAtMs,
                    volumes = VolumeChannel.entries.associateWith { app.media.level(it) },
                    nav = NavStore.state.value,
                    navAppLabel = NavStore.navPackage(context)?.let { AppInfo.label(context, it) },
                    navOnCluster = app.cluster.onCluster.value != null,
                    weather = app.weather.state.value,
                    liveTrip = app.trips.live.value,
                    tripsVersion = tripsVersion(app.trips.store.trips.value),
                ),
                images,
            )
        }

        override suspend fun command(action: String, args: JSONObject, remote: Boolean) = commands.run(action, args, remote)

        override fun image(key: String) = images.png(key)

        override fun trips() = phoneTripsJson(
            app.trips.store.trips.value, app.trips.store.settings.value,
            runCatching { java.util.Currency.getInstance(java.util.Locale.getDefault()).currencyCode }.getOrNull(),
        )

        override fun tripsCsv() = phoneTripsCsv(app.trips.store.trips.value)

        override fun openTrip() = app.trips.live.value?.let { live ->
            live.snapshot?.let { phoneTripJson(it.thumb(), app.trips.store.settings.value).put("parked", live.parked) }
        }
    }

    val api = PhoneApi(
        registry = app.phones,
        backend = backend,
        asset = { name -> runCatching { context.assets.open(name).use { it.readBytes() } }.getOrNull() },
        commandContext = Dispatchers.Main.immediate,
        onWatch = onWatch,
        remoteAssist = { app.settings.config.value.remoteAssist },
    )

    private var server: PhoneServer? = null
    private var relay: RelayClient? = null
    private var relayWatch: kotlinx.coroutines.Job? = null
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val networkBack = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { relay?.wake() }
    }

    private var relayConfig: String? = null

    /** Server on or off; the relay runs with it whenever the build carries one. */
    fun setEnabled(on: Boolean) {
        if (on && server == null) {
            server = PhoneServer(PhoneApi.PORT, { api.handle(it) }).takeIf { it.start() }
        } else if (!on) {
            server?.stop()
            server = null
        }
        _running.value = server != null
        val wanted = RELAY_URL.takeIf { on && relayConfigured }
        if (wanted != relayConfig) {
            setRelay(null)
            setRelay(wanted)
        }
    }

    private fun setRelay(url: String?) {
        relayConfig = url
        if (url != null && relay == null) {
            val client = RelayClient(url, app.phones.carSecret, app.phones.carId) { api.handle(it, remote = true) }
            relay = client
            client.start()
            val copy = RelayCopy(app.phones, backend, ::pageFiles, client::push)
            relayWatch = scope.launch {
                launch { client.connected.collect { _relayConnected.value = it } }
                // The relay's copy follows the car: at once when it connects, when a phone is added or removed and
                // when a trip parks or is saved (the head unit may go off right after), and every minute in between.
                launch(Dispatchers.IO) {
                    merge(client.connected, app.phones.phones, app.trips.store.trips, app.trips.live.map { it?.parked }.distinctUntilChanged())
                        .collectLatest {
                            while (client.connected.value) {
                                copy.sync(client.sessions)
                                delay(COPY_MS)
                            }
                        }
                }
            }
            runCatching { connectivity?.registerDefaultNetworkCallback(networkBack) }
        } else if (url == null && relay != null) {
            relay?.stop()
            relay = null
            relayWatch?.cancel()
            _relayConnected.value = false
            runCatching { connectivity?.unregisterNetworkCallback(networkBack) }
        }
    }

    /** The page's files as a phone gets them, by path ("/" is the page itself), for the relay to keep. */
    private fun pageFiles(): Map<String, HttpResponse> = context.assets.list("web").orEmpty()
        .associate { name -> (if (name == "index.html") "/" else "/$name").let { it to api.handle(HttpRequest("GET", it, emptyMap(), emptyMap(), "")) } }
        .filterValues { it.status == 200 }

    companion object {
        private const val COPY_MS = 60_000L

        /** The relay this build dials (CI's RELAY_URL variable, or local.properties); nothing to set on the car. */
        private val RELAY_URL = BuildConfig.RELAY_URL.trim()

        /** This build has a relay: phones can reach the car over the internet. */
        val relayConfigured = RELAY_URL.isNotEmpty()

        /** The page's address over the internet: the relay forwards everything under it to this car. */
        fun relayPage(carId: String) = relayPageUrl(RELAY_URL, carId)

        private val _relayConnected = MutableStateFlow(false)
        /** The car's connection to the relay is up: phones can reach it over the internet. */
        val relayConnected: StateFlow<Boolean> = _relayConnected.asStateFlow()

        private val _running = MutableStateFlow(false)
        /** The server has its port open; the settings screen shows the address only then. */
        val running: StateFlow<Boolean> = _running.asStateFlow()

        /**
         * The car's addresses on local networks (its Wi-Fi as a client, or its own hotspot),
         * Wi-Fi interfaces first.
         */
        fun lanAddresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("ap") || it.name.startsWith("swlan")) 0 else 1 }
                .flatMap { nic -> nic.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress } }
                .map { it.hostAddress.orEmpty() }
                .distinct()
        }.getOrDefault(emptyList())
    }
}

/** [relayUrl] (https or wss, as the car dials it) as the https address a phone's browser opens. */
internal fun relayPageUrl(relayUrl: String, carId: String) =
    relayUrl.replaceFirst(Regex("^ws"), "http").trimEnd('/') + "/c/$carId/"
