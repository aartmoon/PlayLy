package com.playly.ai.plan;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

public final class GenerationPipeline {
    public record Build(UUID attemptId, Map<String, byte[]> files, byte[] sources, String sourceSha256,
                        String artifactSha256, Map<String, Double> checks, byte[] coverJpeg) {}
    public enum Phase {
        PREPARATION, REQUEST_MODERATION, GENERATION, GAME_MODERATION, SECURITY_REVIEW, REQUIREMENTS_REVIEW,
        BUILD_AND_TEST, FINAL_REVIEW, STORAGE, REPAIR
    }

    public record MeteredBuild(Build build, int coinsSpent) {}

    public enum Mode {
        ECONOM(0), BASE(10), PLUS(25), PREMIUM(40);

        final int mockCoins;

        Mode(int mockCoins) { this.mockCoins = mockCoins; }
    }

    @FunctionalInterface
    public interface Progress {
        void enter(Phase phase) throws IOException, InterruptedException;
    }

    private record DigestFile(String path, long sizeBytes, String sha256) {}

    public static final String POLICY_VERSION = "minimal-v2";
    public static final String RUBRIC_VERSION = "phaser-mvp-v1";
    public static final String TOOLCHAIN_VERSION = "phaser-3.90.0-vite-7.3.8";
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private static final Map<String, Object> DESCRIPTOR = Map.of(
            "format", "phaser-web", "entryPoint", "index.html", "packageSchemaVersion", "2.0",
            "runtimeVersion", "2.0.0", "phaserVersion", "3.90.0", "gameKitVersion", "1.0.0",
            "checkpointVersion", 1, "orientation", "any", "viewport", Map.of("width", 800, "height", 600));
    private static final Pattern PATH = Pattern.compile("(?:[a-zA-Z0-9_-]+/)*[a-zA-Z0-9_-][a-zA-Z0-9_.-]*");

    private static final Pattern RUNNER_STAGE = Pattern.compile(
            "^\\[runner:(imports|typescript|vite|package|(?:portrait|landscape)\\."
                    + "(?:load|canvas|metrics|screenshot|touch|page-error|page-crash|console|resource))] ");

    private final HttpClient http;
    private final Map<Mode, MeteredModels.Generator> generators;
    private final ChatCompletionsClient judge;
    private final boolean mockModels;
    private final boolean extendedEnabled = MeteredModels.extendedGenerationEnabled();
    private final String mockSource;
    private final URI runner;
    private final String runnerToken;
    private final Tracer tracer;
    private final String policy;
    private final RouterArtwork artwork;

    public GenerationPipeline(HttpClient http, Tracer tracer, String policy, boolean mockModels) throws IOException {
        this.http = http;
        this.tracer = tracer;
        this.policy = policy;
        this.mockModels = mockModels;
        artwork = mockModels ? null : RouterArtwork.configured(http);
        mockSource = mockModels ? resource("/game/mock-coin.txt") : null;
        judge = mockModels ? null : MeteredModels.gigachatClient(http);
        generators = mockModels ? Map.of() : MeteredModels.configured(http, judge);
        runner = URI.create(System.getenv().getOrDefault("PLAYLY_RUNNER_URL", ""));
        runnerToken = System.getenv().getOrDefault("PLAYLY_RUNNER_TOKEN", "");
        if (runner.getHost() == null || runner.getUserInfo() != null || runner.getFragment() != null
                || !Set.of("http", "https").contains(runner.getScheme()) || runnerToken.length() < 32) {
            throw new IllegalArgumentException("Configure the trusted sandbox endpoint and token.");
        }
    }

    public static String policy() throws IOException { return resource("/game/" + POLICY_VERSION + ".txt"); }

    public static String rubric() throws IOException { return resource("/game/" + RUBRIC_VERSION + ".txt"); }

    public MeteredBuild generate(UUID generationId, String prompt, byte[] base, Mode mode, Progress progress, RouterArtwork.Cache cache)
            throws IOException, InterruptedException {
        var generator = generators.get(mode);
        if (mockModels ? !extendedEnabled && (mode == Mode.PLUS || mode == Mode.PREMIUM) : generator == null) {
            throw new Failure("LLM_UNAVAILABLE", null);
        }
        GamePlanner.validatePrompt(prompt);
        var budget = new ModelBudget();
        var project = base == null ? new ArtProject(List.of(), Map.of()) : ArtProject.read(new String(base, StandardCharsets.UTF_8));
        var existing = project.files();
        progress.enter(Phase.GENERATION);
        RouterArtwork.Session session;
        try {
            session = artwork != null && mode == Mode.BASE ? artwork.open() : null;
        } catch (IOException error) {
            throw new Failure("LLM_UNAVAILABLE", error);
        }
        if (!mockModels && session == null && judge == null) throw new Failure("LLM_UNAVAILABLE", null);
        ArtPlan plan = null;
        if (session != null && base == null) {
            try {
                plan = ArtPlan.parse(session.text(ArtPlan.INSTRUCTIONS, JSON.toJson(Map.of("brief", prompt)), 4096));
            } catch (IOException | RuntimeException unavailable) {
                Span.current().addEvent("art.plan_unavailable");
            }
        }
        var art = plan == null ? CompletableFuture.completedFuture(project.art()) : session.art(plan, generationId, cache);
        var buildStarted = new java.util.concurrent.atomic.AtomicBoolean();
        var sourceGenerator = new GameSourceGenerator((instructions, context) -> {
            if (buildStarted.get()) progress.enter(Phase.REPAIR);
            var call = tracer.spanBuilder("generation.model").startSpan();
            try (var scope = call.makeCurrent()) {
                if (mockModels) return mockCompletion(mode, existing);
                if (session != null) return session.text(instructions, context, ChatCompletionsClient.GENERATION_COMPLETION_LIMIT);
                return generator.complete(instructions, context, budget);
            } catch (IOException error) {
                throw new Failure("LLM_UNAVAILABLE", error);
            } finally {
                call.end();
            }
        });
        try {
            var starter = mockModels || !existing.isEmpty() ? null : GameScenarios.select(prompt);
            var examples = new TreeMap<>(GameGenerationCli.examples(starter));
            if (plan != null) examples.put("art-plan.json", plan.codeContext());
            if (!project.art().isEmpty()) examples.put("packaged-sprites.txt", String.join(", ", new java.util.TreeSet<>(project.art().keySet())));
            var build = sourceGenerator.generate(prompt, examples, existing, starter, sources -> {
                buildStarted.set(true);
                return attempt(prompt, sources, art, session, progress);
            });
            if (session != null) {
                Span.current().setAttribute("playly.model.cost_rub", session.cost().doubleValue());
                Span.current().setAttribute("playly.model.image_cost_rub", session.imageCost().doubleValue());
            }
            int coins = session == null ? budget.coins() : session.cost().setScale(0, java.math.RoundingMode.CEILING).intValueExact();
            return new MeteredBuild(build, mockModels ? mode.mockCoins : coins);
        } catch (GameSourceGenerator.RejectedBuild rejected) {
            throw new Failure("INVALID_GAME_SPEC", rejected);
        } catch (IOException error) {
            if (error.getCause() instanceof Failure failure) throw failure;
            throw error;
        }
    }

    private Build attempt(String prompt, List<GeneratedSources.SourceFile> sources,
                          CompletableFuture<Map<String, String>> art, RouterArtwork.Session session, Progress progress)
            throws IOException, InterruptedException {
        var attemptId = UUID.randomUUID();
        var attempt = tracer.spanBuilder("generation.attempt").setAttribute("attemptId", attemptId.toString()).startSpan();
        try (var scope = attempt.makeCurrent()) {
            return buildAttempt(attemptId, prompt, sources, art, session, progress);
        } finally {
            attempt.end();
        }
    }

    private Build buildAttempt(UUID attemptId, String prompt, List<GeneratedSources.SourceFile> sources,
                               CompletableFuture<Map<String, String>> art, RouterArtwork.Session session, Progress progress)
            throws IOException, InterruptedException {
        progress.enter(Phase.GAME_MODERATION);
        double moderation = moderate(prompt, sources, session);
        progress.enter(Phase.BUILD_AND_TEST);
        Map<String, String> artwork;
        try {
            artwork = art.get();
        } catch (java.util.concurrent.ExecutionException unavailable) {
            artwork = Map.of();
        }
        byte[] archive = new ArtProject(sources, artwork).serialize().getBytes(StandardCharsets.UTF_8);
        if (archive.length > RunnerServer.MAX_INPUT) {
            archive = new ArtProject(sources, Map.of()).serialize().getBytes(StandardCharsets.UTF_8);
        }
        String inputHash = sha256(archive);
        var sandbox = runSandbox(archive);
        var files = new TreeMap<>(sandbox.files());
        files.put("game.json", JSON.toJson(DESCRIPTOR).getBytes(StandardCharsets.UTF_8));
        String artifactHash = artifactSha256(files);
        Span.current().setAttribute("artifactSha256", artifactHash);
        var checks = Map.of("moderation", moderation, "build", 1d, "browser_smoke", 1d);
        return new Build(attemptId, Map.copyOf(files), archive, inputHash, artifactHash, checks, sandbox.cover());
    }

    private String mockCompletion(Mode mode, List<GeneratedSources.SourceFile> existing) {
        String color = switch (mode) {
            case ECONOM, BASE -> "0x49dbe8";
            case PLUS -> "0xffa44a";
            case PREMIUM -> "0xba91ff";
        };
        String source = mockSource.replace("COLOR", color);
        if (existing.stream().anyMatch(file -> file.path().equals("src/main.ts") && file.content().equals(source))) {
            color = color.equals("0x49dbe8") ? "0xffa44a" : "0x49dbe8";
        }
        var file = new GeneratedSources.SourceFile("src/main.ts", mockSource.replace("COLOR", color));
        return JSON.toJson(Map.of("files", List.of(file), "done", true, "remaining", ""));
    }

    static String artifactSha256(Map<String, byte[]> files) {
        var entries = new TreeMap<>(files).entrySet().stream()
                .map(entry -> new DigestFile(entry.getKey(), entry.getValue().length, sha256(entry.getValue()))).toList();
        return sha256(JSON.toJson(entries).getBytes(StandardCharsets.UTF_8));
    }

    private double moderate(String prompt, List<GeneratedSources.SourceFile> sources, RouterArtwork.Session session)
            throws IOException, InterruptedException {
        var span = tracer.spanBuilder("generation.moderation").startSpan();
        try (var scope = span.makeCurrent()) {
            GameReview.Decision decision;
            try {
                if (mockModels) {
                    boolean allowed = !"Fixture policy rejection.".equals(prompt);
                    decision = new GameReview.Decision(allowed, allowed ? 1d : 0d, "none", "");
                } else {
                    var input = Map.of("request", prompt, "files", sources);
                    String rules = GameReview.instructions(policy);
                    String context = JSON.toJson(input);
                    decision = GameReview.parse(session == null ? judge.complete(rules, context)
                            : session.text(rules, context, 1024));
                }
            } catch (IOException | JsonParseException | IllegalStateException | IllegalArgumentException invalid) {
                throw new Failure("LLM_UNAVAILABLE", invalid);
            }
            span.setAttribute("playly.validation.score", decision.score());
            span.setAttribute("playly.validation.allowed", decision.allowed());
            if (!decision.accepted()) throw new Failure("UNSUPPORTED_GAME_REQUEST", null);
            return decision.score();
        } finally {
            span.end();
        }
    }

    private SandboxBuild runSandbox(byte[] archive) throws IOException, InterruptedException {
        var span = tracer.spanBuilder("generation.sandbox").startSpan();
        try (var scope = span.makeCurrent()) {
            var request = HttpRequest.newBuilder(runner).timeout(Duration.ofSeconds(335))
                    .header("Authorization", "Bearer " + runnerToken)
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(archive)).build();
            var response = http.send(request, info -> BodySubscribers.limiting(BodySubscribers.ofByteArray(),
                    info.statusCode() == 200 ? RunnerServer.MAX_OUTPUT : 8192));
            span.setAttribute("http.response.status_code", response.statusCode());
            if (response.statusCode() == 422) {
                String diagnostic = new String(response.body(), StandardCharsets.UTF_8);
                var stage = RUNNER_STAGE.matcher(diagnostic);
                String reason = stage.lookingAt() ? stage.group(1) : "unspecified";
                span.setAttribute("playly.runner.failure_stage", reason);
                span.setStatus(StatusCode.ERROR, reason);
                throw new GameSourceGenerator.RejectedBuild(diagnostic);
            }
            if (response.statusCode() != 200) throw new Failure("INTERNAL_ERROR", null);
            return unpackBuild(response.body());
        } finally {
            span.end();
        }
    }

    private static SandboxBuild unpackBuild(byte[] body) throws IOException {
        try {
            var result = JSON.fromJson(new String(body, StandardCharsets.UTF_8), RunnerOutput.class);
            var artifacts = result.files();
            if (artifacts == null || artifacts.length < 2 || artifacts.length > 512) throw new IllegalArgumentException();
            String cover = result.cover();
            if (Boolean.FALSE.equals(result.smokePassed())) throw new IllegalArgumentException();
            if (result.smokePassed() == null) {
                // Older runners return two frames per orientation. Use the landscape cover.
                var observations = result.observations();
                if (observations == null || observations.size() != 2
                        || !"landscape".equals(observations.get(1).orientation())
                        || observations.get(1).screenshots() == null
                        || observations.get(1).screenshots().size() != 2) throw new IllegalArgumentException();
                cover = observations.get(1).screenshots().get(1);
            }
            if (cover != null && (cover.length() > 350_000 || !cover.startsWith("/9j/"))) throw new IllegalArgumentException();
            var files = new TreeMap<String, byte[]>();
            long bytes = 0;
            for (var artifact : artifacts) {
                var path = artifact.path();
                if (path == null || path.length() > 1024 || !PATH.matcher(path).matches() || !supported(path)
                        || path.equals("game.json")) throw new IllegalArgumentException();
                var data = Base64.getDecoder().decode(artifact.data());
                bytes += data.length;
                if (data.length == 0 || bytes > 16 * 1024 * 1024 || files.putIfAbsent(path, data) != null) {
                    throw new IllegalArgumentException();
                }
            }
            if (!files.containsKey("index.html") || files.keySet().stream().noneMatch(path -> path.endsWith(".js"))) {
                throw new IllegalArgumentException();
            }
            for (var path : files.keySet()) {
                for (int i = path.indexOf('/'); i >= 0; i = path.indexOf('/', i + 1)) {
                    if (files.containsKey(path.substring(0, i))) throw new IllegalArgumentException();
                }
            }
            return new SandboxBuild(files, cover == null ? null : Base64.getDecoder().decode(cover));
        } catch (IllegalArgumentException | JsonParseException | NullPointerException error) {
            throw new Failure("INVALID_GAME_SPEC", error);
        }
    }

    private static boolean supported(String path) {
        int dot = path.lastIndexOf('.');
        return dot >= 0 && Set.of(".html", ".js", ".css", ".json", ".png", ".jpg", ".jpeg", ".webp",
                ".ogg", ".mp3", ".wav", ".woff2").contains(path.substring(dot));
    }

    public static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private static String resource(String name) throws IOException {
        try (var input = GenerationPipeline.class.getResourceAsStream(name)) {
            if (input == null) throw new IOException("Missing validation rules");
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private record Artifact(String path, String data) {}
    private record RunnerOutput(Artifact[] files, Boolean smokePassed, String cover, List<Observation> observations) {}
    private record SandboxBuild(Map<String, byte[]> files, byte[] cover) {}
    private record Observation(String orientation, List<String> screenshots) {}

    public static final class Failure extends IOException {
        private final String code;

        Failure(String code, Exception cause) {
            super(code, cause);
            this.code = code;
        }

        public String code() { return code; }

        public String diagnostic() {
            return getCause() instanceof ChatCompletionsClient.ModelResponseException response ? response.getMessage() : code;
        }
    }
}
