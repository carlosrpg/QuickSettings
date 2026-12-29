package com.carlosrpg.cherry.quicksettings.wheel

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

class AssistantHoldTest {
    private val sent = mutableListOf<Boolean>()

    @Test
    fun `a short press sends nothing and a held one is on until after the release`() = runBlocking<Unit> {
        val hold = AssistantHold(this, armMs = 50, lingerMs = 50, maxMs = 60_000) { sent += it; true }
        hold.onKey(0); hold.onKey(3)
        delay(150)
        assertThat(sent).isEmpty()
        hold.onKey(0)
        delay(150)
        hold.onKey(1)
        assertThat(sent).containsExactly(true)
        hold.onKey(4)
        assertThat(sent).containsExactly(true)
        delay(150)
        assertThat(sent).containsExactly(true, false).inOrder()
        coroutineContext.cancelChildren()
    }

    @Test
    fun `a release that never arrives does not leave it on`() = runBlocking<Unit> {
        val hold = AssistantHold(this, armMs = 10, lingerMs = 10, maxMs = 50) { sent += it; true }
        hold.onKey(0)
        delay(200)
        assertThat(sent).containsExactly(true, false).inOrder()
    }
}
