package com.carlosrpg.cherry.quicksettings.settings

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test

class AppUpdaterTest {
    private val waze = AppUpdater.Release("5.28.5.0-build14", "https://x/waze.apk")
    private val whatsApp = AppUpdater.Release("0.2.5", "https://x/wa.apk")
    private val latest = mapOf(CarApp.WAZE to waze, CarApp.WHATSAPP to whatsApp)
    private val none = AppUpdater.Pending()

    @Test
    fun `pending lists the app when newer and other apps only when installed at another version`() {
        val old = mapOf(CarApp.WAZE to "5.28.5.0-build13", CarApp.WHATSAPP to "0.2.5")
        assertThat(AppUpdater.pendingOf(none, "0.2.0", "0.1.9", old, latest)).isEqualTo(AppUpdater.Pending("0.2.0", mapOf(CarApp.WAZE to waze)))
        assertThat(AppUpdater.pendingOf(none, "0.1.9", "0.1.9", mapOf(CarApp.WHATSAPP to "0.2.4"), latest)).isEqualTo(AppUpdater.Pending(others = mapOf(CarApp.WHATSAPP to whatsApp)))
        assertThat(AppUpdater.pendingOf(none, "0.1.9", "0.1.9", emptyMap(), emptyMap()).any).isFalse()
    }

    @Test
    fun `it checks at once, on every start, and again after the wait`() = runBlocking {
        val checks = Channel<Unit>(Channel.UNLIMITED)
        val starts = MutableStateFlow(false)
        val slow = launch { AppUpdater.keepChecking(starts, 60_000) { checks.send(Unit) } }
        withTimeout(5_000) { checks.receive() }
        assertThat(withTimeoutOrNull(100) { checks.receive() }).isNull() // waiting
        starts.value = true
        withTimeout(5_000) { checks.receive() }
        slow.cancel()
        val quick = launch { AppUpdater.keepChecking(starts, 10) { checks.send(Unit) } }
        withTimeout(5_000) { repeat(3) { checks.receive() } }
        quick.cancel()
    }

    @Test
    fun `a failed lookup hides nothing another one found, and forgets nothing`() {
        val old = mapOf(CarApp.WAZE to "5.28.5.0-build13")
        // Waze could not be looked up: the app's own update still shows.
        assertThat(AppUpdater.pendingOf(none, "0.2.0", "0.1.9", old, emptyMap())).isEqualTo(AppUpdater.Pending("0.2.0"))
        // No internet at all: what was found before stays, until it is installed.
        val known = AppUpdater.Pending("0.2.0", mapOf(CarApp.WAZE to waze))
        assertThat(AppUpdater.pendingOf(known, null, "0.1.9", old, emptyMap())).isEqualTo(known)
        assertThat(AppUpdater.pendingOf(known, null, "0.1.9", mapOf(CarApp.WAZE to waze.version), emptyMap()).others).isEmpty()
    }

    @Test
    fun `the latest release page names the tag`() {
        assertThat(AppUpdater.tagOf("https://github.com/carlosrpg/WhatsApp-Automotive/releases/tag/v0.2.5")).isEqualTo("v0.2.5")
        assertThat(AppUpdater.tagOf("https://github.com/carlosrpg/WhatsApp-Automotive/releases")).isNull() // none published
        assertThat(AppUpdater.tagOf(null)).isNull()
    }

    @Test
    fun `newer only when MAJOR MINOR PATCH is higher`() {
        assertThat(AppUpdater.isNewer("0.1.9", "0.1.8")).isTrue()
        assertThat(AppUpdater.isNewer("0.2.0", "0.1.99")).isTrue()
        assertThat(AppUpdater.isNewer("0.1.8", "0.1.8")).isFalse()
        assertThat(AppUpdater.isNewer("0.1.7", "0.1.8")).isFalse()
    }

    @Test
    fun `suffixes are ignored and garbage is never newer`() {
        assertThat(AppUpdater.isNewer("0.1.9", "0.1.9-dev")).isFalse()
        assertThat(AppUpdater.isNewer("0.1.10", "0.1.9-pr.3.12")).isTrue()
        assertThat(AppUpdater.isNewer("nonsense", "0.1.8")).isFalse()
        assertThat(AppUpdater.isNewer("0.1.9", "unknown")).isTrue()
    }

    @Test
    fun `a Waze release gives the version without the tag prefix and the apk asset`() {
        val json = """{"tag_name":"waze-5.28.5.0-build14","assets":[
            {"name":"notes.txt","browser_download_url":"https://x/notes.txt"},
            {"name":"waze-5.28.5.0-carlosrpg.apk","browser_download_url":"https://x/waze.apk"}]}"""
        assertThat(AppUpdater.parseRelease(CarApp.WAZE, json)).isEqualTo(AppUpdater.Release("5.28.5.0-build14", "https://x/waze.apk"))
    }

    @Test
    fun `Android Auto is behind only at a lower version, and pending only with an apk to install`() {
        val auto = CarApp.ANDROID_AUTO
        fun pending(installed: String, url: String?) =
            AppUpdater.pendingOf(none, null, "0.1.9", mapOf(auto to installed), mapOf(auto to AppUpdater.Release("0.3.1", url))).others.keys
        assertThat(pending("0.3.0", "https://x/aa.apk")).containsExactly(auto)
        assertThat(pending("0.3.1", "https://x/aa.apk")).isEmpty()
        assertThat(pending("0.3.2", "https://x/aa.apk")).isEmpty()
        assertThat(pending("0.3.0", null)).isEmpty()
    }

    @Test
    fun `a release without an apk still gives its version`() {
        val json = """{"tag_name":"v0.3.0","assets":[{"name":"patcher.zip","browser_download_url":"https://x/patcher.zip"}]}"""
        assertThat(AppUpdater.parseRelease(CarApp.ANDROID_AUTO, json)).isEqualTo(AppUpdater.Release("0.3.0", null))
    }
}
