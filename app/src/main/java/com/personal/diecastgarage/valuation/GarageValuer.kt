package com.personal.diecastgarage.valuation

import com.anthropic.client.AnthropicClient
import com.anthropic.core.JsonValue
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaWebSearchTool20260209
import com.anthropic.models.beta.messages.MessageCreateParams
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/** The identification fields the valuer needs; id is the garage row id. */
data class CarToValue(
    val id: Long,
    val brand: String,
    val castingName: String,
    val series: String,
    val year: String,
    val colour: String,
    val notes: String,
)

object ValueMethod {
    const val ESTIMATE = "estimate"
    const val WEB = "web"
    const val MANUAL = "manual"
}

data class CarValue(
    val id: Long,
    val low: Double,
    val high: Double,
    /** [ValueMethod.ESTIMATE] (model knowledge only) or [ValueMethod.WEB] (checked against web search). */
    val method: String,
    val note: String,
    val sources: List<String>,
)

data class ValuationSummary(val valued: Int, val searched: Int, val costUsd: Double, val problems: List<String>)

/**
 * Values loose 1:64 cars in very good condition, in USD, in two steps:
 *  1. Quick estimate for every car from Claude Sonnet 5.5's own knowledge, 25 cars per request, no web.
 *  2. Cars flagged as possibly valuable, or estimated at or above [searchThreshold], are looked up with
 *     the web search tool (recent sold prices, price guides), one car per request.
 */
class GarageValuer(
    private val client: AnthropicClient,
    private val webSearch: Boolean = true,
    private val searchThreshold: Double = 5.0,
    private val batchSize: Int = 25,
    private val parallelSearches: Int = 3,
) {
    companion object {
        const val MODEL = "claude-sonnet-5-5"
        private const val IN_PRICE = 2.0 / 1_000_000
        private const val OUT_PRICE = 10.0 / 1_000_000
        private const val SEARCH_PRICE = 10.0 / 1000

        val SYSTEM_PROMPT = """
            You are a price guide for 1:64 scale die-cast cars (Hot Wheels, Matchbox, Maisto, Majorette, Mini GT and similar).
            Every car is LOOSE (no package) and in VERY GOOD condition: light play wear at most, no missing parts.
            Values are in US dollars and reflect what such a car typically SELLS for today (completed sales such as
            eBay sold listings), not asking prices, and not carded/boxed prices.
            Most loose mainline cars sell for about $0.50 to $3. Treasure Hunts, Super Treasure Hunts (Spectraflame
            paint, Real Riders), Red Line Club and other premium/limited releases, early Redlines (1968-1977) and rare
            colour or wheel variations can be worth much more.
            Give a realistic low-high range. When the identification is vague, widen the range rather than guess high.
        """.trimIndent()

        private val ESTIMATE_SCHEMA: Map<String, Any> = mapOf(
            "type" to "object",
            "additionalProperties" to false,
            "required" to listOf("cars"),
            "properties" to mapOf(
                "cars" to mapOf(
                    "type" to "array",
                    "items" to mapOf(
                        "type" to "object",
                        "additionalProperties" to false,
                        "required" to listOf("id", "value_low", "value_high", "possibly_valuable", "note"),
                        "properties" to mapOf(
                            "id" to mapOf("type" to "integer"),
                            "value_low" to mapOf("type" to "number"),
                            "value_high" to mapOf("type" to "number"),
                            "possibly_valuable" to mapOf(
                                "type" to "boolean",
                                "description" to "true if this could be a Treasure Hunt, premium, early, rare or otherwise above-average car worth checking against real sales",
                            ),
                            "note" to mapOf("type" to "string", "description" to "One short sentence on why"),
                        ),
                    ),
                ),
            ),
        )

        private val mapper = ObjectMapper()

        fun describe(c: CarToValue) = listOf(
            "brand" to c.brand, "casting" to c.castingName, "series" to c.series,
            "year" to c.year, "colour" to c.colour, "notes" to c.notes,
        ).filter { it.second.isNotBlank() }.joinToString("; ") { "${it.first}: ${it.second}" }

        fun estimatePrompt(cars: List<CarToValue>): String = buildString {
            append("Estimate the value of each of these cars (loose, very good condition, USD). ")
            append("Return one entry per car, using the same id.\n\n")
            cars.forEach { append("id ${it.id}: ${describe(it)}\n") }
        }

        fun searchPrompt(c: CarToValue, first: CarValue?): String = buildString {
            append("Find the current market value of this loose die-cast car in very good condition:\n")
            append(describe(c)).append("\n\n")
            if (first != null) {
                append("A quick estimate without searching was \$${fmt(first.low)}-\$${fmt(first.high)} (${first.note}).\n\n")
            }
            append("Search for recent SOLD prices of this exact casting and version (colour, series, Treasure Hunt status ")
            append("matter). Prefer eBay sold listings, hobbyDB and collector price guides. Ignore carded/boxed and multi-car ")
            append("lot prices unless you adjust them to a single loose car. If you find few sales, say so and widen the range.\n\n")
            append("End your answer with one line containing only this JSON object:\n")
            append("{\"value_low\": <number>, \"value_high\": <number>, \"note\": \"<one short sentence: what the sales show>\"}")
        }

        private fun fmt(d: Double) = if (d >= 10) "%.0f".format(java.util.Locale.US, d) else "%.2f".format(java.util.Locale.US, d)

        /** Parses the step-1 structured reply. Visible for tests. */
        fun parseEstimates(json: String): List<Pair<CarValue, Boolean>> {
            val root = mapper.readTree(json)
            return root.path("cars").mapNotNull { n ->
                val id = n.path("id").asLong(-1)
                if (id < 0) return@mapNotNull null
                val (lo, hi) = range(n)
                CarValue(id, lo, hi, ValueMethod.ESTIMATE, n.path("note").asText(""), emptyList()) to
                    n.path("possibly_valuable").asBoolean(false)
            }
        }

        /** Finds the last {...} JSON object with value_low/value_high in free text. Visible for tests. */
        fun parseFinalJson(text: String): JsonNode? {
            var end = text.lastIndexOf('}')
            while (end >= 0) {
                var depth = 0
                var start = end
                while (start >= 0) {
                    when (text[start]) {
                        '}' -> depth++
                        '{' -> { depth--; if (depth == 0) break }
                    }
                    start--
                }
                if (start < 0) return null
                val node = runCatching { mapper.readTree(text.substring(start, end + 1)) }.getOrNull()
                if (node != null && node.has("value_low") && node.has("value_high")) return node
                end = text.lastIndexOf('}', start - 1)
            }
            return null
        }

        private fun range(n: JsonNode): Pair<Double, Double> {
            val a = n.path("value_low").asDouble(0.0).coerceAtLeast(0.0)
            val b = n.path("value_high").asDouble(0.0).coerceAtLeast(0.0)
            return minOf(a, b) to maxOf(a, b)
        }
    }

    private fun usageCost(msg: BetaMessage): Double {
        val u = msg.usage()
        val input = u.inputTokens() + u.cacheCreationInputTokens().orElse(0L) * 1.25 + u.cacheReadInputTokens().orElse(0L) * 0.1
        val searches = u.serverToolUse().map { it.webSearchRequests() }.orElse(0L)
        return input * IN_PRICE + u.outputTokens() * OUT_PRICE + searches * SEARCH_PRICE
    }

    private fun baseParams(effort: BetaOutputConfig.Effort): MessageCreateParams.Builder =
        MessageCreateParams.builder()
            .model(MODEL)
            .maxTokens(16000L)
            .system(SYSTEM_PROMPT)
            .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
            .fallbacksDefault()
            .outputConfig(BetaOutputConfig.builder().effort(effort).build())

    private fun textAfterFallback(msg: BetaMessage): String {
        val blocks = msg.content()
        val start = blocks.indexOfLast { it.fallback().isPresent } + 1
        return blocks.drop(start).mapNotNull { b -> b.text().map { it.text() }.orElse(null) }.joinToString("")
    }

    /**
     * Values [cars]. [onResult] is called as each car's value is known (so progress survives a cancel).
     * Throws only if the very first request fails (bad key, no credit, no network); later failures are
     * reported in [ValuationSummary.problems] and those cars are left as they were.
     */
    suspend fun value(
        cars: List<CarToValue>,
        onProgress: (String) -> Unit = {},
        onResult: suspend (CarValue) -> Unit,
    ): ValuationSummary = coroutineScope {
        var cost = 0.0
        val problems = mutableListOf<String>()
        val estimates = mutableMapOf<Long, Pair<CarValue, Boolean>>()
        var valued = 0

        // Step 1: quick estimates in batches.
        val batches = cars.chunked(batchSize)
        batches.forEachIndexed { i, batch ->
            val from = i * batchSize + 1
            onProgress("Quick estimate: cars $from–${from + batch.size - 1} of ${cars.size}…")
            val params = baseParams(BetaOutputConfig.Effort.LOW)
                .outputConfig(
                    BetaOutputConfig.builder()
                        .effort(BetaOutputConfig.Effort.LOW)
                        .format(
                            BetaJsonOutputFormat.builder().schema(
                                BetaJsonOutputFormat.Schema.builder()
                                    .putAllAdditionalProperties(ESTIMATE_SCHEMA.mapValues { JsonValue.from(it.value) })
                                    .build()
                            ).build()
                        )
                        .build()
                )
                .addUserMessage(estimatePrompt(batch))
                .build()
            val msg = try {
                withContext(Dispatchers.IO) { client.beta().messages().create(params) }
            } catch (e: Exception) {
                if (i == 0) throw e
                problems += "Estimate batch ${i + 1} failed: ${e.message}"
                return@forEachIndexed
            }
            cost += usageCost(msg)
            if (msg.stopReason().orElse(null) == BetaStopReason.REFUSAL) {
                problems += "Estimate batch ${i + 1} was declined"
                return@forEachIndexed
            }
            val ids = batch.map { it.id }.toSet()
            val parsed = runCatching { parseEstimates(textAfterFallback(msg)) }.getOrElse {
                problems += "Estimate batch ${i + 1}: unreadable answer"
                emptyList()
            }
            for ((v, flag) in parsed) if (v.id in ids) estimates[v.id] = v to flag
        }

        // Cars that don't need a search are done.
        val toSearch = mutableListOf<CarToValue>()
        for (car in cars) {
            val e = estimates[car.id] ?: continue
            if (webSearch && (e.second || e.first.high >= searchThreshold)) toSearch += car
            else { onResult(e.first); valued++ }
        }

        // Step 2: web search for the possibly valuable ones, a few at a time.
        val done = AtomicInteger(0)
        val gate = Semaphore(parallelSearches)
        val searchCosts = toSearch.map { car ->
            async {
                gate.withPermit {
                    onProgress("Checking sold prices: ${done.get() + 1} of ${toSearch.size} (${car.castingName.ifBlank { "car" }})…")
                    val first = estimates[car.id]?.first
                    val (result, c) = try {
                        searchOne(car, first)
                    } catch (e: Exception) {
                        null to 0.0
                    }
                    done.incrementAndGet()
                    val final = result ?: first?.copy(note = (first.note + " (web check failed; quick estimate kept)").trim())
                    if (final != null) { onResult(final); synchronized(this@GarageValuer) { valued++ } }
                    if (result == null) synchronized(problems) { problems += "${car.castingName.ifBlank { "Car ${car.id}" }}: web check failed" }
                    c
                }
            }
        }.awaitAll()
        cost += searchCosts.sum()

        ValuationSummary(valued, toSearch.size, cost, problems)
    }

    /** One car with web search. Handles pause_turn continuations. Returns (value or null, cost). */
    private suspend fun searchOne(car: CarToValue, first: CarValue?): Pair<CarValue?, Double> =
        withContext(Dispatchers.IO) {
            val prompt = searchPrompt(car, first)
            val history = mutableListOf<BetaMessage>()
            var cost = 0.0
            var last: BetaMessage? = null
            repeat(4) {
                val builder = baseParams(BetaOutputConfig.Effort.MEDIUM)
                    .addTool(BetaWebSearchTool20260209.builder().maxUses(4L).build())
                    .addUserMessage(prompt)
                history.forEach { builder.addMessage(it) }
                val msg = client.beta().messages().create(builder.build())
                cost += usageCost(msg)
                last = msg
                if (msg.stopReason().orElse(null) != BetaStopReason.PAUSE_TURN) return@withContext finish(car, history + msg, cost)
                history += msg
            }
            finish(car, history.ifEmpty { listOfNotNull(last) }, cost)
        }

    private fun finish(car: CarToValue, turns: List<BetaMessage>, cost: Double): Pair<CarValue?, Double> {
        val lastMsg = turns.lastOrNull() ?: return null to cost
        if (lastMsg.stopReason().orElse(null) == BetaStopReason.REFUSAL) return null to cost
        val text = turns.joinToString("\n") { textAfterFallback(it) }
        val json = parseFinalJson(text) ?: return null to cost
        val (lo, hi) = range(json)

        // Sources: pages the answer cites; if none, the search results it read.
        val cited = LinkedHashSet<String>()
        val found = LinkedHashSet<String>()
        for (m in turns) for (b in m.content()) {
            b.text().ifPresent { t ->
                t.citations().ifPresent { cs -> cs.forEach { c -> c.webSearchResultLocation().ifPresent { cited += it.url() } } }
            }
            b.webSearchToolResult().ifPresent { r -> r.content().resultBlocks().ifPresent { rs -> rs.forEach { found += it.url() } } }
        }
        val sources = (cited.ifEmpty { found }).take(5)
        return CarValue(car.id, lo, hi, ValueMethod.WEB, json.path("note").asText(""), sources.toList()) to cost
    }
}
