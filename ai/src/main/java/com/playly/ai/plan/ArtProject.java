package com.playly.ai.plan;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

record ArtProject(List<GeneratedSources.SourceFile> files, Map<String, String> art) {
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int ART_LIMIT = 1024 * 1024;

    ArtProject {
        if (!fits(art)) throw new IllegalArgumentException("Invalid project artwork");
    }

    static ArtProject read(String json) {
        var root = JsonParser.parseString(json);
        if (root.isJsonArray()) return new ArtProject(GeneratedSources.parseArchive(json), Map.of());
        var object = root.getAsJsonObject();
        if (!object.keySet().equals(Set.of("files", "art"))) throw new IllegalArgumentException("Invalid project");
        var art = new java.util.TreeMap<String, String>();
        for (var entry : object.getAsJsonObject("art").entrySet()) {
            var value = entry.getValue().getAsJsonPrimitive();
            if (!value.isString()) throw new IllegalArgumentException("Invalid art file");
            art.put(entry.getKey(), value.getAsString());
        }
        return new ArtProject(GeneratedSources.parseArchive(JSON.toJson(object.get("files"))), Map.copyOf(art));
    }

    String serialize() { return JSON.toJson(art.isEmpty() ? files : this); }

    static boolean fits(Map<String, String> art) {
        if (art == null || art.size() > 17) return false;
        int encoded = 0;
        for (var entry : art.entrySet()) {
            var name = entry.getKey();
            var value = entry.getValue();
            if (name == null || value == null || value.length() > ART_LIMIT) return false;
            encoded += value.length();
            if (encoded > ART_LIMIT) return false;
            if ("background.jpg".equals(name)) {
                if (!value.startsWith("/9j/")) return false;
            } else if (!name.matches("[a-z][a-z0-9_]{0,31}\\.png") || !value.startsWith("iVBORw0KGgo")) {
                return false;
            }
            try {
                Base64.getDecoder().decode(value);
            } catch (IllegalArgumentException invalid) {
                return false;
            }
        }
        return true;
    }
}
