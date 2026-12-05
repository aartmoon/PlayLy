package com.playly.ai.plan;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

final class MeteredModels {
    private static final Gson JSON = new Gson();
    private static final Duration TIMEOUT = Duration.ofSeconds(90);
    private static final URI ANTHROPIC = URI.create("https://api.anthropic.com/v1/messages");
    private static final String SCHEMA = "/game/files.schema.json";

    @FunctionalInterface
    interface Generator {
        String complete(String instructions, String context, ModelBudget budget) throws IOException, InterruptedException;
    }

    private MeteredModels() {}

    static Map<GenerationPipeline.Mode, Generator> configured(HttpClient http) throws IOException {
        var models = new EnumMap<GenerationPipeline.Mode, Generator>(GenerationPipeline.Mode.class);
        String cloud = env("PLAYLY_CLOUDRU_API_KEY");
        if (!cloud.isBlank()) {
            var client = new ChatCompletionsClient(http, URI.create("https://foundation-models.api.cloud.ru/v1/chat/completions"),
                    "GigaChat/GigaChat-4-708B-A41", cloud, TIMEOUT);
            models.put(GenerationPipeline.Mode.ECONOM,
                    (instructions, context, budget) -> chat(client, instructions, context, budget, ModelBudget.CLOUD, true));
        }
        String deepSeek = env("PLAYLY_DEEPSEEK_API_KEY");
        String baseUrl = env("PLAYLY_LLM_URL");
        if (!deepSeek.isBlank() || !baseUrl.isBlank()) {
            var client = deepSeek.isBlank() ? ChatCompletionsClient.fromEnvironment(http, "generateGame", SCHEMA)
                    : new ChatCompletionsClient(http, URI.create("https://api.deepseek.com/chat/completions"),
                            "deepseek-flash", deepSeek, TIMEOUT);
            Set<LocalDate> holidays = Arrays.stream(env("PLAYLY_DEEPSEEK_OFF_PEAK_DATES").split(","))
                    .map(String::strip).filter(date -> !date.isEmpty()).map(LocalDate::parse).collect(Collectors.toUnmodifiableSet());
            models.put(GenerationPipeline.Mode.BASE, (instructions, context, budget) ->
                    chat(client, instructions, context, budget, ModelBudget.deepSeek(Instant.now(), holidays), false));
        }
        String claude = env("PLAYLY_ANTHROPIC_API_KEY");
        if (!claude.isBlank()) {
            models.put(GenerationPipeline.Mode.PLUS, (instructions, context, budget) ->
                    claude(http, claude, "claude-opus-5-5", instructions, context, budget, ModelBudget.OPUS));
            models.put(GenerationPipeline.Mode.PREMIUM, (instructions, context, budget) ->
                    claude(http, claude, "claude-fable-5-2", instructions, context, budget, ModelBudget.FABLE));
        }
        return Map.copyOf(models);
    }

    private static String chat(ChatCompletionsClient client, String instructions, String context, ModelBudget budget,
                               ModelBudget.Tariff tariff, boolean cloud) throws IOException, InterruptedException {
        int limit = budget.outputLimit(tariff, instructions, context);
        var response = client.completeMetered(instructions, context, limit, cloud);
        budget.addChat(tariff, response.usage());
        return response.text();
    }

    private static String claude(HttpClient http, String key, String model, String instructions, String context,
                                 ModelBudget budget, ModelBudget.Tariff tariff) throws IOException, InterruptedException {
        int limit = budget.outputLimit(tariff, instructions, context);
        var input = Map.of("model", model, "system", instructions, "max_tokens", limit,
                "output_config", Map.of("effort", "low"),
                "messages", List.of(Map.of("role", "user", "content", context)));
        var request = HttpRequest.newBuilder(ANTHROPIC).timeout(TIMEOUT)
                .header("x-api-key", key).header("anthropic-version", "2023-06-01")
                .header("Content-Type", "application/json").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.toJson(input), StandardCharsets.UTF_8)).build();
        var response = http.send(request, info -> info.statusCode() == 200
                ? BodySubscribers.limiting(BodySubscribers.ofString(StandardCharsets.UTF_8), 512 * 1024)
                : BodySubscribers.replacing(""));
        if (response.statusCode() != 200) throw new IOException("Claude API returned HTTP " + response.statusCode());
        return readClaude(response.body(), budget, tariff);
    }

    static String readClaude(String body, ModelBudget budget, ModelBudget.Tariff tariff) throws IOException {
        try {
            var message = JSON.fromJson(body, JsonObject.class);
            budget.addClaude(tariff, message.getAsJsonObject("usage"));
            if (!"end_turn".equals(message.get("stop_reason").getAsString())) {
                throw new IOException("Claude did not finish the response.");
            }
            var output = new StringBuilder();
            for (var entry : message.getAsJsonArray("content")) {
                var block = entry.getAsJsonObject();
                if ("text".equals(block.get("type").getAsString())) output.append(block.get("text").getAsString());
            }
            if (output.toString().isBlank()) throw new IOException("Claude returned no response text.");
            return output.toString();
        } catch (JsonParseException | IllegalStateException | NullPointerException malformed) {
            throw new IOException("Claude API returned an invalid response.", malformed);
        }
    }

    private static String env(String name) { return System.getenv().getOrDefault(name, ""); }
}
