package com.sizylift.backend.mcp.repository;

import com.sizylift.backend.sync.dto.SyncPushRequest.Item;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Repository
public class ActionRepository {
    private static final String SETTINGS = "SELECT * FROM sizylift.mcp_access WHERE user_id=?";
    private static final String INIT =
            "INSERT INTO sizylift.mcp_access(user_id) VALUES (?) ON CONFLICT DO NOTHING";
    private static final String LOCK = SETTINGS + " FOR UPDATE";
    private static final String UPDATE =
            """
            UPDATE sizylift.mcp_access SET enabled=?, writable=?, require_approval=?, videos=? WHERE user_id=?
            """;
    private static final String CANCEL =
            """
            UPDATE sizylift.mcp_action SET state='cancelled',item='{}',details='{}'
            WHERE user_id=? AND state='pending' AND (?::uuid IS NULL OR id=?)
            """;
    private static final String PRUNE =
            """
            DELETE FROM sizylift.mcp_action WHERE user_id=? AND
              ((state='pending' AND expires_at<=now()) OR created_at<now()-interval '30 days'
                OR id IN (SELECT id FROM sizylift.mcp_action WHERE user_id=? ORDER BY created_at DESC OFFSET 99))
            """;
    private static final String INSERT =
            """
            INSERT INTO sizylift.mcp_action(user_id,id,expires_at,operation,details,item)
            VALUES (?,?,?,?,?::jsonb,?::jsonb)
            """;
    private static final String FIND =
            """
            SELECT * FROM sizylift.mcp_action WHERE user_id=? AND id=? FOR UPDATE
            """;
    private static final String HISTORY =
            """
            SELECT id,operation,created_at,expires_at,revision,item->>'id' AS target,
                   item->>'ownerId' AS athlete,
                   CASE WHEN state='pending' AND expires_at<=now() THEN 'expired' ELSE state END AS status,
                   CASE WHEN state='pending' AND expires_at>now() THEN details END AS preview
            FROM sizylift.mcp_action WHERE user_id=? ORDER BY created_at DESC LIMIT 100
            """;
    private static final String COMMIT =
            """
            UPDATE sizylift.mcp_action SET state='saved',revision=?,previous=?::jsonb,
                item=item-'payload', details='{}' WHERE user_id=? AND id=?
            """;
    private static final String MEMORY =
            """
            SELECT id,revision,payload FROM sizylift.mcp_memory
            WHERE user_id=? AND kind=? AND payload IS NOT NULL
            ORDER BY coalesce(payload->>'date',payload->>'workoutDate') DESC, updated_at DESC LIMIT 100 OFFSET ?
            """;
    private static final String GET =
            """
            SELECT id,revision,payload FROM sizylift.mcp_memory WHERE user_id=? AND kind=? AND id=?
            """;
    private static final String SAVE =
            """
            INSERT INTO sizylift.mcp_memory(user_id,id,kind,payload,revision) VALUES (?,?,?,?::jsonb,1)
            ON CONFLICT(user_id,id) DO UPDATE SET revision=mcp_memory.revision+1,
                payload=excluded.payload,updated_at=now()
            WHERE mcp_memory.revision=? AND mcp_memory.kind=excluded.kind RETURNING revision
            """;
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public ActionRepository(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public record Access(
            boolean enabled, boolean writable, boolean requireApproval, boolean videos) {}

    public record Entry(UUID id, long revision, JsonNode payload) {}

    public record Action(
            String operation,
            Instant expires,
            String state,
            Item item,
            JsonNode previous,
            long revision,
            JsonNode details) {}

    public Access access(UUID user, boolean lock) {
        if (lock) db.update(INIT, user);
        return db
                .query(
                        lock ? LOCK : SETTINGS,
                        (r, n) ->
                                new Access(
                                        r.getBoolean("enabled"),
                                        r.getBoolean("writable"),
                                        r.getBoolean("require_approval"),
                                        r.getBoolean("videos")),
                        user)
                .stream()
                .findFirst()
                .orElse(new Access(true, true, true, false));
    }

    public void configure(UUID user, Access value) {
        access(user, true);
        db.update(UPDATE, value.enabled, value.writable, value.requireApproval, value.videos, user);
        cancel(user, null);
    }

    public void cancel(UUID user, UUID key) {
        db.update(CANCEL, user, key, key);
    }

    public void stage(
            UUID user, UUID key, String op, Instant expires, JsonNode details, Item item) {
        db.update(PRUNE, user, user);
        db.update(
                INSERT,
                user,
                key,
                Timestamp.from(expires),
                op,
                json.writeValueAsString(details),
                json.writeValueAsString(item));
    }

    public Action find(UUID user, UUID key) {
        return db
                .query(
                        FIND,
                        (r, n) ->
                                new Action(
                                        r.getString("operation"),
                                        r.getTimestamp("expires_at").toInstant(),
                                        r.getString("state"),
                                        json.readValue(r.getString("item"), Item.class),
                                        tree(r, "previous"),
                                        r.getLong("revision"),
                                        tree(r, "details")),
                        user,
                        key)
                .stream()
                .findFirst()
                .orElseThrow(IllegalArgumentException::new);
    }

    public List<?> history(UUID user, boolean includePreview) {
        return db.query(
                HISTORY,
                (r, n) -> {
                    var result =
                            json.createObjectNode()
                                    .put("actionId", r.getString("id"))
                                    .put("action", r.getString("operation"))
                                    .put(
                                            "createdAt",
                                            r.getTimestamp("created_at").toInstant().toString())
                                    .put("state", r.getString("status"))
                                    .put("target", r.getString("target"))
                                    .put("revision", r.getLong("revision"));
                    // Правка тренера за подопечного: чьи это данные.
                    if (r.getString("athlete") != null)
                        result.put("athleteId", r.getString("athlete"));
                    if (includePreview && r.getString("preview") != null)
                        result.put(
                                        "expiresAt",
                                        r.getTimestamp("expires_at").toInstant().toString())
                                .set("preview", tree(r, "preview"));
                    return result;
                },
                user);
    }

    public void commit(UUID user, UUID key, long revision, JsonNode previous) {
        db.update(
                COMMIT,
                revision,
                previous == null ? null : json.writeValueAsString(previous),
                user,
                key);
    }

    public Optional<Entry> entry(UUID user, String kind, UUID id) {
        return db.query(GET, this::entry, user, kind, id).stream().findFirst();
    }

    public List<Entry> memory(UUID user, String kind, int offset) {
        return db.query(MEMORY, this::entry, user, kind, offset);
    }

    public long save(UUID user, Item item) {
        return db
                .query(
                        SAVE,
                        (r, n) -> r.getLong(1),
                        user,
                        item.id(),
                        item.type(),
                        item.deleted() ? null : json.writeValueAsString(item.payload()),
                        item.baseRevision())
                .stream()
                .findFirst()
                .orElseThrow(IllegalArgumentException::new);
    }

    private Entry entry(ResultSet r, int index) throws SQLException {
        return new Entry(r.getObject("id", UUID.class), r.getLong("revision"), tree(r, "payload"));
    }

    private JsonNode tree(ResultSet r, String column) throws SQLException {
        String text = r.getString(column);
        return text == null ? null : json.readTree(text);
    }
}
