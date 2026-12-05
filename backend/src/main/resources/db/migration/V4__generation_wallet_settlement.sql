ALTER TABLE wallets DROP CONSTRAINT wallets_balance_check;

ALTER TABLE generations DROP CONSTRAINT generations_check3;
ALTER TABLE generations ADD CONSTRAINT generations_coins_spent_check CHECK (coins_spent >= 0);
