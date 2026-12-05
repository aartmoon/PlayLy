CREATE TABLE wallets (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    balance bigint NOT NULL DEFAULT 100 CHECK (balance >= 0),
    bonus_day date
);
INSERT INTO wallets (user_id) SELECT id FROM users;

CREATE FUNCTION create_user_wallet() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO wallets (user_id) VALUES (NEW.id);
    RETURN NEW;
END;
$$;
CREATE TRIGGER user_wallet AFTER INSERT ON users
    FOR EACH ROW EXECUTE FUNCTION create_user_wallet();

ALTER TABLE generations
    ADD COLUMN mode text NOT NULL DEFAULT 'BASE' CHECK (mode IN ('BASE', 'PLUS', 'PREMIUM')),
    ADD COLUMN coins_reserved integer NOT NULL DEFAULT 0 CHECK (coins_reserved IN (0, 50)),
    ADD COLUMN coin_cost integer NOT NULL DEFAULT 0 CHECK (coin_cost BETWEEN 0 AND coins_reserved),
    ADD COLUMN coins_spent integer CHECK (coins_spent BETWEEN 0 AND coins_reserved),
    ADD COLUMN stage_times jsonb NOT NULL DEFAULT '[]';

CREATE FUNCTION settle_generation_wallet() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.finished_at IS NULL AND NEW.finished_at IS NOT NULL AND NEW.coins_reserved > 0 THEN
        NEW.coins_spent := CASE WHEN NEW.status = 'SUCCEEDED' THEN NEW.coin_cost ELSE 0 END;
        UPDATE wallets SET balance = balance + NEW.coins_reserved - NEW.coins_spent
            WHERE user_id = (SELECT owner_id FROM games WHERE id = NEW.game_id);
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER generation_wallet BEFORE UPDATE OF finished_at ON generations
    FOR EACH ROW EXECUTE FUNCTION settle_generation_wallet();

CREATE TABLE favorites (
    game_id uuid NOT NULL REFERENCES games(id) ON DELETE CASCADE,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    saved_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (game_id, user_id)
);
CREATE INDEX favorites_user_page ON favorites (user_id, saved_at DESC, game_id DESC);

CREATE TABLE game_players (
    game_id uuid NOT NULL REFERENCES games(id) ON DELETE CASCADE,
    player_id uuid NOT NULL,
    guest boolean NOT NULL,
    PRIMARY KEY (game_id, player_id, guest)
);
