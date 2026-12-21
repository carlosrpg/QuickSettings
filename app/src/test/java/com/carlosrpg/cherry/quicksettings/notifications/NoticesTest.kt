package com.carlosrpg.cherry.quicksettings.notifications

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class NoticesTest {
    private fun notice(key: String, time: Long, group: String? = null, summary: Boolean = false) = Notice(key, time, group, summary)

    private fun keys(vararg all: Notice) = listed(all.toList()).map { it.key }

    @Test
    fun `newest first`() {
        assertThat(keys(notice("old", 1), notice("new", 2))).containsExactly("new", "old").inOrder()
    }

    @Test
    fun `each app's together, then each conversation's, the newest app first`() {
        fun of(key: String, time: Long, app: String, title: String) = Notice(key, time, null, false, app = app, title = title)
        val all = listOf(of("mail", 5, "Mail", "Bill"), of("ana2", 4, "WhatsApp", "Ana"), of("rui", 3, "WhatsApp", "Rui"), of("mail0", 2, "Mail", "News"), of("ana1", 1, "WhatsApp", "Ana"))
        assertThat(listed(all).map { it.key }).containsExactly("mail", "mail0", "ana2", "ana1", "rui").inOrder()
    }

    @Test
    fun `a group's summary shows only without its members`() {
        val summary = notice("summary", 3, "g", summary = true)
        assertThat(keys(summary, notice("a", 1, "g"), notice("b", 2, "other"))).containsExactly("b", "a").inOrder()
        assertThat(keys(summary, notice("b", 2, "other"))).containsExactly("summary", "b").inOrder()
    }

    @Test
    fun `a start after being off gives the moment it went off, once`() {
        val watch = RestartWatch()
        assertThat(watch.restarted(false, 1_000)).isNull()
        assertThat(watch.restarted(false, 30_000)).isNull()
        assertThat(watch.restarted(null, 40_000)).isNull()
        assertThat(watch.restarted(true, 60_000)).isEqualTo(1_000)
        assertThat(watch.restarted(true, 65_000)).isNull()
    }

    @Test
    fun `this app starting mid-drive, or one misread, is no start of the car`() {
        val watch = RestartWatch()
        assertThat(watch.restarted(true, 1_000)).isNull()
        assertThat(watch.restarted(false, 6_000)).isNull()
        assertThat(watch.restarted(true, 11_000)).isNull()
    }
}
