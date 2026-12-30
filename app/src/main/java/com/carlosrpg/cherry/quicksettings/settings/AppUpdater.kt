package com.carlosrpg.cherry.quicksettings.settings

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.StringRes
import com.carlosrpg.cherry.quicksettings.BuildConfig
import com.carlosrpg.cherry.quicksettings.R
import com.carlosrpg.cherry.quicksettings.messages.WhatsApp
import com.carlosrpg.cherry.quicksettings.nav.DebugLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** An app of the car installed and updated from here: the latest release of [repo], whose tags are [tagPrefix] and the APK's version name. */
enum class CarApp(val packageName: String, val repo: String, val tagPrefix: String, @StringRes val title: Int, val asksDpi: Boolean = false) {
    WAZE("com.carlosrpg.waze", "carlosrpg/waze-notify-patcher", "waze-", R.string.waze_title, asksDpi = true),
    /** The patched build keeps Google Maps' own id: over an unpatched Maps (another signing key) the install is refused. */
    MAPS("com.google.android.apps.maps", "carlosrpg/maps-cluster-patcher", "maps-", R.string.maps_title, asksDpi = true),
    WHATSAPP(WhatsApp.PACKAGE, "carlosrpg/WhatsApp-Automotive", "v", R.string.whatsapp_title),
    /** The car's own Android Auto, made to draw on the cluster too. Its first install needs its repository's page, which grants its permissions. */
    ANDROID_AUTO("com.carlosrpg.autosink", "carlosrpg/android-auto-cluster-patcher", "v", R.string.android_auto_title),
}

/**
 * The newest main build, as CI publishes it to GitHub Pages (`latest/`), and its install through
 * a PackageInstaller session: Android shows its own confirm screen, as for a file-manager install.
 * Also the car's other apps ([CarApp]), from their repositories' latest GitHub releases.
 */
object AppUpdater {
    private const val BASE = "https://carlosrpg.github.io/QuickSettings/latest/"
    const val ACTION_RESULT = "com.carlosrpg.cherry.quicksettings.UPDATE_RESULT"
    const val RESULT_PERMISSION = "com.carlosrpg.cherry.quicksettings.permission.UPDATE_RESULT"
    /** The result of an install started by [updateAll]; apart from [ACTION_RESULT], which the settings screen answers. */
    private const val ACTION_AUTO_RESULT = "com.carlosrpg.cherry.quicksettings.AUTO_UPDATE_RESULT"
    /** How long the user gets on Android's confirm screen before [updateAll] moves on. */
    private const val CONFIRM_TIMEOUT_MS = 5 * 60_000L

    /** What is out of date: this app's newer version, and the releases of the [CarApp]s installed at another version. */
    data class Pending(val app: String? = null, val others: Map<CarApp, Release> = emptyMap()) {
        val any get() = app != null || others.isNotEmpty()
    }

    /** The newest versions found: this app's, and the release of each [CarApp], installed or not. */
    data class Latest(val app: String? = null, val others: Map<CarApp, Release> = emptyMap())

    private val _latest = MutableStateFlow(Latest())
    /** Set by [refresh]: the settings screen shows it. */
    val latest: StateFlow<Latest> = _latest.asStateFlow()

    private val _pending = MutableStateFlow(Pending())
    /** Set by [refresh]: the top bar's update mark and the drawer's update button follow it. */
    val pending: StateFlow<Pending> = _pending.asStateFlow()

    private val _progress = MutableStateFlow<Float?>(null)
    /** The download of the [updateAll] in progress, 0 to 1; null when none runs. */
    val progress: StateFlow<Float?> = _progress.asStateFlow()

    /**
     * Whether [app], installed at [version], is behind [release]: at any other version. Android Auto only at a lower
     * one: its builds made at home run ahead of its releases.
     */
    fun outdated(app: CarApp, version: String, release: Release) =
        if (app == CarApp.ANDROID_AUTO) isNewer(release.version, version) else release.version != version

    /**
     * [before] brought up to date with one round of lookups. A car app counts only when installed and
     * [outdated], and when its release has an APK to install. What could not be looked up (a null version) keeps what was known.
     */
    fun pendingOf(before: Pending, appLatest: String?, appCurrent: String, installed: Map<CarApp, String>, latest: Map<CarApp, Release>) = Pending(
        app = if (appLatest == null) before.app else appLatest.takeIf { isNewer(it, appCurrent) },
        others = installed.mapNotNull { (app, version) -> (latest[app] ?: before.others[app])?.takeIf { it.apkUrl != null && outdated(app, version, it) }?.let { app to it } }.toMap(),
    )

    /**
     * Looks every app's version up, all at once, and sets [latest] and [pending]. Each lookup stands alone: one that
     * fails does not hide what another found. Returns the first failure, null when all went well.
     */
    suspend fun refresh(context: Context): Throwable? = withContext(Dispatchers.IO) {
        fun <T> look(what: String, lookup: () -> T) = async { runCatching(lookup).onFailure { DebugLog.add("update $what", "check failed: $it") } }
        val own = look("app") { latestVersion() }
        val others = CarApp.entries.map { app -> look(app.name) { app to latest(app) } }.awaitAll()
        val ownVersion = own.await().getOrNull()
        val releases = others.mapNotNull { it.getOrNull() }.toMap()
        val installed = CarApp.entries.mapNotNull { app -> installedVersion(context, app.packageName)?.let { app to it } }.toMap()
        _latest.update { Latest(ownVersion ?: it.app, it.others + releases) }
        _pending.update { pendingOf(it, ownVersion, BuildConfig.VERSION_NAME, installed, releases) }
        (others + own.await()).firstNotNullOfOrNull { it.exceptionOrNull() }
    }

    /** Runs [check] now, at once on every change of [starts], and every [everyMs] in between. Never returns while [starts] lives. */
    suspend fun keepChecking(starts: Flow<*>, everyMs: Long, check: suspend () -> Unit) = starts.distinctUntilChanged().collectLatest {
        while (true) {
            check()
            delay(everyMs)
        }
    }

    /**
     * Installs what [pending] lists, this app last: its own install ends the process. Each
     * install shows Android's confirm screen; a failed or refused one does not stop the next.
     */
    suspend fun updateAll(context: Context) {
        if (_progress.value != null) return
        val todo = _pending.value
        _progress.value = 0f
        try {
            todo.others.forEach { (app, release) -> installAndWait(context, app.packageName) { download(context, app, release) { _progress.value = it } } }
            if (todo.app != null) installAndWait(context, context.packageName) { download(context) { _progress.value = it } }
        } finally {
            _progress.value = null
            refresh(context)
        }
    }

    /** Downloads with [fetch], commits the install and waits for its result (an [PackageInstaller] status; null on a failure or timeout). */
    private suspend fun installAndWait(context: Context, packageName: String, fetch: () -> File): Int? {
        val done = CompletableDeferred<Int>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    DebugLog.add("update", "$packageName: status $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                    done.complete(status)
                    return
                }
                @Suppress("DEPRECATION") // the typed overload is API 33+
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                runCatching { c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }
        // Only senders holding our signature permission: the session result, never another app.
        @Suppress("UnspecifiedRegisterReceiverFlag") // the flag is API 33+; the permission protects it
        context.registerReceiver(receiver, IntentFilter(ACTION_AUTO_RESULT), RESULT_PERMISSION, null)
        return try {
            withContext(Dispatchers.IO) { install(context, fetch(), packageName, ACTION_AUTO_RESULT) }
            withTimeoutOrNull(CONFIRM_TIMEOUT_MS) { done.await() }
        } catch (e: Exception) {
            DebugLog.add("update", "$packageName: $e")
            null
        } finally {
            context.unregisterReceiver(receiver)
        }
    }

    /** The published version name. Blocking: call off the main thread. */
    // The address is new each time: the site's cache would give a ten minutes old answer.
    fun latestVersion(): String = JSONObject(read(BASE + "version.json?t=" + System.currentTimeMillis())).getString("version")

    /** A car app's release: its version (the APK's versionName) and the APK's address; null when it was published without one. */
    data class Release(val version: String, val apkUrl: String?)

    /** A [release] seen under [tag], [at] a time of [System.nanoTime]. */
    private class Known(val tag: String, val release: Release, val at: Long = System.nanoTime())

    /** The last release seen of each app. */
    private val known = ConcurrentHashMap<CarApp, Known>()
    /** A release seen without an APK is asked about again after this long: the APK may be added to it later. */
    private const val NO_APK_AGAIN_NS = 15 * 60_000_000_000L

    /**
     * The latest release of [app]. Blocking: call off the main thread. The release page's address names the tag, and
     * asking for it is free; GitHub's API, 60 requests an hour for everyone behind the same address (a mobile
     * network's, say), is asked only about a tag not seen before.
     */
    fun latest(app: CarApp): Release {
        val page = connect("https://github.com/${app.repo}/releases/latest").apply { instanceFollowRedirects = false; requestMethod = "HEAD" }
        val tag = tagOf(page.getHeaderField("Location")) ?: throw IOException("no release (HTTP ${page.responseCode})")
        known[app]?.takeIf { it.tag == tag && (it.release.apkUrl != null || System.nanoTime() - it.at < NO_APK_AGAIN_NS) }?.let { return it.release }
        return parseRelease(app, read("https://api.github.com/repos/${app.repo}/releases/tags/$tag")).also { known[app] = Known(tag, it) }
    }

    /** The tag a "latest release" address leads to, ".../releases/tag/<tag>"; null for any other address. */
    fun tagOf(location: String?): String? = location?.substringAfter("/releases/tag/", "")?.ifEmpty { null }

    /** A GitHub release response: the tag is the app's prefix and the version, the APK its one `.apk` asset, if any. */
    fun parseRelease(app: CarApp, json: String): Release {
        val release = JSONObject(json)
        val assets = release.getJSONArray("assets")
        val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.getString("name").endsWith(".apk") }
        return Release(release.getString("tag_name").removePrefix(app.tagPrefix), apk?.getString("browser_download_url"))
    }

    /** The installed version name of [packageName]; null when it is not installed. */
    fun installedVersion(context: Context, packageName: String): String? =
        runCatching { context.packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()

    /** True when [latest] is a higher MAJOR.MINOR.PATCH than [current]; suffixes are ignored. */
    fun isNewer(latest: String, current: String): Boolean {
        val a = code(latest) ?: return false
        return a > (code(current) ?: return true)
    }

    private fun code(version: String): Long? {
        val parts = version.substringBefore('-').split('.').map { it.toLongOrNull() ?: return null }
        if (parts.size != 3) return null
        return parts[0] * 1_000_000 + parts[1] * 1_000 + parts[2]
    }

    /** Downloads the APK to the cache; [onProgress] gets 0 to 1. Blocking. */
    fun download(context: Context, onProgress: (Float) -> Unit = {}): File =
        download(context, BASE + "QuickSettings.apk", "QuickSettings-update.apk", onProgress)

    /** Downloads the APK of [app]'s [release] to the cache; [onProgress] gets 0 to 1. Blocking. */
    fun download(context: Context, app: CarApp, release: Release, onProgress: (Float) -> Unit = {}): File =
        download(context, release.apkUrl ?: throw IOException("the release has no APK"), "${app.name.lowercase()}-${release.version}.apk", onProgress)

    private fun download(context: Context, url: String, name: String, onProgress: (Float) -> Unit): File {
        // The ones before are done with: over a hundred megabytes each.
        context.cacheDir.listFiles { f -> f.extension == "apk" }?.forEach(File::delete)
        val file = File(context.cacheDir, name)
        val connection = connect(url)
        val total = connection.contentLengthLong // -1 when the server sends no length: no progress then
        connection.inputStream.use { input ->
            file.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    done += n
                    if (total > 0) onProgress(done.toFloat() / total)
                }
            }
        }
        return file
    }

    /** Commits [apk] (an APK of [packageName]) to a session; the result arrives as an [action] broadcast. Blocking. */
    fun install(context: Context, apk: File, packageName: String = context.packageName, action: String = ACTION_RESULT) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            .apply { setAppPackageName(packageName) }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            // Mutable by default at API 30: the installer adds the status extras to this intent.
            val result = PendingIntent.getBroadcast(
                context, id, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_UPDATE_CURRENT,
            )
            session.commit(result.intentSender)
        }
    }

    /** Fallback when the install is refused: copies [apk] to Download/ (same name) for the file manager. Blocking. */
    fun saveToDownloads(context: Context, apk: File): Boolean = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, apk.name)
            put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        context.contentResolver.openOutputStream(uri)!!.use { out -> apk.inputStream().use { it.copyTo(out) } }
    }.isSuccess

    private fun read(url: String): String = connect(url).inputStream.use { it.bufferedReader().readText() }

    // GitHub's release assets redirect to another host; HttpURLConnection follows that (same protocol).
    private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 30_000
        useCaches = false
    }
}
