package net.bontal.typesafesdk

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.bontal.typesafesdk.internal.toJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class RequestNumbersTest {
    @Test
    fun structuredContentStaysValidAcrossAllRequestPaths() = runTest {
        val content = buildJsonArray {
            add(JsonPrimitive(Double.NaN))
            add(JsonPrimitive(Float.POSITIVE_INFINITY))
            add(JsonPrimitive(Double.NEGATIVE_INFINITY))
            add(Json.parseToJsonElement("1e400"))
            add(JsonPrimitive(Long.MAX_VALUE))
            add(JsonPrimitive(1.25))
            add(JsonPrimitive("Infinity"))
            add(JsonPrimitive("NaN inside a sentence"))
            add(JsonPrimitive(true))
            add(JsonNull)
        }
        val expected = Json.parseToJsonElement(
            """["NaN","Infinity","-Infinity","1e400",9223372036854775807,1.25,
                "Infinity","NaN inside a sentence",true,null]""",
        )
        val request = SystemOneRequest {
            state(Entry(buildJsonObject { put("values", content) }))
            putQuestion("n", NoulQuestion { instructions(Entry(content)) })
            putQuestion("c", ChoiceQuestion { putCriterion("label", Entry(content)) })
            putQuestion("s", ScoreQuestion { addCriterion(Entry(content)) })
            putQuestion("r", RawQuestion(buildJsonObject {
                put("type", "future")
                put("details", content)
            }))
            putAdditionalBodyProperty("extra", content)
        }
        lateinit var sent: String
        val engine = MockEngine {
            sent = it.body.toByteArray().decodeToString()
            respond(
                """{"model":"m","answers":{"n":{"type":"noul","noul":1}},""" +
                    """"usage":{"input_tokens":1,"output_tokens":1}}""",
            )
        }
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
        }.use { it.systemOne(request) }
        val json = Json.parseToJsonElement(sent).jsonObject
        val questions = json.getValue("questions").jsonObject
        assertEquals(expected, json.getValue("state").jsonObject["values"])
        assertEquals(expected, questions.getValue("n").jsonObject["instructions"])
        assertEquals(expected, questions.getValue("c").jsonObject.getValue("criteria").jsonObject["label"])
        assertEquals(expected, questions.getValue("s").jsonObject.getValue("criteria").jsonArray.single())
        assertEquals(expected, questions.getValue("r").jsonObject["details"])
        assertEquals(expected, json["extra"])
        assertEquals(JsonPrimitive(Double.NaN), content.first())
    }

    @Test
    fun nestingBudgetCountsOnlyTheContentContainers() {
        fun nested(levels: Int): Entry {
            var content: JsonElement = JsonPrimitive("leaf")
            repeat(levels) { content = JsonArray(listOf(content)) }
            return Entry(content.jsonArray)
        }

        fun request(stateDepth: Int, instructionDepth: Int, criterionDepth: Int) = SystemOneRequest {
            state(nested(stateDepth))
            putQuestion("q", ChoiceQuestion {
                instructions(nested(instructionDepth))
                putCriterion("x", nested(criterionDepth))
            })
        }
        request(64, 64, 63).toJson("m")
        assertFailsWith<IllegalArgumentException> { request(65, 1, 1).toJson("m") }
        assertFailsWith<IllegalArgumentException> { request(1, 65, 1).toJson("m") }
        assertFailsWith<IllegalArgumentException> { request(1, 1, 64).toJson("m") }
        val deep = Json.parseToJsonElement("[".repeat(70) + "1" + "]".repeat(70))
        val raw = buildJsonObject {
            put("type", "future")
            put("extension", deep)
        }
        val replaced = request(65, 65, 64).toBuilder()
            .putAdditionalBodyProperty("state", JsonPrimitive("short"))
            .putAdditionalBodyProperty("questions", buildJsonObject { put("raw", raw) })
            .putAdditionalBodyProperty("extension", deep)
            .build().toJson("m")
        assertEquals(JsonPrimitive("short"), replaced["state"])
        assertSame(raw, replaced.getValue("questions").jsonObject["raw"])
        assertSame(deep, replaced["extension"])

        val question = request(1, 1, 1).toBuilder().putQuestion("raw", RawQuestion(raw))
        question.build().toJson("m")
        for (key in listOf("instructions", "criteria")) {
            val tooDeep = buildJsonObject {
                put("type", "future")
                put(key, deep)
            }
            val override = buildJsonObject { put("q", tooDeep) }
            assertFailsWith<IllegalArgumentException> {
                question.build().toBuilder().putAdditionalBodyProperty("questions", override).build().toJson("m")
            }
            assertFailsWith<IllegalArgumentException> {
                question.build().toBuilder().putQuestion("q", RawQuestion(tooDeep)).build().toJson("m")
            }
        }
    }
}
