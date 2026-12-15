package net.bontal.typesafesdk

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BoxTest {
    private val edges = """{"top":0.0,"bottom":1.0,"left":0.25,"right":0.75}"""
    private val imageHeader = "TypeSafe-Danger-Zone-Images"

    private suspend fun ask(
        fields: String,
        mixed: Boolean = false,
    ): HttpResponseFor<SystemOneResult> {
        val question = BoxQuestion { instructions("Locate the mug") }
        assertEquals(question, question.toBuilder().build())
        val request = SystemOneRequest {
            model("jev-1.14.0")
            state("photo-id")
            putAdditionalBodyProperty("assets", buildJsonObject {
                put("photo-id", buildJsonObject {
                    put("type", "image")
                    put("format", "jpg")
                    put("data_base64", "/9j/2Q==")
                })
            })
            putQuestion("mug", question)
            if (mixed) putQuestion("visible", NoulQuestion { instructions("Is the mug visible?") })
        }
        val extra = if (mixed) ""","visible":{"type":"noul","noul":0.96}""" else ""
        val response = """{"model":"jev-1.14.0","answers":{"mug":{"type":"box",$fields}$extra},""" +
            """"usage":{"input_tokens":290,"output_tokens":21}}"""
        val engine = MockEngine { respond(response) }
        val result = TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
        }.use {
            val options = RequestOptions { images(true) }
            it.withRawResponse().systemOne(request, options)
        }
        val sent = engine.requestHistory.single()
        assertEquals("true", sent.headers[imageHeader])
        val json = Json.parseToJsonElement(sent.body.toByteArray().decodeToString()).jsonObject
        assertEquals(
            Json.parseToJsonElement("""{"type":"box","instructions":"Locate the mug"}"""),
            json.getValue("questions").jsonObject["mug"],
        )
        assertEquals(response, result.body)
        return result
    }

    @Test
    fun boxRequiresAnImageAndAnExplicitOptInBeforeSending() = runTest {
        val engine = MockEngine { error("Invalid Box requests must not be sent") }
        val request = SystemOneRequest {
            state("no image")
            putQuestion("q", BoxQuestion { instructions("Locate a mug") })
        }
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
        }.use { client ->
            val withImage = request.toBuilder().putAdditionalBodyProperty("assets", buildJsonObject {
                put("photo", buildJsonObject {
                    put("format", "jpg")
                    put("data_base64", "/9j/2Q==")
                })
            }).state("photo").build()
            val missingHeader = assertFailsWith<IllegalArgumentException> { client.systemOne(withImage) }
            assertTrue(imageHeader in missingHeader.message.orEmpty())
            val options = RequestOptions { putHeader(imageHeader.lowercase(), "true") }
            val missingImage = assertFailsWith<IllegalArgumentException> { client.systemOne(request, options) }
            assertTrue("asset" in missingImage.message.orEmpty())
        }
        assertTrue(engine.requestHistory.isEmpty())
    }

    @Test
    fun readsMixedAnswersAndPreservesMissingConfidence() = runTest {
        val result = ask(""""box":$edges,"confidence":null""", mixed = true).value
        val answer = result.boxes.getValue("mug")
        assertSame(answer, result.answers["mug"])
        assertEquals(setOf("mug", "visible"), result.answers.keys)
        assertEquals(0.96, result.nouls.getValue("visible").noul)
        assertNull(answer.confidence)
        assertEquals(0.0, answer.box.top)
        assertEquals(1.0, answer.box.bottom)
        assertEquals(0.25, answer.box.left)
        assertEquals(0.75, answer.box.right)
        assertEquals(answer.box, answer.box.toBuilder().build())
        assertEquals(answer, answer.toBuilder().build())
        assertEquals(result.boxes, result.toBuilder().build().boxes)
    }

    @Test
    fun boxOnlyAnswersRemainTypedEvenAtZeroConfidence() = runTest {
        val result = ask(""""box":$edges,"confidence":0""").value
        val answer = result.boxes.getValue("mug")
        assertEquals(0.0, answer.confidence)
        assertEquals(answer, answer.toBuilder().build())
        assertNull(answer.toBuilder().noConfidence().build().confidence)
        assertFalse(result.answers.isEmpty())
        assertTrue(result.nouls.isEmpty())
    }

    @Test
    fun independentEdgesAndOmittedConfidencePreserveOtherAnswers() = runTest {
        for ((top, bottom, left, right) in listOf(
            listOf(0.0, 0.0, 0.3, 0.3),
            listOf(0.9, 0.1, 0.8, 0.2),
            listOf(-0.01, 1.05, -1.0, 2.0),
        )) {
            val box = """{"top":$top,"bottom":$bottom,"left":$left,"right":$right}"""
            val result = ask(""""box":$box""", mixed = true).value
            val answer = result.boxes.getValue("mug")
            assertEquals(BoxCoordinates.builder().top(top).bottom(bottom).left(left).right(right).build(), answer.box)
            assertNull(answer.confidence)
            assertEquals(0.96, result.nouls.getValue("visible").noul)
        }
    }

    @Test
    fun confidenceOutsideTheDocumentedRangePreservesOtherAnswers() = runTest {
        for (confidence in listOf(1.000001, -0.25, 3.0)) {
            val result = ask(""""box":$edges,"confidence":$confidence""", mixed = true).value
            assertEquals(confidence, result.boxes.getValue("mug").confidence)
            assertEquals(0.96, result.nouls.getValue("visible").noul)
        }
    }

    @Test
    fun malformedAnswersIdentifyTheExactField() = runTest {
        val invalid = listOf(
            """"confidence":0.5""" to "box",
            """"box":$edges,"confidence":"bad"""" to "confidence",
            """"box":$edges,"confidence":1e400""" to "confidence",
            """"box":{},"confidence":null""" to "box.top",
            """"box":${edges.replace("1.0", "null")},"confidence":null""" to "box.bottom",
            """"box":${edges.replace("0.25", "1e400")},"confidence":null""" to "box.left",
            """"box":${edges.replace("0.75", "true")},"confidence":null""" to "box.right",
        )
        for ((fields, path) in invalid) {
            val error = assertFailsWith<ApiResponseValidationException> { ask(fields) }
            assertEquals("answers.mug.$path", error.fieldPath)
        }
    }

    @Test
    fun buildersCheckCoordinatesAndConfidence() {
        val coordinates = BoxCoordinates.builder().top(0.2).bottom(0.8).left(0.1).right(0.5).build()
        assertEquals(0.1, coordinates.toBuilder().right(0.1).build().right)
        assertFailsWith<IllegalArgumentException> { coordinates.toBuilder().top(Double.NaN).build() }
        assertEquals(-0.1, BoxAnswer.builder().box(coordinates).confidence(-0.1).build().confidence)
        assertFailsWith<IllegalArgumentException> {
            BoxAnswer.builder().box(coordinates).confidence(Double.POSITIVE_INFINITY).build()
        }
    }
}
