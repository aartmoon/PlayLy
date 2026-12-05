package com.playly.core.generation;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static com.playly.core.generation.GenerationProgress.Phase.*;
import static com.playly.core.generation.GenerationProgress.State.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class GenerationProgressTest {
    @Test
    void reportsQueueAndActiveDurationsAndStopsClockAtFailure() {
        var created = Instant.parse("2026-11-04T10:00:00Z");
        var times = List.of(
                new GenerationProgress.Arrival(REQUEST_MODERATION, created.plusSeconds(5)),
                new GenerationProgress.Arrival(GENERATION, created.plusSeconds(12)));

        var running = GenerationProgress.calculate(times, created, null, created.plusSeconds(16), "RUNNING");
        assertEquals(7, running.remainingStages());
        assertEquals(new GenerationProgress.Step(QUEUE, COMPLETED, 5L), running.steps().get(0));
        assertEquals(new GenerationProgress.Step(GENERATION, ACTIVE, 4L), running.steps().get(2));

        var failed = GenerationProgress.calculate(times, created, created.plusSeconds(20), created.plusSeconds(33), "FAILED");
        assertEquals(0, failed.remainingStages());
        assertEquals(new GenerationProgress.Step(GENERATION, FAILED, 8L), failed.steps().get(2));
        assertEquals(new GenerationProgress.Step(GAME_MODERATION, SKIPPED, null), failed.steps().get(3));
    }

    @Test
    void repairPreservesEarlierStepsAndRestartsTheRemainingPlan() {
        var created = Instant.parse("2026-11-04T10:00:00Z");
        var times = List.of(
                new GenerationProgress.Arrival(GENERATION, created.plusSeconds(5)),
                new GenerationProgress.Arrival(REQUIREMENTS_REVIEW, created.plusSeconds(9)),
                new GenerationProgress.Arrival(REPAIR, created.plusSeconds(12)));

        var progress = GenerationProgress.calculate(times, created, null, created.plusSeconds(15), "RUNNING");
        assertEquals(7, progress.remainingStages());
        assertEquals(new GenerationProgress.Step(REQUIREMENTS_REVIEW, COMPLETED, 3L), progress.steps().get(2));
        assertEquals(new GenerationProgress.Step(REPAIR, ACTIVE, 3L), progress.steps().get(3));
        assertEquals(new GenerationProgress.Step(GAME_MODERATION, PENDING, null), progress.steps().get(4));
    }
}
