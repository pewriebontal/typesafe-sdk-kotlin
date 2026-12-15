package net.bontal.typesafesdk;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public final class TokenUsageInteropTest {
    @Test
    public void publishedPrimitiveGettersStayAvailable() throws Exception {
        assertEquals(long.class, TokenUsage.class.getMethod("getInputTokens").getReturnType());
        assertEquals(long.class, TokenUsage.class.getMethod("getOutputTokens").getReturnType());
        TokenUsage usage = TokenUsage.builder().inputTokens(0).noOutputTokens().build();
        assertEquals(0L, usage.getInputTokens());
        assertEquals(Long.valueOf(0), usage.getInputTokensOrNull());
        assertNull(usage.getOutputTokensOrNull());
    }
}
