package com.carlosrpg.cherry.quicksettings.trip

import com.carlosrpg.cherry.quicksettings.ui.Mercator
import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.jupiter.api.Test

class TripPathTest {
    @Test
    fun `given a straight line with noise below the tolerance, when simplified, then only its ends remain`() {
        val line = (0..100).map { GeoPoint(38.0 + it * 0.001, -9.0 + if (it % 2 == 0) 0.0 else 0.00001) }
        assertThat(simplify(line, 5.0)).containsExactly(line.first(), line.last()).inOrder()
    }

    @Test
    fun `given a corner, when simplified, then the corner stays`() {
        val corner = (0..50).map { GeoPoint(38.0 + it * 0.001, -9.0) } + (1..50).map { GeoPoint(38.05, -9.0 + it * 0.001) }
        assertThat(simplify(corner, 5.0)).containsExactly(corner.first(), GeoPoint(38.05, -9.0), corner.last()).inOrder()
    }

    @Test
    fun `given a long route, when simplified to a budget, then it fits`() {
        val wiggle = (0..5000).map { GeoPoint(38.0 + it * 0.0001, -9.0 + 0.001 * kotlin.math.sin(it / 3.0)) }
        assertThat(simplifyTo(wiggle, 300).size).isAtMost(300)
    }

    @Test
    fun `given a trip, when written and read, then it is the same to about a metre`() {
        val trip = Trip(7, 1, 2, 12.5, 600_000, 97, 1.2, 3.3, true, 2.0, 80, 70, 40, 39,
            Place("Rua A, 1", "Rua A, 1 - Cidade"), null, listOf(GeoPoint(38.123456, -9.654321), GeoPoint(38.2, -9.7)))
        val back = Trip.fromJson(JSONObject(trip.toJson().toString()))
        assertThat(back.copy(path = emptyList())).isEqualTo(trip.copy(path = emptyList()))
        assertThat(back.path[0].lat).isWithin(1e-5).of(38.123456)
        assertThat(back.path[0].lon).isWithin(1e-5).of(-9.654321)
    }

    @Test
    fun `given a straight road where the engine switches, when simplified, then both sides of each switch stay`() {
        val line = (0..100).map { GeoPoint(38.0 + it * 0.001, -9.0, engine = it in 40..69) }
        val kept = simplify(line, 5.0).map { line.indexOf(it) }
        assertThat(kept).containsExactly(0, 39, 40, 69, 70, 100).inOrder()
    }

    @Test
    fun `given more engine switches than the budget, when simplified to it, then it stops at the switches`() {
        val flicker = (0..400).map { GeoPoint(38.0 + it * 0.001, -9.0, engine = it % 2 == 0) }
        assertThat(simplifyTo(flicker, 50)).hasSize(401)
    }

    @Test
    fun `given a route with drive modes, when written and read, then each point keeps its mode`() {
        val path = listOf(GeoPoint(38.1, -9.1, false), GeoPoint(38.2, -9.2, true), GeoPoint(38.3, -9.3, null))
        val trip = Trip(7, 1, 2, 12.5, 600_000, 97, 1.2, 3.3, path = path)
        assertThat(Trip.fromJson(JSONObject(trip.toJson().toString())).path.map { it.engine }).containsExactly(false, true, null).inOrder()
        assertThat(Trip(7, 1, 2, 12.5, 600_000, 97, 1.2, 3.3, path = path.map { it.copy(engine = null) }).toJson().has("engine")).isFalse()
    }

    @Test
    fun `given one degree of latitude, when measured, then it is about 111 km`() {
        assertThat(distanceM(GeoPoint(0.0, 0.0), GeoPoint(1.0, 0.0))).isWithin(200.0).of(111_195.0)
    }

    @Test
    fun `given a route about 10 km across, when fitting a 400 px view, then the zoom shows it whole`() {
        val path = listOf(GeoPoint(38.70, -9.20), GeoPoint(38.75, -9.10))
        val z = Mercator.fitZoom(path, 400.0, 400.0, 20.0, 256.0)
        assertThat(z).isEqualTo(12)
        val width = Mercator.x(-9.10, z, 256.0) - Mercator.x(-9.20, z, 256.0)
        assertThat(width).isAtMost(360.0)
    }

    @Test
    fun `given the meridian and equator, when projected at zoom 0, then they land mid-world`() {
        assertThat(Mercator.x(0.0, 0, 256.0)).isWithin(1e-9).of(128.0)
        assertThat(Mercator.y(0.0, 0, 256.0)).isWithin(1e-9).of(128.0)
    }
}
