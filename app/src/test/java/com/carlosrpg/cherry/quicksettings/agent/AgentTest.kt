package com.carlosrpg.cherry.quicksettings.agent

import com.carlosrpg.cherry.quicksettings.messages.WhatsApp
import com.google.common.truth.Truth.assertThat
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Test

class AgentTest {
    @Test
    fun `the debug log tells why nobody was found, without a message or a whole number`() {
        val nobody = JSONObject("""{"ok":true,"found":[],"names":["José","Ana"],"looked":"chats 3, contacts 9, saved 0"}""")
        assertThat(WhatsApp.trace("find", JSONObject().put("to", "Anxieta"), nobody)).isEqualTo("find \"Anxieta\" -> ok found 0[] offered 2 names looked: chats 3, contacts 9, saved 0")
        val failed = WhatsApp.trace("send", JSONObject().put("to", "+55 11 97777-1234").put("chat", "5511977777777@c.us").put("text", "secret"), JSONObject("""{"ok":false,"error":"not_ready","pages":"open LOADING"}"""))
        assertThat(failed).isEqualTo("send \"+** ** *****-1234\" -> failed error: not_ready pages: open LOADING")
        assertThat(WhatsApp.trace("status", JSONObject(), JSONObject("""{"ok":true}"""))).isNull()
    }

    @Test
    fun `the on-device recognizer's text wakes the car only on the whole phrase`() {
        val wanted = listOf("olá carro", "oi carro").map(::plain)
        assert(WakeWord.heardIn("[unk] olá carro", wanted))
        assert(WakeWord.heardIn("oi carro [unk] [unk]", wanted))
        assert(!WakeWord.heardIn("olá [unk] carro", wanted))
        assert(!WakeWord.heardIn("[unk] carro [unk]", wanted))
        assert(!WakeWord.heardIn("", wanted))
    }

    @Test
    fun `the wake phrase counts only where it opens what is said`() {
        val wanted = listOf("ola assistente")
        fun at(vararg words: Triple<String, Double, Double>) = WakeWord.opening(words.map { it.first }, words.map { it.second }, words.map { it.third }, wanted)
        assertThat(at(Triple("ola", 0.1, 0.4), Triple("assistente", 0.4, 1.0), Triple("unk", 1.0, 1.5))).isEqualTo(0..1)
        // Running speech: the phrase follows the word before it with no pause.
        assertThat(at(Triple("unk", 0.0, 1.0), Triple("ola", 1.05, 1.3), Triple("assistente", 1.3, 1.9))).isNull()
        // A noise, a breath, then the call.
        assertThat(at(Triple("unk", 0.0, 0.5), Triple("ola", 0.9, 1.2), Triple("assistente", 1.2, 1.8))).isEqualTo(1..2)
        // No words to tell by: no wake.
        assertThat(at()).isNull()
    }

    @Test
    fun `a word is known when the model's file lists it with its length`() {
        val vocabulary = byteArrayOf(9, 9) + byteArrayOf(5, 0, 0, 0) + "carro".toByteArray() + byteArrayOf(4, 0, 0, 0) + "olá".toByteArray() + byteArrayOf(7)
        assert(WakeWord.knows(vocabulary, "carro"))
        assert(WakeWord.knows(vocabulary, "olá"))
        // Part of a longer word is not that word.
        assert(!WakeWord.knows(vocabulary, "car"))
        assert(!WakeWord.knows(vocabulary, "jarvis"))
    }

    @Test
    fun `a safety function goes off only on the driver's next words`() {
        val gate = ConfirmGate()
        gate.onUtterance()
        assertThat(gate.confirmed("assist.toggle AEB")).isFalse()
        gate.asked("assist.toggle AEB")
        // The model trying again in the same turn confirms nothing.
        assertThat(gate.confirmed("assist.toggle AEB")).isFalse()
        gate.asked("assist.toggle AEB")
        gate.onUtterance()
        assertThat(gate.confirmed("assist.toggle LANE")).isFalse()
        gate.asked("assist.toggle AEB")
        gate.onUtterance()
        assertThat(gate.confirmed("assist.toggle AEB")).isTrue()
        // One yes, one switch.
        assertThat(gate.confirmed("assist.toggle AEB")).isFalse()
    }

    @Test
    fun `a yes that comes two requests later is too late`() {
        val gate = ConfirmGate()
        gate.asked("assist.toggle AEB")
        gate.onUtterance()
        gate.onUtterance()
        assertThat(gate.confirmed("assist.toggle AEB")).isFalse()
    }

    @Test
    fun `an app is found by package, then label, then part of the label`() {
        val apps = listOf("YouTube Music" to "com.google.android.apps.youtube.music", "YouTube" to "com.google.android.youtube", "Spotify" to "com.spotify.music")
        assertThat(matchApp("com.spotify.music", apps)).isEqualTo("com.spotify.music")
        assertThat(matchApp("youtube", apps)).isEqualTo("com.google.android.youtube")
        assertThat(matchApp("spoti", apps)).isEqualTo("com.spotify.music")
        assertThat(matchApp("waze", apps)).isNull()
    }

    @Test
    fun `a number to dial is told from a name`() {
        listOf("+55 (11) 91111-1111", "190", "11911111111").forEach { assertThat(isPhoneNumber(it)).isTrue() }
        listOf("Ana", "Ana 2", "Posto 24 horas", "").forEach { assertThat(isPhoneNumber(it)).isFalse() }
    }

    @Test
    fun `function calls are read from the answer and answered with their ids`() {
        val content = JSONObject(
            """{"role":"model","parts":[
                {"text":"thinking aloud","thought":true},
                {"functionCall":{"id":"a1","name":"car_command","args":{"action":"climate.setFan","value":"3"}},"thoughtSignature":"sig"},
                {"functionCall":{"name":"car_state"}}]}"""
        )
        val calls = Gemini.calls(Gemini.content(JSONObject().put("candidates", JSONArray().put(JSONObject().put("content", content)))))
        assertThat(calls.map { it.name }).containsExactly("car_command", "car_state").inOrder()
        assertThat(calls[0].args.getString("action")).isEqualTo("climate.setFan")
        assertThat(calls[1].id).isNull()
        assertThat(Gemini.text(content)).isEmpty()

        val parts = Gemini.toolResults(calls, listOf(JSONObject().put("ok", true), JSONObject())).getJSONArray("parts")
        assertThat(parts.getJSONObject(0).getJSONObject("functionResponse").getString("id")).isEqualTo("a1")
        assertThat(parts.getJSONObject(1).getJSONObject("functionResponse").has("id")).isFalse()
    }

    @Test
    fun `the model list keeps the Gemini models that answer requests, by their bare id`() {
        val response = JSONObject(
            """{"models":[
                {"name":"models/gemini-3.5-flash-lite","supportedGenerationMethods":["generateContent","countTokens"]},
                {"name":"models/gemini-embedding-001","supportedGenerationMethods":["embedContent"]},
                {"name":"models/gemini-4-hydrogen","supportedGenerationMethods":["generateContent"]},
                {"name":"models/gemini-3.8-flash-tts","supportedGenerationMethods":["generateContent"]},
                {"name":"models/gemini-3.1-flash-image","supportedGenerationMethods":["generateContent"]},
                {"name":"models/imagen-4","supportedGenerationMethods":["generateContent"]}]}"""
        )
        assertThat(Gemini.modelNames(response)).containsExactly("gemini-4-hydrogen", "gemini-3.5-flash-lite").inOrder()
        assertThat(Gemini.modelNames(JSONObject())).isEmpty()
    }

    @Test
    fun `a text to read out goes word for word, without stage directions or being kept, and its sound comes back`() {
        val body = Gemini.speechBody("Ana: te amo <3", "Charon")
        assertThat(body.getJSONArray("input").getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("text")).isEqualTo("Ana: te amo  3")
        assertThat(body.getBoolean("store")).isFalse()
        val answer = JSONObject("""{"steps":[{"type":"thought"},{"type":"model_output","content":[{"type":"audio","mime_type":"audio/wav","data":"UklGRg=="}]}]}""")
        assertThat(String(Gemini.spokenAudio(answer))).isEqualTo("RIFF")
        assertThat(runCatching { Gemini.spokenAudio(JSONObject("""{"steps":[]}""")) }.exceptionOrNull()).isInstanceOf(java.io.IOException::class.java)
    }

    @Test
    fun `the live model reads a text out in the conversations' voice, and only its sound is played`() {
        val setup = LiveVoice.setup("live-1", "Charon", java.util.Locale.forLanguageTag("pt-BR"), "pt-BR").getJSONObject("setup")
        assertThat(setup.getString("model")).isEqualTo("models/live-1")
        assertThat(setup.toString()).contains("\"voiceName\":\"Charon\"")
        assertThat(setup.toString()).contains("\"languageCode\":\"pt-BR\"")
        assertThat(setup.toString()).contains("Portuguese as spoken in Brazil (pt-BR)")
        assertThat(LiveVoice.request("Ana: oi").toString()).contains("Ana: oi")
        val content = JSONObject("""{"modelTurn":{"parts":[{"text":"thinking"},{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AQI="}}]}}""")
        assertThat(LiveVoice.sounds(content).single().toList()).containsExactly(1.toByte(), 2.toByte()).inOrder()
        assertThat(LiveVoice.sounds(JSONObject())).isEmpty()
    }

    @Test
    fun `a model that refuses a language is asked again without, and from then on not at all`() {
        val asked = mutableListOf<String?>()
        val open = { language: String? -> asked += language; if (language != null) throw java.io.IOException("setup refused: no such field") else "open" }
        repeat(2) { assertThat(Gemini.withLanguage("picky", "pt-BR", open)).isEqualTo("open") }
        assertThat(asked).containsExactly("pt-BR", null, null).inOrder()
        // A net that failed is not the model's refusal: nothing is tried again, and the language is asked for next time.
        asked.clear()
        repeat(2) { runCatching { Gemini.withLanguage("offline", "pt-BR") { asked += it; throw java.io.IOException("timeout") } } }
        assertThat(asked).containsExactly("pt-BR", "pt-BR")
    }

    @Test
    fun `live sessions always go to the same model first, Google's old generation last`() {
        fun list(vararg names: String) = JSONObject().put("models", JSONArray(names.map { JSONObject().put("name", "models/$it").put("supportedGenerationMethods", JSONArray(listOf("countTokens", "bidiGenerateContent"))) }))
        val known = arrayOf("gemini-2.5-flash-native-audio-latest", "gemini-2.5-flash-native-audio-preview-12-2025", "gemini-3.8-live", "gemini-3.8-live-extended-thinking", "gemini-live-1", "gemini-4-live")
        val order = listOf("gemini-4-live", "gemini-live-1", "gemini-3.8-live", "gemini-3.8-live-extended-thinking", "gemini-2.5-flash-native-audio-latest", "gemini-2.5-flash-native-audio-preview-12-2025")
        assertThat(LiveSession.liveModels(list(*known))).isEqualTo(order)
        assertThat(LiveSession.liveModels(list(*known.reversedArray()))).isEqualTo(order)
        // Ones not known yet, and ones that do other jobs.
        assertThat(LiveSession.liveModels(list("gemini-6-live-preview", "gemini-5-live", "gemini-transcribe-live-1", "gemini-4-live-translate", "veo-live"))).containsExactly("gemini-5-live", "gemini-6-live-preview").inOrder()
        val other = list("gemini-9").apply { getJSONArray("models").getJSONObject(0).put("supportedGenerationMethods", JSONArray(listOf("generateContent"))) }
        assertThat(LiveSession.liveModels(other)).isEmpty()
        assertThat(LiveSession.liveModels(JSONObject())).isEmpty()
    }

    @Test
    fun `a WebRTC conversation is set up as the other live ones are`() {
        val declarations = JSONArray().put(JSONObject().put("name", "car_command").put("description", "d").put("parameters", JSONObject().put("type", "OBJECT")).put("behavior", "BLOCKING"))
        val body = Interactions.body("You are a car.", "Charon", "pt-BR", 800, declarations)
        assertThat(body.getBoolean("store")).isFalse()
        assertThat(body.getString("system_instruction")).isEqualTo("You are a car.")
        val config = body.getJSONObject("generation_config")
        assertThat(config.getJSONArray("speech_config").getJSONObject(0).toString()).isEqualTo(JSONObject().put("voice", "Charon").put("language", "pt-BR").toString())
        assertThat(config.getJSONObject("audio_config").getInt("silence_duration_ms")).isEqualTo(800)
        val tool = body.getJSONArray("tools").getJSONObject(0)
        assertThat(tool.getString("type")).isEqualTo("function")
        assertThat(tool.getString("name")).isEqualTo("car_command")
        // Refused by this API; the declarations given stay as they are, for the other models.
        assertThat(tool.has("behavior")).isFalse()
        assertThat(declarations.getJSONObject(0).getString("behavior")).isEqualTo("BLOCKING")
    }

    @Test
    fun `WebRTC's messages become the conversation's events, and what is heard over the answer is marked`() {
        var answering = false
        val reader = Interactions.Reader { answering }
        fun read(json: String) = reader.read(JSONObject(json))
        // Idle before anything was asked ends no turn.
        assertThat(read("""{"event_type":"interaction.status_update","status":"idle"}""")).isNull()
        assertThat(read("""{"event_type":"output.transcript.start","transcript_id":"u1","source":"user"}""")).isEqualTo(LiveSession.Event.Heard("", overAnswer = false))
        assertThat(read("""{"event_type":"output.transcript.delta","transcript_id":"u1","transcription_type":"interim","text":"li"}""")).isNull()
        assertThat(read("""{"event_type":"output.transcript.delta","transcript_id":"u1","transcription_type":"final","text":"liga"}""")).isEqualTo(LiveSession.Event.Heard("liga", overAnswer = false))
        assertThat(read("""{"event_type":"interaction.status_update","status":"in_progress"}""")).isNull()
        val calls = read("""{"event_type":"function_call","call_id":"c1","name":"car_command","arguments":{"action":"media.next"}}""") as LiveSession.Event.Calls
        assertThat(calls.calls.single().args.getString("action")).isEqualTo("media.next")
        val result = Interactions.result(calls.calls.single(), JSONObject().put("ok", true))
        assertThat(result.getString("call_id")).isEqualTo("c1")
        assertThat(result.getJSONObject("result").getBoolean("ok")).isTrue()
        read("""{"event_type":"output.transcript.start","transcript_id":"m1","source":"model"}""")
        assertThat(read("""{"event_type":"output.transcript.delta","transcript_id":"m1","text":"Pronto."}""")).isEqualTo(LiveSession.Event.Said("Pronto."))
        // Begun while the car speaks: marked to its end, though the car has fallen quiet by then.
        answering = true
        read("""{"event_type":"output.transcript.start","transcript_id":"u2","source":"user"}""")
        answering = false
        assertThat(read("""{"event_type":"output.transcript.delta","transcript_id":"u2","text":"sim"}""")).isEqualTo(LiveSession.Event.Heard("sim", overAnswer = true))
        assertThat(read("""{"event_type":"output.interrupted"}""")).isEqualTo(LiveSession.Event.Interrupted)
        // The answer is over, but the driver is still speaking: so is the turn.
        assertThat(read("""{"event_type":"interaction.status_update","status":"idle"}""")).isNull()
        read("""{"event_type":"output.transcript.stop","transcript_id":"u2"}""")
        read("""{"event_type":"output.transcript.stop","transcript_id":"u1"}""")
        read("""{"event_type":"interaction.status_update","status":"in_progress"}""")
        assertThat(read("""{"event_type":"interaction.status_update","status":"idle"}""")).isEqualTo(LiveSession.Event.TurnComplete)
        assertThat(read("""{"event_type":"error","error":{"message":"no"}}""")).isEqualTo(LiveSession.Event.Closed("no"))
        assertThat(read("""{"event_type":"step.start"}""")).isNull()
    }

    @Test
    fun `the loudest sample is found in 16-bit sound`() {
        assertThat(Duplex.peak(byteArrayOf(0, 0, 0x2C, 0x01, 0x00, 0x80.toByte()))).isEqualTo(32768)
        assertThat(Duplex.peak(byteArrayOf(0x2C, 0x01, 5))).isEqualTo(300)
        assertThat(Duplex.peak(ByteArray(0))).isEqualTo(0)
    }

    @Test
    fun `a request tries the chosen model, then the ones that last answered, then the default`() {
        val config = AgentConfig(model = "gemini-3.6-flash", answering = listOf("gemini-3.5-flash", "gemini-3.6-flash", "a", "b", "c"))
        assertThat(modelsToTry(config)).containsExactly("gemini-3.6-flash", "gemini-3.5-flash", "a", "b").inOrder()
        assertThat(modelsToTry(AgentConfig(model = " "))).containsExactly(DEFAULT_MODEL)
        assertThat(modelsToTry(AgentConfig(model = "x"))).containsExactly("x", DEFAULT_MODEL).inOrder()
    }

    @Test
    fun `an answer with no content is an error, not silence`() {
        val blocked = JSONObject("""{"candidates":[{"finishReason":"SAFETY"}]}""")
        assertThat(runCatching { Gemini.content(blocked) }.exceptionOrNull()).hasMessageThat().contains("SAFETY")
    }

    @Test
    fun `memories survive a round trip and a broken store reads as empty`() {
        assertThat(AgentStore.decodeMemories("""{"audio_app":"com.spotify.music"}""")).containsExactly("audio_app", "com.spotify.music")
        assertThat(AgentStore.decodeMemories("not json")).isEmpty()
        assertThat(AgentStore.decodeMemories(null)).isEmpty()
    }

    private fun chunk(level: Int) = ShortArray(1_600) { if (it % 2 == 0) level.toShort() else (-level).toShort() }

    /** Feeds [levels] (one 100 ms chunk each) after [before] and returns the first verdict with the chunk it came at. */
    private fun hear(ear: WakeWord.Ear, levels: List<Int>): Pair<Boolean?, Int> {
        levels.forEachIndexed { i, level -> ear.feed(chunk(level))?.let { return it to i } }
        return null to levels.size
    }

    @Test
    fun `a request ends at the pause after speech, cabin noise or not`() {
        // Road noise at 300, speech at 3000: half a second of speech, then quiet. The pause is 8 chunks.
        val ear = WakeWord.Ear(pauseChunks = 8).apply { repeat(30) { feed(chunk(300)) }; begin(keep = 20) }
        val (done, at) = hear(ear, List(4) { 300 } + List(5) { 3_000 } + List(20) { 300 })
        assertThat(done).isTrue()
        assertThat(at).isEqualTo(4 + 5 + 8 - 1)
        // Kept: the sentence the wake phrase came in, and everything since.
        assertThat(ear.audio().size).isEqualTo((20 + at + 1) * 1_600)
    }

    @Test
    fun `a short gap between words does not end the request, and no speech at all gives up`() {
        val ear = WakeWord.Ear(pauseChunks = 8).apply { begin() }
        assertThat(hear(ear, List(3) { 0 } + List(5) { 3_000 } + List(5) { 0 } + List(5) { 3_000 } + List(7) { 0 }).first).isNull()
        assertThat(ear.feed(chunk(0))).isTrue()
        val silent = WakeWord.Ear(pauseChunks = 8).apply { begin() }
        assertThat(hear(silent, List(100) { 20 })).isEqualTo(false to 59)
    }

    @Test
    fun `the chime or a bump does not end the listening, the answer behind it does`() {
        // The chime's two loud chunks and a pause: no words in it, so the wait for the answer goes on.
        val ear = WakeWord.Ear(pauseChunks = 8).apply { begin() }
        assertThat(hear(ear, List(2) { 20 } + List(2) { 3_000 } + List(20) { 20 })).isEqualTo(true to 11)
        assertThat(ear.goOn()).isTrue()
        assertThat(hear(ear, List(15) { 20 } + List(3) { 3_000 } + List(20) { 20 })).isEqualTo(true to 15 + 3 + 8 - 1)
        // Never for longer than nobody speaking at all.
        val noise = WakeWord.Ear(pauseChunks = 8).apply { begin() }
        assertThat(hear(noise, List(2) { 20 } + List(55) { 3_000 } + List(20) { 20 }).first).isTrue()
        assertThat(noise.goOn()).isFalse()
        // With no recognizer to tell the chime from words, the first moments do not count.
        val chimed = WakeWord.Ear(pauseChunks = 8).apply { begin(chimed = true) }
        assertThat(hear(chimed, List(2) { 20 } + List(2) { 3_000 } + List(100) { 20 })).isEqualTo(false to 59)
        // But they are not forgotten: they may have been a quick answer.
        assertThat(chimed.loud).isTrue()
        assertThat(WakeWord.Ear(pauseChunks = 8).apply { begin(); hear(this, List(100) { 20 }) }.loud).isFalse()
    }

    @Test
    fun `a request said in one breath with the wake phrase is already heard when the phrase is noticed`() {
        // The whole sentence is over: it is sent as soon as the quiet goes on, and kept open if the driver speaks on.
        val over = WakeWord.Ear(pauseChunks = 8).apply { repeat(40) { feed(chunk(if (it in 10..30) 3_000 else 300)) }; begin(keep = 35, spoken = true, complete = true) }
        assertThat(over.feed(chunk(300))).isTrue()
        assertThat(over.audio().size).isEqualTo(36 * 1_600)
        val goesOn = WakeWord.Ear(pauseChunks = 8).apply { repeat(40) { feed(chunk(300)) }; begin(keep = 35, spoken = true, complete = true) }
        assertThat(goesOn.feed(chunk(3_000))).isNull()
        assertThat(hear(goesOn, List(8) { 300 })).isEqualTo(true to 7)
    }

    @Test
    fun `a recording is sent as a wav file the model can read`() {
        val wav = WakeWord.wav(shortArrayOf(1, -2))
        assertThat(wav.size).isEqualTo(48)
        assertThat(String(wav, 0, 4)).isEqualTo("RIFF")
        assertThat(wav.takeLast(4)).containsExactly(1.toByte(), 0.toByte(), (-2).toByte(), (-1).toByte()).inOrder()
        val part = Gemini.userAudio(wav).getJSONArray("parts").getJSONObject(0).getJSONObject("inlineData")
        assertThat(part.getString("mimeType")).isEqualTo("audio/wav")
        assertThat(java.util.Base64.getDecoder().decode(part.getString("data"))).isEqualTo(wav)
    }

    @Test
    fun `an MCP answer is found in plain JSON and in an event stream, and an error is thrown with its message`() {
        assertThat(McpClient.answer("""{"jsonrpc":"2.0","id":3,"result":{"a":1}}""", 3).getInt("a")).isEqualTo(1)
        val stream = "event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\nevent: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":4,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"hello\"}]}}\n"
        assertThat(McpClient.toolText(McpClient.answer(stream, 4))).isEqualTo("hello")
        assertThat(runCatching { McpClient.answer("""{"jsonrpc":"2.0","id":5,"error":{"code":-32602,"message":"unknown tool"}}""", 5) }.exceptionOrNull()).hasMessageThat().contains("unknown tool")
        assertThat(runCatching { McpClient.answer(stream, 9) }.exceptionOrNull()).hasMessageThat().contains("no answer")
        assertThat(runCatching { McpClient.toolText(JSONObject("""{"isError":true,"content":[{"type":"text","text":"rate limited"}]}""")) }.exceptionOrNull()).hasMessageThat().contains("rate limited")
    }

    @Test
    fun `search answers are cut down to what a spoken reply needs`() {
        val found = """{"id":"places.search","content":"{\"results\":[{\"name\":\"Kiichi\",\"address\":\"Av. Paulista, 2064\",\"distance_km\":0.47,\"rating\":\"excellent\",\"open_now\":true,\"opening_hours\":{\"monday\":[],\"tuesday\":[{\"opens\":\"12:00\",\"closes\":\"22:00\"}]}}]}"}"""
        val place = places(found, "tuesday").getJSONObject(0)
        assertThat(place.getString("name")).isEqualTo("Kiichi")
        assertThat(place.getDouble("distanceKm")).isEqualTo(0.47)
        assertThat(place.getString("hoursToday")).isEqualTo("12:00-22:00")
        assertThat(places(found, "monday").getJSONObject(0).getString("hoursToday")).isEqualTo("closed")
        assertThat(places("not json", "monday").getString(0)).isEqualTo("not json")
        val pages = webPages("""{"results":[{"url":"https://a.example","title":"A","publish_date":null,"excerpts":["one","two"]}]}""")
        assertThat(pages.getJSONObject(0).getString("text")).isEqualTo("one ... two")
    }

    @Test
    fun `the navigation app gets a destination only once its address is known`() {
        // A bare place name is sent back to be looked up first.
        assertThat(navSearchAllowed("McDonald's", lookedUp = false, sentBack = false)).isFalse()
        // After find_places or web_search, the chosen place goes through.
        assertThat(navSearchAllowed("McDonald's", lookedUp = true, sentBack = false)).isTrue()
        // An address with a house number goes straight away.
        assertThat(navSearchAllowed("Rua Augusta, 500", lookedUp = false, sentBack = false)).isTrue()
        // A saved place the model sends again after being sent back.
        assertThat(navSearchAllowed("home", lookedUp = false, sentBack = true)).isTrue()
    }

    @Test
    fun `the car's sound blocks are read as samples whatever their size`() {
        // Little-endian samples 1, 2, 3, 4, -2 in blocks of two, six and two bytes; then the recorder goes quiet.
        val blocks = ArrayDeque(listOf(byteArrayOf(1, 0), byteArrayOf(2, 0, 3, 0, 4, 0), byteArrayOf(-2, -1)))
        val samples = CarMic.Samples { blocks.removeFirstOrNull() }
        val two = ShortArray(2)
        samples.read(two)
        assertThat(two.toList()).containsExactly(1.toShort(), 2.toShort()).inOrder()
        val three = ShortArray(3)
        samples.read(three)
        assertThat(three.toList()).containsExactly(3.toShort(), 4.toShort(), (-2).toShort()).inOrder()
        assertThat(runCatching { samples.read(two) }.exceptionOrNull()).hasMessageThat().contains("quiet")
    }

    @Test
    fun `an answer reaches the car's voice without its control marks`() {
        assertThat(CarVoice.speakable("Pronto [p500] 22 graus.\n  Algo mais?")).isEqualTo("Pronto (p500) 22 graus. Algo mais?")
    }

    @Test
    fun `a microphone that gives nothing is noticed and opened anew`() {
        var now = 0L
        val watch = MicWatch { now }
        fun feed(peak: Int, silenced: Boolean, chunks: Int) = (1..chunks).count { now += 100; watch.feed(peak, silenced) }

        // The system feeds this app silence: opened anew at once, and again every other second while that lasts.
        assertThat(feed(40, silenced = false, chunks = 10)).isEqualTo(0)
        assertThat(feed(0, silenced = true, chunks = 2)).isEqualTo(0)
        assertThat(watch.dead).isFalse()
        assertThat(feed(0, silenced = true, chunks = 31)).isEqualTo(2)
        assertThat(watch.dead).isTrue()
        assertThat(watch.lostMs).isEqualTo(3_300)
        assertThat(feed(40, silenced = false, chunks = 1)).isEqualTo(0)
        assertThat(watch.dead).isFalse()

        // Lost while the car was talking: nobody was meant to speak.
        watch.forgive()
        assertThat(watch.lostMs).isEqualTo(0)

        // Zeros nobody accounts for take longer, and are tried less often.
        assertThat(feed(0, silenced = false, chunks = 19)).isEqualTo(0)
        assertThat(watch.dead).isFalse()
        assertThat(feed(0, silenced = false, chunks = 60)).isEqualTo(2)
        assertThat(watch.dead).isTrue()
    }

    @Test
    fun `a long sentence is not taken for silence before Google writes it down`() {
        // The car fell quiet at 1 s; the driver has been speaking since and it is 15 s now.
        val spoken = LiveSession.spokenAt(since = 1_000, loudAt = 14_900, wordsAt = 0)
        assertThat(LiveSession.over(ending = false, modelBusy = false, playing = false, idleMs = 15_000 - spoken, unansweredMs = 15_000 - spoken, limitMs = 6_000)).isFalse()
        // Loud sound alone may be music and stops counting; words made out on the car go on for longer, not for ever.
        assertThat(LiveSession.spokenAt(1_000, loudAt = 60_000, wordsAt = 0)).isEqualTo(21_000)
        assertThat(LiveSession.spokenAt(1_000, loudAt = 60_000, wordsAt = 60_000)).isEqualTo(60_000)
        assertThat(LiveSession.spokenAt(1_000, loudAt = 0, wordsAt = 500_000)).isEqualTo(91_000)
    }

    @Test
    fun `the microphone's level goes from a quiet cabin to full scale`() {
        assertThat(Microphone.level(0)).isEqualTo(0f)
        assertThat(Microphone.level(Microphone.SILENT)).isEqualTo(0f)
        assertThat(Microphone.level(3_000)).isWithin(0.05f).of(0.6f)
        assertThat(Microphone.level(32_768)).isEqualTo(1f)
    }

    @Test
    fun `the wake listener hands the microphone to whoever else records`() {
        var clients = emptyList<MicManners.Client>()
        var mode = android.media.AudioManager.MODE_NORMAL
        var now = 0L
        val manners = MicManners({ clients }, { mode }, { now })
        val own = MicManners.Client(1, false)

        // Nobody records: taken at once, kept while alone.
        assertThat(manners.whyWait()).isNull()
        clients = listOf(own)
        assertThat(manners.whyYield(1)).isNull()

        // Another app starts: given up, and not taken back until it is done.
        clients = listOf(own, MicManners.Client(7, false))
        assertThat(manners.whyYield(1)).isEqualTo(MicManners.Reason.OTHER_APP)
        clients = listOf(MicManners.Client(7, false))
        assertThat(manners.whyWait()).isEqualTo(MicManners.Reason.OTHER_APP)
        clients = emptyList()
        assertThat(manners.whyWait()).isNull()

        // A call: given up whoever records.
        mode = android.media.AudioManager.MODE_IN_CALL
        assertThat(manners.whyYield(1)).isEqualTo(MicManners.Reason.CALL)
        assertThat(manners.whyWait()).isEqualTo(MicManners.Reason.CALL)
        mode = android.media.AudioManager.MODE_NORMAL

        // A recorder that never stops is shared with after a while, and its being muted already is not this listener's doing.
        clients = listOf(MicManners.Client(9, true))
        assertThat(manners.whyWait()).isEqualTo(MicManners.Reason.OTHER_APP)
        now += MicManners.LASTING_MS
        assertThat(manners.whyWait()).isNull()
        clients = listOf(own, MicManners.Client(9, true))
        assertThat(manners.whyYield(1)).isNull()
    }

    @Test
    fun `the wake listener backs off when it gets another recorder muted`() {
        var clients = listOf(MicManners.Client(9, false))
        var now = 0L
        val manners = MicManners({ clients }, { android.media.AudioManager.MODE_NORMAL }, { now })
        manners.whyWait()
        now += MicManners.LASTING_MS
        assertThat(manners.whyWait()).isNull()

        clients = listOf(MicManners.Client(1, false), MicManners.Client(9, true))
        assertThat(manners.whyYield(1)).isEqualTo(MicManners.Reason.MUTING)
        clients = listOf(MicManners.Client(9, false))
        assertThat(manners.whyWait()).isEqualTo(MicManners.Reason.MUTING)
        now += MicManners.FIRST_BACK_OFF_MS
        assertThat(manners.whyWait()).isNull()
    }

    @Test
    fun `a live conversation ends on the model's word, on silence, or when the cabin's talk goes unanswered`() {
        fun over(ending: Boolean = false, busy: Boolean = false, playing: Boolean = false, idle: Long = 0, unanswered: Long = 0) =
            LiveSession.over(ending, busy, playing, idle, unanswered, limitMs = 6_000)
        assertThat(over(idle = 5_000)).isFalse()
        assertThat(over(idle = 6_000)).isTrue()
        // The model is working on an answer: silence alone does not end it.
        assertThat(over(busy = true, idle = 10_000, unanswered = 10_000)).isFalse()
        // It ended the conversation: at once after its turn, but never over its own voice.
        assertThat(over(ending = true, busy = true, idle = 2_000)).isTrue()
        assertThat(over(ending = true, playing = true, idle = 2_000)).isFalse()
        // People keep talking and it keeps quiet, as told: the microphone does not stay open for ever.
        assertThat(over(busy = true, idle = 100, unanswered = 30_000)).isTrue()
    }
}
