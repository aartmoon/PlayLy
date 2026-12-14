package com.playly.ai.plan;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Set;

final class ModelBudget {
    private static final int FRACTION_DIGITS = 7;
    private static final Tariff DEEPSEEK_PEAK = new Tariff(300, 6, 1200);
    private static final Tariff DEEPSEEK_OFF_PEAK = new Tariff(150, 3, 600);

    // Per-token rates in ten-millionths of a coin.
    record Tariff(long input, long cachedInput, long output) {}

    private BigDecimal cost = BigDecimal.ZERO;

    static Tariff deepSeek(Instant time, Set<LocalDate> holidays) {
        var utc = time.atOffset(ZoneOffset.UTC);
        int hour = utc.getHour();
        boolean peak = utc.getDayOfWeek().compareTo(DayOfWeek.FRIDAY) <= 0
                && !holidays.contains(utc.withOffsetSameInstant(ZoneOffset.ofHours(8)).toLocalDate())
                && ((hour >= 1 && hour < 4) || (hour >= 6 && hour < 10));
        return peak ? DEEPSEEK_PEAK : DEEPSEEK_OFF_PEAK;
    }

    void addChat(Tariff tariff, JsonObject usage) throws IOException {
        int input = tokens(usage, "prompt_tokens", true);
        int output = tokens(usage, "completion_tokens", true);
        int hits = tokens(usage, "prompt_cache_hit_tokens", false);
        if (!usage.has("prompt_cache_hit_tokens") && usage.get("prompt_tokens_details") instanceof JsonObject details) {
            hits = tokens(details, "cached_tokens", false);
        }
        if (hits > input) throw new IOException("Model API reported inconsistent cache usage.");
        long units = (input - hits) * tariff.input() + hits * tariff.cachedInput() + output * tariff.output();
        cost = cost.add(BigDecimal.valueOf(units, FRACTION_DIGITS));
    }

    void addRouter(JsonObject usage) throws IOException {
        cost = cost.add(routerCost(usage));
    }

    static BigDecimal routerCost(JsonObject usage) throws IOException {
        var raw = usage == null ? null : usage.get("cost");
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isNumber()) {
            throw new IOException("RouterAI did not report the billed cost.");
        }
        try {
            var rubles = raw.getAsBigDecimal();
            if (rubles.signum() < 0 || Math.abs((long) rubles.scale()) > 32 || rubles.precision() > 32) {
                throw new IOException("RouterAI reported an invalid billed cost.");
            }
            return rubles;
        } catch (NumberFormatException invalid) {
            throw new IOException("RouterAI reported an invalid billed cost.", invalid);
        }
    }

    int coins() {
        return cost.setScale(0, RoundingMode.CEILING).intValueExact();
    }

    private static int tokens(JsonObject usage, String name, boolean required) throws IOException {
        if (usage == null) throw new IOException("Model API returned no usage.");
        var value = usage.get(name);
        if ((value == null || value.isJsonNull()) && !required) return 0;
        try {
            if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
                int count = value.getAsBigDecimal().intValueExact();
                if (count >= 0) return count;
            }
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw new IOException("Model API reported invalid token usage.", invalid);
        }
        throw new IOException("Model API returned no valid " + name + " count.");
    }
}
