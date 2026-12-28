package com.carlosrpg.cherry.quicksettings.phone

import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * Keeps the relay's copy of what a paired phone can read, so the phone still shows the car's last
 * figures and its trips while the car is off: the page's files, the state, the trips, and the
 * hashes of the phones' tokens (with the car away the relay checks them itself). Each [sync] sends
 * only what changed. A car with no phone keeps nothing there, and removing the last phone makes
 * the relay drop its copy. Pictures (covers, icons) are not kept: the page shows the copy without.
 */
class RelayCopy(
    private val registry: PhoneRegistry,
    private val backend: PhoneBackend,
    /** The page's files as the car serves them, by path. */
    private val page: () -> Map<String, HttpResponse>,
    /** [RelayClient.push]. */
    private val send: (JSONObject) -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** What the relay holds, by path, as far as this connection knows. */
    private val sent = HashMap<String, Any>()
    private var session = -1

    /** [session]: [RelayClient.sessions]. A new connection starts from nothing: the one before may have lost anything. */
    @Synchronized
    fun sync(session: Int) {
        if (session != this.session) {
            sent.clear()
            this.session = session
        }
        val phones = registry.phones.value.map { it.tokenHash }
        if (phones.isEmpty()) {
            sent.keys.retainAll(setOf(PHONES))
        } else {
            if (PAGE !in sent && page().all { (path, file) -> keep(path, file.contentType, file.body, open = true) }) sent[PAGE] = true
            // As a phone on the relay reads it, but with the trip in progress in full: once the car is off
            // nobody can ask for it, and it is only saved as a trip after the car has stayed parked a while.
            val state = backend.state().put("path", "relay").put("permissions", JSONObject().put("assist", false))
            backend.openTrip()?.let { state.put("trip", it) }
            // The position's clock time is worked out anew at each read and can differ by a millisecond.
            val stamp = state.toString().replace(Regex("\"positionAtMs\":-?\\d+"), "")
            if (sent[STATE] != stamp && keep(STATE, JSON, state.put("asOfMs", clock()).toString().toByteArray())) sent[STATE] = stamp
            val trips = backend.trips().toString()
            if (sent[TRIPS] != trips && keep(TRIPS, JSON, trips.toByteArray())) sent[TRIPS] = trips
            val csv = backend.tripsCsv()
            if (sent[TRIPS_CSV] != csv && keep(TRIPS_CSV, PhoneApi.CSV, csv.toByteArray())) sent[TRIPS_CSV] = csv
        }
        // Last, so a relay that lets the phones in has the rest. An empty list makes it drop its copy.
        if (sent[PHONES] != phones && send(JSONObject().put("phones", JSONArray(phones)))) sent[PHONES] = phones
    }

    /** [open]: served without a token, as the car serves the page. */
    private fun keep(path: String, type: String, body: ByteArray, open: Boolean = false) = send(
        JSONObject().put("keep", path).put("type", type).put("open", open).put("body", Base64.getEncoder().encodeToString(body)),
    )

    private companion object {
        const val PAGE = "page"
        const val PHONES = "phones"
        const val STATE = "/api/state"
        const val TRIPS = "/api/trips"
        const val TRIPS_CSV = "/api/trips.csv"
        const val JSON = "application/json; charset=utf-8"
    }
}
