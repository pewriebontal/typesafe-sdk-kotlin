package net.bontal.typesafesdk;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public final class BoxInteropTest {
    @Test
    public void buildAndReadBoxes() {
        BoxQuestion question = BoxQuestion.builder().instructions("Locate the mug").build();
        assertEquals(Entry.of("Locate the mug"), question.getInstructions());
        BoxCoordinates edges = BoxCoordinates.builder().top(0).bottom(1).left(0).right(1).build();
        BoxAnswer answer = BoxAnswer.builder().box(edges).noConfidence().build();
        SystemOneResult result = SystemOneResult.builder()
                .model("jev-1.14.0")
                .usage(TokenUsage.builder().inputTokens(200).outputTokens(12).build())
                .putAnswer("mug", answer)
                .build();
        assertEquals(edges, result.getBoxes().get("mug").getBox());
        assertNull(answer.getConfidence());
    }
}
