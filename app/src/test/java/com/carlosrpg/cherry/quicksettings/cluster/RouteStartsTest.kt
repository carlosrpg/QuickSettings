package com.carlosrpg.cherry.quicksettings.cluster

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class RouteStartsTest {
    private val maps = "com.google.android.apps.maps"

    @Test
    fun `the first route is new`() {
        assertThat(RouteStarts().isNewRoute(maps, 0)).isTrue()
    }

    @Test
    fun `a blink during a route is not a new route`() {
        val routes = RouteStarts(gapMs = 120_000)
        routes.isNewRoute(maps, 0)
        assertThat(routes.isNewRoute(null, 60_000)).isFalse()
        assertThat(routes.isNewRoute(maps, 65_000)).isFalse()
    }

    @Test
    fun `a route after the gap is new`() {
        val routes = RouteStarts(gapMs = 120_000)
        routes.isNewRoute(maps, 0)
        routes.isNewRoute(null, 60_000)
        assertThat(routes.isNewRoute(maps, 180_000)).isTrue()
    }
}
