package com.carlosrpg.cherry.quicksettings.trip

import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.jupiter.api.Test

class PlaceLookupTest {
    @Test fun `a street address reads road and number, then the area and town`() {
        val place = PlaceLookup.parseNominatim(
            JSONObject("""{"display_name":"x","address":{"road":"Rua das Conchas","house_number":"120","suburb":"Ponta Negra","city":"Natal"}}"""),
        )!!
        assertThat(place.short).isEqualTo("Rua das Conchas, 120")
        assertThat(place.full).isEqualTo("Rua das Conchas, 120, Ponta Negra, Natal")
    }

    @Test fun `no road falls back to the neighbourhood`() {
        val place = PlaceLookup.parseNominatim(JSONObject("""{"address":{"suburb":"Neópolis","city":"Natal"}}"""))!!
        assertThat(place.short).isEqualTo("Neópolis")
    }

    @Test fun `an error answer is no place`() {
        assertThat(PlaceLookup.parseNominatim(JSONObject("""{"error":"Unable to geocode"}"""))).isNull()
    }
}
