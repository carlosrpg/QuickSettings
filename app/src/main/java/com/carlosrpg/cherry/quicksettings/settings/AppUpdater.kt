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
import com.carlosrpg.cherry.quicksettings.BuildConfig
import com.carlosrpg.cherry.quicksettings.nav.DebugLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The newest main build, as CI publishes it to GitHub Pages (`latest/`), and its install through
 * a PackageInstaller session: Android shows its own confirm screen, as for a file-manager install.
 * Also the car build of Waze ([WAZE_PACKAGE]), from its repository's latest GitHub release.
 */
object AppUpdater {
    private const val BASE = "https://carlosrpg.github.io/QuickSettings/latest/"
    private const val WAZE_LATEST = "https://api.github.com/repos/carlosrpg/waze-notify-patcher/releases/latest"
    const val WAZE_PACKAGE = "com.carlosrpg.waze"
    const val ACTION_RESULT = "com.carlosrpg.cherry.quicksettings.UPDATE_RESULT"
    const val RESULT_PERMISSION = "com.carlosrpg.cherry.quicksettings.permission.UPDATE_RESULT"
    /** The result of an install started by [updateAll]; apart from [ACTION_RESULT], which the settings screen answers. */
    private const val ACTION_AUTO_RESULT = "com.carlosrpg.cherry.quicksettings.AUTO_UPDATE_RESULT"
    /** How long the user gets on Android's confirm screen before [updateAll] moves on. */
    private const val CONFIRM_TIMEOUT_MS = 5 * 60_000L

    /** What is out of date: this app's newer version, and the Waze release when Waze is installed at another version. */
    data class Pending(val app: String? = null, val waze: Release? = null) {
        val any get() = app != null || waze != null
    }

    private val _pending = MutableStateFlow(Pending())
    /** Set by [refresh]: the top bar's update mark and the drawer's update button follow it. */
    val pending: StateFlow<Pending> = _pending.asStateFlow()

    private val _progress = MutableStateFlow<Float?>(null)
    /** The download of the [updateAll] in progress, 0 to 1; null when none runs. */
    val progress: StateFlow<Float?> = _progress.asStateFlow()

    /** Waze counts only when installed, and then at any other version than the latest release (as the settings panel). */
    fun pendingOf(appLatest: String, appCurrent: String, wazeInstalled: String?, wazeLatest: Release?) = Pending(
        app = appLatest.takeIf { isNewer(it, appCurrent) },
        waze = wazeLatest.takeIf { wazeInstalled != null && wazeInstalled != it?.version },
    )

    /** Looks both versions up and sets [pending]. False when a lookup failed (no network); [pending] then keeps its value. */
    suspend fun refresh(context: Context): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val waze = installedVersion(context, WAZE_PACKAGE)
            _pending.value = pendingOf(latestVersion(), BuildConfig.VERSION_NAME, waze, waze?.let { latestWaze() })
        }.onFailure { DebugLog.add("update", "check failed: $it") }.isSuccess
    }

    /**
     * Installs what [pending] lists, Waze first: this app's own install ends the process. Each
     * install shows Android's confirm screen; a failed or refused one does not stop the next.
     */
    suspend fun updateAll(context: Context) {
        if (_progress.value != null) return
        val todo = _pending.value
        _progress.value = 0f
        try {
            todo.waze?.let { release -> installAndWait(context, WAZE_PACKAGE) { downloadWaze(context, release) { _progress.value = it } } }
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
    fun latestVersion(): String = JSONObject(read(BASE + "version.json")).getString("version")

    /** A Waze release: its full version (the APK's versionName, `<Waze version>-build<N>`) and the APK's address. */
    data class Release(val version: String, val apkUrl: String)

    /** The latest Waze release. Blocking: call off the main thread. */
    fun latestWaze(): Release = parseWazeRelease(read(WAZE_LATEST))

    /** A GitHub "latest release" response: the tag is `waze-<full version>`, the APK its one `.apk` asset. */
    fun parseWazeRelease(json: String): Release {
        val release = JSONObject(json)
        val assets = release.getJSONArray("assets")
        val apk = (0 until assets.length()).map(assets::getJSONObject).first { it.getString("name").endsWith(".apk") }
        return Release(release.getString("tag_name").removePrefix("waze-"), apk.getString("browser_download_url"))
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

    /** Downloads the Waze APK of [release] to the cache; [onProgress] gets 0 to 1. Blocking. */
    fun downloadWaze(context: Context, release: Release, onProgress: (Float) -> Unit = {}): File =
        download(context, release.apkUrl, "Waze-${release.version}.apk", onProgress)

    private fun download(context: Context, url: String, name: String, onProgress: (Float) -> Unit): File {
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
