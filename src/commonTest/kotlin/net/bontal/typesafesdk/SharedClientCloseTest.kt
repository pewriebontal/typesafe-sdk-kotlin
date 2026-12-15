package net.bontal.typesafesdk

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SharedClientCloseTest {
    @Test
    fun ownerCloseImmediatelyBlocksNewCallsWhileAnEarlierRequestFinishes() = runTest {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val engine = MockEngine {
            if (started.complete(Unit)) finish.await()
            respond("""{"models":[]}""")
        }
        val owner = TypeSafeClientAsync {
            apiKey("test-key")
            engine(engine)
        }
        val copy = owner.withOptions { it.defaultModel("jev-latest") }
        val first = async { copy.models() }
        started.await()
        owner.close()
        try {
            assertFailsWith<IllegalStateException> { copy.models() }
            assertFailsWith<IllegalStateException> { owner.withRawResponse().models() }
        } finally {
            finish.complete(Unit)
        }
        assertEquals(emptyList(), first.await())
        assertEquals(1, engine.requestHistory.size)
        owner.close()
        engine.close()
    }
}
