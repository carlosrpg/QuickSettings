package com.carlosrpg.cherry.quicksettings.ui

import com.carlosrpg.cherry.quicksettings.trip.Trip
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class TimeScaleTest {
    private val day = 86_400_000L
    private val t0 = Calendar.getInstance(TimeZone.getDefault(), Locale.US).apply { set(2026, Calendar.NOVEMBER, 3, 10, 0, 0) }.timeInMillis
    private fun trip(at: Long) = Trip(at, at, at + 3_600_000, 10.0, 3_000_000, 90, 1.0, 2.0)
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

    @Test fun `one tick per day, the first of a month tallest`() {
        assertThat(scale.ticks.size).isEqualTo(31)
        assertThat(scale.ticks.filter { it.kind == 2 }.map { it.label }).containsExactly("Dec")
        assertThat(scale.ticks.first().fraction).isEqualTo(0f)
    }
}
