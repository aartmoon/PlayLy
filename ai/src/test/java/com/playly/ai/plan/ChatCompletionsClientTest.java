package com.playly.ai.plan;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ChatCompletionsClientTest {
    @Test
    void reportsProviderFailuresWithoutLoggingProviderText() throws Exception {
        record Reply(int status, String body, String diagnostic) {}
        var responses = List.of(
                new Reply(504, "private provider error", "Model API returned HTTP 504."),
                new Reply(200, """
                        {"choices":[{"finish_reason":"length","message":{"content":"partial source"}}]}
                        """, "Model API reached the completion token limit."),
                new Reply(200, """
                        {"choices":[{"finish_reason":"untrusted provider text","message":{"content":"private source"}}]}
                        """, "Model API did not finish the response.")
        );
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        for (int i = 0; i < responses.size(); i++) {
            var reply = responses.get(i);
            server.createContext("/" + i, exchange -> {
                try (exchange) {
                    var body = reply.body().getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(reply.status(), body.length);
                    exchange.getResponseBody().write(body);
                }
            });
        }
        server.start();
        try (var http = HttpClient.newHttpClient()) {
            for (int i = 0; i < responses.size(); i++) {
                var endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/" + i);
                var client = new ChatCompletionsClient(http, endpoint, "fixture", "");
                var error = assertThrows(ChatCompletionsClient.ModelResponseException.class,
                        () -> client.complete("instructions", "prompt"));
                assertEquals(responses.get(i).diagnostic(),
                        new GenerationPipeline.Failure("LLM_UNAVAILABLE", error).diagnostic());
            }
        } finally {
            server.stop(0);
        }
    }
}
