package com.carlosrpg.cherry.quicksettings.messages

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SpokenTest {
    private fun message(group: Boolean, vararg lines: Pair<String, String>) =
        CarMessage("k", "c", if (group) "Family" else lines.last().first, group, lines.map { MessageLine(it.first, it.second) }, 0, null, null)

    private fun say(m: CarMessage) = spoken(m, { who, text -> "$who says: $text" }, { who, group -> "$who, in $group," })

    @Test
    fun `names the sender once for several messages`() {
        assertThat(say(message(false, "Ana" to "Hi", "Ana" to "Where are you?"))).isEqualTo("Ana says: Hi. Where are you?")
    }

    @Test
    fun `names the group once and each sender`() {
        assertThat(say(message(true, "Ana" to "Dinner?", "Rui" to "Yes"))).isEqualTo("Ana, in Family, says: Dinner?. Rui says: Yes")
    }
}
