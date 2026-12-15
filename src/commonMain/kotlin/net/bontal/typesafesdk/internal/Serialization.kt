package net.bontal.typesafesdk.internal

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import net.bontal.typesafesdk.Answer
import net.bontal.typesafesdk.BoxAnswer
import net.bontal.typesafesdk.BoxCoordinates
import net.bontal.typesafesdk.BoxQuestion
import net.bontal.typesafesdk.ChoiceAnswer
import net.bontal.typesafesdk.ChoiceQuestion
import net.bontal.typesafesdk.Entry
import net.bontal.typesafesdk.ModelCard
import net.bontal.typesafesdk.NoulAnswer
import net.bontal.typesafesdk.NoulQuestion
import net.bontal.typesafesdk.Question
import net.bontal.typesafesdk.RawQuestion
import net.bontal.typesafesdk.ScoreAnswer
import net.bontal.typesafesdk.ScoreQuestion
import net.bontal.typesafesdk.SystemOneRequest
import net.bontal.typesafesdk.SystemOneResult
import net.bontal.typesafesdk.TokenUsage

internal val DefaultJson: Json = Json { ignoreUnknownKeys = true }

private const val MAX_CONTENT_DEPTH = 64

private fun JsonElement.requestContent(remaining: Int = Int.MAX_VALUE): JsonElement {
    if (this is JsonPrimitive) {
        return if (!isString && content.toDoubleOrNull()?.isFinite() == false) JsonPrimitive(content) else this
    }
    require(remaining > 0) { "Request content exceeds $MAX_CONTENT_DEPTH nested levels" }
    return when (this) {
        is JsonArray -> {
            var copy: MutableList<JsonElement>? = null
            for (index in indices) {
                val value = this[index]
                val normalized = value.requestContent(remaining - 1)
                if (normalized !== value) {
                    if (copy == null) copy = toMutableList()
                    copy[index] = normalized
                }
            }
            copy?.let(::JsonArray) ?: this
        }
        is JsonObject -> mapContent { _, value -> value.requestContent(remaining - 1) }
        else -> this
    }
}

private inline fun JsonObject.mapContent(transform: (String, JsonElement) -> JsonElement): JsonObject {
    var copy: MutableMap<String, JsonElement>? = null
    for ((key, value) in this) {
        val normalized = transform(key, value)
        if (normalized !== value) {
            if (copy == null) copy = toMutableMap()
            copy[key] = normalized
        }
    }
    return copy?.let(::JsonObject) ?: this
}

private fun JsonElement.questionContent(): JsonElement {
    if (this !is JsonObject) return requestContent()
    return mapContent { key, value ->
        when (key) {
            "instructions", "criteria" -> value.requestContent(MAX_CONTENT_DEPTH)
            else -> value.requestContent()
        }
    }
}

internal fun SystemOneRequest.toJson(
    defaultModel: String,
    maxBytes: Long? = null,
    inlineImages: Boolean = true,
): JsonObject = buildJsonObject {
    put("state", state.toJson())
    put("model", model ?: defaultModel)
    put("questions", buildJsonObject {
        for ((name, question) in questions) put(name, question.toJson())
    })
    for ((name, value) in additionalBodyProperties) put(name, value)
}.mapContent { key, value ->
    when {
        key == "state" -> value.requestContent(MAX_CONTENT_DEPTH)
        key == "questions" && value is JsonObject -> value.mapContent { _, question -> question.questionContent() }
        else -> value.requestContent()
    }
}.let { body ->
    if (images.isEmpty()) return@let body
    require(unusedImageReferences(body.getValue("state"), body["questions"], images.keys).isEmpty()) {
        "Every image must be referenced in state, instructions, or criteria"
    }
    if (inlineImages) JsonObject(body + ("assets" to images.toAssets(maxBytes))) else body
}

internal fun Question.toJson(): JsonObject = when (this) {
    is NoulQuestion -> buildJsonObject {
        put("type", "noul")
        instructions?.let { put("instructions", it.toJson()) }
        criteria?.let { criteria ->
            put(
                "criteria",
                buildJsonObject {
                    criteria.yes?.let { put("true", it.toJson()) }
                    criteria.no?.let { put("false", it.toJson()) }
                },
            )
        }
    }

    is ChoiceQuestion -> buildJsonObject {
        put("type", "choice")
        instructions?.let { put("instructions", it.toJson()) }
        put(
            "criteria",
            buildJsonObject {
                for ((label, description) in criteria) {
                    put(label, description?.toJson() ?: JsonNull)
                }
            },
        )
    }

    is ScoreQuestion -> buildJsonObject {
        put("type", "score")
        instructions?.let { put("instructions", it.toJson()) }
        put(
            "criteria",
            buildJsonArray {
                for (level in criteria) {
                    add(level.toJson())
                }
            },
        )
    }

    is BoxQuestion -> buildJsonObject {
        put("type", "box")
        instructions?.let { put("instructions", it.toJson()) }
    }

    is RawQuestion -> json
}

internal fun Entry.toJson(): JsonElement = when (this) {
    is Entry.Text -> JsonPrimitive(value)
    is Entry.Object -> value
    is Entry.Array -> value
}

internal fun JsonElement.toEntryOrNull(): Entry? = when (this) {
    is JsonPrimitive -> if (isString) Entry.Text(content) else null
    is JsonObject -> Entry.Object(this)
    is JsonArray -> Entry.Array(this)
}

internal class ResponseFieldException(val fieldPath: String, message: String) : RuntimeException(message)

private fun child(path: String, key: String): String = if (path.isEmpty()) key else "$path.$key"

private fun JsonElement.obj(path: String): JsonObject =
    this as? JsonObject ?: throw ResponseFieldException(path.ifEmpty { "<root>" }, "expected an object")

private fun JsonObject.field(path: String, key: String): JsonElement =
    this[key]?.takeUnless { it is JsonNull } ?: throw ResponseFieldException(child(path, key), "missing required field")

private fun JsonElement.string(path: String): String =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw ResponseFieldException(path, "expected a string")

private fun JsonElement.number(path: String): Double =
    (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        ?: throw ResponseFieldException(path, "expected a number")

private fun JsonElement.integer(path: String): Long = (this as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
    ?: throw ResponseFieldException(path, "expected an integer")

private fun JsonElement.entry(path: String): Entry =
    toEntryOrNull() ?: throw ResponseFieldException(path, "expected a string, object, or array")

private fun JsonElement.numbers(path: String): Map<String, Double> = obj(path).mapValues { (key, value) ->
    value.number(child(path, key))
}

internal fun JsonElement.toSystemOneResult(
    requestId: String?,
    onUnknownAnswer: (name: String, type: String) -> Unit,
): SystemOneResult {
    val root = obj("")
    val builder = SystemOneResult.builder()
        .model(root.field("", "model").string("model"))
        .usage(root.field("", "usage").toTokenUsage("usage"))
        .requestId(requestId)
    for ((name, element) in root.field("", "answers").obj("answers")) {
        val path = child("answers", name)
        val type = element.obj(path).field(path, "type").string(child(path, "type"))
        val answer = element.toAnswer(path, type)
        if (answer == null) onUnknownAnswer(name, type) else builder.putAnswer(name, answer)
    }
    return builder.build()
}

private fun JsonElement.toTokenUsage(path: String): TokenUsage {
    val usage = obj(path)
    fun count(key: String): Long? = usage[key]?.takeUnless { it is JsonNull }?.integer(child(path, key))
    val builder = TokenUsage.builder()
    count("input_tokens")?.let(builder::inputTokens) ?: builder.noInputTokens()
    count("output_tokens")?.let(builder::outputTokens) ?: builder.noOutputTokens()
    return builder.build()
}

private fun JsonElement.toAnswer(path: String, type: String): Answer? {
    val answer = obj(path)
    fun required(key: String): JsonElement = answer.field(path, key)
    return when (type) {
        "noul" -> NoulAnswer.builder()
            .noul(required("noul").number(child(path, "noul")))
            .build()

        "box" -> answer.toBoxAnswer(path)

        "choice" -> ChoiceAnswer.builder()
            .choice(required("choice").string(child(path, "choice")))
            .confidence(required("confidence").number(child(path, "confidence")))
            .probabilities(required("probabilities").numbers(child(path, "probabilities")))
            .build()

        "score" -> ScoreAnswer.builder()
            .score(required("score").number(child(path, "score")))
            .confidence(required("confidence").number(child(path, "confidence")))
            .legend(
                required("legend").obj(child(path, "legend"))
                    .mapValues { (level, value) -> value.entry(child(child(path, "legend"), level)) },
            )
            .probabilities(required("probabilities").numbers(child(path, "probabilities")))
            .build()

        else -> null
    }
}

private fun JsonElement.finite(path: String): Double = number(path).also {
    if (!it.isFinite()) throw ResponseFieldException(path, "expected a finite number")
}

private fun JsonObject.toBoxAnswer(path: String): BoxAnswer {
    val boxPath = child(path, "box")
    val box = field(path, "box").obj(boxPath)
    fun edge(key: String): Double = box.field(boxPath, key).finite(child(boxPath, key))
    val coordinates = BoxCoordinates.builder()
        .top(edge("top"))
        .bottom(edge("bottom"))
        .left(edge("left"))
        .right(edge("right"))
        .build()
    val builder = BoxAnswer.builder().box(coordinates)
    this["confidence"]?.takeUnless { it is JsonNull }?.let {
        builder.confidence(it.finite(child(path, "confidence")))
    }
    return builder.build()
}

internal fun JsonElement.toModelCards(): List<ModelCard> {
    val models =
        obj("").field("", "models") as? JsonArray ?: throw ResponseFieldException("models", "expected an array")
    return models.mapIndexed { index, element ->
        val path = "models.$index"
        val card = element.obj(path)
        ModelCard.builder()
            .name(card.field(path, "name").string(child(path, "name")))
            .description(card.field(path, "description").string(child(path, "description")))
            .releaseDate(card.field(path, "release_date").string(child(path, "release_date")))
            .build()
    }
}

internal fun errorDetail(body: String): String? {
    val rawText = body.trim().take(MAX_DETAIL_LENGTH).ifEmpty { null }
    val json = runCatching { DefaultJson.parseToJsonElement(body) }.getOrNull() ?: return rawText
    val root = json as? JsonObject ?: return (json as? JsonPrimitive)?.textOrNull() ?: rawText
    val error = root["error"]
    val detail = (error as? JsonPrimitive)?.takeIf { it.isString }?.textOrNull()
        ?: (error as? JsonObject)?.message()
        ?: root.message()
        ?: when (val detail = root["detail"]) {
            is JsonArray -> validationDetail(detail)
            is JsonObject -> detail.message()
            is JsonPrimitive -> detail.textOrNull()
            null -> null
        }
    return detail?.let(::issuesDetail) ?: detail
}

private fun JsonObject.message(): String? = (this["message"] as? JsonPrimitive)?.textOrNull()

private fun JsonPrimitive.textOrNull(): String? = if (this is JsonNull) null else content.ifBlank { null }

private fun issuesDetail(message: String): String? {
    val issues = runCatching { DefaultJson.parseToJsonElement(message) }.getOrNull() as? JsonArray ?: return null
    return issues.mapNotNull { issue ->
        val item = issue as? JsonObject ?: return@mapNotNull null
        val text = item.message() ?: return@mapNotNull null
        val path = (item["path"] as? JsonArray)?.joinToString(".") { (it as? JsonPrimitive)?.content.orEmpty() }
        if (path.isNullOrEmpty()) text else "$path: $text"
    }.joinToString("; ").ifEmpty { null }
}

private fun validationDetail(errors: JsonArray): String? = errors.mapNotNull { error ->
    val item = error as? JsonObject ?: return@mapNotNull null
    val message = (item["msg"] as? JsonPrimitive)?.content ?: return@mapNotNull null
    val location = (item["loc"] as? JsonArray)?.map { (it as? JsonPrimitive)?.content.orEmpty() }
    val field = location?.drop(if (location.firstOrNull() == "body") 1 else 0)?.joinToString(".")
    if (field.isNullOrEmpty()) message else "$field: $message"
}.joinToString("; ").ifEmpty { null }

private const val MAX_DETAIL_LENGTH = 500
