ALTER TABLE generations DROP CONSTRAINT generations_mode_check;
ALTER TABLE generations ADD CHECK (mode IN ('ECONOM', 'BASE', 'PLUS', 'PREMIUM'));
ALTER TABLE generations ADD COLUMN usage_billing boolean NOT NULL DEFAULT false;

CREATE OR REPLACE FUNCTION settle_generation_wallet() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.finished_at IS NULL AND NEW.finished_at IS NOT NULL AND NEW.coins_reserved > 0 THEN
        NEW.coins_spent := CASE
            WHEN NEW.status = 'FAILED' THEN 0
            WHEN NEW.usage_billing THEN NEW.coins_spent
            ELSE NEW.coin_cost
        END;
        IF NEW.coins_spent IS NULL THEN
            RAISE EXCEPTION 'Missing generation settlement';
        END IF;
        UPDATE wallets SET balance = balance + NEW.coins_reserved - NEW.coins_spent
            WHERE user_id = (SELECT owner_id FROM games WHERE id = NEW.game_id);
    END IF;
    RETURN NEW;
END;
$$;

CREATE TABLE promo_codes (
    code text PRIMARY KEY CHECK (code ~ '^[A-Z0-9_-]{1,64}$'),
    coins bigint NOT NULL CHECK (coins > 0),
    enabled boolean NOT NULL DEFAULT true,
    test_only boolean NOT NULL DEFAULT false
);

CREATE TABLE promo_redemptions (
    code text NOT NULL REFERENCES promo_codes(code),
    user_id uuid NOT NULL REFERENCES wallets(user_id) ON DELETE CASCADE,
    redeemed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (code, user_id)
);

INSERT INTO promo_codes (code, coins, test_only) VALUES ('LISTLY', 1000000, true);
