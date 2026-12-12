package com.playly.ai.plan;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

public final class GameReviewExamples {
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    private GameReviewExamples() {}

    public static void main(String[] args) throws IOException {
        var instructions = GameReview.instructions(GameReview.sourceRequirements(GameReview.withSdk(GenerationPipeline.rubric())));
        for (var example : load()) {
            var input = new ModelInput(example.id(), List.of(
                    new Message("system", instructions), new Message("user", example.context())));
            System.out.println(JSON.toJson(input));
        }
    }

    static List<Example> load() throws IOException {
        var catalog = JSON.fromJson(resource("/game/review/cases.json"), Catalog.class);
        var examples = new ArrayList<Example>();
        var ids = new HashSet<String>();
        for (var entry : catalog.cases()) {
            if (!ids.add(entry.id()) || !catalog.briefs().containsKey(entry.brief())
                    || !catalog.sources().containsKey(entry.source())) {
                throw new IllegalStateException("Unknown brief, source, or duplicate case ID: " + entry.id());
            }
            var files = new ArrayList<GeneratedSources.SourceFile>();
            boolean mutationApplied = entry.mutation() == null;
            for (var input : catalog.sources().get(entry.source())) {
                String source = input.resource() == null ? input.content() : resource(input.resource());
                if (entry.mutation() != null && entry.mutation().path().equals(input.path())) {
                    if (mutationApplied) throw new IllegalStateException("Duplicate mutation path: " + entry.id());
                    source = applyMutation(source, entry.mutation(), entry.id());
                    mutationApplied = true;
                }
                files.add(new GeneratedSources.SourceFile(input.path(), source));
            }
            if (!mutationApplied) throw new IllegalStateException("Missing mutation path: " + entry.id());
            examples.add(new Example(entry.id(), catalog.briefs().get(entry.brief()), List.copyOf(files),
                    entry.expected(), entry.sampleReply()));
        }
        return List.copyOf(examples);
    }

    private static String applyMutation(String source, Mutation mutation, String id) {
        int at = source.indexOf(mutation.from());
        if (at < 0 || at != source.lastIndexOf(mutation.from()) || mutation.from().equals(mutation.to())) {
            throw new IllegalStateException("Mutation must replace exactly one changed fragment: " + id);
        }
        return source.substring(0, at) + mutation.to() + source.substring(at + mutation.from().length());
    }

    private static String resource(String name) throws IOException {
        try (var stream = GameReviewExamples.class.getResourceAsStream(name)) {
            if (stream == null) throw new IOException("Missing review fixture: " + name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private record Catalog(Map<String, String> briefs, Map<String, List<Source>> sources, List<Case> cases) {}
    private record Source(String path, String resource, String content) {}
    private record Case(String id, String brief, String source, Mutation mutation, Expected expected,
                        JsonObject sampleReply) {}
    private record Mutation(String path, String from, String to) {}
    private record Message(String role, String content) {}
    private record ModelInput(String id, List<Message> messages) {}
    record Expected(boolean accept, String issue) {}

    record Example(String id, String prompt, List<GeneratedSources.SourceFile> files,
                   Expected expected, JsonObject sampleReply) {
        String context() {
            var sourceHash = GenerationPipeline.sha256(JSON.toJson(files).getBytes(StandardCharsets.UTF_8));
            return JSON.toJson(Map.of("request", prompt, "files", files, "sourceSha256", sourceHash,
                    "baseFiles", List.of()));
        }
    }
}
