package com.playly.core.auth;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
class EmailCodes {
    record Attempt(String email, byte[] digest) {}

    private final JdbcClient db;

    EmailCodes(JdbcClient db) {
        this.db = db;
    }

    boolean issue(String email, UUID id, byte[] digest) {
        return db.sql("""
                INSERT INTO auth_email_codes(email, challenge_id, digest, attempts_left,
                    sent_at, window_started_at, window_requests)
                VALUES (:email, :id, :digest, 5, statement_timestamp(), statement_timestamp(), 1)
                ON CONFLICT (email) DO UPDATE SET
                    challenge_id = excluded.challenge_id, digest = excluded.digest, attempts_left = 5,
                    sent_at = excluded.sent_at,
                    window_started_at = CASE WHEN auth_email_codes.window_started_at <= excluded.sent_at - interval '1 hour'
                        THEN excluded.sent_at ELSE auth_email_codes.window_started_at END,
                    window_requests = CASE WHEN auth_email_codes.window_started_at <= excluded.sent_at - interval '1 hour'
                        THEN 1 ELSE auth_email_codes.window_requests + 1 END
                WHERE auth_email_codes.sent_at <= excluded.sent_at - interval '1 minute'
                  AND (auth_email_codes.window_requests < 5
                       OR auth_email_codes.window_started_at <= excluded.sent_at - interval '1 hour')
                """).param("email", email).param("id", id).param("digest", digest).update() == 1;
    }

    int retryAfter(String email) {
        return db.sql("""
                SELECT greatest(1, ceil(extract(epoch FROM greatest(sent_at + interval '1 minute',
                    CASE WHEN window_requests = 5 THEN window_started_at + interval '1 hour' ELSE sent_at END)
                    - statement_timestamp()))::integer)
                FROM auth_email_codes WHERE email = :email
                """).param("email", email).query(Integer.class).optional().orElse(1);
    }

    Optional<Attempt> takeAttempt(UUID id) {
        return db.sql("""
                UPDATE auth_email_codes SET attempts_left = attempts_left - 1
                WHERE challenge_id = :id AND attempts_left > 0
                  AND sent_at > clock_timestamp() - interval '10 minutes'
                RETURNING email, digest
                """).param("id", id).query((rs, row) ->
                new Attempt(rs.getString("email"), rs.getBytes("digest"))).optional();
    }

    void consume(UUID id) {
        db.sql("UPDATE auth_email_codes SET attempts_left = 0 WHERE challenge_id = :id").param("id", id).update();
    }

    @Scheduled(fixedDelay = 3_600_000)
    void purgeExpired() {
        db.sql("DELETE FROM auth_email_codes WHERE window_started_at < now() - interval '2 hours'").update();
    }
}
