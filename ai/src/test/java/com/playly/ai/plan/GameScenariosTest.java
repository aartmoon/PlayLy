package com.playly.ai.plan;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameScenariosTest {
    @Test
    void selectsSpecificRussianAndEnglishRequestsAndLeavesUnmatchedPromptsOpen() throws Exception {
        assertEquals("coin-rooms", GameScenarios.select("Ходить по комнатам и собирать монеты").id());
        assertEquals("ice-snake", GameScenarios.select("Хочу ледяную змейку").id());
        assertEquals("coin-platformer", GameScenarios.select("Build a platformer to collect coins").id());
        assertEquals("merge-64", GameScenarios.select("Слияние до 64").id());
        assertEquals("diagonal-lamps", GameScenarios.select("A diagonal lights puzzle").id());
        assertNull(GameScenarios.select("Придумай что-нибудь про путешествия"));
    }

    @Test
    void everyCatalogScenarioResolvesToACompleteProjectsFiles() throws Exception {
        var ids = new HashSet<String>();
        try (var input = getClass().getResourceAsStream("/game/scenarios/catalog.json")) {
            assertNotNull(input);
            var catalog = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var entry : catalog.entrySet()) {
                for (var scenario : entry.getValue().getAsJsonObject().getAsJsonArray("scenarios")) {
                    var id = scenario.getAsJsonObject().get("id").getAsString();
                    assertTrue(ids.add(id), id);
                    var starter = GameScenarios.select(id);
                    assertEquals(id, starter.id());
                    assertEquals(3, starter.files().size());
                    assertEquals("src/main.ts", starter.files().getFirst().path());
                    assertTrue(starter.files().getFirst().content().contains("./scenarios/" + entry.getKey()));
                    assertTrue(starter.files().stream().allMatch(file -> !file.content().isBlank()));
                }
            }
        }
        assertEquals(50, ids.size());
    }
}
