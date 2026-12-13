package com.playly.core.auth;

import com.playly.core.web.ApiProblem;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

@Repository
class UserRepository {
    record Profile(UUID id, String email, String displayName, OffsetDateTime createdAt) {}

    private final JdbcClient db;

    UserRepository(JdbcClient db) {
        this.db = db;
    }

    Profile verifyEmail(String email) {
        return db.sql("""
                INSERT INTO users(id, email, display_name, email_verified_at)
                VALUES (:id, :email, 'Игрок', clock_timestamp())
                ON CONFLICT (email) DO UPDATE
                    SET email_verified_at = coalesce(users.email_verified_at, excluded.email_verified_at)
                RETURNING id, email, display_name, created_at
                """).param("id", UUID.randomUUID()).param("email", email).query(Profile.class).single();
    }

    Profile profile(UUID id) {
        return db.sql("SELECT id, email, display_name, created_at FROM users WHERE id = :id")
                .param("id", id).query(Profile.class).optional().orElseThrow(ApiProblem::unauthorized);
    }

    @Transactional
    Profile updateProfile(UUID id, String name) {
        db.sql("UPDATE users SET display_name = :name WHERE id = :id").param("id", id).param("name", name).update();
        return profile(id);
    }
}
