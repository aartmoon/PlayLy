package com.playly.ai.plan;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static com.playly.ai.plan.GenerationPipeline.Mode;
import static org.junit.jupiter.api.Assertions.assertEquals;

class MeteredModelsTest {
    @Test
    void freeGigachatKeepsValidContentWithInconsistentUsage() throws Exception {
        var requestBody = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] answer = """
                        {"choices":[{"finish_reason":"stop","message":{"content":"{}"}}],
                         "usage":{"prompt_tokens":12,"completion_tokens":8,"prompt_cache_hit_tokens":20}}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, answer.length);
                exchange.getResponseBody().write(answer);
            }
        });
        server.start();
        try (var http = HttpClient.newHttpClient()) {
            var url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions");
            var model = MeteredModels.gigachat(new ChatCompletionsClient(http, url, "gigachat-fixture", ""));
            var budget = new ModelBudget();
            assertEquals("{}", model.complete("Return JSON", "{}", budget));
            assertEquals(0, budget.coins());
            assertEquals(256_000, JsonParser.parseString(requestBody.get()).getAsJsonObject()
                    .get("max_completion_tokens").getAsInt());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void extendedModesAreNotConfiguredWhenDisabled() throws Exception {
        var models = MeteredModels.routerModels(id -> {
            assertEquals(MeteredModels.RouterModel.DEEPSEEK.id, id);
            return new ChatCompletionsClient(HttpClient.newHttpClient(),
                    URI.create("https://routerai.ru/api/v1/chat/completions"), id, "router-fixture");
        }, false);
        assertEquals(java.util.Set.of(Mode.BASE), models.keySet());
    }

    @Test
    void allPaidModesUseOneRouterAndItsReportedCost() throws Exception {
        var requests = new ArrayList<String>();
        var limits = new ArrayList<Integer>();
        var headers = new ArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/chat/completions", exchange -> {
            try (exchange) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                var request = JsonParser.parseString(body).getAsJsonObject();
                requests.add(request.get("model").getAsString());
                limits.add(request.get("max_tokens").getAsInt());
                headers.add(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] answer = """
                        {"choices":[{"finish_reason":"stop","message":{"content":"{}"}}],
                         "usage":{"prompt_tokens":12,"completion_tokens":8,"cost":60.35}}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, answer.length);
                exchange.getResponseBody().write(answer);
            }
        });
        server.start();
        try (var http = HttpClient.newHttpClient()) {
            var url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1/chat/completions");
            var models = MeteredModels.routerModels(id -> new ChatCompletionsClient(http, url, id, "router-fixture"), true);
            for (var mode : List.of(Mode.BASE, Mode.PLUS, Mode.PREMIUM)) {
                var budget = new ModelBudget();
                assertEquals("{}", models.get(mode).complete("Return JSON", "{}", budget));
                assertEquals(61, budget.coins());
            }
            assertEquals(List.of("deepseek/deepseek-v4.1-flash-1017", "anthropic/claude-opus-5.5",
                    "anthropic/claude-fable-5.2"), requests);
            assertEquals(List.of(256_000, 128_000, 128_000), limits);
            assertEquals(List.of("Bearer router-fixture", "Bearer router-fixture", "Bearer router-fixture"), headers);
        } finally {
            server.stop(0);
        }
    }
}
