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

import static com.playly.ai.plan.GenerationPipeline.Mode;
import static org.junit.jupiter.api.Assertions.assertEquals;

class MeteredModelsTest {
    @Test
    void allPaidModesUseOneRouterAndItsReportedCost() throws Exception {
        var requests = new ArrayList<String>();
        var headers = new ArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/chat/completions", exchange -> {
            try (exchange) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                requests.add(JsonParser.parseString(body).getAsJsonObject().get("model").getAsString());
                headers.add(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] answer = """
                        {"choices":[{"finish_reason":"stop","message":{"content":"{}"}}],
                         "usage":{"prompt_tokens":12,"completion_tokens":8,"cost":2.35}}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, answer.length);
                exchange.getResponseBody().write(answer);
            }
        });
        server.start();
        try (var http = HttpClient.newHttpClient()) {
            var url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1/chat/completions");
            var models = MeteredModels.routerModels(id -> new ChatCompletionsClient(http, url, id, "router-fixture"));
            for (var mode : List.of(Mode.BASE, Mode.PLUS, Mode.PREMIUM)) {
                var budget = new ModelBudget();
                assertEquals("{}", models.get(mode).complete("Return JSON", "{}", budget));
                assertEquals(3, budget.coins());
            }
            assertEquals(List.of("deepseek/deepseek-v4.1-flash-1017", "anthropic/claude-opus-5.5",
                    "anthropic/claude-fable-5.2"), requests);
            assertEquals(List.of("Bearer router-fixture", "Bearer router-fixture", "Bearer router-fixture"), headers);
        } finally {
            server.stop(0);
        }
    }
}
