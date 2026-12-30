package com.carlosrpg.cherry.quicksettings.wheel

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import app.jconfig.carbus.carinfo.NewEnergyIds
import app.jconfig.carbus.carinfo.VDEventCarInfo
import app.jconfig.carbus.vdbus.ConnectionState
import app.jconfig.carbus.wheel.StarKeyType
import app.jconfig.carbus.wheel.WheelButtons
import app.jconfig.carbus.wheel.WheelKey
import app.jconfig.carbus.wheel.WheelKeyAction
import app.jconfig.carbus.wheel.WheelKeyEvent
import com.carlosrpg.cherry.quicksettings.cluster.ClusterMove
import com.carlosrpg.cherry.quicksettings.cluster.clusterMove
import com.carlosrpg.cherry.quicksettings.agent.AgentPhase
import com.carlosrpg.cherry.quicksettings.agent.Assistant
import com.carlosrpg.cherry.quicksettings.agent.Microphone
import com.carlosrpg.cherry.quicksettings.agent.WakeWord
import com.carlosrpg.cherry.quicksettings.car.CarRepository
import com.carlosrpg.cherry.quicksettings.cluster.ClusterProjection
import com.carlosrpg.cherry.quicksettings.media.MediaRepository
import com.carlosrpg.cherry.quicksettings.nav.DebugLog
import com.carlosrpg.cherry.quicksettings.nav.NavStore
import com.carlosrpg.cherry.quicksettings.overlay.OverlayService
import com.carlosrpg.cherry.quicksettings.overlay.TapRelayService
import com.carlosrpg.cherry.quicksettings.settings.QsConfig
import com.carlosrpg.cherry.quicksettings.settings.SettingsStore
import com.carlosrpg.cherry.quicksettings.settings.WheelAction
import com.carlosrpg.cherry.quicksettings.settings.WheelMode
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Customizes the steering-wheel star and voice buttons (short and long press).
 *
 * The star mapping is applied through the VR service's `controlStarKey` request, which uses the
 * car's own system app to write the mapping and sends the MCU key. The SMS service broadcasts every
 * wheel key event; the app listens for the chosen key and runs the user's action while the stock
 * action is silenced or harmless. Every result and failure goes to [DebugLog].
 *
 * A gesture on system default is the car's alone: this app runs, hides and asks for nothing at its press. The car can
 * send another key than the one its setting asks for ([carServes]); the settings screen then says so ([pickStarAgain]).
 */
class WheelButtonsController(
    private val context: Context,
    private val settings: SettingsStore,
    private val car: CarRepository,
    private val media: MediaRepository,
    private val cluster: ClusterProjection,
    private val scope: CoroutineScope,
    private val worker: kotlin.coroutines.CoroutineContext,
    private val buttons: WheelButtons?,
) {
    private val cr = context.contentResolver
    private val usage = context.getSystemService(UsageStatsManager::class.java)
    private val appOps = context.getSystemService(AppOpsManager::class.java)
    private val appliedPrefs = context.getSharedPreferences("wheel_mapping", Context.MODE_PRIVATE)
    private val applyMutex = Mutex()
    private val applyRequests = Channel<Unit>(Channel.CONFLATED)
    private val logSequence = AtomicInteger(0)
    @Volatile private var lastApplyReason = "start"
    private var started = false
    @Volatile private var keysSubscribed = false

    private data class Applied(val mode: WheelMode, val smsType: Int, val starType: StarKeyType?)
    @Volatile private var applied: Applied? = null
    /** What was in front when the star went down: the car opens its own settings as the key comes up. */
    @Volatile private var beforePress: Deferred<String?>? = null
    /** When the star last went down, wall clock. */
    @Volatile private var starPressedAt = 0L
    /** Until when (elapsed) the settings screen in front may be the one of the last star press, still being hidden. */
    @Volatile private var hidingUntil = 0L
    private val repeatedKeys = RepeatedKeys()
    private val starLongOnce = LongPressOnce()
    private val voiceLongOnce = LongPressOnce()
    private val assistantHold = AssistantHold(scope + Dispatchers.IO) { on ->
        (buttons?.setAssistantActive(on) == true).also { log("voice button held: Android Auto's assistant ${if (on) "blocked" else "free again"}, sent=$it") }
    }
    /** The car opens its own assistant 300 ms after a short release. Suspended from the press, because the release may be too late. */
    private val carAssistantPause = AssistantHold(scope + Dispatchers.IO, armMs = 0, lingerMs = 1_000) { on ->
        // Resumed, the car's assistant opens its recorder, which silences this app's: not while the driver talks to ours.
        if (!on && conversing()) true.also { log("car's assistant stays suspended until the conversation ends") } else suspendCarAssistant(on)
    }
    /** The car's assistant answers to its own wake word ([CarVoiceEngine.wakeWordOn]). */
    @Volatile private var carWakeWord = true
    /** When this app last wrote the star's setting, to tell a pick in the car from its own writes. */
    @Volatile private var starWrittenAt = 0L

    private val _status = MutableStateFlow("Not started")
    /** Human-readable mapping state for the settings screen and the debug text. */
    val status: StateFlow<String> = _status.asStateFlow()

    private val _pickStarAgain = MutableStateFlow(false)
    /** The star's own action is back in the car's setting but not on its key: only the car's settings screen can do that. */
    val pickStarAgain: StateFlow<Boolean> = _pickStarAgain.asStateFlow()

    fun start() {
        if (started) return
        started = true
        applied = loadApplied()
        applied?.let { log("resumed applied mapping from previous run: $it") }
        if (context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) {
            log("WRITE_SECURE_SETTINGS not granted: global writes will fail until it is granted over adb")
        }
        val b = buttons
        if (b == null) {
            _status.value = "Mock build: wheel hardware not bound"
            log("mock build: wheel hardware not bound")
            return
        }
        b.bind()
        cr.registerContentObserver(Settings.Global.getUriFor(KEY_CUSTOM_BUTTON_KEYCODE), false, object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                // Picked in the car, as asked: most of its keys never reach this app, so no press would clear the notice.
                if (SystemClock.elapsedRealtime() - starWrittenAt > OWN_WRITE_MS) _pickStarAgain.value = false
            }
        })
        val smsState = b.smsState
        val vrState = b.vrState
        scope.launch {
            for (request in applyRequests) {
                delay(APPLY_DEBOUNCE_MS)
                try {
                    applyMutex.withLock { withContext(Dispatchers.IO) { applyMapping(lastApplyReason) } }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("mapping failed: ${e.message ?: e.javaClass.simpleName}")
                    _status.value = "Mapping error (see Debug log)"
                }
            }
        }
        scope.launch {
            smsState.collect { state ->
                log("sms domain $state")
                if (state == ConnectionState.CONNECTED) {
                    subscribeKeys()
                    if (keysSubscribed) scheduleApply("sms subscribed")
                } else {
                    keysSubscribed = false
                }
            }
        }
        scope.launch {
            vrState.collect { state ->
                log("vr domain $state")
                if (state == ConnectionState.CONNECTED && !isSettled(settings.config.value)) scheduleApply("vr connected")
            }
        }
        scope.launch {
            combine(vrState, settings.config, CarVoiceEngine.wakeWordOn(context)) { state, cfg, wakeWord ->
                carWakeWord = wakeWord
                state to keepSuspended(cfg)
            }.distinctUntilChanged()
                .collectLatest { (state, off) ->
                    if (state != ConnectionState.CONNECTED) return@collectLatest
                    if (off) {
                        WakeWord.carRecorderOff()
                        // Resumed first: the car ignores a second suspend, also when its assistant has restarted since.
                        withContext(Dispatchers.IO) { carAssistantPause.reset(); suspendCarAssistant(true) }
                        // As the car starts, its voice service may not have been listening yet.
                        delay(SUSPEND_AGAIN_MS)
                        withContext(Dispatchers.IO) { suspendCarAssistant(true) }
                    } else if (appliedPrefs.getBoolean(KEY_ASSISTANT_SUSPENDED, false)) {
                        withContext(Dispatchers.IO) { carAssistantPause.reset() }
                    }
                }
        }
        scope.launch {
            // While the car's voice switch was off its voice engine threw our suspend away: sent anew once it is on.
            CarVoiceEngine.switchedOn(context).collectLatest { on ->
                if (!on || !appliedPrefs.getBoolean(KEY_ASSISTANT_SUSPENDED, false)) return@collectLatest
                delay(SWITCH_SETTLE_MS) // the engine sees the switch at the same moment as this app
                withContext(Dispatchers.IO) { suspendCarAssistant(true) }
            }
        }
        scope.launch {
            Assistant.state.map { it.phase != AgentPhase.IDLE }.distinctUntilChanged().collectLatest { talking ->
                if (talking) return@collectLatest
                delay(RESUME_AFTER_MS)
                if (!keepSuspended(settings.config.value) && appliedPrefs.getBoolean(KEY_ASSISTANT_SUSPENDED, false)) withContext(Dispatchers.IO) { suspendCarAssistant(false) }
            }
        }
        scope.launch {
            // The last resort: opened anew the microphone still gives nothing, so the car's assistant lets go of it for this conversation.
            Microphone.state.map { it?.dead == true }.distinctUntilChanged().collectLatest { dead ->
                if (!dead) return@collectLatest
                delay(STILL_DEAD_MS)
                withContext(Dispatchers.IO) { suspendCarAssistant(true) }
            }
        }
        scope.launch {
            settings.config
                .map { Triple(it.wheelMode, it.wheelStarShort != WheelAction.DEFAULT, it.wheelStarLong != WheelAction.DEFAULT) }
                .distinctUntilChanged()
                .collect { scheduleApply("settings") }
        }
        scope.launch {
            while (isActive) {
                delay(RETRY_MS)
                if (smsState.value == ConnectionState.CONNECTED && !keysSubscribed) subscribeKeys()
                val cfg = settings.config.value
                if (!isSettled(cfg)) scheduleApply("retry")
            }
        }
    }

    private fun isSettled(cfg: QsConfig): Boolean =
        mappingSatisfied(starCustom(cfg), cfg.wheelMode, applied?.mode) && (starCustom(cfg) || !leftSilenced())

    /** The star was silenced but never became [applied], as when the car did not confirm: its own action is still to go back. */
    private fun leftSilenced(): Boolean =
        applied == null && recordedStock() != null && globalAction() == SILENT_ACTION && globalKeycode() == CUSTOM_SPI_KEY

    /** What this app itself may have stored as the star's action. */
    private fun ourActions(): Set<Int> =
        if (applied.let { it != null && it.starType == null }) setOf(SILENT_ACTION) else setOf(SILENT_ACTION, StarKeyType.VEHICLE.actionCode)

    private fun starCustom(cfg: QsConfig): Boolean =
        cfg.wheelStarShort != WheelAction.DEFAULT || cfg.wheelStarLong != WheelAction.DEFAULT

    private fun subscribeKeys() {
        val b = buttons ?: return
        if (keysSubscribed) return
        val types = STAR_TYPES + WheelKey.VR.smsType
        val ok = b.subscribeKeys(types) { event -> onSmsKey(event) }
        keysSubscribed = ok
        log(if (ok) "subscribed SMS key types ${types.joinToString()}" else "SMS key subscribe failed")
    }

    private fun keepSuspended(cfg: QsConfig) = keepCarAssistantSuspended(cfg.carAssistantOff, cfg.wheelVoiceShort, carWakeWord)

    private fun conversing() = Assistant.state.value.phase != AgentPhase.IDLE

    /** Kept in the settings while it lasts: the car does not end it when this app dies. */
    private fun suspendCarAssistant(on: Boolean): Boolean {
        if (on) appliedPrefs.edit().putBoolean(KEY_ASSISTANT_SUSPENDED, true).commit()
        val sent = buttons?.setAssistantSuspended(on) == true
        val direct = on && CarVoiceEngine.suspend(context)
        if (!on && sent) appliedPrefs.edit().remove(KEY_ASSISTANT_SUSPENDED).apply()
        log("car's assistant ${if (on) "suspended" else "resumed"}, sent=$sent${if (on) ", to the engine=$direct" else ""}")
        return sent
    }

    private fun onSmsKey(event: WheelKeyEvent) {
        if (repeatedKeys.isRepeat(event.type, event.action, SystemClock.elapsedRealtime())) {
            log("key ${event.type} action=${event.action} delivered again: ignored")
            return
        }
        log("key ${event.key?.name ?: "unknown"}(${event.type}) action=${event.action}")
        val cfg = settings.config.value
        // The release always counts, also when the action was changed during the press.
        if (event.type == WheelKey.VR.smsType && (event.action != WheelKeyAction.PRESS || cfg.wheelVoiceLong != WheelAction.DEFAULT)) {
            assistantHold.onKey(event.action)
        }
        val once = if (event.type == WheelKey.VR.smsType) voiceLongOnce else starLongOnce
        val counts = once.counts(event.action, SystemClock.elapsedRealtime())
        if (event.type == WheelKey.VR.smsType) when (event.action) {
            WheelKeyAction.PRESS -> if (counts) {
                if (keepSuspended(cfg)) scope.launch(Dispatchers.IO) { suspendCarAssistant(true) } // in case the car forgot it
                else if (cfg.wheelVoiceShort != WheelAction.DEFAULT) carAssistantPause.onKey(event.action)
            }
            // Once the press is long the car does not open its assistant any more, however it is released.
            else -> carAssistantPause.onKey(WheelKeyAction.RELEASE)
        }
        if (!counts) {
            log("key ${event.type} action=${event.action}: same long press, or too soon after the last one: ignored")
            return
        }
        if (event.type in STAR_TYPES && event.action == WheelKeyAction.PRESS) {
            starPressedAt = System.currentTimeMillis()
            beforePress = scope.async { foregroundActivity() }
            if (starCustom(cfg)) onStarDown(event.type)
        }
        // Short presses only: a long one may come on the custom key whatever the star is set to.
        if (event.type in STAR_TYPES && event.action == WheelKeyAction.RELEASE) {
            appliedPrefs.edit().putInt(KEY_LAST_STAR_TYPE, event.type).putInt(KEY_LAST_STAR_ACTION, globalAction() ?: -1).apply()
            if (!starCustom(cfg) && applied == null) globalAction()?.let { _pickStarAgain.value = !carServes(event.type, it) }
        }
        val gesture = starGesture(event.type, event.action) ?: return
        val (action, app) = when (gesture) {
            WheelGesture.STAR_SHORT -> cfg.wheelStarShort to cfg.wheelStarShortApp
            WheelGesture.STAR_LONG -> cfg.wheelStarLong to cfg.wheelStarLongApp
            WheelGesture.VOICE_SHORT -> cfg.wheelVoiceShort to cfg.wheelVoiceShortApp
            WheelGesture.VOICE_LONG -> cfg.wheelVoiceLong to cfg.wheelVoiceLongApp
        }
        if (action == WheelAction.DEFAULT) return // the car's own
        val before = beforePress.takeIf { event.type in STAR_TYPES }
        // Whether the car opens a screen of its settings for this press.
        val stockOpens = when (event.type) {
            WheelKey.CAR_SETTING.smsType -> gesture == WheelGesture.STAR_SHORT
            WheelKey.CUSTOM.smsType -> globalAction() != SILENT_ACTION // the silencing was refused
            else -> false
        }
        val since = starPressedAt.coerceAtLeast(System.currentTimeMillis() - LONGEST_SHORT_PRESS_MS)
        val released = SystemClock.elapsedRealtime()
        scope.launch {
            try {
                val front = before?.await() ?: foregroundActivity()
                // Left alone when the driver already had it open, but not when it is the last press that is still being hidden.
                val hide = stockOpens && (!isStockSettings(front) || released < hidingUntil)
                if (hide) {
                    hidingUntil = released + SETTINGS_WATCH_MS
                    hideStockSettings(certain = event.type == WheelKey.CAR_SETTING.smsType, since)
                }
                execute(action, app, gesture, front)
                if (hide && app != STOCK_SETTINGS) keepStockSettingsHidden(since, released + SETTINGS_WATCH_MS)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                log("${gesture.name}->${action.name} failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** The star went down as [type]: what the car does with it is decided on the long press or the release, still to come. */
    private fun onStarDown(type: Int) {
        if (type == WheelKey.CUSTOM.smsType && globalAction() != SILENT_ACTION) {
            log("star arrives as the custom key: silencing the car's action")
            ensureStockAction() // what is stored now may have been picked in the car, and is lost once silenced
            silenceCustomKey()
        }
        if (type == ENERGY_RECOVERY_TYPE) {
            // The car took its own key back, whose action cannot be silenced: ask for the other one again.
            // This key means energy recovery is what the star does now, whatever was recorded or stored before.
            recordStock(ENERGY_RECOVERY_ACTION)
            writeStockGlobals(ENERGY_RECOVERY_ACTION)
            applied = null
            clearApplied()
            scheduleApply("the car's own star key is back")
        }
    }

    /** With this stored the car does nothing on its custom key, neither on a short nor on a long press. */
    private fun silenceCustomKey(): Boolean = writeGlobalAction(SILENT_ACTION, CUSTOM_SPI_KEY)

    /**
     * Closes the settings screen the car opens for a star press: it goes to the back when asked with its own
     * "isSettingShow" extra. Returns once it is gone, so that the action does not open another screen under it.
     *
     * With [certain] the car has already asked for its screen when the key event arrives, so it is asked to leave at once,
     * before it is drawn. Otherwise only once it is up, because asking would open it. Either way it is asked again for as
     * long as it is in front.
     */
    private suspend fun hideStockSettings(certain: Boolean, since: Long) {
        var askedAt: Long? = null
        // Without usage access a screen that comes and goes quickly is not seen, and there would be nothing to check by.
        if (certain && hasUsageAccess()) { askSettingsToHide(); askedAt = SystemClock.elapsedRealtime() }
        var asks = if (askedAt == null) 0 else 1
        var seen = false
        val gone = withTimeoutOrNull(SETTINGS_UP_MS) {
            while (true) {
                val screens = screensSince(since)
                seen = seen || screens.any(::isStockSettings)
                when (hideStep(seen, isStockSettings(screens.lastOrNull()), askedAt?.let { SystemClock.elapsedRealtime() - it })) {
                    HideStep.DONE -> break
                    HideStep.ASK -> { askSettingsToHide(); askedAt = SystemClock.elapsedRealtime(); asks++ }
                    HideStep.WAIT -> {}
                }
                delay(SETTINGS_POLL_MS)
            }
        } != null
        log("stock settings: " + if (gone) "sent to the back (asked $asks times)" else if (seen) "still in front after asking $asks times" else "did not come up")
    }

    /** Asks the car's settings to leave again if they come back in front shortly after a star press. */
    private suspend fun keepStockSettingsHidden(since: Long, until: Long) {
        var askedAt: Long? = null
        while (SystemClock.elapsedRealtime() < until) {
            delay(SETTINGS_POLL_MS)
            val up = isStockSettings(screensSince(since).lastOrNull())
            if (hideStep(seen = true, up, askedAt?.let { SystemClock.elapsedRealtime() - it }) != HideStep.ASK) continue
            log("stock settings came back in front: asked to leave again")
            askSettingsToHide()
            askedAt = SystemClock.elapsedRealtime()
        }
    }

    private fun askSettingsToHide() {
        try {
            context.startActivity(
                Intent().setClassName(STOCK_SETTINGS, STOCK_SETTINGS_ACTIVITY)
                    .putExtra("isSettingShow", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: RuntimeException) {
            log("stock settings not hidden: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun isStockSettings(screen: String?) = screen?.startsWith("$STOCK_SETTINGS/") == true

    /** The screens that came to the front since [since] (wall clock), the one in front now last. */
    private suspend fun screensSince(since: Long): List<String> =
        if (hasUsageAccess()) resumedSince(since)
        else when (TapRelayService.instance?.hasWindowOf(STOCK_SETTINGS, Display.DEFAULT_DISPLAY)) {
            true -> listOf("$STOCK_SETTINGS/")
            false -> emptyList()
            null -> listOfNotNull(TapRelayService.lastCentreScreen)
        }

    private fun scheduleApply(reason: String) {
        if (buttons == null) return
        lastApplyReason = reason
        applyRequests.trySend(Unit)
    }

    private suspend fun applyMapping(reason: String) {
        val cfg = settings.config.value
        val custom = starCustom(cfg)
        val previous = applied ?: if (!custom && leftSilenced()) Applied(WheelMode.VR, WheelKey.CUSTOM.smsType, null) else null
        if (custom) _pickStarAgain.value = false
        if (mappingSatisfied(custom, cfg.wheelMode, previous?.mode)) {
            // Nothing of the star is taken: an action recorded earlier must not be put over what the car is set to later.
            if (!custom) forgetStockAction()
            _status.value = previous?.let(::describe) ?: statusForNoStar(cfg)
            return
        }
        if (!custom) {
            if (previous == null) return // settled above
            log("star: restoring system default ($reason)")
            // Picked in the car since: the car has set both the setting and the key, putting the old one back would undo it.
            val picked = previous.mode == WheelMode.VR && ownStarAction(globalAction(), null, ourActions()) != null
            if (picked) log("star: action ${globalAction()} was picked in the car, left as it is")
            if (picked || restoreStar(ensureStockAction(), previous)) {
                applied = null
                clearApplied()
                forgetStockAction()
                _status.value = statusForNoStar(cfg)
            } else {
                _status.value = "Restore failed (see Debug log)"
                log("star: restore failed; keeping previous mapping and retrying")
            }
            return
        }
        val stock = ensureStockAction()
        if (previous != null) {
            // mappingSatisfied was false: the requested explicit mode differs from the applied one.
            log("switching star mode ${previous.mode} -> ${cfg.wheelMode} ($reason)")
        }
        if (!keysSubscribed) {
            log("star mapping deferred: SMS key listener is not subscribed")
            _status.value = "Waiting for SMS key listener"
            return
        }
        log("applying star mapping ($reason): mode=${cfg.wheelMode} stock=$stock")
        _status.value = "Applying ${cfg.wheelMode}..."
        val result = applyVr()
        log("star mapping: ${result?.let(::describe) ?: "failed"}")
        if (result != null) {
            applied = result
            persistApplied(result)
            _status.value = describe(result)
        } else {
            _status.value = "Mapping failed (see Debug log)"
        }
    }

    private fun statusForNoStar(cfg: QsConfig): String =
        if (cfg.wheelVoiceShort != WheelAction.DEFAULT || cfg.wheelVoiceLong != WheelAction.DEFAULT) "Voice configured; star is system default"
        else "System default"

    private fun describe(a: Applied): String = when (a.mode) {
        WheelMode.CARINFO -> "CarInfo 173 -> SMS ${a.smsType}"
        else -> if (a.starType == null) "Custom key -> SMS ${a.smsType} (clean)" else "VR ${a.starType.vrName} -> SMS ${a.smsType}" +
            if (a.starType == StarKeyType.VEHICLE) " (long press clean; short press: stock settings are closed again)" else " (clean)"
    }

    private fun recordedStock(): Int? = settings.config.value.wheelStockAction.takeIf { it in 0..16 }
        ?: appliedPrefs.getInt(KEY_APPLIED_STOCK, -1).takeIf { it in 0..16 }

    private fun recordStock(stock: Int) {
        settings.update { it.copy(wheelStockAction = stock) }
        appliedPrefs.edit().putInt(KEY_APPLIED_STOCK, stock).commit()
    }

    private fun forgetStockAction() {
        if (recordedStock() == null) return
        settings.update { it.copy(wheelStockAction = -1) }
        appliedPrefs.edit().remove(KEY_APPLIED_STOCK).apply()
    }

    private fun ensureStockAction(): Int {
        ownStarAction(globalAction(), null, ourActions())?.let {
            if (it != recordedStock()) recordStock(it)
            return it
        }
        recordedStock()?.let { return it }
        val current = globalAction()
        // 13 with the custom key's code is this app's own silencing, left behind.
        val stock = current?.takeIf { it in 0..16 && !(it == SILENT_ACTION && globalKeycode() == CUSTOM_SPI_KEY) } ?: DEFAULT_STOCK_ACTION
        recordStock(stock)
        log("stock star action recorded: $stock (global was ${current ?: "unset"})")
        return stock
    }

    private suspend fun applyVr(): Applied? {
        // Already the custom key, the only one that can be silenced fully: asking for another would be a step back.
        // Only while the car's setting is the one of that press, and not one that has a key of its own to come on.
        val sameSetting = globalAction().let { it == SILENT_ACTION || it == appliedPrefs.getInt(KEY_LAST_STAR_ACTION, -1) && StarKeyType.entries.none { t -> t.actionCode == it } }
        if (sameSetting && appliedPrefs.getInt(KEY_LAST_STAR_TYPE, -1) == WheelKey.CUSTOM.smsType && silenceCustomKey()) {
            log("star already arrives as the custom key: kept, the car's action silenced")
            return Applied(WheelMode.VR, WheelKey.CUSTOM.smsType, null)
        }
        // Not WE_CHAT, though it would be silent: a car without it answers "unavailable" to the driver.
        if (!tryStarType(StarKeyType.VEHICLE)) return null
        log("VR VEHICLE: long press is silent, short press opens stock settings, which are then sent to the back")
        return Applied(WheelMode.VR, StarKeyType.VEHICLE.smsType, StarKeyType.VEHICLE)
    }

    private suspend fun tryStarType(type: StarKeyType): Boolean {
        val b = buttons ?: return false
        if (b.vrState.value != ConnectionState.CONNECTED) {
            log("VR ${type.vrName}: vr domain not connected")
            return false
        }
        val before = globalAction()
        val beforeKeycode = globalKeycode()
        if (before == type.actionCode) {
            // The VR service returns early when the stored action already equals the request: move
            // the stored value away first so the service still forwards the SPI key to the MCU.
            if (!writeGlobalAction(if (type.actionCode == 0) 1 else 0, null)) return false
        }
        val sent = b.setStarKey(type)
        if (!sent) {
            log("VR ${type.vrName}: set request failed")
            if (before != null) writeGlobalAction(before, beforeKeycode)
            return false
        }
        var action: Int? = null
        var keycode: Int? = null
        repeat(CONFIRM_POLLS) {
            delay(CONFIRM_POLL_MS)
            action = globalAction()
            keycode = globalKeycode()
            if (action == type.actionCode && keycode == type.spiKey) {
                log("VR ${type.vrName} confirmed: global action=$action keycode=$keycode")
                appliedPrefs.edit().remove(KEY_LAST_STAR_TYPE).apply() // it was of the key before this one
                return true
            }
        }
        log("VR ${type.vrName} not confirmed: global action=$action keycode=$keycode (wanted ${type.actionCode}/${type.spiKey})")
        // Left as moved above, the setting would name an action nobody chose.
        if (before != null) writeGlobalAction(before, beforeKeycode)
        return false
    }

    private suspend fun restoreStar(savedStock: Int, previous: Applied): Boolean {
        val stock = savedStock.takeIf { it in 0..16 } ?: DEFAULT_STOCK_ACTION
        return when (previous.mode) {
            WheelMode.VR -> {
                val stockType = StarKeyType.forAction(stock)
                val ok = if (stockType != null) tryStarType(stockType) else writeStockGlobals(stock)
                if (ok) {
                    // The key stays as it is when the car takes no request for the action: the next press tells ([pickStarAgain]).
                    if (stockType == null) appliedPrefs.edit().putInt(KEY_LAST_STAR_ACTION, stock).apply()
                    val lastType = appliedPrefs.getInt(KEY_LAST_STAR_TYPE, previous.smsType)
                    _pickStarAgain.value = stockType == null && !carServes(lastType, stock)
                }
                log("restore star stock action $stock: " + if (!ok) "failed" else if (stockType != null) "key asked for and confirmed" else "setting written, the car takes no request for its key")
                ok
            }
            WheelMode.CARINFO -> {
                val id = WheelButtons.CAR_SETTING_CUSTOMIZE_KEY
                val module = VDEventCarInfo.MODULE_CAR_SETTING
                if (!car.writeRaw(module, id, stock)) {
                    log("restore star failed: CarInfo $id write to $stock failed")
                    return false
                }
                delay(ECHO_DELAY_MS)
                val read = car.readItem(module, id).firstOrNull()
                val globalOk = writeStockGlobals(stock)
                val confirmed = read == stock && globalOk
                log("restore star stock action $stock: CarInfo $id read=$read globalsOk=$globalOk")
                confirmed
            }
            WheelMode.AUTO -> false
        }
    }

    private fun writeStockGlobals(stock: Int): Boolean = writeGlobalAction(stock, STOCK_SPI_KEYS[stock])

    private fun globalAction(): Int? =
        Settings.Global.getString(cr, KEY_CUSTOM_BUTTON)?.trim()?.toIntOrNull()

    private fun globalKeycode(): Int? =
        Settings.Global.getString(cr, KEY_CUSTOM_BUTTON_KEYCODE)?.trim()?.toIntOrNull()

    private fun writeGlobalAction(action: Int, keycode: Int?): Boolean {
        starWrittenAt = SystemClock.elapsedRealtime()
        return try {
            val actionOk = Settings.Global.putString(cr, KEY_CUSTOM_BUTTON, action.toString())
            val codeOk = keycode == null || Settings.Global.putString(cr, KEY_CUSTOM_BUTTON_KEYCODE, keycode.toString())
            if (!actionOk || !codeOk) log("global write $action/$keycode refused (action=$actionOk keycode=$codeOk)")
            actionOk && codeOk
        } catch (e: RuntimeException) {
            log("global write $action/$keycode failed: ${e.message ?: e.javaClass.simpleName}")
            false
        }
    }

    private fun persistApplied(value: Applied) {
        appliedPrefs.edit()
            .putString(KEY_APPLIED_MODE, value.mode.name)
            .putInt(KEY_APPLIED_SMS, value.smsType)
            .putString(KEY_APPLIED_TYPE, value.starType?.name)
            .apply()
    }

    private fun clearApplied() {
        appliedPrefs.edit().remove(KEY_APPLIED_MODE).remove(KEY_APPLIED_SMS).remove(KEY_APPLIED_TYPE).apply()
    }

    private fun loadApplied(): Applied? {
        val mode = appliedPrefs.getString(KEY_APPLIED_MODE, null)
            ?.let { runCatching { WheelMode.valueOf(it) }.getOrNull() } ?: return null
        val sms = appliedPrefs.getInt(KEY_APPLIED_SMS, -1)
        val type = appliedPrefs.getString(KEY_APPLIED_TYPE, null)
            ?.let { runCatching { StarKeyType.valueOf(it) }.getOrNull() }
        if (mode == WheelMode.AUTO || sms !in 0..255) return null
        if (mode == WheelMode.VR && type == null && sms != WheelKey.CUSTOM.smsType) return null
        return Applied(mode, sms, type)
    }

    // --- actions -----------------------------------------------------------------------------

    /** [front]: the screen that was in front when the key went down, as "package/class". */
    private suspend fun execute(action: WheelAction, appPkg: String?, gesture: WheelGesture, front: String?) {
        val label = "${gesture.name}->${action.name}"
        when (action) {
            WheelAction.DEFAULT -> return
            WheelAction.OPEN_APP -> {
                val pkg = appPkg
                val error = launchPackage(pkg)
                log("$label: " + if (error == null) "opened $pkg" else "failed: $error")
            }
            WheelAction.OPEN_DRAWER -> {
                if (!OverlayService.canDraw(context)) log("$label: overlay permission missing")
                else {
                    OverlayService.toggleTop(context)
                    log("$label: drawer toggled")
                }
            }
            WheelAction.ASSISTANT -> {
                val assistant = Assistant.instance
                if (assistant?.canConverse != true) log("$label: the assistant is off, has no key, or the drawer is not running")
                else {
                    log("$label: conversation ${if (assistant.toggle()) "started" else "ended"}")
                }
            }
            WheelAction.BATTERY_MODE -> {
                val current = car.state.value.batteryMode
                val next = nextBatteryMode(current)
                val ok = car.writeRawAndRefresh(VDEventCarInfo.MODULE_NEW_ENERGY, NewEnergyIds.ITEM_SOC_MANAGER_TYPE, next.command)
                log("$label: battery ${current?.name ?: "?"} -> ${next.name} " + if (ok) "sent" else "failed (car not connected)")
            }
            WheelAction.REGEN_MODE -> {
                val current = car.state.value.regen
                val next = nextRegen(current)
                val ok = car.writeRawAndRefresh(VDEventCarInfo.MODULE_NEW_ENERGY, NewEnergyIds.ITEM_ENERGY_RECYCLE_LEVEL, next.command)
                log("$label: regen ${current?.name ?: "?"} -> ${next.name} " + if (ok) "sent" else "failed (car not connected)")
            }
            WheelAction.CLIMATE_PANEL -> {
                val serviceOk = requestClimatePanel()
                val itemOk = car.openClimatePanel()
                log("$label: stock climate panel requested (service=$serviceOk item9=$itemOk)")
            }
            WheelAction.MEDIA_NAV_TOGGLE -> toggleMediaNav(label, front?.substringBefore('/'))
            WheelAction.RECENTS -> log("$label: recent apps (front=${front ?: "?"}): ${toggleRecents(front)}")
            WheelAction.PROJECT_CLUSTER -> projectToCluster(label, front?.substringBefore('/'))
        }
    }

    private fun requestClimatePanel(): Boolean = runCatching {
        context.startService(
            Intent().setClassName("com.desaysv.svhvac", "com.desaysv.svhvac.service.HvacService")
                .putExtra("type", "com.desaysv.svhvac.OPEN_PANEL")
        )
    }.onFailure { log("climate service failed: ${it.message ?: it.javaClass.simpleName}") }.isSuccess

    /**
     * Opens the car's own recent apps, or closes them when they are in [front]. The car fills that screen only after its
     * bar's button was pressed once since the car's interface started; before that it comes up empty, and the button is
     * pressed instead. This app's own list is for when neither works. Returns what was done, for the log.
     */
    private suspend fun toggleRecents(front: String?): String {
        if (front == TapRelayService.CAR_RECENTS) {
            context.sendBroadcast(Intent(CLOSE_CAR_RECENTS))
            return "car's screen closed"
        }
        // Without this service there is no telling an empty screen from a filled one.
        val relay = TapRelayService.instance
        if (relay == null || front == "${context.packageName}/${RecentAppsActivity::class.java.name}") {
            RecentAppsActivity.toggle(context, front)
            return "own list (tap pass-through on=${relay != null})"
        }
        val (pkg, cls) = TapRelayService.CAR_RECENTS.split('/')
        val started = runCatching { context.startActivity(Intent().setClassName(pkg, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { log("car's recent apps not started: ${it.message ?: it.javaClass.simpleName}") }.isSuccess
        if (started) {
            if (recentsFilled(relay)) return "car's screen opened"
            context.sendBroadcast(Intent(CLOSE_CAR_RECENTS)) // the button closes the screen when it is in front
            delay(RECENTS_CLOSE_MS)
        }
        val pressed = withContext(worker) { relay.pressRecentsButton() }
        if (pressed) {
            if (recentsFilled(relay)) return "car's screen opened with the bar's button"
            relay.forgetRecentsButton()
        }
        RecentAppsActivity.toggle(context, null)
        return "car's screen not shown, own list (bar's button pressed=$pressed)"
    }

    private suspend fun recentsFilled(relay: TapRelayService): Boolean = withContext(worker) {
        withTimeoutOrNull(RECENTS_FILL_MS) { while (!relay.carRecentsFilled()) delay(SETTINGS_POLL_MS) } != null
    }

    private suspend fun toggleMediaNav(label: String, foreground: String?) {
        val mediaState = media.state.value
        val mediaPkg = mediaTarget(
            mediaState.playing,
            mediaState.openPackage,
            mediaState.packageName,
            mediaState.recent.map { it.packageName },
        )
        val navApps = NavStore.installedApps(context)
        val navPkg = chooseNavTarget(
            active = NavStore.state.value?.packageName,
            openInBackground = withContext(worker) { navOpenInBackground(navApps, foreground) },
            last = NavStore.lastNavPackage,
            fallback = NavStore.navPackage(context),
        )
        val target = mediaNavChoice(foreground, mediaPkg, navPkg, navApps)
        if (target == null) {
            log("$label: no media or navigation app available")
            return
        }
        val error = if (target == mediaPkg && target == mediaState.openPackage) {
            if (media.openApp()) null else launchPackage(target)
        } else launchPackage(target)
        log("$label: foreground=${foreground ?: "?"} media=$mediaPkg nav=$navPkg -> $target " + (error?.let { "failed: $it" } ?: "opened"))
    }

    private suspend fun projectToCluster(label: String, foreground: String?) {
        val shown = cluster.onCluster.value
        when (val move = clusterMove(foreground, shown, context.packageName)) {
            is ClusterMove.Send -> {
                val ok = cluster.sendToCluster(move.packageName)
                log("$label: sent ${move.packageName} to cluster in place of $shown ok=$ok")
            }
            ClusterMove.BringBack -> {
                val ok = cluster.bringBack()
                log("$label: brought $shown back from cluster ok=$ok")
            }
            ClusterMove.Nothing -> log("$label: no foreground app to project (foreground=$foreground)")
        }
    }

    private fun launchPackage(pkg: String?): String? {
        if (pkg.isNullOrBlank()) return "no app selected"
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: return "no launch entry for $pkg"
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            null
        } catch (e: RuntimeException) {
            e.message ?: e.javaClass.simpleName
        }
    }

    private suspend fun foregroundActivity(): String? =
        if (!hasUsageAccess()) TapRelayService.lastCentreScreen
        else resumedSince(System.currentTimeMillis() - LOOKBACK_MS).lastOrNull()

    private suspend fun resumedSince(since: Long): List<String> = withContext(worker) {
        val events = usage.queryEvents(since, System.currentTimeMillis()) ?: return@withContext emptyList()
        val event = UsageEvents.Event()
        buildList {
            while (events.getNextEvent(event)) {
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) add("${event.packageName}/${event.className}")
            }
        }
    }

    private fun navOpenInBackground(navApps: List<String>, foreground: String?): String? {
        if (navApps.isEmpty() || !hasUsageAccess()) return null
        val now = System.currentTimeMillis()
        val stats = usage.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - NAV_OPEN_WINDOW_MS, now) ?: return null
        return stats.asSequence()
            .filter { it.packageName in navApps && it.packageName != foreground && it.lastTimeUsed > 0 }
            .maxByOrNull { it.lastTimeUsed }?.packageName
    }

    private fun hasUsageAccess(): Boolean = appOps.unsafeCheckOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName,
    ) == AppOpsManager.MODE_ALLOWED

    private fun log(line: String) {
        Log.i(TAG, line)
        DebugLog.add("wheel-${logSequence.incrementAndGet()}-${System.currentTimeMillis()}", line)
    }

    companion object {
        private const val TAG = "QsWheel"
        private const val KEY_CUSTOM_BUTTON = "com.desaysv.vehiclesetting.key_custom_button"
        private const val KEY_CUSTOM_BUTTON_KEYCODE = "com.desaysv.vehiclesetting.key_custom_button.keycode"
        private const val KEY_APPLIED_MODE = "applied_mode"
        private const val KEY_APPLIED_SMS = "applied_sms_type"
        private const val KEY_APPLIED_TYPE = "applied_star_type"
        private const val KEY_APPLIED_STOCK = "stock_action"
        private const val KEY_LAST_STAR_TYPE = "last_star_type"
        /** The car's setting at that press. */
        private const val KEY_LAST_STAR_ACTION = "last_star_action"
        private const val KEY_ASSISTANT_SUSPENDED = "assistant_suspended"
        private const val SUSPEND_AGAIN_MS = 60_000L
        private const val SWITCH_SETTLE_MS = 500L
        /** A conversation has pauses with nothing on the bar, as between a question and a message read out. */
        private const val RESUME_AFTER_MS = 3_000L
        private const val STILL_DEAD_MS = 700L
        /** The stored action the car has no branch for on its custom key, and that key's code. */
        private const val SILENT_ACTION = 13
        private const val CUSTOM_SPI_KEY = 32
        private const val OWN_WRITE_MS = 2_000L
        /** The star action this car's settings uses when nothing is stored (PHEV T1EJ default). */
        private const val DEFAULT_STOCK_ACTION = 11
        internal const val STOCK_SETTINGS = "com.desaysv.setting"
        private const val STOCK_SETTINGS_ACTIVITY = "com.desaysv.setting.ui.activity.SettingActivity"
        private const val SETTINGS_UP_MS = 1_500L
        private const val SETTINGS_POLL_MS = 60L
        /** How long after a star press the car's settings are kept from coming back in front. */
        private const val SETTINGS_WATCH_MS = 2_000L
        private const val LONGEST_SHORT_PRESS_MS = 1_000L
        /** The car's recent-apps screen goes to the back on this broadcast. */
        private const val CLOSE_CAR_RECENTS = "close_recent"
        private const val RECENTS_FILL_MS = 1_500L
        private const val RECENTS_CLOSE_MS = 400L
        /** Stock action code to the SPI key the car sends to the MCU (0..16). */
        private val STOCK_SPI_KEYS = mapOf(
            0 to 32, 1 to 11, 2 to 84, 3 to 33, 4 to 24, 5 to 3, 6 to 92, 7 to 79, 8 to 86,
            9 to 77, 10 to 78, 11 to 95, 12 to 4, 13 to 42, 14 to 66, 15 to 67, 16 to 124,
        )
        private const val APPLY_DEBOUNCE_MS = 300L
        private const val RETRY_MS = 20_000L
        private const val ECHO_DELAY_MS = 400L
        private const val CONFIRM_POLLS = 6
        private const val CONFIRM_POLL_MS = 200L
        private const val LOOKBACK_MS = 60 * 60 * 1000L
        private const val NAV_OPEN_WINDOW_MS = 12 * 60 * 60 * 1000L
    }
}
