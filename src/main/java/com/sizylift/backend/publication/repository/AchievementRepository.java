package com.sizylift.backend.publication.repository;

import java.util.Optional;
import java.util.UUID;

import com.sizylift.backend.publication.dto.payload.AchievementPayloadV1;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import static com.sizylift.backend.publication.repository.Sql.date;
import static com.sizylift.backend.publication.repository.Sql.first;
import static com.sizylift.backend.publication.repository.Sql.instant;
import static com.sizylift.backend.publication.repository.Sql.integer;
import static com.sizylift.backend.publication.repository.Sql.timestamp;
import static com.sizylift.backend.publication.repository.Sql.uuid;

/** Медали за разрядные нормативы (docs/sync.md, «Медали»). */
@Repository
public class AchievementRepository {

    private static final String INSERT = """
            INSERT INTO sizylift.achievement (user_id, id, federation, discipline, source, rank, origin, achieved_on,
                value_grams, standard_grams, body_weight_grams, weight_class, sex, equipment, doping, workout_id,
                place, revoked_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT = """
            SELECT federation, discipline, source, rank, origin, achieved_on, value_grams, standard_grams,
                   body_weight_grams, weight_class, sex, equipment, doping, workout_id, place, revoked_at,
                   created_at, updated_at
            FROM sizylift.achievement WHERE user_id = ? AND id = ?
            """;

    private final JdbcTemplate jdbc;

    AchievementRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID userId, UUID id, AchievementPayloadV1 value) {
        jdbc.update(INSERT, userId, id, value.federation(), value.discipline(), value.source(), value.rank(),
                value.origin(), value.achievedOn(), value.valueGrams(), value.standardGrams(),
                value.bodyWeightGrams(), value.weightClass(), value.sex(), value.equipment(), value.doping(),
                value.workoutId(), value.place(), timestamp(value.revokedAt()), timestamp(value.createdAt()),
                timestamp(value.updatedAt()));
    }

    public void delete(UUID userId, UUID id) {
        jdbc.update("DELETE FROM sizylift.achievement WHERE user_id = ? AND id = ?", userId, id);
    }

    public Optional<AchievementPayloadV1> find(UUID userId, UUID id) {
        return first(jdbc.query(SELECT, (row, n) -> new AchievementPayloadV1(row.getString("federation"),
                row.getString("discipline"), row.getString("source"), row.getString("rank"), row.getString("origin"),
                date(row, "achieved_on"), integer(row, "value_grams"), row.getInt("standard_grams"),
                integer(row, "body_weight_grams"), row.getString("weight_class"), row.getString("sex"),
                row.getString("equipment"), row.getString("doping"), uuid(row, "workout_id"), row.getString("place"),
                instant(row, "revoked_at"), instant(row, "created_at"), instant(row, "updated_at")), userId, id));
    }
}
