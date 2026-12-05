package com.playly.ai.plan;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;
import com.google.gson.annotations.SerializedName;

import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodySubscribers;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;

final class ChatCompletionsClient {
    static final int GENERATION_COMPLETION_LIMIT = 256_000;

    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private static final int MAX_RESPONSE_BYTES = 512 * 1024;
    private static final int MAX_GENERATION_RESPONSE_BYTES = 8 * 1024 * 1024;
    private static final int DEFAULT_GENERATION_TIMEOUT_SECONDS = 300;
    private static final int DEFAULT_OTHER_TIMEOUT_SECONDS = 180;
    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");

    private final HttpClient http;
    private final URI endpoint;
    private final String model;
    private final String apiKey;
    private final Duration requestTimeout;
    private final ResponseFormat responseFormat;
    private final String reasoningEffort;

    ChatCompletionsClient(HttpClient http, URI endpoint, String model, String apiKey) {
        this(http, endpoint, model, apiKey, Duration.ofSeconds(DEFAULT_GENERATION_TIMEOUT_SECONDS), null, null, false);
    }

    ChatCompletionsClient(HttpClient http, URI endpoint, String model, String apiKey, Duration timeout) {
        this(http, endpoint, model, apiKey, timeout, null, null, false);
    }

    private ChatCompletionsClient(HttpClient http, URI endpoint, String model, String apiKey,
                                  Duration requestTimeout, ResponseFormat responseFormat, String reasoningEffort, boolean localHttp) {
        var host = endpoint.getHost();
        if (host == null || endpoint.getUserInfo() != null || endpoint.getFragment() != null
                || !("https".equalsIgnoreCase(endpoint.getScheme())
                || ("http".equalsIgnoreCase(endpoint.getScheme()) && (LOOPBACK_HOSTS.contains(host) || (localHttp && apiKey.isBlank()))))) {
            throw new IllegalArgumentException("PLAYLY_LLM_URL must be an HTTPS URL or a local loopback HTTP URL.");
        }
        this.http = http;
        this.endpoint = endpoint;
        this.model = model;
        this.apiKey = apiKey;
        this.requestTimeout = requestTimeout;
        this.responseFormat = responseFormat;
        this.reasoningEffort = reasoningEffort;
    }

    static ChatCompletionsClient fromEnvironment(HttpClient http, String command, String schemaResource)
            throws IOException {
        return fromEnvironment(http, command, schemaResource, "PLAYLY_LLM");
    }

    static ChatCompletionsClient fromEnvironment(HttpClient http, String command, String schemaResource, String prefix)
            throws IOException {
        return fromEnvironment(http, command, schemaResource, prefix, requiredEnv(prefix + "_MODEL", command));
    }

    static ChatCompletionsClient fromEnvironment(HttpClient http, String command, String schemaResource,
                                                 String prefix, String model) throws IOException {
        var url = requiredEnv(prefix + "_URL", command);
        URI endpoint;
        try {
            endpoint = URI.create(url);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(prefix + "_URL is not a valid URL.");
        }
        var reasoningEffort = System.getenv(prefix + "_REASONING_EFFORT");
        String apiKey = System.getenv().getOrDefault(prefix + "_API_KEY", "");
        if (apiKey.isBlank() && prefix.equals("PLAYLY_JUDGE") && MeteredModels.isRouterAi(endpoint)) {
            apiKey = System.getenv().getOrDefault("PLAYLY_LLM_API_KEY", "");
        }
        return new ChatCompletionsClient(http, endpoint, model, apiKey, timeoutFromEnvironment(prefix),
                responseFormatFromEnvironment(prefix, command, schemaResource),
                reasoningEffort == null || reasoningEffort.isBlank() ? null : reasoningEffort,
                Boolean.parseBoolean(System.getenv(prefix + "_ALLOW_PRIVATE_HTTP")));
    }

    private static ResponseFormat responseFormatFromEnvironment(String prefix, String command, String schemaResource)
            throws IOException {
        if (!Boolean.parseBoolean(System.getenv(prefix + "_STRUCTURED_OUTPUT"))) {
            return null;
        }
        try (var stream = ChatCompletionsClient.class.getResourceAsStream(schemaResource)) {
            if (stream == null) {
                throw new IOException("Missing model response schema: " + schemaResource);
            }
            var schema = JSON.fromJson(new InputStreamReader(stream, StandardCharsets.UTF_8), JsonElement.class);
            return new ResponseFormat("json_schema", new ResponseSchema(command, true, schema));
        }
    }

    static Duration timeoutFromEnvironment(String prefix) {
        String setting = prefix + "_TIMEOUT_SECONDS";
        var value = System.getenv(setting);
        if (value == null || value.isBlank()) {
            int defaults = prefix.equals("PLAYLY_LLM") ? DEFAULT_GENERATION_TIMEOUT_SECONDS : DEFAULT_OTHER_TIMEOUT_SECONDS;
            return Duration.ofSeconds(defaults);
        }
        try {
            int seconds = Integer.parseInt(value);
            if (seconds > 0) {
                return Duration.ofSeconds(seconds);
            }
        } catch (NumberFormatException ignored) {
            // Report the configuration error without printing the environment value.
        }
        throw new IllegalArgumentException(setting + " must be a positive integer.");
    }

    private static String requiredEnv(String name, String command) {
        var value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Set " + name + " before running " + command + ".");
        }
        return value;
    }

    String complete(String instructions, String prompt) throws IOException, InterruptedException {
        return complete(instructions, prompt, List.of());
    }

    String complete(String instructions, String prompt, List<String> screenshots) throws IOException, InterruptedException {
        return completeResponse(instructions, prompt, screenshots, null, null).text();
    }

    MeteredResponse completeMetered(String instructions, String prompt, int limit, boolean cloud)
            throws IOException, InterruptedException {
        return completeResponse(instructions, prompt, List.of(), cloud ? null : limit, cloud ? limit : null);
    }

    private MeteredResponse completeResponse(String instructions, String prompt, List<String> screenshots,
                                             Integer maxTokens, Integer maxCompletionTokens)
            throws IOException, InterruptedException {
        Object input = prompt;
        if (!screenshots.isEmpty()) {
            var parts = new java.util.ArrayList<ContentPart>();
            parts.add(new ContentPart("text", prompt, null));
            for (String screenshot : screenshots) {
                parts.add(new ContentPart("image_url", null, new ImageUrl("data:image/jpeg;base64," + screenshot)));
            }
            input = parts;
        }
        var payload = new Request(model, List.of(new Message("system", instructions), new Message("user", input)),
                responseFormat, reasoningEffort, maxTokens, maxCompletionTokens);
        var request = HttpRequest.newBuilder(endpoint)
                .timeout(requestTimeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.toJson(payload), StandardCharsets.UTF_8));
        if (!apiKey.isBlank()) {
            request.header("Authorization", "Bearer " + apiKey);
        }

        HttpResponse<String> response;
        int responseLimit = maxTokens != null || maxCompletionTokens != null
                ? MAX_GENERATION_RESPONSE_BYTES : MAX_RESPONSE_BYTES;
        try {
            response = http.send(request.build(), info -> {
                if (info.statusCode() < 200 || info.statusCode() >= 300) {
                    return BodySubscribers.replacing("");
                }
                return BodySubscribers.limiting(BodySubscribers.ofString(StandardCharsets.UTF_8), responseLimit);
            });
        } catch (HttpTimeoutException exception) {
            throw new ModelResponseException("Model API request timed out.", exception);
        } catch (IOException exception) {
            throw new ModelResponseException("Model API response could not be read.", exception);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ModelResponseException("Model API returned HTTP " + response.statusCode() + ".", null);
        }
        return readContent(response.body());
    }

    private static MeteredResponse readContent(String body) throws IOException {
        Completion completion;
        try {
            completion = JSON.fromJson(body, Completion.class);
        } catch (JsonParseException exception) {
            throw new ModelResponseException("Model API returned an invalid JSON response.", exception);
        }
        if (completion == null || completion.choices() == null || completion.choices().isEmpty()) {
            throw new ModelResponseException("Model API returned no choices.", null);
        }
        var choice = completion.choices().getFirst();
        if (choice != null && "length".equals(choice.finishReason())) {
            throw new ModelResponseException("Model API reached the completion token limit.", null);
        }
        if (choice != null && "content_filter".equals(choice.finishReason())) {
            throw new ModelResponseException("Model API filtered its response.", null);
        }
        if (choice == null || !"stop".equals(choice.finishReason()) || choice.message() == null) {
            throw new ModelResponseException("Model API did not finish the response.", null);
        }
        var message = choice.message();
        var content = message.content();
        if ((message.refusal() != null && !message.refusal().isJsonNull())
                || content == null || !content.isJsonPrimitive() || !content.getAsJsonPrimitive().isString()
                || content.getAsString().isBlank()) {
            throw new ModelResponseException("Model API returned no response text.", null);
        }
        return new MeteredResponse(content.getAsString(), completion.usage());
    }

    private record Request(String model, List<Message> messages,
                           @SerializedName("response_format") ResponseFormat responseFormat,
                           @SerializedName("reasoning_effort") String reasoningEffort,
                           @SerializedName("max_tokens") Integer maxTokens,
                           @SerializedName("max_completion_tokens") Integer maxCompletionTokens) {}
    private record ResponseFormat(String type, @SerializedName("json_schema") ResponseSchema schema) {}
    private record ResponseSchema(String name, boolean strict, JsonElement schema) {}
    private record Message(String role, Object content) {}
    private record ContentPart(String type, String text, @SerializedName("image_url") ImageUrl imageUrl) {}
    private record ImageUrl(String url) {}
    record MeteredResponse(String text, com.google.gson.JsonObject usage) {}
    private record Completion(List<Choice> choices, com.google.gson.JsonObject usage) {}
    private record Choice(@SerializedName("finish_reason") String finishReason, Reply message) {}
    private record Reply(JsonElement content, JsonElement refusal) {}

    static final class ModelResponseException extends IOException {
        private ModelResponseException(String diagnostic, Exception cause) {
            super(diagnostic, cause);
        }
    }
}
