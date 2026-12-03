package com.personal.diecastgarage

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.personal.diecastgarage.scan.Box
import com.personal.diecastgarage.scan.CarIdentifier
import com.personal.diecastgarage.scan.Confidence
import com.personal.diecastgarage.scan.CropProvider
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Base64
import java.util.Collections

/**
 * Runs the real Anthropic SDK against a local fake of POST /v1/messages that returns canned replies,
 * so the multi-car flow (Sonnet first, Opus for unsure cars) is tested without an API key.
 */
class CarIdentifierTest {
    private val mapper = ObjectMapper()
    private lateinit var server: MockWebServer
    private val requests = Collections.synchronizedList(mutableListOf<Pair<Map<String, String>, JsonNode>>())
    private var replies: (model: String, body: JsonNode) -> String = { _, _ -> error("no reply set") }

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path?.startsWith("/v1/messages") != true) return MockResponse().setResponseCode(404)
                val body = mapper.readTree(request.body.readUtf8())
                val headers = request.headers.names().associate { it.lowercase() to request.headers.values(it).joinToString(",") }
                requests += headers to body
                return MockResponse()
                    .setHeader("content-type", "application/json")
                    .setBody(replies(body.path("model").asText(), body))
            }
        }
        server.start()
    }

    @After
    fun stop() = server.shutdown()

    private fun client() = AnthropicOkHttpClient.builder()
        .apiKey("test-key-not-real")
        .baseUrl(server.url("/").toString().trimEnd('/'))
        .maxRetries(0)
        .build()

    private fun message(model: String, carsJson: String): String {
        val msg: ObjectNode = mapper.createObjectNode()
        msg.put("id", "msg_test").put("type", "message").put("role", "assistant").put("model", model)
        msg.putArray("content").addObject().put("type", "text").put("text", carsJson)
        msg.put("stop_reason", "end_turn").putNull("stop_sequence")
        msg.putObject("usage").put("input_tokens", 2500).put("output_tokens", 800)
        return mapper.writeValueAsString(msg)
    }

    private fun sampleReply(name: String) =
        File("src/test/resources/$name").readText()

    private val photo = "FULL-PHOTO".toByteArray()
    private val cropBytes = "CROP-OF-CAR-2".toByteArray()
    private val cropsAsked = mutableListOf<Box>()
    private val crops = CropProvider { box -> cropsAsked += box; cropBytes }

    @Test
    fun threeCars_oneUnsure_isRecheckedByOpusOnItsCrop() = runBlocking {
        replies = { model, _ ->
            if (model == CarIdentifier.PRIMARY_MODEL) message(model, sampleReply("sonnet_three_cars.json"))
            else message(model, sampleReply("opus_one_car.json"))
        }
        val progress = mutableListOf<String>()
        val result = CarIdentifier(client()).identify(photo, crops) { progress += it }

        // Two calls: Sonnet on the whole photo, then Opus on the crop of the unsure car.
        assertEquals(2, requests.size)
        val (sonnetHeaders, sonnetBody) = requests[0]
        val (_, opusBody) = requests[1]
        assertEquals("claude-sonnet-5-5", sonnetBody.path("model").asText())
        assertEquals("claude-opus-5-5", opusBody.path("model").asText())

        // Request shape: image first, then text; JSON schema output; server-side refusal fallback on.
        val content = sonnetBody.path("messages")[0].path("content")
        assertEquals("image", content[0].path("type").asText())
        assertEquals("image/jpeg", content[0].path("source").path("media_type").asText())
        assertEquals(Base64.getEncoder().encodeToString(photo), content[0].path("source").path("data").asText())
        assertEquals("text", content[1].path("type").asText())
        assertEquals("json_schema", sonnetBody.path("output_config").path("format").path("type").asText())
        assertEquals("medium", sonnetBody.path("output_config").path("effort").asText())
        assertEquals("default", sonnetBody.path("fallbacks").asText())
        assertTrue(sonnetHeaders["anthropic-beta"].orEmpty().contains("server-side-fallback-2026-07-01"))
        assertEquals(
            listOf("low", "medium", "high", "unidentified").sorted(),
            sonnetBody.path("output_config").path("format").path("schema").path("properties").path("cars")
                .path("items").path("properties").path("confidence").path("enum").map { it.asText() }.sorted(),
        )

        // Opus got the crop of car 2 (its box), at high effort, with Sonnet's guess as a hint.
        assertEquals(listOf(Box(380, 300, 620, 560)), cropsAsked)
        val opusContent = opusBody.path("messages")[0].path("content")
        assertEquals(Base64.getEncoder().encodeToString(cropBytes), opusContent[0].path("source").path("data").asText())
        assertEquals("high", opusBody.path("output_config").path("effort").asText())
        assertTrue(opusContent[1].path("text").asText().contains("Twin Mill"))

        // Result: 3 cars, car 2 replaced by Opus's answer but keeping the full-photo box.
        assertEquals(3, result.cars.size)
        assertEquals("Bone Shaker", result.cars[0].castingName)
        assertEquals("Sonnet 5.5", result.cars[0].identifiedBy)
        assertEquals("Deora II", result.cars[1].castingName)
        assertEquals(Confidence.HIGH, result.cars[1].confidence)
        assertEquals("Opus 5.5", result.cars[1].identifiedBy)
        assertEquals(Box(380, 300, 620, 560), result.cars[1].box)
        assertEquals("Maisto", result.cars[2].brand)
        // Sonnet 2500*2+800*10 = $0.013, Opus 2500*4+800*20 = $0.026
        assertEquals(0.039, result.costUsd, 1e-9)
        assertTrue(progress.any { it.contains("Opus 5.5") })
    }

    @Test
    fun noCarsFromSonnet_opusRescansWholePhoto() = runBlocking {
        replies = { model, _ ->
            if (model == CarIdentifier.PRIMARY_MODEL) message(model, """{"cars":[]}""")
            else message(model, sampleReply("sonnet_three_cars.json"))
        }
        val result = CarIdentifier(client()).identify(photo, crops)
        assertEquals(2, requests.size)
        val opusContent = requests[1].second.path("messages")[0].path("content")
        assertEquals(Base64.getEncoder().encodeToString(photo), opusContent[0].path("source").path("data").asText())
        assertEquals(3, result.cars.size)
        assertEquals("Opus 5.5", result.cars[0].identifiedBy)
        assertTrue(cropsAsked.isEmpty())
    }

    @Test
    fun fallbackOff_onlySonnetIsCalled() = runBlocking {
        replies = { model, _ -> message(model, sampleReply("sonnet_three_cars.json")) }
        val result = CarIdentifier(client(), useOpusFallback = false).identify(photo, crops)
        assertEquals(1, requests.size)
        assertEquals(Confidence.LOW, result.cars[1].confidence)
    }

    @Test
    fun refusal_isReportedNotCrashing() = runBlocking {
        replies = { model, _ ->
            """{"id":"m","type":"message","role":"assistant","model":"$model","content":[],
               "stop_reason":"refusal","stop_sequence":null,
               "stop_details":{"type":"refusal","category":null,"explanation":"test"},
               "usage":{"input_tokens":10,"output_tokens":0}}"""
        }
        val err = runCatching { CarIdentifier(client()).identify(photo, crops) }.exceptionOrNull()
        assertTrue(err?.message.orEmpty(), err?.message.orEmpty().contains("declined"))
        assertEquals(2, requests.size) // Sonnet, then Opus on the whole photo
    }
}
