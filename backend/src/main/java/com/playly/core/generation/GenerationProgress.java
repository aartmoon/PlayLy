package com.playly.core.generation;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

final class GenerationProgress {
    enum Phase {
        QUEUE, PREPARATION, REQUEST_MODERATION, GENERATION, GAME_MODERATION, SECURITY_REVIEW, REQUIREMENTS_REVIEW,
        BUILD_AND_TEST, FINAL_REVIEW, STORAGE, PACKAGE_VERIFICATION, REPAIR
    }

    private static final List<Phase> PLAN = List.of(
            Phase.QUEUE, Phase.PREPARATION, Phase.GENERATION, Phase.GAME_MODERATION,
            Phase.BUILD_AND_TEST, Phase.STORAGE, Phase.PACKAGE_VERIFICATION);

    enum State { PENDING, ACTIVE, COMPLETED, FAILED, SKIPPED }

    record Arrival(Phase phase, Instant time) {}
    record Step(Phase phase, State state, Long elapsedSeconds) {}
    record Progress(List<Step> steps, int remainingStages) {}

    static Progress calculate(List<Arrival> history, Instant created, Instant finished, Instant now, String status) {
        var arrivals = new ArrayList<Arrival>();
        arrivals.add(new Arrival(Phase.QUEUE, created));
        arrivals.addAll(history);

        var steps = new ArrayList<Step>();
        for (int i = 0; i < arrivals.size(); i++) {
            var arrival = arrivals.get(i);
            boolean last = i == arrivals.size() - 1;
            var end = last ? (finished == null ? now : finished) : arrivals.get(i + 1).time();
            var state = State.COMPLETED;
            if (last && finished == null) state = State.ACTIVE;
            if (last && "FAILED".equals(status)) state = State.FAILED;
            steps.add(new Step(arrival.phase(), state, Math.max(0, Duration.between(arrival.time(), end).toSeconds())));
        }

        var current = arrivals.getLast().phase();
        var planned = switch (current) {
            case REPAIR -> Phase.GENERATION;
            case REQUEST_MODERATION -> Phase.PREPARATION;
            case SECURITY_REVIEW, REQUIREMENTS_REVIEW -> Phase.GAME_MODERATION;
            case FINAL_REVIEW -> Phase.BUILD_AND_TEST;
            default -> current;
        };
        int planPosition = PLAN.indexOf(planned);
        var remaining = PLAN.subList(planPosition + 1, PLAN.size());
        for (var phase : remaining) {
            steps.add(new Step(phase, finished == null ? State.PENDING : State.SKIPPED, null));
        }
        return new Progress(List.copyOf(steps), finished == null ? remaining.size() : 0);
    }

    private GenerationProgress() {}
}
