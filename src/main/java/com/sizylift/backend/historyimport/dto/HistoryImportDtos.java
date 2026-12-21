package com.sizylift.backend.historyimport.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

/** Контракт импорта истории с приложением: docs/history-import.md. */
public final class HistoryImportDtos {
    private static final int BATCH = 64;
    public record Source(@NotBlank @Size(max = 100) String name, @NotBlank @Size(max = 32) String resultType) { }
    public record MatchRequest(@NotEmpty @Size(max = BATCH) List<@Valid @NotNull Source> exercises) { }
    public record Match(int source, String status, List<String> candidates) { }
    public record Matches(List<Match> matches) { }

    private HistoryImportDtos() { }

    /** Шапка и первые строки таблицы; сами тренировки остаются на устройстве. */
    public record ColumnsRequest(@NotEmpty List<String> header, @NotNull List<List<String>> rows) { }

    /**
     * Где в таблице что лежит; номера колонок с 0, нет колонки — null. {@code layout}: {@code sets} — строка на
     * подход, {@code exercises} — строка на упражнение с числом подходов в {@code sets}. {@code warmupValues} —
     * значения колонки {@code setType}, которые означают разминку.
     */
    public record ColumnsResponse(String layout, Integer date, Integer workout, Integer exercise, Integer setOrder,
                                  Integer weight, Integer reps, Integer sets, Integer rpe, Integer note,
                                  Integer duration, Integer distance, Integer setType, List<String> warmupValues,
                                  String weightUnit, String dateOrder) { }

    /** Записи тренировок свободным текстом; {@code today} — чтобы дописать год датам без года. */
    public record TextRequest(@NotNull String text, @NotNull LocalDate today) { }

    /**
     * Группа одинаковых подходов: {@code sets} подходов по {@code reps} повторов с {@code weightKg}.
     * {@code date == null} — в тексте не было даты: приложение спросит. Пустые поля — null.
     */
    public record TextSet(LocalDate date, String exercise, BigDecimal weightKg, Integer reps, int sets,
                          Integer seconds, BigDecimal rpe, String note) { }

    /** {@code skipped} — строк ответа модели, которые не прошли проверку; {@code truncated} — ответ обрезан. */
    public record TextResponse(List<TextSet> sets, int skipped, boolean truncated) { }

    public record Failure(String code, String message) { }
}
