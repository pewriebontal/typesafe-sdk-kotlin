package net.bontal.typesafesdk

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OptionalUsageTest {
    private suspend fun read(fields: String): HttpResponseFor<SystemOneResult> {
        val body = """{"model":"jev-1.14.0","answers":{"q":{"type":"noul","noul":0.8}}$fields}"""
        val request = SystemOneRequest {
            state("hello")
            putQuestion("q", NoulQuestion { instructions("A greeting?") })
        }
        return TypeSafeClientAsync {
            apiKey("test-key")
            engine(MockEngine { respond(body) })
        }.use { it.withRawResponse().systemOne(request) }
    }

    @Test
    fun countsCanBeAbsentIndependentlyAndZeroIsReported() = runTest {
        val raw = read(""","usage":{"input_tokens":null,"output_tokens":0}""")
        assertTrue(raw.body.contains(""""input_tokens":null"""))
        assertEquals(0.8, raw.value.nouls.getValue("q").noul)
        val usage = raw.value.usage
        assertNull(usage.inputTokensOrNull)
        assertFailsWith<IllegalStateException> { usage.inputTokens }
        assertEquals(0L, usage.outputTokens)
        assertEquals(0L, usage.outputTokensOrNull)
        assertEquals(usage, usage.toBuilder().build())
        assertEquals(usage.hashCode(), usage.toBuilder().build().hashCode())
        assertNotEquals(usage, usage.toBuilder().inputTokens(0).build())
        val other = read(""","usage":{"input_tokens":12}""").value.usage
        assertEquals(12L, other.inputTokens)
        assertNull(other.outputTokensOrNull)
        assertFailsWith<IllegalStateException> { other.outputTokens }
        val missing = read(""","usage":{}""").value.usage
        assertEquals(missing, usage.toBuilder().noOutputTokens().build())
        assertEquals(missing, other.toBuilder().noInputTokens().build())
        assertEquals(missing, read(""","usage":{"input_tokens":null,"output_tokens":null}""").value.usage)
        assertTrue(missing.toString().contains("inputTokens=null"))
    }

    @Test
    fun buildersRequireAnExplicitDecisionForEachCount() {
        assertFailsWith<IllegalStateException> { TokenUsage.builder().build() }
        assertFailsWith<IllegalStateException> { TokenUsage.builder().inputTokens(0).build() }
        assertFailsWith<IllegalStateException> { TokenUsage.builder().noOutputTokens().build() }
        val missing = TokenUsage.builder().noInputTokens().noOutputTokens().build()
        assertNull(missing.inputTokensOrNull)
        assertNull(missing.outputTokensOrNull)
        assertEquals(missing, missing.toBuilder().build())
    }

    @Test
    fun malformedUsageStillReportsTheField() = runTest {
        for (fields in listOf("", ""","usage":null""", ""","usage":[]""")) {
            assertEquals("usage", assertFailsWith<ApiResponseValidationException> { read(fields) }.fieldPath)
        }
        for (value in listOf("true", "1.5", "\"2\"", "[]", "{}")) {
            val error = assertFailsWith<ApiResponseValidationException> {
                read(""","usage":{"output_tokens":$value}""")
            }
            assertEquals("usage.output_tokens", error.fieldPath)
        }
    }
}
