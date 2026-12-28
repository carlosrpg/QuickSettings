package com.carlosrpg.cherry.quicksettings.cluster

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ClusterWidgetsTest {
    @Test
    fun `a layout survives saving and drops what it cannot read`() {
        val placed = ClusterLayout().with(ClusterWidget.REGEN, 0.5f, 0.25f).with(ClusterWidget.TYRES, 0.75f, 0.5f).placed
        val saved = ClusterLayout.encode(placed)
        assertThat(ClusterLayout.decode(saved)).isEqualTo(placed)
        assertThat(ClusterLayout.decode("$saved,GONE:0.1:0.1:1.0,FUEL:x:0.1:1.0,FUEL:2.0:0.1:1.0,FUEL:NaN:0.1:1.0,REGEN:0.1:0.1:1.0,junk")).isEqualTo(placed)
        assertThat(ClusterLayout.decode(null)).isEmpty()
    }

    @Test
    fun `placing moves a widget, stays on the cluster, and no place takes it out`() {
        val layout = ClusterLayout().with(ClusterWidget.FUEL, 0.2f, 0.2f).with(ClusterWidget.FUEL, 1.4f, -1f)
        assertThat(layout.placed).containsExactly(PlacedWidget(ClusterWidget.FUEL, 1f, 0f))
        assertThat(layout.with(ClusterWidget.FUEL, null).placed).isEmpty()
    }

    @Test
    fun `a widget keeps its own size when moved, and saved`() {
        val layout = ClusterLayout().with(ClusterWidget.TRIP, 0.5f, 0.5f).with(ClusterWidget.FUEL, 0.25f, 0.25f).resized(ClusterWidget.TRIP, 1.5f)
        val moved = layout.with(ClusterWidget.TRIP, 0.75f, 0.5f)
        assertThat(moved.placed).containsExactly(PlacedWidget(ClusterWidget.FUEL, 0.25f, 0.25f), PlacedWidget(ClusterWidget.TRIP, 0.75f, 0.5f, 1.5f))
        assertThat(ClusterLayout.decode(ClusterLayout.encode(moved.placed))).isEqualTo(moved.placed)
        assertThat(moved.resized(ClusterWidget.TRIP, 9f, 0.701f, -0.2f).placed.last()).isEqualTo(PlacedWidget(ClusterWidget.TRIP, 0.701f, 0f, 2f))
    }

    @Test
    fun `a tap puts a widget where it covers no other, sizes counted`() {
        val sizes = mapOf(ClusterWidget.TRIP to (0.19f to 0.27f), ClusterWidget.TYRES to (0.21f to 0.31f), ClusterWidget.REGEN to (0.06f to 0.16f))
        val layout = sizes.keys.fold(ClusterLayout(scale = 1.2f)) { l, w -> l.withAdded(w, sizes::getValue).let { if (w == ClusterWidget.TRIP) it.resized(w, 1.3f) else it } }
        layout.placed.forEach { a ->
            layout.placed.filter { it != a }.forEach { b ->
                fun half(p: PlacedWidget) = sizes.getValue(p.widget).let { (w, h) -> w * p.scale * 0.6f to h * p.scale * 0.6f }
                val apartX = Math.abs(a.x - b.x) >= half(a).first + half(b).first - 0.01f
                val apartY = Math.abs(a.y - b.y) >= half(a).second + half(b).second - 0.03f
                assertThat(apartX || apartY).isTrue()
            }
        }
    }

    @Test
    fun `tyre readings offer the right one whatever the car's format`() {
        fun offered(vararg raw: Int) = TyreFormat.candidates(raw.toList()).map { f -> f.kpa(raw.toList())!!.map { Math.round(it!! / 10).toInt() } }
        assertThat(offered(240, 241, 229, 230)).contains(listOf(24, 24, 23, 23)) // kPa, a byte each
        assertThat(offered(0, 240, 0, 241, 0, 229, 0, 230)).contains(listOf(24, 24, 23, 23)) // kPa, two bytes each
        assertThat(offered(35, 35, 33, 33)).contains(listOf(24, 24, 23, 23)) // psi
        assertThat(offered(70, 24, 71, 24, 70, 23, 71, 23)).contains(listOf(24, 24, 23, 23)) // temperature first, tenths of a bar
        assertThat(offered(0, 0, 0, 0)).isEmpty()
        assertThat(offered(240, 241)).isEmpty()
    }

    @Test
    fun `temperatures come from the numbers the pressures leave over`() {
        val raw = listOf(240, 241, 229, 230, 71, 72, 70, 71)
        val pressure = TyreFormat(TyreFormat.Layout.FIRST_FOUR, 1.0)
        val offered = TyreTemp.candidates(raw, pressure)
        assertThat(offered.map { it.celsius(raw) }).containsExactly(listOf(71, 72, 70, 71), listOf(31, 32, 30, 31), listOf(21, 22, 20, 21))
        assertThat(offered.map { TyreTemp.decode(it.encode()) }).isEqualTo(offered)
        assertThat(TyreTemp.candidates(raw.take(4), pressure)).isEmpty()
        assertThat(TyreTemp.candidates(raw.take(4) + listOf(0, 0, 0, 0), pressure)).isEmpty()
    }

    @Test
    fun `a picked reading survives saving, shows a flat tyre and leaves a sleeping sensor empty`() {
        val format = TyreFormat(TyreFormat.Layout.FIRST_FOUR, 2.0)
        assertThat(TyreFormat.decode(format.encode())).isEqualTo(format)
        assertThat(TyreFormat.decode("NOPE:1.0")).isNull()
        assertThat(format.kpa(listOf(120, 45, 0, 255))).containsExactly(240.0, 90.0, null, null).inOrder()
        // 255 kPa would pass for a healthy tyre.
        assertThat(TyreFormat(TyreFormat.Layout.FIRST_FOUR, 1.0).kpa(listOf(240, 255, 0, 230))).containsExactly(240.0, null, null, 230.0).inOrder()
        assertThat(TyreFormat.candidates(List(8) { 255 })).isEmpty()
        assertThat(TyreTemp(TyreFormat.Layout.LAST_FOUR, 40).celsius(listOf(0, 0, 0, 0, 70, 0, 255, 71))).containsExactly(30, null, null, 31).inOrder()
    }
}
