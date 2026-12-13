package com.playly.core.generation;

import com.playly.core.games.GameAccess;
import com.playly.core.generation.GenerationModels.Failure;
import com.playly.core.generation.GenerationModels.Generation;
import com.playly.core.storage.GameStorage;
import com.playly.core.web.ApiProblem;
import com.playly.core.web.Pages;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;

@Service
class GenerationQueries {
    private static final String SELECT = """
            SELECT gen.*, v.id AS result_version_id, v.manifest->'cover'->>'key' AS cover_key,
                ARRAY(SELECT (entry->>'phase') || ':' || (entry->>'time')
                    FROM jsonb_array_elements(gen.stage_times) WITH ORDINALITY AS stages(entry, position)
                    ORDER BY position) AS progress_times
            FROM generations gen
            LEFT JOIN game_versions v ON v.generation_id = gen.id
            """;
    private final JdbcClient db;
    private final GameAccess games;

    private final GameStorage storage;

    GenerationQueries(JdbcClient db, GameAccess games, GameStorage storage) {
        this.db = db;
        this.games = games;
        this.storage = storage;
    }

    Generation get(UUID id, UUID owner) {
        return db.sql(SELECT + " JOIN games g ON g.id = gen.game_id WHERE gen.id = :id AND g.owner_id = :owner")
                .param("id", id).param("owner", owner).query(this::storedGeneration).optional()
                .orElseThrow(ApiProblem::missing);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Pages.Page<Generation> history(UUID game, UUID owner, String cursor, int limit) {
        games.requireOwner(game, owner, false);
        String scope = "generations:" + game;
        var position = Pages.position(cursor, scope);
        var statement = db.sql(SELECT + " WHERE gen.game_id = :game"
                + (position == null ? "" : " AND (gen.created_at, gen.id) < (:time, :id)")
                + " ORDER BY gen.created_at DESC, gen.id DESC LIMIT :limit")
                .param("game", game).param("limit", limit + 1);
        if (position != null) statement.param("time", position.time()).param("id", position.id());
        return Pages.page(statement.query(this::storedGeneration).list(), limit, scope,
                value -> value.createdAt() + "/" + value.id());
    }

    private Generation storedGeneration(ResultSet rs, int row) throws SQLException {
        return generation(rs, storage.coverUrl(rs.getString("cover_key")));
    }

    static Generation generation(ResultSet rs, String coverUrl) throws SQLException {
        String code = rs.getString("error_code");
        var times = new ArrayList<GenerationProgress.Arrival>();
        for (String entry : (String[]) rs.getArray("progress_times").getArray()) {
            var fields = entry.split(":", 2);
            times.add(new GenerationProgress.Arrival(GenerationProgress.Phase.valueOf(fields[0]),
                    Instant.ofEpochMilli(Long.parseLong(fields[1]))));
        }
        var created = rs.getObject("created_at", OffsetDateTime.class);
        var finished = rs.getObject("finished_at", OffsetDateTime.class);
        String status = rs.getString("status");
        if (times.isEmpty() && "RUNNING".equals(status) && rs.getInt("coins_reserved") == 0) {
            times.add(new GenerationProgress.Arrival(GenerationProgress.Phase.GENERATION,
                    rs.getObject("updated_at", OffsetDateTime.class).toInstant()));
        }
        var progress = GenerationProgress.calculate(times, created.toInstant(),
                finished == null ? null : finished.toInstant(), Instant.now(), status);
        return new Generation(rs.getObject("id", UUID.class), rs.getObject("game_id", UUID.class), rs.getString("prompt"),
                rs.getObject("base_version_id", UUID.class), status,
                rs.getObject("deadline_at", OffsetDateTime.class), rs.getObject("result_version_id", UUID.class),
                code == null ? null : new Failure(code, rs.getString("error_message")),
                created, rs.getObject("updated_at", OffsetDateTime.class), finished,
                GenerationMode.valueOf(rs.getString("mode")), rs.getInt("coins_reserved"),
                rs.getObject("coins_spent", Integer.class), progress, coverUrl);
    }

    Optional<Generation> byKey(UUID game, String key) {
        return db.sql(SELECT + " WHERE gen.game_id = :game AND gen.idempotency_key = :key")
                .param("game", game).param("key", key).query(this::storedGeneration).optional();
    }
}
