package com.playly.ai.plan;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Set;

final class ModelBudget {
    // All prices are USD nanodollars per token. One PlayLy coin is one US cent.
    private static final long NANOS_PER_COIN = 10_000_000;
    private static final long MAX_COST = 50 * NANOS_PER_COIN;
    private static final int MAX_OUTPUT = 8192;

    static final Tariff CLOUD = new Tariff(0, 0, 0, 0);
    static final Tariff OPUS = new Tariff(4000, 200, 5000, 20000);
    static final Tariff FABLE = new Tariff(8000, 200, 10000, 40000);
    private static final Tariff DEEPSEEK_PEAK = new Tariff(300, 6, 0, 1200);
    private static final Tariff DEEPSEEK_OFF_PEAK = new Tariff(150, 3, 0, 600);

    record Tariff(long input, long cachedInput, long cacheWrite, long output) {}

    private long cost;

    static Tariff deepSeek(Instant time, Set<LocalDate> holidays) {
        var utc = time.atOffset(ZoneOffset.UTC);
        int hour = utc.getHour();
        boolean peak = utc.getDayOfWeek().compareTo(DayOfWeek.FRIDAY) <= 0
                && !holidays.contains(utc.withOffsetSameInstant(ZoneOffset.ofHours(8)).toLocalDate())
                && ((hour >= 1 && hour < 4) || (hour >= 6 && hour < 10));
        return peak ? DEEPSEEK_PEAK : DEEPSEEK_OFF_PEAK;
    }

    int outputLimit(Tariff tariff, String instructions, String context) throws IOException {
        if (tariff.output() == 0) return MAX_OUTPUT;
        long inputBytes = (long) instructions.getBytes(StandardCharsets.UTF_8).length
                + context.getBytes(StandardCharsets.UTF_8).length + 1024;
        long available = MAX_COST - cost - inputBytes * tariff.input();
        long limit = available / tariff.output();
        if (limit <= 0) throw new Exhausted();
        return (int) Math.min(MAX_OUTPUT, limit);
    }

    void addChat(Tariff tariff, JsonObject usage) throws IOException {
        int input = tokens(usage, "prompt_tokens", true);
        int output = tokens(usage, "completion_tokens", true);
        int hits = tokens(usage, "prompt_cache_hit_tokens", false);
        if (!usage.has("prompt_cache_hit_tokens") && usage.get("prompt_tokens_details") instanceof JsonObject details) {
            hits = tokens(details, "cached_tokens", false);
        }
        if (hits > input) throw new IOException("Model API reported inconsistent cache usage.");
        add(tariff, input - hits, hits, 0, output);
    }

    void addClaude(Tariff tariff, JsonObject usage) throws IOException {
        add(tariff, tokens(usage, "input_tokens", true), tokens(usage, "cache_read_input_tokens", false),
                tokens(usage, "cache_creation_input_tokens", false), tokens(usage, "output_tokens", true));
    }

    int coins() {
        return (int) ((cost + NANOS_PER_COIN - 1) / NANOS_PER_COIN);
    }

    private void add(Tariff tariff, int input, int hits, int writes, int output) throws IOException {
        cost += input * tariff.input() + hits * tariff.cachedInput()
                + writes * tariff.cacheWrite() + output * tariff.output();
        if (cost > MAX_COST) throw new Exhausted();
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

    static final class Exhausted extends IOException {
        Exhausted() { super("Generation reached its coin budget."); }
    }
}
