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
        var reply = """
                {"stop_reason":"end_turn","content":[{"type":"thinking","thinking":"internal"},
                  {"type":"text","text":"{}"}],
                  "usage":{"input_tokens":800,"cache_read_input_tokens":500,"output_tokens":200}}
                """;
        assertEquals("{}", MeteredModels.readClaude(reply, budget, ModelBudget.OPUS));
        assertEquals(1, budget.coins());
        MeteredModels.readClaude(reply, budget, ModelBudget.OPUS);
        assertEquals(2, budget.coins());
        MeteredModels.readClaude(reply, budget, ModelBudget.OPUS);
        assertEquals(3, budget.coins());
    }

    @Test
    void usesCacheAndDeepSeekTimestampAndTreatsCloudAsFree() throws IOException {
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
        var cloud = new ModelBudget();
        cloud.addChat(ModelBudget.CLOUD, usage);
        assertEquals(0, cloud.coins());
    }

    @Test
    void rejectsUnreportedUsageAndChargesAboveTheReserve() {
        var budget = new ModelBudget();
        assertThrows(IOException.class, () -> budget.addChat(ModelBudget.CLOUD, null));
        var oversized = JsonParser.parseString("""
                {"input_tokens":1000,"output_tokens":15000}
                """).getAsJsonObject();
        assertThrows(ModelBudget.Exhausted.class, () -> budget.addClaude(ModelBudget.FABLE, oversized));
    }
}
