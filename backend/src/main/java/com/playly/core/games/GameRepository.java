package com.playly.core.games;

import com.playly.core.games.GameModels.Access;
import com.playly.core.games.GameModels.Author;
import com.playly.core.games.GameModels.Game;
import com.playly.core.games.GameModels.GameStats;
import com.playly.core.games.GameModels.Publication;
import com.playly.core.games.GameModels.RatingSummary;
import com.playly.core.storage.GameStorage;
import com.playly.core.web.ApiProblem;
import com.playly.core.web.Pages;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.UUID;

@Repository
class GameRepository {
    private static final String GAME_FIELDS = """
            g.*, u.display_name,
                (SELECT v.manifest->'cover'->>'key' FROM game_versions v
                 WHERE v.game_id = g.id AND (v.id = g.published_version_id OR g.published_version_id IS NULL)
                 ORDER BY v.number DESC LIMIT 1) AS cover_key,
                (SELECT avg(r.score)::double precision FROM ratings r WHERE r.game_id = g.id) AS rating_average,
                (SELECT count(*) FROM ratings r WHERE r.game_id = g.id) AS rating_count,
                (SELECT count(*) FROM game_players p WHERE p.game_id = g.id) AS player_count,
                (SELECT count(*) FROM favorites f WHERE f.game_id = g.id) AS favorite_count,
                EXISTS (SELECT 1 FROM favorites f WHERE f.game_id = g.id AND f.user_id = :viewer) AS favorited
            """;
    private static final String GAME_FROM = " FROM games g JOIN users u ON u.id = g.owner_id";
    private static final String GAME_SELECT = "SELECT " + GAME_FIELDS + GAME_FROM;
    private final JdbcClient db;

    private final GameStorage storage;

    GameRepository(JdbcClient db, GameStorage storage) {
        this.db = db;
        this.storage = storage;
    }

    Game get(UUID id, UUID viewer) {
        return db.sql(GAME_SELECT + " WHERE g.id = :id AND (g.owner_id = :viewer OR g.published_version_id IS NOT NULL)")
                .param("id", id).param("viewer", viewer, java.sql.Types.OTHER)
                .query(this::game).optional().orElseThrow(ApiProblem::missing);
    }

    Pages.Page<Game> ownGames(UUID owner, String cursor, int limit) {
        String scope = "own:" + owner;
        var position = Pages.position(cursor, scope);
        var statement = db.sql(GAME_SELECT + " WHERE g.owner_id = :owner"
                + (position == null ? "" : " AND (g.updated_at, g.id) < (:time, :id)")
                + " ORDER BY g.updated_at DESC, g.id DESC LIMIT :limit")
                .param("owner", owner).param("viewer", owner).param("limit", limit + 1);
        if (position != null) statement.param("time", position.time()).param("id", position.id());
        return Pages.page(statement.query(this::game).list(), limit, scope,
                game -> game.updatedAt() + "/" + game.id());
    }

    Pages.Page<Game> catalog(UUID viewer, String search, String cursor, int limit) {
        String scope = "catalog:" + (search == null ? "" : search);
        var position = Pages.position(cursor, scope);
        var statement = db.sql(GAME_SELECT + " WHERE g.published_version_id IS NOT NULL"
                + (search == null ? "" : " AND (strpos(lower(g.title), lower(:q)) > 0 OR strpos(lower(g.description), lower(:q)) > 0)")
                + (position == null ? "" : " AND (g.published_at, g.id) < (:time, :id)")
                + " ORDER BY g.published_at DESC, g.id DESC LIMIT :limit")
                .param("viewer", viewer, java.sql.Types.OTHER).param("limit", limit + 1);
        if (search != null) statement.param("q", search);
        if (position != null) statement.param("time", position.time()).param("id", position.id());
        return Pages.page(statement.query(this::game).list(), limit, scope,
                game -> game.publication().publishedAt() + "/" + game.id());
    }

    Pages.Page<Game> favorites(UUID user, String cursor, int limit) {
        String scope = "favorites:" + user;
        var position = Pages.position(cursor, scope);
        var statement = db.sql("SELECT f.saved_at, " + GAME_FIELDS + GAME_FROM
                + " JOIN favorites f ON f.game_id = g.id AND f.user_id = :viewer WHERE g.published_version_id IS NOT NULL"
                + (position == null ? "" : " AND (f.saved_at, g.id) < (:time, :id)")
                + " ORDER BY f.saved_at DESC, g.id DESC LIMIT :limit")
                .param("viewer", user).param("limit", limit + 1);
        if (position != null) statement.param("time", position.time()).param("id", position.id());
        record Saved(Game game, OffsetDateTime savedAt) {}
        var page = Pages.page(statement.query((rs, row) -> new Saved(game(rs, row),
                rs.getObject("saved_at", OffsetDateTime.class))).list(), limit, scope,
                saved -> saved.savedAt() + "/" + saved.game().id());
        return new Pages.Page<>(page.items().stream().map(Saved::game).toList(), page.nextCursor());
    }

    void addFavorite(UUID id, UUID user) {
        db.sql("INSERT INTO favorites(game_id, user_id) VALUES (:id, :user) ON CONFLICT DO NOTHING")
                .param("id", id).param("user", user).update();
    }

    void removeFavorite(UUID id, UUID user) {
        db.sql("DELETE FROM favorites WHERE game_id = :id AND user_id = :user")
                .param("id", id).param("user", user).update();
    }

    void recordPlay(UUID id, UUID player, boolean guest) {
        db.sql("INSERT INTO game_players(game_id, player_id, guest) VALUES (:id, :player, :guest) ON CONFLICT DO NOTHING")
                .param("id", id).param("player", player).param("guest", guest).update();
    }

    Access access(UUID game, boolean lock) {
        return db.sql("SELECT owner_id, published_version_id FROM games WHERE id = :id" + (lock ? " FOR UPDATE" : ""))
                .param("id", game).query(Access.class).optional().orElseThrow(ApiProblem::missing);
    }

    private Game game(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        UUID id = rs.getObject("id", UUID.class);
        UUID owner = rs.getObject("owner_id", UUID.class);
        UUID published = rs.getObject("published_version_id", UUID.class);
        var publication = published == null ? null : new Publication(id, published, rs.getObject("published_at", OffsetDateTime.class));
        return new Game(id, owner, new Author(owner, rs.getString("display_name")),
                rs.getString("title"), rs.getString("description"), published == null ? "DRAFT" : "PUBLISHED",
                publication, new RatingSummary(rs.getObject("rating_average", Double.class), rs.getLong("rating_count")),
                new GameStats(rs.getLong("player_count"), rs.getLong("favorite_count")), rs.getBoolean("favorited"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class), storage.coverUrl(rs.getString("cover_key")));
    }

    void insert(UUID id, UUID owner, String title, String description) {
        db.sql("INSERT INTO games(id, owner_id, title, description) VALUES (:id, :owner, :title, :description)")
                .param("id", id).param("owner", owner).param("title", title).param("description", description).update();
    }

    void update(UUID id, String title, String description) {
        db.sql("UPDATE games SET title = :title, description = :description, updated_at = clock_timestamp() WHERE id = :id")
                .param("title", title).param("description", description).param("id", id).update();
    }

    boolean hasActiveGeneration(UUID id) {
        return db.sql("SELECT EXISTS (SELECT 1 FROM generations WHERE game_id = :id AND finished_at IS NULL)")
                .param("id", id).query(Boolean.class).single();
    }

    void delete(UUID id) {
        db.sql("DELETE FROM games WHERE id = :id").param("id", id).update();
    }
}
