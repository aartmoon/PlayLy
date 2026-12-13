package com.playly.ai.plan;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.playly.ai.plan.GenerationPipeline.Mode;

final class MeteredModels {
    private static final String SCHEMA = "/game/files.schema.json";
    private static final String ROUTER_HOST = "routerai.ru";
    private static final int ANTHROPIC_COMPLETION_LIMIT = 128_000;

    enum RouterModel {
        DEEPSEEK(Mode.BASE, "deepseek/deepseek-v4.1-flash-1017", ChatCompletionsClient.GENERATION_COMPLETION_LIMIT),
        OPUS(Mode.PLUS, "anthropic/claude-opus-5.5", ANTHROPIC_COMPLETION_LIMIT),
        FABLE(Mode.PREMIUM, "anthropic/claude-fable-5.2", ANTHROPIC_COMPLETION_LIMIT);

        final Mode mode;
        final String id;
        final int completionLimit;

        RouterModel(Mode mode, String id, int completionLimit) {
            this.mode = mode;
            this.id = id;
            this.completionLimit = completionLimit;
        }
    }

    @FunctionalInterface
    interface Generator {
        String complete(String instructions, String context, ModelBudget budget) throws IOException, InterruptedException;
    }

    @FunctionalInterface
    interface RouterClient {
        ChatCompletionsClient forModel(String model) throws IOException;
    }

    private MeteredModels() {}

    static ChatCompletionsClient gigachatClient(HttpClient http) {
        String key = env("PLAYLY_CLOUDRU_API_KEY");
        if (key.isBlank()) {
            throw new IllegalArgumentException("Set PLAYLY_CLOUDRU_API_KEY for game generation checks.");
        }
        return new ChatCompletionsClient(http, URI.create("https://foundation-models.api.cloud.ru/v1/chat/completions"),
                "GigaChat/GigaChat-4-708B-A41", key);
    }

    static boolean extendedGenerationEnabled() {
        return Boolean.parseBoolean(env("PLAYLY_EXTENDED_GENERATION_ENABLED"));
    }

    static Map<Mode, Generator> configured(HttpClient http, ChatCompletionsClient gigachat) throws IOException {
        var models = new EnumMap<Mode, Generator>(Mode.class);
        models.put(Mode.ECONOM, gigachat(gigachat));

        String endpoint = env("PLAYLY_LLM_URL");
        if (!endpoint.isBlank()) {
            if (isRouterAi(URI.create(endpoint))) {
                models.putAll(routerModels(id ->
                        ChatCompletionsClient.fromEnvironment(http, "generateGame", SCHEMA, "PLAYLY_LLM", id), extendedGenerationEnabled()));
            } else {
                var client = ChatCompletionsClient.fromEnvironment(http, "generateGame", SCHEMA);
                Set<LocalDate> holidays = Arrays.stream(env("PLAYLY_DEEPSEEK_OFF_PEAK_DATES").split(","))
                        .map(String::strip).filter(date -> !date.isEmpty()).map(LocalDate::parse)
                        .collect(Collectors.toUnmodifiableSet());
                models.put(Mode.BASE, (instructions, context, budget) -> {
                    var tariff = ModelBudget.deepSeek(Instant.now(), holidays);
                    var response = client.completeMetered(instructions, context,
                            ChatCompletionsClient.GENERATION_COMPLETION_LIMIT, false);
                    budget.addChat(tariff, response.usage());
                    return response.text();
                });
            }
        }
        return Map.copyOf(models);
    }

    static Map<Mode, Generator> routerModels(RouterClient router, boolean extendedEnabled) throws IOException {
        var models = new EnumMap<Mode, Generator>(Mode.class);
        for (var model : RouterModel.values()) {
            if (!extendedEnabled && model.mode != Mode.BASE) continue;
            var client = router.forModel(model.id);
            models.put(model.mode, (instructions, context, budget) -> {
                var response = client.completeMetered(instructions, context, model.completionLimit, false);
                budget.addRouter(response.usage());
                return response.text();
            });
        }
        return models;
    }

    static Generator gigachat(ChatCompletionsClient client) {
        return (instructions, context, budget) ->
                client.completeMetered(instructions, context, ChatCompletionsClient.GENERATION_COMPLETION_LIMIT, true).text();
    }

    static boolean isRouterAi(URI endpoint) {
        return "https".equalsIgnoreCase(endpoint.getScheme()) && ROUTER_HOST.equalsIgnoreCase(endpoint.getHost());
    }

    private static String env(String name) { return System.getenv().getOrDefault(name, ""); }
}
