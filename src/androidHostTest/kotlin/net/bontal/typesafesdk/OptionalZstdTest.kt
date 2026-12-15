package net.bontal.typesafesdk

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.test.runTest
import net.bontal.typesafesdk.internal.toJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class OptionalZstdTest {
    @Test
    fun autoSendsPlainJsonWithoutZstdAndExplicitZstdFailsBeforeSending() = runTest {
        val request = SystemOneRequest {
            state("a".repeat(2048))
            putQuestion("q", NoulQuestion { instructions("Is it urgent?") })
        }
        val engine = MockEngine {
            respond("""{"model":"m","answers":{},"usage":{"input_tokens":1,"output_tokens":1}}""")
        }
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
        }.use { client ->
            client.systemOne(request)
            client.withOptions { it.compression(RequestCompression.ZSTD) }.use { explicit ->
                assertFailsWith<IllegalArgumentException> { explicit.systemOne(request) }
            }
        }
        val sent = engine.requestHistory.single()
        assertNull(sent.headers[HttpHeaders.ContentEncoding])
        assertEquals(request.toJson("jev-latest").toString(), sent.body.toByteArray().decodeToString())
    }
}
