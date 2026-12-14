package com.playly.ai.plan;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class RouterArtwork {
    public interface Cache {
        Map<String, String> readArt(String hash) throws IOException;
        void saveArt(String hash, Map<String, String> files) throws IOException;
        boolean reserveArt(UUID generationId) throws IOException;
    }

    private static final Gson JSON = new Gson();
    private static final URI ROOT = URI.create("https://routerai.ru/api/v1/");
    static final String CODE_MODEL = MeteredModels.RouterModel.DEEPSEEK.id;
    private static final String CODE_PROVIDER = "relace";
    private static final String IMAGE_MODEL = "recraft/recraft-v4.1-flash-v2";
    private static final BigDecimal ART_BUDGET = BigDecimal.valueOf(2);
    private static final BigDecimal TEXT_BUDGET = BigDecimal.valueOf(3);
    private static final BigDecimal PRICE_MARGIN = new BigDecimal("1.10");
    private static final Duration IMAGE_TIMEOUT = Duration.ofSeconds(180);
    private static final long ART_WAIT_SECONDS = 210;
    private static final int CATALOG_LIMIT = 12 * 1024 * 1024;
    private static final int IMAGE_LIMIT = 8 * 1024 * 1024;
    private final HttpClient http;
    private final URI root;
    private final String key;
    private final ChatCompletionsClient code;

    RouterArtwork(HttpClient http, URI root, String key) {
        this.http = http;
        this.root = root;
        this.key = key;
        this.code = new ChatCompletionsClient(http, root.resolve("chat/completions"),
                CODE_MODEL + "@provider=" + CODE_PROVIDER + "&allow_fallbacks=false", key);
    }

    static RouterArtwork configured(HttpClient http) {
        String endpoint = System.getenv().getOrDefault("PLAYLY_LLM_URL", "");
        String apiKey = System.getenv().getOrDefault("PLAYLY_LLM_API_KEY", "");
        if (!Boolean.parseBoolean(System.getenv().getOrDefault("PLAYLY_GENERATED_ART_ENABLED", "true"))
                || endpoint.isBlank() || apiKey.isBlank() || !MeteredModels.isRouterAi(URI.create(endpoint))) return null;
        return new RouterArtwork(http, ROOT, apiKey);
    }

    Session open() throws IOException, InterruptedException {
        try {
            var providers = catalog("models/" + CODE_MODEL + "/endpoints").getAsJsonObject("data").getAsJsonArray("endpoints");
            BigDecimal input = null, output = null, image = null;
            for (var entry : providers) {
                var endpoint = entry.getAsJsonObject();
                String tag = endpoint.get("tag").getAsString();
                if (!tag.equals(CODE_PROVIDER) && !tag.startsWith(CODE_PROVIDER + "/")) continue;
                var units = endpoint.getAsJsonObject("pricing_units");
                var prices = endpoint.getAsJsonObject("pricing");
                if (!"token".equals(units.get("prompt").getAsString()) || !"token".equals(units.get("completion").getAsString())) {
                    throw new IOException("Unexpected DeepSeek price units");
                }
                var in = price(prices, "prompt");
                var out = price(prices, "completion");
                input = input == null ? in : input.max(in);
                output = output == null ? out : output.max(out);
            }
            if (input == null || output == null) throw new IOException("No verified token rates for DeepSeek");
            try {
                for (var entry : catalog("models").getAsJsonArray("data")) {
                    var model = entry.getAsJsonObject();
                    if (IMAGE_MODEL.equals(model.get("id").getAsString())) {
                        var units = model.getAsJsonObject("pricing_units");
                        if ("image".equals(units.get("image_output").getAsString())) {
                            image = price(model.getAsJsonObject("pricing"), "image_output");
                        }
                    }
                }
            } catch (IOException | RuntimeException unavailable) {
                // A missing image quote must not prevent a game with local artwork.
            }
            return new Session(input, output, image);
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid RouterAI catalog", invalid);
        }
    }

    private JsonObject catalog(String path) throws IOException, InterruptedException {
        var request = request(path, Duration.ofSeconds(10)).GET().build();
        var response = http.send(request, info -> BodySubscribers.limiting(
                BodySubscribers.ofString(StandardCharsets.UTF_8), CATALOG_LIMIT));
        if (response.statusCode() != 200) throw new IOException("RouterAI model catalog is unavailable");
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private static BigDecimal price(JsonObject object, String field) {
        var amount = object.get(field).getAsBigDecimal();
        if (amount.signum() <= 0 || amount.precision() > 24 || Math.abs((long) amount.scale()) > 24) {
            throw new IllegalArgumentException("Invalid price");
        }
        return amount;
    }

    private HttpRequest.Builder request(String path, Duration timeout) {
        return HttpRequest.newBuilder(root.resolve(path)).timeout(timeout).header("Authorization", "Bearer " + key);
    }

    final class Session {
        private final BigDecimal inputRate;
        private final BigDecimal outputRate;
        private final BigDecimal imageRate;
        private BigDecimal textCapacityUsed = BigDecimal.ZERO;
        private final AtomicReference<BigDecimal> billed = new AtomicReference<>(BigDecimal.ZERO);
        private final AtomicReference<BigDecimal> imageBilled = new AtomicReference<>(BigDecimal.ZERO);

        Session(BigDecimal inputRate, BigDecimal outputRate, BigDecimal imageRate) {
            this.inputRate = inputRate;
            this.outputRate = outputRate;
            this.imageRate = imageRate;
        }

        String text(String instructions, String input, int requestedLimit) throws IOException, InterruptedException {
            // UTF-8 bytes overestimate token count for normal text and code. Charge the upper estimate
            // against local capacity until the provider returns real usage.
            long inputBound = 1024L + instructions.getBytes(StandardCharsets.UTF_8).length
                    + input.getBytes(StandardCharsets.UTF_8).length;
            var inputCost = inputRate.multiply(BigDecimal.valueOf(inputBound)).multiply(PRICE_MARGIN);
            var tokenCost = outputRate.multiply(PRICE_MARGIN);
            var available = TEXT_BUDGET.subtract(textCapacityUsed).subtract(inputCost);
            if (available.signum() <= 0) throw new IOException("DeepSeek budget exhausted");
            int limit = available.divideToIntegralValue(tokenCost).min(BigDecimal.valueOf(requestedLimit)).intValueExact();
            if (limit == 0) throw new IOException("DeepSeek budget exhausted");
            var reserve = inputCost.add(tokenCost.multiply(BigDecimal.valueOf(limit)));
            textCapacityUsed = textCapacityUsed.add(reserve);
            var response = code.completeMetered(instructions, input, limit);
            var cost = ModelBudget.routerCost(response.usage());
            recordCost(cost);
            textCapacityUsed = textCapacityUsed.subtract(reserve).add(cost);
            if (textCapacityUsed.compareTo(TEXT_BUDGET) > 0) throw new IOException("DeepSeek billed above the job budget");
            return response.text();
        }

        private void recordCost(BigDecimal cost) { billed.updateAndGet(total -> total.add(cost)); }

        BigDecimal cost() { return billed.get(); }

        BigDecimal imageCost() { return imageBilled.get(); }

        CompletableFuture<Map<String, String>> art(ArtPlan plan, UUID generationId, Cache cache) {
            long stopAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(ART_WAIT_SECONDS);
            return CompletableFuture.supplyAsync(() -> {
                String hash = GenerationPipeline.sha256((IMAGE_MODEL + "/sprites-v1\n" + plan.codeContext()).getBytes(StandardCharsets.UTF_8));
                try {
                    var existing = cache.readArt(hash);
                    if (existing != null && !existing.isEmpty() && ArtProject.fits(existing)) return Map.copyOf(existing);
                    if (imageRate == null) return Map.<String, String>of();
                    var reserved = imageRate.multiply(PRICE_MARGIN);
                    boolean atlas = !plan.sprites().isEmpty();
                    boolean plateRequested = !plan.background().isBlank()
                            && reserved.multiply(BigDecimal.valueOf(atlas ? 2 : 1)).compareTo(ART_BUDGET) <= 0;
                    if ((!atlas && !plateRequested) || reserved.compareTo(ART_BUDGET) > 0
                            || !cache.reserveArt(generationId)
                            || stopAt - System.nanoTime() < IMAGE_TIMEOUT.toNanos()) return Map.<String, String>of();
                    CompletableFuture<Map<String, String>> sprites = atlas
                            ? image(plan.atlasPrompt(), "1:1", reserved).thenApply(bytes -> {
                                try {
                                    return SpriteImages.sprites(bytes, plan);
                                } catch (IOException | RuntimeException invalid) {
                                    return Map.<String, String>of();
                                }
                            }).exceptionally(failure -> Map.of())
                            : CompletableFuture.completedFuture(Map.of());
                    CompletableFuture<String> background = plateRequested
                            ? image(plan.backgroundPrompt(), "16:9", reserved).thenApply(bytes -> {
                                try {
                                    return SpriteImages.background(bytes);
                                } catch (IOException | RuntimeException invalid) {
                                    return null;
                                }
                            }).exceptionally(failure -> null)
                            : CompletableFuture.completedFuture(null);
                    var files = new TreeMap<>(sprites.join());
                    String plate = background.join();
                    if (plate != null) files.put("background.jpg", plate);
                    var result = ArtProject.fits(files) ? Map.copyOf(files) : Map.<String, String>of();
                    if (!result.isEmpty()) {
                        try {
                            cache.saveArt(hash, result);
                        } catch (IOException | RuntimeException storageError) {
                            // The playable package still stores the assets used for this game.
                        }
                    }
                    return result;
                } catch (IOException | RuntimeException unavailable) {
                    return Map.<String, String>of();
                }
            }).completeOnTimeout(Map.of(), ART_WAIT_SECONDS, TimeUnit.SECONDS);
        }

        private CompletableFuture<byte[]> image(String prompt, String ratio, BigDecimal reserved) {
            var payload = Map.of("model", IMAGE_MODEL, "prompt", prompt, "n", 1, "aspect_ratio", ratio,
                    "output_format", "png");
            var request = request("images", IMAGE_TIMEOUT).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.toJson(payload))).build();
            return http.sendAsync(request, info -> BodySubscribers.limiting(
                    BodySubscribers.ofString(StandardCharsets.UTF_8), IMAGE_LIMIT)).orTimeout(IMAGE_TIMEOUT.toSeconds(), TimeUnit.SECONDS)
                    .thenApply(response -> {
                        if (response.statusCode() != 200) throw new IllegalArgumentException("Image API returned an error");
                        var body = JsonParser.parseString(response.body()).getAsJsonObject();
                        try {
                            var cost = ModelBudget.routerCost(body.getAsJsonObject("usage"));
                            recordCost(cost);
                            imageBilled.updateAndGet(total -> total.add(cost));
                            if (cost.compareTo(reserved) > 0) throw new IOException("Image exceeded reserved price");
                        } catch (IOException invalid) {
                            throw new java.io.UncheckedIOException(invalid);
                        }
                        var images = body.getAsJsonArray("data");
                        if (images.size() != 1) throw new IllegalArgumentException("Expected one generated image");
                        return Base64.getDecoder().decode(images.get(0).getAsJsonObject().get("b64_json").getAsString());
                    });
        }
    }
}
