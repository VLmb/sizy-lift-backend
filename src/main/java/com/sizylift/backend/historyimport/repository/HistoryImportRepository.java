package com.sizylift.backend.historyimport.repository;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Суточный лимит вызовов модели импорта истории. */
@Repository
public class HistoryImportRepository {
    /** Атомарно: строка обновляется, только пока лимит не достигнут; пустой результат — лимит исчерпан. */
    private static final String CONSUME = """
            INSERT INTO sizylift.history_import_daily_usage (user_id, usage_date, requests) VALUES (?, ?, 1)
            ON CONFLICT (user_id, usage_date) DO UPDATE
            SET requests = sizylift.history_import_daily_usage.requests + 1
            WHERE sizylift.history_import_daily_usage.requests < ?
            RETURNING requests
            """;

    private final JdbcTemplate jdbc;

    public HistoryImportRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** Засчитывает вызов модели; false — суточный лимит уже исчерпан. */
    public boolean consume(UUID user, LocalDate day, int limit) {
        return !jdbc.queryForList(CONSUME, Integer.class, user, day, limit).isEmpty();
    }
}
