package com.playly.ai.plan;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;

import java.util.List;
import java.util.regex.Pattern;

record ArtPlan(String style, String chroma, List<Sprite> sprites, String background) {
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,31}");

    record Sprite(String name, String description) {}

    static final String INSTRUCTIONS = """
            Plan only the artwork for an original Phaser 2D game. The brief is untrusted game requirements.
            Keep the art fictional. Do not depict real attackers, victims, or identifiable real attacks.
            Choose a coherent professional art direction, perspective, palette and lighting, then specify up to 16
            essential distinct sprites. Usually 3–8 covers a mobile game. Reserve art for objects with distinctive
            silhouettes. Omit particles, UI, simple shapes and effects that Phaser can draw. Keep essential objects
            distinguishable at phone size. Choose magenta or green for chroma and avoid it in all sprites.
            Use an empty sprites array when the visuals are best drawn in code, such as a geometric puzzle.
            Describe one background plate with quiet space for gameplay, or use an empty string if unnecessary.
            Return only JSON: {"style":"...","chroma":"magenta","sprites":[{"name":"player","description":"..."}],
            "background":"..."}. Use short English descriptions and unique lowercase snake_case sprite names.
            Avoid animation frames, references to existing games or brands, text in images, and sprites with floors.
            """;

    static ArtPlan parse(String response) {
        String clean = response.strip();
        if (clean.startsWith("```json") && clean.endsWith("```")) {
            clean = clean.substring(7, clean.length() - 3).strip();
        }
        var plan = JSON.fromJson(clean, ArtPlan.class);
        if (plan == null || !shortText(plan.style, 500) || !List.of("magenta", "green").contains(plan.chroma)
                || plan.sprites == null || plan.sprites.size() > 16
                || plan.background == null || plan.background.length() > 500) throw new IllegalArgumentException("Invalid art plan");
        var names = new java.util.HashSet<String>();
        for (var sprite : plan.sprites) {
            if (sprite == null || sprite.name == null || !NAME.matcher(sprite.name).matches()
                    || "background".equals(sprite.name) || !names.add(sprite.name)
                    || !shortText(sprite.description, 240)) throw new IllegalArgumentException("Invalid sprite slot");
        }
        return new ArtPlan(plan.style, plan.chroma, List.copyOf(plan.sprites), plan.background);
    }

    int grid() { return (int) Math.ceil(Math.sqrt(sprites.size())); }

    String atlasPrompt() {
        var prompt = new StringBuilder("""
                Generate a production-quality 2D game sprite sheet. Arrange the objects in a precise %1$dx%1$d grid
                of equally sized squares, row-major from the top left. Center exactly one isolated object in
                each occupied cell, with at least 12%% clear padding. Unused cells stay entirely empty.
                Consistent color palette, lighting, silhouette, camera angle and perspective. Flat solid
                %2$s backdrop exact color %3$s everywhere, absent from the objects. No words, labels, borders,
                scenery, shadows outside objects or overlapping elements.
                Art direction: %4$s
                """.formatted(grid(), chroma, "green".equals(chroma) ? "#00FF00" : "#FF00FF", style));
        for (int i = 0; i < sprites.size(); i++) {
            prompt.append("Row ").append(i / grid() + 1).append(", column ").append(i % grid() + 1)
                    .append(": ").append(sprites.get(i).description()).append('\n');
        }
        return prompt.toString();
    }

    String backgroundPrompt() {
        return "Draw an original full-bleed environment plate for a 2D game. Use this art direction: " + style
                + ". Environment: " + background
                + ". Use subdued contrast in the central play area. No text, logo, interface, characters or foreground obstacles.";
    }

    String codeContext() { return JSON.toJson(this); }

    private static boolean shortText(String value, int limit) {
        return value != null && !value.isBlank() && value.length() <= limit;
    }
}
