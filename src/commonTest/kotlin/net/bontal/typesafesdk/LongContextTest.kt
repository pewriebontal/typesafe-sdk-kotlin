package net.bontal.typesafesdk

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.DefaultRequest
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class LongContextTest {
    @Test
    fun appliesOnlyToTheRequestedSystemOneCall() = runTest {
        val header = "TypeSafe-Danger-Zone-Long-Context"
        val observed = mutableListOf<List<String>?>()
        val engine = MockEngine {
            observed += it.headers.getAll(header)
            if (it.url.encodedPath.endsWith("/models")) {
                respond("""{"models":[]}""")
            } else {
                respond(
                    """{"model":"jev-1.14.0","answers":{"q":{"type":"noul","noul":0.5}},""" +
                        """"usage":{"input_tokens":10,"output_tokens":1}}""",
                )
            }
        }
        val request = SystemOneRequest {
            state("text")
            putQuestion("q", NoulQuestion { instructions("Urgent?") })
        }
        val on = RequestOptions { longContext(true) }
        val off = on.toBuilder().longContext(false).build()
        assertEquals(on, on.toBuilder().build())
        assertNotEquals(on, off)
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
        }.use { client ->
            client.systemOne(request)
            client.systemOne(request, on)
            client.models(on)
            client.systemOne(request)
            client.withOptions { it.putHeader(header.lowercase(), "true") }.use { copy ->
                copy.systemOne(request, off)
                copy.systemOne(request)
            }
            client.systemOne(request, off.toBuilder().putHeader(header, "true").build())
        }
        TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
            httpClientConfig { config ->
                config.install(DefaultRequest) { headers.append(header, "true") }
            }
        }.use { client ->
            client.systemOne(request, off)
            client.systemOne(request, on)
            client.systemOne(request, off.toBuilder().putHeader(header.lowercase(), "true").build())
        }
        val enabled = listOf("true")
        assertEquals(listOf(null, enabled, null, null, null, enabled, enabled), observed.take(7))
        assertEquals(listOf(null, enabled, enabled), observed.drop(7))
    }
}
