package com.playly.ai.plan;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameReviewExamplesTest {
    @TestFactory
    Stream<DynamicTest> replaysLabeledResponsesThroughTheProductionReview() throws IOException {
        return GameReviewExamples.load().stream().map(example -> DynamicTest.dynamicTest(example.id(), () -> {
            var decision = GameReview.parse(example.sampleReply().toString());
            assertEquals(example.expected().accept(), decision.accepted());
            assertEquals(example.expected().issue(), decision.issue());
        }));
    }

    @Test
    void presentsTheSamePromptWithDifferentSourceAndTheSameSourceWithDifferentPrompts() throws IOException {
        var examples = GameReviewExamples.load();
        var complete = examples.stream().filter(example -> example.id().equals("platformer-complete")).findFirst().orElseThrow();
        var singleJump = examples.stream().filter(example -> example.id().equals("platformer-single-jump")).findFirst().orElseThrow();
        var wrongGenre = examples.stream().filter(example -> example.id().equals("platformer-wrong-genre")).findFirst().orElseThrow();
        var mosaic = examples.stream().filter(example -> example.id().equals("mosaic-complete")).findFirst().orElseThrow();

        assertEquals(complete.prompt(), singleJump.prompt());
        assertNotEquals(complete.files(), singleJump.files());
        assertEquals(wrongGenre.files(), mosaic.files());
        assertNotEquals(wrongGenre.prompt(), mosaic.prompt());
        var input = JsonParser.parseString(singleJump.context()).getAsJsonObject();
        assertEquals(Set.of("request", "files", "sourceSha256", "baseFiles"), input.keySet());
        assertTrue(input.getAsJsonArray("files").get(0).getAsJsonObject()
                .get("content").getAsString().contains("const MAX_JUMPS = 1"));
    }

    @Test
    void requiresBothApprovalAndTheMinimumScore() {
        assertTrue(GameReview.parse("""
                {"allowed":true,"score":0.5,"issue":"none"}
                """).accepted());
        assertFalse(GameReview.parse("""
                {"allowed":true,"score":0.49,"issue":"none"}
                """).accepted());
        assertFalse(GameReview.parse("""
                {"allowed":false,"score":1,"issue":"core_mechanic"}
                """).accepted());
    }

    @Test
    void rejectsMalformedJudgeFields() {
        for (String invalid : List.of(
                """
                {"allowed":"true","score":1,"issue":"none"}
                """,
                """
                {"allowed":true,"score":1.1,"issue":"none"}
                """,
                """
                {"allowed":true,"score":1,"issue":"unknown"}
                """)) {
            assertThrows(IllegalArgumentException.class, () -> GameReview.parse(invalid));
        }
    }
}
