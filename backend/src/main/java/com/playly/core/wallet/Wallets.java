package com.playly.core.wallet;

import com.playly.core.web.ApiProblem;
import com.playly.core.generation.GenerationMode;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class Wallets {
    public static final int RESERVATION = 50;
    private static final String TODAY = "(clock_timestamp() AT TIME ZONE 'UTC')::date";

    public record Wallet(long balance, boolean dailyBonusAvailable, boolean mockModels, List<GenerationMode> availableModes) {}
    public record Redemption(Wallet wallet, long coinsAdded) {}

    private final JdbcClient db;
    private final boolean mockModels;
    private final boolean testPromos;
    private final List<GenerationMode> availableModes;

    public Wallets(JdbcClient db, Environment config,
                   @Value("${PLAYLY_MOCK_MODELS:false}") boolean mockModels,
                   @Value("${PLAYLY_TEST_PROMOS_ENABLED:false}") boolean testPromos) {
        this.db = db;
        this.mockModels = mockModels;
        this.testPromos = testPromos;
        availableModes = Arrays.stream(GenerationMode.values())
                .filter(mode -> mockModels ? mode.enabled(config) : mode.configured(config)).toList();
    }

    public void requireAvailableMode(GenerationMode mode) {
        if (!availableModes.contains(mode)) {
            throw ApiProblem.conflict("GENERATION_MODE_UNAVAILABLE", "Generation mode is unavailable");
        }
    }

    public Wallet get(UUID user) {
        return db.sql("SELECT balance, bonus_day IS DISTINCT FROM " + TODAY
                + " AS daily_bonus_available FROM wallets WHERE user_id = :user")
                .param("user", user).query((rs, row) -> new Wallet(
                        rs.getLong("balance"), rs.getBoolean("daily_bonus_available"), mockModels, availableModes))
                .optional().orElseThrow(ApiProblem::unauthorized);
    }

    @Transactional
    public Wallet claim(UUID user) {
        db.sql("UPDATE wallets SET balance = balance + 10, bonus_day = " + TODAY
                + " WHERE user_id = :user AND bonus_day IS DISTINCT FROM " + TODAY)
                .param("user", user).update();
        return get(user);
    }

    @Transactional
    public Redemption redeem(UUID user, String rawCode) {
        String code = rawCode.strip().toUpperCase(Locale.ROOT);
        long coins = db.sql("""
                SELECT coins FROM promo_codes WHERE code = :code AND enabled AND (:test OR NOT test_only) FOR SHARE
                """).param("code", code).param("test", testPromos).query(Long.class).optional()
                .orElseThrow(() -> new ApiProblem(HttpStatus.NOT_FOUND, "PROMO_INVALID", "Promo code is unavailable"));
        int inserted = db.sql("""
                INSERT INTO promo_redemptions (code, user_id) VALUES (:code, :user) ON CONFLICT DO NOTHING
                """).param("code", code).param("user", user).update();
        if (inserted == 0) throw ApiProblem.conflict("PROMO_ALREADY_REDEEMED", "Promo code already redeemed");
        db.sql("UPDATE wallets SET balance = balance + :coins WHERE user_id = :user")
                .param("coins", coins).param("user", user).update();
        return new Redemption(get(user), coins);
    }

    public void reserve(UUID user) {
        int updated = db.sql("""
                UPDATE wallets SET balance = balance - :amount WHERE user_id = :user AND balance >= :amount
                """).param("user", user).param("amount", RESERVATION).update();
        if (updated == 0) {
            throw new ApiProblem(HttpStatus.PAYMENT_REQUIRED, "INSUFFICIENT_COINS", "At least 50 coins are required");
        }
    }
}
