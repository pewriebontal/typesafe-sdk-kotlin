package net.bontal.typesafesdk

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.bontal.typesafesdk.internal.ImagePart
import net.bontal.typesafesdk.internal.maxRequestBytes
import net.bontal.typesafesdk.internal.multipartBody
import net.bontal.typesafesdk.internal.toRequestBody
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class MultipartImagesTest {
    private val first = byteArrayOf(-1, -40, -1, 0, 1, 10, 13, 127, -1, -39)
    private val second = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 2, 1)
    private val response = """{"model":"m","answers":{"q":{"type":"noul","noul":1}},""" +
        """"usage":{"input_tokens":1,"output_tokens":1}}"""

    private val upload = RequestOptions {
        images(true)
        imageTransport(ImageTransport.MULTIPART)
    }

    private fun image(data: ByteArray, format: String) = buildJsonObject {
        put("type", "image")
        put("format", format)
        put("data_base64", Base64.encode(data))
    }

    private fun request(assets: JsonObject? = null) = SystemOneRequest {
        state("Compare red-photo with blue-photo and red-photo again")
        putQuestion("q", NoulQuestion { instructions("Are they similar?") })
        if (assets != null) putAdditionalBodyProperty("assets", assets)
    }

    @Test
    fun binaryPartsAreBuiltOnceAndCanBeReadAgain() = runTest {
        val body = buildJsonObject { put("state", "red-photo and blue-photo") }
        val files = mapOf("red-photo" to ImagePart("jpeg", first), "blue-photo" to ImagePart("png", second))
        val reads = mutableListOf<String>()
        val payload = body.multipartBody(files.keys, null) { name ->
            reads.add(name)
            files.getValue(name)
        }
        val bytes = payload.toByteArray()
        assertContentEquals(bytes, payload.toByteArray())
        assertEquals(files.keys.toList(), reads)
        assertTrue(bytes.containsBytes(first))
        assertTrue(bytes.containsBytes(second))
        assertFalse("data_base64" in bytes.decodeToString())
    }

    @Test
    fun requestGoesFirstAndEachImageIsUploadedOncePerAttempt() = runTest {
        val bodies = mutableListOf<ByteArray>()
        val engine = MockEngine {
            bodies.add(it.body.toByteArray())
            if (bodies.size == 1) respond("", HttpStatusCode.TooManyRequests) else respond(response)
        }
        val query = request(buildJsonObject {
            put("red-photo", image(first, "jpg"))
            put("blue-photo", image(second, "png"))
        })
        val logs = mutableListOf<String>()
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
            retry(RetryStrategy { baseDelay(1.milliseconds) })
            logLevel(LogLevel.DEBUG)
            logger { _, text -> logs.add(text) }
        }.use { client ->
            val result = client.systemOne(query, upload)
            assertEquals(1.0, result.nouls.getValue("q").noul)
            client.systemOne(request())
        }
        assertEquals(3, bodies.size)
        assertContentEquals(bodies[0], bodies[1])
        val sent = engine.requestHistory.first()
        val content = checkNotNull(sent.body.contentType)
        assertTrue(content.match(ContentType.MultiPart.FormData))
        assertEquals(bodies[0].size.toLong(), sent.body.contentLength)
        assertEquals("true", sent.headers["TypeSafe-Danger-Zone-Images"])
        val delimiter = "--" + checkNotNull(content.parameter("boundary"))
        val parts = bodies[0].decodeToString().split(delimiter)
        assertEquals(5, parts.size)
        assertTrue(parts[1].contains("name=request") || parts[1].contains("name=\"request\""))
        assertTrue(parts[1].contains("Content-Type: application/json", ignoreCase = true))
        val json = Json.parseToJsonElement(parts[1].substringAfter("\r\n\r\n").trim()).jsonObject
        val assets = json.getValue("assets").jsonObject
        for ((index, key) in listOf("red-photo", "blue-photo").withIndex()) {
            val entry = assets.getValue(key).jsonObject
            assertEquals(setOf("type", "part"), entry.keys)
            assertEquals(JsonPrimitive("image-$index"), entry["part"])
            assertTrue(parts[index + 2].contains("image-$index"))
        }
        assertTrue(parts[2].contains("image/jpeg"))
        assertTrue(parts[3].contains("image/png"))
        assertTrue(bodies[0].containsBytes(first))
        assertTrue(bodies[0].containsBytes(second))
        assertFalse(parts[1].contains("data_base64"))
        assertTrue(logs.none { Base64.encode(first) in it })
        assertTrue(bodies.last().decodeToString().startsWith("{"))
    }

    @Test
    fun typedImagesGoToFilePartsWithBoxAndNoulQuestions() = runTest {
        val query = SystemOneRequest {
            val ref = image(Image.fromBytes(first))
            state("Check $ref against ${image(Image.fromBytes(second))}")
            putQuestion("where", BoxQuestion { instructions("Locate the mug in $ref") })
            putQuestion("present", NoulQuestion { instructions("Is there a mug?") })
        }
        val engine = MockEngine {
            respond(
                """{"model":"m","answers":{"where":{"type":"box","box":{"left":0,"right":0,"top":1,"bottom":0}},""" +
                    """"present":{"type":"noul","noul":0.1}},"usage":{}}""",
            )
        }
        val options = RequestOptions { images(true).longContext(true) }
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
            baseUrl(TypeSafeConfig.DEFAULT_BASE_URL)
            compression(RequestCompression.NONE)
        }.use { client ->
            val answer = client.systemOne(query, options)
            assertEquals(0.1, answer.nouls.getValue("present").noul)
            assertNull(answer.boxes.getValue("where").confidence)
            assertNull(answer.usage.inputTokensOrNull)
            client.systemOne(query, options.toBuilder().imageTransport(ImageTransport.JSON).build())
            client.withOptions { it.baseUrl("https://gateway.invalid") }.use { gateway ->
                gateway.systemOne(query, options)
                gateway.systemOne(query, options.toBuilder().imageTransport(ImageTransport.MULTIPART).build())
            }
        }
        val (call, inline, gatewayDefault, gatewayUpload) = engine.requestHistory
        assertEquals("true", call.headers["TypeSafe-Danger-Zone-Long-Context"])
        for (sent in engine.requestHistory) assertEquals("true", sent.headers["TypeSafe-Danger-Zone-Images"])
        for (sent in listOf(call, gatewayUpload)) {
            assertTrue(checkNotNull(sent.body.contentType).match(ContentType.MultiPart.FormData))
            val bytes = sent.body.toByteArray()
            assertTrue(bytes.containsBytes(first))
            assertTrue(bytes.containsBytes(second))
            assertFalse("data_base64" in bytes.decodeToString())
        }
        for (sent in listOf(inline, gatewayDefault)) {
            assertTrue(checkNotNull(sent.body.contentType).match(ContentType.Application.Json))
            val json = Json.parseToJsonElement(sent.body.toByteArray().decodeToString()).jsonObject
            assertEquals(2, json.getValue("assets").jsonObject.size)
        }
    }

    @Test
    fun reusableOptionsOnlyChangeRequestsWithImages() = runTest {
        val options = upload.toBuilder().putHeader("content-type", "application/json").build()
        val reordered = RequestOptions {
            putHeader("content-type", "application/json")
            imageTransport(ImageTransport.MULTIPART)
            images(true)
        }
        assertEquals(options, reordered)
        assertEquals(options, options.toBuilder().build())
        assertTrue(upload.headers.isEmpty())
        assertEquals(ImageTransport.AUTO, RequestOptions.NONE.imageTransport)
        assertNull(RequestOptions { imageTransport(ImageTransport.MULTIPART) }.images)
        val inline = options.toBuilder().imageTransport(ImageTransport.JSON).build()
        assertNotEquals(options, inline)
        assertEquals(inline, inline.toBuilder().build())
        val query = request(buildJsonObject {
            put("red-photo", buildJsonObject {
                put("format", "jpg")
                put("data_base64", Base64.encode(first).chunked(4).joinToString("\r\n"))
            })
        })
        val engine = MockEngine {
            if (it.url.encodedPath.endsWith("/models")) respond("""{"models":[]}""") else respond(response)
        }
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
        }.use { client ->
            client.models(options)
            client.systemOne(request(), options)
            client.systemOne(request(JsonObject(emptyMap())), options)
            client.systemOne(query, options)
            client.systemOne(query, reordered)
            client.systemOne(query, inline)
        }
        val sent = engine.requestHistory
        assertNull(sent[0].headers[HttpHeaders.ContentType])
        for (call in sent.take(3)) assertNull(call.headers["TypeSafe-Danger-Zone-Images"])
        for (index in listOf(1, 2, 5)) {
            assertTrue(checkNotNull(sent[index].body.contentType).match(ContentType.Application.Json))
        }
        for (call in sent.slice(3..4)) {
            val type = checkNotNull(call.body.contentType)
            assertTrue(type.match(ContentType.MultiPart.FormData))
            assertFalse(type.parameter("boundary").isNullOrEmpty())
        }
        val json = Json.parseToJsonElement(sent[5].body.toByteArray().decodeToString()).jsonObject
        assertEquals(query.additionalBodyProperties["assets"], json["assets"])
        assertTrue(sent[3].body.toByteArray().containsBytes(first))
    }

    @Test
    fun cancelledUploadDoesNotRetryOrAffectTheNextRequest() = runTest {
        val sent = CompletableDeferred<Unit>()
        var attempts = 0
        val engine = MockEngine {
            attempts++
            if (attempts == 1) {
                it.body.toByteArray()
                sent.complete(Unit)
                awaitCancellation()
            }
            respond(response)
        }
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
        }.use { client ->
            val assets = buildJsonObject { put("red-photo", image(first, "jpg")) }
            val call = launch { client.systemOne(request(assets), upload) }
            sent.await()
            call.cancelAndJoin()
            assertTrue(call.isCancelled)
            assertEquals(1, attempts)
            assertEquals(1.0, client.systemOne(request()).nouls.getValue("q").noul)
        }
        assertEquals(2, attempts)
        engine.close()
    }

    @Test
    fun invalidFileInputsFailBeforeSending() = runTest {
        val engine = MockEngine { respond(response) }
        val invalid = listOf(
            buildJsonObject { put("ref", image(first, "gif")) },
            buildJsonObject { put("ref", image(byteArrayOf(), "jpg")) },
            buildJsonObject { put("ref", buildJsonObject { put("part", "request") }) },
        )
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
        }.use { client ->
            for (assets in invalid) {
                assertFailsWith<IllegalArgumentException> {
                    client.systemOne(request(assets), upload)
                }
            }
        }
        assertTrue(engine.requestHistory.isEmpty())
    }

    @Test
    fun rawAssetsStayInJsonUnlessMultipartIsChosen() = runTest {
        val assets = buildJsonObject { put("red-photo", image(first, "jpg")) }
        for (url in listOf(TypeSafeConfig.DEFAULT_BASE_URL, "https://gateway.invalid")) {
            val engine = MockEngine { respond(response) }
            TypeSafeClientAsync {
                apiKey("test-key")
                baseUrl(url)
                engine(engine)
            }.use { client ->
                client.systemOne(request(assets), RequestOptions { images(true) })
                client.systemOne(request(assets), upload)
            }
            val (automatic, chosen) = engine.requestHistory
            assertTrue(checkNotNull(automatic.body.contentType).match(ContentType.Application.Json))
            val json = Json.parseToJsonElement(automatic.body.toByteArray().decodeToString()).jsonObject
            assertEquals(assets, json["assets"])
            assertTrue(checkNotNull(chosen.body.contentType).match(ContentType.MultiPart.FormData))
        }
    }

    @Test
    fun sizeLimitsApplyOnlyToTheTypeSafeEndpoint() {
        val typeSafe = TypeSafeConfig.builder().apiKey("test-key").baseUrl(TypeSafeConfig.DEFAULT_BASE_URL).build()
        val gateway = typeSafe.toBuilder().baseUrl("https://gateway.invalid").build()
        assertEquals(32L * 1024 * 1024, typeSafe.maxRequestBytes)
        assertNull(gateway.maxRequestBytes)
        val body = buildJsonObject {
            put("state", "red-photo")
            put("assets", buildJsonObject { put("red-photo", image(first, "jpg")) })
        }
        val exact = body.toRequestBody(ImageTransport.JSON, null).contentLength!!
        assertEquals(exact, body.toRequestBody(ImageTransport.JSON, exact).contentLength)
        assertFailsWith<IllegalArgumentException> { body.toRequestBody(ImageTransport.JSON, exact - 1) }
        val framed = body.toRequestBody(ImageTransport.MULTIPART, null).contentLength!!
        assertEquals(framed, body.toRequestBody(ImageTransport.MULTIPART, framed).contentLength)
        assertFailsWith<IllegalArgumentException> { body.toRequestBody(ImageTransport.MULTIPART, framed - 1) }
        val large = ImagePart("png", ByteArray(16 * 1024 * 1024 + 1))
        assertFailsWith<IllegalArgumentException> {
            body.multipartBody(setOf("red-photo"), typeSafe.maxRequestBytes) { large }
        }
        assertTrue(body.multipartBody(setOf("red-photo"), null) { large }.contentLength!! > large.bytes.size)
        val rawLarge = buildJsonObject {
            put("state", "red-photo")
            put("assets", buildJsonObject { put("red-photo", image(large.bytes, "png")) })
        }
        val error = assertFailsWith<IllegalArgumentException> {
            rawLarge.toRequestBody(ImageTransport.AUTO, typeSafe.maxRequestBytes)
        }
        assertTrue("16 MiB" in error.message.orEmpty())
        assertTrue(rawLarge.toRequestBody(ImageTransport.AUTO, gateway.maxRequestBytes).contentLength!! > 0)
        assertTrue(typeSafe.toBuilder().baseUrl("https://API.typesafe.ai:443/").build().maxRequestBytes != null)
    }

    private fun ByteArray.containsBytes(value: ByteArray): Boolean =
        (0..size - value.size).any { offset -> value.indices.all { this[offset + it] == value[it] } }
}
