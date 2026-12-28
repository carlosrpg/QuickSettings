package com.carlosrpg.cherry.quicksettings.trip

import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.jupiter.api.Test

class ChargeLedgerTest {
    private var ledger = ChargeLedger()
    private var pct = 80.0
    private var km = 0.0

    /** One poll [s] seconds after the last: the charge changed by [by] % and the car drove [drove] km meanwhile; [seen] = the charge could be read. */
    private fun poll(by: Double = 0.0, drove: Double = 0.0, engine: Boolean = false, moving: Boolean = drove > 0, watched: Boolean = true, s: Int = 2, seen: Boolean = true) {
        pct += by
        km += drove
        ledger.onReading(if (seen) pct else null, km, engine, moving, watched, s * 1_000L)
    }

    @Test
    fun `given nobody read the car for minutes on the move, when it is back, then that was driving, not standing or a plug`() {
        poll(moving = true)
        poll(by = -3.7, drove = 4.0, watched = false, s = 240)
        assertThat(ledger.usedPct).isWithin(1e-9).of(3.7)
        assertThat(ledger.standingPct).isEqualTo(0.0)
        poll(engine = true, drove = 0.03)
        poll(by = 2.0, drove = 2.0, engine = true, watched = false, s = 120)
        assertThat(ledger.enginePct).isWithin(1e-9).of(2.0)
        assertThat(ledger.plugPct).isEqualTo(0.0)
    }

    @Test
    fun `given a plug while the head unit was off, when the first poll back has no charge yet, then it is still the plug's`() {
        poll(moving = true)
        poll(by = -1.0, drove = 0.5)
        poll(by = 10.0, moving = false, watched = false, s = 7_200, seen = false)
        ledger = ChargeLedger.fromJson(JSONObject(ledger.toJson().toString()))
        poll(drove = 0.03)
        assertThat(ledger.plugPct).isWithin(1e-9).of(10.0)
        assertThat(ledger.usedPct).isWithin(1e-9).of(1.0)
    }

    @Test
    fun `given the gauge settling up a little at every stop, when it is no plug, then it gives back what fell before`() {
        poll()
        repeat(40) {
            poll(by = -0.25, drove = 0.2)
            repeat(5) { poll() }
            poll(by = 0.05)
        }
        assertThat(ledger.usedPct).isWithin(1e-9).of(80.0 - pct)
        assertThat(ledger.plugPct).isEqualTo(0.0)
    }

    @Test
    fun `given a slow plug at a stop with the air on, when it has climbed enough, then all it climbed is the plug's`() {
        poll(moving = true)
        poll(by = -1.0, drove = 0.5)
        repeat(5) { poll() }
        repeat(300) { poll(by = if (it % 2 == 0) 0.03 else -0.01) }
        assertThat(ledger.usedPct + ledger.enginePct).isWithin(1e-9).of(80.0 + ledger.plugPct - pct)
        assertThat(ledger.plugPct).isGreaterThan(2.9)
        assertThat(ledger.usedPct).isAtLeast(1.0)
    }

    @Test
    fun `given braking's last bit showing after the car stopped, when it comes, then it is not standing's`() {
        poll(moving = true)
        poll(by = -1.0, drove = 0.5)
        poll(by = 0.1)
        poll(by = 0.1)
        assertThat(ledger.standingPct).isEqualTo(0.0)
        repeat(5) { poll(by = -0.01) }
        assertThat(ledger.standingPct).isGreaterThan(0.03)
        assertThat(ledger.usedPct).isWithin(1e-9).of(80.0 - pct)
    }
}
