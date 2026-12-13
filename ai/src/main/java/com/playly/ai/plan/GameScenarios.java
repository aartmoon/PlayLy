package com.playly.ai.plan;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

final class GameScenarios {
    private static final Gson JSON = new Gson();
    private static final String DIRECTORY = "/game/scenarios/";
    private static final Pattern WORD_BREAK = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Map<String, Family> CATALOG = catalog();

    private GameScenarios() {}

    record Starter(String id, List<GeneratedSources.SourceFile> files) {}
    private record Family(List<String> aliases, List<Scenario> scenarios) {}
    private record Scenario(String id, List<String> aliases, JsonObject config) {}

    static Starter select(String brief) throws IOException {
        GamePlanner.validatePrompt(brief);
        var prompt = words(brief);
        String familyId = null;
        Scenario best = null;
        int bestScore = 0;
        for (var entry : CATALOG.entrySet()) {
            var family = entry.getValue();
            int familyScore = score(prompt, family.aliases());
            for (var scenario : family.scenarios()) {
                int variantScore = score(prompt, scenario.aliases());
                int candidate = Math.max(familyScore, variantScore) * 2 + (variantScore > 0 ? 1 : 0);
                if (scenario.id().equalsIgnoreCase(brief.strip())) candidate = Integer.MAX_VALUE;
                if (candidate > bestScore) {
                    familyId = entry.getKey();
                    best = scenario;
                    bestScore = candidate;
                }
            }
        }
        if (best == null) {
            if (score(prompt, List.of("монет", "coin")) == 0) return null;
            familyId = "rooms";
            best = CATALOG.get(familyId).scenarios().getFirst();
        }
        String main = """
                import { launch } from './scenarios/%s'

                launch(%s)
                """.formatted(familyId, JSON.toJson(best.config()));
        return new Starter(best.id(), List.of(
                new GeneratedSources.SourceFile("src/main.ts", main),
                new GeneratedSources.SourceFile("src/scenarios/board.ts", source("board")),
                new GeneratedSources.SourceFile("src/scenarios/" + familyId + ".ts", source(familyId))));
    }

    private static int score(String[] prompt, List<String> aliases) {
        int best = 0;
        for (var alias : aliases) {
            var phrase = words(alias);
            for (int i = 0; i <= prompt.length - phrase.length; i++) {
                int offset = 0;
                while (offset < phrase.length && prompt[i + offset].startsWith(phrase[offset])) offset++;
                if (offset == phrase.length) {
                    best = Math.max(best, phrase.length);
                    break;
                }
            }
        }
        return best;
    }

    private static String[] words(String text) {
        return Arrays.stream(WORD_BREAK.split(text.toLowerCase(Locale.ROOT).replace('ё', 'е')))
                .filter(word -> !word.isEmpty()).toArray(String[]::new);
    }

    private static Map<String, Family> catalog() {
        try (var input = GameScenarios.class.getResourceAsStream(DIRECTORY + "catalog.json")) {
            if (input == null) throw new IllegalStateException("Missing game scenario catalog");
            return JSON.fromJson(new InputStreamReader(input, StandardCharsets.UTF_8),
                    new TypeToken<Map<String, Family>>() {}.getType());
        } catch (IOException error) {
            throw new java.io.UncheckedIOException(error);
        }
    }

    private static String source(String name) throws IOException {
        try (var input = GameScenarios.class.getResourceAsStream(DIRECTORY + name + ".ts")) {
            if (input == null) throw new IOException("Missing game scenario source: " + name);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
