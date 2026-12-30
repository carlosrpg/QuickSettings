package com.carlosrpg.cherry.quicksettings.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import com.carlosrpg.cherry.quicksettings.automation.EngModeService
import com.carlosrpg.cherry.quicksettings.cluster.ClusterWidget
import com.carlosrpg.cherry.quicksettings.automation.AutomationStore
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.carlosrpg.cherry.quicksettings.BuildConfig
import com.carlosrpg.cherry.quicksettings.R
import com.carlosrpg.cherry.quicksettings.app
import com.carlosrpg.cherry.quicksettings.messages.WhatsApp
import com.carlosrpg.cherry.quicksettings.nav.DebugLog
import com.carlosrpg.cherry.quicksettings.nav.NavStore
import com.carlosrpg.cherry.quicksettings.nav.QsNotificationListener
import com.carlosrpg.cherry.quicksettings.overlay.OverlayService
import com.carlosrpg.cherry.quicksettings.overlay.TapRelayService
import com.carlosrpg.cherry.quicksettings.phone.PhoneApi
import com.carlosrpg.cherry.quicksettings.phone.PhoneLink
import com.carlosrpg.cherry.quicksettings.phone.QrImage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import java.text.DateFormat
import java.util.Date
import com.carlosrpg.cherry.quicksettings.ui.ArtPlaceholder
import com.carlosrpg.cherry.quicksettings.ui.CardLabel
import com.carlosrpg.cherry.quicksettings.ui.ExperimentalTag
import com.carlosrpg.cherry.quicksettings.ui.GlassButton
import com.carlosrpg.cherry.quicksettings.ui.Icons
import com.carlosrpg.cherry.quicksettings.ui.Ltr
import com.carlosrpg.cherry.quicksettings.ui.driverOnRight
import com.carlosrpg.cherry.quicksettings.ui.swipeToClose
import com.carlosrpg.cherry.quicksettings.ui.Qs
import com.carlosrpg.cherry.quicksettings.ui.QsIcon
import com.carlosrpg.cherry.quicksettings.ui.QsSlider
import com.carlosrpg.cherry.quicksettings.ui.QsText
import com.carlosrpg.cherry.quicksettings.ui.Segmented
import com.carlosrpg.cherry.quicksettings.ui.TripSettingsRows
import com.carlosrpg.cherry.quicksettings.util.AppInfo
import com.carlosrpg.cherry.quicksettings.wheel.CarVoiceEngine
import com.carlosrpg.cherry.quicksettings.wheel.WheelGesture
import android.content.pm.PackageInstaller
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class SettingsActivity : ComponentActivity() {
    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            Ltr {
                // Read at arm's length in the car: every text on this screen (dialogs included) a quarter larger.
                val density = LocalDensity.current
                val textStyle = LocalTextStyle.current
                // Without a theme the dialogs come out light, and this screen's near-white text cannot be seen on them.
                MaterialTheme(darkColorScheme(primary = Qs.Route, surfaceContainerHigh = Color(0xFF1A2431), onSurface = Qs.Text, onSurfaceVariant = Qs.TextSoft)) {
                    CompositionLocalProvider(
                        LocalDensity provides Density(density.density, density.fontScale * SETTINGS_FONT_SCALE),
                        LocalTextStyle provides textStyle,
                    ) { SettingsScreen() }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        OverlayService.start(this)
        // Debug builds: `am start -n <this activity> --es ask "..."` sends the assistant a typed request.
        // Debug builds: `--ez mic true` records four seconds and logs the loudest sample, to check the microphone works at all.
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("mic", false) == true) {
            intent.removeExtra("mic")
            Thread {
                val rate = 16_000
                val size = android.media.AudioRecord.getMinBufferSize(rate, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
                @android.annotation.SuppressLint("MissingPermission")
                val record = android.media.AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, size * 2)
                val buffer = ShortArray(size)
                var peak = 0
                var nonZero = 0
                record.startRecording()
                val until = System.currentTimeMillis() + 4_000
                while (System.currentTimeMillis() < until) {
                    val n = record.read(buffer, 0, buffer.size)
                    for (i in 0 until n) { val v = kotlin.math.abs(buffer[i].toInt()); if (v > peak) peak = v; if (v != 0) nonZero++ }
                }
                record.release()
                android.util.Log.i("QsAgent", "mic check: state=${record.state} peak=$peak of 32767, non-zero samples=$nonZero")
            }.start()
        }
        // Debug builds: `--es wake on|off` switches the wake phrase.
        if (BuildConfig.DEBUG) intent?.getStringExtra("wake")?.let { w -> intent.removeExtra("wake"); app.agent.update { it.copy(wake = w == "on") } }
        // Debug builds: `--es wav <name>` plays files/<name> (16 kHz mono WAV) to the assistant as if the microphone heard it: wake
        // phrase first, then the request in it. `--ez nowake true` skips the phrase. Several names, comma separated, are only logged.
        // `--es phrases "a|b"` listens for those instead of the wake phrases (the cancel phrases, say).
        if (BuildConfig.DEBUG) intent?.getStringExtra("wav")?.let { name ->
            val needsWake = !intent.getBooleanExtra("nowake", false)
            val only = intent.getStringExtra("phrases")?.split('|')
            intent.removeExtra("wav")
            app.scope.launch {
                val wake = com.carlosrpg.cherry.quicksettings.agent.WakeWord
                val files = name.split(',')
                val heard = runCatching {
                    val model = wake.model(this@SettingsActivity)
                    val phrases = only ?: wake.phrases(this@SettingsActivity, model, app.agent.config.value.wakePhrase)
                    files.map { file -> runCatching { wake.hearIn(model, if (needsWake) phrases else null, app.agent.config.value.pauseMs, java.io.File(filesDir, file)) }.getOrNull() }
                }.getOrElse { android.util.Log.w("QsWake", "wav test failed", it); emptyList() }
                android.util.Log.i("QsWake", "wav test: " + files.zip(heard).joinToString { (f, h) -> "$f=" + (h?.let { "${it.audio.size / 16} ms \"${it.text}\" %.2f".format(it.confidence) } ?: "nothing") })
                heard.singleOrNull()?.let { com.carlosrpg.cherry.quicksettings.agent.Assistant.instance?.ask(it) }
            }
        }
        // Debug builds: `--ez models true` logs the models the saved key can use.
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("models", false) == true) {
            intent.removeExtra("models")
            app.scope.launch {
                val gemini = com.carlosrpg.cherry.quicksettings.agent.Gemini
                val result = runCatching { withContext(Dispatchers.IO) { gemini.models(app.agent.apiKey) } }
                android.util.Log.i("QsAgent", "models: ${result.map { "${it.size}: ${it.joinToString()}" }.getOrElse { it.toString() }}")
                // One at a time, to tell a model that is refused on its own from one refused only in a burst.
                result.getOrNull()?.forEach { name ->
                    val ms = withContext(Dispatchers.IO) { gemini.answersIn(app.agent.apiKey, name) }
                    android.util.Log.i("QsAgent", "model $name alone: ${ms?.let { "$it ms" } ?: "refused"}")
                }
            }
        }
        if (BuildConfig.DEBUG) intent?.getStringExtra("ask")?.let { text ->
            intent.removeExtra("ask")
            window.decorView.postDelayed({ com.carlosrpg.cherry.quicksettings.agent.Assistant.instance?.ask(text) }, 1_500)
        }
        // Debug builds: `--ez toggle true` presses the drawer's assistant button (listen, or cancel while busy).
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("toggle", false) == true) {
            intent.removeExtra("toggle")
            com.carlosrpg.cherry.quicksettings.agent.Assistant.instance?.toggle()
        }
    }

    @Composable
    private fun SettingsScreen() {
        val store = app.settings
        val config by store.config.collectAsState()
        var refresh by remember { mutableIntStateOf(0) }
        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner) {
            val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) refresh++ }
            owner.lifecycle.addObserver(observer)
            onDispose { owner.lifecycle.removeObserver(observer) }
        }
        // Grants also arrive over adb while this screen stays open, so re-check on a timer too.
        LaunchedEffect(Unit) {
            var couldDraw = OverlayService.canDraw(this@SettingsActivity)
            var couldAutomate = AutomationStore.canEnableItself(this@SettingsActivity)
            while (true) {
                delay(STATUS_REFRESH_MS)
                app.media.refresh()
                refresh++
                // Start the drawer the moment the overlay grant lands.
                val canDraw = OverlayService.canDraw(this@SettingsActivity)
                if (canDraw && !couldDraw) OverlayService.start(this@SettingsActivity)
                couldDraw = canDraw
                // Same for the automation service, the moment WRITE_SECURE_SETTINGS lands.
                val canAutomate = AutomationStore.canEnableItself(this@SettingsActivity)
                if (canAutomate && !couldAutomate) AutomationStore.enableService(this@SettingsActivity)
                couldAutomate = canAutomate
            }
        }
        val wide = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        // A swipe left closes the screen, as it closes the drawer; a slider keeps its own drag.
        val swipePx = with(LocalDensity.current) { 96.dp.toPx() }
        Column(
            Modifier.fillMaxSize().swipeToClose(-1f, 0f, swipePx, ::finish).background(Color(0xFF0B1018)).verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                GlassButton(Icons.ChevronLeft, stringResource(R.string.back), ::finish)
                QsText(stringResource(R.string.app_name), 26.sp, weight = FontWeight.Bold)
            }
            // Re-checked on every resume and every tick: grants happen in system settings or over adb.
            val cluster by app.clusterWidgets.layout.collectAsState()
            val weather = WidgetType.WEATHER in config.open || WidgetType.WEATHER in config.semi || cluster.placed.any { it.widget == ClusterWidget.WEATHER }
            key(refresh) { Permissions(config.tapToOpen, config.topBar, weather) }
            // Wi-Fi and adb change elsewhere: their state is re-read every tick. Not keyed, so the
            // password field and switches keep their state (and focus) across ticks.
            if (wide) {
                // Landscape: the sections in two columns.
                val gap = Arrangement.spacedBy(24.dp)
                Row(horizontalArrangement = gap) {
                    Column(Modifier.weight(1f), verticalArrangement = gap) {
                        PositionPanel(config)
                        if (config.topBar) TopBarPanel(config)
                        ClusterPanel(config)
                        WheelPanel()
                        ClusterWidgetsPanel()
                        UpdatePanel()
                    }
                    Column(Modifier.weight(1f), verticalArrangement = gap) {
                        WidgetsPanel(config)
                        PhonesPanel(config)
                        AssistantPanel()
                        MessagesPanel(config)
                        TripsPanel()
                        AutomationPanels(refresh)
                        key(refresh) { Status() }
                    }
                }
            } else {
                PositionPanel(config)
                WidgetsPanel(config)
                if (config.topBar) TopBarPanel(config)
                ClusterPanel(config)
                WheelPanel()
                ClusterWidgetsPanel()
                PhonesPanel(config)
                AssistantPanel()
                MessagesPanel(config)
                TripsPanel()
                AutomationPanels(refresh)
                UpdatePanel()
                key(refresh) { Status() }
            }
        }
    }

    /**
     * One button checks every app at once ([AppUpdater.refresh], which also runs by itself every two minutes). Then this
     * app and the car's others ([CarApp]), each with a button when it is missing or at another version than the latest;
     * the install shows Android's own confirm screen.
     */
    @Composable
    private fun UpdatePanel() = Panel(R.string.update_title) {
        val scope = rememberCoroutineScope()
        val latest by AppUpdater.latest.collectAsState()
        var message by remember { mutableStateOf<String?>(null) }
        /** The package being installed (this app or a [CarApp]), or [CHECK]; null when idle. One at a time. */
        var busyFor by remember { mutableStateOf<String?>(null) }
        /** The APK of the install in progress: the refused-install fallback copies it to Download/. */
        var pendingApk by remember { mutableStateOf<java.io.File?>(null) }
        val context = this@SettingsActivity
        val store = context.app.settings
        val config by store.config.collectAsState()
        fun installedApps() = CarApp.entries.associateWith { AppUpdater.installedVersion(context, it.packageName) }
        var installed by remember { mutableStateOf(installedApps()) }
        val failed = stringResource(R.string.update_failed, "%s")
        val waiting = stringResource(R.string.update_waiting)
        // The session's result: Android's confirm screen first, then success or the reason it failed.
        DisposableEffect(Unit) {
            val receiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, intent: Intent) {
                    val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                    if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                        @Suppress("DEPRECATION") // the typed overload is API 33+
                        intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { open(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        message = waiting
                        return
                    }
                    busyFor = null
                    installed = installedApps()
                    scope.launch { AppUpdater.refresh(context) } // the top bar's update mark
                    if (status == PackageInstaller.STATUS_SUCCESS) { message = null; return }
                    val reason = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status"
                    DebugLog.add("update", "install failed: $reason")
                    if (status == PackageInstaller.STATUS_FAILURE_ABORTED) { message = null; return } // the user cancelled
                    val apk = pendingApk ?: return
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) { AppUpdater.saveToDownloads(context, apk) }
                        message = if (saved) getString(R.string.update_saved, reason, apk.name) else failed.format(reason)
                    }
                }
            }
            // Only senders holding our signature permission: the session result, never another app.
            @Suppress("UnspecifiedRegisterReceiverFlag") // the flag is API 33+; the permission protects it
            registerReceiver(receiver, android.content.IntentFilter(AppUpdater.ACTION_RESULT), AppUpdater.RESULT_PERMISSION, null)
            onDispose { unregisterReceiver(receiver) }
        }

        /** Runs [work] off the main thread for [pkg]; a failure shows in [message]. */
        fun run(pkg: String, work: suspend () -> Unit) {
            if (busyFor != null) return
            busyFor = pkg
            message = null
            scope.launch {
                try {
                    work()
                } catch (e: Exception) {
                    DebugLog.add("update", e.toString())
                    message = failed.format(e.message ?: e.javaClass.simpleName)
                    busyFor = null
                }
            }
        }

        val checkLabel = stringResource(if (busyFor == CHECK) R.string.update_checking else R.string.update_check)
        GlassButton(null, checkLabel, {
            run(CHECK) {
                AppUpdater.refresh(context)?.let { message = failed.format(it.message ?: it.javaClass.simpleName) }
                installed = installedApps()
                busyFor = null
            }
        }, label = checkLabel)
        message?.let { Text(it, color = Qs.Warm, fontSize = 13.sp) }

        QsText(stringResource(R.string.status_version, BuildConfig.VERSION_NAME), 14.sp, Qs.TextSoft)
        latest.app?.let { version ->
            if (AppUpdater.isNewer(version, BuildConfig.VERSION_NAME)) {
                val action = if (busyFor == packageName) stringResource(R.string.update_downloading) else stringResource(R.string.update_install, version)
                GlassButton(null, action, {
                    run(packageName) {
                        withContext(Dispatchers.IO) {
                            val apk = AppUpdater.download(context).also { pendingApk = it }
                            AppUpdater.install(context, apk)
                        }
                    }
                }, label = action)
            } else QsText(stringResource(R.string.update_current), 14.sp, Qs.TextSoft)
        }

        CarApp.entries.forEach { app ->
            val version = installed[app]
            val release = latest.others[app]
            QsText(stringResource(app.title), 16.sp, weight = FontWeight.SemiBold)
            QsText(version?.let { stringResource(R.string.car_app_installed, it) } ?: stringResource(R.string.car_app_not_installed), 14.sp, Qs.TextSoft)
            if (version != null && app.asksDpi) ValueSlider(R.string.app_dpi, R.string.app_dpi_hint, config.dpiOf(app).toFloat(), 160f..480f, 20f, { "${it.roundToInt()} dpi" }) { v ->
                val dpi = v.roundToInt()
                store.update { if (app == CarApp.WAZE) it.copy(wazeDpi = dpi) else it.copy(mapsDpi = dpi) }
                // Open, it redraws at once; closed, it asks as it starts.
                sendBroadcast(Intent("com.carlosrpg.UI_DPI").setPackage(app.packageName).putExtra("dpi", dpi))
            }
            if (release == null) return@forEach // not looked up yet: there is nothing to offer
            // Its first install is its own page's: without the permissions given there it does not work.
            if (version == null && app == CarApp.ANDROID_AUTO) return@forEach
            if (release.apkUrl == null && (version == null || AppUpdater.outdated(app, version, release))) {
                QsText(stringResource(R.string.car_app_no_apk, release.version), 14.sp, Qs.TextSoft)
                return@forEach
            }
            val action = when {
                busyFor == app.packageName -> stringResource(R.string.update_downloading)
                version == null -> stringResource(R.string.car_app_install, release.version)
                AppUpdater.outdated(app, version, release) -> stringResource(R.string.update_install, release.version)
                else -> null
            }
            if (action == null) QsText(stringResource(R.string.update_current), 14.sp, Qs.TextSoft)
            else GlassButton(null, action, {
                run(app.packageName) {
                    withContext(Dispatchers.IO) {
                        val apk = AppUpdater.download(context, app, release).also { pendingApk = it }
                        AppUpdater.install(context, apk, app.packageName)
                    }
                }
            }, label = action)
        }
    }

    @Composable
    private fun PositionPanel(config: QsConfig) = Panel(R.string.drawer_position) {
        val store = app.settings
        var position by remember(config.edgePosition) { mutableFloatStateOf(config.edgePosition) }
        // The handle shows when it is switched on, or when the top bar is off (then it is the only
        // way in). Without it, its side, place and tap setting change nothing, so they go away.
        if (handleShown(config)) {
            ScreenPreview(config.side, position)
            QsText(stringResource(R.string.side), 14.sp, Qs.TextSoft, FontWeight.SemiBold)
            Segmented(
                Side.entries, config.side,
                { stringResource(if (it == Side.LEFT) R.string.side_left else R.string.side_right) },
                Qs.Text, { side -> store.update { it.copy(side = side) } },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                QsText(stringResource(R.string.position_on_edge), 14.sp, Qs.TextSoft, FontWeight.SemiBold)
                QsText(stringResource(positionLabel(position)), 14.sp, Qs.Muted)
            }
            val sliderDescription = stringResource(R.string.position_on_edge)
            QsSlider(
                value = position,
                range = 0f..1f,
                description = sliderDescription,
                onChange = { position = it },
                onFinished = { store.update { it.copy(edgePosition = position) } },
            )
            val tapLabel = stringResource(R.string.tap_to_open)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    QsText(tapLabel, 16.sp, weight = FontWeight.SemiBold)
                    Text(stringResource(R.string.tap_to_open_hint), color = Qs.Muted, fontSize = 13.sp)
                }
                Toggle(config.tapToOpen, tapLabel) { store.update { it.copy(tapToOpen = !it.tapToOpen) } }
            }
        }
        val handleLabel = stringResource(R.string.side_handle)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                QsText(handleLabel, 16.sp, weight = FontWeight.SemiBold)
                Text(stringResource(R.string.side_handle_hint), color = Qs.Muted, fontSize = 13.sp)
            }
            Toggle(config.sideHandle, handleLabel) { store.update { it.copy(sideHandle = !it.sideHandle) } }
        }
        val topBarLabel = stringResource(R.string.top_bar)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                QsText(topBarLabel, 16.sp, weight = FontWeight.SemiBold)
                Text(stringResource(R.string.top_bar_hint), color = Qs.Muted, fontSize = 13.sp)
            }
            Toggle(config.topBar, topBarLabel) { store.update { it.copy(topBar = !it.topBar) } }
        }
        val pullLabel = stringResource(R.string.top_pull)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                QsText(pullLabel, 16.sp, weight = FontWeight.SemiBold)
                Text(stringResource(R.string.top_pull_hint), color = Qs.Muted, fontSize = 13.sp)
            }
            // Turning it off turns the two-finger swipe on, so a way to open the drawer is left.
            Toggle(config.topPull, pullLabel) { store.update { it.copy(topPull = !it.topPull, carGesture = it.carGesture || it.topPull) } }
        }
        val gestureLabel = stringResource(R.string.car_gesture)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                QsText(gestureLabel, 16.sp, weight = FontWeight.SemiBold)
                Text(stringResource(R.string.car_gesture_hint), color = Qs.Muted, fontSize = 13.sp)
            }
            Toggle(config.carGesture, gestureLabel) { store.update { it.copy(carGesture = !it.carGesture) } }
        }
        SecondsSlider(R.string.open_idle, R.string.open_idle_hint, R.string.never, config.openIdleSeconds) { s ->
            store.update { it.copy(openIdleSeconds = s) }
        }
        ValueSlider(R.string.open_opacity, R.string.open_opacity_hint, config.openOpacity, 0.5f..1f, 0.05f, { "${(it * 100).roundToInt()}%" }) { v ->
            store.update { it.copy(openOpacity = (v * 20).roundToInt() / 20f) }
        }
    }

    /** A 0 to [MAX_SECONDS] slider in whole seconds; 0 reads as [zero] ("never", "immediately"). */
    @Composable
    private fun SecondsSlider(@StringRes title: Int, @StringRes hint: Int, @StringRes zero: Int, saved: Int, onSave: (Int) -> Unit) {
        var value by remember(saved) { mutableFloatStateOf(saved.toFloat()) }
        val label = stringResource(title)
        val seconds = value.roundToInt()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            QsText(label, 16.sp, weight = FontWeight.SemiBold)
            QsText(if (seconds == 0) stringResource(zero) else stringResource(R.string.seconds, seconds), 14.sp, Qs.Muted)
        }
        Text(stringResource(hint), color = Qs.Muted, fontSize = 13.sp)
        QsSlider(value, 0f..MAX_SECONDS, label, { value = it }, { onSave(value.roundToInt()) }, step = 1f)
    }

    /** A titled slider that saves when the finger lifts, or with [live] at every step; [format] shows the value beside the title. */
    @Composable
    private fun ValueSlider(
        @StringRes title: Int,
        @StringRes hint: Int,
        saved: Float,
        range: ClosedFloatingPointRange<Float>,
        step: Float,
        format: @Composable (Float) -> String,
        live: Boolean = false,
        onSave: (Float) -> Unit,
    ) {
        var value by remember(saved) { mutableFloatStateOf(saved) }
        val label = stringResource(title)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            QsText(label, 16.sp, weight = FontWeight.SemiBold)
            QsText(format(value), 14.sp, Qs.Muted)
        }
        Text(stringResource(hint), color = Qs.Muted, fontSize = 13.sp)
        QsSlider(value, range, label, { value = it; if (live) onSave(it) }, { onSave(value) }, step = step)
    }

    /**
     * The top bar over full-screen apps: kept on glass or stepping aside, and the apps where it
     * never shows (Android Auto and CarPlay at first).
     */
    @Composable
    private fun TopBarPanel(config: QsConfig) = Panel(R.string.top_bar_panel) {
        // Saved while dragging: the bar at the top of the screen moves with the slider.
        ValueSlider(R.string.top_bar_margin_left, R.string.top_bar_margin_hint, config.topBarStartDp.toFloat(), 0f..MAX_BAR_MARGIN, 10f, { "${it.roundToInt()} dp" }, live = true) { v ->
            app.settings.update { it.copy(topBarStartDp = v.roundToInt()) }
        }
        ValueSlider(R.string.top_bar_margin_right, R.string.top_bar_margin_hint, config.topBarEndDp.toFloat(), 0f..MAX_BAR_MARGIN, 10f, { "${it.roundToInt()} dp" }, live = true) { v ->
            app.settings.update { it.copy(topBarEndDp = v.roundToInt()) }
        }
        ValueSlider(R.string.top_bar_text_size, R.string.top_bar_text_size_hint, config.topBarTextScale, 1f..1.6f, 0.05f, { "${(it * 100).roundToInt()}%" }, live = true) { v ->
            app.settings.update { it.copy(topBarTextScale = (v * 20).roundToInt() / 20f) }
        }
        SwitchRow(R.string.top_bar_full_screen, R.string.top_bar_full_screen_hint, config.topBarOverFullScreen) {
            app.settings.update { it.copy(topBarOverFullScreen = !it.topBarOverFullScreen) }
        }
        SwitchRow(R.string.hide_voice_avatar, R.string.hide_voice_avatar_hint, config.hideVoiceAvatar) {
            app.settings.update { it.copy(hideVoiceAvatar = !it.hideVoiceAvatar) }
        }
        QsText(stringResource(R.string.top_bar_hidden_apps), 16.sp, weight = FontWeight.SemiBold)
        val names = config.topBarHiddenApps.map { AppInfo.label(this@SettingsActivity, it) ?: it }.sortedBy { it.lowercase() }
        Text(names.ifEmpty { listOf(stringResource(R.string.top_bar_hidden_none)) }.joinToString(", "), color = Qs.Muted, fontSize = 13.sp)
        var picking by remember { mutableStateOf(false) }
        val choose = stringResource(R.string.top_bar_hidden_choose)
        GlassButton(null, choose, { picking = true }, label = choose)
        if (picking) HiddenAppsDialog(config.topBarHiddenApps) { picking = false }
    }

    /** Every app with a launcher entry, plus the chosen ones (Android Auto's receiver has none). */
    @Composable
    private fun HiddenAppsDialog(hidden: Set<String>, onDone: () -> Unit) {
        val apps = remember {
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            (packageManager.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName } + hidden)
                .distinct().filter { it != packageName }
                .map { it to (AppInfo.label(this, it) ?: it) }
                .sortedBy { it.second.lowercase() }
        }
        AlertDialog(
            onDismissRequest = onDone,
            title = { Text(stringResource(R.string.top_bar_hidden_apps)) },
            text = {
                Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                    apps.forEach { (pkg, name) ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                Text(pkg, fontSize = 12.sp, color = Qs.Dim)
                            }
                            Toggle(pkg in hidden, name) {
                                app.settings.update { c ->
                                    c.copy(topBarHiddenApps = if (pkg in c.topBarHiddenApps) c.topBarHiddenApps - pkg else c.topBarHiddenApps + pkg)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onDone) { Text(stringResource(R.string.done)) } },
        )
    }

    /**
     * Wi-Fi and adb, both switched on through the car's engineering menu by [EngModeService].
     * Each shows its live state, a switch for doing it on its own, and a button for now.
     */
    @Composable
    private fun AutomationPanels(refresh: Int) {
        val store = remember { AutomationStore(this) }
        val running = EngModeService.running.collectAsState().value
        val busy = EngModeService.active.collectAsState().value
        // Read here, once per tick ([refresh] changes), so the panels below get fresh values.
        val wifiOn = remember(refresh) { EngModeService.wifiOn(this) }
        val adbOn = remember(refresh) { EngModeService.adbOn(this) }
        var auto by remember { mutableStateOf(store.autoWifi) }
        var startup by remember { mutableStateOf(store.adbOnStartup) }
        var wifiDelay by remember { mutableIntStateOf(store.wifiDelaySeconds) }
        var monitor by remember { mutableStateOf(store.wifiMonitor) }
        Panel(R.string.auto_wifi_title) {
            val on = wifiOn
            StatusRow(R.string.auto_wifi_title, on, stringResource(if (on) R.string.auto_wifi_on else R.string.auto_wifi_off))
            QsText(stringResource(R.string.auto_wifi_why), 13.sp, Qs.Muted)
            SwitchRow(R.string.auto_wifi_auto, R.string.auto_wifi_auto_hint, auto) { auto = !auto; store.autoWifi = auto }
            if (auto) {
                WifiDevicePicker(store, refresh)
                SecondsSlider(R.string.auto_wifi_delay, R.string.auto_wifi_delay_hint, R.string.immediately, wifiDelay) {
                    wifiDelay = it
                    store.wifiDelaySeconds = it
                }
                SwitchRow(R.string.auto_wifi_monitor, R.string.auto_wifi_monitor_hint, monitor) { monitor = !monitor; store.wifiMonitor = monitor }
            }
            GlassButton(
                Icons.Wifi, stringResource(R.string.auto_wifi_now),
                { EngModeService.instance?.runNow(EngModeService.Flow.WIFI) ?: AutomationStore.enableService(this@SettingsActivity) },
                label = stringResource(if (busy == EngModeService.Flow.WIFI) R.string.auto_opening_wifi else R.string.auto_wifi_now),
                tint = if (running) Qs.Text else Qs.Dim,
            )
        }
        Panel(R.string.auto_adb_title) {
            val on = adbOn
            StatusRow(R.string.auto_adb_title, on, stringResource(if (on) R.string.auto_adb_on else R.string.auto_adb_off))
            QsText(stringResource(R.string.auto_adb_why), 13.sp, Qs.Muted)
            SwitchRow(R.string.auto_adb_startup, R.string.auto_adb_startup_hint, startup) { startup = !startup; store.adbOnStartup = startup }
            // Both on: adb is reachable over the head unit's Wi-Fi network.
            if (auto && startup) Text(stringResource(R.string.auto_adb_wifi_warning), color = Qs.Warm, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            QsText(stringResource(R.string.auto_password), 16.sp, weight = FontWeight.SemiBold)
            var password by remember { mutableStateOf(store.password) }
            BasicTextField(
                value = password,
                onValueChange = { password = it; store.password = it },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                textStyle = TextStyle(color = Qs.Text, fontSize = 16.sp),
                cursorBrush = SolidColor(Qs.Route),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Qs.Button)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            )
            Text(stringResource(R.string.auto_password_hint), color = Qs.Muted, fontSize = 13.sp)
            GlassButton(
                Icons.Terminal, stringResource(R.string.auto_adb_now),
                { EngModeService.instance?.runNow(EngModeService.Flow.ADB) ?: AutomationStore.enableService(this@SettingsActivity) },
                label = stringResource(if (busy == EngModeService.Flow.ADB) R.string.auto_enabling_adb else R.string.auto_adb_now),
                tint = if (running) Qs.Text else Qs.Dim,
            )
        }
    }

    /**
     * The paired Bluetooth devices, one switch each, at most one on: the chosen device's
     * connection is what opens Wi-Fi. Re-read every tick, so a phone connecting shows up.
     */
    @Composable
    private fun WifiDevicePicker(store: AutomationStore, refresh: Int) {
        val devices = remember(refresh) { EngModeService.pairedDevices() }
        var chosen by remember { mutableStateOf(store.wifiDevice) }
        QsText(stringResource(R.string.auto_wifi_device), 16.sp, weight = FontWeight.SemiBold)
        Text(stringResource(R.string.auto_wifi_device_hint), color = Qs.Muted, fontSize = 13.sp)
        if (devices.isEmpty()) Text(stringResource(R.string.auto_wifi_no_devices), color = Qs.Warm, fontSize = 13.sp)
        else if (devices.none { it.address.equals(chosen, ignoreCase = true) }) {
            Text(stringResource(R.string.auto_wifi_pick_device), color = Qs.Warm, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        devices.forEach { device ->
            val on = device.address.equals(chosen, ignoreCase = true)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    QsText(device.name, 16.sp, weight = FontWeight.SemiBold)
                    if (device.connected) Text(stringResource(R.string.auto_wifi_device_connected), color = Qs.Muted, fontSize = 13.sp)
                }
                Toggle(on, device.name) {
                    chosen = if (on) null else device.address
                    store.wifiDevice = chosen
                }
            }
        }
    }

    /** The message cards, fed by WhatsApp Automotive. */
    @Composable
    private fun MessagesPanel(config: QsConfig) = Panel(R.string.messages_panel) {
        if (!com.carlosrpg.cherry.quicksettings.messages.WhatsApp.installed(this@SettingsActivity)) {
            Text(stringResource(R.string.messages_needs_app), color = Qs.Warm, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        SwitchRow(R.string.messages_cards, R.string.messages_cards_hint, config.messageCards) { app.settings.update { it.copy(messageCards = !it.messageCards) } }
        if (config.messageCards) SwitchRow(R.string.messages_text, R.string.messages_text_hint, config.messageText) { app.settings.update { it.copy(messageText = !it.messageText) } }
        SwitchRow(R.string.messages_muted_groups, R.string.messages_muted_groups_hint, config.messageMutedGroups) { app.settings.update { it.copy(messageMutedGroups = !it.messageMutedGroups) } }
        SwitchRow(R.string.messages_announce, R.string.messages_announce_hint, config.messageAnnounce) { app.settings.update { it.copy(messageAnnounce = !it.messageAnnounce) } }
    }

    /** How trips are recorded and kept, and the prices and capacities their figures use. */
    @Composable
    private fun TripsPanel() = Panel(R.string.trips_title) { TripSettingsRows(app.trips) }

    /**
     * The voice assistant: on or off, the wake phrase, the Gemini key and model, and what it remembers.
     * The key is never shown again once typed: the field only replaces (or, emptied, removes) it.
     */
    @Composable
    private fun AssistantPanel() = Panel(R.string.agent_panel) {
        val store = app.agent
        val agent by store.config.collectAsState()
        SwitchRow(R.string.agent_enable, R.string.agent_enable_hint, agent.enabled) {
            if (!agent.enabled && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                micPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
            store.update { it.copy(enabled = !it.enabled) }
        }
        if (!agent.enabled) return@Panel
        SwitchRow(R.string.agent_overlay, R.string.agent_overlay_hint, agent.overlay) { store.update { it.copy(overlay = !it.overlay) } }
        SwitchRow(R.string.agent_wake, R.string.agent_wake_hint, agent.wake) { store.update { it.copy(wake = !it.wake) } }
        if (agent.wake) {
            QsText(stringResource(R.string.agent_wake_custom), 16.sp, weight = FontWeight.SemiBold)
            var phrase by remember { mutableStateOf(agent.wakePhrase) }
            // Empty shows the phrase in use: the language's default.
            AgentField(phrase, password = false, ascii = false, placeholder = stringResource(R.string.agent_wake_phrases).replace("|", ", ")) { phrase = it; store.update { c -> c.copy(wakePhrase = it) } }
            Text(stringResource(R.string.agent_wake_custom_hint), color = Qs.Muted, fontSize = 13.sp)
            val wake by com.carlosrpg.cherry.quicksettings.agent.WakeWord.status.collectAsState()
            when {
                wake.unknownWords.isNotEmpty() -> Text(stringResource(R.string.agent_wake_unknown, wake.unknownWords.joinToString()), color = Qs.Warm, fontSize = 13.sp)
                wake.error != null -> Text(stringResource(R.string.agent_wake_failed, wake.error!!), color = Qs.Warm, fontSize = 13.sp)
                wake.progress != null -> Text(stringResource(R.string.agent_wake_downloading, (wake.progress!! * 100).toInt()), color = Qs.TextSoft, fontSize = 13.sp)
                // Where the sound comes from: the car's own recorder, the microphone itself, or nowhere while another app has it.
                wake.mic == com.carlosrpg.cherry.quicksettings.agent.MicUse.HANDED_OVER -> Text(stringResource(R.string.agent_wake_handed_over), color = Qs.TextSoft, fontSize = 13.sp)
                wake.mic == com.carlosrpg.cherry.quicksettings.agent.MicUse.CAR -> Text(stringResource(R.string.agent_wake_ready_car), color = Qs.Energy, fontSize = 13.sp)
                wake.mic == com.carlosrpg.cherry.quicksettings.agent.MicUse.OWN -> Text(stringResource(R.string.agent_wake_ready_own), color = Qs.Energy, fontSize = 13.sp)
                wake.ready -> Text(stringResource(R.string.agent_wake_ready), color = Qs.Energy, fontSize = 13.sp)
            }
        }
        // How long a silence ends the request: shorter answers sooner, longer forgives a pause for thought.
        ValueSlider(R.string.agent_pause, R.string.agent_pause_hint, agent.pauseMs / 1000f, 0.4f..2f, 0.1f, { stringResource(R.string.agent_pause_value, it) }) { v ->
            store.update { it.copy(pauseMs = (v * 10).roundToInt() * 100) }
        }
        QsText(stringResource(R.string.agent_speaker), 16.sp, weight = FontWeight.SemiBold)
        Text(stringResource(R.string.agent_speaker_hint), color = Qs.Muted, fontSize = 13.sp)
        com.carlosrpg.cherry.quicksettings.agent.Gemini.VOICES.zip(
            listOf(R.string.agent_speaker_bright, R.string.agent_speaker_warm, R.string.agent_speaker_smooth, R.string.agent_speaker_calm, R.string.agent_speaker_clear, R.string.agent_speaker_lively)
        ).chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (speaker, name) ->
                    val on = speaker == agent.speaker
                    val label = stringResource(name)
                    GlassButton(null, label, {
                        store.update { it.copy(speaker = speaker) }
                        com.carlosrpg.cherry.quicksettings.agent.Assistant.instance?.sampleVoice()
                    }, Modifier.weight(1f), label = label, tint = if (on) Qs.Route else Qs.Text, background = if (on) Qs.Route.copy(alpha = 0.16f) else Qs.Button)
                }
            }
        }
        SwitchRow(R.string.agent_car_voice, R.string.agent_car_voice_hint, agent.carVoiceForMessages) { store.update { it.copy(carVoiceForMessages = !it.carVoiceForMessages) } }
        SwitchRow(R.string.agent_duplex, R.string.agent_duplex_hint, agent.duplex) { store.update { it.copy(duplex = !it.duplex) } }
        QsText(stringResource(R.string.agent_voice), 16.sp, weight = FontWeight.SemiBold)
        Text(stringResource(R.string.agent_voice_hint), color = Qs.Muted, fontSize = 13.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.carlosrpg.cherry.quicksettings.agent.Assistant.VOICE_CHANNELS.zip(listOf(R.string.agent_voice_navigation, R.string.agent_voice_assistant, R.string.agent_voice_media)).forEach { (channel, name) ->
                val on = channel == agent.voice
                val label = stringResource(name)
                GlassButton(null, label, { store.update { it.copy(voice = channel) } }, Modifier.weight(1f), label = label,
                    tint = if (on) Qs.Route else Qs.Text, background = if (on) Qs.Route.copy(alpha = 0.16f) else Qs.Button)
            }
        }
        val screen by TapRelayService.bound.collectAsState()
        if (!screen) Text(stringResource(R.string.agent_needs_screen), color = Qs.Warm, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        var gettingKey by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            QsText(stringResource(R.string.agent_key), 16.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            val get = stringResource(R.string.agent_key_get)
            GlassButton(null, get, { gettingKey = true }, label = get)
        }
        if (gettingKey) KeyPageDialog { gettingKey = false }
        var key by remember { mutableStateOf("") }
        // A saved key is never shown again: dots stand in for it until another is typed.
        AgentField(key, password = true, placeholder = if (agent.hasKey) "\u2022".repeat(24) else null) { key = it; store.apiKey = it }
        Text(stringResource(if (agent.hasKey) R.string.agent_key_set else R.string.agent_key_hint), color = if (agent.hasKey) Qs.Muted else Qs.Warm, fontSize = 13.sp)
        QsText(stringResource(R.string.agent_model), 16.sp, weight = FontWeight.SemiBold)
        // The models that answer right now: opening the list asks Gemini which models the key has, sends each a
        // one-word request, and shows those that replied, fastest first. A busy or over-quota model is left out, so
        // the list is tested afresh on every opening. The typed field is the way in when nothing can be listed.
        var models by remember { mutableStateOf<List<Pair<String, Long>>?>(null) }
        var tested by remember { mutableStateOf(0 to 0) }
        var modelsError by remember { mutableStateOf<String?>(null) }
        var choosing by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val gemini = com.carlosrpg.cherry.quicksettings.agent.Gemini
        GlassButton(if (choosing) Icons.ChevronUp else Icons.ChevronDown, stringResource(R.string.agent_model), {
            choosing = !choosing
            if (choosing) scope.launch {
                models = null
                modelsError = null
                tested = 0 to 0
                try {
                    val key = withContext(Dispatchers.IO) { store.apiKey }
                    val names = withContext(Dispatchers.IO) { gemini.models(key) }
                    tested = 0 to names.size
                    val answers = names.map { name ->
                        async(Dispatchers.IO) { (name to gemini.answersIn(key, name)).also { tested = tested.first + 1 to names.size } }
                    }.awaitAll()
                    models = answers.mapNotNull { (name, ms) -> ms?.let { name to it } }.sortedBy { it.second }
                    // Kept: a request falls back on these, in this order, when the chosen model is busy.
                    store.update { c -> c.copy(answering = models.orEmpty().map { it.first }) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    modelsError = e.message ?: e.javaClass.simpleName
                }
            }
        }, Modifier.fillMaxWidth(), label = agent.model)
        if (choosing) {
            val list = models
            when {
                modelsError != null -> {
                    Text(stringResource(R.string.agent_models_failed, modelsError!!), color = Qs.Warm, fontSize = 13.sp)
                    var typed by remember { mutableStateOf(agent.model) }
                    AgentField(typed, password = false) { typed = it; store.update { c -> c.copy(model = it) } }
                }
                list == null -> Text(
                    if (tested.second == 0) stringResource(R.string.agent_models_loading) else stringResource(R.string.agent_models_testing, tested.first, tested.second),
                    color = Qs.TextSoft, fontSize = 13.sp,
                )
                list.isEmpty() -> Text(stringResource(R.string.agent_models_none), color = Qs.Warm, fontSize = 13.sp)
                else -> {
                    Text(stringResource(R.string.agent_models_answered, list.size, tested.second), color = Qs.Muted, fontSize = 13.sp)
                    Column(Modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        list.forEach { (name, ms) ->
                            val on = name == agent.model
                            val label = stringResource(R.string.agent_model_time, name, ms / 1000f)
                            GlassButton(null, label, { store.update { c -> c.copy(model = name) }; choosing = false }, Modifier.fillMaxWidth(), label = label,
                                tint = if (on) Qs.Route else Qs.Text, background = if (on) Qs.Route.copy(alpha = 0.16f) else Qs.Button)
                        }
                    }
                }
            }
        }
        QsText(stringResource(R.string.agent_memories), 16.sp, weight = FontWeight.SemiBold)
        if (agent.memories.isEmpty()) Text(stringResource(R.string.agent_memories_none), color = Qs.Muted, fontSize = 13.sp)
        agent.memories.forEach { (name, value) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    QsText(name, 15.sp, weight = FontWeight.SemiBold)
                    Text(AppInfo.label(this@SettingsActivity, value) ?: value, color = Qs.Muted, fontSize = 13.sp)
                }
                GlassButton(Icons.Close, stringResource(R.string.agent_forget, name), { store.remember(name, "") })
            }
        }
    }

    /**
     * Where a Gemini key is made: a QR code for the phone (signing in to Google is easier there), or the page opened
     * in the car's own browser.
     */
    @Composable
    private fun KeyPageDialog(onDone: () -> Unit) {
        var noBrowser by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = onDone,
            title = { Text(stringResource(R.string.agent_key_get_title)) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.agent_key_get_text))
                    QrImage(KEY_PAGE)
                    Text(KEY_PAGE, color = Qs.Muted, fontSize = 13.sp)
                    if (noBrowser) Text(stringResource(R.string.agent_key_no_browser), color = Qs.Warm, fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton({
                    val open = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(KEY_PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    noBrowser = runCatching { startActivity(open) }.isFailure
                    if (!noBrowser) onDone()
                }) { Text(stringResource(R.string.agent_key_open_here)) }
            },
            dismissButton = { TextButton(onDone) { Text(stringResource(R.string.agent_key_close)) } },
        )
    }

    @Composable
    private fun AgentField(value: String, password: Boolean, ascii: Boolean = true, placeholder: String? = null, onChange: (String) -> Unit) = BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else if (ascii) KeyboardType.Ascii else KeyboardType.Text),
        textStyle = TextStyle(color = Qs.Text, fontSize = 16.sp),
        cursorBrush = SolidColor(Qs.Route),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Qs.Button).padding(horizontal = 16.dp, vertical = 14.dp),
        decorationBox = { field ->
            if (value.isEmpty() && placeholder != null) Text(placeholder, color = Qs.Muted, fontSize = 16.sp, maxLines = 1)
            field()
        },
    )

    @Composable
    private fun SwitchRow(@StringRes title: Int, @StringRes hint: Int, on: Boolean, onToggle: () -> Unit) {
        val label = stringResource(title)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                QsText(label, 16.sp, weight = FontWeight.SemiBold)
                Text(stringResource(hint), color = Qs.Muted, fontSize = 13.sp)
            }
            Toggle(on, label, onToggle)
        }
    }

    /** The widgets over the instrument cluster: on or off here, chosen and placed in [ClusterEditorActivity]. */
    /** Steering-wheel button customization: short and long press of the star and of the voice button. */
    @Composable
    private fun WheelPanel() {
        val store = app.settings
        val config by store.config.collectAsState()
        val status by app.wheel.status.collectAsState()
        var pickingAction by remember { mutableStateOf<WheelGesture?>(null) }
        var pickingApp by remember { mutableStateOf<WheelGesture?>(null) }

        fun updateGesture(gesture: WheelGesture, action: WheelAction, pkg: String? = null) = store.update { c ->
            when (gesture) {
                WheelGesture.STAR_SHORT -> c.copy(
                    wheelStarShort = action,
                    wheelStarShortApp = if (action == WheelAction.OPEN_APP) pkg ?: c.wheelStarShortApp else null,
                )
                WheelGesture.STAR_LONG -> c.copy(
                    wheelStarLong = action,
                    wheelStarLongApp = if (action == WheelAction.OPEN_APP) pkg ?: c.wheelStarLongApp else null,
                )
                WheelGesture.VOICE_SHORT -> c.copy(
                    wheelVoiceShort = action,
                    wheelVoiceShortApp = if (action == WheelAction.OPEN_APP) pkg ?: c.wheelVoiceShortApp else null,
                )
                WheelGesture.VOICE_LONG -> c.copy(
                    wheelVoiceLong = action,
                    wheelVoiceLongApp = if (action == WheelAction.OPEN_APP) pkg ?: c.wheelVoiceLongApp else null,
                )
            }
        }

        fun actionOf(gesture: WheelGesture) = when (gesture) {
            WheelGesture.STAR_SHORT -> config.wheelStarShort
            WheelGesture.STAR_LONG -> config.wheelStarLong
            WheelGesture.VOICE_SHORT -> config.wheelVoiceShort
            WheelGesture.VOICE_LONG -> config.wheelVoiceLong
        }

        fun appOf(gesture: WheelGesture) = when (gesture) {
            WheelGesture.STAR_SHORT -> config.wheelStarShortApp
            WheelGesture.STAR_LONG -> config.wheelStarLongApp
            WheelGesture.VOICE_SHORT -> config.wheelVoiceShortApp
            WheelGesture.VOICE_LONG -> config.wheelVoiceLongApp
        }

        Panel(R.string.wheel_panel) {
            Text(stringResource(R.string.wheel_status, status), color = Qs.TextSoft, fontSize = 13.sp)
            val pickStarAgain by app.wheel.pickStarAgain.collectAsState()
            if (pickStarAgain) Text(stringResource(R.string.wheel_star_pick_again), color = Qs.TextSoft, fontSize = 13.sp)
            Text(stringResource(R.string.wheel_hint), color = Qs.Muted, fontSize = 13.sp)
            WheelGesture.entries.forEach { gesture ->
                val action = actionOf(gesture)
                val title = stringResource(gesture.titleRes())
                val appPkg = appOf(gesture)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        QsText(title, 16.sp, weight = FontWeight.SemiBold)
                        val summary = stringResource(action.titleRes()) +
                            if (action == WheelAction.OPEN_APP) " · " + (appPkg?.let { AppInfo.label(this@SettingsActivity, it) ?: it } ?: stringResource(R.string.wheel_app_none)) else ""
                        Text(summary, color = Qs.Muted, fontSize = 13.sp)
                    }
                    val choose = stringResource(R.string.wheel_choose_action)
                    GlassButton(null, choose, { pickingAction = gesture }, label = choose)
                }
            }
            SwitchRow(R.string.car_assistant_off, R.string.car_assistant_off_hint, config.carAssistantOff) {
                store.update { it.copy(carAssistantOff = !it.carAssistantOff) }
            }
            val carVoiceOn by remember { CarVoiceEngine.switchedOn(applicationContext) }.collectAsState(true)
            if (config.carAssistantOff && !carVoiceOn) {
                Text(stringResource(R.string.car_voice_switch_off_hint), color = Qs.Muted, fontSize = 13.sp)
            }
            val reset = stringResource(R.string.wheel_reset)
            GlassButton(null, reset, {
                store.update {
                    it.copy(
                        wheelStarShort = WheelAction.DEFAULT, wheelStarLong = WheelAction.DEFAULT,
                        wheelVoiceShort = WheelAction.DEFAULT, wheelVoiceLong = WheelAction.DEFAULT,
                        wheelStarShortApp = null, wheelStarLongApp = null, wheelVoiceShortApp = null, wheelVoiceLongApp = null,
                        carAssistantOff = false,
                    )
                }
            }, label = reset)
        }

        pickingAction?.let { gesture ->
            AlertDialog(
                onDismissRequest = { pickingAction = null },
                title = { Text(stringResource(R.string.wheel_choose_action_title, stringResource(gesture.titleRes()))) },
                text = {
                    Column(Modifier.heightIn(max = 640.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        WheelAction.entries.forEach { action ->
                            val label = stringResource(action.titleRes())
                            GlassButton(null, label, {
                                if (action == WheelAction.OPEN_APP) {
                                    pickingAction = null
                                    pickingApp = gesture
                                } else {
                                    updateGesture(gesture, action)
                                    pickingAction = null
                                }
                            }, Modifier.fillMaxWidth(), label = label, tint = if (action == actionOf(gesture)) Qs.Route else Qs.Text)
                        }
                    }
                },
                confirmButton = { TextButton({ pickingAction = null }) { Text(stringResource(R.string.wheel_close_dialog)) } },
            )
        }

        pickingApp?.let { gesture ->
            AlertDialog(
                onDismissRequest = { pickingApp = null },
                title = { Text(stringResource(R.string.wheel_choose_app_title, stringResource(gesture.titleRes()))) },
                text = {
                    val apps = remember {
                        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                        packageManager.queryIntentActivities(launch, 0)
                            .map { it.activityInfo.packageName }
                            .distinct().filter { it != packageName }
                            .map { it to (AppInfo.label(this@SettingsActivity, it) ?: it) }
                            .sortedBy { it.second.lowercase() }
                    }
                    Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                        if (apps.isEmpty()) Text(stringResource(R.string.wheel_no_apps), color = Qs.Muted, fontSize = 13.sp)
                        apps.forEach { (pkg, name) ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    updateGesture(gesture, WheelAction.OPEN_APP, pkg)
                                    pickingApp = null
                                }.padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(name, color = Qs.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                    Text(pkg, color = Qs.Dim, fontSize = 12.sp)
                                }
                                if (pkg == appOf(gesture)) QsText(stringResource(R.string.wheel_app_chosen), 13.sp, Qs.Route, FontWeight.SemiBold)
                            }
                        }
                    }
                },
                confirmButton = { TextButton({ pickingApp = null }) { Text(stringResource(R.string.wheel_close_dialog)) } },
            )
        }
    }

    @Composable
    private fun ClusterWidgetsPanel() = Panel(R.string.cw_panel) {
        val layout by app.clusterWidgets.layout.collectAsState()
        SwitchRow(R.string.cw_on, R.string.cw_on_hint, layout.on) { app.clusterWidgets.save(layout.copy(on = !layout.on)) }
        val customize = stringResource(R.string.cw_customize)
        GlassButton(Icons.Tune, customize, { open(Intent(this@SettingsActivity, ClusterEditorActivity::class.java)) }, label = customize)
    }

    @Composable
    private fun ClusterPanel(config: QsConfig) = Panel(R.string.cluster_panel) {
        val label = stringResource(R.string.cluster_media_sync)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                QsText(label, 16.sp, weight = FontWeight.SemiBold)
                Text(stringResource(R.string.cluster_media_sync_hint), color = Qs.Muted, fontSize = 13.sp)
            }
            Toggle(config.clusterMediaSync, label) { app.settings.update { it.copy(clusterMediaSync = !it.clusterMediaSync) } }
        }
        SwitchRow(R.string.cluster_auto_nav, R.string.cluster_auto_nav_hint, config.clusterAutoNav) {
            app.settings.update { it.copy(clusterAutoNav = !it.clusterAutoNav) }
        }
        SwitchRow(R.string.cluster_dual_nav, R.string.cluster_dual_nav_hint, config.clusterDualNav) {
            app.settings.update { it.copy(clusterDualNav = !it.clusterDualNav) }
        }
        SwitchRow(R.string.hud_guidance, R.string.hud_guidance_hint, config.hudGuidance) {
            app.settings.update { it.copy(hudGuidance = !it.hudGuidance) }
        }
    }

    /**
     * The relay's status (its address is the build's own), the page's QR code and the
     * driver-assist-over-the-internet switch (off by default, confirmed on).
     */
    @Composable
    private fun InternetRows(config: QsConfig) {
        val online by PhoneLink.relayConnected.collectAsState()
        Text(
            stringResource(if (online) R.string.phones_internet_on else R.string.phones_internet_off),
            color = if (online) Qs.TextSoft else Qs.Muted, fontSize = 14.sp,
        )
        // The page's own address: a paired browser opens it from anywhere, a new one pairs on it.
        val page = PhoneLink.relayPage(app.phones.carId)
        var showQr by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.phones_internet_address, page), Modifier.weight(1f), color = Qs.TextSoft, fontSize = 14.sp)
            val qr = stringResource(R.string.phones_internet_qr)
            GlassButton(null, qr, { showQr = !showQr }, label = qr)
        }
        if (showQr) QrImage(page)
        var asking by remember { mutableStateOf(false) }
        SwitchRow(R.string.remote_assist, R.string.remote_assist_hint, config.remoteAssist) {
            if (config.remoteAssist) app.settings.update { it.copy(remoteAssist = false) } else asking = true
        }
        if (asking) {
            AlertDialog(
                onDismissRequest = { asking = false },
                title = { Text(stringResource(R.string.remote_assist_title)) },
                text = { Text(stringResource(R.string.remote_assist_text)) },
                confirmButton = {
                    TextButton({
                        asking = false
                        app.settings.update { it.copy(remoteAssist = true) }
                    }) { Text(stringResource(R.string.remote_assist_allow)) }
                },
                dismissButton = { TextButton({ asking = false }) { Text(stringResource(R.string.phone_cancel)) } },
            )
        }
    }

    /**
     * Phone control: the switch, the car's address, the paired phones with Remove, and Add phone,
     * which shows a QR code for one phone. A phone that scans it is added only once someone here
     * taps Allow.
     */
    @Composable
    private fun PhonesPanel(config: QsConfig) = Panel(R.string.phones_panel) {
        SwitchRow(R.string.phone_control, R.string.phone_control_hint, config.phoneControl) {
            app.settings.update { it.copy(phoneControl = !it.phoneControl) }
        }
        if (!config.phoneControl) return@Panel
        val registry = app.phones
        val running by PhoneLink.running.collectAsState()
        val phones by registry.phones.collectAsState()
        val code by registry.code.collectAsState()
        val request by registry.request.collectAsState()
        // Re-read with the screen's own refresh: the car may join or leave a Wi-Fi meanwhile.
        var addresses by remember { mutableStateOf(PhoneLink.lanAddresses()) }
        LaunchedEffect(Unit) {
            while (true) {
                delay(STATUS_REFRESH_MS * 4)
                addresses = withContext(Dispatchers.IO) { PhoneLink.lanAddresses() }
            }
        }
        val address = addresses.firstOrNull()?.let { "http://$it:${PhoneApi.PORT}" }
        Text(
            when {
                !running -> stringResource(R.string.phones_port_busy)
                address == null -> stringResource(R.string.phones_no_network)
                else -> stringResource(R.string.phones_address, address)
            },
            color = if (running && address != null) Qs.TextSoft else Qs.Warm, fontSize = 14.sp,
        )
        val dates = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
        if (phones.isEmpty()) Text(stringResource(R.string.phones_none), color = Qs.Muted, fontSize = 13.sp)
        phones.forEach { phone ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    QsText(phone.name, 16.sp, weight = FontWeight.SemiBold)
                    Text(
                        stringResource(R.string.phone_used, dates.format(Date(phone.addedAt)), dates.format(Date(phone.lastUsedAt))),
                        color = Qs.Muted, fontSize = 13.sp,
                    )
                }
                val remove = stringResource(R.string.phone_remove)
                GlassButton(null, remove, { registry.remove(phone.id) }, label = remove)
            }
        }
        val pairing = code
        if (pairing != null && address != null && running) {
            // The code dies after five minutes; take the QR away then.
            LaunchedEffect(pairing) {
                delay((pairing.expiresAt - System.currentTimeMillis()).coerceAtLeast(0))
                if (registry.code.value == pairing) registry.cancelCode()
            }
            // With the relay up the phone may pair over the internet instead, on the address it keeps
            // working on away from the car (a browser's pairing belongs to the address it was made on).
            val relayUp by PhoneLink.relayConnected.collectAsState()
            var overInternet by remember { mutableStateOf(false) }
            val internet = overInternet && relayUp
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                QrImage(if (internet) "${PhoneLink.relayPage(registry.carId)}#pair=${pairing.code}" else "$address/#pair=${pairing.code}")
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (relayUp) {
                        Segmented(
                            listOf(false, true), internet,
                            { stringResource(if (it) R.string.pair_via_internet else R.string.pair_via_wifi) },
                            Qs.Text, { overInternet = it },
                        )
                    }
                    Text(stringResource(if (internet) R.string.phone_scan_internet else R.string.phone_scan), color = Qs.TextSoft, fontSize = 14.sp)
                    Text(stringResource(R.string.phone_pin), color = Qs.Muted, fontSize = 13.sp)
                    QsText(pairing.pin.chunked(3).joinToString(" "), 34.sp, weight = FontWeight.SemiBold)
                    val cancel = stringResource(R.string.phone_cancel)
                    GlassButton(null, cancel, registry::cancelCode, label = cancel)
                }
            }
        } else if (running && address != null) {
            val add = stringResource(R.string.phone_add)
            GlassButton(Icons.Plus, add, { registry.newCode() }, label = add)
        }
        if (PhoneLink.relayConfigured) InternetRows(config)
        request?.let { asking ->
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.phone_allow_title, asking.name)) },
                text = { Text(stringResource(R.string.phone_allow_text)) },
                confirmButton = { TextButton({ registry.answer(true) }) { Text(stringResource(R.string.phone_allow)) } },
                dismissButton = { TextButton({ registry.answer(false) }) { Text(stringResource(R.string.phone_deny)) } },
            )
        }
    }

    /** The screen in miniature with the drawer where it will sit, as in the styleguide. */
    @Composable
    private fun ColumnScope.ScreenPreview(side: Side, position: Float) {
        val screen = LocalConfiguration.current
        val ratio = screen.screenWidthDp.toFloat() / screen.screenHeightDp.coerceAtLeast(1)
        BoxWithConstraints(
            Modifier.height(200.dp).aspectRatio(ratio).align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(16.dp)).background(Color(0xFF0D141E))
                .border(1.dp, Color(0x1AFFFFFF), RoundedCornerShape(16.dp))
        ) {
            Box(Modifier.align(Alignment.Center).fillMaxWidth().height(6.dp).background(Color(0xFF1A2431)))
            Box(Modifier.align(Alignment.Center).offset(x = maxWidth * 0.1f).width(6.dp).fillMaxHeight().background(Color(0xFF1A2431)))
            val drawerH = maxHeight * 0.55f
            val drawerW = maxOf(maxWidth * 0.09f, 26.dp)
            val y = (maxHeight - drawerH) * position.coerceIn(0f, 1f)
            Column(
                Modifier.align(if (side == Side.LEFT) Alignment.TopStart else Alignment.TopEnd)
                    .offset(x = if (side == Side.LEFT) 6.dp else (-6).dp, y = y)
                    .width(drawerW).height(drawerH).clip(RoundedCornerShape(10.dp))
                    .background(Qs.Route.copy(alpha = 0.22f)).border(2.dp, Qs.Route, RoundedCornerShape(10.dp))
                    .padding(4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                repeat(5) { Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(4.dp)).background(Color(0x59FFFFFF))) }
            }
        }
    }

    @Composable
    private fun WidgetsPanel(config: QsConfig) {
        // The open drawer's order first: it is the one everybody sees.
        var chosen by remember { mutableIntStateOf(1) }
        // Semi-open is reached only from the side handle: without it, only the open order matters.
        val semiReachable = handleShown(config)
        val tab = if (semiReachable) chosen else 1
        val tabs: (@Composable () -> Unit)? = if (!semiReachable) null else ({
            Segmented(
                listOf(1, 0), tab, { stringResource(if (it == 0) R.string.state_semi else R.string.state_open) },
                Qs.Text, { chosen = it }, Modifier.width(340.dp),
            )
        })
        Panel(R.string.widgets, trailing = tabs) { WidgetsBody(config, tab) }
    }

    @Composable
    private fun WidgetsBody(config: QsConfig, tab: Int) {
        val store = app.settings
        QsText(stringResource(R.string.widgets_hint), 13.sp, Qs.Muted)
        val order = if (tab == 0) config.semiOrder else config.openOrder
        val shown = if (tab == 0) config.semi else config.open
        key(tab) {
            WidgetList(order, shown) { newOrder, newShown ->
                store.update {
                    if (tab == 0) it.copy(semi = newShown, semiOrder = newOrder) else it.copy(open = newShown, openOrder = newOrder)
                }
            }
        }
    }

    /** Whether the side handle is on screen (the overlay's rule, less the tap relay a grant away). */
    private fun handleShown(config: QsConfig) = config.sideHandle || (config.topPull && !config.topBar)

    @StringRes
    private fun positionLabel(p: Float) = when {
        p < 0.33f -> R.string.position_top
        p > 0.67f -> R.string.position_bottom
        else -> R.string.position_middle
    }

    @Composable
    private fun Permissions(tapToOpen: Boolean, topBar: Boolean, weather: Boolean) {
        val overlay = OverlayService.canDraw(this)
        val notifications = Grants.notifications(this)
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        // Only for the weather widget, so only asked while it is shown.
        val location = !weather || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        // The relay matters in swipe-only mode (with tap to open a touch opens the drawer) and
        // for the top bar, which learns from it when a full-screen app is up.
        val needsRelay = !tapToOpen || topBar
        val tapRelay = !needsRelay || TapRelayService.instance != null
        // Optional, for the top bar only: the foreground activity, one of its full-screen signals.
        val usage = !topBar || Grants.usage(this)
        // The Wi-Fi and adb buttons do nothing until this service is connected.
        val automation by EngModeService.running.collectAsState()
        // Nothing to ask for: keep the screen about the drawer.
        if (overlay && notifications && mic && location && tapRelay && usage && automation) return
        Panel(R.string.permissions) {
            // The car has no settings page for the overlay, notification access or accessibility,
            // so those rows carry their adb command. The microphone is the normal prompt.
            PermissionRow(R.string.perm_overlay, R.string.perm_overlay_why, overlay, ADB_OVERLAY) {
                open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            PermissionRow(R.string.perm_notif, R.string.perm_notif_why, notifications, ADB_NOTIFICATIONS) {
                open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            PermissionRow(R.string.perm_mic, R.string.perm_mic_why, mic, null) {
                micPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
            if (weather) PermissionRow(R.string.perm_location, R.string.perm_location_why, location, null) {
                locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (topBar) PermissionRow(R.string.perm_usage, R.string.perm_usage_why, usage, ADB_USAGE) {
                open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
            if (needsRelay) PermissionRow(R.string.perm_tap, R.string.perm_tap_why, tapRelay, ADB_TAP_RELAY) {
                open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            // Once WRITE_SECURE_SETTINGS is granted the app lists the service itself.
            PermissionRow(R.string.perm_automation, R.string.perm_automation_why, automation, ADB_SECURE_SETTINGS) {
                if (!AutomationStore.enableService(this@SettingsActivity)) open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
    }

    /**
     * Which links are up, live. Nothing here can be tried off the car, so after a test on the
     * car this panel says which part failed.
     */
    @Composable
    private fun Status() = Panel(R.string.status) {
        val connected = stringResource(R.string.status_connected)
        val notConnected = stringResource(R.string.status_not_connected)
        val simulated = stringResource(R.string.status_simulated)
        val carOk = app.car.isConnected()
        StatusRow(R.string.status_car, carOk, if (BuildConfig.USE_MOCK) simulated else if (carOk) connected else notConnected)
        val mediaOk = app.media.carMediaConnected
        StatusRow(
            R.string.status_car_media, mediaOk,
            when {
                BuildConfig.USE_MOCK -> simulated
                !mediaOk -> notConnected
                else -> app.media.carSourceLabel ?: stringResource(R.string.status_no_source)
            },
        )
        val sessions = app.media.state.collectAsState().value.hasAccess
        StatusRow(
            R.string.status_media_apps, sessions,
            stringResource(if (sessions) R.string.status_access_granted else R.string.status_no_access),
        )
        val route = NavStore.state.collectAsState().value
        StatusRow(
            R.string.status_navigation, route != null,
            route?.appLabel ?: stringResource(R.string.status_no_route),
        )
        // What the nav app last posted: the clue when its directions don't show.
        NavStore.lastSeen?.let { Text(it, color = Qs.Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            QsText(stringResource(R.string.status_version, BuildConfig.VERSION_NAME), 12.sp, Qs.Muted, modifier = Modifier.weight(1f))
            GlassButton(null, stringResource(R.string.debug_log), { showDebug = !showDebug }, label = stringResource(R.string.debug_log))
        }
        if (showDebug) DebugText()
    }

    private var showDebug by mutableStateOf(false)

    /**
     * Everything needed to see why media or directions are missing, as plain text to photograph:
     * the links, the navigation state, what is posted right now and what the listener was handed
     * recently. If a nav app is guiding and has no line here, it is not posting a notification.
     */
    @Composable
    private fun DebugText() {
        val listener = QsNotificationListener.instance
        val nav = NavStore.state.collectAsState().value
        val navApps = NavStore.KNOWN_NAV_PACKAGES.mapNotNull { pkg ->
            runCatching { "$pkg ${packageManager.getPackageInfo(pkg, 0).versionName}" }.getOrNull()
        }
        val active = listener?.describeActive().orEmpty()
        val text = buildString {
            appendLine("${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())}  v${BuildConfig.VERSION_NAME}  mock=${BuildConfig.USE_MOCK}  user=${android.os.Process.myUserHandle()}")
            appendLine("car=${app.car.isConnected()}  carMedia=${app.media.carMediaConnected}  source=${app.media.carSourceLabel}")
            appendLine("raw ${app.car.debugRanges()}")
            appendLine("driver on right=${driverOnRight(this@SettingsActivity)}  layoutDir=${resources.configuration.layoutDirection}  locale=${resources.configuration.locales[0]}")
            appendLine("cluster display=${app.cluster.clusterDisplayId()}  displays=${app.cluster.describeDisplays()}  onCluster=${app.cluster.onCluster.value}")
            appendLine("wheel: ${app.wheel.status.value}")
            appendLine("access=${Grants.notifications(this@SettingsActivity)}  listenerConnected=${listener != null}")
            val now = android.os.SystemClock.elapsedRealtime()
            fun age(at: Long) = if (at == 0L) "never" else "${(now - at) / 1000} s ago"
            appendLine("feeds: car read ${age(app.car.lastReadAt)}  media read ${age(app.media.lastRefreshAt)}")
            appendLine("full screen: ${com.carlosrpg.cherry.quicksettings.overlay.FullScreenDetector.last}")
            appendLine("--- drawer: touches, gestures and zones (newest last; a touch with no line never reached the app)")
            OverlayService.drawerEvents.snapshot().ifEmpty { listOf("none") }.forEach { appendLine("  $it") }
            appendLine("--- cluster media (sync ${if (app.settings.config.value.clusterMediaSync) "on" else "off"})")
            appendLine("sync: ${app.clusterMedia.describe()}")
            appendLine("car media now: ${app.media.describeCar()}")
            appendLine("app session now: ${app.media.describeSession()}")
            appendLine("shown in widget: ${app.media.state.value.let { "${it.packageName ?: it.appLabel} playing=${it.playing} '${it.title}'" }}")
            appendLine("sync events (newest last):")
            app.clusterMedia.events.snapshot().ifEmpty { listOf("none") }.forEach { appendLine("  $it") }
            appendLine("car source / session changes (newest last):")
            app.media.events.snapshot().ifEmpty { listOf("none") }.forEach { appendLine("  $it") }
            appendLine("nav apps installed: ${navApps.ifEmpty { listOf("none known") }.joinToString()}")
            appendLine("nav route: ${nav?.let { "${it.packageName} \"${it.title}\" / \"${it.text}\" / \"${it.subText}\" arrow=${it.maneuver != null}" } ?: "none"}")
            appendLine("last nav app: ${NavStore.lastNavPackage}")
            appendLine("last nav notification: ${NavStore.lastSeen}")
            appendLine("--- assistant calls and WhatsApp ${WhatsApp.version(this@SettingsActivity)} (newest last)")
            WhatsApp.events.snapshot().ifEmpty { listOf("none") }.forEach { appendLine("  $it") }
            appendLine("--- posted now (${active.size})")
            active.forEach(::appendLine)
            appendLine("--- handed to the listener (newest last)")
            DebugLog.snapshot().forEach(::appendLine)
        }
        Text(text.trimEnd(), color = Qs.Text, fontSize = 13.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace)
    }

    @Composable
    private fun StatusRow(@StringRes title: Int, ok: Boolean, value: String) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(12.dp).clip(RoundedCornerShape(6.dp)).background(if (ok) Qs.Energy else Qs.EnergyLow))
            QsText(stringResource(title), 16.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            QsText(value, 14.sp, Qs.TextSoft)
        }
    }

    /** Car builds often hide these settings pages; the adb command under the row is the fallback. */
    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            // No such page on this head unit.
        }
    }

    @Composable
    private fun PermissionRow(@StringRes title: Int, @StringRes why: Int, granted: Boolean, adb: String?, grant: () -> Unit) {
        val name = stringResource(title)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(12.dp).clip(RoundedCornerShape(6.dp)).background(if (granted) Qs.Energy else Qs.EnergyLow))
            Column(Modifier.weight(1f)) {
                QsText(name, 16.sp, weight = FontWeight.SemiBold)
                QsText(stringResource(why), 12.sp, Qs.Muted)
                // The full command, wrapped, so it can be typed from the screen.
                if (!granted && adb != null) {
                    Text(adb, color = Qs.TextSoft, fontSize = 13.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 6.dp))
                }
            }
            if (!granted) GlassButton(null, stringResource(R.string.grant_desc, name), grant, label = stringResource(R.string.grant))
        }
    }

    @Composable
    /**
     * [saved] is every widget in list order, hidden ones included, so a hidden widget keeps its
     * row; [shown] is the ones switched on. [onChange] gets the new order and the shown widgets
     * in that order.
     */
    private fun WidgetList(saved: List<WidgetType>, shown: List<WidgetType>, onChange: (List<WidgetType>, List<WidgetType>) -> Unit) {
        val rowHeightPx = with(LocalDensity.current) { 74.dp.toPx() }
        var dragging by remember { mutableStateOf<WidgetType?>(null) }
        var dragOffset by remember { mutableFloatStateOf(0f) }
        var order by remember(saved) { mutableStateOf(saved) }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            order.forEach { type ->
                // Keyed so a row keeps its drag gesture when it moves to another slot.
                key(type) {
                    val on = type in shown
                    val isDragged = dragging == type
                    val title = stringResource(type.titleRes())
                    Row(
                        Modifier.fillMaxWidth().height(64.dp)
                            .zIndex(if (isDragged) 1f else 0f)
                            .offset { IntOffset(0, if (isDragged) dragOffset.roundToInt() else 0) }
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (isDragged) Color(0x1AFFFFFF) else Color(0x0AFFFFFF))
                            .border(1.dp, Color(0x0FFFFFFF), RoundedCornerShape(16.dp))
                            .padding(start = 4.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val reorderDescription = stringResource(R.string.reorder, title)
                        Box(
                            Modifier.size(56.dp).semantics { contentDescription = reorderDescription }
                                .then(Modifier.pointerInput(type, saved, shown) {
                                    detectVerticalDragGestures(
                                        onDragStart = { dragging = type; dragOffset = 0f },
                                        onVerticalDrag = { change, amount ->
                                            change.consume()
                                            dragOffset += amount
                                            val from = order.indexOf(type)
                                            val shift = (dragOffset / rowHeightPx).roundToInt()
                                            val to = (from + shift).coerceIn(0, order.lastIndex)
                                            if (to != from) {
                                                order = order.toMutableList().apply { add(to, removeAt(from)) }
                                                dragOffset -= (to - from) * rowHeightPx
                                            }
                                        },
                                        onDragEnd = { dragging = null; dragOffset = 0f; onChange(order, order.filter { it in shown }) },
                                        onDragCancel = { dragging = null; dragOffset = 0f; order = saved },
                                    )
                                }),
                            contentAlignment = Alignment.Center,
                        ) { QsIcon(Icons.Drag, if (on) Qs.Muted else Color(0x336B7686), 22.dp, strokeWidth = 3f) }
                        WidgetBadge(type, on)
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                QsText(title, 16.sp, if (on) Qs.Text else Qs.Muted, FontWeight.SemiBold, Modifier.weight(1f, fill = false))
                                if (type.experimental) ExperimentalTag()
                            }
                            QsText(stringResource(type.subtitleRes()), 13.sp, Qs.Muted)
                        }
                        Toggle(on, stringResource(R.string.show_widget, title)) {
                            onChange(order, order.filter { if (it == type) !on else it in shown })
                        }
                    }
                }
            }
        }
    }

    /** Mini version of each widget's identity, as the styleguide's settings rows show. */
    @Composable
    private fun WidgetBadge(type: WidgetType, on: Boolean) {
        val shape = RoundedCornerShape(12.dp)
        val (background, icon, tint) = when (type) {
            WidgetType.MEDIA -> Triple<Any, String?, Color>(ArtPlaceholder, null, Color.White)
            WidgetType.CLIMATE -> Triple<Any, String?, Color>(Qs.TempGradient, Icons.AirConditioner, Color.White)
            WidgetType.CAR_MODE -> Triple<Any, String?, Color>(Qs.Mode.copy(alpha = 0.18f), Icons.BatteryBolt, Qs.Mode)
            WidgetType.AUTONOMY -> Triple<Any, String?, Color>(Qs.Energy.copy(alpha = 0.18f), Icons.Battery, Qs.Energy)
            WidgetType.NAVIGATION -> Triple<Any, String?, Color>(Qs.Route.copy(alpha = 0.18f), Icons.TurnRight, Qs.Route)
            WidgetType.ASSIST -> Triple<Any, String?, Color>(Qs.Energy.copy(alpha = 0.18f), Icons.AutoHold, Qs.Energy)
            WidgetType.WEATHER -> Triple<Any, String?, Color>(Qs.Fuel.copy(alpha = 0.18f), Icons.Sun, Qs.Fuel)
            WidgetType.TRIPS -> Triple<Any, String?, Color>(Qs.Route.copy(alpha = 0.18f), Icons.Trip, Qs.Route)
        }
        val bg = when (background) {
            is Brush -> Modifier.background(background)
            is Color -> Modifier.background(background)
            else -> Modifier
        }
        Box(
            Modifier.size(40.dp).clip(shape).then(bg).then(if (on) Modifier else Modifier.background(Color(0x990B1018))),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) QsIcon(icon, tint, 22.dp)
        }
    }

    @Composable
    private fun Toggle(on: Boolean, description: String, onToggle: () -> Unit) {
        Box(
            Modifier.width(64.dp).height(56.dp).clickable(role = Role.Switch, onClickLabel = description, onClick = onToggle)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.width(52.dp).height(30.dp).clip(RoundedCornerShape(15.dp)).background(if (on) Qs.Mode else Color(0x2EFFFFFF))) {
                Box(Modifier.padding(3.dp).offset(x = if (on) 22.dp else 0.dp).size(24.dp).clip(RoundedCornerShape(12.dp)).background(Color.White))
            }
        }
    }

    /** Sections by title: false = opened by a tap, anything else collapsed. Activity state, as [showDebug]: two sections are re-keyed on every tick. */
    private val collapsed = mutableStateMapOf<Int, Boolean>()

    /** A section: a tap on its title row collapses or expands it. [trailing] sits before the chevron while it is open. */
    @Composable
    private fun Panel(
        @StringRes title: Int,
        trailing: (@Composable () -> Unit)? = null,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        val shape = RoundedCornerShape(24.dp)
        // Every section starts collapsed: the screen opens as a short list of titles.
        val open = collapsed[title] == false
        Column(Modifier.fillMaxWidth().clip(shape).background(Color(0x0AFFFFFF)).border(1.dp, Color(0x14FFFFFF), shape)) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { collapsed[title] = open }
                    .padding(start = 24.dp, top = 24.dp, end = 24.dp, bottom = if (open) 14.dp else 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CardLabel(stringResource(title))
                Box(Modifier.weight(1f))
                if (open) trailing?.invoke()
                QsIcon(if (open) Icons.ChevronUp else Icons.ChevronDown, Qs.Muted, 22.dp)
            }
            if (open) {
                Column(
                    Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    content = content,
                )
            }
        }
    }
}

@StringRes
fun WidgetType.titleRes(): Int = when (this) {
    WidgetType.MEDIA -> R.string.widget_media
    WidgetType.CLIMATE -> R.string.widget_climate
    WidgetType.CAR_MODE -> R.string.widget_car_mode
    WidgetType.AUTONOMY -> R.string.widget_autonomy
    WidgetType.NAVIGATION -> R.string.widget_navigation
    WidgetType.ASSIST -> R.string.widget_assist
    WidgetType.WEATHER -> R.string.widget_weather
    WidgetType.TRIPS -> R.string.widget_trips
}

@StringRes
fun WidgetType.subtitleRes(): Int = when (this) {
    WidgetType.MEDIA -> R.string.widget_media_sub
    WidgetType.CLIMATE -> R.string.widget_climate_sub
    WidgetType.CAR_MODE -> R.string.widget_car_mode_sub
    WidgetType.AUTONOMY -> R.string.widget_autonomy_sub
    WidgetType.NAVIGATION -> R.string.widget_navigation_sub
    WidgetType.ASSIST -> R.string.widget_assist_sub
    WidgetType.WEATHER -> R.string.widget_weather_sub
    WidgetType.TRIPS -> R.string.widget_trips_sub
}

@StringRes
fun WheelGesture.titleRes(): Int = when (this) {
    WheelGesture.STAR_SHORT -> R.string.wheel_star_short
    WheelGesture.STAR_LONG -> R.string.wheel_star_long
    WheelGesture.VOICE_SHORT -> R.string.wheel_voice_short
    WheelGesture.VOICE_LONG -> R.string.wheel_voice_long
}

@StringRes
fun WheelAction.titleRes(): Int = when (this) {
    WheelAction.DEFAULT -> R.string.wheel_action_default
    WheelAction.OPEN_APP -> R.string.wheel_action_open_app
    WheelAction.OPEN_DRAWER -> R.string.wheel_action_open_drawer
    WheelAction.ASSISTANT -> R.string.wheel_action_assistant
    WheelAction.BATTERY_MODE -> R.string.wheel_action_battery_mode
    WheelAction.REGEN_MODE -> R.string.wheel_action_regen_mode
    WheelAction.CLIMATE_PANEL -> R.string.wheel_action_climate_panel
    WheelAction.MEDIA_NAV_TOGGLE -> R.string.wheel_action_media_nav
    WheelAction.RECENTS -> R.string.wheel_action_recents
    WheelAction.PROJECT_CLUSTER -> R.string.wheel_action_cluster
}

/** Google AI Studio's page where a Gemini API key is created. */
private const val KEY_PAGE = "https://aistudio.google.com/api-keys"
private const val STATUS_REFRESH_MS = 1_500L
/** What is under way in the update panel when it is the check of every app, not an install. */
private const val CHECK = "check"

private const val SETTINGS_FONT_SCALE = 1.25f

/** The top of the drawer-close and Wi-Fi-wait sliders. */
private const val MAX_SECONDS = 20f
/** Past this a margin leaves the bar no room on the car's screen. */
private const val MAX_BAR_MARGIN = 600f

/** Lets the app switch its Wi-Fi and adb automation service on by itself. */
const val ADB_SECURE_SETTINGS =
    "adb shell pm grant com.carlosrpg.cherry.quicksettings android.permission.WRITE_SECURE_SETTINGS"

/** Typed by hand on a PC with adb; kept identical to the README. */
const val ADB_OVERLAY =
    "adb shell appops set com.carlosrpg.cherry.quicksettings SYSTEM_ALERT_WINDOW allow"

const val ADB_USAGE =
    "adb shell appops set com.carlosrpg.cherry.quicksettings GET_USAGE_STATS allow"

const val ADB_NOTIFICATIONS =
    "adb shell cmd notification allow_listener com.carlosrpg.cherry.quicksettings/.nav.QsNotificationListener"

/** Appends to the list instead of replacing it: the car's own accessibility services must stay on. */
const val ADB_TAP_RELAY =
    "adb shell 'settings --user current put secure enabled_accessibility_services " +
        "\"$(settings --user current get secure enabled_accessibility_services):" +
        "com.carlosrpg.cherry.quicksettings/.overlay.TapRelayService\"'\n" +
        "adb shell settings --user current put secure accessibility_enabled 1"
