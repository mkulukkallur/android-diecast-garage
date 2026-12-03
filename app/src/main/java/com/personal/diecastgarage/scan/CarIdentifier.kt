package com.personal.diecastgarage.scan

import com.anthropic.client.AnthropicClient
import com.anthropic.core.JsonValue
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaBase64ImageSource
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.MessageCreateParams
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.Base64

enum class Confidence {
    HIGH, MEDIUM, LOW, UNIDENTIFIED;

    /** Sonnet's answer for this car is not good enough: ask Opus. */
    val needsSecondOpinion get() = this == LOW || this == UNIDENTIFIED

    companion object {
        fun parse(s: String?): Confidence =
            entries.firstOrNull { it.name.equals(s?.trim(), ignoreCase = true) } ?: UNIDENTIFIED
    }
}

/** Bounding box in 0..1000 coordinates relative to the photo's width and height. */
data class Box(val xMin: Int, val yMin: Int, val xMax: Int, val yMax: Int) {
    fun normalized(): Box {
        fun c(v: Int) = v.coerceIn(0, 1000)
        val x0 = c(minOf(xMin, xMax)); val x1 = c(maxOf(xMin, xMax))
        val y0 = c(minOf(yMin, yMax)); val y1 = c(maxOf(yMin, yMax))
        return Box(x0, y0, maxOf(x1, x0 + 1), maxOf(y1, y0 + 1))
    }
}

data class CarGuess(
    val brand: String,
    val castingName: String,
    val series: String,
    val year: String,
    val colour: String,
    val notes: String,
    val confidence: Confidence,
    val box: Box?,
    val identifiedBy: String,
)

data class ScanResult(val cars: List<CarGuess>, val costUsd: Double, val log: List<String>)

/** Supplies a JPEG of one region of the photo being scanned (used for the Opus second opinion). */
fun interface CropProvider {
    fun cropJpeg(box: Box): ByteArray
}

class ScanException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Two-tier identification:
 *  1. Claude Sonnet 5.5 looks at the whole photo and lists every car with a box and a confidence.
 *  2. Each car Sonnet marks low/unidentified is cropped from the photo and re-checked by Claude Opus 5.5.
 *     If Sonnet finds no cars at all, or its answer can't be parsed, Opus re-scans the whole photo.
 */
class CarIdentifier(
    private val client: AnthropicClient,
    private val useOpusFallback: Boolean = true,
) {
    companion object {
        const val PRIMARY_MODEL = "claude-sonnet-5-5"
        const val FALLBACK_MODEL = "claude-opus-5-5"

        /** USD per million tokens (input, output), for the per-scan cost estimate. */
        private val PRICES = mapOf(
            "claude-sonnet-5-5" to (2.0 to 10.0),
            "claude-sonnet-5" to (2.0 to 10.0),
            "claude-opus-5-5" to (4.0 to 20.0),
            "claude-opus-5" to (5.0 to 25.0),
            "claude-opus-4-8" to (5.0 to 25.0),
        )

        fun displayName(model: String) = when {
            model.startsWith("claude-sonnet-5-5") -> "Sonnet 5.5"
            model.startsWith("claude-opus-5-5") -> "Opus 5.5"
            else -> model
        }

        val SYSTEM_PROMPT = """
            You identify 1:64 scale die-cast model cars from photos for a collector's personal catalogue.
            Most cars are Hot Wheels, Matchbox or Maisto; others may be Majorette, Tomica, Mini GT, Greenlight,
            Johnny Lightning, Siku, Jada or unbranded. Cars may be loose or still in blister packs.

            For each car report:
            - brand: the manufacturer, e.g. "Hot Wheels", "Matchbox", "Maisto". Use "" if you cannot tell.
            - casting_name: the manufacturer's casting name as collectors know it, e.g. "Bone Shaker",
              "'16 Ford Mustang", "Nissan Skyline GT-R (BNR34)". Read the card or base text when visible.
            - series: the line or sub-series, e.g. "HW Dream Garage", "Car Culture: Japan Historics", "Matchbox
              Moving Parts", "Fresh Metal". Use "" if unknown.
            - year: the release year of this particular version if you can tell (card copyright, series), else "".
            - colour: main body colour and notable deco, e.g. "metallic blue with white racing stripes".
            - notes: short distinguishing details (carded or loose, tampo, wheels, treasure hunt flame logo, damage).
            - confidence:
                "high"  = brand and casting are clear;
                "medium" = casting is very likely right but series/year are uncertain;
                "low" = the casting is a guess;
                "unidentified" = you can see a car but cannot name the casting.
            - box: x_min, y_min, x_max, y_max as integers from 0 to 1000, relative to the image width and height
              (0,0 = top-left), tightly around that car (or its blister pack if carded).

            Never invent details to look complete: use "" and lower the confidence instead.
        """.trimIndent()

        val FULL_PHOTO_PROMPT = """
            Find every individual die-cast car in this photo and identify each one.
            List them left to right, then top to bottom. If there are no die-cast cars, return an empty list.
        """.trimIndent()

        fun cropPrompt(first: CarGuess?): String = buildString {
            append("This image is cropped from a larger photo and shows one die-cast car ")
            append("(parts of neighbouring cars may be visible at the edges: identify the car in the centre). ")
            append("Return exactly one entry for that car, with a box around it in this cropped image.")
            if (first != null) {
                append("\n\nA quicker first pass was unsure. It guessed: brand \"${first.brand}\", ")
                append("casting \"${first.castingName}\", series \"${first.series}\", colour \"${first.colour}\" ")
                append("(confidence ${first.confidence.name.lowercase()}). Treat this only as a hint; it may be wrong.")
            }
        }

        private val SCHEMA: Map<String, Any> = run {
            fun str(description: String) = mapOf("type" to "string", "description" to description)
            fun int() = mapOf("type" to "integer")
            val box = mapOf(
                "type" to "object",
                "additionalProperties" to false,
                "required" to listOf("x_min", "y_min", "x_max", "y_max"),
                "properties" to mapOf("x_min" to int(), "y_min" to int(), "x_max" to int(), "y_max" to int()),
            )
            val car = mapOf(
                "type" to "object",
                "additionalProperties" to false,
                "required" to listOf("brand", "casting_name", "series", "year", "colour", "notes", "confidence", "box"),
                "properties" to mapOf(
                    "brand" to str("Manufacturer, or empty"),
                    "casting_name" to str("Casting/model name, or empty"),
                    "series" to str("Series or line, or empty"),
                    "year" to str("Release year, or empty"),
                    "colour" to str("Main colour and deco"),
                    "notes" to str("Short distinguishing details"),
                    "confidence" to mapOf(
                        "type" to "string",
                        "enum" to listOf("high", "medium", "low", "unidentified"),
                    ),
                    "box" to box,
                ),
            )
            mapOf(
                "type" to "object",
                "additionalProperties" to false,
                "required" to listOf("cars"),
                "properties" to mapOf("cars" to mapOf("type" to "array", "items" to car)),
            )
        }

        private val mapper = ObjectMapper()

        /** Parses the model's structured JSON reply. Visible for tests. */
        fun parseCars(json: String, identifiedBy: String): List<CarGuess> {
            val root: JsonNode = mapper.readTree(json)
            val cars = root.get("cars") ?: throw ScanException("Reply has no \"cars\" list")
            return cars.map { c ->
                fun s(name: String) = c.get(name)?.asText()?.trim().orEmpty()
                val b = c.get("box")
                val box = if (b != null && b.isObject) Box(
                    b.path("x_min").asInt(0), b.path("y_min").asInt(0),
                    b.path("x_max").asInt(1000), b.path("y_max").asInt(1000),
                ).normalized() else null
                CarGuess(
                    brand = s("brand"),
                    castingName = s("casting_name"),
                    series = s("series"),
                    year = s("year"),
                    colour = s("colour"),
                    notes = s("notes"),
                    confidence = Confidence.parse(s("confidence")),
                    box = box,
                    identifiedBy = identifiedBy,
                )
            }
        }
    }

    private class Reply(val cars: List<CarGuess>?, val costUsd: Double, val problem: String?)

    suspend fun identify(
        photoJpeg: ByteArray,
        crops: CropProvider,
        onProgress: (String) -> Unit = {},
    ): ScanResult = coroutineScope {
        val log = mutableListOf<String>()
        var cost = 0.0

        onProgress("Identifying cars with ${displayName(PRIMARY_MODEL)}…")
        val first = call(PRIMARY_MODEL, BetaOutputConfig.Effort.MEDIUM, photoJpeg, FULL_PHOTO_PROMPT)
        cost += first.costUsd
        var cars: List<CarGuess> = first.cars.orEmpty()
        log += "${displayName(PRIMARY_MODEL)}: ${first.problem ?: "${cars.size} car(s)"}"

        if (!useOpusFallback) {
            if (first.cars == null) throw ScanException(first.problem ?: "No answer")
            return@coroutineScope ScanResult(cars, cost, log)
        }

        // Sonnet found nothing usable: let Opus look at the whole photo.
        if (cars.isEmpty()) {
            onProgress("No cars found yet. Asking ${displayName(FALLBACK_MODEL)} to look at the whole photo…")
            val again = call(FALLBACK_MODEL, BetaOutputConfig.Effort.HIGH, photoJpeg, FULL_PHOTO_PROMPT)
            cost += again.costUsd
            log += "${displayName(FALLBACK_MODEL)} (whole photo): ${again.problem ?: "${again.cars.orEmpty().size} car(s)"}"
            if (again.cars == null && first.cars == null) {
                throw ScanException(again.problem ?: first.problem ?: "No answer")
            }
            return@coroutineScope ScanResult(again.cars.orEmpty(), cost, log)
        }

        // Re-check each unsure car on its own crop, in parallel.
        val unsure = cars.withIndex().filter { it.value.confidence.needsSecondOpinion }
        if (unsure.isNotEmpty()) {
            onProgress("Double-checking ${unsure.size} unsure car(s) with ${displayName(FALLBACK_MODEL)}…")
            val results = unsure.map { (i, car) ->
                async {
                    val jpeg = if (car.box != null) crops.cropJpeg(car.box) else photoJpeg
                    val prompt = if (car.box != null) cropPrompt(car) else FULL_PHOTO_PROMPT
                    i to call(FALLBACK_MODEL, BetaOutputConfig.Effort.HIGH, jpeg, prompt)
                }
            }.awaitAll()
            val updated = cars.toMutableList()
            for ((i, reply) in results) {
                cost += reply.costUsd
                val better = reply.cars?.firstOrNull()
                val old = cars[i]
                if (better != null && better.confidence.ordinal <= old.confidence.ordinal) {
                    // Keep Sonnet's box: it is relative to the full photo, Opus's is relative to the crop.
                    updated[i] = better.copy(box = old.box)
                    log += "Car ${i + 1}: ${displayName(FALLBACK_MODEL)} says ${better.castingName.ifEmpty { "?" }} (${better.confidence.name.lowercase()})"
                } else {
                    log += "Car ${i + 1}: ${displayName(FALLBACK_MODEL)} ${reply.problem ?: "was no more certain"}"
                }
            }
            cars = updated
        }
        ScanResult(cars, cost, log)
    }

    private suspend fun call(model: String, effort: BetaOutputConfig.Effort, jpeg: ByteArray, prompt: String): Reply =
        withContext(Dispatchers.IO) {
            val params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(16000L)
                .system(SYSTEM_PROMPT)
                // Server-side fallback if a safety classifier declines the request.
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .fallbacksDefault()
                .outputConfig(
                    BetaOutputConfig.builder()
                        .effort(effort)
                        .format(
                            BetaJsonOutputFormat.builder()
                                .schema(
                                    BetaJsonOutputFormat.Schema.builder()
                                        .putAllAdditionalProperties(SCHEMA.mapValues { JsonValue.from(it.value) })
                                        .build()
                                )
                                .build()
                        )
                        .build()
                )
                .addUserMessageOfContentBlockParams(
                    listOf(
                        BetaContentBlockParam.ofImage(
                            BetaBase64ImageSource.builder()
                                .data(Base64.getEncoder().encodeToString(jpeg))
                                .mediaType(BetaBase64ImageSource.MediaType.IMAGE_JPEG)
                                .build()
                        ),
                        BetaContentBlockParam.ofText(prompt),
                    )
                )
                .build()
            val msg = try {
                client.beta().messages().create(params)
            } catch (e: Exception) {
                throw ScanException("${displayName(model)} request failed: ${e.message}", e)
            }
            toReply(msg, model)
        }

    private fun toReply(msg: BetaMessage, requestedModel: String): Reply {
        val usedModel = msg.model().asString().ifEmpty { requestedModel }
        val (inPrice, outPrice) = PRICES[usedModel] ?: PRICES[requestedModel] ?: (4.0 to 20.0)
        val usage = msg.usage()
        val cost = (usage.inputTokens() * inPrice + usage.outputTokens() * outPrice) / 1_000_000.0

        val stop = msg.stopReason().orElse(null)
        if (stop == BetaStopReason.REFUSAL) {
            val why = msg.stopDetails().flatMap { it.explanation() }.orElse("declined")
            return Reply(null, cost, "declined the request ($why)")
        }
        if (stop == BetaStopReason.MAX_TOKENS) return Reply(null, cost, "ran out of output tokens")

        // With a server-side fallback, the answer is the text after the last fallback block.
        val blocks = msg.content()
        val start = blocks.indexOfLast { it.fallback().isPresent } + 1
        val text = blocks.drop(start).mapNotNull { b -> b.text().map { it.text() }.orElse(null) }.joinToString("")
        if (text.isBlank()) return Reply(null, cost, "returned no text")
        return try {
            Reply(parseCars(text, displayName(usedModel)), cost, null)
        } catch (e: Exception) {
            Reply(null, cost, "gave an unreadable answer (${e.message})")
        }
    }
}
