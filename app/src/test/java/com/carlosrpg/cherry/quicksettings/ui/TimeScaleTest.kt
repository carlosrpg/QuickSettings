package com.carlosrpg.cherry.quicksettings.ui

import com.carlosrpg.cherry.quicksettings.trip.Trip
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class TimeScaleTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = Calendar.getInstance(TimeZone.getDefault(), Locale.US).apply { set(2026, Calendar.NOVEMBER, 3, 10, 0, 0) }.timeInMillis
    private fun trip(at: Long) = Trip(at, at, at + hour, 10.0, 3_000_000, 90, 1.0, 2.0)
    private val trips = listOf(trip(t0), trip(t0 + 2 * day), trip(t0 + 9 * day))
    private val scale = TimeScale(trips, t0 + 30 * day, Locale.US)

    @Test fun `positions round-trip through the bar`() {
        for (p in listOf(0f, 0.5f, 1f, 1.25f, 2f)) {
            assertThat(scale.positionAt(scale.fractionAt(p))).isWithin(1e-3f).of(p)
        }
    }

    @Test fun `outside the trips clamps to the first and last`() {
        assertThat(scale.positionAt(0f)).isEqualTo(0f)
        assertThat(scale.positionAt(1f)).isEqualTo(2f)
    }

    @Test fun `over a month, day ticks with the first of a month tallest and named`() {
        assertThat(scale.ticks.filter { it.kind == 2 }.map { it.label }).containsExactly("Dec")
        assertThat(scale.ticks.size).isAtLeast(30)
        assertThat(scale.ticks.map { it.fraction }).isInOrder()
        assertThat(scale.ticks.all { it.fraction in 0f..1f }).isTrue()
    }

    @Test fun `three trips in one afternoon spread over the bar`() {
        val today = listOf(trip(t0), trip(t0 + 4 * hour), trip(t0 + 8 * hour))
        val s = TimeScale(today, t0 + 11 * hour, Locale.US)
        val f = s.tripFractions
        assertThat(f.first()).isLessThan(0.2f)
        assertThat(f.last()).isGreaterThan(0.75f)
        assertThat(f[1] - f[0]).isGreaterThan(0.25f)
        // A day this short is ruled in hours: no day-long ticks squeezed together.
        assertThat(s.ticks.size).isAtLeast(10)
        assertThat(s.ticks.map { it.fraction }).isInOrder()
    }

    @Test fun `a long gap before today takes only part of the bar`() {
        val s = TimeScale(listOf(trip(t0), trip(t0 + hour)), t0 + 60 * day, Locale.US)
        // By time alone the two trips would share the first 2 %; by rank they get most of it.
        assertThat(s.tripFractions[1] - s.tripFractions[0]).isGreaterThan(0.4f)
    }

    @Test fun `one trip sits mid-bar and every position is it`() {
        val s = TimeScale(listOf(trip(t0)), t0, Locale.US)
        assertThat(s.tripFractions.single()).isWithin(0.2f).of(0.5f)
        assertThat(s.positionAt(0.9f)).isEqualTo(0f)
    }
}
