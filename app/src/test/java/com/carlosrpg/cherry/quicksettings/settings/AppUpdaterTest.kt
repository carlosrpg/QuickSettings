package com.carlosrpg.cherry.quicksettings.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class AppUpdaterTest {
    @Test
    fun `pending lists the app when newer and Waze only when installed at another version`() {
        val waze = AppUpdater.Release("5.28.5.0-build14", "https://x/waze.apk")
        assertThat(AppUpdater.pendingOf("0.2.0", "0.1.9", "5.28.5.0-build13", waze)).isEqualTo(AppUpdater.Pending("0.2.0", waze))
        assertThat(AppUpdater.pendingOf("0.1.9", "0.1.9", "5.28.5.0-build14", waze).any).isFalse()
        assertThat(AppUpdater.pendingOf("0.1.9", "0.1.9", null, null).any).isFalse()
        assertThat(AppUpdater.pendingOf("0.1.9", "0.1.9", "5.28.5.0-build13", waze)).isEqualTo(AppUpdater.Pending(waze = waze))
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
        assertThat(AppUpdater.parseWazeRelease(json)).isEqualTo(AppUpdater.Release("5.28.5.0-build14", "https://x/waze.apk"))
    }
}
