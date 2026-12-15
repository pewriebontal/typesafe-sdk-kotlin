package net.bontal.typesafesdk

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.DefaultRequest
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.test.runTest
import net.bontal.typesafesdk.internal.encodeRequest
import net.bontal.typesafesdk.internal.toJson
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class RequestCompressionTest {
    private val response = """{"model":"m","answers":{"q":{"type":"noul","noul":1}},""" +
        """"usage":{"input_tokens":1,"output_tokens":1}}"""

    private fun query(text: String) = SystemOneRequest {
        state(text)
        putQuestion("q", NoulQuestion { instructions("A greeting?") })
    }

    @Test
    fun thresholdIsMeasuredInUtf8BytesAndGetRequestsAreUnchanged() = runTest {
        val engine = MockEngine {
            respond(if (it.url.encodedPath.endsWith("/models")) """{"models":[]}""" else response)
        }
        val baseline = query("").toJson("m").toString().encodeToByteArray().size
        val short = "a".repeat(1023 - baseline)
        val long = "é" + short.drop(1)
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
            compression(RequestCompression.GZIP)
            defaultModel("m")
        }.use {
            it.systemOne(query(short))
            it.systemOne(query(long))
            it.models()
        }
        val (plain, gzip, get) = engine.requestHistory
        assertEquals(1023, plain.body.toByteArray().size)
        assertNull(plain.headers[HttpHeaders.ContentEncoding])
        assertEquals("gzip", gzip.headers[HttpHeaders.ContentEncoding])
        assertContentEquals(byteArrayOf(31, -117), gzip.body.toByteArray().copyOfRange(0, 2))
        assertTrue(gzip.body.toByteArray().size < 1024)
        assertNull(get.headers[HttpHeaders.ContentEncoding])
    }

    @Test
    fun encodingAlwaysMatchesThePreparedBody() = runTest {
        val engine = MockEngine { respond(response) }
        val options = RequestOptions { putHeader("content-encoding", "zstd") }
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
            compression(RequestCompression.GZIP)
            httpClientConfig { config ->
                config.install(DefaultRequest) { headers.append(HttpHeaders.ContentEncoding, "gzip") }
            }
        }.use { client ->
            client.systemOne(query("short"))
            client.systemOne(query("long".repeat(500)), options)
            client.withOptions { it.compression(RequestCompression.NONE) }.use {
                it.systemOne(query("long".repeat(500)), options)
            }
        }
        val (short, gzip, plain) = engine.requestHistory
        assertNull(short.headers[HttpHeaders.ContentEncoding])
        assertEquals(listOf("gzip"), gzip.headers.getAll(HttpHeaders.ContentEncoding))
        assertContentEquals(byteArrayOf(31, -117), gzip.body.toByteArray().copyOfRange(0, 2))
        assertNull(plain.headers[HttpHeaders.ContentEncoding])
        assertTrue(plain.body.toByteArray().decodeToString().startsWith("{"))
    }

    @Test
    fun rejectedCompressionDoesNotReplayTheRequest() = runTest {
        val request = query("long".repeat(500))
        val statuses = listOf(HttpStatusCode.BadRequest, HttpStatusCode.UnsupportedMediaType).iterator()
        val engine = MockEngine { respond("", statuses.next()) }
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
            compression(RequestCompression.GZIP)
        }.use { client ->
            assertFailsWith<BadRequestException> { client.systemOne(request) }
            val failure = assertFailsWith<UnexpectedStatusCodeException> { client.systemOne(request) }
            assertTrue(failure is UnsupportedMediaTypeException)
            assertEquals(415, failure.statusCode)
        }
        assertEquals(2, engine.requestHistory.size)
        assertTrue(engine.requestHistory.all { it.headers[HttpHeaders.ContentEncoding] == "gzip" })
    }

    @Test
    fun debugLogsShowABoundedPreviewOfTheUncompressedRequest() = runTest {
        for (mode in listOf(RequestCompression.NONE, RequestCompression.GZIP)) {
            val messages = mutableListOf<String>()
            TypeSafeClientAsync {
                apiKey("test-key")
                engine(MockEngine { respond(response + " ".repeat(5000)) })
                compression(mode)
                logLevel(LogLevel.DEBUG)
                logger { _, message -> messages += message }
            }.use { it.systemOne(query("my-input" + "z".repeat(8000))) }
            val sent = messages.single { it.startsWith("Request POST") }
            assertTrue("my-input" in sent)
            assertTrue(sent.substringAfter("body=").length < 4200)
            assertTrue("characters)" in sent)
            assertEquals(mode == RequestCompression.GZIP, sent.endsWith(" encoding=gzip"))
            assertTrue(messages.single { it.startsWith("Response POST") }.length < 4400)
        }
    }

    @Test
    fun sizeLimitAppliesOnlyToTheTypeSafeEndpoint() = runTest {
        val oversized = object : OutgoingContent.ByteArrayContent() {
            override val contentLength = 32L * 1024 * 1024 + 1
            override fun bytes(): ByteArray = error("The size check must not read the body")
        }
        val typeSafe = TypeSafeConfig.builder().apiKey("test-key").baseUrl(TypeSafeConfig.DEFAULT_BASE_URL)
            .compression(RequestCompression.NONE).build()
        assertFailsWith<IllegalArgumentException> { typeSafe.encodeRequest(oversized, "") }
        val gateway = typeSafe.toBuilder().baseUrl("https://gateway.invalid").build()
        assertSame(oversized, gateway.encodeRequest(oversized, "").content)
        assertSame(oversized, gateway.toBuilder().compression(RequestCompression.AUTO).build()
            .encodeRequest(oversized, "").content)
    }

    @Test
    fun customEndpointsAndOptOutSendJsonWhileOverridesApplyToRetries() = runTest {
        var calls = 0
        val engine = MockEngine {
            calls++
            if (calls == 2) respond("", HttpStatusCode.TooManyRequests) else respond(response)
        }
        val request = query("héllo".repeat(500))
        TypeSafeClientAsync {
            apiKey("test-key")
            baseUrl("https://example.test")
            engine(engine)
            retry(RetryStrategy { baseDelay(1.milliseconds) })
        }.use { client ->
            client.systemOne(request)
            client.withOptions { it.compression(RequestCompression.GZIP) }.use { it.systemOne(request) }
            client.withOptions {
                it.baseUrl(TypeSafeConfig.DEFAULT_BASE_URL).compression(RequestCompression.NONE)
            }.use { it.systemOne(request) }
        }
        val requests = engine.requestHistory
        assertEquals(listOf(null, "gzip", "gzip", null), requests.map { it.headers[HttpHeaders.ContentEncoding] })
        assertContentEquals(requests[0].body.toByteArray(), requests[3].body.toByteArray())
        assertSame(requests[1].body, requests[2].body)
        assertContentEquals(requests[1].body.toByteArray(), requests[2].body.toByteArray())
        assertEquals("1", requests[2].headers["X-TypeSafe-Retry-Count"])
    }
}
