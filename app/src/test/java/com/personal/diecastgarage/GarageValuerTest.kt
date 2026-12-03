package com.personal.diecastgarage

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.personal.diecastgarage.valuation.CarToValue
import com.personal.diecastgarage.valuation.CarValue
import com.personal.diecastgarage.valuation.GarageValuer
import com.personal.diecastgarage.valuation.ValueMethod
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections

class GarageValuerTest {
    private val mapper = ObjectMapper()
    private lateinit var server: MockWebServer
    private val requests = Collections.synchronizedList(mutableListOf<JsonNode>())

    private val cars = listOf(
        CarToValue(1, "Hot Wheels", "Bone Shaker", "HW Flames", "2023", "black", "loose"),
        CarToValue(2, "Hot Wheels", "'67 Camaro", "Super Treasure Hunt", "2019", "spectraflame red", "Real Riders"),
        CarToValue(3, "Matchbox", "'63 Volkswagen Beetle", "", "1980s", "blue", "made in England"),
    )

    private val estimateReply = """{"cars":[
        {"id":1,"value_low":0.5,"value_high":1.5,"possibly_valuable":false,"note":"Common mainline"},
        {"id":2,"value_low":20,"value_high":40,"possibly_valuable":true,"note":"Super Treasure Hunt"},
        {"id":3,"value_low":4,"value_high":8,"possibly_valuable":false,"note":"Older Lesney-era casting"}]}"""

    private fun msg(content: String, stop: String, searches: Int = 0) = """
        {"id":"m","type":"message","role":"assistant","model":"claude-sonnet-5-5","content":$content,
         "stop_reason":"$stop","stop_sequence":null,
         "usage":{"input_tokens":1000,"output_tokens":100,"server_tool_use":{"web_search_requests":$searches}}}"""

    private fun searchBlocks(url: String) = """
        {"type":"server_tool_use","id":"srvtoolu_1","name":"web_search","input":{"query":"sold"}},
        {"type":"web_search_tool_result","tool_use_id":"srvtoolu_1","content":[
          {"type":"web_search_result","url":"$url","title":"t","encrypted_content":"x","page_age":null}]}"""

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = mapper.readTree(request.body.readUtf8())
                requests.add(body)
                val prompt = body.path("messages")[0].path("content").let { c ->
                    if (c.isTextual) c.asText() else c[0].path("text").asText()
                }
                val reply = when {
                    body.path("output_config").has("format") ->
                        msg("[{\"type\":\"text\",\"text\":${mapper.writeValueAsString(estimateReply)}}]", "end_turn")
                    prompt.contains("Camaro") && body.path("messages").size() == 1 ->
                        msg("[${searchBlocks("https://example.com/search-only")}]", "pause_turn", searches = 1)
                    prompt.contains("Camaro") -> msg(
                        """[${searchBlocks("https://example.com/camaro-sold")},
                            {"type":"text","text":"Recent sales were 25 to 45 dollars.","citations":[
                              {"type":"web_search_result_location","url":"https://example.com/camaro-sold","title":"sold",
                               "encrypted_index":"e","cited_text":"sold for 30"}]},
                            {"type":"text","text":"\n{\"value_low\": 25, \"value_high\": 45, \"note\": \"Several loose sales\"}"}]""",
                        "end_turn", searches = 1,
                    )
                    prompt.contains("Beetle") -> msg(
                        """[${searchBlocks("https://example.com/beetle")},
                            {"type":"text","text":"Few sales found. {\"value_low\": 3, \"value_high\": 6, \"note\": \"Few sales\"}"}]""",
                        "end_turn", searches = 2,
                    )
                    else -> error("unexpected request: $prompt")
                }
                return MockResponse().setHeader("content-type", "application/json").setBody(reply)
            }
        }
        server.start()
    }

    @After
    fun stop() = server.shutdown()

    private fun client() = AnthropicOkHttpClient.builder()
        .apiKey("test-key-not-real").baseUrl(server.url("/").toString().trimEnd('/')).maxRetries(0).build()

    @Test
    fun estimatesAll_thenSearchesOnlyFlaggedOrAboveThreshold() = runBlocking {
        val results = Collections.synchronizedList(mutableListOf<CarValue>())
        val summary = GarageValuer(client(), searchThreshold = 5.0).value(cars) { results.add(it) }

        // 1 estimate request + Camaro (pause_turn, then continuation) + Beetle = 4 requests.
        assertEquals(4, requests.size)
        val estimate = requests.first { it.path("output_config").has("format") }
        assertEquals("claude-sonnet-5-5", estimate.path("model").asText())
        assertEquals("low", estimate.path("output_config").path("effort").asText())
        assertTrue(estimate.path("tools").isMissingNode || estimate.path("tools").size() == 0)
        val searches = requests.filter { it.path("tools").size() > 0 }
        assertEquals(3, searches.size)
        searches.forEach {
            assertEquals("web_search_20260209", it.path("tools")[0].path("type").asText())
            assertEquals("default", it.path("fallbacks").asText())
        }
        // The continuation re-sends the paused assistant turn.
        assertTrue(searches.any { it.path("messages").size() == 2 && it.path("messages")[1].path("role").asText() == "assistant" })

        val byId = results.associateBy { it.id }
        assertEquals(3, byId.size)
        assertEquals(ValueMethod.ESTIMATE, byId[1]!!.method)
        assertEquals(1.5, byId[1]!!.high, 0.0)
        assertEquals(ValueMethod.WEB, byId[2]!!.method)
        assertEquals(25.0, byId[2]!!.low, 0.0)
        assertEquals(45.0, byId[2]!!.high, 0.0)
        assertEquals(listOf("https://example.com/camaro-sold"), byId[2]!!.sources) // cited page wins
        assertEquals(ValueMethod.WEB, byId[3]!!.method) // estimate high $8 >= $5 threshold
        assertEquals(listOf("https://example.com/beetle"), byId[3]!!.sources) // no citation: search results
        assertEquals(2, summary.searched)
        assertEquals(3, summary.valued)
        assertTrue(summary.problems.isEmpty())
        // 4 requests x (1000*$2 + 100*$10)/1M = $0.012, plus 4 searches x $0.01
        assertEquals(0.052, summary.costUsd, 1e-9)
    }

    @Test
    fun webSearchOff_onlyEstimates() = runBlocking {
        val results = mutableListOf<CarValue>()
        val summary = GarageValuer(client(), webSearch = false).value(cars) { results += it }
        assertEquals(1, requests.size)
        assertEquals(3, results.size)
        assertTrue(results.all { it.method == ValueMethod.ESTIMATE })
        assertEquals(0, summary.searched)
    }

    @Test
    fun batchesOf25() = runBlocking {
        val many = (1L..60L).map { CarToValue(it, "Hot Wheels", "Car $it", "", "", "", "") }
        GarageValuer(client(), webSearch = false).value(many) { }
        assertEquals(3, requests.size)
    }

    @Test
    fun parseFinalJson_findsLastValueObject() {
        val n = GarageValuer.parseFinalJson("""Sales {"a":1} then {"value_low": 2, "value_high": 3.5, "note": "x {y}"} done""")
        assertEquals(3.5, n!!.path("value_high").asDouble(), 0.0)
        assertNull(GarageValuer.parseFinalJson("no json here"))
    }
}
