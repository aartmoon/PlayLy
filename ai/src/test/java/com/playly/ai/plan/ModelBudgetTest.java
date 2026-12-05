package com.playly.ai.plan;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ModelBudgetTest {
    @Test
    void chargesOneRoundedTotalAcrossCalls() throws IOException {
        var budget = new ModelBudget();
        var usage = JsonParser.parseString("{\"cost\":0.8}").getAsJsonObject();
        budget.addRouter(usage);
        assertEquals(1, budget.coins());
        budget.addRouter(usage);
        assertEquals(2, budget.coins());
        budget.addRouter(usage);
        assertEquals(3, budget.coins());
    }

    @Test
    void usesCacheAndDeepSeekTimestamp() throws IOException {
        var peakTime = Instant.parse("2026-11-30T06:00:00Z");
        var usage = JsonParser.parseString("""
                {"prompt_tokens":100000,"prompt_cache_hit_tokens":90000,"completion_tokens":9000}
                """).getAsJsonObject();
        var peak = new ModelBudget();
        peak.addChat(ModelBudget.deepSeek(peakTime, Set.of()), usage);
        assertEquals(2, peak.coins());
        var holiday = new ModelBudget();
        holiday.addChat(ModelBudget.deepSeek(peakTime, Set.of(LocalDate.parse("2026-11-30"))), usage);
        assertEquals(1, holiday.coins());
    }

    @Test
    void rejectsUnreportedUsageAndChargesAboveTheReserve() {
        var budget = new ModelBudget();
        var tariff = ModelBudget.deepSeek(Instant.parse("2026-11-30T06:00:00Z"), Set.of());
        assertThrows(IOException.class, () -> budget.addChat(tariff, null));
        assertThrows(IOException.class, () -> budget.addRouter(new com.google.gson.JsonObject()));
        var oversized = JsonParser.parseString("{\"cost\":50.01}").getAsJsonObject();
        assertThrows(ModelBudget.Exhausted.class, () -> budget.addRouter(oversized));
    }
}
