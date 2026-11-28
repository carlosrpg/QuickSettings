package com.carlosrpg.cherry.quicksettings.settings

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Environment
import android.provider.MediaStore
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

    /** Downloads the APK to the cache. Blocking. */
    fun download(context: Context): File = download(context, BASE + "QuickSettings.apk", "QuickSettings-update.apk")

    /** Downloads the Waze APK of [release] to the cache. Blocking. */
    fun downloadWaze(context: Context, release: Release): File = download(context, release.apkUrl, "Waze-${release.version}.apk")

    private fun download(context: Context, url: String, name: String): File {
        val file = File(context.cacheDir, name)
        open(url).use { input -> file.outputStream().use { input.copyTo(it) } }
        return file
    }

    /** Commits [apk] (an APK of [packageName]) to a session; the result arrives as an [ACTION_RESULT] broadcast. Blocking. */
    fun install(context: Context, apk: File, packageName: String = context.packageName) {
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
                context, id, Intent(ACTION_RESULT).setPackage(context.packageName), PendingIntent.FLAG_UPDATE_CURRENT,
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

    private fun read(url: String): String = open(url).use { it.bufferedReader().readText() }

    // GitHub's release assets redirect to another host; HttpURLConnection follows that (same protocol).
    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).run {
        connectTimeout = 10_000
        readTimeout = 30_000
        useCaches = false
        inputStream
    }
}
