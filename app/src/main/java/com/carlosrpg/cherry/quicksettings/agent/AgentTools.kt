package com.carlosrpg.cherry.quicksettings.agent

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.jconfig.carbus.carinfo.BatteryMode
import app.jconfig.carbus.carinfo.CarItemCatalog
import app.jconfig.carbus.carinfo.WriteCare
import app.jconfig.carbus.carinfo.ClimateSwitch
import app.jconfig.carbus.carinfo.RegenLevel
import com.carlosrpg.cherry.quicksettings.app
import com.carlosrpg.cherry.quicksettings.car.Assist
import com.carlosrpg.cherry.quicksettings.media.VolumeChannel
import com.carlosrpg.cherry.quicksettings.nav.NavStore
import com.carlosrpg.cherry.quicksettings.overlay.TapRelayService
import com.carlosrpg.cherry.quicksettings.phone.PhoneBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the assistant can do, as the functions the model may call. The car goes through the same command
 * table the phones use ([PhoneBackend]), so the assistant can do nothing the drawer can't and every gate
 * of the drawer holds (ignition, speed, the second yes before a safety function goes off: [ConfirmGate]).
 * The rest of the car library is reached item by item through its catalogue ([CarItemCatalog]): any item can
 * be read, and only the catalogue's writable items can be written, with its values and its care (P only, or
 * the driver's spoken yes for a driving aid). Other apps are opened by intent or operated through the
 * accessibility service.
 */
class AgentTools(
    private val context: Context,
    private val backend: PhoneBackend,
    private val store: AgentStore,
    private val gate: ConfirmGate,
    private val showOptions: (title: String, html: String) -> Unit,
) {
    private val car = context.app.car

    val declarations: JSONArray = JSONArray()
        .put(tool("car_state", "Current state of the car and of what the drawer shows: climate, battery and fuel, range, regeneration, driver assist, speed, media being played and its volume, navigation route, weather."))
        .put(
            tool(
                "car_command",
                "Changes something in the car or its media/navigation. Actions and their value: " +
                    "climate.setDriverTemp (°C), climate.setPassengerTemp (°C, only while zones are not synced), climate.setFan (level), " +
                    "climate.toggle (${names<ClimateSwitch>()}), energy.setRegen (${names<RegenLevel>()}), energy.setBatteryMode (${names<BatteryMode>()}), " +
                    "energy.setHoldTarget (percent), assist.toggle (${names<Assist>()}), assist.cycleCollisionWarning, " +
                    "media.playPause, media.next, media.previous, media.search (what to play; app = the media app to play it in, default the remembered audio_app), media.playRecent (package of a recent media app), " +
                    "media.setVolume (level; channel ${names<VolumeChannel>()}; see car_state for the maximum), media.toggleMute, " +
                    "nav.search (destination, opens in the navigation app), nav.stop (ends the route), nav.toggleCluster (map to or from the instrument cluster), " +
                    "app.bringToFront (MEDIA or NAV). Answers ok, or blocked with the reason.",
                listOf(
                    Param("action", "string", "One of the actions above."),
                    Param("value", "string", "The action's value, when it takes one."),
                    Param("channel", "string", "Only for media.setVolume."),
                    Param("app", "string", "Only for media.search: package or label of the media app."),
                ),
                required = listOf("action"),
            )
        )
        .put(tool("car_items", "Lists the car items beyond car_state and car_command: odometer and trip figures, gear, drive mode, EV/HEV, seat heating and ventilation, steering wheel heating, sunroof and sunshade, head-up display, start-stop, more driving aids. Each line gives module, id, meaning, how well it is verified on this car, and whether it can be written."))
        .put(
            tool(
                "car_item_read", "Reads one car item: its raw value and, for a listed item, the decoded one. An id that is not listed may not exist: it then reads 0.",
                listOf(Param("module", "string", "Module name as in car_items, e.g. READONLY_INFO."), Param("id", "integer", "Item id.")), listOf("module", "id"),
            )
        )
        .put(
            tool(
                "car_item_write", "Writes one listed, writable car item with one of the values its line names, then returns the value read back. Answers ok, or blocked with the reason.",
                listOf(Param("module", "string", "Module name."), Param("id", "integer", "Item id."), Param("value", "integer", "The value to write.")),
                listOf("module", "id", "value"),
            )
        )
        .put(tool("list_apps", "The apps installed on the head unit: label and package."))
        .put(tool("open_app", "Opens an app and returns what its screen shows.", listOf(Param("app", "string", "Package name or the app's label.")), listOf("app")))
        .put(
            tool(
                "open_url", "Opens a link in the app that handles it (https, geo:, tel:, an app's own deep link) and returns the screen.",
                listOf(Param("url", "string", "The link."), Param("app", "string", "Package that must open it; optional.")), listOf("url"),
            )
        )
        .put(tool("screen_read", "Lists what is on screen now: numbered items with their text, what can be done with each, and their position."))
        .put(
            tool(
                "screen_tap", "Presses an item of the latest screen listing (id), or a point (x, y) when the target is not listed. Returns the new screen.",
                listOf(Param("id", "integer", "Item number."), Param("x", "integer", "Screen x."), Param("y", "integer", "Screen y.")),
            )
        )
        .put(
            tool(
                "screen_type", "Replaces the text of an editable item. Returns the new screen.",
                listOf(Param("id", "integer", "Item number."), Param("text", "string", "The text."), Param("submit", "boolean", "Press enter afterwards (search, send).")),
                listOf("id", "text"),
            )
        )
        .put(
            tool(
                "screen_scroll", "Scrolls a list one page. Returns the new screen.",
                listOf(Param("direction", "string", "down or up."), Param("id", "integer", "Scrollable item; optional.")), listOf("direction"),
            )
        )
        .put(tool("press_key", "Presses back or home. Returns the new screen.", listOf(Param("key", "string", "back or home.")), listOf("key")))
        .put(tool("location", "Where the car is now: latitude, longitude, town, how old the fix is, and the speed."))
        .put(
            tool(
                "search",
                "Looks something up on the internet and returns the facts: places around the car or anywhere (restaurants, fuel, chargers, shops, with address, rating and opening hours), " +
                    "news, weather elsewhere, prices, general knowledge. This is the way to find or compare things; the navigation app is only for driving to a place already chosen.",
                listOf(
                    Param("query", "string", "What to look up, in plain words. Name the town or area when the driver named one."),
                    Param("nearby", "boolean", "True when it is about places around the car: its position is added for you."),
                ),
                listOf("query"),
            )
        )
        .put(
            tool(
                "show_options",
                "Shows the driver a panel of choices on the car's screen, to pick by voice or by touch. Use it whenever there are several results to choose from.",
                listOf(
                    Param("title", "string", "A few words over the choices, in the driver's language."),
                    Param(
                        "html", "string",
                        "The choices as an HTML fragment, in the driver's language: no <html> or <head>; scripts and remote images are blocked. " +
                            "Each choice is a link, six at most: <a href=\"pick:NAME\">NAME<small>one line of detail (distance, address, artist)</small></a>. " +
                            "NAME comes back to you when touched, so it must be enough to act on.",
                    ),
                ),
                listOf("title", "html"),
            )
        )
        .put(
            tool(
                "remember", "Keeps a fact about the driver for every later conversation; an empty value forgets it.",
                listOf(Param("key", "string", "Short name, e.g. audio_app, video_app, navigation_app, communication_app, browser_app, home_address."), Param("value", "string", "What to keep; for an app, its package.")),
                listOf("key", "value"),
            )
        )

    /** Runs [call]; call on the main thread (car commands run there, as the drawer's do). Never throws. */
    suspend fun run(call: ToolCall): JSONObject = try {
        dispatch(call.name, call.args)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        fail(e.message ?: e.javaClass.simpleName)
    }

    private suspend fun dispatch(name: String, a: JSONObject): JSONObject = when (name) {
        "car_state" -> backend.state().apply { remove("layout") }
        "car_command" -> carCommand(a)
        "car_items" -> JSONObject().put("items", CarItemCatalog.describe()).put("otherModules", JSONArray(CarItemCatalog.modules.keys))
        "car_item_read" -> {
            val module = moduleOf(a) ?: return fail("unknown module; see car_items")
            val id = a.optInt("id", -1)
            val raw = car.readItem(module, id)
            val item = CarItemCatalog.find(module, id)
            JSONObject().put("ok", raw.isNotEmpty()).put("raw", JSONArray(raw.toList())).apply {
                if (item != null) put("name", item.name).put("meaning", item.meaning).put("confidence", item.confidence.name)
                    .put("value", CarItemCatalog.decode(item, raw) ?: JSONObject.NULL)
                else put("note", "not a listed item: 0 may only mean it does not exist")
            }
        }
        "car_item_write" -> itemWrite(a)
        "list_apps" -> JSONObject().put("apps", JSONArray(launchables().map { (label, pkg) -> "$label = $pkg" }))
        "open_app" -> {
            val pkg = resolveApp(a.optString("app")) ?: return fail("no such app; see list_apps")
            context.startActivity(context.packageManager.getLaunchIntentForPackage(pkg)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            acted(true, LAUNCH_SETTLE_MS)
        }
        "open_url" -> {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(a.optString("url"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            a.optString("app").takeIf { it.isNotBlank() }?.let { intent.setPackage(resolveApp(it) ?: it) }
            if (intent.resolveActivity(context.packageManager) == null) return fail("no app opens this link")
            context.startActivity(intent)
            acted(true, LAUNCH_SETTLE_MS)
        }
        "screen_read" -> acted(true, 0)
        "screen_tap" -> screen { s ->
            when {
                a.has("id") -> s.clickNode(a.optInt("id", -1))
                a.has("x") && a.has("y") -> true.also { s.tap(a.optInt("x").toFloat(), a.optInt("y").toFloat()) {} }
                else -> false
            }
        }
        "screen_type" -> screen { it.typeInto(a.optInt("id", -1), a.optString("text"), a.optBoolean("submit")) }
        "screen_scroll" -> screen { it.scrollNode(if (a.has("id")) a.optInt("id") else null, forward = a.optString("direction") != "up") }
        "press_key" -> screen {
            when (a.optString("key")) {
                "back" -> it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                "home" -> it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                else -> false
            }
        }
        "location" -> {
            val fix = context.app.weather.position() ?: return fail("the car's position is not known: no location permission, or no fix yet")
            JSONObject().put("ok", true).put("latitude", fix.latitude).put("longitude", fix.longitude)
                .put("town", context.app.weather.townAt(fix.latitude, fix.longitude) ?: JSONObject.NULL)
                .put("fixAgeSeconds", (System.currentTimeMillis() - fix.time) / 1000).put("speedKmh", if (fix.hasSpeed()) (fix.speed * 3.6f).toInt() else JSONObject.NULL)
        }
        "search" -> search(a.optString("query").trim(), a.optBoolean("nearby"))
        "show_options" -> {
            val html = a.optString("html")
            if (html.isBlank()) return fail("html missing")
            runCatching { showOptions(a.optString("title"), html) }.fold(
                { JSONObject().put("ok", true).put("note", "the choices are on screen. Now ask the driver which one, in a few words ending in a question mark, and do nothing else until they answer by voice or touch") },
                { fail("the panel cannot be shown on this car (${it.message}): name up to three choices aloud and ask which one") },
            )
        }
        "remember" -> {
            val key = a.optString("key")
            val value = a.optString("value")
            if (key.isBlank()) return fail("key missing")
            store.remember(key, value)
            // The drawer's navigation card and nav.search follow the remembered navigation app.
            if (key.trim().lowercase() == "navigation_app" && context.packageManager.getLaunchIntentForPackage(value) != null) {
                context.app.settings.update { it.copy(navApp = value) }
            }
            JSONObject().put("ok", true)
        }
        else -> fail("unknown function")
    }

    private suspend fun carCommand(a: JSONObject): JSONObject {
        val action = a.optString("action")
        val value = a.optString("value").trim()
        if (action == "nav.stop") return JSONObject().put("ok", NavStore.stopRoute())
        if (action == "media.search") return mediaSearch(value, a.optString("app"))
        val args = JSONObject()
        ARG[action]?.let { args.put(it, value.toIntOrNull() ?: value) }
        if (action == "media.setVolume") args.put("channel", a.optString("channel").ifBlank { VolumeChannel.MEDIA.name })
        // The model's own "confirm" never reaches the car: only the driver's spoken yes sets it.
        val signature = "$action $value"
        if (action.startsWith("assist.")) args.put("confirm", gate.confirmed(signature))
        val result = backend.command(action, args, remote = false)
        if (result.optString("blocked") == "NEEDS_CONFIRM") gate.asked(signature)
        return result
    }

    /** "Play X", in the app named, remembered, playing or last played; with none known the model is told to ask. */
    private suspend fun mediaSearch(query: String, app: String): JSONObject {
        if (query.isEmpty()) return blocked("BAD_ARGS")
        val media = context.app.media
        val apps = withContext(context.app.workerDispatcher) { media.mediaApps() }
        val pkg = (if (app.isBlank()) null else matchApp(app, apps.map { it.value to it.key } + launchables()))
            ?: store.config.value.memories["audio_app"]?.takeIf { context.packageManager.getLaunchIntentForPackage(it) != null || it in apps }
            // No guessing from what happens to be playing (it may be the radio): with no default yet, the driver is asked once.
            ?: return fail("no default music app yet: ask the driver which app to use (installed: ${apps.values.joinToString()}), remember it as audio_app, then search again with app")
        val before = media.state.value.takeIf { it.packageName == pkg }?.title
        val how = media.searchIn(pkg, query)
            ?: return acted(false, 0).put("app", pkg).put("error", "the app is open but took no search: use its screen (search field, results) to play it")
        // What plays a few seconds on is the only proof: the answer to the driver must come from it.
        var playing = JSONObject()
        for (check in 1..PLAY_CHECKS) {
            delay(PLAY_CHECK_MS)
            media.refreshNow()
            val now = media.state.value
            playing = JSONObject().put("app", now.packageName ?: JSONObject.NULL).put("title", now.title ?: JSONObject.NULL)
                .put("artist", now.artist ?: JSONObject.NULL).put("playing", now.playing)
            // The track that was already on does not count: the new one takes a moment to load.
            if (now.playing && now.packageName == pkg && now.title != before) break
        }
        // Playing in that app: nothing more to do, and no screen listing that would invite a needless press.
        if (playing.optBoolean("playing") && playing.opt("app") == pkg && playing.opt("title") != before) {
            return JSONObject().put("ok", true).put("app", pkg).put("sentBy", how).put("nowPlaying", playing)
                .put("note", "it is playing: tell the driver what plays. Touch the screen only if this is clearly not what was asked for")
        }
        return acted(true, 0).put("app", pkg).put("sentBy", how).put("nowPlaying", playing)
            .put("note", "nothing new is playing in this app yet (nowPlaying may still be the earlier track): if the screen lists results, press the first fitting one; if the screen already shows what was asked, say so; otherwise say what happened")
    }

    /**
     * A look-up with Google's search (or, around the car, its maps) through Gemini; around the car, plain search with
     * the position in words is the second try. Gemini's free plan has neither tool (every model answers "quota
     * exceeded", checked 2026-12): the key's project needs billing switched on, and the driver is told so.
     */
    private suspend fun search(query: String, nearby: Boolean): JSONObject {
        if (query.isEmpty()) return fail("query missing")
        val fix = if (nearby) context.app.weather.position() else null
        if (nearby && fix == null) return fail("the car's position is not known: ask the driver for the town or area, then search again with it in the query and nearby false")
        val near = fix?.let { it.latitude to it.longitude }
        val town = near?.let { context.app.weather.townAt(it.first, it.second) }
        return withContext(Dispatchers.IO) {
            val key = store.apiKey
            val models = modelsToTry(store.config.value).take(LOOK_UP_MODELS)
            var refused: Exception? = null
            for (maps in if (near != null) listOf(true, false) else listOf(false)) {
                val question = if (near == null || maps) query else "$query. Near latitude ${near.first}, longitude ${near.second}${town?.let { " ($it)" }.orEmpty()}."
                for (model in models) {
                    try {
                        return@withContext JSONObject().put("ok", true).put("answer", Gemini.lookUp(key, model, question, near.takeIf { maps }))
                            .put("source", if (maps) "Google Maps" else "Google Search")
                    } catch (e: java.io.IOException) {
                        android.util.Log.i("QsAgent", "look-up refused by $model (${if (maps) "maps" else "search"}): ${(e as? GeminiException)?.status ?: ""} ${e.message?.take(MAX_ERROR)}")
                        refused = e
                    }
                }
            }
            fail("search did not work (${refused?.message?.take(MAX_ERROR)}): tell the driver that looking things up needs a Gemini key with billing switched on, and offer to look in the navigation app instead; use it only on their yes")
        }
    }

    private fun moduleOf(a: JSONObject): Int? = CarItemCatalog.modules[a.optString("module").trim().uppercase().removePrefix("MODULE_")]

    private suspend fun itemWrite(a: JSONObject): JSONObject {
        val module = moduleOf(a) ?: return fail("unknown module; see car_items")
        val item = CarItemCatalog.find(module, a.optInt("id", -1)) ?: return blocked("NOT_LISTED")
        if (!a.has("value")) return blocked("BAD_VALUE")
        val value = a.optInt("value", Int.MIN_VALUE)
        // A driving aid changes only on the driver's spoken yes, on as well as off.
        val signature = "item ${item.module}/${item.id}=$value"
        if (item.write == WriteCare.CONFIRM && !gate.confirmed(signature)) {
            gate.asked(signature)
            return blocked("NEEDS_CONFIRM")
        }
        val before = car.readItem(item.module, item.id)
        car.writeItem(item, value)?.let { return blocked(it) }
        delay(ITEM_SETTLE_MS)
        return JSONObject().put("ok", true).put("before", JSONArray(before.toList()))
            .put("readBack", JSONArray(car.readItem(item.module, item.id).toList())).put("confidence", item.confidence.name)
    }

    private fun blocked(why: String) = JSONObject().put("ok", false).put("blocked", why)

    /** Runs [action] on the accessibility service, then returns the screen it leaves. */
    private suspend fun screen(action: (TapRelayService) -> Boolean): JSONObject {
        val service = TapRelayService.instance ?: return fail(NO_SCREEN)
        val ok = withContext(Dispatchers.Default) { action(service) }
        return if (ok) acted(true, TAP_SETTLE_MS) else acted(false, 0).put("error", "nothing done: read the screen again and use its item numbers")
    }

    /** The result of an action with the screen as it is after [settleMs]. */
    private suspend fun acted(ok: Boolean, settleMs: Long): JSONObject {
        delay(settleMs)
        val service = TapRelayService.instance
        val listing = if (service == null) NO_SCREEN else withContext(Dispatchers.Default) { service.readScreen() }
        return JSONObject().put("ok", ok).put("screen", listing)
    }

    private fun fail(why: String) = JSONObject().put("ok", false).put("error", why)

    /** Label and package of every app with a launcher entry. */
    private fun launchables(): List<Pair<String, String>> {
        val pm = context.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .filter { it.second != context.packageName }.distinctBy { it.second }.sortedBy { it.first.lowercase() }
    }

    private fun resolveApp(name: String): String? = matchApp(name, launchables())

    private class Param(val name: String, val type: String, val description: String)

    private fun tool(name: String, description: String, params: List<Param> = emptyList(), required: List<String> = emptyList()): JSONObject {
        val declaration = JSONObject().put("name", name).put("description", description)
        if (params.isEmpty()) return declaration
        val properties = JSONObject()
        params.forEach { properties.put(it.name, JSONObject().put("type", it.type).put("description", it.description)) }
        return declaration.put("parameters", JSONObject().put("type", "object").put("properties", properties).put("required", JSONArray(required)))
    }

    private inline fun <reified E : Enum<E>> names() = enumValues<E>().joinToString(", ") { it.name }

    private companion object {
        const val LAUNCH_SETTLE_MS = 2_000L
        const val TAP_SETTLE_MS = 900L
        /** After a media search: looks at what plays every [PLAY_CHECK_MS], up to [PLAY_CHECKS] times, until a new track is on. */
        const val PLAY_CHECK_MS = 1_500L
        const val PLAY_CHECKS = 8
        const val ITEM_SETTLE_MS = 700L
        const val LOOK_UP_MODELS = 2
        const val MAX_ERROR = 160
        const val NO_SCREEN = "screen access is off: the driver must switch on the accessibility service \"QuickSettings tap pass-through\""

        /** The one argument each command takes, by the name the command table knows it. */
        val ARG = mapOf(
            "climate.setDriverTemp" to "c", "climate.setPassengerTemp" to "c", "climate.setFan" to "level", "climate.toggle" to "switch",
            "energy.setRegen" to "level", "energy.setBatteryMode" to "mode", "energy.setHoldTarget" to "percent", "assist.toggle" to "assist",
            "media.playRecent" to "packageName", "media.search" to "query", "media.setVolume" to "value", "nav.search" to "query",
            "app.bringToFront" to "which",
        )
    }
}

/** The package [name] means among [apps] (label to package): a package as given, else a label, exact before partial. */
internal fun matchApp(name: String, apps: List<Pair<String, String>>): String? {
    val wanted = plain(name)
    if (wanted.isEmpty()) return null
    return apps.firstOrNull { it.second == name.trim() }?.second
        ?: apps.firstOrNull { plain(it.first) == wanted }?.second
        ?: apps.firstOrNull { plain(it.first).contains(wanted) }?.second
}
