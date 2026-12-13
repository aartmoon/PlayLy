ALTER TABLE users ADD COLUMN email_verified_at timestamptz;
ALTER TABLE users DROP COLUMN password_hash;
DELETE FROM refresh_sessions;

CREATE TABLE auth_email_codes (
    email varchar(254) PRIMARY KEY,
    challenge_id uuid NOT NULL UNIQUE,
    digest bytea NOT NULL,
    attempts_left integer NOT NULL CHECK (attempts_left BETWEEN 0 AND 5),
    sent_at timestamptz NOT NULL,
    window_started_at timestamptz NOT NULL,
    window_requests integer NOT NULL CHECK (window_requests BETWEEN 1 AND 5)
);
CREATE INDEX auth_email_codes_window ON auth_email_codes (window_started_at);
