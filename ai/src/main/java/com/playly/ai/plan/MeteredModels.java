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
    private static final int GIGACHAT_COMPLETION_LIMIT = 64_000;

    // Rates only estimate an output limit. The router's billed cost determines settlement.
    enum RouterModel {
        DEEPSEEK(Mode.BASE, "deepseek/deepseek-v4.1-flash-1017", 125, 300),
        OPUS(Mode.PLUS, "anthropic/claude-opus-5.5", 4500, 23000),
        FABLE(Mode.PREMIUM, "anthropic/claude-fable-5.2", 9000, 45000);

        final Mode mode;
        final String id;
        final ModelBudget.Tariff estimate;

        RouterModel(Mode mode, String id, long inputCost, long outputCost) {
            this.mode = mode;
            this.id = id;
            this.estimate = new ModelBudget.Tariff(inputCost, 0, outputCost);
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

    static Map<Mode, Generator> configured(HttpClient http) throws IOException {
        var models = new EnumMap<Mode, Generator>(Mode.class);
        String cloud = env("PLAYLY_CLOUDRU_API_KEY");
        if (!cloud.isBlank()) {
            var client = new ChatCompletionsClient(http, URI.create("https://foundation-models.api.cloud.ru/v1/chat/completions"),
                    "GigaChat/GigaChat-4-708B-A41", cloud, ChatCompletionsClient.timeoutFromEnvironment("PLAYLY_LLM"));
            models.put(Mode.ECONOM, (instructions, context, budget) -> {
                var response = client.completeMetered(instructions, context, GIGACHAT_COMPLETION_LIMIT, true);
                budget.addChat(ModelBudget.CLOUD, response.usage());
                return response.text();
            });
        }

        String endpoint = env("PLAYLY_LLM_URL");
        if (!endpoint.isBlank()) {
            if (isRouterAi(URI.create(endpoint))) {
                models.putAll(routerModels(id ->
                        ChatCompletionsClient.fromEnvironment(http, "generateGame", SCHEMA, "PLAYLY_LLM", id)));
            } else {
                var client = ChatCompletionsClient.fromEnvironment(http, "generateGame", SCHEMA);
                Set<LocalDate> holidays = Arrays.stream(env("PLAYLY_DEEPSEEK_OFF_PEAK_DATES").split(","))
                        .map(String::strip).filter(date -> !date.isEmpty()).map(LocalDate::parse)
                        .collect(Collectors.toUnmodifiableSet());
                models.put(Mode.BASE, (instructions, context, budget) -> {
                    var tariff = ModelBudget.deepSeek(Instant.now(), holidays);
                    var response = complete(client, instructions, context, budget, tariff);
                    budget.addChat(tariff, response.usage());
                    return response.text();
                });
            }
        }
        return Map.copyOf(models);
    }

    static Map<Mode, Generator> routerModels(RouterClient router) throws IOException {
        var models = new EnumMap<Mode, Generator>(Mode.class);
        for (var model : RouterModel.values()) {
            var client = router.forModel(model.id);
            models.put(model.mode, (instructions, context, budget) -> {
                var response = complete(client, instructions, context, budget, model.estimate);
                budget.addRouter(response.usage());
                return response.text();
            });
        }
        return models;
    }

    static boolean isRouterAi(URI endpoint) {
        return "https".equalsIgnoreCase(endpoint.getScheme()) && ROUTER_HOST.equalsIgnoreCase(endpoint.getHost());
    }

    private static ChatCompletionsClient.MeteredResponse complete(ChatCompletionsClient client, String instructions,
            String context, ModelBudget budget, ModelBudget.Tariff tariff)
            throws IOException, InterruptedException {
        return client.completeMetered(instructions, context, budget.outputLimit(tariff, instructions, context), false);
    }

    private static String env(String name) { return System.getenv().getOrDefault(name, ""); }
}
