package com.carlosrpg.cherry.quicksettings.phone

import com.google.common.truth.Truth.assertThat
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

class RelayCopyTest {
    private var saved: String? = null
    private val registry = PhoneRegistry(load = { saved }, save = { saved = it })
    private var soc = 72
    private var open: JSONObject? = null
    private val backend = object : PhoneBackend {
        override fun state() = JSONObject().put("car", JSONObject().put("batterySoc", soc)).put("trip", JSONObject.NULL)
            .put("media", JSONObject().put("positionAtMs", System.nanoTime()))
        override suspend fun command(action: String, args: JSONObject, remote: Boolean) = JSONObject()
        override fun image(key: String): ByteArray? = null
        override fun trips() = JSONObject().put("trips", JSONArray().put(JSONObject().put("id", 1)))
        override fun openTrip() = open
    }
    private val page = { mapOf("/" to HttpResponse(200, "text/html; charset=utf-8", "<html>".toByteArray())) }

    private fun pair(): String = runBlocking {
        val code = registry.newCode().code
        val allow = Thread {
            while (registry.request.value == null) Thread.sleep(5)
            registry.answer(true)
        }.apply { start() }
        (registry.pair(code, "Test phone") as PairResult.Paired).token.also { allow.join() }
    }

    @Test
    fun `the relay gets what changed, nothing for a car with no phone, and all of it again on a new connection`() {
        val out = mutableListOf<JSONObject>()
        val copy = RelayCopy(registry, backend, page, send = { out += it; true }, clock = { 1000 })
        fun sync(session: Int = 1) = out.also { it.clear(); copy.sync(session) }.map { it.optString("keep", "phones") }
        fun body(m: JSONObject) = JSONObject(String(Base64.getDecoder().decode(m.getString("body"))))

        // No phone: only the empty list, which makes the relay drop whatever it held.
        assertThat(sync()).containsExactly("phones")
        assertThat(out.single().getJSONArray("phones").length()).isEqualTo(0)
        assertThat(sync()).isEmpty()

        val token = pair()
        assertThat(sync()).containsExactly("/", "/api/state", "/api/trips", "/api/trips.csv", "phones").inOrder()
        assertThat(out[0].getBoolean("open")).isTrue()
        assertThat(out[1].getBoolean("open")).isFalse()
        assertThat(body(out[1]).getLong("asOfMs")).isEqualTo(1000)
        assertThat(body(out[1]).getJSONObject("permissions").getBoolean("assist")).isFalse()
        assertThat(out[4].getJSONArray("phones").getString(0)).isEqualTo(PhoneRegistry.hash(token))

        // Nothing changed (the position's clock time doesn't count), then only the state did.
        assertThat(sync()).isEmpty()
        soc = 71
        open = JSONObject().put("id", 5).put("endMs", 9).put("parked", true)
        assertThat(sync()).containsExactly("/api/state")
        assertThat(body(out.single()).getJSONObject("trip").getInt("id")).isEqualTo(5)

        assertThat(sync(session = 2)).containsExactly("/", "/api/state", "/api/trips", "/api/trips.csv", "phones").inOrder()

        // The last phone removed: the copy goes, and comes back whole with the next phone.
        registry.remove(registry.phones.value.single().id)
        assertThat(sync(session = 2)).containsExactly("phones")
        pair()
        assertThat(sync(session = 2)).containsExactly("/", "/api/state", "/api/trips", "/api/trips.csv", "phones").inOrder()
    }

    @Test
    fun `what didn't go out is sent again`() {
        var up = false
        val out = mutableListOf<String>()
        val copy = RelayCopy(registry, backend, page, send = { if (up) out += it.optString("keep", "phones"); up })
        pair()
        copy.sync(1)
        up = true
        copy.sync(1)
        assertThat(out).containsExactly("/", "/api/state", "/api/trips", "/api/trips.csv", "phones").inOrder()
    }

    /**
     * The car's client and the relay itself, end to end. Start the relay (`npx wrangler dev` in relay/)
     * and run with QS_RELAY set to its address, e.g. `ws://127.0.0.1:8787`.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "QS_RELAY", matches = ".+")
    fun `with the car gone, the relay serves its copy to the car's phones only, and drops it with the last phone`() {
        val base = System.getenv("QS_RELAY").replaceFirst(Regex("^ws"), "http").trimEnd('/') + "/c/${registry.carId}"
        fun get(path: String, token: String? = null): Pair<Int, String> {
            val c = URL(base + path).openConnection() as HttpURLConnection
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            val status = c.responseCode
            return status to (if (status < 400) c.inputStream else c.errorStream).use { String(it.readBytes()) } + "|" + c.getHeaderField("x-qs-kept").orEmpty()
        }
        /** Connects as the car, syncs once and leaves. */
        fun carVisit() {
            val client = RelayClient(System.getenv("QS_RELAY"), registry.carSecret, registry.carId) { HttpResponse(200, "text/plain", "live".toByteArray()) }
            client.start()
            while (!client.connected.value) Thread.sleep(20)
            RelayCopy(registry, backend, page, client::push).sync(client.sessions)
            // Live while connected: the copy is for when the car is away.
            assertThat(get("/api/state").second).isEqualTo("live|")
            client.stop()
            while (JSONObject(get("/api/ping").second.substringBefore('|')).getBoolean("online")) Thread.sleep(20)
        }

        val token = pair()
        carVisit()
        assertThat(JSONObject(get("/api/ping").second.substringBefore('|')).getBoolean("kept")).isTrue()
        val (status, state) = get("/api/state", token)
        assertThat(status).isEqualTo(200)
        assertThat(JSONObject(state.substringBefore('|')).getJSONObject("car").getInt("batterySoc")).isEqualTo(72)
        assertThat(state.substringAfter('|').toLong()).isGreaterThan(0)
        assertThat(get("/api/trips", token).first).isEqualTo(200)
        assertThat(get("/api/trips?t=$token").first).isEqualTo(200)
        assertThat(get("/").second).startsWith("<html>")
        // Not one of the car's phones: as if nothing were kept, so a phone the relay doesn't know keeps its pairing.
        assertThat(get("/api/state").first).isEqualTo(503)
        assertThat(get("/api/state", "made-up").first).isEqualTo(503)
        assertThat(get("/api/nothing", token).first).isEqualTo(503)

        registry.remove(registry.phones.value.single().id)
        carVisit()
        assertThat(JSONObject(get("/api/ping").second.substringBefore('|')).getBoolean("kept")).isFalse()
        assertThat(get("/api/state", token).first).isEqualTo(503)
        assertThat(get("/").first).isEqualTo(503)
    }
}
