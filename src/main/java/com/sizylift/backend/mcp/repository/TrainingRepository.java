package com.sizylift.backend.mcp.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.*;

@Repository
public class TrainingRepository {
    private static final int LIMIT = 100_000;
    private static final String SETS =
            """
            SELECT w.workout_date, w.id, p.program_id, e.exercise_id, e.exercise_name, s.set_type,
                   s.weight_grams, s.repetitions, s.rpe_tenths, m.weight_grams,
                   CASE WHEN x.lift_class = 'other' OR s.result_type <> 'weight_reps' THEN NULL
                        WHEN x.lift_class = 'sbd' AND c.code='bench_press' THEN 'bench' ELSE 'general' END,
                   s.duration_ms, s.distance_m
            FROM sizylift.workout w
            JOIN sizylift.workout_exercise e ON e.user_id=w.user_id AND e.workout_id=w.id
            JOIN sizylift.workout_set s ON s.user_id=w.user_id AND s.workout_exercise_id=e.id AND s.workout_id=w.id
            LEFT JOIN sizylift.planned_workout p ON p.user_id=w.user_id AND p.id=w.planned_workout_id
            LEFT JOIN sizylift.exercise x ON x.id=e.exercise_id AND (x.user_id IS NULL OR x.user_id=w.user_id)
            LEFT JOIN sizylift.movement_category c ON c.id=x.movement_category_id
            LEFT JOIN LATERAL (
                SELECT h.weight_grams FROM sizylift.one_rep_max_history h
                WHERE h.user_id=w.user_id AND h.exercise_id=e.exercise_id AND h.achieved_on<=w.workout_date
                ORDER BY h.achieved_on DESC,h.recorded_at DESC,h.id DESC LIMIT 1
            ) m ON true
            WHERE w.user_id=? AND w.workout_date BETWEEN ? AND ? AND s.completion_status='completed'
            ORDER BY w.workout_date,w.id,e.position,s.position,s.id LIMIT ?
            """;
    private static final String TARGETS =
            """
            SELECT w.workout_date,w.id AS workout_id,p.program_id,t.source_planned_set_id,
                   t.target_weight_grams,t.repetitions AS min_reps,t.repetitions_max AS max_reps,
                   t.target_rpe_tenths,t.duration_ms AS target_ms,t.target_distance_m,
                   s.weight_grams,s.repetitions,s.rpe_tenths,s.duration_ms,s.distance_m,
                   coalesce(s.completion_status,'missing') AS status
            FROM sizylift.workout w
            JOIN sizylift.workout_plan_set_snapshot t ON t.user_id=w.user_id AND t.workout_id=w.id
            LEFT JOIN sizylift.planned_workout p ON p.user_id=w.user_id AND p.id=w.planned_workout_id
            LEFT JOIN LATERAL (
                SELECT a.* FROM sizylift.workout_set a WHERE a.user_id=w.user_id AND a.workout_id=w.id
                AND (a.id=t.actual_set_id OR a.source_planned_set_id=t.source_planned_set_id)
                ORDER BY (a.id=t.actual_set_id) DESC NULLS LAST,a.id LIMIT 1
            ) s ON true
            WHERE w.user_id=? AND w.workout_date BETWEEN ? AND ?
            AND (?::uuid IS NULL OR p.program_id=?) ORDER BY w.workout_date,w.id,t.position,t.id LIMIT ?
            """;
    private final JdbcTemplate db;

    public TrainingRepository(JdbcTemplate db) {
        this.db = db;
    }

    public record Row(
            LocalDate day,
            UUID workout,
            UUID program,
            UUID exercise,
            String name,
            String kind,
            Integer grams,
            Integer reps,
            Integer rpe,
            Integer max,
            String curve,
            Integer ms,
            Integer meters) {}

    public List<Row> sets(UUID user, LocalDate from, LocalDate to) {
        return bounded(
                db.query(
                        SETS,
                        (r, n) ->
                                new Row(
                                        r.getObject(1, LocalDate.class),
                                        r.getObject(2, UUID.class),
                                        r.getObject(3, UUID.class),
                                        r.getObject(4, UUID.class),
                                        r.getString(5),
                                        r.getString(6),
                                        r.getObject(7, Integer.class),
                                        r.getObject(8, Integer.class),
                                        r.getObject(9, Integer.class),
                                        r.getObject(10, Integer.class),
                                        r.getString(11),
                                        r.getObject(12, Integer.class),
                                        r.getObject(13, Integer.class)),
                        user,
                        from,
                        to,
                        LIMIT + 1));
    }

    public List<Map<String, Object>> targets(
            UUID user, LocalDate from, LocalDate to, UUID program) {
        return bounded(db.queryForList(TARGETS, user, from, to, program, program, LIMIT + 1));
    }

    private static <T> List<T> bounded(List<T> rows) {
        if (rows.size() > LIMIT) throw new IllegalArgumentException();
        return rows;
    }
}
