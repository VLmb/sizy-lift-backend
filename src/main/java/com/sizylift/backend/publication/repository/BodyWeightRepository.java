package com.sizylift.backend.publication.repository;

import java.util.Optional;
import java.util.UUID;

import com.sizylift.backend.publication.dto.payload.BodyWeightPayloadV1;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import static com.sizylift.backend.publication.repository.Sql.date;
import static com.sizylift.backend.publication.repository.Sql.first;
import static com.sizylift.backend.publication.repository.Sql.instant;
import static com.sizylift.backend.publication.repository.Sql.timestamp;

/** Журнал веса тела (docs/sync.md, «Вес тела»). */
@Repository
public class BodyWeightRepository {

    private static final String INSERT = """
            INSERT INTO sizylift.body_weight (user_id, id, measured_on, weight_grams, note, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT = """
            SELECT measured_on, weight_grams, note, created_at, updated_at
            FROM sizylift.body_weight WHERE user_id = ? AND id = ?
            """;

    private final JdbcTemplate jdbc;

    BodyWeightRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID userId, UUID id, BodyWeightPayloadV1 value) {
        jdbc.update(INSERT, userId, id, value.measuredOn(), value.weightGrams(), value.note(),
                timestamp(value.createdAt()), timestamp(value.updatedAt()));
    }

    public void delete(UUID userId, UUID id) {
        jdbc.update("DELETE FROM sizylift.body_weight WHERE user_id = ? AND id = ?", userId, id);
    }

    public Optional<BodyWeightPayloadV1> find(UUID userId, UUID id) {
        return first(jdbc.query(SELECT, (row, n) -> new BodyWeightPayloadV1(date(row, "measured_on"),
                row.getInt("weight_grams"), row.getString("note"), instant(row, "created_at"),
                instant(row, "updated_at")), userId, id));
    }
}
