package com.sizylift.backend.admin.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AdminUserRepository {
    private static final String SUMMARY = """
            SELECT a.id, a.subject, a.coach_enabled, a.created_at, a.last_seen_at,
                w.workouts, w.last_workout_at, w.recent,
                (SELECT count(*) FROM sizylift.program p WHERE p.user_id = a.id) AS programs,
                (SELECT count(*) FROM sizylift.coaching_link l
                    WHERE l.coach_user_id = a.id AND l.ended_at IS NULL) AS athletes,
                EXISTS (SELECT 1 FROM sizylift.coaching_link l
                    WHERE l.athlete_user_id = a.id AND l.ended_at IS NULL) AS has_coach
            FROM sizylift.user_account a
            CROSS JOIN LATERAL (
                SELECT count(*) AS workouts, max(completed_at) AS last_workout_at,
                       count(*) FILTER (WHERE completed_at BETWEEN now() - interval '30 days' AND now()) AS recent
                FROM sizylift.workout WHERE user_id = a.id
            ) w
            WHERE a.issuer = ?
            """;
    private final JdbcTemplate jdbc;

    public AdminUserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Summary> summaries(String issuer) {
        return jdbc.query(SUMMARY, (row, number) -> new Summary(row.getString("subject"),
                row.getObject("id", UUID.class), row.getBoolean("coach_enabled"),
                instant(row.getObject("created_at", OffsetDateTime.class)),
                instant(row.getObject("last_seen_at", OffsetDateTime.class)),
                row.getLong("workouts"), row.getLong("programs"), row.getLong("athletes"),
                row.getBoolean("has_coach"), instant(row.getObject("last_workout_at", OffsetDateTime.class)),
                row.getLong("recent")), issuer).stream().collect(Collectors.toMap(Summary::subject, value -> value));
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    public record Summary(String subject, UUID id, boolean coach, Instant firstSeen, Instant lastSeen,
            long workouts, long programs, long athletes, boolean hasCoach, Instant lastWorkoutAt, long recent) {
    }
}
